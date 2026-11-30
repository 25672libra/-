package app.yuliang.core.importer

import app.yuliang.core.calendar.LedgerDate
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToLong

/**
 * 零三方依赖的极简 XLSX 读取器：
 * 通过 JDK 原生 ZipInputStream 与禁用了外部实体（XXE 防护）的 DOM 解析器读取共享字符串与首个工作表。
 */
object XlsxSheetReader {

    private val EXCEL_EPOCH_DATE = LocalDate.of(1899, 12, 30)

    fun isXlsx(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()

    fun readFirstSheet(bytes: ByteArray): List<List<String>> {
        val entries = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    entries[entry.name] = zip.readBytes()
                }
                entry = zip.nextEntry
            }
        }
        val sheetKey = entries.keys
            .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
            .minOrNull()
            ?: throw IllegalArgumentException("XLSX 文件缺少工作表")

        val sharedStrings = entries["xl/sharedStrings.xml"]
            ?.let { parseSharedStrings(it.toString(Charsets.UTF_8)) }
            ?: emptyList()

        return parseWorksheet(entries.getValue(sheetKey).toString(Charsets.UTF_8), sharedStrings)
    }

    /** 将 Excel 序列日转换为账本时区下的 (dateIso, occurredAtEpochMillis) */
    fun parseExcelSerialDateTime(serialText: String, timeZone: String): Pair<String, Long>? {
        val serial = serialText.trim().toDoubleOrNull() ?: return null
        if (serial <= 20_000.0 || serial.isNaN() || serial.isInfinite()) return null
        val wholeDays = serial.toLong()
        val fracSeconds = ((serial - wholeDays) * 86_400.0).roundToLong()
        val date = EXCEL_EPOCH_DATE.plusDays(wholeDays)
        val zone: ZoneId = LedgerDate.requireSupportedTimeZone(timeZone)
        val zoned = date.atStartOfDay(zone).plusSeconds(fracSeconds)
        return LedgerDate.format(zoned.toLocalDate()) to zoned.toInstant().toEpochMilli()
    }

    private fun parseSharedStrings(xml: String): List<String> {
        rejectUnsafeXmlDeclarations(xml)
        val doc = newSecureXmlBuilder().parse(InputSource(StringReader(xml)))
        val siNodes = doc.getElementsByTagName("si")
        val result = ArrayList<String>(siNodes.length)
        for (i in 0 until siNodes.length) {
            val si = siNodes.item(i) as? Element ?: continue
            val tNodes = si.getElementsByTagName("t")
            val sb = StringBuilder()
            for (j in 0 until tNodes.length) {
                sb.append(tNodes.item(j).textContent ?: "")
            }
            result.add(sb.toString())
        }
        return result
    }

    private fun parseWorksheet(xml: String, sharedStrings: List<String>): List<List<String>> {
        rejectUnsafeXmlDeclarations(xml)
        val doc = newSecureXmlBuilder().parse(InputSource(StringReader(xml)))
        val rowNodes = doc.getElementsByTagName("row")
        val rows = ArrayList<List<String>>(rowNodes.length)
        for (i in 0 until rowNodes.length) {
            val rowEl = rowNodes.item(i) as? Element ?: continue
            val cells = ArrayList<String>()
            val children = rowEl.childNodes
            for (j in 0 until children.length) {
                val child = children.item(j)
                if (child.nodeType != Node.ELEMENT_NODE || child.nodeName != "c") continue
                val cellEl = child as Element
                val ref = cellEl.getAttribute("r")
                val targetIndex = columnIndexFromCellRef(ref) ?: cells.size
                while (cells.size <= targetIndex) cells.add("")
                cells[targetIndex] = extractCellText(cellEl, sharedStrings)
            }
            rows.add(cells)
        }
        return rows
    }

    private fun extractCellText(cellEl: Element, sharedStrings: List<String>): String {
        val cellType = cellEl.getAttribute("t")
        return when (cellType) {
            "s" -> {
                val idx = firstChildText(cellEl, "v")?.trim()?.toIntOrNull() ?: return ""
                sharedStrings.getOrElse(idx) { "" }
            }
            "inlineStr" -> {
                val tNodes = cellEl.getElementsByTagName("t")
                buildString {
                    for (i in 0 until tNodes.length) {
                        append(tNodes.item(i).textContent ?: "")
                    }
                }
            }
            "str", "b", "e", "" -> firstChildText(cellEl, "v") ?: ""
            else -> firstChildText(cellEl, "v") ?: ""
        }
    }

    private fun firstChildText(parent: Element, tagName: String): String? {
        val nodes = parent.getElementsByTagName(tagName)
        return if (nodes.length > 0) nodes.item(0).textContent else null
    }

    private fun columnIndexFromCellRef(ref: String): Int? {
        if (ref.isEmpty()) return null
        var acc = 0
        var hasLetters = false
        for (ch in ref) {
            if (ch in 'A'..'Z') {
                hasLetters = true
                acc = acc * 26 + (ch - 'A' + 1)
            } else {
                break
            }
        }
        return if (hasLetters) acc - 1 else null
    }

    private fun rejectUnsafeXmlDeclarations(xml: String) {
        if (xml.contains("<!DOCTYPE", ignoreCase = true) || xml.contains("<!ENTITY", ignoreCase = true)) {
            throw IllegalArgumentException("XLSX 包含不受支持的 XML 实体声明")
        }
    }

    private fun newSecureXmlBuilder() = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
        isExpandEntityReferences = false
        runCatching { isXIncludeAware = false }
        runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
    }.newDocumentBuilder().apply {
        setEntityResolver { _, _ ->
            throw SecurityException("禁止解析外部 XML 实体")
        }
    }
}

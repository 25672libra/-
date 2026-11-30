package app.yuliang.core.importer

import app.yuliang.core.model.AccountType
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.TransactionType
import app.yuliang.core.model.TxSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BillImportParserTest {

    @Test
    fun parsesWechatXlsxWithSerialDatesAndRefundMarks() {
        val xlsxBytes = buildMinimalXlsx(
            sharedStrings = listOf(
                "微信支付账单明细",
                "交易时间", "交易类型", "交易对方", "商品", "收/支", "金额(元)", "支付方式", "当前状态", "交易单号", "商户单号", "备注",
                "商户消费", "瑞幸咖啡", "拿铁", "支出", "¥19.90", "招商银行储蓄卡(4321)", "支付成功", "wx_trade_001", "m1", "/",
                "商户消费", "淘宝商户", "外套", "支出", "¥200.00", "零钱", "已全额退款", "wx_trade_002", "m2", "/",
                "商户消费-退款", "淘宝商户", "外套退款", "收入", "¥200.00", "零钱", "已全额退款", "wx_trade_003", "m3", "/",
                "商户消费", "滴滴出行", "快车", "支出", "¥30.00", "零钱", "已退款(¥8.54)", "wx_trade_004", "m4", "/",
                "零钱充值", "微信", "充值", "/", "¥500.00", "招商银行储蓄卡(4321)", "已存入零钱", "wx_trade_005", "m5", "/",
            ),
            rows = listOf(
                listOf("s:0"),
                listOf("s:1", "s:2", "s:3", "s:4", "s:5", "s:6", "s:7", "s:8", "s:9", "s:10", "s:11"),
                // 46346.5 = 2026-11-20 12:00:00 (1899-12-30 + 46346 days = 2026-11-20)
                listOf("n:46346.5", "s:12", "s:13", "s:14", "s:15", "s:16", "s:17", "s:18", "s:19", "s:20", "s:21"),
                listOf("n:46346.5", "s:22", "s:23", "s:24", "s:25", "s:26", "s:27", "s:28", "s:29", "s:30", "s:31"),
                listOf("n:46346.5", "s:32", "s:33", "s:34", "s:35", "s:36", "s:37", "s:38", "s:39", "s:40", "s:41"),
                listOf("n:46346.5", "s:42", "s:43", "s:44", "s:45", "s:46", "s:47", "s:48", "s:49", "s:50", "s:51"),
                listOf("n:46346.5", "s:52", "s:53", "s:54", "s:55", "s:56", "s:57", "s:58", "s:59", "s:60", "s:61"),
            ),
        )

        val doc = BillImportParser.parse(xlsxBytes, "Asia/Shanghai")
        assertEquals(BillPlatform.WECHAT, doc.platform)
        assertEquals(4, doc.rows.size)
        assertEquals(1, doc.skippedNonCashCount)
        assertEquals(3, doc.refundRowCount)

        val coffee = doc.rows[0]
        assertEquals(TxSource.IMPORT_WECHAT, coffee.txSource)
        assertEquals(TransactionType.EXPENSE, coffee.type)
        assertEquals(1_990L, coffee.amountMinor)
        assertEquals("2026-11-20", coffee.date)
        assertEquals("WX:wx_trade_001", coffee.externalId)
        assertEquals("餐饮", coffee.suggestedCategoryName)
        assertEquals(RefundMark.NONE, coffee.refundMark)

        assertEquals(RefundMark.REFUNDED_EXPENSE, doc.rows[1].refundMark)
        assertEquals(RefundMark.REFUND_INCOME, doc.rows[2].refundMark)
        assertEquals("退款", doc.rows[2].suggestedCategoryName)
        assertEquals(RefundMark.PARTIAL_REFUNDED_EXPENSE, doc.rows[3].refundMark)
    }

    @Test
    fun parsesAlipayGbkCsvWithTabTradeNoAndRefundRules() {
        val csvText = """
            ------------------------------------------------------------------------------------
            支付宝交易记录明细查询
            交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注
            2026-11-21 09:15:30,餐饮美食,美团外卖,m@m.com,"牛肉面,加蛋",支出,28.50,余额宝,交易成功,202611210001	,s1,
            2026-11-21 10:00:00,日用百货,淘宝卖家,t@t.com,水杯,支出,45.00,招商银行储蓄卡(4321),交易关闭,202611210002	,s2,
            2026-11-21 11:00:00,退款,淘宝卖家,t@t.com,水杯退款,不计收支,45.00,招商银行储蓄卡(4321),退款成功,202611210003	,s3,
            2026-11-21 12:00:00,充值缴费,余额宝,y@y.com,转入,不计收支,100.00,银行卡,交易成功,202611210004	,s4,
            2026-11-21 13:00:00,数码电器,某店,d@d.com,耳机,支出,399.00,花呗,等待付款,202611210005	,s5,
        """.trimIndent()
        val gbkBytes = csvText.toByteArray(Charset.forName("GBK"))

        val doc = BillImportParser.parse(gbkBytes, "Asia/Shanghai")
        assertEquals(BillPlatform.ALIPAY, doc.platform)
        assertEquals(3, doc.rows.size)
        assertEquals(1, doc.skippedNonCashCount)
        assertEquals(1, doc.skippedStatusCount)

        val lunch = doc.rows[0]
        assertEquals(TxSource.IMPORT_ALIPAY, lunch.txSource)
        assertEquals(2_850L, lunch.amountMinor)
        assertEquals("牛肉面,加蛋", lunch.note)
        assertEquals("ALI:202611210001", lunch.externalId)
        assertEquals("餐饮", lunch.suggestedCategoryName)

        assertEquals(RefundMark.REFUNDED_EXPENSE, doc.rows[1].refundMark)
        assertEquals(TransactionType.INCOME, doc.rows[2].type)
        assertEquals(RefundMark.REFUND_INCOME, doc.rows[2].refundMark)
        assertEquals("退款", doc.rows[2].suggestedCategoryName)
    }

    @Test
    fun paymentAccountMatcherMatchesTailInstitutionChannelAndFallback() {
        val candidates = listOf(
            AccountMatchCandidate("cmb", "招行工资卡", AccountType.BANK, cardLast4 = "4321", institutionName = "招商银行"),
            AccountMatchCandidate("wx", "微信零钱", AccountType.WALLET),
            AccountMatchCandidate("ali", "支付宝", AccountType.WALLET),
        )
        assertEquals("cmb", PaymentAccountMatcher.match("招商银行储蓄卡(4321)", candidates, "wx").accountId)
        assertEquals("cmb", PaymentAccountMatcher.match("招商银行信用卡", candidates, "wx").accountId)
        assertEquals("wx", PaymentAccountMatcher.match("零钱", candidates, "ali").accountId)
        assertEquals("ali", PaymentAccountMatcher.match("余额宝", candidates, "wx").accountId)
        assertEquals(
            AccountMatchConfidence.FALLBACK_DEFAULT,
            PaymentAccountMatcher.match("未知支付渠道", candidates, "wx").confidence,
        )
    }

    @Test
    fun rejectsUnknownOrCorruptFiles() {
        assertThrows(IllegalArgumentException::class.java) {
            BillImportParser.parse("hello,world\n1,2".toByteArray())
        }
        assertThrows(Exception::class.java) {
            BillImportParser.parse(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x01))
        }
    }

    @Test
    fun parsesWechatLegacyCsvAndSkipsInvalidSingleRow() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val csv = """
            微信支付账单明细
            交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注
            2026-11-18 12:30:00,商户消费,麦当劳,午餐套餐,支出,¥36.50,零钱,支付成功,wx_csv_001,m1,/
            2026-11-18 13:00:00,商户消费,未知店铺,坏金额行,支出,¥invalid,零钱,支付成功,wx_csv_bad,m2,/
            2026-11-18 15:00:00,商户消费-退款,某店铺,退货,收入,¥12.00,零钱,已全额退款,wx_csv_002,m3,/
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val doc = BillImportParser.parse(bom + csv, "Asia/Shanghai")
        assertEquals(BillPlatform.WECHAT, doc.platform)
        assertEquals(2, doc.rows.size)
        assertEquals(1, doc.invalidRowCount)
        assertEquals(3_650L, doc.rows[0].amountMinor)
        assertEquals("WX:wx_csv_001", doc.rows[0].externalId)
        assertEquals(RefundMark.REFUND_INCOME, doc.rows[1].refundMark)
    }

    @Test
    fun parsesAlipayLegacyCsvWithoutCategoryColumn() {
        val legacyCsv = """
            支付宝交易记录明细查询
            交易号,商家订单号,交易创建时间,付款时间,最近修改时间,交易来源地,类型,交易对方,商品名称,金额（元）,收/支,交易状态,服务费（元）,成功退款（元）,备注,资金状态
            202611190001	,m1,2026-11-19 08:20:00,2026-11-19 08:20:05,2026-11-19 08:20:05,其他,即时到账交易,地铁出行,乘车码,4.00,支出,交易成功,0.00,0.00,,已支出
        """.trimIndent().toByteArray(Charset.forName("GBK"))

        val doc = BillImportParser.parse(legacyCsv, "Asia/Shanghai")
        assertEquals(BillPlatform.ALIPAY, doc.platform)
        assertEquals(1, doc.rows.size)
        assertEquals(TransactionType.EXPENSE, doc.rows[0].type)
        assertEquals(400L, doc.rows[0].amountMinor)
        assertEquals("ALI:202611190001", doc.rows[0].externalId)
    }

    @Test
    fun rejectsGarbledBinaryBytes() {
        val randomGarbage = byteArrayOf(0x00, 0xFF.toByte(), 0x13, 0x89.toByte(), 0x7F, 0x01, 0x02, 0x99.toByte())
        assertThrows(Exception::class.java) {
            BillImportParser.parse(randomGarbage, "Asia/Shanghai")
        }
    }

    @Test
    fun rejectsXlsxWithDoctypeOrEntityDeclaration() {
        fun buildRawXlsx(sharedStringsXml: String, sheetXml: String): ByteArray {
            val baos = ByteArrayOutputStream()
            ZipOutputStream(baos).use { zip ->
                zip.putNextEntry(ZipEntry("xl/sharedStrings.xml"))
                zip.write(sharedStringsXml.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
                zip.write(sheetXml.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            return baos.toByteArray()
        }

        val validSst = """<?xml version="1.0" encoding="UTF-8"?><sst count="1"><si><t>微信支付账单明细</t></si></sst>"""
        val validSheet = """<?xml version="1.0" encoding="UTF-8"?><worksheet><sheetData><row r="1"><c r="A1" t="s"><v>0</v></c></row></sheetData></worksheet>"""

        val maliciousSheetXlsx = buildRawXlsx(
            sharedStringsXml = validSst,
            sheetXml = """<?xml version="1.0" encoding="UTF-8"?><!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><worksheet><sheetData/></worksheet>""",
        )
        assertThrows(IllegalArgumentException::class.java) {
            BillImportParser.parse(maliciousSheetXlsx, "Asia/Shanghai")
        }

        val maliciousSstXlsx = buildRawXlsx(
            sharedStringsXml = """<?xml version="1.0" encoding="UTF-8"?><!ENTITY xxe "evil"><sst count="0"></sst>""",
            sheetXml = validSheet,
        )
        assertThrows(IllegalArgumentException::class.java) {
            BillImportParser.parse(maliciousSstXlsx, "Asia/Shanghai")
        }

        val normalXlsx = buildMinimalXlsx(
            sharedStrings = listOf(
                "微信支付账单明细",
                "交易时间", "交易类型", "交易对方", "商品", "收/支", "金额(元)", "支付方式", "当前状态", "交易单号", "商户单号", "备注",
                "商户消费", "瑞幸咖啡", "拿铁", "支出", "¥19.90", "零钱", "支付成功", "wx_safe_001", "m1", "/",
            ),
            rows = listOf(
                listOf("s:0"),
                listOf("s:1", "s:2", "s:3", "s:4", "s:5", "s:6", "s:7", "s:8", "s:9", "s:10", "s:11"),
                listOf("n:46346.5", "s:12", "s:13", "s:14", "s:15", "s:16", "s:17", "s:18", "s:19", "s:20", "s:21"),
            ),
        )
        val doc = BillImportParser.parse(normalXlsx, "Asia/Shanghai")
        assertEquals(BillPlatform.WECHAT, doc.platform)
        assertEquals(1, doc.rows.size)
        assertEquals(1_990L, doc.rows[0].amountMinor)
    }

    private fun buildMinimalXlsx(
        sharedStrings: List<String>,
        rows: List<List<String>>,
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            zip.putNextEntry(ZipEntry("xl/sharedStrings.xml"))
            val sst = buildString {
                append("""<?xml version="1.0" encoding="UTF-8"?><sst count="${sharedStrings.size}">""")
                for (s in sharedStrings) {
                    val escaped = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                    append("<si><t>$escaped</t></si>")
                }
                append("</sst>")
            }
            zip.write(sst.toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            val sheet = buildString {
                append("""<?xml version="1.0" encoding="UTF-8"?><worksheet><sheetData>""")
                rows.forEachIndexed { rIdx, cols ->
                    val rNum = rIdx + 1
                    append("""<row r="$rNum">""")
                    cols.forEachIndexed { cIdx, spec ->
                        val colLetter = ('A' + cIdx)
                        val ref = "$colLetter$rNum"
                        if (spec.startsWith("s:")) {
                            append("""<c r="$ref" t="s"><v>${spec.removePrefix("s:")}</v></c>""")
                        } else {
                            append("""<c r="$ref"><v>${spec.removePrefix("n:")}</v></c>""")
                        }
                    }
                    append("</row>")
                }
                append("</sheetData></worksheet>")
            }
            zip.write(sheet.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return baos.toByteArray()
    }
}

package app.yuliang.core.importer

import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.TransactionType
import app.yuliang.core.model.TxSource
import app.yuliang.core.money.Money
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class BillPlatform { WECHAT, ALIPAY }

data class ParsedBillRow(
    val platform: BillPlatform,
    val txSource: TxSource,
    val type: TransactionType,
    val amountMinor: Long,
    val date: String,
    val occurredAt: Long,
    val counterparty: String,
    val goods: String,
    val note: String,
    val paymentInstrument: String,
    val externalId: String?,
    val suggestedCategoryName: String,
    val refundMark: RefundMark,
)

data class ParsedBillDocument(
    val platform: BillPlatform,
    val rows: List<ParsedBillRow>,
    val skippedNonCashCount: Int,
    val skippedStatusCount: Int,
    val invalidRowCount: Int,
    val refundRowCount: Int,
)

/**
 * 微信 XLSX / CSV 与支付宝新旧 CSV 统一解析引擎。
 */
object BillImportParser {

    private val DATETIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val WECHAT_PARTIAL_REFUND_REGEX = Regex("已退款[(（]?[¥￥]?\\s*(\\d+(?:\\.\\d{1,2})?)")

    fun parse(
        bytes: ByteArray,
        timeZone: String = LedgerDate.DEFAULT_TIME_ZONE,
    ): ParsedBillDocument {
        val zone = LedgerDate.requireSupportedTimeZone(timeZone)
        val rawRows = if (XlsxSheetReader.isXlsx(bytes)) {
            XlsxSheetReader.readFirstSheet(bytes)
        } else {
            CsvLineReader.parse(CsvLineReader.decodeText(bytes))
        }
        val platform = detectPlatform(rawRows)
            ?: throw IllegalArgumentException("无法识别为微信或支付宝账单文件")

        return when (platform) {
            BillPlatform.WECHAT -> parseWechat(rawRows, timeZone, zone)
            BillPlatform.ALIPAY -> parseAlipay(rawRows, zone)
        }
    }

    fun detectPlatform(rows: List<List<String>>): BillPlatform? {
        val head = rows.take(25)
        fun has(keyword: String) = head.any { row -> row.any { it.contains(keyword) } }
        return when {
            has("微信支付账单明细") || has("交易单号") -> BillPlatform.WECHAT
            has("交易订单号") || has("商家订单号") || has("交易号") -> BillPlatform.ALIPAY
            else -> null
        }
    }

    private fun parseWechat(
        rows: List<List<String>>,
        timeZone: String,
        zone: ZoneId,
    ): ParsedBillDocument {
        val headerIdx = rows.indexOfFirst { row ->
            val normalized = row.map(::normalizeHeader)
            normalized.any { it == "交易时间" } && normalized.any { it == "交易单号" }
        }
        require(headerIdx >= 0) { "未找到微信账单表头（交易时间 / 交易单号）" }

        val headers = rows[headerIdx].map(::normalizeHeader)
        fun col(prefix: String) = headers.indexOfFirst { it.startsWith(prefix) }

        val iTime = col("交易时间")
        val iCounterparty = col("交易对方")
        val iGoods = col("商品")
        val iInOut = col("收/支")
        val iAmount = col("金额")
        val iPayMethod = col("支付方式")
        val iStatus = col("当前状态")
        val iTradeNo = col("交易单号")
        val iNote = col("备注")

        val parsed = ArrayList<ParsedBillRow>()
        var skippedNonCash = 0
        var invalidRows = 0
        var refundCount = 0

        for (raw in rows.subList(headerIdx + 1, rows.size)) {
            if (raw.all { it.isBlank() }) continue
            fun cell(idx: Int) = if (idx in raw.indices) raw[idx].trim() else ""

            val type = when (cell(iInOut)) {
                "收入" -> TransactionType.INCOME
                "支出" -> TransactionType.EXPENSE
                else -> {
                    skippedNonCash++
                    continue
                }
            }

            val amountMinor = Money.parseFlexible(cell(iAmount))
            if (amountMinor == null || amountMinor <= 0L) {
                invalidRows++
                continue
            }

            val timeText = cell(iTime)
            val dateTime = XlsxSheetReader.parseExcelSerialDateTime(timeText, timeZone)
                ?: parseDateTimeText(timeText, zone)
            if (dateTime == null) {
                invalidRows++
                continue
            }

            val status = cell(iStatus)
            var refundMark = RefundMark.NONE
            if (status.contains("退款")) {
                refundCount++
                refundMark = when {
                    type == TransactionType.INCOME -> RefundMark.REFUND_INCOME
                    else -> {
                        val partialAmount = extractPartialRefundMinor(status)
                        if (partialAmount != null && partialAmount < amountMinor) {
                            RefundMark.PARTIAL_REFUNDED_EXPENSE
                        } else {
                            RefundMark.REFUNDED_EXPENSE
                        }
                    }
                }
            }

            val counterparty = cell(iCounterparty)
            val goods = cell(iGoods)
            val note = cell(iNote).takeIf { it.isNotEmpty() && it != "/" } ?: goods
            val tradeNo = cleanTradeNo(cell(iTradeNo))
            val suggestedCategory = CategoryClassifier.suggestCategoryName(
                type = type,
                alipayCategory = "",
                counterparty = counterparty,
                goods = goods,
                isRefundIncome = refundMark == RefundMark.REFUND_INCOME,
            )

            parsed.add(
                ParsedBillRow(
                    platform = BillPlatform.WECHAT,
                    txSource = TxSource.IMPORT_WECHAT,
                    type = type,
                    amountMinor = amountMinor,
                    date = dateTime.first,
                    occurredAt = dateTime.second,
                    counterparty = counterparty,
                    goods = goods,
                    note = note,
                    paymentInstrument = cell(iPayMethod),
                    externalId = tradeNo?.let { "WX:$it" },
                    suggestedCategoryName = suggestedCategory,
                    refundMark = refundMark,
                ),
            )
        }

        return ParsedBillDocument(
            platform = BillPlatform.WECHAT,
            rows = parsed,
            skippedNonCashCount = skippedNonCash,
            skippedStatusCount = 0,
            invalidRowCount = invalidRows,
            refundRowCount = refundCount,
        )
    }

    private fun parseAlipay(
        rows: List<List<String>>,
        zone: ZoneId,
    ): ParsedBillDocument {
        val headerIdx = rows.indexOfFirst { row ->
            val normalized = row.map(::normalizeHeader)
            normalized.any { it == "交易时间" || it == "交易创建时间" } &&
                normalized.any { it == "交易订单号" || it == "交易号" }
        }
        require(headerIdx >= 0) { "未找到支付宝账单表头（交易时间 / 交易订单号）" }

        val headers = rows[headerIdx].map(::normalizeHeader)
        fun colExact(name: String) = headers.indexOfFirst { it == name }
        fun colPrefix(prefix: String) = headers.indexOfFirst { it.startsWith(prefix) }

        val iTime = colExact("交易时间").takeIf { it >= 0 } ?: colPrefix("交易创建时间")
        val iPaidTime = colPrefix("付款时间")
        val iTradeNo = colExact("交易订单号").takeIf { it >= 0 } ?: colExact("交易号")
        val iCategory = colExact("交易分类")
        val iCounterparty = colPrefix("交易对方")
        val iGoods = colPrefix("商品")
        val iAmount = colPrefix("金额")
        val iInOut = colPrefix("收/支")
        val iStatus = colPrefix("交易状态")
        val iPayMethod = colPrefix("收/付款").takeIf { it >= 0 } ?: colPrefix("支付方式")
        val iNote = colPrefix("备注")

        val parsed = ArrayList<ParsedBillRow>()
        var skippedNonCash = 0
        var skippedStatus = 0
        var invalidRows = 0
        var refundCount = 0

        for (raw in rows.subList(headerIdx + 1, rows.size)) {
            if (raw.all { it.isBlank() }) continue
            fun cell(idx: Int) = if (idx in raw.indices) raw[idx].trim() else ""

            val inOut = cell(iInOut)
            val status = cell(iStatus)
            val type = when {
                inOut == "收入" -> TransactionType.INCOME
                inOut == "支出" -> TransactionType.EXPENSE
                status.contains("退款") -> TransactionType.INCOME
                else -> {
                    skippedNonCash++
                    continue
                }
            }

            var refundMark = RefundMark.NONE
            when {
                type == TransactionType.INCOME && status.contains("退款") -> {
                    refundMark = RefundMark.REFUND_INCOME
                    refundCount++
                }
                type == TransactionType.EXPENSE && status == "交易关闭" -> {
                    refundMark = RefundMark.REFUNDED_EXPENSE
                    refundCount++
                }
                !(status.contains("成功") || status.contains("已到账")) -> {
                    skippedStatus++
                    continue
                }
            }

            val amountMinor = Money.parseFlexible(cell(iAmount))
            if (amountMinor == null || amountMinor <= 0L) {
                invalidRows++
                continue
            }

            val dateTime = parseDateTimeText(cell(iPaidTime), zone)
                ?: parseDateTimeText(cell(iTime), zone)
            if (dateTime == null) {
                invalidRows++
                continue
            }

            val counterparty = cell(iCounterparty)
            val goods = cell(iGoods)
            val note = cell(iNote).takeIf { it.isNotEmpty() && it != "/" } ?: goods
            val tradeNo = cleanTradeNo(cell(iTradeNo))
            val alipayCat = if (iCategory >= 0) cell(iCategory) else ""
            val suggestedCategory = CategoryClassifier.suggestCategoryName(
                type = type,
                alipayCategory = alipayCat,
                counterparty = counterparty,
                goods = goods,
                isRefundIncome = refundMark == RefundMark.REFUND_INCOME,
            )

            parsed.add(
                ParsedBillRow(
                    platform = BillPlatform.ALIPAY,
                    txSource = TxSource.IMPORT_ALIPAY,
                    type = type,
                    amountMinor = amountMinor,
                    date = dateTime.first,
                    occurredAt = dateTime.second,
                    counterparty = counterparty,
                    goods = goods,
                    note = note,
                    paymentInstrument = cell(iPayMethod),
                    externalId = tradeNo?.let { "ALI:$it" },
                    suggestedCategoryName = suggestedCategory,
                    refundMark = refundMark,
                ),
            )
        }

        return ParsedBillDocument(
            platform = BillPlatform.ALIPAY,
            rows = parsed,
            skippedNonCashCount = skippedNonCash,
            skippedStatusCount = skippedStatus,
            invalidRowCount = invalidRows,
            refundRowCount = refundCount,
        )
    }

    private fun normalizeHeader(raw: String): String =
        raw.replace("（", "(").replace("）", ")").replace(" ", "").trim()

    private fun cleanTradeNo(raw: String): String? =
        raw.replace("\t", "").trim().takeIf { it.isNotEmpty() && it != "/" }

    private fun extractPartialRefundMinor(status: String): Long? {
        val raw = WECHAT_PARTIAL_REFUND_REGEX.find(status)?.groupValues?.get(1) ?: return null
        return Money.parseFlexible(raw)
    }

    private fun parseDateTimeText(text: String, zone: ZoneId): Pair<String, Long>? {
        val clean = text.trim()
        if (clean.isEmpty()) return null
        return try {
            val ldt = LocalDateTime.parse(clean, DATETIME_FORMATTER)
            val zoned = ldt.atZone(zone)
            LedgerDate.format(zoned.toLocalDate()) to zoned.toInstant().toEpochMilli()
        } catch (_: Exception) {
            null
        }
    }
}

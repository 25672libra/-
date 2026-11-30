package app.yuliang.core.capture

import app.yuliang.core.model.CaptureChannel
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money

/**
 * 纯 JVM 无障碍支付页与微信好友转账页解析器：
 * - 兼容微信 8.0.52+ 隐藏节点（不丢弃 visibleToUser == false 与 contentDescription 文本）；
 * - 严格区分「支付成功/完成页」与「收银台/待付款/输密页」，杜绝未完成交易提前入账；
 * - 严格拦截历史账单详情页，避免用户翻看账单时重复记账；
 * - 补齐微信好友私聊转账（通知通道无金额）场景：发起转账记支出、自己收款入账进 ASK。
 */
object AccessibilityCaptureParser {

    val SUPPORTED_PACKAGES: Set<String> = setOf(
        NotificationCaptureParser.PKG_WECHAT,
        NotificationCaptureParser.PKG_ALIPAY,
        NotificationCaptureParser.PKG_UNIONPAY,
    )

    private const val DEDUP_BUCKET_MILLIS: Long = 10_000L

    private val CASHIER_OR_UNFINISHED_MARKERS = listOf(
        "请输入支付密码", "输入支付密码", "输入密码", "确认支付", "确认付款", "立即支付", "立即付款",
        "去支付", "去付款", "待付款", "待支付", "等待付款", "确认交易", "使用指纹", "指纹支付",
        "验证指纹", "面容支付", "刷脸支付", "免密开通", "更换付款方式", "选择付款方式",
        "支付失败", "付款失败", "交易失败", "余额不足", "交易关闭", "已取消", "未支付",
        "忘记密码", "转账金额", "添加转账说明",
    )

    private val HISTORICAL_BILL_DETAIL_MARKERS = listOf(
        "账单详情", "对此订单有疑惑", "对此订单有疑问",
        "查看往来记录", "定位到聊天位置", "交易单号", "商户单号", "订单号",
    )

    private val WECHAT_PAY_SUCCESS_CLASSES = listOf(
        "WalletPaidOrderUI",
        "WalletPayResultUI",
    )

    private val WECHAT_TRANSFER_OUT_CLASSES = listOf(
        "RemittanceResultNewUI",
        "RemittanceResultUI",
    )

    private val WECHAT_PAY_SUCCESS_MARKERS = listOf(
        "支付成功", "付款成功", "向商家付款成功",
    )

    private val WECHAT_TRANSFER_OUT_MARKERS = listOf(
        "待朋友收款", "待对方收款", "待对方确认收款", "转账成功", "已发起转账",
    )

    private val WECHAT_TRANSFER_IN_MARKERS = listOf(
        "已收钱", "你已收款", "已存入零钱", "已存入你的零钱", "收款成功",
    )

    private val WECHAT_TRANSFER_OTHER_RECEIVED_MARKERS = listOf(
        "对方已收钱", "朋友已收钱", "已被接收", "已收款，资金已存入对方零钱",
    )

    private val WECHAT_CONVERSATION_UI_MARKERS = listOf(
        "按住 说话", "切换到按住说话", "切换到键盘", "更多功能按钮", "聊天信息", "发送消息",
    )

    private val ALIPAY_SUCCESS_MARKERS = listOf(
        "支付成功", "付款成功", "转账成功", "扣款成功",
    )

    private val ALIPAY_INCOME_MARKERS = listOf(
        "收款成功", "已收款", "已存入余额", "已转入余额",
    )

    private val UNIONPAY_SUCCESS_MARKERS = listOf(
        "支付成功", "付款成功", "交易成功",
    )

    private val DISCOUNT_OR_BALANCE_HINTS = listOf(
        "优惠", "立减", "满减", "原价", "余额", "可用额度", "积分", "奖励金", "立省", "折扣", "抵扣", "红包抵扣",
    )

    private val NON_MERCHANT_TOKENS = setOf(
        "支付成功", "付款成功", "转账成功", "交易成功", "收款成功", "已收钱", "你已收款",
        "完成", "返回", "关闭", "确定", "知道了", "查看详情", "查看账单", "查看零钱",
        "微信支付", "支付宝", "云闪付", "付款方式", "支付方式", "收款方", "收款人",
        "商户", "商户全称", "交易时间", "支付时间", "优惠", "已优惠", "广告",
        "待朋友收款", "待对方收款", "待对方确认收款", "已存入零钱", "已存入你的零钱",
        "更多服务", "摇优惠", "领券", "去看看", "立即领取", "关注公众号",
        "零钱", "微信零钱", "零钱通", "花呗", "余额宝", "账户余额",
    )

    private val CURRENCY_AMOUNT_REGEX = Regex("(?:人民币|RMB|CNY|[¥￥])\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)", RegexOption.IGNORE_CASE)
    private val PURE_DECIMAL_REGEX = Regex("^(\\d[\\d,]*\\.\\d{2})$")
    private val YUAN_REGEX = Regex("^(\\d[\\d,]*(?:\\.\\d{1,2})?)\\s*元$")
    private val PAY_METHOD_LABELS = setOf("付款方式", "支付方式", "扣款方式", "扣款账户", "付款账户")
    private val COUNTERPARTY_LABELS = setOf("收款方", "收款人", "交易对方", "商户名称", "商户全称", "收款商户", "商家", "对方")

    fun isSupportedPackage(packageName: String): Boolean = packageName in SUPPORTED_PACKAGES

    fun parse(snapshot: AccessibilityScreenSnapshot): ParsedCapture? {
        if (!isSupportedPackage(snapshot.packageName)) return null
        val tokens = collectNormalizedTokens(snapshot.nodes)
        if (tokens.isEmpty()) return null

        val combined = tokens.joinToString("\n")
        if (isCashierOrUnfinished(combined)) return null
        if (isHistoricalBillDetail(combined)) return null

        return when (snapshot.packageName) {
            NotificationCaptureParser.PKG_WECHAT -> parseWechat(snapshot, tokens, combined)
            NotificationCaptureParser.PKG_ALIPAY -> parseAlipay(snapshot, tokens, combined)
            NotificationCaptureParser.PKG_UNIONPAY -> parseUnionPay(snapshot, tokens, combined)
            else -> null
        }
    }

    private fun parseWechat(
        snapshot: AccessibilityScreenSnapshot,
        tokens: List<String>,
        combined: String,
    ): ParsedCapture? {
        val windowClass = snapshot.windowClassName
        // 严防微信聊天主窗口（LauncherUI）内浏览历史转账气泡时误触发记账
        if (windowClass.contains("LauncherUI", ignoreCase = true) ||
            WECHAT_CONVERSATION_UI_MARKERS.any { combined.contains(it) }
        ) {
            return null
        }

        // 1. 微信好友私聊转账：发起转账成功页
        val isTransferOut = WECHAT_TRANSFER_OUT_CLASSES.any { windowClass.contains(it, ignoreCase = true) } ||
            WECHAT_TRANSFER_OUT_MARKERS.any { combined.contains(it) }
        if (isTransferOut) {
            val amountMinor = extractPrimaryAmountMinor(tokens) ?: return null
            val counterparty = extractTransferCounterparty(tokens, combined, fallback = "微信好友转账")
            val instrument = extractInstrumentFromTokens(tokens, combined, defaultInstrument = "微信零钱")
            val last4 = NotificationCaptureParser.extractCardLast4(instrument)
            return buildA11yParsed(
                snapshot = snapshot,
                type = TransactionType.EXPENSE,
                amountMinor = amountMinor,
                counterparty = counterparty,
                note = "微信转账给$counterparty",
                paymentInstrument = instrument,
                matchedRule = "a11y.wechat.transfer.out",
                cardLast4 = last4,
            )
        }

        // 2. 微信好友私聊转账：自己实时收款成功页（拦截“对方已收钱”的历史查看页）
        val isOtherReceived = WECHAT_TRANSFER_OTHER_RECEIVED_MARKERS.any { combined.contains(it) }
        val isTransferIn = !isOtherReceived && WECHAT_TRANSFER_IN_MARKERS.any { combined.contains(it) }
        if (isTransferIn) {
            val amountMinor = extractPrimaryAmountMinor(tokens) ?: return null
            val counterparty = extractTransferCounterparty(tokens, combined, fallback = "微信好友收款")
            return buildA11yParsed(
                snapshot = snapshot,
                type = TransactionType.INCOME,
                amountMinor = amountMinor,
                counterparty = counterparty,
                note = "微信收款：$counterparty",
                paymentInstrument = "微信零钱",
                matchedRule = "a11y.wechat.transfer.in",
                needsAsk = true,
            )
        }

        // 3. 微信普通扫码/商户支付成功页
        val isPaySuccess = WECHAT_PAY_SUCCESS_CLASSES.any { windowClass.contains(it, ignoreCase = true) } ||
            WECHAT_PAY_SUCCESS_MARKERS.any { combined.contains(it) }
        if (!isPaySuccess) return null

        val amountMinor = extractPrimaryAmountMinor(tokens) ?: return null
        val counterparty = extractPaySuccessCounterparty(tokens, combined, fallback = "微信支付")
        val instrument = extractInstrumentFromTokens(tokens, combined, defaultInstrument = "微信支付")
        val last4 = NotificationCaptureParser.extractCardLast4(instrument)

        return buildA11yParsed(
            snapshot = snapshot,
            type = TransactionType.EXPENSE,
            amountMinor = amountMinor,
            counterparty = counterparty,
            note = "微信支付成功：$counterparty",
            paymentInstrument = instrument,
            matchedRule = "a11y.wechat.pay.success",
            cardLast4 = last4,
        )
    }

    private fun parseAlipay(
        snapshot: AccessibilityScreenSnapshot,
        tokens: List<String>,
        combined: String,
    ): ParsedCapture? {
        val isSuccessExpense = ALIPAY_SUCCESS_MARKERS.any { combined.contains(it) }
        val isSuccessIncome = !isSuccessExpense && ALIPAY_INCOME_MARKERS.any { combined.contains(it) }
        if (!isSuccessExpense && !isSuccessIncome) return null

        val amountMinor = extractPrimaryAmountMinor(tokens) ?: return null
        val isTransfer = combined.contains("转账成功")
        val counterparty = if (isTransfer) {
            extractTransferCounterparty(tokens, combined, fallback = "支付宝转账")
        } else {
            extractPaySuccessCounterparty(
                tokens,
                combined,
                fallback = if (isSuccessIncome) "支付宝收款" else "支付宝付款",
            )
        }
        val instrument = extractInstrumentFromTokens(tokens, combined, defaultInstrument = "支付宝")
        val last4 = NotificationCaptureParser.extractCardLast4(instrument)

        return buildA11yParsed(
            snapshot = snapshot,
            type = if (isSuccessIncome) TransactionType.INCOME else TransactionType.EXPENSE,
            amountMinor = amountMinor,
            counterparty = counterparty,
            note = if (isSuccessIncome) "支付宝收款：$counterparty" else "支付宝支付成功：$counterparty",
            paymentInstrument = instrument,
            matchedRule = when {
                isSuccessIncome -> "a11y.alipay.income"
                isTransfer -> "a11y.alipay.transfer.out"
                else -> "a11y.alipay.pay.success"
            },
            needsAsk = isSuccessIncome,
            cardLast4 = last4,
        )
    }

    private fun parseUnionPay(
        snapshot: AccessibilityScreenSnapshot,
        tokens: List<String>,
        combined: String,
    ): ParsedCapture? {
        if (UNIONPAY_SUCCESS_MARKERS.none { combined.contains(it) }) return null
        val amountMinor = extractPrimaryAmountMinor(tokens) ?: return null
        val counterparty = extractPaySuccessCounterparty(tokens, combined, fallback = "云闪付商户")
        val instrument = extractInstrumentFromTokens(tokens, combined, defaultInstrument = "云闪付")
        val last4 = NotificationCaptureParser.extractCardLast4(instrument)

        return buildA11yParsed(
            snapshot = snapshot,
            type = TransactionType.EXPENSE,
            amountMinor = amountMinor,
            counterparty = counterparty,
            note = "云闪付支付成功：$counterparty",
            paymentInstrument = instrument,
            matchedRule = "a11y.unionpay.pay.success",
            cardLast4 = last4,
        )
    }

    private fun buildA11yParsed(
        snapshot: AccessibilityScreenSnapshot,
        type: TransactionType,
        amountMinor: Long,
        counterparty: String,
        note: String,
        paymentInstrument: String,
        matchedRule: String,
        needsAsk: Boolean = false,
        cardLast4: String? = null,
    ): ParsedCapture {
        val bucket = snapshot.capturedAtMillis / DEDUP_BUCKET_MILLIS
        val seed = "a11y|${snapshot.packageName}|$matchedRule|${type.name}|$amountMinor|$counterparty|$bucket"
        return ParsedCapture(
            type = type,
            amountMinor = amountMinor,
            occurredAt = snapshot.capturedAtMillis,
            counterparty = counterparty.trim().take(120),
            note = note.trim().take(1000),
            paymentInstrument = paymentInstrument.trim().take(120),
            matchedRule = matchedRule,
            sourceGroup = CaptureSourceGroup.PAYMENT_APP,
            sourcePackage = snapshot.packageName,
            sourceChannel = CaptureChannel.A11Y,
            isRefund = false,
            needsAsk = needsAsk,
            cardLast4 = cardLast4,
            dedupKey = NotificationCaptureParser.sha256Prefix16(seed),
        )
    }

    /**
     * 收集所有非空节点文本与 contentDescription（保留 visibleToUser == false 以兼容微信 8.0.52+ 隐藏节点）。
     */
    private fun collectNormalizedTokens(nodes: List<AccessibilityNodeSnapshot>): List<String> {
        val result = ArrayList<String>(nodes.size)
        for (node in nodes) {
            val candidates = listOf(node.text, node.contentDescription)
            for (raw in candidates) {
                val cleaned = raw.trim()
                if (cleaned.isEmpty()) continue
                for (line in cleaned.lineSequence()) {
                    val item = line.trim()
                    if (item.isNotEmpty() && result.lastOrNull() != item) {
                        result.add(item)
                    }
                }
            }
        }
        return result
    }

    private fun isCashierOrUnfinished(combined: String): Boolean {
        return CASHIER_OR_UNFINISHED_MARKERS.any { combined.contains(it) }
    }

    private fun isHistoricalBillDetail(combined: String): Boolean {
        return HISTORICAL_BILL_DETAIL_MARKERS.any { combined.contains(it) }
    }

    /**
     * 提取主支付金额：
     * 1. 优先找带 ¥/￥/人民币 且非优惠/余额上下文的节点；
     * 2. 次优找紧跟在纯符号 "¥"/"￥" 后的独立数字节点（常见于微信/支付宝拆分 TextView）；
     * 3. 再次找独立两位小数或 "XX.XX元" 节点。
     */
    internal fun extractPrimaryAmountMinor(tokens: List<String>): Long? {
        for (token in tokens) {
            if (isDiscountOrBalanceContext(token)) continue
            val m = CURRENCY_AMOUNT_REGEX.find(token)
            if (m != null) {
                parsePositiveMinor(m.groupValues[1])?.let { return it }
            }
        }

        for (i in 0 until tokens.size - 1) {
            if (tokens[i] == "¥" || tokens[i] == "￥") {
                val next = tokens[i + 1]
                if (!isDiscountOrBalanceContext(next)) {
                    val cleaned = next.removeSuffix("元").trim()
                    parsePositiveMinor(cleaned)?.let { return it }
                }
            }
        }

        for (i in tokens.indices) {
            val token = tokens[i]
            if (isDiscountOrBalanceContext(token)) continue
            val prev = tokens.getOrNull(i - 1).orEmpty()
            if (isDiscountOrBalanceContext(prev)) continue

            PURE_DECIMAL_REGEX.find(token)?.groupValues?.getOrNull(1)?.let {
                parsePositiveMinor(it)?.let { minor -> return minor }
            }
            YUAN_REGEX.find(token)?.groupValues?.getOrNull(1)?.let {
                parsePositiveMinor(it)?.let { minor -> return minor }
            }
        }

        return null
    }

    private fun extractTransferCounterparty(
        tokens: List<String>,
        combined: String,
        fallback: String,
    ): String {
        extractValueAfterLabel(tokens, COUNTERPARTY_LABELS)?.let { return it }

        Regex("向([^\\s，,。：:¥￥]{1,24}?)(?:转账|付款)").find(combined)
            ?.groupValues?.getOrNull(1)?.trim()?.let { candidate ->
                if (isPlausibleMerchant(candidate)) return candidate
            }

        Regex("待([^\\s，,。：:¥￥]{1,20}?)(?:确认)?收款").find(combined)
            ?.groupValues?.getOrNull(1)?.trim()?.let { candidate ->
                if (candidate != "朋友" && candidate != "对方" && isPlausibleMerchant(candidate)) {
                    return candidate
                }
            }

        Regex("收到([^\\s，,。：:¥￥]{1,20}?)的转账").find(combined)
            ?.groupValues?.getOrNull(1)?.trim()?.let { candidate ->
                if (isPlausibleMerchant(candidate)) return candidate
            }

        return findFirstPlausibleMerchantToken(tokens) ?: fallback
    }

    private fun extractPaySuccessCounterparty(
        tokens: List<String>,
        combined: String,
        fallback: String,
    ): String {
        extractValueAfterLabel(tokens, COUNTERPARTY_LABELS)?.let { return it }

        Regex("向([^\\s，,。：:¥￥]{1,24}?)(?:付款|支付)").find(combined)
            ?.groupValues?.getOrNull(1)?.trim()?.let { candidate ->
                if (isPlausibleMerchant(candidate)) return candidate
            }

        val successIdx = tokens.indexOfFirst { t ->
            WECHAT_PAY_SUCCESS_MARKERS.any { t.contains(it) } ||
                ALIPAY_SUCCESS_MARKERS.any { t.contains(it) } ||
                UNIONPAY_SUCCESS_MARKERS.any { t.contains(it) }
        }
        if (successIdx >= 0) {
            for (i in (successIdx + 1) until minOf(tokens.size, successIdx + 6)) {
                val candidate = tokens[i]
                if (isPlausibleMerchant(candidate)) return candidate.take(60)
            }
        }

        return findFirstPlausibleMerchantToken(tokens) ?: fallback
    }

    private fun extractInstrumentFromTokens(
        tokens: List<String>,
        combined: String,
        defaultInstrument: String,
    ): String {
        extractValueAfterLabel(tokens, PAY_METHOD_LABELS)?.let { value ->
            return NotificationCaptureParser.extractPaymentInstrument(value, defaultInstrument = value)
        }
        return NotificationCaptureParser.extractPaymentInstrument(combined, defaultInstrument = defaultInstrument)
    }

    private fun extractValueAfterLabel(tokens: List<String>, labels: Set<String>): String? {
        for (i in tokens.indices) {
            val token = tokens[i]
            for (label in labels) {
                if (token.startsWith("$label:") || token.startsWith("$label：")) {
                    val value = token.substring(label.length + 1).trim()
                    if (value.isNotEmpty() && !value.startsWith("¥") && !value.startsWith("￥")) {
                        return value.take(60)
                    }
                }
            }
            if (token in labels) {
                val next = tokens.getOrNull(i + 1)?.trim().orEmpty()
                if (next.isNotEmpty() && next !in NON_MERCHANT_TOKENS && !next.startsWith("¥") && !next.startsWith("￥")) {
                    return next.take(60)
                }
            }
        }
        return null
    }

    private fun findFirstPlausibleMerchantToken(tokens: List<String>): String? {
        for (token in tokens) {
            if (isPlausibleMerchant(token)) return token.take(60)
        }
        return null
    }

    private fun isPlausibleMerchant(token: String): Boolean {
        val s = token.trim()
        if (s.length !in 2..36) return false
        if (s in NON_MERCHANT_TOKENS) return false
        if (s in PAY_METHOD_LABELS || s in COUNTERPARTY_LABELS) return false
        if (s.startsWith("¥") || s.startsWith("￥")) return false
        if (PURE_DECIMAL_REGEX.matches(s) || YUAN_REGEX.matches(s)) return false
        if (isDiscountOrBalanceContext(s)) return false
        if (s.contains("202") && s.contains(":")) return false
        if (Regex("^\\d{4}[-/]\\d{2}[-/]\\d{2}").containsMatchIn(s)) return false
        if (s.contains("储蓄卡") || s.contains("信用卡") || s.contains("借记卡")) return false
        return true
    }

    private fun isDiscountOrBalanceContext(token: String): Boolean =
        DISCOUNT_OR_BALANCE_HINTS.any { token.contains(it) }

    private fun parsePositiveMinor(raw: String): Long? {
        val minor = Money.parseFlexible(raw) ?: return null
        return minor.takeIf { it in 1L..Money.MAX_MINOR }
    }
}

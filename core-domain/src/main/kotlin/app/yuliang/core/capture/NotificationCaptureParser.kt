package app.yuliang.core.capture

import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * 纯 JVM 通知规则与解析引擎：
 * 覆盖微信（支付凭证/收款/零钱通/红包/退款）、支付宝、云闪付、主流电商（淘宝/京东/美团/拼多多/抖音）
 * 以及 15 家主流银行 App 动账推送，严格拦截营销/验证码/物流/余额查询/未支付与失败通知。
 */
object NotificationCaptureParser {

    const val PKG_WECHAT = "com.tencent.mm"
    const val PKG_ALIPAY = "com.eg.android.AlipayGphone"
    const val PKG_UNIONPAY = "com.unionpay"

    private val ECOMMERCE_PACKAGES: Map<String, Pair<String, String>> = mapOf(
        "com.taobao.taobao" to ("taobao" to "淘宝"),
        "com.jingdong.app.mall" to ("jd" to "京东"),
        "com.sankuai.meituan" to ("meituan" to "美团"),
        "com.sankuai.meituan.takeoutnew" to ("meituan" to "美团外卖"),
        "com.xunmeng.pinduoduo" to ("pdd" to "拼多多"),
        "com.ss.android.ugc.aweme" to ("douyin" to "抖音"),
    )

    private data class BankProfile(
        val code: String,
        val displayName: String,
    )

    private val BANK_PACKAGES: Map<String, BankProfile> = mapOf(
        "com.icbc" to BankProfile("icbc", "工商银行"),
        "com.android.bankabc" to BankProfile("abc", "农业银行"),
        "com.chinamworld.bocmbci" to BankProfile("boc", "中国银行"),
        "com.chinamworld.main" to BankProfile("ccb", "建设银行"),
        "com.bankcomm.Bankcomm" to BankProfile("bocom", "交通银行"),
        "cmb.pb" to BankProfile("cmb", "招商银行"),
        "com.cmbchina.ccd.pluto.cmbActivity" to BankProfile("cmb", "招商银行"),
        "com.yitong.mbank.psbc" to BankProfile("psbc", "邮储银行"),
        "com.pingan.paces.ccms" to BankProfile("pab", "平安银行"),
        "com.pingan.pocketbank" to BankProfile("pab", "平安银行"),
        "cn.com.spdb.mobilebank.per" to BankProfile("spdb", "浦发银行"),
        "com.ecitic.bank.mobile" to BankProfile("citic", "中信银行"),
        "com.cebbank.mobile.cemb" to BankProfile("ceb", "光大银行"),
        "cn.com.cmbc.newmbank" to BankProfile("cmbc", "民生银行"),
        "com.cib.cibmb" to BankProfile("cib", "兴业银行"),
        "com.cgbchina.xpt" to BankProfile("cgb", "广发银行"),
        "com.hxb.mobile.client" to BankProfile("hxb", "华夏银行"),
    )

    private val VERIFICATION_NOISE = listOf(
        "验证码", "动态密码", "校验码", "登录提醒", "安全验证", "设备登录", "登录验证",
    )

    private val MARKETING_NOISE = listOf(
        "优惠券", "立减金", "满减", "限时", "秒杀", "抽奖", "特惠", "专享", "免费领",
        "积分兑换", "理财推荐", "年化", "预批额度", "额度提升", "可借", "借款", "贷款",
        "账单已出", "账单提醒", "还款提醒", "本期应还", "最低还款", "直播间", "大促", "狂欢", "邀您", "福利",
    )

    private val LOGISTICS_NOISE = listOf(
        "已发货", "正在派送", "已签收", "快递", "驿站", "骑手已接单", "骑手正在",
        "预计送达", "已出库", "已揽收", "物流", "包裹",
    )

    private val FAILURE_OR_UNPAID_NOISE = listOf(
        "待支付", "未支付", "待付款", "尚未支付", "请尽快付款", "支付失败", "交易失败",
        "扣款失败", "付款失败", "余额不足", "交易取消", "已取消", "订单关闭",
        "超时未付", "密码错误", "支付未完成", "付款未完成", "待确认付款",
    )

    private val BALANCE_CLAUSE_REGEX = Regex(
        "(?:当前|可用|活期|账户|卡内|剩余)?(?:余额|可用额度|应还金额|本期应还|账单总额)[为是：:\\s]*(?:人民币|RMB|CNY|[¥￥])?\\s*\\d[\\d,]*(?:\\.\\d{1,2})?\\s*元?",
        RegexOption.IGNORE_CASE,
    )

    private val ACTION_AMOUNT_REGEX = Regex(
        "(?:支出|消费|付款|实付|支付|扣款|扣费|转出|汇出|收入|收款|入账|转入|到账|存入|领取|收到|退回|退款|冲正)[了为是：:\\s]*(?:人民币|RMB|CNY|[¥￥])?\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)\\s*元?",
        RegexOption.IGNORE_CASE,
    )

    private val CURRENCY_SYMBOL_AMOUNT_REGEX = Regex(
        "(?:人民币|RMB|CNY|[¥￥])\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)",
        RegexOption.IGNORE_CASE,
    )

    private val YUAN_AMOUNT_REGEX = Regex("(\\d[\\d,]*(?:\\.\\d{1,2})?)\\s*元")

    private val CARD_LAST4_PATTERNS = listOf(
        Regex("(?:尾号|末四位|卡号|账户|\\*|\\*\\*\\*\\*)\\s*[（(]?(\\d{4})[)）]?"),
        Regex("(?:储蓄卡|信用卡|借记卡|贷记卡|银行卡)[（(]?(\\d{4})[)）]?"),
        Regex("\\((\\d{4})\\)"),
    )

    private val REFUND_KEYWORDS = listOf(
        "退款到账", "退款通知", "已退款", "退款成功", "收到一笔退款", "退回零钱", "已退回", "退款入账", "冲正",
    )

    private val TRANSACTION_ACTION_KEYWORDS = listOf(
        "支出", "消费", "付款", "支付", "扣款", "扣费", "转出",
        "收入", "收款", "入账", "转入", "到账", "存入", "退款", "退回", "实付",
    )

    private val WECHAT_SYSTEM_TITLES = setOf("微信支付", "微信收款助手", "零钱通", "服务通知")

    private val WECHAT_EXPENSE_KEYWORDS = listOf(
        "微信支付凭证", "付款金额", "已支付", "支付成功", "付款成功", "扣款成功", "扣费成功", "免密支付", "向", "消费",
    )

    private val WECHAT_INCOME_KEYWORDS = listOf(
        "收款到账", "二维码收款", "收款通知", "已存入零钱", "转账到账", "收到转账", "向你转账", "收益到账", "已收款",
    )

    private val ALIPAY_EXPENSE_KEYWORDS = listOf(
        "支付成功", "付款成功", "已成功向", "消费", "扣款", "花呗", "余额宝付款", "自动扣款", "免密扣款", "付款",
    )

    private val ALIPAY_INCOME_KEYWORDS = listOf(
        "收款", "到账", "转入", "收到一笔转账", "余额宝收益", "入账", "向你转了",
    )

    private val BANK_EXPENSE_KEYWORDS = listOf(
        "支出", "消费", "快捷支付", "代扣", "转出", "扣款", "扣费", "网上支付", "财付通", "支付宝", "付款", "取现", "POS",
    )

    private val BANK_INCOME_KEYWORDS = listOf(
        "收入", "入账", "转入", "工资", "代发", "结息", "到账", "存入", "收款", "汇入",
    )

    private val ECOMMERCE_EXPENSE_KEYWORDS = listOf(
        "支付成功", "付款成功", "实付", "扣款成功", "下单并支付", "已付款", "购买成功",
    )

    private val PAY_METHOD_REGEX = Regex(
        "(?:付款方式|支付方式|扣款账户|扣款方式|交易方式)[：:\\s]+([^\\n，,；;]+)",
    )

    private val COUNTERPARTY_LABEL_REGEX = Regex(
        "(?:收款方|交易对方|商户名称|收款商户|消费商户|商户|商家|店铺|对方户名|对方)[：:\\s]+([^\\n，,；;]+)",
    )

    fun isSupportedPackage(packageName: String): Boolean =
        packageName == PKG_WECHAT ||
            packageName == PKG_ALIPAY ||
            packageName == PKG_UNIONPAY ||
            packageName in ECOMMERCE_PACKAGES ||
            packageName in BANK_PACKAGES

    fun parse(input: NotificationInput): ParsedCapture? {
        if (!isSupportedPackage(input.packageName)) return null
        val title = input.title.trim()
        val text = input.text.trim()
        val extra = input.extraText.trim()
        val combined = listOf(title, text, extra).filter { it.isNotEmpty() }.joinToString("\n")
        if (combined.isBlank()) return null

        if (isGlobalNoise(combined)) return null

        return when {
            input.packageName == PKG_WECHAT -> parseWechat(input, title, combined)
            input.packageName == PKG_ALIPAY -> parseAlipay(input, title, combined)
            input.packageName == PKG_UNIONPAY -> parseUnionPay(input, combined)
            input.packageName in ECOMMERCE_PACKAGES -> parseEcommerce(input, title, combined)
            input.packageName in BANK_PACKAGES -> parseBank(input, combined)
            else -> null
        }
    }

    internal fun isGlobalNoise(combined: String): Boolean {
        if (VERIFICATION_NOISE.any { combined.contains(it) }) return true
        if (FAILURE_OR_UNPAID_NOISE.any { combined.contains(it) }) return true
        if (LOGISTICS_NOISE.any { combined.contains(it) }) return true

        val isRealRedPacketDeposit = (combined.contains("红包") &&
            (combined.contains("已存入零钱") || combined.contains("领取了") || combined.contains("收到") || combined.contains("到账")))
        if (!isRealRedPacketDeposit && MARKETING_NOISE.any { combined.contains(it) }) return true

        val isPureBalanceQuery = (combined.contains("余额查询") || combined.contains("账户余额查询") ||
            (combined.contains("当前余额") && TRANSACTION_ACTION_KEYWORDS.none { combined.contains(it) }))
        if (isPureBalanceQuery) return true

        return false
    }

    private fun parseWechat(
        input: NotificationInput,
        title: String,
        combined: String,
    ): ParsedCapture? {
        // 严防普通好友聊天消息误报
        val isWechatSystemMsg = title in WECHAT_SYSTEM_TITLES ||
            combined.contains("微信支付凭证") ||
            combined.contains("微信收款助手") ||
            combined.contains("二维码收款") ||
            combined.contains("退款到账") ||
            combined.contains("已存入零钱") ||
            combined.contains("零钱通") ||
            combined.contains("[微信红包]") ||
            (combined.contains("微信红包") && (combined.contains("已存入") || combined.contains("领取") || combined.contains("到账")))
        if (!isWechatSystemMsg) return null

        // 零钱通内部划转不算账本收支
        if (combined.contains("零钱通") &&
            (combined.contains("零钱转入零钱通") || combined.contains("零钱通转出到零钱") || combined.contains("转入零钱通成功"))
        ) {
            return null
        }

        val amountMinor = extractAmountMinor(combined) ?: return null

        // 1. 微信退款
        if (REFUND_KEYWORDS.any { combined.contains(it) }) {
            val counterparty = extractCounterparty(combined, fallback = "微信退款")
            val instrument = extractPaymentInstrument(combined, defaultInstrument = "微信零钱")
            return buildParsed(
                input = input,
                type = TransactionType.INCOME,
                amountMinor = amountMinor,
                counterparty = counterparty,
                note = firstNonBlankLine(combined),
                paymentInstrument = instrument,
                matchedRule = "wechat.refund",
                sourceGroup = CaptureSourceGroup.PAYMENT_APP,
                isRefund = true,
            )
        }

        // 2. 微信红包 / 不确定收入 -> 强制 ASK
        val isRedPacket = combined.contains("微信红包") ||
            Regex("(?:收到|领取|拆开).{0,12}红包").containsMatchIn(combined)
        if (isRedPacket && (combined.contains("已存入") || combined.contains("到账") || combined.contains("领取") || combined.contains("收到"))) {
            val sender = extractRedPacketSender(title, combined)
            return buildParsed(
                input = input,
                type = TransactionType.INCOME,
                amountMinor = amountMinor,
                counterparty = sender,
                note = firstNonBlankLine(combined),
                paymentInstrument = "微信零钱",
                matchedRule = "wechat.redpacket",
                sourceGroup = CaptureSourceGroup.PAYMENT_APP,
                needsAsk = true,
            )
        }

        // 3. 零钱通专项
        if (combined.contains("零钱通")) {
            val isExpense = combined.contains("支付") || combined.contains("付款") || combined.contains("消费") || combined.contains("扣款")
            val isIncome = combined.contains("收益") || combined.contains("到账") || combined.contains("入账")
            if (isExpense && !combined.contains("收益")) {
                val counterparty = extractCounterparty(combined, fallback = "微信支付")
                return buildParsed(
                    input = input,
                    type = TransactionType.EXPENSE,
                    amountMinor = amountMinor,
                    counterparty = counterparty,
                    note = firstNonBlankLine(combined),
                    paymentInstrument = "零钱通",
                    matchedRule = "wechat.lqt.expense",
                    sourceGroup = CaptureSourceGroup.PAYMENT_APP,
                )
            }
            if (isIncome) {
                return buildParsed(
                    input = input,
                    type = TransactionType.INCOME,
                    amountMinor = amountMinor,
                    counterparty = "零钱通",
                    note = firstNonBlankLine(combined),
                    paymentInstrument = "零钱通",
                    matchedRule = "wechat.lqt.income",
                    sourceGroup = CaptureSourceGroup.PAYMENT_APP,
                )
            }
        }

        // 4. 微信收款 / 个人转账收款
        val hasIncomeKeyword = WECHAT_INCOME_KEYWORDS.any { combined.contains(it) }
        val hasExpenseKeyword = WECHAT_EXPENSE_KEYWORDS.any { combined.contains(it) } &&
            !combined.contains("向你付款") && !combined.contains("已存入零钱")

        if (hasIncomeKeyword && !combined.contains("付款金额")) {
            val isAmbiguousPersonalTransfer = combined.contains("收到转账") || combined.contains("向你转账")
            val counterparty = extractCounterparty(combined, fallback = "微信收款")
            return buildParsed(
                input = input,
                type = TransactionType.INCOME,
                amountMinor = amountMinor,
                counterparty = counterparty,
                note = firstNonBlankLine(combined),
                paymentInstrument = extractPaymentInstrument(combined, defaultInstrument = "微信零钱"),
                matchedRule = if (isAmbiguousPersonalTransfer) "wechat.transfer.ask" else "wechat.income",
                sourceGroup = CaptureSourceGroup.PAYMENT_APP,
                needsAsk = isAmbiguousPersonalTransfer,
            )
        }

        // 5. 微信支付凭证 / 付款
        if (hasExpenseKeyword) {
            val counterparty = extractCounterparty(combined, fallback = "微信支付")
            val instrument = extractPaymentInstrument(combined, defaultInstrument = "微信支付")
            return buildParsed(
                input = input,
                type = TransactionType.EXPENSE,
                amountMinor = amountMinor,
                counterparty = counterparty,
                note = firstNonBlankLine(combined),
                paymentInstrument = instrument,
                matchedRule = "wechat.expense",
                sourceGroup = CaptureSourceGroup.PAYMENT_APP,
            )
        }

        return null
    }

    private fun parseAlipay(
        input: NotificationInput,
        title: String,
        combined: String,
    ): ParsedCapture? {
        val amountMinor = extractAmountMinor(combined) ?: return null

        // 1. 退款
        if (REFUND_KEYWORDS.any { combined.contains(it) }) {
            val counterparty = extractCounterparty(combined, fallback = "支付宝退款")
            val instrument = extractPaymentInstrument(combined, defaultInstrument = "支付宝")
            return buildParsed(
                input = input,
                type = TransactionType.INCOME,
                amountMinor = amountMinor,
                counterparty = counterparty,
                note = firstNonBlankLine(combined),
                paymentInstrument = instrument,
                matchedRule = "alipay.refund",
                sourceGroup = CaptureSourceGroup.PAYMENT_APP,
                isRefund = true,
            )
        }

        // 2. 支付宝红包 -> ASK
        if (combined.contains("红包") && (combined.contains("已存入") || combined.contains("到账") || combined.contains("领取"))) {
            return buildParsed(
                input = input,
                type = TransactionType.INCOME,
                amountMinor = amountMinor,
                counterparty = extractCounterparty(combined, fallback = "支付宝红包"),
                note = firstNonBlankLine(combined),
                paymentInstrument = "支付宝余额",
                matchedRule = "alipay.redpacket",
                sourceGroup = CaptureSourceGroup.PAYMENT_APP,
                needsAsk = true,
            )
        }

        // 3. 收入
        val isIncome = ALIPAY_INCOME_KEYWORDS.any { combined.contains(it) } &&
            !combined.contains("付款成功") && !combined.contains("支付成功") && !combined.contains("已成功向")
        if (isIncome) {
            val instrument = if (combined.contains("余额宝")) "余额宝" else extractPaymentInstrument(combined, "支付宝")
            val counterparty = extractCounterparty(combined, fallback = if (combined.contains("余额宝")) "余额宝" else "支付宝收款")
            return buildParsed(
                input = input,
                type = TransactionType.INCOME,
                amountMinor = amountMinor,
                counterparty = counterparty,
                note = firstNonBlankLine(combined),
                paymentInstrument = instrument,
                matchedRule = "alipay.income",
                sourceGroup = CaptureSourceGroup.PAYMENT_APP,
            )
        }

        // 4. 支出
        if (ALIPAY_EXPENSE_KEYWORDS.any { combined.contains(it) } || title.contains("付款")) {
            val counterparty = extractCounterparty(combined, fallback = "支付宝付款")
            val instrument = extractPaymentInstrument(combined, defaultInstrument = "支付宝")
            return buildParsed(
                input = input,
                type = TransactionType.EXPENSE,
                amountMinor = amountMinor,
                counterparty = counterparty,
                note = firstNonBlankLine(combined),
                paymentInstrument = instrument,
                matchedRule = "alipay.expense",
                sourceGroup = CaptureSourceGroup.PAYMENT_APP,
            )
        }

        return null
    }

    private fun parseUnionPay(
        input: NotificationInput,
        combined: String,
    ): ParsedCapture? {
        val amountMinor = extractAmountMinor(combined) ?: return null
        val last4 = extractCardLast4(combined)
        val instrument = extractPaymentInstrument(
            combined,
            defaultInstrument = if (last4 != null) "云闪付($last4)" else "云闪付",
        )
        val counterparty = extractCounterparty(combined, fallback = "云闪付商户")

        return when {
            REFUND_KEYWORDS.any { combined.contains(it) } -> buildParsed(
                input = input,
                type = TransactionType.INCOME,
                amountMinor = amountMinor,
                counterparty = counterparty,
                note = firstNonBlankLine(combined),
                paymentInstrument = instrument,
                matchedRule = "unionpay.refund",
                sourceGroup = CaptureSourceGroup.PAYMENT_APP,
                isRefund = true,
                cardLast4 = last4,
            )
            combined.contains("收款") || combined.contains("到账") || combined.contains("转入") -> buildParsed(
                input = input,
                type = TransactionType.INCOME,
                amountMinor = amountMinor,
                counterparty = counterparty,
                note = firstNonBlankLine(combined),
                paymentInstrument = instrument,
                matchedRule = "unionpay.income",
                sourceGroup = CaptureSourceGroup.PAYMENT_APP,
                cardLast4 = last4,
            )
            combined.contains("消费") || combined.contains("支付") || combined.contains("付款") || combined.contains("扣款") -> buildParsed(
                input = input,
                type = TransactionType.EXPENSE,
                amountMinor = amountMinor,
                counterparty = counterparty,
                note = firstNonBlankLine(combined),
                paymentInstrument = instrument,
                matchedRule = "unionpay.expense",
                sourceGroup = CaptureSourceGroup.PAYMENT_APP,
                cardLast4 = last4,
            )
            else -> null
        }
    }

    private fun parseEcommerce(
        input: NotificationInput,
        title: String,
        combined: String,
    ): ParsedCapture? {
        val (platCode, platName) = ECOMMERCE_PACKAGES[input.packageName] ?: return null
        val isRefund = REFUND_KEYWORDS.any { combined.contains(it) }
        val isExpense = !isRefund && ECOMMERCE_EXPENSE_KEYWORDS.any { combined.contains(it) }
        if (!isRefund && !isExpense) return null

        val amountMinor = extractAmountMinor(combined) ?: return null
        val counterparty = extractEcommerceCounterparty(title, combined, platName)
        val instrument = extractPaymentInstrument(combined, defaultInstrument = platName)

        return buildParsed(
            input = input,
            type = if (isRefund) TransactionType.INCOME else TransactionType.EXPENSE,
            amountMinor = amountMinor,
            counterparty = counterparty,
            note = firstNonBlankLine(combined),
            paymentInstrument = instrument,
            matchedRule = if (isRefund) "ecommerce.$platCode.refund" else "ecommerce.$platCode.expense",
            sourceGroup = CaptureSourceGroup.ECOMMERCE,
            isRefund = isRefund,
        )
    }

    private fun parseBank(
        input: NotificationInput,
        combined: String,
    ): ParsedCapture? {
        val profile = BANK_PACKAGES[input.packageName] ?: return null
        val isRefund = REFUND_KEYWORDS.any { combined.contains(it) }
        val hasExpense = BANK_EXPENSE_KEYWORDS.any { combined.contains(it) }
        val hasIncome = BANK_INCOME_KEYWORDS.any { combined.contains(it) }
        if (!isRefund && !hasExpense && !hasIncome) return null

        val amountMinor = extractAmountMinor(combined) ?: return null
        val last4 = extractCardLast4(combined)
        val instrument = if (last4 != null) "${profile.displayName}($last4)" else profile.displayName
        val counterparty = extractBankCounterparty(combined, fallback = profile.displayName)

        val (type, ruleSuffix) = when {
            isRefund -> TransactionType.INCOME to "refund"
            hasExpense && !hasIncome -> TransactionType.EXPENSE to "expense"
            hasIncome && !hasExpense -> TransactionType.INCOME to "income"
            combined.contains("支出") || combined.contains("消费") || combined.contains("扣款") || combined.contains("转出") ->
                TransactionType.EXPENSE to "expense"
            else -> TransactionType.INCOME to "income"
        }

        val bankKey = sha256Prefix16(
            "${profile.code}|${last4.orEmpty()}|${type.name}|$amountMinor|${input.postedAtMillis / 60_000L}",
        )

        return buildParsed(
            input = input,
            type = type,
            amountMinor = amountMinor,
            counterparty = counterparty,
            note = firstNonBlankLine(combined),
            paymentInstrument = instrument,
            matchedRule = "bank.${profile.code}.$ruleSuffix",
            sourceGroup = CaptureSourceGroup.BANK_APP,
            isRefund = isRefund,
            bankCode = profile.code,
            cardLast4 = last4,
            bankEventKey = bankKey,
        )
    }

    private fun buildParsed(
        input: NotificationInput,
        type: TransactionType,
        amountMinor: Long,
        counterparty: String,
        note: String,
        paymentInstrument: String,
        matchedRule: String,
        sourceGroup: CaptureSourceGroup,
        isRefund: Boolean = false,
        needsAsk: Boolean = false,
        bankCode: String? = null,
        cardLast4: String? = null,
        bankEventKey: String = "",
    ): ParsedCapture {
        val keySeed = if (input.notificationKey.isNotBlank()) {
            "${input.packageName}|${input.notificationKey}|${input.postedAtMillis / 1000L}|${type.name}|$amountMinor|$isRefund"
        } else {
            "${input.packageName}|${input.postedAtMillis / 1000L}|${type.name}|$amountMinor|$isRefund|$counterparty|$paymentInstrument"
        }
        return ParsedCapture(
            type = type,
            amountMinor = amountMinor,
            occurredAt = input.postedAtMillis,
            counterparty = counterparty.trim().take(120),
            note = note.trim().take(1000),
            paymentInstrument = paymentInstrument.trim().take(120),
            matchedRule = matchedRule,
            sourceGroup = sourceGroup,
            sourcePackage = input.packageName,
            sourceChannel = input.channel,
            isRefund = isRefund,
            needsAsk = needsAsk,
            bankCode = bankCode,
            cardLast4 = cardLast4,
            bankEventKey = bankEventKey,
            notificationKey = input.notificationKey,
            dedupKey = sha256Prefix16(keySeed),
        )
    }

    internal fun extractAmountMinor(text: String): Long? {
        val sanitized = BALANCE_CLAUSE_REGEX.replace(text, " ")

        val actionMatch = ACTION_AMOUNT_REGEX.find(sanitized)
        if (actionMatch != null) {
            parsePositiveMinor(actionMatch.groupValues[1])?.let { return it }
        }

        val currencyMatch = CURRENCY_SYMBOL_AMOUNT_REGEX.find(sanitized)
        if (currencyMatch != null) {
            parsePositiveMinor(currencyMatch.groupValues[1])?.let { return it }
        }

        val yuanMatch = YUAN_AMOUNT_REGEX.find(sanitized)
        if (yuanMatch != null) {
            parsePositiveMinor(yuanMatch.groupValues[1])?.let { return it }
        }

        return null
    }

    private fun parsePositiveMinor(raw: String): Long? {
        val minor = Money.parseFlexible(raw) ?: return null
        return minor.takeIf { it in 1L..Money.MAX_MINOR }
    }

    internal fun extractCardLast4(text: String): String? {
        for (pattern in CARD_LAST4_PATTERNS) {
            val hit = pattern.find(text)?.groupValues?.getOrNull(1)
            if (!hit.isNullOrBlank()) return hit
        }
        return null
    }

    internal fun extractPaymentInstrument(text: String, defaultInstrument: String): String {
        val byLabel = PAY_METHOD_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()
        if (!byLabel.isNullOrBlank()) return byLabel.take(60)

        val last4 = extractCardLast4(text)
        val matchedBank = BANK_NAMES.firstOrNull { text.contains(it) }
        if (matchedBank != null && last4 != null) return "$matchedBank($last4)"
        if (matchedBank != null) return matchedBank
        if (text.contains("花呗")) return "花呗"
        if (text.contains("余额宝")) return "余额宝"
        if (text.contains("零钱通")) return "零钱通"
        if (text.contains("零钱")) return "微信零钱"
        if (last4 != null) return "$defaultInstrument($last4)"
        return defaultInstrument
    }

    private fun extractCounterparty(text: String, fallback: String): String {
        COUNTERPARTY_LABEL_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()?.let { label ->
            if (label.isNotEmpty() && !label.startsWith("¥") && !label.startsWith("￥")) {
                return cleanCounterpartyCandidate(label).ifEmpty { fallback }
            }
        }
        Regex("向([^\\s，,。：:¥￥\\d]{2,24}?)(?:付款|支付|转账)").find(text)?.groupValues?.getOrNull(1)?.let {
            return cleanCounterpartyCandidate(it).ifEmpty { fallback }
        }
        Regex("在([^\\s，,。：:¥￥]{2,24}?)(?:消费|购买|支付|付款)").find(text)?.groupValues?.getOrNull(1)?.let {
            return cleanCounterpartyCandidate(it).ifEmpty { fallback }
        }
        Regex("来自([^\\s，,。：:]{2,24}?)的(?:收款|转账|退款)").find(text)?.groupValues?.getOrNull(1)?.let {
            return cleanCounterpartyCandidate(it).ifEmpty { fallback }
        }
        return fallback
    }

    private fun extractEcommerceCounterparty(title: String, combined: String, platformName: String): String {
        COUNTERPARTY_LABEL_REGEX.find(combined)?.groupValues?.getOrNull(1)?.trim()?.let {
            val cleaned = cleanCounterpartyCandidate(it)
            if (cleaned.isNotEmpty()) return cleaned
        }
        Regex("(?:在|向)([^\\s，,。：:]{2,24}?)(?:购买|消费|下单|支付|付款)").find(combined)?.groupValues?.getOrNull(1)?.let {
            val cleaned = cleanCounterpartyCandidate(it)
            if (cleaned.isNotEmpty()) return cleaned
        }
        if (title.isNotBlank() && !title.contains("支付") && !title.contains("退款") && title.length <= 24) {
            return title
        }
        return platformName
    }

    internal fun extractBankCounterparty(combined: String, fallback: String): String {
        COUNTERPARTY_LABEL_REGEX.find(combined)?.groupValues?.getOrNull(1)?.trim()?.let {
            val cleaned = cleanCounterpartyCandidate(it)
            if (cleaned.isNotEmpty()) return cleaned
        }
        Regex("(?:财付通|微信支付|支付宝|网联|银联|美团|京东)[\\-—:：]([^\\s，,。；;]{2,24})").find(combined)
            ?.groupValues?.getOrNull(1)?.let {
                val cleaned = cleanCounterpartyCandidate(it)
                if (cleaned.isNotEmpty()) return cleaned
            }
        Regex("(?:消费|快捷支付|支出)[：:\\s]+([^\\s，,。；;¥￥\\d]{2,24})").find(combined)
            ?.groupValues?.getOrNull(1)?.let {
                val cleaned = cleanCounterpartyCandidate(it)
                if (cleaned.isNotEmpty()) return cleaned
            }
        return fallback
    }

    private fun extractRedPacketSender(title: String, combined: String): String {
        Regex("(?:收到|领取了)([^\\s，,。：:]{1,20}?)的?(?:微信)?红包").find(combined)
            ?.groupValues?.getOrNull(1)?.trim()?.let { sender ->
                if (sender.isNotEmpty() && sender != "一个") return sender
            }
        if (title.isNotBlank() && title !in WECHAT_SYSTEM_TITLES) return title.take(24)
        return "微信红包"
    }

    private fun cleanCounterpartyCandidate(raw: String): String {
        return raw
            .replace(Regex("(?:金额|实付|人民币|RMB).*$"), "")
            .trim(' ', '：', ':', '，', ',', '。', '-', '—')
            .take(60)
    }

    private fun firstNonBlankLine(combined: String): String =
        combined.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()

    internal fun sha256Prefix16(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(StandardCharsets.UTF_8))
        return buildString(16) {
            for (i in 0 until 8) {
                val b = digest[i].toInt() and 0xFF
                append(HEX_CHARS[b ushr 4])
                append(HEX_CHARS[b and 0x0F])
            }
        }
    }

    private const val HEX_CHARS = "0123456789abcdef"

    private val BANK_NAMES = listOf(
        "工商银行", "农业银行", "中国银行", "建设银行", "交通银行",
        "招商银行", "邮储银行", "平安银行", "浦发银行", "中信银行",
        "光大银行", "民生银行", "兴业银行", "广发银行", "华夏银行",
    )
}

package app.yuliang.core.capture

import app.yuliang.core.model.CaptureChannel
import app.yuliang.core.model.TransactionType

/**
 * 纯 JVM 银行动账短信解析器（仅处理新到 SMS_RECEIVED 广播，绝不读取历史收件箱）：
 * - 通过发件号（955xx / 1069...）或短信银行签名识别 15 家主流银行；
 * - 严格拦截验证码、营销、额度/账单提醒、失败与纯余额查询短信；
 * - 自动剔除尾部余额数字，提取真实动账金额、方向、卡尾号与 bankEventKey，用于与通知/无障碍 180s 融合。
 */
object SmsCaptureParser {

    private data class BankSmsProfile(
        val code: String,
        val displayName: String,
        val serviceNumbers: List<String>,
        val aliases: List<String>,
    )

    private val BANK_PROFILES = listOf(
        BankSmsProfile("icbc", "工商银行", listOf("95588"), listOf("工商银行", "中国工商银行", "工行")),
        BankSmsProfile("abc", "农业银行", listOf("95599"), listOf("农业银行", "中国农业银行", "农行")),
        BankSmsProfile("boc", "中国银行", listOf("95566"), listOf("中国银行", "中行")),
        BankSmsProfile("ccb", "建设银行", listOf("95533"), listOf("建设银行", "中国建设银行", "建行")),
        BankSmsProfile("bocom", "交通银行", listOf("95559"), listOf("交通银行", "交行")),
        BankSmsProfile("cmb", "招商银行", listOf("95555"), listOf("招商银行", "招行")),
        BankSmsProfile("psbc", "邮储银行", listOf("95580"), listOf("邮储银行", "邮政储蓄银行", "中国邮政储蓄银行")),
        BankSmsProfile("pab", "平安银行", listOf("95511"), listOf("平安银行")),
        BankSmsProfile("spdb", "浦发银行", listOf("95528"), listOf("浦发银行", "上海浦东发展银行")),
        BankSmsProfile("citic", "中信银行", listOf("95558"), listOf("中信银行")),
        BankSmsProfile("ceb", "光大银行", listOf("95595"), listOf("光大银行", "中国光大银行")),
        BankSmsProfile("cmbc", "民生银行", listOf("95568"), listOf("民生银行", "中国民生银行")),
        BankSmsProfile("cib", "兴业银行", listOf("95561"), listOf("兴业银行")),
        BankSmsProfile("cgb", "广发银行", listOf("95508"), listOf("广发银行")),
        BankSmsProfile("hxb", "华夏银行", listOf("95577"), listOf("华夏银行")),
    )

    private val SMS_EXTRA_NOISE = listOf(
        "请勿告知他人", "切勿泄露", "动态口令", "短信密码", "申请分期", "账单分期",
        "自动分期", "最低还款额", "到期还款日", "信用卡账单", "回复TD退订", "退订回T",
    )

    private val REFUND_KEYWORDS = listOf(
        "退货", "退款", "退回", "冲正", "撤销消费",
    )

    private val EXPENSE_KEYWORDS = listOf(
        "支出", "消费", "快捷支付", "网上支付", "代扣", "扣款", "扣费", "转出",
        "汇出", "付款", "取现", "POS", "财付通", "支付宝", "美团", "银联消费", "网联",
    )

    private val INCOME_KEYWORDS = listOf(
        "收入", "入账", "转入", "工资", "代发", "结息", "到账", "存入", "收款", "汇入",
    )

    private val SIGNATURE_REGEX = Regex("[【\\[]([^】\\]]{2,16})[】\\]]")

    fun parse(input: SmsInput): ParsedCapture? {
        val body = input.body.trim()
        if (body.isEmpty()) return null

        val profile = resolveBankProfile(input.sender, body) ?: return null

        if (NotificationCaptureParser.isGlobalNoise(body)) return null
        if (SMS_EXTRA_NOISE.any { body.contains(it, ignoreCase = true) }) return null

        val isRefund = REFUND_KEYWORDS.any { body.contains(it) }
        val hasExpense = EXPENSE_KEYWORDS.any { body.contains(it, ignoreCase = true) }
        val hasIncome = INCOME_KEYWORDS.any { body.contains(it) }
        if (!isRefund && !hasExpense && !hasIncome) return null

        val amountMinor = NotificationCaptureParser.extractAmountMinor(body) ?: return null
        val last4 = NotificationCaptureParser.extractCardLast4(body)
        val instrument = if (last4 != null) "${profile.displayName}($last4)" else profile.displayName
        val counterparty = NotificationCaptureParser.extractBankCounterparty(body, fallback = profile.displayName)

        val (type, ruleSuffix) = when {
            isRefund -> TransactionType.INCOME to "refund"
            hasExpense && !hasIncome -> TransactionType.EXPENSE to "expense"
            hasIncome && !hasExpense -> TransactionType.INCOME to "income"
            body.contains("支出") || body.contains("消费") || body.contains("扣款") || body.contains("转出") ->
                TransactionType.EXPENSE to "expense"
            else -> TransactionType.INCOME to "income"
        }

        val bankKey = NotificationCaptureParser.sha256Prefix16(
            "${profile.code}|${last4.orEmpty()}|${type.name}|$amountMinor|${input.receivedAtMillis / 60_000L}",
        )
        val dedupSeed = "sms|${profile.code}|${last4.orEmpty()}|${type.name}|$amountMinor|$isRefund|${input.receivedAtMillis / 10_000L}"

        return ParsedCapture(
            type = type,
            amountMinor = amountMinor,
            occurredAt = input.receivedAtMillis,
            counterparty = counterparty.trim().take(120),
            note = body.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty().take(1000),
            paymentInstrument = instrument.take(120),
            matchedRule = "sms.bank.${profile.code}.$ruleSuffix",
            sourceGroup = CaptureSourceGroup.BANK_APP,
            sourcePackage = "sms:${profile.code}",
            sourceChannel = CaptureChannel.SMS,
            isRefund = isRefund,
            needsAsk = false,
            bankCode = profile.code,
            cardLast4 = last4,
            bankEventKey = bankKey,
            dedupKey = NotificationCaptureParser.sha256Prefix16(dedupSeed),
        )
    }

    private fun resolveBankProfile(sender: String, body: String): BankSmsProfile? {
        val digits = sender.filter { it.isDigit() }
        if (digits.isNotEmpty()) {
            BANK_PROFILES.firstOrNull { profile ->
                profile.serviceNumbers.any { num ->
                    digits == num || digits.endsWith(num) || (digits.startsWith("1069") && digits.contains(num))
                }
            }?.let { return it }
        }

        val signatures = SIGNATURE_REGEX.findAll(body).map { it.groupValues[1] }.toList()
        if (signatures.isNotEmpty()) {
            BANK_PROFILES.firstOrNull { profile ->
                signatures.any { sig -> profile.aliases.any { alias -> sig.contains(alias) } }
            }?.let { return it }
        }

        return null
    }
}

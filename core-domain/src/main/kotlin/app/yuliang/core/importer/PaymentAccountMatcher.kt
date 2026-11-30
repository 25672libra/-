package app.yuliang.core.importer

import app.yuliang.core.model.AccountType

data class AccountMatchCandidate(
    val id: String,
    val name: String,
    val type: AccountType,
    val cardLast4: String? = null,
    val institutionName: String? = null,
)

enum class AccountMatchConfidence {
    CARD_LAST4,
    INSTITUTION_AND_NAME,
    CHANNEL_DEFAULT,
    FALLBACK_DEFAULT,
}

data class AccountMatchResult(
    val accountId: String,
    val confidence: AccountMatchConfidence,
)

/**
 * 按支付方式文本自动匹配已有活跃账户：
 * 1. 唯一 4 位卡尾号匹配（忽略脱敏星号）
 * 2. 唯一机构名 / 账户名精确或包含匹配
 * 3. 渠道关键词兜底（零钱/微信支付 → 微信钱包；支付宝/余额宝/花呗 → 支付宝钱包）
 * 4. 未命中或存在多账户歧义 → 回落用户本次选定的默认账户
 */
object PaymentAccountMatcher {

    private val TAIL_DIGITS_REGEX = Regex("(?<!\\d)(\\d{4})(?!\\d)")

    fun match(
        payMethod: String,
        candidates: List<AccountMatchCandidate>,
        defaultAccountId: String,
    ): AccountMatchResult {
        val raw = payMethod.trim()
        if (raw.isEmpty() || candidates.isEmpty()) {
            return AccountMatchResult(defaultAccountId, AccountMatchConfidence.FALLBACK_DEFAULT)
        }
        val normalized = normalize(raw)

        // 1. 卡尾号匹配
        val tailMatches = TAIL_DIGITS_REGEX.findAll(raw).map { it.groupValues[1] }.toSet()
        if (tailMatches.isNotEmpty()) {
            val hitByTail = candidates.filter { acc ->
                val last4 = acc.cardLast4?.trim()
                !last4.isNullOrEmpty() && last4 in tailMatches
            }
            if (hitByTail.size == 1) {
                return AccountMatchResult(hitByTail.single().id, AccountMatchConfidence.CARD_LAST4)
            }
        }

        // 2. 账户名或机构名精确/包含匹配
        val hitByExactName = candidates.filter { normalize(it.name) == normalized }
        if (hitByExactName.size == 1) {
            return AccountMatchResult(hitByExactName.single().id, AccountMatchConfidence.INSTITUTION_AND_NAME)
        }

        val hitByInstitution = candidates.filter { acc ->
            val inst = acc.institutionName?.let(::normalize).orEmpty()
            val name = normalize(acc.name)
            (inst.length >= 2 && normalized.contains(inst)) ||
                (name.length >= 2 && normalized.contains(name))
        }
        if (hitByInstitution.size == 1) {
            return AccountMatchResult(hitByInstitution.single().id, AccountMatchConfidence.INSTITUTION_AND_NAME)
        }

        // 3. 渠道钱包唯一兜底
        val channelKeywords = when {
            normalized.contains("零钱") || normalized.contains("微信") -> listOf("微信", "零钱")
            normalized.contains("支付宝") || normalized.contains("余额宝") || normalized.contains("余额") -> listOf("支付宝", "余额宝")
            normalized.contains("现金") -> listOf("现金")
            else -> emptyList()
        }
        if (channelKeywords.isNotEmpty()) {
            val hitByChannel = candidates.filter { acc ->
                val name = normalize(acc.name)
                val inst = acc.institutionName?.let(::normalize).orEmpty()
                channelKeywords.any { kw -> name.contains(kw) || inst.contains(kw) }
            }
            if (hitByChannel.size == 1) {
                return AccountMatchResult(hitByChannel.single().id, AccountMatchConfidence.CHANNEL_DEFAULT)
            }
        }

        return AccountMatchResult(defaultAccountId, AccountMatchConfidence.FALLBACK_DEFAULT)
    }

    private fun normalize(text: String): String = text
        .replace("*", "")
        .replace("(", "")
        .replace(")", "")
        .replace("（", "")
        .replace("）", "")
        .replace(" ", "")
        .lowercase()
}

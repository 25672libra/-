package app.yuliang.core.capture

import app.yuliang.core.importer.AccountMatchCandidate
import app.yuliang.core.importer.AccountMatchConfidence
import app.yuliang.core.importer.PaymentAccountMatcher
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.TransactionType

/**
 * 商户规则匹配与分类/账户自动推荐器：
 * 1. 退款收入强制匹配系统「退款」分类；
 * 2. 优先按 (normalizedKey, txType) 精确命中已学习规则；
 * 3. 未命中时回落 CategoryClassifier + PaymentAccountMatcher。
 */
object MerchantRuleMatcher {

    fun classify(
        type: TransactionType,
        counterparty: String,
        note: String,
        paymentInstrument: String,
        isRefund: Boolean,
        learnedRules: List<MerchantRuleRecord>,
        categories: List<CategoryCandidate>,
        accounts: List<AccountMatchCandidate>,
        defaultAccountId: String?,
        systemExpenseOtherId: String,
        systemIncomeOtherId: String,
        systemIncomeRefundId: String,
    ): CaptureClassificationResult {
        val normalizedKey = MerchantNormalizer.normalize(counterparty)
        val expectedKind = if (type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        val activeCategories = categories.filter { it.kind == expectedKind }
        val activeCategoryIds = activeCategories.map { it.id }.toSet()
        val activeAccountIds = accounts.map { it.id }.toSet()

        val paymentAccountMatch = if (!defaultAccountId.isNullOrBlank()) {
            PaymentAccountMatcher.match(paymentInstrument, accounts, defaultAccountId)
        } else if (accounts.isNotEmpty()) {
            PaymentAccountMatcher.match(paymentInstrument, accounts, accounts.first().id)
        } else {
            null
        }

        // 退款收入直接锁定退款系统分类
        if (isRefund && type == TransactionType.INCOME) {
            return CaptureClassificationResult(
                categoryId = systemIncomeRefundId,
                accountId = paymentAccountMatch?.accountId,
                matchedMerchantRule = false,
                normalizedMerchantKey = normalizedKey,
            )
        }

        // 1. 精确命中已学习商户规则
        if (normalizedKey.isNotEmpty()) {
            val learned = learnedRules.firstOrNull { rule ->
                rule.txType == type &&
                    rule.matchKey == normalizedKey &&
                    rule.categoryId in activeCategoryIds
            }
            if (learned != null) {
                val resolvedAccount = when {
                    paymentAccountMatch != null &&
                        paymentAccountMatch.confidence == AccountMatchConfidence.CARD_LAST4 ->
                        paymentAccountMatch.accountId
                    learned.accountId != null && learned.accountId in activeAccountIds ->
                        learned.accountId
                    else -> paymentAccountMatch?.accountId
                }
                return CaptureClassificationResult(
                    categoryId = learned.categoryId,
                    accountId = resolvedAccount,
                    matchedMerchantRule = true,
                    normalizedMerchantKey = normalizedKey,
                )
            }
        }

        // 2. 未命中规则时回落 CategoryClassifier
        val suggestedCategoryName = app.yuliang.core.importer.CategoryClassifier.suggestCategoryName(
            type = type,
            alipayCategory = "",
            counterparty = counterparty,
            goods = note,
            isRefundIncome = false,
        )
        val matchedCategory = activeCategories.firstOrNull { it.name == suggestedCategoryName }
            ?: activeCategories.firstOrNull {
                it.id == if (type == TransactionType.INCOME) systemIncomeOtherId else systemExpenseOtherId
            }

        return CaptureClassificationResult(
            categoryId = matchedCategory?.id
                ?: if (type == TransactionType.INCOME) systemIncomeOtherId else systemExpenseOtherId,
            accountId = paymentAccountMatch?.accountId,
            matchedMerchantRule = false,
            normalizedMerchantKey = normalizedKey,
        )
    }
}

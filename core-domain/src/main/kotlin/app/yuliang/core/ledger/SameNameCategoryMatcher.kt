package app.yuliang.core.ledger

import app.yuliang.core.capture.MerchantNormalizer
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.TransactionType

enum class SameNameMatchField {
    COUNTERPARTY,
    NOTE,
}

enum class SameNameMatchScope(val label: String) {
    SAME_SOURCE_CATEGORY("仅同原分类"),
    ALL_SAME_NAME("全部同名"),
}

data class SameNameCandidate(
    val id: String,
    val type: TransactionType,
    val categoryId: String?,
    val counterparty: String,
    val note: String,
    val refundMark: RefundMark,
)

data class SameNameMatchSpec(
    val field: SameNameMatchField,
    val displayName: String,
    val recommendedDefaultOn: Boolean,
)

data class SameNameMatchResult(
    val spec: SameNameMatchSpec,
    val allMatchedIds: List<String>,
    val sameSourceCategoryIds: List<String>,
) {
    val matchedIds: List<String> get() = allMatchedIds
    val count: Int get() = allMatchedIds.size
    val allCount: Int get() = allMatchedIds.size
    val sameSourceCount: Int get() = sameSourceCategoryIds.size

    fun idsFor(scope: SameNameMatchScope): List<String> = when (scope) {
        SameNameMatchScope.SAME_SOURCE_CATEGORY -> sameSourceCategoryIds
        SameNameMatchScope.ALL_SAME_NAME -> allMatchedIds
    }
}

/**
 * 同名流水一键同步归类纯领域匹配引擎（供 UI 实时预览与 Repository 事务落库共用，保证 100% 口径一致）。
 */
object SameNameCategoryMatcher {

    const val SYSTEM_INCOME_REFUND_ID: String = "sys_income_refund"
    const val SYSTEM_EXPENSE_OTHER_ID: String = "sys_expense_other"
    const val SYSTEM_INCOME_OTHER_ID: String = "sys_income_other"
    const val SYSTEM_EXPENSE_FX_LOSS_ID: String = "sys_expense_fx_loss"
    const val SYSTEM_INCOME_FX_GAIN_ID: String = "sys_income_fx_gain"

    private val PROTECTED_FX_CATEGORY_IDS: Set<String> = setOf(
        SYSTEM_EXPENSE_FX_LOSS_ID,
        SYSTEM_INCOME_FX_GAIN_ID,
    )

    fun resolveSpec(
        type: TransactionType,
        counterparty: String,
        note: String,
        targetCategoryId: String?,
        refundMark: RefundMark = RefundMark.NONE,
    ): SameNameMatchSpec? {
        if (type != TransactionType.EXPENSE && type != TransactionType.INCOME) return null
        if (targetCategoryId.isNullOrBlank() ||
            targetCategoryId == SYSTEM_INCOME_REFUND_ID ||
            targetCategoryId in PROTECTED_FX_CATEGORY_IDS
        ) return null
        if (refundMark == RefundMark.REFUND_INCOME) return null

        val cleanCounterparty = counterparty.trim()
        val cleanNote = note.trim()
        val (field, displayName) = when {
            cleanCounterparty.isNotEmpty() -> SameNameMatchField.COUNTERPARTY to cleanCounterparty
            cleanNote.isNotEmpty() -> SameNameMatchField.NOTE to cleanNote
            else -> return null
        }

        val recommendedDefaultOn = MerchantNormalizer.normalize(displayName).isNotEmpty()
        return SameNameMatchSpec(
            field = field,
            displayName = displayName,
            recommendedDefaultOn = recommendedDefaultOn,
        )
    }

    fun findMatchingIds(
        spec: SameNameMatchSpec,
        targetType: TransactionType,
        targetCategoryId: String,
        excludeTxId: String?,
        candidates: List<SameNameCandidate>,
        sourceCategoryId: String? = null,
    ): SameNameMatchResult {
        val allMatched = ArrayList<String>()
        val sameSourceMatched = ArrayList<String>()
        for (c in candidates) {
            if (c.id == excludeTxId) continue
            if (c.type != targetType) continue
            if (c.refundMark == RefundMark.REFUND_INCOME) continue
            if (c.categoryId == SYSTEM_INCOME_REFUND_ID || c.categoryId in PROTECTED_FX_CATEGORY_IDS) continue
            if (c.categoryId == targetCategoryId) continue

            val matchesName = when (spec.field) {
                SameNameMatchField.COUNTERPARTY ->
                    c.counterparty.trim().equals(spec.displayName, ignoreCase = true)
                SameNameMatchField.NOTE ->
                    c.counterparty.trim().isEmpty() &&
                        c.note.trim().equals(spec.displayName, ignoreCase = true)
            }
            if (matchesName) {
                allMatched += c.id
                val matchesSource = if (sourceCategoryId != null) {
                    c.categoryId == sourceCategoryId
                } else {
                    c.categoryId.isNullOrBlank() ||
                        c.categoryId == SYSTEM_EXPENSE_OTHER_ID ||
                        c.categoryId == SYSTEM_INCOME_OTHER_ID
                }
                if (matchesSource) {
                    sameSourceMatched += c.id
                }
            }
        }
        return SameNameMatchResult(
            spec = spec,
            allMatchedIds = allMatched,
            sameSourceCategoryIds = sameSourceMatched,
        )
    }
}

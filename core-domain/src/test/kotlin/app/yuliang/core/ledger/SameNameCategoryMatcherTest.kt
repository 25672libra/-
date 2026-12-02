package app.yuliang.core.ledger

import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SameNameCategoryMatcherTest {

    @Test
    fun matchesCounterpartyIgnoringCaseAndWhitespaceWithinSameDirection() {
        val spec = SameNameCategoryMatcher.resolveSpec(
            type = TransactionType.EXPENSE,
            counterparty = "  Starbucks Coffee ",
            note = "拿铁",
            targetCategoryId = "cat-coffee",
        )
        assertNotNull(spec)
        assertEquals(SameNameMatchField.COUNTERPARTY, spec!!.field)
        assertEquals("Starbucks Coffee", spec.displayName)
        assertTrue(spec.recommendedDefaultOn)

        val candidates = listOf(
            SameNameCandidate("tx-self", TransactionType.EXPENSE, "cat-food", "Starbucks Coffee", "", RefundMark.NONE),
            SameNameCandidate("tx-1", TransactionType.EXPENSE, "cat-food", "starbucks coffee", "", RefundMark.NONE),
            SameNameCandidate("tx-2", TransactionType.EXPENSE, "cat-other", " Starbucks Coffee  ", "美式", RefundMark.NONE),
            SameNameCandidate("tx-same-cat", TransactionType.EXPENSE, "cat-coffee", "Starbucks Coffee", "", RefundMark.NONE),
            SameNameCandidate("tx-inc", TransactionType.INCOME, "cat-inc", "Starbucks Coffee", "", RefundMark.NONE),
            SameNameCandidate("tx-diff", TransactionType.EXPENSE, "cat-food", "瑞幸咖啡", "", RefundMark.NONE),
        )

        val result = SameNameCategoryMatcher.findMatchingIds(
            spec = spec,
            targetType = TransactionType.EXPENSE,
            targetCategoryId = "cat-coffee",
            excludeTxId = "tx-self",
            candidates = candidates,
            sourceCategoryId = "cat-food",
        )
        assertEquals(listOf("tx-1", "tx-2"), result.allMatchedIds)
        assertEquals(listOf("tx-1"), result.sameSourceCategoryIds)
        assertEquals(listOf("tx-1"), result.idsFor(SameNameMatchScope.SAME_SOURCE_CATEGORY))
        assertEquals(listOf("tx-1", "tx-2"), result.idsFor(SameNameMatchScope.ALL_SAME_NAME))
    }

    @Test
    fun fallsBackToNoteOnlyWhenBothRecordsHaveEmptyCounterparty() {
        val spec = SameNameCategoryMatcher.resolveSpec(
            type = TransactionType.EXPENSE,
            counterparty = "",
            note = "地铁通勤",
            targetCategoryId = "cat-transport",
        )
        assertNotNull(spec)
        assertEquals(SameNameMatchField.NOTE, spec!!.field)
        assertTrue(spec.recommendedDefaultOn)

        val candidates = listOf(
            SameNameCandidate("tx-self", TransactionType.EXPENSE, "cat-other", "", "地铁通勤", RefundMark.NONE),
            SameNameCandidate("tx-note-match", TransactionType.EXPENSE, "cat-other", "  ", "地铁通勤", RefundMark.NONE),
            SameNameCandidate("tx-has-cp", TransactionType.EXPENSE, "cat-other", "便利店", "地铁通勤", RefundMark.NONE),
        )

        val result = SameNameCategoryMatcher.findMatchingIds(
            spec = spec,
            targetType = TransactionType.EXPENSE,
            targetCategoryId = "cat-transport",
            excludeTxId = "tx-self",
            candidates = candidates,
            sourceCategoryId = "cat-other",
        )
        assertEquals(listOf("tx-note-match"), result.allMatchedIds)
        assertEquals(listOf("tx-note-match"), result.sameSourceCategoryIds)

        // 当 sourceCategoryId 为 null 时，仅系统“其他”或未分类归入 sameSourceCategoryIds
        val defaultOtherResult = SameNameCategoryMatcher.findMatchingIds(
            spec = spec,
            targetType = TransactionType.EXPENSE,
            targetCategoryId = "cat-transport",
            excludeTxId = null,
            candidates = listOf(
                SameNameCandidate("t-sys", TransactionType.EXPENSE, SameNameCategoryMatcher.SYSTEM_EXPENSE_OTHER_ID, "", "地铁通勤", RefundMark.NONE),
                SameNameCandidate("t-custom", TransactionType.EXPENSE, "cat-food", "", "地铁通勤", RefundMark.NONE),
            ),
            sourceCategoryId = null,
        )
        assertEquals(listOf("t-sys", "t-custom"), defaultOtherResult.allMatchedIds)
        assertEquals(listOf("t-sys"), defaultOtherResult.sameSourceCategoryIds)
    }

    @Test
    fun genericNoiseNamesDisableAutoRecommendationButAllowMatching() {
        val spec = SameNameCategoryMatcher.resolveSpec(
            type = TransactionType.EXPENSE,
            counterparty = "微信红包",
            note = "",
            targetCategoryId = "cat-social",
        )
        assertNotNull(spec)
        assertFalse(spec!!.recommendedDefaultOn)
    }

    @Test
    fun returnsNullForUnsupportedTypesBlankNameOrRefundIncome() {
        assertNull(SameNameCategoryMatcher.resolveSpec(TransactionType.TRANSFER, "A", "", "cat-1"))
        assertNull(SameNameCategoryMatcher.resolveSpec(TransactionType.ADJUSTMENT, "A", "", "cat-1"))
        assertNull(SameNameCategoryMatcher.resolveSpec(TransactionType.EXPENSE, "  ", "  ", "cat-1"))
        assertNull(SameNameCategoryMatcher.resolveSpec(TransactionType.EXPENSE, "星巴克", "", null))
        assertNull(
            SameNameCategoryMatcher.resolveSpec(
                type = TransactionType.INCOME,
                counterparty = "星巴克",
                note = "",
                targetCategoryId = "cat-inc",
                refundMark = RefundMark.REFUND_INCOME,
            ),
        )
        assertNull(
            SameNameCategoryMatcher.resolveSpec(
                type = TransactionType.INCOME,
                counterparty = "星巴克",
                note = "",
                targetCategoryId = SameNameCategoryMatcher.SYSTEM_INCOME_REFUND_ID,
            ),
        )
    }
}

package app.yuliang.android.ui.forecast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PurchaseDecisionEvaluatorTest {

    @Test
    fun impulsePurchaseWithSimilarItemReturnsDontBuyAndExpectedCommentary() {
        val result = PurchaseDecisionEvaluator.evaluate(
            PurchaseEvaluationInput(
                itemName = "手柄",
                amountMinor = 35_000L, // ¥350.00
                necessity = 2,
                frequency = 4,
                hasSimilarAtHome = true,
                currentFreeMinor = 100_000L, // ¥1000.00
                baselineLowFreeMinor = 80_000L,
                simulatedLowFreeMinor = 45_000L,
                gapAmountMinor = 0L,
                cirnoCompanionEnabled = false,
            ),
        )

        assertEquals(PurchaseVerdictLevel.DONT_BUY, result.level)
        assertEquals("先别买", result.title)
        assertEquals(292L, result.estimatedUnitCostMinor) // 350 / 120 ≈ 2.92
        assertTrue(result.reasons.any { it.contains("35.0%") })
        assertTrue(result.reasons.any { it.contains("必要性不高") })
        assertTrue(result.reasons.any { it.contains("¥2.92") })
        assertTrue(result.reasons.any { it.contains("家里已有类似物品") })
        assertNull(result.cirnoComment)
    }

    @Test
    fun cashflowDeficitDowngradesVerdictAndIncludesDeferralHint() {
        val result = PurchaseDecisionEvaluator.evaluate(
            PurchaseEvaluationInput(
                itemName = "键盘",
                amountMinor = 49_900L,
                necessity = 3,
                frequency = 4,
                hasSimilarAtHome = false,
                currentFreeMinor = 40_000L,
                baselineLowFreeMinor = 18_500L,
                simulatedLowFreeMinor = -31_400L,
                gapAmountMinor = 31_400L,
                nextIncomeHint = "12/19 发薪",
                cirnoCompanionEnabled = true,
            ),
        )

        assertEquals(PurchaseVerdictLevel.DONT_BUY, result.level)
        assertEquals("先别买", result.title)
        assertTrue(result.reasons.first().contains("¥314.00"))
        assertTrue(result.reasons.first().contains("12/19 发薪"))
        assertNotNull(result.cirnoComment)
    }

    @Test
    fun highNecessityAndFrequentLowShareReturnsBuy() {
        val result = PurchaseDecisionEvaluator.evaluate(
            PurchaseEvaluationInput(
                itemName = "常用日用品",
                amountMinor = 8_000L, // ¥80.00
                necessity = 5,
                frequency = 5,
                hasSimilarAtHome = false,
                currentFreeMinor = 200_000L, // ¥2000.00 (4.0%)
                baselineLowFreeMinor = 150_000L,
                simulatedLowFreeMinor = 142_000L,
                gapAmountMinor = 0L,
                cirnoCompanionEnabled = true,
            ),
        )

        assertEquals(PurchaseVerdictLevel.BUY, result.level)
        assertEquals("放心入手", result.title)
        assertTrue(result.score >= 80)
        assertTrue(result.reasons.any { it.contains("4.0%") })
        assertNotNull(result.cirnoComment)
    }

    @Test
    fun urgentNecessityWithDeficitStillAdvisesWaitInsteadOfBuy() {
        val result = PurchaseDecisionEvaluator.evaluate(
            PurchaseEvaluationInput(
                itemName = "应急维修",
                amountMinor = 50_000L,
                necessity = 5,
                frequency = 5,
                hasSimilarAtHome = false,
                currentFreeMinor = 40_000L,
                baselineLowFreeMinor = 10_000L,
                simulatedLowFreeMinor = -40_000L,
                gapAmountMinor = 40_000L,
                cirnoCompanionEnabled = false,
            ),
        )

        assertEquals(PurchaseVerdictLevel.WAIT, result.level)
        assertEquals("缓一缓", result.title)
    }
}

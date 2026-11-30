package app.yuliang.core.budget

import app.yuliang.core.calendar.AccountingPeriod
import app.yuliang.core.model.BudgetMode
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class BudgetEngineTest {

    @Test
    fun threeTierExpenseSemanticsWithAaExcludedAndRefunds() {
        val txs = listOf(
            TransactionSnapshot("e1", TransactionType.EXPENSE, "2026-11-01", 10_000L, "a1", categoryId = "c1"),
            TransactionSnapshot("e2", TransactionType.EXPENSE, "2026-11-02", 10_000L, "a1", categoryId = "c1", aaShares = 3),
            TransactionSnapshot("e3", TransactionType.EXPENSE, "2026-11-03", 5_000L, "a1", categoryId = "c1", budgetExcluded = true),
            TransactionSnapshot("e4", TransactionType.EXPENSE, "2026-11-04", 8_000L, "a1", categoryId = "c1", refundMark = RefundMark.REFUNDED_EXPENSE),
            TransactionSnapshot("r4", TransactionType.INCOME, "2026-11-05", 8_000L, "a1", categoryId = "refund", refundMark = RefundMark.REFUND_INCOME, refundOfTxId = "e4"),
            TransactionSnapshot("e5", TransactionType.EXPENSE, "2026-11-06", 6_000L, "a1", categoryId = "c1", refundMark = RefundMark.PARTIAL_REFUNDED_EXPENSE),
            TransactionSnapshot("r5", TransactionType.INCOME, "2026-11-07", 1_500L, "a1", categoryId = "refund", refundMark = RefundMark.REFUND_INCOME, refundOfTxId = "e5"),
        )
        val summary = BudgetShare.summarizeExpenses(txs)
        assertEquals(39_000L, summary.faceExpenseMinor)
        assertEquals(22_833L, summary.personalExpenseMinor)
        assertEquals(17_833L, summary.budgetExpenseMinor)
    }

    @Test
    fun dynamicPaceThresholdsClassifyComfortableWatchTightAndOverBudget() {
        val period = AccountingPeriod.forAnchorMonth(YearMonth.of(2026, 11), startDay = 1)
        val today = LocalDate.of(2026, 11, 10)

        assertNull(
            BudgetPaceEngine.compute(
                mode = BudgetMode.MONTHLY,
                monthlyBudgetMinor = 0L,
                dailyBudgetMinor = 0L,
                periodSpentMinor = 0L,
                todaySpentMinor = 0L,
                today = today,
                period = period,
            ),
        )

        val ok = BudgetPaceEngine.compute(
            mode = BudgetMode.MONTHLY,
            monthlyBudgetMinor = 300_000L,
            dailyBudgetMinor = 0L,
            periodSpentMinor = 60_000L,
            todaySpentMinor = 5_000L,
            today = today,
            period = period,
        )!!
        assertEquals(BudgetPaceEngine.PaceLevel.COMFORTABLE, ok.paceLevel)
        assertEquals(240_000L / 21L, ok.suggestedDailyMinor)
        assertEquals(ok.suggestedDailyMinor - 5_000L, ok.todayRemainingMinor)

        val watch = BudgetPaceEngine.compute(
            mode = BudgetMode.MONTHLY,
            monthlyBudgetMinor = 300_000L,
            dailyBudgetMinor = 0L,
            periodSpentMinor = 150_000L,
            todaySpentMinor = 0L,
            today = today,
            period = period,
        )!!
        assertEquals(BudgetPaceEngine.PaceLevel.WATCH, watch.paceLevel)

        val tight = BudgetPaceEngine.compute(
            mode = BudgetMode.MONTHLY,
            monthlyBudgetMinor = 300_000L,
            dailyBudgetMinor = 0L,
            periodSpentMinor = 240_000L,
            todaySpentMinor = 0L,
            today = today,
            period = period,
        )!!
        assertEquals(BudgetPaceEngine.PaceLevel.TIGHT, tight.paceLevel)
        assertTrue(tight.alertIntensity > 0f && tight.alertIntensity < 1f)

        val over = BudgetPaceEngine.compute(
            mode = BudgetMode.MONTHLY,
            monthlyBudgetMinor = 300_000L,
            dailyBudgetMinor = 0L,
            periodSpentMinor = 350_000L,
            todaySpentMinor = 10_000L,
            today = today,
            period = period,
        )!!
        assertEquals(BudgetPaceEngine.PaceLevel.OVER_BUDGET, over.paceLevel)
        assertEquals(0L, over.suggestedDailyMinor)
        assertEquals(-10_000L, over.todayRemainingMinor)
    }

    @Test
    fun dailyBudgetModeUsesFixedDailyLimit() {
        val period = AccountingPeriod.forAnchorMonth(YearMonth.of(2026, 11), startDay = 1)
        val snap = BudgetPaceEngine.compute(
            mode = BudgetMode.DAILY,
            monthlyBudgetMinor = 0L,
            dailyBudgetMinor = 1_800L,
            periodSpentMinor = 2_000L,
            todaySpentMinor = 2_000L,
            today = LocalDate.of(2026, 11, 1),
            period = period,
        )!!
        assertEquals(54_000L, snap.effectiveBudgetMinor)
        assertEquals(1_800L, snap.suggestedDailyMinor)
        assertEquals(-200L, snap.todayRemainingMinor)
    }

    @Test
    fun ratioBpsRoundTripIsBounded() {
        assertEquals(30_000L, BudgetShare.ratioBpsToMinor(100_000L, 3_000))
        assertEquals(3_000, BudgetShare.minorToRatioBps(30_000L, 100_000L))
        assertEquals(9_999, BudgetShare.minorToRatioBps(200_000L, 100_000L))
    }

    @Test
    fun threeTierBalancePersonalAndBudgetMatchSimultaneously() {
        val account = app.yuliang.core.model.AccountSnapshot(
            id = "a1",
            name = "主账户",
            type = app.yuliang.core.model.AccountType.BANK,
            openingDate = "2026-11-01",
            openingBalanceMinor = 100_000L,
        )
        val txs = listOf(
            TransactionSnapshot("e1", TransactionType.EXPENSE, "2026-11-01", 10_000L, "a1", categoryId = "c1"),
            TransactionSnapshot("e2", TransactionType.EXPENSE, "2026-11-02", 10_000L, "a1", categoryId = "c1", aaShares = 3),
            TransactionSnapshot("e3", TransactionType.EXPENSE, "2026-11-03", 5_000L, "a1", categoryId = "c1", budgetExcluded = true),
            TransactionSnapshot("e4", TransactionType.EXPENSE, "2026-11-04", 8_000L, "a1", categoryId = "c1", refundMark = RefundMark.REFUNDED_EXPENSE),
            TransactionSnapshot("r4", TransactionType.INCOME, "2026-11-05", 8_000L, "a1", categoryId = "refund", refundMark = RefundMark.REFUND_INCOME, refundOfTxId = "e4"),
            TransactionSnapshot("e5", TransactionType.EXPENSE, "2026-11-06", 6_000L, "a1", categoryId = "c1", refundMark = RefundMark.PARTIAL_REFUNDED_EXPENSE),
            TransactionSnapshot("r5", TransactionType.INCOME, "2026-11-07", 1_500L, "a1", categoryId = "refund", refundMark = RefundMark.REFUND_INCOME, refundOfTxId = "e5"),
        )
        val balances = app.yuliang.core.ledger.BalanceCalculator.computeAccountBalances(listOf(account), txs)
        // 100_000 - (10_000 + 10_000 + 5_000 + 8_000 + 6_000) + (8_000 + 1_500) = 70_500
        assertEquals(70_500L, balances["a1"])

        val summary = BudgetShare.summarizeExpenses(txs)
        assertEquals(22_833L, summary.personalExpenseMinor)
        assertEquals(17_833L, summary.budgetExpenseMinor)

        val period = AccountingPeriod.forAnchorMonth(YearMonth.of(2026, 11), startDay = 1)
        val pace = BudgetPaceEngine.compute(
            mode = BudgetMode.MONTHLY,
            monthlyBudgetMinor = 100_000L,
            dailyBudgetMinor = 0L,
            periodSpentMinor = summary.budgetExpenseMinor,
            todaySpentMinor = 0L,
            today = LocalDate.of(2026, 11, 10),
            period = period,
        )!!
        assertEquals(100_000L, pace.effectiveBudgetMinor)
        assertEquals(82_167L, pace.remainingMinor)
    }
}

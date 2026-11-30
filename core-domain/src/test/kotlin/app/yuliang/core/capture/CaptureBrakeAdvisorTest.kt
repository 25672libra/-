package app.yuliang.core.capture

import app.yuliang.core.budget.BudgetPaceEngine
import app.yuliang.core.model.AccountSnapshot
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.BudgetMode
import app.yuliang.core.model.CaptureChannel
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.CategorySnapshot
import app.yuliang.core.model.OccurrenceDisposition
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import app.yuliang.core.planning.LedgerPlanningSnapshot
import app.yuliang.core.planning.OccurrenceSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureBrakeAdvisorTest {

    private fun baseSnapshot(
        balanceMinor: Long = 500_000L,
        transactions: List<TransactionSnapshot> = emptyList(),
        occurrences: List<OccurrenceSnapshot> = emptyList(),
    ): LedgerPlanningSnapshot = LedgerPlanningSnapshot(
        timeZone = "Asia/Shanghai",
        accountingCycleStartDay = 1,
        accounts = listOf(
            AccountSnapshot(
                id = "acc-1",
                name = "招行卡",
                type = AccountType.BANK,
                openingDate = "2026-11-01",
                openingBalanceMinor = balanceMinor,
            ),
        ),
        categories = listOf(
            CategorySnapshot("cat-food", "餐饮", CategoryKind.EXPENSE),
            CategorySnapshot("cat-bill", "房租", CategoryKind.EXPENSE),
            CategorySnapshot("cat-inc", "其他收入", CategoryKind.INCOME),
        ),
        sources = emptyList(),
        transactions = transactions,
        plans = emptyList(),
        occurrences = occurrences,
        budgets = emptyList(),
        goals = emptyList(),
        reservations = emptyList(),
        reservationEntries = emptyList(),
    )

    private fun sampleExpense(amountMinor: Long): ParsedCapture = ParsedCapture(
        type = TransactionType.EXPENSE,
        amountMinor = amountMinor,
        occurredAt = 1_795_500_000_000L,
        counterparty = "星巴克",
        note = "自动捕获",
        paymentInstrument = "招行卡",
        matchedRule = "test_rule",
        sourceGroup = CaptureSourceGroup.PAYMENT_APP,
        sourcePackage = "com.tencent.mm",
        sourceChannel = CaptureChannel.NOTIFICATION,
        dedupKey = "dedup-exp-$amountMinor",
    )

    @Test
    fun createdPendingExpenseDeductsTodayRemainingAndCommitments() {
        // 2026-11-24：11 月共 30 天，剩余 7 天（含今天）
        // 月预算 3000.00，已花 900.00 + 新增待确认 50.00 -> 剩 2050.00 -> 建议日均 205000 / 7 = 29285 分
        // 再扣今日消费 5000 分 -> 本日剩余 24285 分 (¥242.85)
        // 余额 5000.00，未来 30 天待付账单 1000.00 -> 扣 50.00 后承诺余量 3950.00 (395_000 分)
        val priorTx = TransactionSnapshot(
            id = "tx-prior",
            type = TransactionType.EXPENSE,
            date = "2026-11-10",
            amountMinor = 90_000L,
            accountId = "acc-1",
            categoryId = "cat-food",
        )
        val billOcc = OccurrenceSnapshot(
            id = "occ-bill-1",
            planId = "plan-rent",
            sequence = 0,
            scheduledDate = "2026-12-01",
            dueDate = "2026-12-01",
            expectedAmountMinor = 100_000L,
            kind = PlanKind.BILL,
            nameSnapshot = "房租",
            categoryId = "cat-bill",
            disposition = OccurrenceDisposition.OPEN,
        )
        val snapshot = baseSnapshot(
            balanceMinor = 590_000L, // 扣除 prior 90_000 后净余额 500_000
            transactions = listOf(priorTx),
            occurrences = listOf(billOcc),
        )

        val advice = CaptureBrakeAdvisor.evaluate(
            parsed = sampleExpense(5_000L),
            alreadyPosted = false,
            snapshot = snapshot,
            budgetMode = BudgetMode.MONTHLY,
            monthlyBudgetMinor = 300_000L,
            dailyBudgetMinor = 0L,
            todayIso = "2026-11-24",
        )

        assertEquals(24_285L, advice.todayRemainingMinor)
        assertEquals(395_000L, advice.availableAfterCommitmentsMinor)
        assertEquals(100_000L, advice.upcomingUncoveredBillsMinor)
        assertEquals(BrakeSeverity.SAFE, advice.severity)
        assertTrue(advice.summaryLine.contains("本日剩余 ¥242.85"))
        assertTrue(advice.summaryLine.contains("30天承诺余量 ¥3950.00"))
    }

    @Test
    fun autoPostedExpenseDoesNotDoubleDeductAndMatchesPendingSimulation() {
        val billOcc = OccurrenceSnapshot(
            id = "occ-bill-1",
            planId = "plan-rent",
            sequence = 0,
            scheduledDate = "2026-12-01",
            dueDate = "2026-12-01",
            expectedAmountMinor = 100_000L,
            kind = PlanKind.BILL,
            nameSnapshot = "房租",
            categoryId = "cat-bill",
            disposition = OccurrenceDisposition.OPEN,
        )
        val expense = sampleExpense(8_000L)

        val beforePostSnapshot = baseSnapshot(
            balanceMinor = 300_000L,
            occurrences = listOf(billOcc),
        )
        val pendingAdvice = CaptureBrakeAdvisor.evaluate(
            parsed = expense,
            alreadyPosted = false,
            snapshot = beforePostSnapshot,
            budgetMode = BudgetMode.DAILY,
            monthlyBudgetMinor = 0L,
            dailyBudgetMinor = 10_000L,
            todayIso = "2026-11-24",
        )

        val postedSnapshot = baseSnapshot(
            balanceMinor = 300_000L,
            transactions = listOf(
                TransactionSnapshot(
                    id = "tx-auto-1",
                    type = TransactionType.EXPENSE,
                    date = "2026-11-24",
                    amountMinor = 8_000L,
                    accountId = "acc-1",
                    categoryId = "cat-food",
                ),
            ),
            occurrences = listOf(billOcc),
        )
        val autoAdvice = CaptureBrakeAdvisor.evaluate(
            parsed = expense,
            alreadyPosted = true,
            snapshot = postedSnapshot,
            budgetMode = BudgetMode.DAILY,
            monthlyBudgetMinor = 0L,
            dailyBudgetMinor = 10_000L,
            todayIso = "2026-11-24",
        )

        assertEquals(pendingAdvice, autoAdvice)
        assertEquals(2_000L, autoAdvice.todayRemainingMinor)
        assertEquals(192_000L, autoAdvice.availableAfterCommitmentsMinor)
    }

    @Test
    fun negativeCommitmentAvailableTriggersDangerBrake() {
        val billOcc = OccurrenceSnapshot(
            id = "occ-rent",
            planId = "plan-rent",
            sequence = 0,
            scheduledDate = "2026-11-28",
            dueDate = "2026-11-28",
            expectedAmountMinor = 200_000L,
            kind = PlanKind.BILL,
            nameSnapshot = "房租",
            categoryId = "cat-bill",
            disposition = OccurrenceDisposition.OPEN,
        )
        val snapshot = baseSnapshot(
            balanceMinor = 180_000L,
            occurrences = listOf(billOcc),
        )

        val advice = CaptureBrakeAdvisor.evaluate(
            parsed = sampleExpense(5_000L),
            alreadyPosted = false,
            snapshot = snapshot,
            budgetMode = BudgetMode.MONTHLY,
            monthlyBudgetMinor = 500_000L,
            dailyBudgetMinor = 0L,
            todayIso = "2026-11-24",
        )

        assertEquals(BrakeSeverity.DANGER, advice.severity)
        assertEquals(-25_000L, advice.availableAfterCommitmentsMinor)
        assertEquals("刹车预警：承诺余量不足", advice.headline)
        assertTrue(advice.summaryLine.contains("30天承诺余量 -¥250.00"))
    }

    @Test
    fun todayOverspendWithPositiveCommitmentsTriggersWarningBrake() {
        val snapshot = baseSnapshot(balanceMinor = 500_000L)

        // 本日限额 100.00，今日消费 120.00 -> 今日超支 20.00，但整个月预算与承诺余量充足
        val advice = CaptureBrakeAdvisor.evaluate(
            parsed = sampleExpense(12_000L),
            alreadyPosted = false,
            snapshot = snapshot,
            budgetMode = BudgetMode.DAILY,
            monthlyBudgetMinor = 0L,
            dailyBudgetMinor = 10_000L,
            todayIso = "2026-11-24",
        )

        assertEquals(-2_000L, advice.todayRemainingMinor)
        assertEquals(BrakeSeverity.WARNING, advice.severity)
        assertEquals("刹车提醒：今日额度已超支", advice.headline)
        assertTrue(advice.summaryLine.contains("今日已超 ¥20.00"))
    }

    @Test
    fun watchPaceLevelTriggersCautionSeverity() {
        // 2026-11-24 剩余 7 天（总 30 天）：comfortableAbove = 6/30 = 0.20, tightBelow = 3.5/30 ≈ 0.1167
        // 设为还剩 15%（45_000 / 300_000）落在 [0.1167, 0.20] -> WATCH
        val priorTx = TransactionSnapshot(
            id = "tx-prior",
            type = TransactionType.EXPENSE,
            date = "2026-11-10",
            amountMinor = 250_000L,
            accountId = "acc-1",
            categoryId = "cat-food",
        )
        val snapshot = baseSnapshot(
            balanceMinor = 500_000L,
            transactions = listOf(priorTx),
        )

        val advice = CaptureBrakeAdvisor.evaluate(
            parsed = sampleExpense(5_000L),
            alreadyPosted = false,
            snapshot = snapshot,
            budgetMode = BudgetMode.MONTHLY,
            monthlyBudgetMinor = 300_000L,
            dailyBudgetMinor = 0L,
            todayIso = "2026-11-24",
        )

        assertEquals(BudgetPaceEngine.PaceLevel.WATCH, advice.paceLevel)
        assertEquals(BrakeSeverity.CAUTION, advice.severity)
    }

    @Test
    fun unbudgetedLedgerOmitsTodayRemainingAndPreservesCommitments() {
        val snapshot = baseSnapshot(balanceMinor = 200_000L)

        val advice = CaptureBrakeAdvisor.evaluate(
            parsed = sampleExpense(3_000L),
            alreadyPosted = false,
            snapshot = snapshot,
            budgetMode = BudgetMode.MONTHLY,
            monthlyBudgetMinor = 0L,
            dailyBudgetMinor = 0L,
            todayIso = "2026-11-24",
        )

        assertNull(advice.todayRemainingMinor)
        assertNull(advice.paceLevel)
        assertEquals(197_000L, advice.availableAfterCommitmentsMinor)
        assertEquals("30天承诺余量 ¥1970.00", advice.summaryLine)
        assertEquals(BrakeSeverity.SAFE, advice.severity)
    }

    @Test
    fun incomeCaptureNeverTriggersFalseExpenseDangerBrake() {
        val priorTx = TransactionSnapshot(
            id = "tx-overspent",
            type = TransactionType.EXPENSE,
            date = "2026-11-24",
            amountMinor = 150_000L,
            accountId = "acc-1",
            categoryId = "cat-food",
        )
        val snapshot = baseSnapshot(
            balanceMinor = 300_000L,
            transactions = listOf(priorTx),
        )
        val incomeParsed = ParsedCapture(
            type = TransactionType.INCOME,
            amountMinor = 50_000L,
            occurredAt = 1_795_500_000_000L,
            counterparty = "转入",
            note = "收款",
            paymentInstrument = "微信零钱",
            matchedRule = "wx_income",
            sourceGroup = CaptureSourceGroup.PAYMENT_APP,
            sourcePackage = "com.tencent.mm",
            dedupKey = "dedup-inc-1",
        )

        val advice = CaptureBrakeAdvisor.evaluate(
            parsed = incomeParsed,
            alreadyPosted = false,
            snapshot = snapshot,
            budgetMode = BudgetMode.MONTHLY,
            monthlyBudgetMinor = 100_000L,
            dailyBudgetMinor = 0L,
            todayIso = "2026-11-24",
        )

        assertEquals(BrakeSeverity.SAFE, advice.severity)
        assertEquals("入账后余量参考", advice.headline)
    }
}

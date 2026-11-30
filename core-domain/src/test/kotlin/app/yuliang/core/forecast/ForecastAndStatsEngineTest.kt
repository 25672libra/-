package app.yuliang.core.forecast

import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.model.AccountSnapshot
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.BudgetPeriod
import app.yuliang.core.model.BudgetScope
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.CategorySnapshot
import app.yuliang.core.model.GoalStatus
import app.yuliang.core.model.OccurrenceDisposition
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.PlanSchedule
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.ReservationEntryReason
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
import app.yuliang.core.planning.BudgetSnapshot
import app.yuliang.core.planning.GoalSnapshot
import app.yuliang.core.planning.LedgerPlanningSnapshot
import app.yuliang.core.planning.OccurrenceSnapshot
import app.yuliang.core.planning.PlanSnapshot
import app.yuliang.core.planning.ReservationEntrySnapshot
import app.yuliang.core.planning.ReservationSnapshot
import app.yuliang.core.stats.StatisticsEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ForecastAndStatsEngineTest {

    private val start = "2026-10-30"
    private val defaultOptions = ForecastOptions(days = 30, includeIncome = true, includeDailyBudget = false)

    private fun baseSnapshot(): LedgerPlanningSnapshot = LedgerPlanningSnapshot(
        timeZone = "Asia/Shanghai",
        accountingCycleStartDay = 1,
        accounts = listOf(
            AccountSnapshot("bank", "银行", AccountType.BANK, "2026-01-01", 100_000L),
            AccountSnapshot("wallet", "钱包", AccountType.WALLET, "2026-01-01", 0L),
        ),
        categories = listOf(
            CategorySnapshot("food", "餐饮", CategoryKind.EXPENSE),
            CategorySnapshot("other", "其他", CategoryKind.EXPENSE),
            CategorySnapshot("income", "收入", CategoryKind.INCOME),
        ),
        sources = emptyList(),
        transactions = emptyList(),
        plans = emptyList(),
        occurrences = emptyList(),
        budgets = emptyList(),
        goals = emptyList(),
        reservations = emptyList(),
        reservationEntries = emptyList(),
    )

    private fun LedgerPlanningSnapshot.withOccurrence(
        id: String,
        date: String,
        amount: Long = 15_100L,
        kind: PlanKind = PlanKind.BILL,
        accountId: String? = "bank",
    ): LedgerPlanningSnapshot = copy(
        plans = plans + PlanSnapshot(
            id = id, name = id, kind = kind, amountMinor = amount,
            categoryId = if (kind == PlanKind.BILL) "food" else "income",
            accountId = accountId, schedule = PlanSchedule.ONCE, intervalMonths = 1, anchorDate = date,
        ),
        occurrences = occurrences + OccurrenceSnapshot(
            id = id, planId = id, sequence = 0, scheduledDate = date, dueDate = date,
            expectedAmountMinor = amount, kind = kind, nameSnapshot = id,
            categoryId = if (kind == PlanKind.BILL) "food" else "income",
            accountId = accountId,
        ),
    )

    private fun LedgerPlanningSnapshot.withReservation(
        id: String,
        amount: Long,
        targetType: ReservationTargetType = ReservationTargetType.FREE,
        targetId: String? = null,
    ): LedgerPlanningSnapshot = copy(
        goals = if (targetType == ReservationTargetType.GOAL) {
            goals + GoalSnapshot(targetId!!, targetId, amount, status = GoalStatus.ACTIVE)
        } else {
            goals
        },
        reservations = reservations + ReservationSnapshot(id, id, targetType, targetId),
        reservationEntries = reservationEntries + ReservationEntrySnapshot(
            id = "alloc-$id", operationId = "alloc-$id", reservationId = id,
            date = "2026-01-01", deltaMinor = amount, reason = ReservationEntryReason.ALLOCATE,
        ),
    )

    private fun purchase(
        amountMinor: Long = 40_000L,
        date: String = start,
        accountId: String = "bank",
        categoryId: String? = null,
        reservationId: String? = null,
        usedMinor: Long = 0L,
        goalId: String? = null,
    ) = PurchaseSimulation(amountMinor, date, accountId, categoryId, reservationId, usedMinor, goalId)

    @Test
    fun f07_dailyCashFreeAndIncomeToggleDoNotChangeInitialCash() {
        val snap = baseSnapshot()
            .withReservation("goal", 35_000L, ReservationTargetType.GOAL, "g")
            .withOccurrence("gpt", "2026-10-31")
            .withOccurrence("allowance", "2026-11-01", 150_000L, PlanKind.INCOME)

        val f = ForecastEngine.forecast(snap, defaultOptions, startIso = start)
        assertEquals(listOf(100_000L, 84_900L, 234_900L), f.days.take(3).map { it.cashMinor })
        assertEquals(listOf(65_000L, 49_900L, 199_900L), f.days.take(3).map { it.freeMinor })
        assertEquals(84_900L, ForecastEngine.forecast(snap, defaultOptions.copy(includeIncome = false), startIso = start).days[2].cashMinor)
        assertEquals(100_000L, f.initialCashMinor)
    }

    @Test
    fun f08_f09_f19_dailyBudgetAssumptionDeductsActualBillsAndPurchaseIncludingOverdueToday() {
        val snap = baseSnapshot()
            .copy(
                transactions = listOf(
                    TransactionSnapshot("meal", TransactionType.EXPENSE, start, 1_000L, "bank", categoryId = "food"),
                ),
                budgets = listOf(
                    BudgetSnapshot("daily", BudgetPeriod.DAILY, BudgetScope.CATEGORY, "food", 1_800L, effectiveFrom = start),
                ),
            )
            .withOccurrence("mealBill", start, 300L)

        val opts = defaultOptions.copy(includeDailyBudget = true)
        val base = ForecastEngine.forecast(snap, opts, startIso = start)
        val sim = ForecastEngine.forecast(snap, opts, purchase(amountMinor = 600L, categoryId = "food"), startIso = start)
        assertEquals(listOf(300L, 500L), base.events.filter { it.date == start }.map { it.amountMinor }.sorted())
        assertEquals(listOf(300L, 600L), sim.events.filter { it.date == start }.map { it.amountMinor }.sorted())

        val impact = ForecastEngine.computeBudgetImpacts(snap, base, sim).single()
        assertEquals(1_000L, impact.actualMinor)
        assertEquals(800L, impact.actualRemainingMinor)
        assertEquals(1_800L, impact.baselineMinor)
        assertEquals(1_900L, impact.simulatedMinor)
        assertEquals(100L, impact.differenceMinor)
        assertEquals(-100L, impact.simulatedRemainingMinor)

        val overdue = baseSnapshot()
            .withOccurrence("past", "2026-10-29", 1_000L)
            .copy(budgets = snap.budgets)
        val overdueForecast = ForecastEngine.forecast(overdue, opts, startIso = start)
        assertEquals(listOf(800L, 1_000L), overdueForecast.events.filter { it.date == start }.map { it.amountMinor }.sorted())
    }

    @Test
    fun f10_f11_overdueIncomeExcludedAndExpenseRunsBeforeSameDayIncome() {
        val snap = baseSnapshot()
            .copy(accounts = listOf(AccountSnapshot("bank", "银行", AccountType.BANK, "2026-01-01", 10_000L)))
            .withOccurrence("pastBill", "2026-10-29")
            .withOccurrence("pastIncome", "2026-10-29", 150_000L, PlanKind.INCOME)
            .withOccurrence("todayIncome", start, 150_000L, PlanKind.INCOME)

        val f = ForecastEngine.forecast(snap, defaultOptions, startIso = start)
        assertEquals(listOf("pastIncome"), f.overdueIncomeIds)
        assertEquals(144_900L, f.days[0].cashMinor)
        assertEquals(-5_100L, f.days[0].lowCashMinor)
        assertEquals(ForecastLow(start, -5_100L), f.lowCash)
        assertEquals("pastBill", f.gaps[0].name)
        assertEquals(-5_100L, f.gaps[0].cashMinor)
    }

    @Test
    fun f12_f13_simulationDeductsOnceAndGoalReserveReducesCorrespondingBucketWithoutMutatingSnapshot() {
        val snap = baseSnapshot().withReservation("goal", 35_000L, ReservationTargetType.GOAL, "g")
        val f = ForecastEngine.forecast(snap, defaultOptions, purchase(), start)
        val g = ForecastEngine.forecast(
            snap, defaultOptions,
            purchase(reservationId = "goal", goalId = "g", usedMinor = 35_000L),
            start,
        )
        assertEquals(60_000L, f.days[0].cashMinor)
        assertEquals(35_000L, f.days[0].reservedMinor)
        assertEquals(25_000L, f.days[0].freeMinor)
        assertEquals(60_000L, g.days[0].cashMinor)
        assertEquals(0L, g.days[0].reservedMinor)
        assertEquals(60_000L, g.days[0].freeMinor)
        assertEquals(0L, g.reservationBalances["goal"])
    }

    @Test
    fun f14_walletInsufficientWhileTotalPositiveAndUnassignedEventsFlagged() {
        val snap = baseSnapshot()
            .withOccurrence("unassigned", start, 1_000L, PlanKind.BILL, accountId = null)
            .copy(
                budgets = listOf(
                    BudgetSnapshot("d", BudgetPeriod.DAILY, BudgetScope.CATEGORY, "food", 1_800L, effectiveFrom = start),
                ),
            )
        val f = ForecastEngine.forecast(
            snap,
            defaultOptions.copy(includeDailyBudget = true),
            purchase(amountMinor = 5_000L, accountId = "wallet"),
            start,
        )
        assertTrue(f.lowCash.amountMinor > 0L)
        assertEquals(-5_000L, f.accountLows.getValue("wallet").amountMinor)
        assertTrue(f.hasIncompleteAccountForecast)
        assertTrue(f.unassigned.any { it.kind == ForecastEventKind.BILL })
        assertTrue(f.unassigned.any { it.kind == ForecastEventKind.DAILY_BUDGET })
    }

    @Test
    fun f17_30And90DayBoundariesAndBillReserveCappedAtExpectedAmount() {
        val snap = baseSnapshot()
            .withOccurrence("outside", LedgerDate.addDays(start, 30), 10_000L)
            .withReservation("outsideR", 20_000L, ReservationTargetType.OCCURRENCE, "outside")
            .withOccurrence("inside", LedgerDate.addDays(start, 29), 10_000L)
            .withReservation("insideR", 20_000L, ReservationTargetType.OCCURRENCE, "inside")

        val f30 = ForecastEngine.forecast(snap, defaultOptions, startIso = start)
        assertEquals(30, f30.days.size)
        assertEquals(1, f30.events.size)
        assertEquals(90_000L, f30.days.last().cashMinor)
        assertEquals(30_000L, f30.days.last().reservedMinor)
        assertEquals(60_000L, f30.days.last().freeMinor)

        val f90 = ForecastEngine.forecast(snap, defaultOptions.copy(days = 90), startIso = start)
        assertEquals(90, f90.days.size)
        assertEquals(LedgerDate.addDays(start, 89), f90.end)
        assertEquals(2, f90.events.size)
    }

    @Test
    fun f20_invalidPurchaseInputsRejectedWhileFreeReservationAllowed() {
        val snap = baseSnapshot()
            .withOccurrence("bill", start)
            .withReservation("billR", 10_000L, ReservationTargetType.OCCURRENCE, "bill")
            .withReservation("goalR", 10_000L, ReservationTargetType.GOAL, "goal")
            .withReservation("freeR", 10_000L)

        val invalidPurchases = listOf(
            purchase(amountMinor = 0L),
            purchase(amountMinor = Money.MAX_MINOR + 1L),
            purchase(date = "2026-10-29"),
            purchase(date = LedgerDate.addDays(start, 30)),
            purchase(accountId = "missing"),
            purchase(categoryId = "income"),
            purchase(reservationId = "billR", usedMinor = 100L),
            purchase(reservationId = "goalR", goalId = "wrong", usedMinor = 100L),
            purchase(reservationId = "goalR", goalId = "goal", usedMinor = 10_001L),
            purchase(usedMinor = 1L),
        )
        for (bad in invalidPurchases) {
            assertThrows(IllegalArgumentException::class.java) {
                ForecastEngine.forecast(snap, defaultOptions, bad, start)
            }
        }
        val ok = ForecastEngine.forecast(
            snap, defaultOptions,
            purchase(reservationId = "freeR", usedMinor = 10_000L),
            start,
        )
        assertEquals(10_000L, ok.days[0].reservedMinor)
    }

    @Test
    fun settledSkippedCancelledExcludedAndRescheduledTakesEffectImmediately() {
        var snap = baseSnapshot()
            .withOccurrence("settled", "2026-11-20", 1_000L)
            .withOccurrence("skipped", "2026-11-20", 1_000L)
            .withOccurrence("cancelled", "2026-11-20", 1_000L)
            .withOccurrence("moved", "2026-11-20", 1_000L)
            .copy(
                transactions = listOf(
                    TransactionSnapshot(
                        id = "paid", type = TransactionType.EXPENSE, date = start,
                        amountMinor = 1_000L, accountId = "bank", categoryId = "food", occurrenceId = "settled",
                    ),
                ),
            )
        val updatedOccs = snap.occurrences.map { occ ->
            when (occ.id) {
                "skipped" -> occ.copy(disposition = OccurrenceDisposition.SKIPPED)
                "cancelled" -> occ.copy(disposition = OccurrenceDisposition.CANCELLED)
                "moved" -> occ.copy(dueDate = LedgerDate.addDays(start, 30))
                else -> occ
            }
        }
        snap = snap.copy(occurrences = updatedOccs)
        val f0 = ForecastEngine.forecast(snap, defaultOptions, startIso = start)
        assertEquals(0, f0.events.size)
        assertEquals(99_000L, f0.initialCashMinor)

        val movedBack = snap.copy(
            occurrences = snap.occurrences.map {
                if (it.id == "moved") it.copy(dueDate = start) else it
            },
        )
        assertEquals(listOf("moved"), ForecastEngine.forecast(movedBack, defaultOptions, startIso = start).events.map { it.occurrenceId })
    }

    @Test
    fun p1_05_budgetImpactsPartialMonthCoverageAndUnclassifiedPurchase() {
        val snap = baseSnapshot().copy(
            transactions = listOf(
                TransactionSnapshot("oldMeal", TransactionType.EXPENSE, "2026-10-01", 1_000L, "bank", categoryId = "food"),
            ),
            budgets = listOf(
                BudgetSnapshot("total", BudgetPeriod.MONTHLY, BudgetScope.ALL_EXPENSE, null, 10_000L, effectiveFrom = "2026-10-01"),
                BudgetSnapshot("food", BudgetPeriod.MONTHLY, BudgetScope.CATEGORY, "food", 10_000L, effectiveFrom = "2026-10-01"),
                BudgetSnapshot("daily", BudgetPeriod.DAILY, BudgetScope.CATEGORY, "food", 1_800L, effectiveFrom = "2026-10-01"),
            ),
        )
        val opts = defaultOptions.copy(includeDailyBudget = true)
        val base = ForecastEngine.forecast(snap, opts, startIso = start)
        val curSim = ForecastEngine.forecast(snap, opts, purchase(amountMinor = 2_000L, categoryId = "food"), start)
        val curTotal = ForecastEngine.computeBudgetImpacts(snap, base, curSim).single { it.budgetId == "total" && it.monthOrDay == "2026-10" }
        assertEquals(1_000L, curTotal.actualMinor)
        assertEquals(9_000L, curTotal.actualRemainingMinor)
        assertEquals(4_600L, curTotal.baselineMinor)
        assertEquals(4_800L, curTotal.simulatedMinor)
        assertEquals(200L, curTotal.differenceMinor)
        assertFalse(curTotal.partial)
        assertEquals(start, curTotal.coveredFrom)
        assertEquals("2026-10-31", curTotal.coveredTo)

        val nextSim = ForecastEngine.forecast(snap, opts, purchase(date = "2026-11-20", amountMinor = 2_000L, categoryId = null), start)
        val nextImpacts = ForecastEngine.computeBudgetImpacts(snap, base, nextSim, "2026-11-20")
        val nextTotal = nextImpacts.single { it.budgetId == "total" && it.monthOrDay == "2026-11" }
        assertEquals(0L, nextTotal.actualMinor)
        assertEquals(2_000L, nextTotal.differenceMinor)
        assertTrue(nextTotal.partial)
        assertTrue(nextTotal.coverageLabel.contains(ForecastEngine.PARTIAL_MONTH_NOTE))
        assertEquals("2026-11-01", nextTotal.coveredFrom)
        assertEquals("2026-11-28", nextTotal.coveredTo)
        assertEquals(0L, nextImpacts.single { it.budgetId == "food" && it.monthOrDay == "2026-11" }.differenceMinor)

        val f90 = ForecastEngine.forecast(snap, opts.copy(days = 90), startIso = start)
        assertFalse(ForecastEngine.computeBudgetImpacts(snap, f90, f90).first { it.monthOrDay == "2026-11" }.partial)
    }

    @Test
    fun monthlyAllDailyBudgetsDoNotGenerateExtraDeductionsAndBillReserveReleasedOnce() {
        val snap = baseSnapshot()
            .withOccurrence("allowance", "2026-11-20", 150_000L, PlanKind.INCOME)
            .copy(
                budgets = listOf(
                    BudgetSnapshot("month", BudgetPeriod.MONTHLY, BudgetScope.ALL_EXPENSE, null, 60_000L, effectiveFrom = "2026-10-01"),
                    BudgetSnapshot("allDaily", BudgetPeriod.DAILY, BudgetScope.ALL_EXPENSE, null, 1_800L, effectiveFrom = start),
                ),
            )
        val f = ForecastEngine.forecast(snap, defaultOptions.copy(includeDailyBudget = true), startIso = start)
        assertEquals(listOf(ForecastEventKind.INCOME), f.events.map { it.kind })
        assertEquals(100_000L, f.days.first { it.date == "2026-11-19" }.cashMinor)
        assertEquals(250_000L, f.days.first { it.date == "2026-11-20" }.cashMinor)

        // 账单结清并消费专款后，不再预测且无二次扣减 L
        val billSnap = baseSnapshot()
            .withOccurrence("gpt", start)
            .withReservation("gptR", 10_000L, ReservationTargetType.OCCURRENCE, "gpt")
            .withReservation("goalR", 35_000L, ReservationTargetType.GOAL, "goal")
        val beforeSettle = ForecastEngine.forecast(billSnap, defaultOptions, startIso = start)
        assertEquals(84_900L, beforeSettle.days[0].cashMinor)
        assertEquals(35_000L, beforeSettle.days[0].reservedMinor)
        assertEquals(49_900L, beforeSettle.days[0].freeMinor)

        val afterSettle = billSnap.copy(
            transactions = listOf(
                TransactionSnapshot("pay", TransactionType.EXPENSE, start, 15_100L, "bank", categoryId = "food", occurrenceId = "gpt"),
            ),
            reservationEntries = billSnap.reservationEntries + ReservationEntrySnapshot(
                id = "spend", operationId = "pay", reservationId = "gptR", date = start,
                deltaMinor = -10_000L, reason = ReservationEntryReason.SPEND, transactionId = "pay",
            ),
        )
        val afterForecast = ForecastEngine.forecast(afterSettle, defaultOptions, startIso = start)
        assertEquals(84_900L, afterForecast.days[0].cashMinor)
        assertEquals(35_000L, afterForecast.days[0].reservedMinor)
        assertEquals(49_900L, afterForecast.days[0].freeMinor)
    }

    @Test
    fun s01_statisticsRespectsPersonalExpenseRefundsAaExcludedAndAccountingCycles() {
        val snap = baseSnapshot()
            .copy(
                accountingCycleStartDay = 20,
                accounts = listOf(
                    AccountSnapshot("bank", "银行", AccountType.BANK, "2026-01-01", 100_000L),
                    AccountSnapshot("wallet", "钱包", AccountType.WALLET, "2026-01-01", -500L, archivedAt = 123L),
                ),
                transactions = listOf(
                    // 10 月普通消费 1000
                    TransactionSnapshot("first", TransactionType.EXPENSE, "2026-10-01", 1_000L, "bank", categoryId = "food"),
                    // 9 月消费 2000
                    TransactionSnapshot("end", TransactionType.EXPENSE, "2026-09-30", 2_000L, "bank", categoryId = "other"),
                    // 10 月收入 150000
                    TransactionSnapshot("inc", TransactionType.INCOME, "2026-10-20", 150_000L, "bank", categoryId = "income"),
                    // 转账/校正不入收支
                    TransactionSnapshot("xfer", TransactionType.TRANSFER, start, 10_000L, "bank", toAccountId = "wallet"),
                    TransactionSnapshot("adj", TransactionType.ADJUSTMENT, start, 100L, "bank", direction = app.yuliang.core.model.AdjustmentDirection.INCREASE),
                    // AA 2人 + 部分退款：原始 2000，退款 500 -> 净额 1500 -> AA折算 750；即使 budgetExcluded 仍入个人实际支出
                    TransactionSnapshot(
                        id = "aa-part", type = TransactionType.EXPENSE, date = start, amountMinor = 2_000L,
                        accountId = "bank", categoryId = "food",
                        refundMark = RefundMark.PARTIAL_REFUNDED_EXPENSE, budgetExcluded = true, aaShares = 2,
                    ),
                    TransactionSnapshot(
                        id = "aa-refund", type = TransactionType.INCOME, date = start, amountMinor = 500L,
                        accountId = "bank", categoryId = "income",
                        refundMark = RefundMark.REFUND_INCOME, refundOfTxId = "aa-part",
                    ),
                    // 目标消费 500
                    TransactionSnapshot("goalSpend", TransactionType.EXPENSE, start, 500L, "bank", categoryId = "other", goalId = "goal"),
                ),
            )
            .withReservation("goalR", 35_000L, ReservationTargetType.GOAL, "goal")
            .withOccurrence("expected", start, 80_000L)

        // 自然月 2026-10
        val nat = StatisticsEngine.compute(snap, "2026-10", useAccountingCycle = false, todayIso = start)
        assertEquals(150_000L, nat.incomeMinor)
        assertEquals(1_000L + 750L + 500L, nat.expenseMinor)
        assertEquals(2_000L, nat.trend[nat.trend.size - 2].expenseMinor)
        assertEquals(2_250L, nat.expenseCategories.sumOf { it.amountMinor })
        assertEquals(35_000L, nat.goals.single().reservedMinor)
        assertEquals(500L, nat.goals.single().spentMinor)
        // 含负余额及归档账户
        assertEquals(2, nat.accounts.size)
        assertEquals(9_500L, nat.accounts.first { it.id == "wallet" }.balanceMinor)

        // 会计周期 2026-10 (2026-10-20 ~ 2026-11-19)：不含 10-01 的 1000
        val cyc = StatisticsEngine.compute(snap, "2026-10", useAccountingCycle = true, todayIso = start)
        assertEquals("2026-10-20", cyc.startIso)
        assertEquals("2026-11-19", cyc.endIso)
        assertEquals(1_250L, cyc.expenseMinor)

        // 零分母无 NaN，1900-01 趋势仅 1 条
        val zero = StatisticsEngine.compute(baseSnapshot(), "2026-10", todayIso = start)
        assertTrue(zero.expenseCategories.all { it.ratio == 0.0 })
        assertEquals(1, StatisticsEngine.compute(baseSnapshot(), "1900-01", todayIso = start).trend.size)
    }

    @Test
    fun canConvertPurchaseToRealExpenseOnlyTodayWithCategory() {
        assertFalse(ForecastEngine.canConvertPurchaseToRealExpense(purchase(date = start, categoryId = null), start))
        assertFalse(ForecastEngine.canConvertPurchaseToRealExpense(purchase(date = "2026-10-31", categoryId = "food"), start))
        assertTrue(ForecastEngine.canConvertPurchaseToRealExpense(purchase(date = start, categoryId = "food"), start))
    }
}

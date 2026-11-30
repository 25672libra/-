package app.yuliang.core.planning

import app.yuliang.core.model.AccountSnapshot
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.BudgetPeriod
import app.yuliang.core.model.BudgetScope
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.CategorySnapshot
import app.yuliang.core.model.GoalStatus
import app.yuliang.core.model.IncomeSourceSnapshot
import app.yuliang.core.model.OccurrenceDisposition
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.PlanSchedule
import app.yuliang.core.model.ReservationEntryReason
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanningEngineTest {

    private fun baseSnapshot(): LedgerPlanningSnapshot = LedgerPlanningSnapshot(
        timeZone = "Asia/Shanghai",
        accountingCycleStartDay = 1,
        accounts = listOf(
            AccountSnapshot("bank", "银行卡", AccountType.BANK, "2026-01-01", 100_000L),
        ),
        categories = listOf(
            CategorySnapshot("expense", "订阅", CategoryKind.EXPENSE),
            CategorySnapshot("food", "餐饮", CategoryKind.EXPENSE),
            CategorySnapshot("income", "收入", CategoryKind.INCOME),
        ),
        sources = listOf(
            IncomeSourceSnapshot("source", "生活费"),
        ),
        transactions = emptyList(),
        plans = emptyList(),
        occurrences = emptyList(),
        budgets = emptyList(),
        goals = emptyList(),
        reservations = emptyList(),
        reservationEntries = emptyList(),
    )

    @Test
    fun termsAtAndOverrideFieldsPreserveManualEdits() {
        val plan = PlanSnapshot(
            id = "gpt",
            name = "GPT",
            kind = PlanKind.BILL,
            amountMinor = 15_100L,
            categoryId = "expense",
            accountId = "bank",
            schedule = PlanSchedule.MONTHLY,
            intervalMonths = 1,
            anchorDate = "2026-01-31",
            changes = listOf(
                PlanTermsChange("2026-11-01", 18_000L, "expense", accountId = "bank"),
            ),
        )
        assertEquals(15_100L, PlanningEngine.termsAt(plan, "2026-10-31").amountMinor)
        assertEquals(18_000L, PlanningEngine.termsAt(plan, "2026-11-01").amountMinor)
        assertEquals(18_000L, PlanningEngine.termsAt(plan, "2026-11-30").amountMinor)

        // P18: 已改期到 11-02 的 10-31 实例按 scheduledDate=10-31 生效，且保留 overrideFields
        val overriddenOcc = OccurrenceSnapshot(
            id = "o-oct",
            planId = "gpt",
            sequence = 9,
            scheduledDate = "2026-10-31",
            dueDate = "2026-11-02",
            expectedAmountMinor = 12_000L,
            kind = PlanKind.BILL,
            nameSnapshot = "GPT",
            categoryId = "expense",
            accountId = "bank",
            overrideFields = setOf(OccurrenceOverrideFields.DUE_DATE, OccurrenceOverrideFields.EXPECTED_AMOUNT_MINOR),
        )
        val refreshedOct = PlanningEngine.applyTermsChangeToOccurrence(plan, overriddenOcc)
        assertEquals(12_000L, refreshedOct.expectedAmountMinor)

        // 11-30 无覆盖则跟随新版条款 18_000
        val novOcc = OccurrenceSnapshot(
            id = "o-nov",
            planId = "gpt",
            sequence = 10,
            scheduledDate = "2026-11-30",
            dueDate = "2026-11-30",
            expectedAmountMinor = 15_100L,
            kind = PlanKind.BILL,
            nameSnapshot = "GPT",
            categoryId = "expense",
            accountId = "bank",
        )
        val refreshedNov = PlanningEngine.applyTermsChangeToOccurrence(plan, novOcc)
        assertEquals(18_000L, refreshedNov.expectedAmountMinor)
    }

    @Test
    fun syncProbeAndShared512QuotaIncludingInactiveHistoricalGaps() {
        val activePlan = PlanSnapshot(
            id = "p-active",
            name = "订阅",
            kind = PlanKind.BILL,
            amountMinor = 1_000L,
            categoryId = "expense",
            accountId = "bank",
            schedule = PlanSchedule.MONTHLY,
            intervalMonths = 1,
            anchorDate = "2026-01-31",
        )
        val stoppedPlan = PlanSnapshot(
            id = "p-stopped",
            name = "旧订阅",
            kind = PlanKind.BILL,
            amountMinor = 2_000L,
            categoryId = "expense",
            accountId = "bank",
            schedule = PlanSchedule.MONTHLY,
            intervalMonths = 1,
            anchorDate = "2026-01-31",
            endDate = "2026-04-30",
            active = false,
        )
        val existingSeqs = mapOf(
            "p-stopped" to setOf(0, 2, 3), // 缺漏 sequence=1 (2026-02-28)
        )
        val through = PlanningEngine.syncHorizon("2026-10-30") // 2027-01-30
        assertTrue(PlanningEngine.needsMaterialization(listOf(activePlan, stoppedPlan), existingSeqs, through))

        // 共享额度测试：2 计划共需 13 + 1 = 14 条，给额度 5 应截断并标记 complete=false
        val partial = PlanningEngine.planMaterializeBatch(
            plans = listOf(activePlan, stoppedPlan),
            existingSequencesByPlan = existingSeqs,
            throughDate = through,
            sharedLimit = 5,
        )
        assertEquals(5, partial.generatedCount)
        assertFalse(partial.complete)

        // 给足额度 512，应把停用计划遗漏的 2026-02-28 (sequence=1) 也补出且不超 endDate
        val full = PlanningEngine.planMaterializeBatch(
            plans = listOf(activePlan, stoppedPlan),
            existingSequencesByPlan = existingSeqs,
            throughDate = through,
        )
        assertTrue(full.complete)
        val stoppedSpecs = full.specs.filter { it.planId == "p-stopped" }
        assertEquals(listOf(1), stoppedSpecs.map { it.sequence })
        assertEquals("2026-02-28", stoppedSpecs.single().scheduledDate)
    }

    @Test
    fun outsideStoppedRangeAndSettlementUndoOutcomeMatrix() {
        val planUnretained = PlanSnapshot(
            id = "p1",
            name = "GPT",
            kind = PlanKind.BILL,
            amountMinor = 15_100L,
            categoryId = "expense",
            schedule = PlanSchedule.MONTHLY,
            intervalMonths = 1,
            anchorDate = "2026-10-30",
            endDate = "2026-10-31",
            active = false,
            retainedIds = emptyList(),
        )
        val occInRange = OccurrenceSnapshot(
            id = "o0",
            planId = "p1",
            sequence = 0,
            scheduledDate = "2026-10-30",
            dueDate = "2026-10-30",
            expectedAmountMinor = 15_100L,
            kind = PlanKind.BILL,
            nameSnapshot = "GPT",
            categoryId = "expense",
        )
        // 原始在范围内但改期越界到 11-30
        val occRescheduledOut = occInRange.copy(dueDate = "2026-11-30")
        assertFalse(PlanningEngine.isOutsideStoppedRange(planUnretained, occInRange))
        assertTrue(PlanningEngine.isOutsideStoppedRange(planUnretained, occRescheduledOut))
        assertEquals(SettlementUndoOutcome.PENDING, PlanningEngine.settlementUndoOutcome(planUnretained, occInRange))
        assertEquals(SettlementUndoOutcome.CANCELLED, PlanningEngine.settlementUndoOutcome(planUnretained, occRescheduledOut))

        // 明确保留则仍回到 PENDING
        val planRetained = planUnretained.copy(retainedIds = listOf("o0"))
        assertEquals(SettlementUndoOutcome.PENDING, PlanningEngine.settlementUndoOutcome(planRetained, occRescheduledOut))
    }

    @Test
    fun successorProtectedDateChecksFuturePrepaidAndRetained() {
        val occs = listOf(
            OccurrenceSnapshot(
                id = "o-prepaid",
                planId = "old",
                sequence = 2,
                scheduledDate = "2026-12-30",
                dueDate = "2026-12-30",
                expectedAmountMinor = 15_100L,
                kind = PlanKind.BILL,
                nameSnapshot = "GPT",
                categoryId = "expense",
            ),
        )
        val protectedMax = PlanningEngine.findSuccessorProtectedMaxDate(
            planOccurrences = occs,
            settledOccurrenceIds = setOf("o-prepaid"),
            keepIds = emptySet(),
            effectiveFrom = "2026-11-01",
        )
        assertEquals("2026-12-30", protectedMax)

        assertThrows(IllegalArgumentException::class.java) {
            PlanningEngine.validateSuccessorAnchorDate("2026-12-30", "2026-11-01", protectedMax)
        }
        PlanningEngine.validateSuccessorAnchorDate("2027-01-01", "2026-11-01", protectedMax)
    }

    @Test
    fun assertReservationReceiverCoversAllNineStates() {
        val pendingOcc = OccurrenceSnapshot(
            id = "occ-pending", planId = "p", sequence = 0,
            scheduledDate = "2026-10-30", dueDate = "2026-10-30",
            expectedAmountMinor = 1_000L, kind = PlanKind.BILL, nameSnapshot = "账单", categoryId = "expense",
        )
        val settledOcc = pendingOcc.copy(id = "occ-settled")
        val skippedOcc = pendingOcc.copy(id = "occ-skipped", disposition = OccurrenceDisposition.SKIPPED)
        val cancelledOcc = pendingOcc.copy(id = "occ-cancelled", disposition = OccurrenceDisposition.CANCELLED)

        val occsById = listOf(pendingOcc, settledOcc, skippedOcc, cancelledOcc).associateBy { it.id }
        val settledIds = setOf("occ-settled")
        val goalsById = mapOf(
            "g-active" to GoalSnapshot("g-active", "活跃", 10_000L, status = GoalStatus.ACTIVE),
            "g-done" to GoalSnapshot("g-done", "完成", 10_000L, status = GoalStatus.COMPLETED),
            "g-abandon" to GoalSnapshot("g-abandon", "放弃", 10_000L, status = GoalStatus.ABANDONED),
        )

        // 合法接收方：pending、active、free
        PlanningEngine.assertReservationReceiver(
            ReservationSnapshot("r1", "待确认", ReservationTargetType.OCCURRENCE, "occ-pending"),
            occsById, settledIds, goalsById,
        )
        PlanningEngine.assertReservationReceiver(
            ReservationSnapshot("r2", "活跃目标", ReservationTargetType.GOAL, "g-active"),
            occsById, settledIds, goalsById,
        )
        PlanningEngine.assertReservationReceiver(
            ReservationSnapshot("r3", "自由", ReservationTargetType.FREE, null),
            occsById, settledIds, goalsById,
        )

        // 非法接收方：archived、settled、skipped、cancelled、completed、abandoned
        val invalid = listOf(
            ReservationSnapshot("x1", "归档", ReservationTargetType.FREE, null, archivedAt = 123L),
            ReservationSnapshot("x2", "已结", ReservationTargetType.OCCURRENCE, "occ-settled"),
            ReservationSnapshot("x3", "跳过", ReservationTargetType.OCCURRENCE, "occ-skipped"),
            ReservationSnapshot("x4", "取消", ReservationTargetType.OCCURRENCE, "occ-cancelled"),
            ReservationSnapshot("x5", "已完成", ReservationTargetType.GOAL, "g-done"),
            ReservationSnapshot("x6", "已放弃", ReservationTargetType.GOAL, "g-abandon"),
        )
        for (res in invalid) {
            assertThrows(IllegalStateException::class.java) {
                PlanningEngine.assertReservationReceiver(res, occsById, settledIds, goalsById)
            }
        }
    }

    @Test
    fun commitmentsSavingsAdviceAndLiveReferencesWorkAsSpecified() {
        val snap = baseSnapshot().copy(
            plans = listOf(
                PlanSnapshot(
                    id = "p1", name = "GPT", kind = PlanKind.BILL, amountMinor = 15_100L,
                    categoryId = "expense", accountId = "bank", schedule = PlanSchedule.ONCE,
                    intervalMonths = 1, anchorDate = "2026-11-10",
                    changes = listOf(PlanTermsChange("2026-12-01", 18_000L, "food", accountId = "bank")),
                ),
            ),
            occurrences = listOf(
                OccurrenceSnapshot(
                    id = "o1", planId = "p1", sequence = 0,
                    scheduledDate = "2026-11-10", dueDate = "2026-11-10",
                    expectedAmountMinor = 15_100L, kind = PlanKind.BILL,
                    nameSnapshot = "GPT", categoryId = "expense", accountId = "bank",
                ),
            ),
            goals = listOf(GoalSnapshot("g1", "黑五", 35_000L, "2026-11-03", GoalStatus.ACTIVE)),
            reservations = listOf(
                ReservationSnapshot("rg", "黑五", ReservationTargetType.GOAL, "g1"),
                ReservationSnapshot("rb", "当期", ReservationTargetType.OCCURRENCE, "o1"),
            ),
            reservationEntries = listOf(
                ReservationEntrySnapshot("e1", "op1", "rg", "2026-10-30", 35_000L, ReservationEntryReason.ALLOCATE),
                ReservationEntrySnapshot("e2", "op2", "rb", "2026-10-30", 10_000L, ReservationEntryReason.ALLOCATE),
            ),
        )
        // 总现金 100000 - 总预留 45000 - 未覆盖账单 5100 = 49900
        val comm = PlanningEngine.computeCommitments(snap, 100_000L, "2026-10-30", "2026-11-28")
        assertEquals(45_000L, comm.totalReservedMinor)
        assertEquals(15_100L, comm.billsMinor)
        assertEquals(5_100L, comm.uncoveredBillsMinor)
        assertEquals(49_900L, comm.availableAfterCommitmentsMinor)

        // 储蓄建议向上取整 & 过期返回 null
        assertEquals(1L, PlanningEngine.computeSavingsAdvice(2L, 0L, "2026-11-03", "2026-10-30").dailyMinor)
        assertNull(PlanningEngine.computeSavingsAdvice(100L, 0L, "2026-10-29", "2026-10-30").dailyMinor)

        // changes 中引用的分类 "food" 应命中 liveReference
        assertTrue(
            PlanningEngine.hasLiveReference(
                snap.plans, snap.occurrences, emptySet(), RefField.CATEGORY_ID, "food", "2026-10-30",
            ),
        )
        assertFalse(
            PlanningEngine.hasLiveReference(
                snap.plans, snap.occurrences, emptySet(), RefField.SOURCE_ID, "source", "2026-10-30",
            ),
        )
    }

    @Test
    fun budgetUsedAppliesThreeCalibersAndOverlapValidation() {
        val snap = baseSnapshot().copy(
            transactions = listOf(
                // 餐饮 AA 两人 1001 -> 个人/预算 501
                TransactionSnapshot("t1", TransactionType.EXPENSE, "2026-10-30", 1_001L, "bank", categoryId = "food", aaShares = 2),
                // 不计入预算 2000 -> 预算贡献 0
                TransactionSnapshot("t2", TransactionType.EXPENSE, "2026-10-30", 2_000L, "bank", categoryId = "food", budgetExcluded = true),
            ),
        )
        val daily = BudgetSnapshot("b1", BudgetPeriod.DAILY, BudgetScope.CATEGORY, "food", 1_800L, effectiveFrom = "2026-10-01")
        assertEquals(501L, PlanningEngine.budgetUsed(snap.transactions, daily, "2026-10-30"))
        assertEquals(0L, PlanningEngine.budgetUsed(snap.transactions, daily, "2026-10-31"))

        val categoriesById = snap.categories.associateBy { it.id }
        val overlap = BudgetSnapshot("b2", BudgetPeriod.DAILY, BudgetScope.CATEGORY, "food", 2_000L, effectiveFrom = "2026-10-10")
        assertThrows(IllegalStateException::class.java) {
            PlanningEngine.validateBudgetRule(overlap, listOf(daily), categoriesById)
        }
    }
}

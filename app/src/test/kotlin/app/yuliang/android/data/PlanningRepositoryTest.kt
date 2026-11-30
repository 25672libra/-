package app.yuliang.android.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.yuliang.android.data.backup.BackupRepository
import app.yuliang.android.data.db.YuliangDatabase
import app.yuliang.android.data.repository.LedgerRepository
import app.yuliang.android.data.repository.PatchField
import app.yuliang.android.data.repository.PlanningRepository
import app.yuliang.core.forecast.ForecastEngine
import app.yuliang.core.forecast.ForecastOptions
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.BudgetPeriod
import app.yuliang.core.model.BudgetScope
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.GoalStatus
import app.yuliang.core.model.OccurrenceDisposition
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.PlanSchedule
import app.yuliang.core.model.ReservationEntryReason
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.model.TransactionType
import app.yuliang.core.planning.PlanTermsChange
import app.yuliang.core.planning.PlanningEngine
import app.yuliang.core.stats.StatisticsEngine
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlanningRepositoryTest {

    private lateinit var db: YuliangDatabase
    private lateinit var ledgerRepo: LedgerRepository
    private lateinit var planningRepo: PlanningRepository
    private lateinit var backupRepo: BackupRepository
    private lateinit var epoch: String

    // Asia/Shanghai = 2026-10-30 12:00:00
    private val fixedClock = Clock.fixed(Instant.parse("2026-10-30T04:00:00Z"), ZoneOffset.UTC)
    private val today = "2026-10-30"

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = YuliangDatabase.createInMemory(context)
        ledgerRepo = LedgerRepository(db, fixedClock)
        planningRepo = PlanningRepository(db, ledgerRepo, fixedClock)
        backupRepo = BackupRepository(db, fixedClock)
        epoch = ledgerRepo.ensureInitialized().epoch

        ledgerRepo.saveAccount(
            LedgerRepository.SaveAccountCommand("bank", "银行", AccountType.BANK, "2026-01-01", 100_000L),
            epoch,
            "op-acc-bank",
        )
        ledgerRepo.saveCategory(
            LedgerRepository.SaveCategoryCommand("expense", "订阅", CategoryKind.EXPENSE),
            epoch,
            "op-cat-exp",
        )
        ledgerRepo.saveCategory(
            LedgerRepository.SaveCategoryCommand("food", "餐饮", CategoryKind.EXPENSE),
            epoch,
            "op-cat-food",
        )
        ledgerRepo.saveCategory(
            LedgerRepository.SaveCategoryCommand("income", "收入", CategoryKind.INCOME),
            epoch,
            "op-cat-inc",
        )
        ledgerRepo.saveIncomeSource(
            LedgerRepository.SaveIncomeSourceCommand("source", "生活费"),
            epoch,
            "op-src",
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun billPlanCmd(
        id: String = "gpt",
        anchorDate: String = today,
        schedule: PlanSchedule = PlanSchedule.MONTHLY,
        intervalMonths: Int = 1,
        amountMinor: Long = 15_100L,
        accountId: String? = "bank",
    ) = PlanningRepository.CreatePlanCommand(
        id = id,
        name = "GPT",
        kind = PlanKind.BILL,
        amountMinor = amountMinor,
        categoryId = "expense",
        accountId = accountId,
        schedule = schedule,
        intervalMonths = intervalMonths,
        anchorDate = anchorDate,
    )

    @Test
    fun p18_p19_termsVersionChangePreservesOverrideFieldsAndSyncRepairsStoppedHistoricalGaps() = runTest {
        planningRepo.createPlan(billPlanCmd(anchorDate = "2026-01-31"), epoch, "op-plan")
        val octOcc = db.planningDao().getOccurrencesByPlanId("gpt").single { it.scheduledDate == "2026-10-31" }
        planningRepo.editOccurrence(
            occurrenceId = octOcc.id,
            expectedRevision = octOcc.revision,
            patch = PlanningRepository.EditOccurrencePatch(
                dueDate = PatchField.Set("2026-11-02"),
                expectedAmountMinor = PatchField.Set(12_000L),
            ),
            expectedEpoch = epoch,
            operationId = "op-override",
        )
        planningRepo.changePlanTerms(
            planId = "gpt",
            expectedRevision = 0,
            change = PlanTermsChange("2026-11-01", 18_000L, "food", accountId = "bank"),
            expectedEpoch = epoch,
            operationId = "op-terms",
        )

        val afterTerms = db.planningDao().getOccurrencesByPlanId("gpt")
        val octUpdated = afterTerms.single { it.id == octOcc.id }
        val novUpdated = afterTerms.single { it.scheduledDate == "2026-11-30" }
        assertEquals(12_000L, octUpdated.expectedAmountMinor)
        assertEquals(18_000L, novUpdated.expectedAmountMinor)
        assertEquals("food", novUpdated.categoryId)

        // 停止计划并显式保留已改期到 11-02 的 10-31 实例
        val planBeforeStop = db.planningDao().getPlanById("gpt")!!
        planningRepo.stopPlan("gpt", planBeforeStop.revision, "2026-11-01", listOf(octOcc.id), epoch, "op-stop")
        val occsAfterStop = db.planningDao().getOccurrencesByPlanId("gpt")
        assertEquals(OccurrenceDisposition.OPEN, occsAfterStop.single { it.id == octOcc.id }.disposition)
        assertEquals(OccurrenceDisposition.CANCELLED, occsAfterStop.single { it.scheduledDate == "2026-11-30" }.disposition)

        // 模拟遗漏历史 2026-02-28：删除该期，sync 应只补回 2026-02-28 而不复活未来实例
        val feb = occsAfterStop.single { it.scheduledDate == "2026-02-28" }
        db.openHelper.writableDatabase.execSQL("DELETE FROM occurrences WHERE id = ?", arrayOf(feb.id))
        assertTrue(planningRepo.syncOccurrences(epoch))
        // 再次 sync 应为只读且不再写库
        assertFalse(planningRepo.syncOccurrences(epoch))

        val finalOccs = db.planningDao().getOccurrencesByPlanId("gpt")
        assertTrue(finalOccs.any { it.scheduledDate == "2026-02-28" })
        assertEquals(0, finalOccs.count { it.scheduledDate > "2026-10-31" && it.disposition == OccurrenceDisposition.OPEN })
    }

    @Test
    fun p17_linkExistingTransactionWithFreeReserveRestoresOldReserveAndSpendsNewOnce() = runTest {
        planningRepo.createReservation(
            PlanningRepository.CreateReservationCommand("free", "自由", ReservationTargetType.FREE),
            epoch,
            "op-free",
        )
        planningRepo.adjustReservation("free", 0, 10_000L, epoch, "op-alloc")
        planningRepo.consumeReservation(
            PlanningRepository.ConsumeReservationCommand("bank", today, 10_000L, "expense", "既有支出", "free", 10_000L),
            epoch,
            "op-consume",
        )
        planningRepo.createPlan(billPlanCmd(schedule = PlanSchedule.ONCE, amountMinor = 10_000L), epoch, "op-plan")
        val occ = db.planningDao().getOccurrencesByPlanId("gpt").single()
        val tx = db.ledgerDao().getAllTransactions().single()

        planningRepo.createReservation(
            PlanningRepository.CreateReservationCommand("billr", "账单", ReservationTargetType.OCCURRENCE, occ.id),
            epoch,
            "op-billr",
        )
        planningRepo.adjustReservation("billr", 0, 10_000L, epoch, "op-alloc-b")
        planningRepo.settleOccurrence(
            PlanningRepository.SettleOccurrenceCommand(
                occurrenceId = occ.id,
                expectedRevision = occ.revision,
                accountId = "bank",
                amountMinor = 10_000L,
                date = today,
                existingTxId = tx.id,
                existingTxRevision = tx.revision,
            ),
            epoch,
            "op-link",
        )

        assertEquals(1, db.ledgerDao().getAllTransactions().size)
        assertEquals(90_000L, db.ledgerDao().computeAccountBalance("bank"))
        assertEquals(10_000L, db.planningDao().getReservationBalance("free"))
        assertEquals(0L, db.planningDao().getReservationBalance("billr"))
        assertEquals(1, db.planningDao().getAllReservationEntries().count { it.reason == ReservationEntryReason.SPEND })
    }

    @Test
    fun prepaidOutsideStoppedRangeUndoMatrixCoversAllEightCasesAndIdempotency() = runTest {
        val scenarios = listOf(
            Triple(false, false, false),
            Triple(false, false, true),
            Triple(false, true, false),
            Triple(false, true, true),
            Triple(true, false, false),
            Triple(true, false, true),
            Triple(true, true, false),
            Triple(true, true, true),
        )
        for ((isSuccessor, removeTx, keep) in scenarios) {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            val localDb = YuliangDatabase.createInMemory(ctx)
            try {
                val lRepo = LedgerRepository(localDb, fixedClock)
                val pRepo = PlanningRepository(localDb, lRepo, fixedClock)
                val ep = lRepo.ensureInitialized().epoch
                lRepo.saveAccount(LedgerRepository.SaveAccountCommand("bank", "银行", AccountType.BANK, "2026-01-01", 100_000L), ep, "a")
                lRepo.saveCategory(LedgerRepository.SaveCategoryCommand("expense", "订阅", CategoryKind.EXPENSE), ep, "c")

                pRepo.createPlan(
                    PlanningRepository.CreatePlanCommand("gpt", "GPT", PlanKind.BILL, 15_100L, "expense", accountId = "bank", schedule = PlanSchedule.MONTHLY, intervalMonths = 1, anchorDate = today),
                    ep, "plan",
                )
                val occ = localDb.planningDao().getOccurrencesByPlanId("gpt").single { it.sequence == 1 }
                pRepo.createReservation(PlanningRepository.CreateReservationCommand("bill", "当期", ReservationTargetType.OCCURRENCE, occ.id), ep, "res")
                pRepo.adjustReservation("bill", 0, 20_000L, ep, "alloc")
                pRepo.settleOccurrence(
                    PlanningRepository.SettleOccurrenceCommand(occ.id, occ.revision, "bank", 15_100L, today, reserveMinor = 10_000L),
                    ep, "pay",
                )
                val tx = localDb.ledgerDao().getTransactionByOccurrenceId(occ.id)!!
                val keepIds = if (keep) listOf(occ.id) else emptyList()

                if (isSuccessor) {
                    assertFailure("预付") {
                        pRepo.createSuccessorPlan(
                            "gpt", 0, "2026-11-01",
                            PlanningRepository.CreatePlanCommand("bad", "新", PlanKind.BILL, 15_100L, "expense", accountId = "bank", schedule = PlanSchedule.MONTHLY, intervalMonths = 1, anchorDate = "2026-11-30"),
                            keepIds, ep, "badSucc",
                        )
                    }
                    pRepo.createSuccessorPlan(
                        "gpt", 0, "2026-11-01",
                        PlanningRepository.CreatePlanCommand("next", "新", PlanKind.BILL, 15_100L, "expense", accountId = "bank", schedule = PlanSchedule.MONTHLY, intervalMonths = 12, anchorDate = "2026-12-01"),
                        keepIds, ep, "stop",
                    )
                } else {
                    pRepo.stopPlan("gpt", 0, "2026-11-01", keepIds, ep, "stop")
                }

                val beforePlan = localDb.planningDao().getPlanById("gpt")!!
                val beforeOcc = localDb.planningDao().getOccurrenceById(occ.id)!!
                val beforeRes = localDb.planningDao().getReservationById("bill")!!
                val beforeVer = localDb.settingsDao().getLocalMeta()!!.changeVersion

                suspend fun invokeUndo(op: String = "undo") {
                    if (removeTx) {
                        lRepo.deleteTransaction(tx.id, tx.revision, beforeVer, allowNegative = false, ep, op)
                    } else {
                        pRepo.detachTransaction(tx.id, tx.revision, ep, op)
                    }
                }

                invokeUndo("undo")
                val afterOcc = localDb.planningDao().getOccurrenceById(occ.id)!!
                val afterPlan = localDb.planningDao().getPlanById("gpt")!!
                val afterRes = localDb.planningDao().getReservationById("bill")!!
                assertEquals(if (removeTx) 100_000L else 84_900L, localDb.ledgerDao().computeAccountBalance("bank"))
                if (removeTx) {
                    assertNull(localDb.ledgerDao().getTransactionById(tx.id))
                } else {
                    val keptTx = localDb.ledgerDao().getTransactionById(tx.id)!!
                    assertNull(keptTx.occurrenceId)
                    assertEquals(tx.revision + 1, keptTx.revision)
                }
                assertEquals(if (keep) OccurrenceDisposition.OPEN else OccurrenceDisposition.CANCELLED, afterOcc.disposition)
                assertEquals(beforeOcc.revision + 1, afterOcc.revision)
                assertEquals(beforePlan.revision + 1, afterPlan.revision)
                assertEquals(if (keep) 20_000L else 0L, localDb.planningDao().getReservationBalance("bill"))
                assertEquals(beforeRes.revision + (if (keep) 1 else 2), afterRes.revision)
                assertEquals(beforeVer + 1L, localDb.settingsDao().getLocalMeta()!!.changeVersion)

                // 重试幂等不重复释放
                invokeUndo("undo")
                assertEquals(beforeVer + 1L, localDb.settingsDao().getLocalMeta()!!.changeVersion)
                assertEquals(if (keep) 20_000L else 0L, localDb.planningDao().getReservationBalance("bill"))

                if (!keep) {
                    assertFailure("停止范围外") {
                        pRepo.setOccurrenceDisposition(occ.id, afterOcc.revision, OccurrenceDisposition.OPEN, ep, "revive")
                    }
                }
            } finally {
                localDb.close()
            }
        }
    }

    @Test
    fun m2_p2_01_and_p2_03_reservationReceiversAndArchivedTermProtections() = runTest {
        // M2-P2-01: 非待确认账单、已结束目标、已归档容器均拒绝接收直接分配与重分配
        planningRepo.createReservation(
            PlanningRepository.CreateReservationCommand("from", "来源", ReservationTargetType.FREE),
            epoch, "op-from",
        )
        planningRepo.adjustReservation("from", 0, 30_000L, epoch, "op-fund")
        planningRepo.createPlan(billPlanCmd("p-skip", schedule = PlanSchedule.ONCE, amountMinor = 1_000L), epoch, "op-ps")
        val skippedOcc = db.planningDao().getOccurrencesByPlanId("p-skip").single()
        planningRepo.setOccurrenceDisposition(skippedOcc.id, skippedOcc.revision, OccurrenceDisposition.SKIPPED, epoch, "op-skip")
        planningRepo.createReservation(
            PlanningRepository.CreateReservationCommand("to-skip", "跳过账单", ReservationTargetType.OCCURRENCE, skippedOcc.id),
            epoch, "op-rskip",
        )
        assertFailure("非待确认账单") {
            planningRepo.moveReservation("from", "to-skip", 1_000L, epoch, "op-mv-bad")
        }
        assertFailure("非待确认账单") {
            planningRepo.adjustReservation("to-skip", 0, 1_000L, epoch, "op-adj-bad")
        }

        // 已完成目标拒绝接收
        planningRepo.saveGoal(
            PlanningRepository.SaveGoalCommand("g-done", "完成", 10_000L, status = GoalStatus.COMPLETED),
            expectedRevision = null, releaseRemaining = false, expectedEpoch = epoch, operationId = "op-gd",
        )
        planningRepo.createReservation(
            PlanningRepository.CreateReservationCommand("to-goal", "目标专款", ReservationTargetType.GOAL, "g-done"),
            epoch, "op-rgd",
        )
        assertFailure("目标已结束") {
            planningRepo.moveReservation("from", "to-goal", 1_000L, epoch, "op-mv-goal")
        }

        // M2-P2-03: 归档来源禁止撤销历史结清恢复 pending，且 changes_json 未来引用拦截账户归档
        ledgerRepo.saveAccount(LedgerRepository.SaveAccountCommand("zero", "零账户", AccountType.CASH, "2026-01-01", 0L), epoch, "op-z")
        planningRepo.createPlan(billPlanCmd("p-chg", accountId = "bank"), epoch, "op-pchg")
        planningRepo.changePlanTerms(
            "p-chg", 0, PlanTermsChange("2026-11-15", 5_000L, "food", accountId = "zero"),
            epoch, "op-chg-zero",
        )
        assertFailure("引用") {
            ledgerRepo.saveAccount(
                LedgerRepository.SaveAccountCommand("zero", "零账户", AccountType.CASH, "2026-01-01", 0L, archive = true, expectedRevision = 0),
                epoch, "op-arch-zero",
            )
        }

        planningRepo.createPlan(
            PlanningRepository.CreatePlanCommand("p-inc", "历史收入", PlanKind.INCOME, 1_000L, "income", sourceId = "source", accountId = "bank", schedule = PlanSchedule.ONCE, intervalMonths = 1, anchorDate = "2026-10-29"),
            epoch, "op-pinc",
        )
        val incOcc = db.planningDao().getOccurrencesByPlanId("p-inc").single()
        planningRepo.settleOccurrence(
            PlanningRepository.SettleOccurrenceCommand(incOcc.id, 0, "bank", 1_000L, "2026-10-29"),
            epoch, "op-sinc",
        )
        planningRepo.stopPlan("p-inc", 0, today, emptyList(), epoch, "op-stopinc")
        ledgerRepo.saveIncomeSource(
            LedgerRepository.SaveIncomeSourceCommand("source", "生活费", archive = true, expectedRevision = 0),
            epoch, "op-archsrc",
        )
        val settledTx = db.ledgerDao().getTransactionByOccurrenceId(incOcc.id)!!
        assertFailure("归档") {
            planningRepo.detachTransaction(settledTx.id, settledTx.revision, epoch, "op-det-fail")
        }
        assertFailure("归档") {
            ledgerRepo.deleteTransaction(settledTx.id, settledTx.revision, null, false, epoch, "op-del-fail")
        }
        // 取消归档后即可恢复
        ledgerRepo.saveIncomeSource(
            LedgerRepository.SaveIncomeSourceCommand("source", "生活费", archive = false, expectedRevision = 1),
            epoch, "op-unarchsrc",
        )
        planningRepo.detachTransaction(settledTx.id, settledTx.revision, epoch, "op-det-ok")
        assertEquals(OccurrenceDisposition.OPEN, db.planningDao().getOccurrenceById(incOcc.id)!!.disposition)
    }

    @Test
    fun todaySimulationConversionIsIdempotentAndBackupRoundTripMatchesForecastAndStats() = runTest {
        planningRepo.createPlan(
            PlanningRepository.CreatePlanCommand("inc", "月20日", PlanKind.INCOME, 150_000L, "income", accountId = "bank", schedule = PlanSchedule.MONTHLY, intervalMonths = 1, anchorDate = "2026-11-20"),
            epoch, "op-inc",
        )
        planningRepo.saveBudget(
            PlanningRepository.SaveBudgetCommand("b-daily", BudgetPeriod.DAILY, BudgetScope.CATEGORY, "food", 1_800L, effectiveFrom = today),
            expectedRevision = null, expectedEpoch = epoch, operationId = "op-bd",
        )
        planningRepo.createReservation(
            PlanningRepository.CreateReservationCommand("free", "自由专款", ReservationTargetType.FREE),
            epoch, "op-fr",
        )
        planningRepo.adjustReservation("free", 0, 35_000L, epoch, "op-alloc")

        val snapBefore = planningRepo.loadPlanningSnapshot()
        val opts = ForecastOptions(days = 30, includeIncome = true, includeDailyBudget = true)
        val baseForecast = ForecastEngine.forecast(snapBefore, opts, startIso = today)
        val statsBefore = StatisticsEngine.compute(snapBefore, "2026-10", todayIso = today)

        // 12 表备份导出与覆盖恢复往返一致性
        val exported = backupRepo.exportToJsonString()
        val preview = backupRepo.previewFromString(exported)
        assertEquals(1, preview.summary.planCount)
        assertEquals(1, preview.summary.budgetCount)
        assertEquals(1, preview.summary.reservationCount)
        backupRepo.restoreFromPreview(preview)

        val newEpoch = db.settingsDao().getLocalMeta()!!.epoch
        val snapRestored = planningRepo.loadPlanningSnapshot()
        assertEquals(baseForecast, ForecastEngine.forecast(snapRestored, opts, startIso = today))
        assertEquals(statsBefore, StatisticsEngine.compute(snapRestored, "2026-10", todayIso = today))

        // 未来日期禁止转真实支出
        assertFailure("仅支持将当日模拟购买转为真实支出") {
            planningRepo.convertTodaySimulationToExpense(
                accountId = "bank", date = "2026-11-01", amountMinor = 1_000L,
                categoryId = "food", expectedEpoch = newEpoch, operationId = "op-bad-future",
            )
        }
        // 旧 epoch 禁止写入
        assertFailure("已恢复") {
            planningRepo.convertTodaySimulationToExpense(
                accountId = "bank", date = today, amountMinor = 1_000L,
                categoryId = "food", expectedEpoch = epoch, operationId = "op-old-epoch",
            )
        }

        // 当日模拟转真实支出（带自由专款），重复提交幂等
        val r1 = planningRepo.convertTodaySimulationToExpense(
            accountId = "bank", date = today, amountMinor = 40_000L, categoryId = "food",
            reservationId = "free", usedMinor = 35_000L, expectedEpoch = newEpoch, operationId = "op-conv-1",
        )
        val r2 = planningRepo.convertTodaySimulationToExpense(
            accountId = "bank", date = today, amountMinor = 40_000L, categoryId = "food",
            reservationId = "free", usedMinor = 35_000L, expectedEpoch = newEpoch, operationId = "op-conv-1",
        )
        assertEquals(r1, r2)
        assertEquals(60_000L, db.ledgerDao().computeAccountBalance("bank"))
        assertEquals(0L, db.planningDao().getReservationBalance("free"))

        // 无专款路径转真实支出，重复提交幂等
        val r3 = planningRepo.convertTodaySimulationToExpense(
            accountId = "bank", date = today, amountMinor = 2_000L, categoryId = "food",
            expectedEpoch = newEpoch, operationId = "op-conv-2",
        )
        val r4 = planningRepo.convertTodaySimulationToExpense(
            accountId = "bank", date = today, amountMinor = 2_000L, categoryId = "food",
            expectedEpoch = newEpoch, operationId = "op-conv-2",
        )
        assertEquals(r3, r4)
        assertEquals(58_000L, db.ledgerDao().computeAccountBalance("bank"))
    }

    @Test
    fun deleteBudgetEnforcesRevisionAndIdempotency() = runTest {
        planningRepo.saveBudget(
            PlanningRepository.SaveBudgetCommand("bud-del", BudgetPeriod.MONTHLY, BudgetScope.ALL_EXPENSE, null, 200_000L, effectiveFrom = "2026-10-01"),
            expectedRevision = null,
            expectedEpoch = epoch,
            operationId = "op-bud-create",
        )
        val created = db.planningDao().getBudgetById("bud-del")!!

        // 错误 revision 拒绝
        assertFailure("记录已变化") {
            planningRepo.deleteBudget("bud-del", created.revision + 1, epoch, "op-bud-bad-rev")
        }
        assertNotNull(db.planningDao().getBudgetById("bud-del"))

        // 正常删除 + 幂等重试不重复递增 changeVersion
        val verBefore = db.settingsDao().getLocalMeta()!!.changeVersion
        val delRes1 = planningRepo.deleteBudget("bud-del", created.revision, epoch, "op-bud-del")
        assertEquals(listOf("bud-del"), delRes1)
        assertNull(db.planningDao().getBudgetById("bud-del"))
        assertEquals(verBefore + 1L, db.settingsDao().getLocalMeta()!!.changeVersion)

        val delRes2 = planningRepo.deleteBudget("bud-del", created.revision, epoch, "op-bud-del")
        assertEquals(delRes1, delRes2)
        assertEquals(verBefore + 1L, db.settingsDao().getLocalMeta()!!.changeVersion)

        // 同 operationId 改参数拒绝
        assertFailure("参数不能变化") {
            planningRepo.deleteBudget("bud-del", created.revision + 1, epoch, "op-bud-del")
        }
    }

    @Test
    fun deleteGoalAndReservationEnforcesBalanceSpentLinkAndIdempotency() = runTest {
        val today = "2026-10-15"
        // 1. 自由专款容器：先分配 5,000 再释放归零 -> 可安全删除且幂等
        planningRepo.createReservation(
            PlanningRepository.CreateReservationCommand("res-free-del", "临时自由专款", ReservationTargetType.FREE),
            epoch,
            "op-rf-create",
        )
        planningRepo.adjustReservation("res-free-del", 0, 5_000L, epoch, "op-rf-alloc")
        // 余额非零拒绝删除
        assertFailure("请先释放或重分配专款余额后再删除") {
            planningRepo.deleteReservation("res-free-del", 1, epoch, "op-rf-del-fail-bal")
        }
        assertNotNull(db.planningDao().getReservationById("res-free-del"))

        // 释放归零后删除 + 重试幂等
        planningRepo.adjustReservation("res-free-del", 1, -5_000L, epoch, "op-rf-rel")
        val verBefore = db.settingsDao().getLocalMeta()!!.changeVersion
        val del1 = planningRepo.deleteReservation("res-free-del", 2, epoch, "op-rf-del-ok")
        val del2 = planningRepo.deleteReservation("res-free-del", 2, epoch, "op-rf-del-ok")
        assertEquals(listOf("res-free-del"), del1)
        assertEquals(del1, del2)
        assertEquals(verBefore + 1L, db.settingsDao().getLocalMeta()!!.changeVersion)
        assertNull(db.planningDao().getReservationById("res-free-del"))
        assertTrue(db.planningDao().getReservationEntriesByReservationId("res-free-del").isEmpty())

        // 2. 已关联真实专款消费流水的容器，即使余额归零也禁止删除（须使用归档）
        planningRepo.createReservation(
            PlanningRepository.CreateReservationCommand("res-spent", "已消费专款", ReservationTargetType.FREE),
            epoch,
            "op-rs-create",
        )
        planningRepo.adjustReservation("res-spent", 0, 3_000L, epoch, "op-rs-alloc")
        planningRepo.consumeReservation(
            PlanningRepository.ConsumeReservationCommand(
                accountId = "bank",
                date = today,
                amountMinor = 3_000L,
                categoryId = "food",
                note = "专款消费",
                reservationId = "res-spent",
                usedMinor = 3_000L,
            ),
            epoch,
            "op-rs-consume",
        )
        val resSpent = db.planningDao().getReservationById("res-spent")!!
        assertFailure("请使用归档") {
            planningRepo.deleteReservation("res-spent", resSpent.revision, epoch, "op-rs-del-fail")
        }
        assertNotNull(db.planningDao().getReservationById("res-spent"))

        // 3. 储蓄目标：关联容器余额非零拦截 -> 归零后一并删除目标与容器
        planningRepo.saveGoal(
            PlanningRepository.SaveGoalCommand("goal-del", "换相机", 50_000L),
            expectedRevision = null,
            expectedEpoch = epoch,
            operationId = "op-gd-create",
        )
        planningRepo.createReservation(
            PlanningRepository.CreateReservationCommand("res-goal-del", "相机专款", ReservationTargetType.GOAL, "goal-del"),
            epoch,
            "op-gd-res",
        )
        planningRepo.adjustReservation("res-goal-del", 0, 10_000L, epoch, "op-gd-alloc")
        assertFailure("请先释放或重分配专款余额后再删除") {
            planningRepo.deleteGoal("goal-del", 0, epoch, "op-gd-del-fail")
        }
        assertNotNull(db.planningDao().getGoalById("goal-del"))

        planningRepo.adjustReservation("res-goal-del", 1, -10_000L, epoch, "op-gd-rel")
        val gdDel = planningRepo.deleteGoal("goal-del", 0, epoch, "op-gd-del-ok")
        assertEquals(listOf("goal-del"), gdDel)
        assertNull(db.planningDao().getGoalById("goal-del"))
        assertNull(db.planningDao().getReservationById("res-goal-del"))

        // 4. 已关联真实流水的储蓄目标禁止删除
        planningRepo.saveGoal(
            PlanningRepository.SaveGoalCommand("goal-linked", "已消费目标", 20_000L),
            expectedRevision = null,
            expectedEpoch = epoch,
            operationId = "op-gl-create",
        )
        planningRepo.createReservation(
            PlanningRepository.CreateReservationCommand("res-goal-linked", "目标专款", ReservationTargetType.GOAL, "goal-linked"),
            epoch,
            "op-gl-res",
        )
        planningRepo.adjustReservation("res-goal-linked", 0, 2_000L, epoch, "op-gl-alloc")
        planningRepo.consumeReservation(
            PlanningRepository.ConsumeReservationCommand(
                accountId = "bank",
                date = today,
                amountMinor = 2_000L,
                categoryId = "food",
                note = "目标支出",
                reservationId = "res-goal-linked",
                usedMinor = 2_000L,
            ),
            epoch,
            "op-gl-consume",
        )
        assertFailure("已关联真实消费流水") {
            planningRepo.deleteGoal("goal-linked", 0, epoch, "op-gl-del-fail")
        }
        assertNotNull(db.planningDao().getGoalById("goal-linked"))
    }

    private suspend fun assertFailure(expectedSnippet: String, block: suspend () -> Unit) {
        var thrown: Throwable? = null
        try {
            block()
        } catch (t: Throwable) {
            thrown = t
        }
        assertNotNull("Expected exception containing '$expectedSnippet'", thrown)
        assertTrue(
            "Expected message containing '$expectedSnippet', got '${thrown?.message}'",
            thrown?.message?.contains(expectedSnippet) == true,
        )
    }
}

package app.yuliang.android.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.yuliang.android.data.db.YuliangDatabase
import app.yuliang.android.data.db.entity.MerchantRuleEntity
import app.yuliang.android.data.db.entity.PendingTransactionEntity
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.android.data.repository.LedgerRepository
import app.yuliang.android.data.repository.PlanningRepository
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.BudgetMode
import app.yuliang.core.model.CaptureChannel
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.OccurrenceDisposition
import app.yuliang.core.model.PendingStatus
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.PlanSchedule
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.TransactionType
import app.yuliang.core.planning.PlanTermsChange
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccountDeleteTest {

    private val fixedClock = object : Clock() {
        private val now = Instant.parse("2026-11-24T04:00:00Z")
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = now
    }

    private lateinit var db: YuliangDatabase
    private lateinit var ledgerRepo: LedgerRepository
    private lateinit var planningRepo: PlanningRepository
    private lateinit var epoch: String

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = YuliangDatabase.createInMemory(context)
        ledgerRepo = LedgerRepository(db, fixedClock)
        planningRepo = PlanningRepository(db, ledgerRepo, fixedClock)
        epoch = ledgerRepo.ensureInitialized().epoch

        ledgerRepo.configureLedger(
            LedgerRepository.LedgerConfigCommand(
                timeZone = "Asia/Shanghai",
                accountingCycleStartDay = 1,
                budgetMode = BudgetMode.MONTHLY,
                monthlyBudgetMinor = 300_000L,
                dailyBudgetMinor = 0L,
            ),
            epoch,
            "op-cfg-del",
        )
        ledgerRepo.saveAccount(
            LedgerRepository.SaveAccountCommand(
                id = "acc-main",
                name = "主力卡",
                type = AccountType.BANK,
                openingDate = "2026-11-01",
                openingBalanceMinor = 100_000L,
            ),
            epoch,
            "op-acc-main",
        )
        ledgerRepo.saveCategory(
            LedgerRepository.SaveCategoryCommand("cat-food", "餐饮", CategoryKind.EXPENSE),
            epoch,
            "op-cat-food",
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun deletesUnusedAccountAndClearsCaptureWeakReferences() = runTest {
        ledgerRepo.saveAccount(
            LedgerRepository.SaveAccountCommand(
                id = "acc-spare",
                name = "备用卡",
                type = AccountType.BANK,
                openingDate = "2026-11-01",
                openingBalanceMinor = 50_000L,
            ),
            epoch,
            "op-acc-spare",
        )

        val pendingId = db.captureDao().insertPending(
            PendingTransactionEntity(
                status = PendingStatus.PENDING,
                type = TransactionType.EXPENSE,
                amountMinor = 2_000L,
                occurredAt = fixedClock.millis(),
                capturedAt = fixedClock.millis(),
                counterparty = "瑞幸咖啡",
                sourceChannel = CaptureChannel.NOTIFICATION,
                sourcePackage = "com.tencent.mm",
                dedupKey = "del-acc-pending-1",
                suggestedCategoryId = "cat-food",
                suggestedAccountId = "acc-spare",
            ),
        )
        db.captureDao().upsertMerchantRule(
            MerchantRuleEntity(
                matchKey = "瑞幸咖啡",
                txType = TransactionType.EXPENSE,
                categoryId = "cat-food",
                accountId = "acc-spare",
                hits = 3,
                updatedAt = fixedClock.millis(),
            ),
        )

        ledgerRepo.deleteAccount("acc-spare", expectedRevision = 0, expectedEpoch = epoch, operationId = "op-del-spare")

        assertNull(db.ledgerDao().getAccountById("acc-spare"))
        assertEquals(1, db.ledgerDao().countAccounts())
        assertNull(db.captureDao().getPendingById(pendingId)!!.suggestedAccountId)
        assertNull(db.captureDao().findMerchantRule("瑞幸咖啡", TransactionType.EXPENSE)!!.accountId)
    }

    @Test
    fun rejectsDeletionWhenTransactionsOrPlansReferenceAccount() = runTest {
        ledgerRepo.saveAccount(
            LedgerRepository.SaveAccountCommand(
                id = "acc-tx",
                name = "日常卡",
                type = AccountType.WALLET,
                openingDate = "2026-11-01",
                openingBalanceMinor = 20_000L,
            ),
            epoch,
            "op-acc-tx",
        )
        ledgerRepo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-1",
                type = TransactionType.EXPENSE,
                date = "2026-11-24",
                amountMinor = 1_500L,
                accountId = "acc-tx",
                categoryId = "cat-food",
            ),
            epoch,
            "op-tx-1",
        )

        val txErr = runCatching {
            ledgerRepo.deleteAccount("acc-tx", expectedRevision = 0, expectedEpoch = epoch, operationId = "op-del-tx")
        }.exceptionOrNull()
        assertTrue(txErr is IllegalStateException)
        assertTrue(txErr!!.message!!.contains("历史流水"))

        ledgerRepo.saveAccount(
            LedgerRepository.SaveAccountCommand(
                id = "acc-plan",
                name = "专卡",
                type = AccountType.BANK,
                openingDate = "2026-11-01",
                openingBalanceMinor = 10_000L,
            ),
            epoch,
            "op-acc-plan",
        )
        planningRepo.createPlan(
            PlanningRepository.CreatePlanCommand(
                id = "plan-1",
                name = "宽带",
                kind = PlanKind.BILL,
                amountMinor = 10_000L,
                categoryId = "cat-food",
                accountId = "acc-plan",
                schedule = PlanSchedule.ONCE,
                intervalMonths = 1,
                anchorDate = "2026-11-28",
            ),
            epoch,
            "op-plan-1",
        )

        val planErr = runCatching {
            ledgerRepo.deleteAccount("acc-plan", expectedRevision = 0, expectedEpoch = epoch, operationId = "op-del-plan")
        }.exceptionOrNull()
        assertTrue(planErr is IllegalStateException)
        assertTrue(planErr!!.message!!.contains("计划"))
    }

    @Test
    fun rejectsDeletionWhenOnlyOneAccountRemains() = runTest {
        val err = runCatching {
            ledgerRepo.deleteAccount("acc-main", expectedRevision = 0, expectedEpoch = epoch, operationId = "op-del-last")
        }.exceptionOrNull()
        assertTrue(err is IllegalStateException)
        assertTrue(err!!.message!!.contains("至少需保留一个账户"))
    }

    @Test
    fun forceDeleteAccountCascadesTransactionsAndCleansReferences() = runTest {
        ledgerRepo.saveAccount(
            LedgerRepository.SaveAccountCommand(
                id = "acc-archived",
                name = "旧钱包",
                type = AccountType.WALLET,
                openingDate = "2026-11-01",
                openingBalanceMinor = 5_000L,
            ),
            epoch,
            "op-acc-arch-create",
        )
        val now = fixedClock.millis()
        // 归档账户上的普通支出，以及待入账队列对它的强关联
        db.ledgerDao().upsertTransaction(
            TransactionEntity(
                id = "tx-arch-exp",
                operationId = "op-tx-arch-exp",
                type = TransactionType.EXPENSE,
                date = "2026-11-24",
                occurredAt = now,
                amountMinor = 3_000L,
                accountId = "acc-archived",
                categoryId = "cat-food",
                createdAt = now,
                updatedAt = now,
            ),
        )
        // 归档账户上的支出，其退款收入落在 acc-main 上（删除后应保留主账户退款收入并清空 refundOfTxId）
        db.ledgerDao().upsertTransaction(
            TransactionEntity(
                id = "tx-arch-exp-2",
                operationId = "op-tx-arch-exp-2",
                type = TransactionType.EXPENSE,
                date = "2026-11-24",
                occurredAt = now,
                amountMinor = 4_000L,
                accountId = "acc-archived",
                categoryId = "cat-food",
                refundMark = RefundMark.REFUNDED_EXPENSE,
                createdAt = now,
                updatedAt = now,
            ),
        )
        db.ledgerDao().upsertTransaction(
            TransactionEntity(
                id = "tx-main-refund",
                operationId = "op-tx-main-refund",
                type = TransactionType.INCOME,
                date = "2026-11-25",
                occurredAt = now,
                amountMinor = 4_000L,
                accountId = "acc-main",
                refundMark = RefundMark.REFUND_INCOME,
                refundOfTxId = "tx-arch-exp-2",
                createdAt = now,
                updatedAt = now,
            ),
        )
        // acc-main 上的原支出被归档账户上的一笔退款部分退款（删除归档账户后，主账户原支出应恢复 NONE）
        ledgerRepo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-main-exp",
                type = TransactionType.EXPENSE,
                date = "2026-11-24",
                amountMinor = 10_000L,
                accountId = "acc-main",
                categoryId = "cat-food",
            ),
            epoch,
            "op-tx-main-exp",
        )
        val mainExp = db.ledgerDao().getTransactionById("tx-main-exp")!!
        db.ledgerDao().upsertTransaction(mainExp.copy(refundMark = RefundMark.PARTIAL_REFUNDED_EXPENSE))
        db.ledgerDao().upsertTransaction(
            TransactionEntity(
                id = "tx-arch-refund",
                operationId = "op-tx-arch-refund",
                type = TransactionType.INCOME,
                date = "2026-11-25",
                occurredAt = now,
                amountMinor = 2_000L,
                accountId = "acc-archived",
                refundMark = RefundMark.REFUND_INCOME,
                refundOfTxId = "tx-main-exp",
                createdAt = now,
                updatedAt = now,
            ),
        )
        // 三笔流水净变动 -3000 - 4000 + 2000 = -5000，使 acc-archived 余额归零后再归档
        ledgerRepo.saveAccount(
            LedgerRepository.SaveAccountCommand(
                id = "acc-archived",
                name = "旧钱包",
                type = AccountType.WALLET,
                openingDate = "2026-11-01",
                openingBalanceMinor = 5_000L,
                archive = true,
                expectedRevision = 0,
            ),
            epoch,
            "op-acc-arch-archive",
        )

        val pendingId = db.captureDao().insertPending(
            PendingTransactionEntity(
                status = PendingStatus.CONFIRMED,
                type = TransactionType.EXPENSE,
                amountMinor = 3_000L,
                occurredAt = now,
                capturedAt = now,
                counterparty = "测试消费",
                sourceChannel = CaptureChannel.NOTIFICATION,
                sourcePackage = "com.tencent.mm",
                dedupKey = "k-arch-1",
                suggestedAccountId = "acc-archived",
                linkedTxId = "tx-arch-exp",
            ),
        )

        // 未勾选级联删除时仍应拒绝
        val guardedErr = runCatching {
            ledgerRepo.deleteAccount(
                accountId = "acc-archived",
                expectedRevision = 1,
                expectedEpoch = epoch,
                operationId = "op-del-arch-guarded",
                deleteTransactions = false,
            )
        }.exceptionOrNull()
        assertTrue(guardedErr is IllegalStateException)

        // 开启 deleteTransactions = true 时应连同流水及引用一并安全清理
        ledgerRepo.deleteAccount(
            accountId = "acc-archived",
            expectedRevision = 1,
            expectedEpoch = epoch,
            operationId = "op-del-arch-force",
            deleteTransactions = true,
        )

        assertNull(db.ledgerDao().getAccountById("acc-archived"))
        assertEquals(0, db.ledgerDao().countTransactionsForAccount("acc-archived"))
        assertEquals(1, db.ledgerDao().countAccounts())

        val recomputedMainExp = db.ledgerDao().getTransactionById("tx-main-exp")!!
        assertEquals(RefundMark.NONE, recomputedMainExp.refundMark)

        val survivingRefund = db.ledgerDao().getTransactionById("tx-main-refund")!!
        assertEquals(RefundMark.REFUND_INCOME, survivingRefund.refundMark)
        assertNull(survivingRefund.refundOfTxId)

        val pendingAfter = db.captureDao().getPendingById(pendingId)!!
        assertNull(pendingAfter.linkedTxId)
        assertNull(pendingAfter.suggestedAccountId)
    }

    @Test
    fun forceDeleteAccountUnlinksPlansAndOccurrencesToUnassigned() = runTest {
        ledgerRepo.saveAccount(
            LedgerRepository.SaveAccountCommand(
                id = "acc-plan-force",
                name = "停用关联卡",
                type = AccountType.BANK,
                openingDate = "2026-11-01",
                openingBalanceMinor = 20_000L,
            ),
            epoch,
            "op-acc-plan-force",
        )
        planningRepo.createPlan(
            PlanningRepository.CreatePlanCommand(
                id = "plan-active-unlink",
                name = "宽带月费",
                kind = PlanKind.BILL,
                amountMinor = 10_000L,
                categoryId = "cat-food",
                accountId = "acc-plan-force",
                schedule = PlanSchedule.MONTHLY,
                intervalMonths = 1,
                anchorDate = "2026-11-20",
            ),
            epoch,
            "op-plan-active-unlink",
        )
        // 为计划增加未来条款变更（同样引用 acc-plan-force）
        planningRepo.changePlanTerms(
            planId = "plan-active-unlink",
            expectedRevision = 0,
            change = PlanTermsChange(
                effectiveFrom = "2026-12-01",
                amountMinor = 12_000L,
                categoryId = "cat-food",
                accountId = "acc-plan-force",
            ),
            expectedEpoch = epoch,
            operationId = "op-plan-change-unlink",
        )
        planningRepo.syncOccurrences(epoch)

        val occsBefore = db.planningDao().getOccurrencesByPlanId("plan-active-unlink")
        assertTrue(occsBefore.isNotEmpty())
        val firstOcc = occsBefore.first()

        // 结清第一期账单，使账户同时关联已结清流水、活跃计划、未来条款与后续 pending 实例
        planningRepo.settleOccurrence(
            PlanningRepository.SettleOccurrenceCommand(
                occurrenceId = firstOcc.id,
                expectedRevision = firstOcc.revision,
                accountId = "acc-plan-force",
                amountMinor = 20_000L,
                date = "2026-11-24",
            ),
            expectedEpoch = epoch,
            operationId = "op-settle-unlink",
        )

        // 未强制时拒绝
        val guardedErr = runCatching {
            ledgerRepo.deleteAccount(
                accountId = "acc-plan-force",
                expectedRevision = 0,
                expectedEpoch = epoch,
                operationId = "op-del-plan-guarded",
                deleteTransactions = false,
            )
        }.exceptionOrNull()
        assertTrue(guardedErr is IllegalStateException)

        // 勾选强制清理后，即使账户关联活跃计划+未来条款+已结清流水，仍能删除并将计划/实例置为待分配
        ledgerRepo.deleteAccount(
            accountId = "acc-plan-force",
            expectedRevision = 0,
            expectedEpoch = epoch,
            operationId = "op-del-plan-force",
            deleteTransactions = true,
        )

        assertNull(db.ledgerDao().getAccountById("acc-plan-force"))
        val planAfter = db.planningDao().getPlanById("plan-active-unlink")!!
        assertNull(planAfter.accountId)
        assertTrue(
            app.yuliang.android.data.repository.PlanningTransactionHelper
                .decodePlanChanges(planAfter.changesJson)
                .all { it.accountId == null },
        )
        val occsAfter = db.planningDao().getOccurrencesByPlanId("plan-active-unlink")
        assertTrue(occsAfter.all { it.accountId == null })
    }

    @Test
    fun deletesArchivedAccountWithOnlyStoppedPlanHistoryWithoutForce() = runTest {
        ledgerRepo.saveAccount(
            LedgerRepository.SaveAccountCommand(
                id = "acc-stopped-ref",
                name = "已停计划卡",
                type = AccountType.WALLET,
                openingDate = "2026-11-01",
                openingBalanceMinor = 0L,
            ),
            epoch,
            "op-acc-stopped-create",
        )
        ledgerRepo.saveAccount(
            LedgerRepository.SaveAccountCommand(
                id = "acc-stopped-ref",
                name = "已停计划卡",
                type = AccountType.WALLET,
                openingDate = "2026-11-01",
                openingBalanceMinor = 0L,
                archive = true,
                expectedRevision = 0,
            ),
            epoch,
            "op-acc-stopped-archive",
        )
        val now = fixedClock.millis()
        // 插入一条已停止、且无 pending 实例的历史计划和已跳过实例
        db.planningDao().upsertPlan(
            app.yuliang.android.data.db.entity.PlanEntity(
                id = "plan-stopped-hist",
                name = "历史停用计划",
                kind = PlanKind.BILL,
                amountMinor = 5_000L,
                categoryId = "cat-food",
                accountId = "acc-stopped-ref",
                schedule = PlanSchedule.ONCE,
                intervalMonths = 1,
                anchorDate = "2026-11-05",
                endDate = "2026-11-10",
                active = false,
                createdAt = now,
                updatedAt = now,
            ),
        )
        db.planningDao().upsertOccurrence(
            app.yuliang.android.data.db.entity.OccurrenceEntity(
                id = "occ-stopped-hist",
                planId = "plan-stopped-hist",
                sequence = 1,
                scheduledDate = "2026-11-05",
                dueDate = "2026-11-05",
                expectedAmountMinor = 5_000L,
                kind = PlanKind.BILL,
                nameSnapshot = "历史停用计划",
                categoryId = "cat-food",
                accountId = "acc-stopped-ref",
                disposition = OccurrenceDisposition.SKIPPED,
                createdAt = now,
                updatedAt = now,
            ),
        )

        // 无流水且无活跃计划时，无需 force 即可直接删除并自动把历史计划/实例解绑为 null
        ledgerRepo.deleteAccount(
            accountId = "acc-stopped-ref",
            expectedRevision = 1,
            expectedEpoch = epoch,
            operationId = "op-del-stopped-ok",
            deleteTransactions = false,
        )

        assertNull(db.ledgerDao().getAccountById("acc-stopped-ref"))
        assertNull(db.planningDao().getPlanById("plan-stopped-hist")!!.accountId)
        assertNull(db.planningDao().getOccurrenceById("occ-stopped-hist")!!.accountId)
    }
}

package app.yuliang.android.reminder

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.yuliang.android.data.db.YuliangDatabase
import app.yuliang.android.data.prefs.ReminderPreferences
import app.yuliang.android.data.repository.CaptureIngestAction
import app.yuliang.android.data.repository.CaptureIngestConfig
import app.yuliang.android.data.repository.CaptureRepository
import app.yuliang.android.data.repository.LedgerRepository
import app.yuliang.android.data.repository.PlanningRepository
import app.yuliang.core.capture.BrakeSeverity
import app.yuliang.core.capture.NotificationInput
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.BudgetMode
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.PlanSchedule
import app.yuliang.core.planning.BillReminderDigest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class Phase4CoreEngineTest {

    private class MutableClock(private var current: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = current
        fun setInstant(instant: Instant) {
            current = instant
        }
        fun advanceMillis(delta: Long) {
            current = current.plusMillis(delta)
        }
    }

    private lateinit var context: Context
    private lateinit var db: YuliangDatabase
    private lateinit var clock: MutableClock
    private lateinit var ledgerRepo: LedgerRepository
    private lateinit var planningRepo: PlanningRepository
    private lateinit var captureRepo: CaptureRepository
    private lateinit var reminderPrefs: ReminderPreferences
    private lateinit var epoch: String

    @Before
    fun setUp() = runTest {
        context = ApplicationProvider.getApplicationContext()
        db = YuliangDatabase.createInMemory(context)
        // 2026-11-24 10:00:00 Asia/Shanghai
        clock = MutableClock(Instant.parse("2026-11-24T02:00:00Z"))
        ledgerRepo = LedgerRepository(db, clock)
        planningRepo = PlanningRepository(db, ledgerRepo, clock)
        captureRepo = CaptureRepository(db, ledgerRepo, clock)
        reminderPrefs = ReminderPreferences(context)
        epoch = ledgerRepo.ensureInitialized().epoch

        ledgerRepo.configureLedger(
            LedgerRepository.LedgerConfigCommand(
                timeZone = "Asia/Shanghai",
                accountingCycleStartDay = 1,
                budgetMode = BudgetMode.DAILY,
                monthlyBudgetMinor = 0L,
                dailyBudgetMinor = 10_000L, // 每日 100.00 元
            ),
            epoch,
            "op-cfg-p4",
        )
        ledgerRepo.saveAccount(
            LedgerRepository.SaveAccountCommand(
                id = "acc-cmb",
                name = "招行卡",
                type = AccountType.BANK,
                openingDate = "2026-11-01",
                openingBalanceMinor = 150_000L, // 1500.00 元
                cardLast4 = "4321",
                institutionName = "招商银行",
            ),
            epoch,
            "op-acc-cmb",
        )
        ledgerRepo.saveCategory(
            LedgerRepository.SaveCategoryCommand("cat-food", "餐饮", CategoryKind.EXPENSE),
            epoch,
            "op-cat-food",
        )
        reminderPrefs.setBillReminderEnabled(true)
        reminderPrefs.setLeadDays(3)
        reminderPrefs.setReminderHour(9)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun captureRepositoryReturnsConsistentBrakeAdviceForPendingAndAutoPosted() = runTest {
        // 未来 7 天有一笔 1000.00 元固定账单
        planningRepo.createPlan(
            PlanningRepository.CreatePlanCommand(
                id = "plan-rent",
                name = "房租",
                kind = PlanKind.BILL,
                amountMinor = 100_000L,
                categoryId = "cat-food",
                accountId = "acc-cmb",
                schedule = PlanSchedule.ONCE,
                intervalMonths = 1,
                anchorDate = "2026-12-01",
            ),
            epoch,
            "op-plan-rent",
        )

        val pendingResult = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向瑞幸咖啡付款¥22.00",
                postedAtMillis = clock.millis(),
                notificationKey = "wx-p4-1",
            ),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-cmb"),
        )
        assertEquals(CaptureIngestAction.CREATED_PENDING, pendingResult.action)
        val pendingAdvice = pendingResult.brakeAdvice
        assertNotNull(pendingAdvice)
        // 日预算 100.00 - 22.00 = 78.00 (7_800)；承诺余量 1500.00 - 1000.00 - 22.00 = 478.00 (47_800)
        assertEquals(7_800L, pendingAdvice!!.todayRemainingMinor)
        assertEquals(47_800L, pendingAdvice.availableAfterCommitmentsMinor)
        assertEquals(BrakeSeverity.SAFE, pendingAdvice.severity)

        // 废弃该待确认并改用自动入账再发一笔 22.00（防同源 8s 窗口先推进 15 秒）
        captureRepo.discardPending(pendingResult.pendingId!!)
        clock.advanceMillis(15_000L)

        val autoResult = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向星巴克付款¥22.00",
                postedAtMillis = clock.millis(),
                notificationKey = "wx-p4-2",
            ),
            CaptureIngestConfig(autoPostEnabled = true, defaultAccountId = "acc-cmb"),
        )
        assertEquals(CaptureIngestAction.AUTO_POSTED, autoResult.action)
        val autoAdvice = autoResult.brakeAdvice
        assertNotNull(autoAdvice)
        assertEquals(pendingAdvice.todayRemainingMinor, autoAdvice!!.todayRemainingMinor)
        assertEquals(pendingAdvice.availableAfterCommitmentsMinor, autoAdvice.availableAfterCommitmentsMinor)
        assertEquals(autoAdvice.todayRemainingMinor, autoResult.todayRemainingMinor)
    }

    @Test
    fun billReminderRunnerNotifiesOncePerDayIdempotentlyAndRetriesWhenPermissionDenied() = runTest {
        planningRepo.createPlan(
            PlanningRepository.CreatePlanCommand(
                id = "plan-sub-daily",
                name = "视频会员",
                kind = PlanKind.BILL,
                amountMinor = 2_500L,
                categoryId = "cat-food",
                accountId = "acc-cmb",
                schedule = PlanSchedule.ONCE,
                intervalMonths = 1,
                anchorDate = "2026-11-26",
            ),
            epoch,
            "op-plan-sub",
        )

        val receivedDigests = ArrayList<BillReminderDigest>()

        // 模拟暂无通知权限（notifier 返回 false）：不写入幂等键
        val noPermRun = BillReminderRunner.runIfDue(
            context = context,
            db = db,
            planningRepository = planningRepo,
            reminderPreferences = reminderPrefs,
            clock = clock,
            notifier = { false },
        )
        assertTrue(noPermRun.ran)
        assertEquals(1, noPermRun.dueCount)
        assertFalse(noPermRun.notified)

        // 授权后再次运行：同一天可正常补发一次
        val firstNotifiedRun = BillReminderRunner.runIfDue(
            context = context,
            db = db,
            planningRepository = planningRepo,
            reminderPreferences = reminderPrefs,
            clock = clock,
            notifier = { digest ->
                receivedDigests += digest
                true
            },
        )
        assertTrue(firstNotifiedRun.ran)
        assertEquals(1, firstNotifiedRun.dueCount)
        assertTrue(firstNotifiedRun.notified)
        assertEquals(1, receivedDigests.size)

        // 同日第三次运行：应幂等跳过，不重复发通知
        val duplicateRun = BillReminderRunner.runIfDue(
            context = context,
            db = db,
            planningRepository = planningRepo,
            reminderPreferences = reminderPrefs,
            clock = clock,
            notifier = { digest ->
                receivedDigests += digest
                true
            },
        )
        assertTrue(duplicateRun.ran)
        assertEquals(0, duplicateRun.dueCount)
        assertFalse(duplicateRun.notified)
        assertEquals(1, receivedDigests.size)
    }

    @Test
    fun billReminderRunnerRespectsReminderHourAndDisabledFlag() = runTest {
        planningRepo.createPlan(
            PlanningRepository.CreatePlanCommand(
                id = "plan-guard",
                name = "宽带",
                kind = PlanKind.BILL,
                amountMinor = 10_000L,
                categoryId = "cat-food",
                accountId = "acc-cmb",
                schedule = PlanSchedule.ONCE,
                intervalMonths = 1,
                anchorDate = "2026-11-25",
            ),
            epoch,
            "op-plan-guard",
        )

        // 当前 10:00，设置提醒时间为 12:00 -> 跳过
        reminderPrefs.setReminderHour(12)
        val earlyRun = BillReminderRunner.runIfDue(
            context = context,
            db = db,
            planningRepository = planningRepo,
            reminderPreferences = reminderPrefs,
            clock = clock,
            notifier = { true },
        )
        assertFalse(earlyRun.ran)
        assertEquals("before_reminder_hour", earlyRun.skippedReason)

        // 恢复 09:00 并关闭提醒总开关 -> 跳过
        reminderPrefs.setReminderHour(9)
        reminderPrefs.setBillReminderEnabled(false)
        val disabledRun = BillReminderRunner.runIfDue(
            context = context,
            db = db,
            planningRepository = planningRepo,
            reminderPreferences = reminderPrefs,
            clock = clock,
            notifier = { true },
        )
        assertFalse(disabledRun.ran)
        assertEquals("disabled", disabledRun.skippedReason)
    }

    @Test
    fun billReminderRunnerStopsRemindingAfterBillSettled() = runTest {
        // 切换日期至 2026-11-25 10:00 (Asia/Shanghai) 以隔离同日幂等状态
        clock.setInstant(Instant.parse("2026-11-25T02:00:00Z"))
        planningRepo.createPlan(
            PlanningRepository.CreatePlanCommand(
                id = "plan-settle",
                name = "物业费",
                kind = PlanKind.BILL,
                amountMinor = 30_000L,
                categoryId = "cat-food",
                accountId = "acc-cmb",
                schedule = PlanSchedule.ONCE,
                intervalMonths = 1,
                anchorDate = "2026-11-25",
            ),
            epoch,
            "op-plan-settle",
        )

        val occ = planningRepo.observePendingOccurrences().first().first { it.planId == "plan-settle" }
        planningRepo.settleOccurrence(
            PlanningRepository.SettleOccurrenceCommand(
                occurrenceId = occ.id,
                expectedRevision = occ.revision,
                accountId = "acc-cmb",
                amountMinor = occ.expectedAmountMinor,
                date = "2026-11-25",
            ),
            epoch,
            "op-settle-1",
        )

        val runAfterSettle = BillReminderRunner.runIfDue(
            context = context,
            db = db,
            planningRepository = planningRepo,
            reminderPreferences = reminderPrefs,
            clock = clock,
            force = true,
            notifier = { true },
        )
        assertTrue(runAfterSettle.ran)
        assertEquals(0, runAfterSettle.dueCount)
        assertFalse(runAfterSettle.notified)
    }
}

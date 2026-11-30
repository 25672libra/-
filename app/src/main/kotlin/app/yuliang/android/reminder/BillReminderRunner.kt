package app.yuliang.android.reminder

import android.content.Context
import app.yuliang.android.data.db.YuliangDatabase
import app.yuliang.android.data.prefs.ReminderPreferences
import app.yuliang.android.data.repository.PlanningRepository
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.planning.BillReminderDigest
import app.yuliang.core.planning.BillReminderEngine
import java.time.Clock
import java.time.Instant

data class BillReminderRunResult(
    val ran: Boolean,
    val skippedReason: String? = null,
    val dueCount: Int = 0,
    val notified: Boolean = false,
)

/**
 * 固定账单 / 订阅到期本地提醒执行器：
 * 供冷启动兜底自检与 JobScheduler 周期任务共享，内置偏好开关、最早时段限制、90 天实例补齐与同日幂等去重。
 */
object BillReminderRunner {

    suspend fun runIfDue(
        context: Context,
        db: YuliangDatabase,
        planningRepository: PlanningRepository,
        reminderPreferences: ReminderPreferences,
        clock: Clock = Clock.systemUTC(),
        force: Boolean = false,
        notifier: (BillReminderDigest) -> Boolean = { BillReminderNotifier.showIfPermitted(context, it) },
    ): BillReminderRunResult {
        val settings = reminderPreferences.currentSettings()
        if (!force && !settings.billReminderEnabled) {
            return BillReminderRunResult(ran = false, skippedReason = "disabled")
        }

        val settingsDao = db.settingsDao()
        val ledgerSettings = settingsDao.getSettings()
            ?: return BillReminderRunResult(ran = false, skippedReason = "uninitialized_ledger")
        val localMeta = settingsDao.getLocalMeta()
            ?: return BillReminderRunResult(ran = false, skippedReason = "missing_local_meta")

        val zone = LedgerDate.requireSupportedTimeZone(ledgerSettings.timeZone)
        val todayIso = LedgerDate.todayIso(ledgerSettings.timeZone, clock)
        val currentHour = Instant.ofEpochMilli(clock.millis()).atZone(zone).hour
        if (!force && currentHour < settings.reminderHour) {
            return BillReminderRunResult(ran = false, skippedReason = "before_reminder_hour")
        }

        // 先温和补齐未来 90 天计划实例，避免冷启动首日遗漏刚跨入窗口的新账单
        runCatching { planningRepository.syncOccurrences(localMeta.epoch) }

        val snapshot = planningRepository.loadPlanningSnapshot()
        val digest = BillReminderEngine.evaluate(
            snapshot = snapshot,
            todayIso = todayIso,
            leadDays = settings.leadDays,
            alreadyRemindedKeys = if (force) emptySet() else settings.remindedKeys,
        )

        if (digest.items.isEmpty()) {
            return BillReminderRunResult(ran = true, dueCount = 0, notified = false)
        }

        val notified = notifier(digest)
        if (notified) {
            reminderPreferences.recordReminded(
                todayIso = todayIso,
                newKeys = digest.items.mapTo(HashSet()) { it.dedupKey },
            )
        }

        return BillReminderRunResult(
            ran = true,
            dueCount = digest.items.size,
            notified = notified,
        )
    }
}

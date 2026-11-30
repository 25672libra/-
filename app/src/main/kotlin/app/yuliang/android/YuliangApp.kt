package app.yuliang.android

import android.app.Application
import app.yuliang.android.capture.CaptureFeedbackDispatcher
import app.yuliang.android.capture.CaptureNotificationBanner
import app.yuliang.android.capture.FloatingCaptureOverlayManager
import app.yuliang.android.capture.NotificationPermissionHelper
import app.yuliang.android.data.backup.BackupRepository
import app.yuliang.android.data.db.YuliangDatabase
import app.yuliang.android.data.prefs.CapturePreferences
import app.yuliang.android.data.prefs.ReminderPreferences
import app.yuliang.android.data.prefs.ThemePreferences
import app.yuliang.android.data.repository.CaptureRepository
import app.yuliang.android.data.repository.ImportRepository
import app.yuliang.android.data.repository.LedgerRepository
import app.yuliang.android.data.repository.PlanningRepository
import app.yuliang.android.reminder.BillReminderNotifier
import app.yuliang.android.reminder.BillReminderRunner
import app.yuliang.android.reminder.BillReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class YuliangApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: YuliangDatabase by lazy { YuliangDatabase.create(this) }
    val ledgerRepository: LedgerRepository by lazy { LedgerRepository(database) }
    val planningRepository: PlanningRepository by lazy { PlanningRepository(database, ledgerRepository) }
    val backupRepository: BackupRepository by lazy { BackupRepository(database) }
    val importRepository: ImportRepository by lazy { ImportRepository(database, ledgerRepository) }
    val captureRepository: CaptureRepository by lazy { CaptureRepository(database, ledgerRepository) }
    val capturePreferences: CapturePreferences by lazy { CapturePreferences(this) }
    val reminderPreferences: ReminderPreferences by lazy { ReminderPreferences(this) }
    val themePreferences: ThemePreferences by lazy { ThemePreferences(this) }

    override fun onCreate() {
        super.onCreate()
        CaptureNotificationBanner.ensureChannel(this)
        BillReminderNotifier.ensureChannel(this)
        CaptureFeedbackDispatcher.floatingCardPresenter = FloatingCaptureOverlayManager
        appScope.launch {
            val enabled = runCatching { capturePreferences.currentSettings().captureEnabled }.getOrDefault(false)
            NotificationPermissionHelper.autoHealListenerIfNeeded(this@YuliangApp, captureEnabled = enabled)
        }
        appScope.launch {
            val reminderEnabled = runCatching {
                reminderPreferences.currentSettings().billReminderEnabled
            }.getOrDefault(true)
            runCatching { BillReminderScheduler.syncSchedule(this@YuliangApp, reminderEnabled) }
            runCatching {
                BillReminderRunner.runIfDue(
                    context = this@YuliangApp,
                    db = database,
                    planningRepository = planningRepository,
                    reminderPreferences = reminderPreferences,
                )
            }
        }
    }
}

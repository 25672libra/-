package app.yuliang.android.reminder

import android.app.job.JobParameters
import android.app.job.JobService
import app.yuliang.android.YuliangApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 固定账单与周期订阅本地定时检查 JobService。
 */
class BillReminderJobService : JobService() {

    private var serviceScope: CoroutineScope? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        val app = applicationContext as? YuliangApp ?: return false
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        serviceScope = scope
        scope.launch {
            try {
                BillReminderRunner.runIfDue(
                    context = app,
                    db = app.database,
                    planningRepository = app.planningRepository,
                    reminderPreferences = app.reminderPreferences,
                )
            } catch (_: Throwable) {
                // 静默兜底，防止后台周期检查异常崩溃
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        serviceScope?.cancel()
        serviceScope = null
        return false
    }
}

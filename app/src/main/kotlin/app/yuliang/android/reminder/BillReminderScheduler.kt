package app.yuliang.android.reminder

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context

/**
 * 原生 JobScheduler 固定账单周期检查调度器：
 * 零外部依赖、不申请 RECEIVE_BOOT_COMPLETED / SCHEDULE_EXACT_ALARM 等额外权限；
 * 结合冷启动兜底实现每 6 小时周期自检与幂等提醒。
 */
object BillReminderScheduler {

    const val JOB_ID: Int = 4001
    private const val INTERVAL_MILLIS: Long = 6L * 60L * 60L * 1000L
    private const val FLEX_MILLIS: Long = 60L * 60L * 1000L

    fun syncSchedule(context: Context, enabled: Boolean): Boolean {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return false
        if (!enabled) {
            scheduler.cancel(JOB_ID)
            return true
        }
        if (scheduler.getPendingJob(JOB_ID) != null) {
            return true
        }
        val component = ComponentName(context, BillReminderJobService::class.java)
        val job = JobInfo.Builder(JOB_ID, component)
            .setPeriodic(INTERVAL_MILLIS, FLEX_MILLIS)
            .build()
        return scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
    }
}

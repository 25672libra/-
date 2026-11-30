package app.yuliang.android.reminder

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.yuliang.android.MainActivity
import app.yuliang.android.capture.NotificationPermissionHelper
import app.yuliang.core.planning.BillReminderDigest
import app.yuliang.core.planning.BillReminderEngine

/**
 * 固定账单与周期订阅本地提醒通知渠道与发布器（纯本地，无网络依赖）。
 */
object BillReminderNotifier {

    const val CHANNEL_ID: String = "yuliang_bill_reminder_v1"
    private const val CHANNEL_NAME: String = "固定账单与订阅提醒"
    private const val NOTIFY_ID: Int = 4101

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "展示即将到期或已逾期的固定账单及订阅提醒"
                enableVibration(true)
            }
            manager.createNotificationChannel(channel)
        }
    }

    fun showIfPermitted(context: Context, digest: BillReminderDigest): Boolean {
        val content = BillReminderEngine.formatNotification(digest) ?: return false
        if (!NotificationPermissionHelper.hasPostNotificationsPermission(context)) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }

        ensureChannel(context)

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_OPEN_PLANNING_BILLS, true)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            NOTIFY_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(content.title)
            .setContentText(content.shortBody)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.expandedBody))
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .build()

        return try {
            NotificationManagerCompat.from(context).notify(NOTIFY_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}

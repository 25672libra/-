package app.yuliang.android.capture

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
import app.yuliang.android.data.repository.CaptureIngestAction
import app.yuliang.android.data.repository.CaptureIngestResult
import app.yuliang.core.capture.BrakeSeverity
import app.yuliang.core.model.PendingStatus
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
import kotlin.math.abs

/**
 * 本地轻量记账确认横幅通知：
 * 展示交易金额、商户、分类及当前「本日剩余」预算节奏提示，点击可跳转应用待确认页面。
 */
object CaptureNotificationBanner {

    private const val LEGACY_CHANNEL_ID: String = "yuliang_capture_alerts"
    const val CHANNEL_ID: String = "yuliang_capture_heads_up_v2"
    private const val CHANNEL_NAME: String = "自动记账提醒"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "展示自动捕获入账或待确认交易及本日剩余预算提示"
                enableVibration(true)
            }
            manager.createNotificationChannel(channel)
        }
    }

    fun showIfPermitted(context: Context, result: CaptureIngestResult) {
        val parsed = result.parsed ?: return
        if (result.action != CaptureIngestAction.CREATED_PENDING &&
            result.action != CaptureIngestAction.AUTO_POSTED
        ) {
            return
        }
        if (!NotificationPermissionHelper.hasPostNotificationsPermission(context)) return

        ensureChannel(context)

        val amountStr = Money.formatYuan(parsed.amountMinor, withSymbol = true)
        val prefix = if (parsed.type == TransactionType.INCOME) "+" else "-"
        val merchant = parsed.counterparty.ifBlank { "消费记录" }
        val categoryLabel = result.categoryName ?: "待分类"

        val statusLabel = when {
            result.action == CaptureIngestAction.AUTO_POSTED -> "已自动记账"
            result.status == PendingStatus.REFUND_PENDING -> "退款待配对"
            result.status == PendingStatus.ASK -> "待确认入账"
            else -> "待确认记账"
        }

        val title = "$statusLabel：$merchant $prefix$amountStr"
        val budgetHint = result.brakeAdvice?.let { advice ->
            when (advice.severity) {
                BrakeSeverity.WARNING, BrakeSeverity.DANGER -> "${advice.headline} · ${advice.summaryLine}"
                BrakeSeverity.SAFE, BrakeSeverity.CAUTION -> advice.summaryLine
            }
        } ?: result.todayRemainingMinor?.let { rem ->
            if (rem >= 0L) {
                "本日剩余 ${Money.formatYuan(rem, withSymbol = true)}"
            } else {
                "今日已超支 ${Money.formatYuan(abs(rem), withSymbol = true)}"
            }
        }
        val body = listOfNotNull(
            "分类：$categoryLabel",
            result.accountName?.let { "账户：$it" },
            budgetHint,
        ).joinToString(" · ")

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_OPEN_CAPTURE_QUEUE, true)
            result.pendingId?.let { putExtra(MainActivity.EXTRA_CAPTURE_PENDING_ID, it) }
        }
        val notifyId = (result.pendingId?.toInt() ?: parsed.dedupKey.hashCode()) and 0x7FFFFFFF
        val pendingIntent = PendingIntent.getActivity(
            context,
            notifyId,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        try {
            NotificationManagerCompat.from(context).notify(notifyId, notification)
        } catch (_: SecurityException) {
            // 忽略运行期用户撤回通知权限导致的异常
        }
    }
}

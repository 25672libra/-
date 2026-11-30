package app.yuliang.android.capture

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

enum class ListenerHealthStatus {
    /** 系统通知使用权尚未开启 */
    NOT_GRANTED,
    /** 系统开关显示已开，但进程尚未收到 onListenerConnected()（典型国产 ROM 假死或覆盖安装未重绑） */
    GRANTED_BUT_DISCONNECTED,
    /** 已授权且 onListenerConnected() 真实在线 */
    CONNECTED,
}

/**
 * 通知使用权、本地通知权限、真实存活自检与节流断连自愈辅助工具。
 */
object NotificationPermissionHelper {

    private const val TAG = "YuliangNLS"
    internal const val REBIND_COOLDOWN_MILLIS = 15_000L

    @Volatile
    private var lastRebindElapsedMillis: Long = 0L

    fun listenerComponentName(context: Context): ComponentName =
        ComponentName(context.applicationContext, YuliangNotificationListenerService::class.java)

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val enabledPackages = NotificationManagerCompat.getEnabledListenerPackages(context)
        if (context.packageName in enabledPackages) {
            return true
        }
        val flat = runCatching {
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        }.getOrNull().orEmpty()
        if (flat.isBlank()) return false
        val target = listenerComponentName(context).flattenToString()
        val shortTarget = listenerComponentName(context).flattenToShortString()
        return flat.split(':').any { entry ->
            entry == target || entry == shortTarget
        }
    }

    fun inspectListenerHealth(context: Context): ListenerHealthStatus {
        if (!isNotificationListenerEnabled(context)) return ListenerHealthStatus.NOT_GRANTED
        return if (YuliangNotificationListenerService.isListenerConnected()) {
            ListenerHealthStatus.CONNECTED
        } else {
            ListenerHealthStatus.GRANTED_BUT_DISCONNECTED
        }
    }

    fun createNotificationListenerSettingsIntent(context: Context): Intent {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val detailIntent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).apply {
                putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    listenerComponentName(context).flattenToString(),
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (detailIntent.resolveActivity(context.packageManager) != null) {
                return detailIntent
            }
        }
        return intent
    }

    fun canOpenNotificationListenerSettings(context: Context): Boolean =
        createNotificationListenerSettingsIntent(context).resolveActivity(context.packageManager) != null

    fun hasPostNotificationsPermission(context: Context): Boolean {
        val managerEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        if (!managerEnabled) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun requestRebindListener(context: Context) {
        requestRebindWithThrottle(context, force = true)
    }

    /**
     * 节流式触发 NotificationListenerService.requestRebind 断连自愈：
     * - 非强制调用遵守 15 秒冷却窗，防止系统反复解绑时触发重绑风暴；
     * - 用户手动点击「立即自愈重绑」传入 force = true 时立即执行。
     */
    fun requestRebindWithThrottle(
        context: Context,
        force: Boolean = false,
        nowElapsedMillis: Long = SystemClock.elapsedRealtime(),
    ): Boolean {
        if (!isNotificationListenerEnabled(context)) return false
        if (!force && lastRebindElapsedMillis > 0L && (nowElapsedMillis - lastRebindElapsedMillis) < REBIND_COOLDOWN_MILLIS) {
            return false
        }
        lastRebindElapsedMillis = nowElapsedMillis
        YuliangNotificationListenerService.recordRebindAttempt()
        val ok = runCatching {
            NotificationListenerService.requestRebind(listenerComponentName(context))
            true
        }.onFailure { err ->
            Log.w(TAG, "requestRebind failed", err)
        }.getOrDefault(false)
        Log.i(TAG, "requestRebindWithThrottle force=$force ok=$ok")
        return ok
    }

    /**
     * 当用户已开启自动记账且处于「已授权但未连接假死态」时，自动执行一次节流重绑自愈。
     */
    fun autoHealListenerIfNeeded(context: Context, captureEnabled: Boolean): Boolean {
        if (!captureEnabled) return false
        if (inspectListenerHealth(context) != ListenerHealthStatus.GRANTED_BUT_DISCONNECTED) return false
        return requestRebindWithThrottle(context, force = false)
    }

    internal fun resetThrottleForTesting() {
        lastRebindElapsedMillis = 0L
    }
}

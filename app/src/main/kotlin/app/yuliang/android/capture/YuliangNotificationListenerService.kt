package app.yuliang.android.capture

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import app.yuliang.android.YuliangApp
import app.yuliang.android.data.repository.CaptureIngestConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ListenerLiveState(
    val connected: Boolean = false,
    val lastConnectedAtMillis: Long = 0L,
    val lastDisconnectedAtMillis: Long = 0L,
    val lastEventAtMillis: Long = 0L,
    val rebindAttempts: Int = 0,
)

/**
 * 余量自动记账通知监听服务：
 * - 自动记账总开关默认关闭，未开启时直接忽略所有通知；
 * - 通过 onListenerConnected / onListenerDisconnected 维护真实存活状态，识别系统假死态；
 * - 断连时在权限有效前提下自动触发节流式 requestRebind 断连自愈；
 * - 提取标准通知与分组摘要子通知，异步交由 CaptureRepository 融合入库并触发悬浮卡/横幅反馈。
 */
class YuliangNotificationListenerService : NotificationListenerService() {

    companion object {
        private const val TAG = "YuliangNLS"
        private val _liveState = MutableStateFlow(ListenerLiveState())
        val liveState: StateFlow<ListenerLiveState> = _liveState.asStateFlow()

        fun isListenerConnected(): Boolean = _liveState.value.connected

        internal fun markConnectedForTesting(nowMillis: Long = System.currentTimeMillis()) {
            _liveState.update {
                it.copy(
                    connected = true,
                    lastConnectedAtMillis = nowMillis,
                )
            }
        }

        internal fun markDisconnectedForTesting(nowMillis: Long = System.currentTimeMillis()) {
            _liveState.update {
                it.copy(
                    connected = false,
                    lastDisconnectedAtMillis = nowMillis,
                )
            }
        }

        internal fun recordRebindAttempt() {
            _liveState.update { it.copy(rebindAttempts = it.rebindAttempts + 1) }
        }

        internal fun resetStateForTesting() {
            _liveState.value = ListenerLiveState()
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        val now = System.currentTimeMillis()
        _liveState.update {
            it.copy(
                connected = true,
                lastConnectedAtMillis = now,
            )
        }
        Log.i(TAG, "onListenerConnected at=$now")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        val now = System.currentTimeMillis()
        _liveState.update {
            it.copy(
                connected = false,
                lastDisconnectedAtMillis = now,
            )
        }
        Log.w(TAG, "onListenerDisconnected at=$now, attempting throttled self-heal rebind")
        val ctx = applicationContext
        if (NotificationPermissionHelper.isNotificationListenerEnabled(ctx)) {
            NotificationPermissionHelper.requestRebindWithThrottle(ctx, force = false)
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val now = System.currentTimeMillis()
        _liveState.update {
            it.copy(
                connected = true,
                lastEventAtMillis = now,
                lastConnectedAtMillis = if (it.lastConnectedAtMillis == 0L) now else it.lastConnectedAtMillis,
            )
        }

        val app = applicationContext as? YuliangApp ?: return

        serviceScope.launch {
            val prefs = runCatching { app.capturePreferences.currentSettings() }.getOrNull() ?: return@launch
            if (!prefs.captureEnabled) return@launch

            val inputs = NotificationTextExtractor.extractInputs(
                sbn = sbn,
                selfPackageName = packageName,
                activeNotificationsProvider = {
                    runCatching { activeNotifications }.getOrNull()
                },
            )
            if (inputs.isEmpty()) return@launch

            val config = CaptureIngestConfig(
                autoPostEnabled = prefs.autoPostEnabled,
                recordRawEvents = prefs.recordRawEvents,
                recordTraces = prefs.recordTraces,
                defaultAccountId = prefs.defaultCaptureAccountId,
            )

            for (input in inputs) {
                val result = runCatching {
                    app.captureRepository.ingestNotification(input, config)
                }.getOrNull() ?: continue

                if (result.parsed != null) {
                    CaptureFeedbackDispatcher.dispatch(applicationContext, result, prefs)
                }
            }
        }
    }

    override fun onDestroy() {
        _liveState.update {
            it.copy(
                connected = false,
                lastDisconnectedAtMillis = System.currentTimeMillis(),
            )
        }
        serviceScope.cancel()
        super.onDestroy()
    }
}

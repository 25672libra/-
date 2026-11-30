package app.yuliang.android.capture

import android.content.Context
import android.provider.Settings
import android.util.Log
import app.yuliang.android.data.prefs.CaptureSettings
import app.yuliang.android.data.repository.CaptureIngestAction
import app.yuliang.android.data.repository.CaptureIngestResult

fun interface CaptureFloatingCardPresenter {
    fun show(context: Context, result: CaptureIngestResult, settings: CaptureSettings): Boolean
}

/**
 * 采集反馈统一调度器：
 * - 当开启悬浮确认卡时交由 FloatingCaptureOverlayManager 处理（含支付安全页临时压制后的温和等待与自动回落）；
 * - 未开启悬浮确认卡或 presenter 明确拒绝时回落本地高优通知横幅 CaptureNotificationBanner。
 */
object CaptureFeedbackDispatcher {

    private const val TAG = "YuliangOverlay"

    @Volatile
    var floatingCardPresenter: CaptureFloatingCardPresenter? = null

    fun dispatch(context: Context, result: CaptureIngestResult, settings: CaptureSettings) {
        if (result.parsed == null) return
        if (result.action != CaptureIngestAction.CREATED_PENDING &&
            result.action != CaptureIngestAction.AUTO_POSTED
        ) {
            return
        }

        val settingsCanDraw = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
        val appOpMode = CapturePermissionHelper.overlayAppOpMode(context)
        val presenter = floatingCardPresenter ?: FloatingCaptureOverlayManager
        Log.i(
            TAG,
            "dispatch action=${result.action} status=${result.status} pendingId=${result.pendingId} " +
                "floating=${settings.floatingCardEnabled} settingsCanDraw=$settingsCanDraw appOpMode=$appOpMode",
        )

        if (settings.floatingCardEnabled) {
            val handled = runCatching {
                presenter.show(context, result, settings)
            }.onFailure { err ->
                Log.w(TAG, "presenter.show threw", err)
            }.getOrDefault(false)
            if (handled) return
        }

        if (settings.localBannerEnabled) {
            Log.i(TAG, "fallback to notification banner pendingId=${result.pendingId}")
            CaptureNotificationBanner.showIfPermitted(context, result)
        }
    }
}

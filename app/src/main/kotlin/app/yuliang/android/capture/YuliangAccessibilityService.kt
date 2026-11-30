package app.yuliang.android.capture

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.yuliang.android.YuliangApp
import app.yuliang.android.data.prefs.CaptureSettings
import app.yuliang.android.data.repository.CaptureIngestConfig
import app.yuliang.core.capture.AccessibilityCaptureParser
import app.yuliang.core.capture.AccessibilityNodeSnapshot
import app.yuliang.core.capture.AccessibilityScreenSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 余量支付成功页与微信好友转账页无障碍服务：
 * - 仅在总开关 captureEnabled 与无障碍开关 accessibilityCaptureEnabled 同时开启时遍历节点树；
 * - 按包名缓存 TYPE_WINDOW_STATE_CHANGED 的真实 Activity 类名，防止被内容刷新事件覆盖；
 * - 采用 220ms 尾部防抖 + 600ms 连续刷新保底采样，确保微信支付成功页节点渲染完成后准确入库；
 * - 采集 visibleToUser == false 节点与 contentDescription，兼容微信 8.0.52+ 隐藏节点。
 */
class YuliangAccessibilityService : AccessibilityService() {

    companion object {
        private const val DEBOUNCE_MILLIS = 220L
        private const val MAX_DEFER_MILLIS = 600L
        private const val MAX_TRAVERSAL_DEPTH = 28
        private const val MAX_TRAVERSAL_NODES = 350

        private val serviceRunning = AtomicBoolean(false)

        fun isServiceRunning(): Boolean = serviceRunning.get()
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var settingsJob: Job? = null

    @Volatile
    private var cachedSettings: CaptureSettings = CaptureSettings()

    @Volatile
    private var lastWindowPackage: String = ""

    @Volatile
    private var lastWindowClassName: String = ""

    private var firstPendingElapsedMillis: Long = 0L
    private var pendingCaptureRunnable: Runnable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceRunning.set(true)
        val app = applicationContext as? YuliangApp ?: return
        settingsJob?.cancel()
        settingsJob = serviceScope.launch {
            app.capturePreferences.settings.collectLatest { settings ->
                cachedSettings = settings
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val settings = cachedSettings
        if (!settings.captureEnabled || !settings.accessibilityCaptureEnabled) return

        val pkg = event.packageName?.toString() ?: return
        if (!AccessibilityCaptureParser.isSupportedPackage(pkg)) return

        val rawClass = event.className?.toString().orEmpty()
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            rawClass.isNotBlank() &&
            !rawClass.startsWith("android.widget.") &&
            !rawClass.startsWith("android.view.")
        ) {
            lastWindowPackage = pkg
            lastWindowClassName = rawClass
        }

        val resolvedWindowClass = if (lastWindowPackage == pkg) lastWindowClassName else ""
        val nowElapsed = SystemClock.elapsedRealtime()
        if (firstPendingElapsedMillis == 0L) {
            firstPendingElapsedMillis = nowElapsed
        }

        pendingCaptureRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            pendingCaptureRunnable = null
            firstPendingElapsedMillis = 0L
            captureCurrentWindow(pkg, resolvedWindowClass)
        }

        if (nowElapsed - firstPendingElapsedMillis >= MAX_DEFER_MILLIS) {
            pendingCaptureRunnable = null
            firstPendingElapsedMillis = 0L
            captureCurrentWindow(pkg, resolvedWindowClass)
        } else {
            pendingCaptureRunnable = runnable
            mainHandler.postDelayed(runnable, DEBOUNCE_MILLIS)
        }
    }

    private fun captureCurrentWindow(pkg: String, windowClassName: String) {
        val settings = cachedSettings
        if (!settings.captureEnabled || !settings.accessibilityCaptureEnabled) return

        val nodes = ArrayList<AccessibilityNodeSnapshot>(64)
        var effectivePkg = pkg

        val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
        if (activeRoot != null) {
            try {
                val rootPkg = activeRoot.packageName?.toString()?.takeIf { it.isNotBlank() }
                if (rootPkg != null) effectivePkg = rootPkg
                if (AccessibilityCaptureParser.isSupportedPackage(effectivePkg)) {
                    traverseNode(activeRoot, depth = 0, out = nodes)
                }
            } finally {
                recycleSafely(activeRoot)
            }
        }

        // 兼容微信 8.0.52+ UIPageFragmentActivity / RemittanceBusiUI：当 rootInActiveWindow 为空或仅有外壳节点时，回退遍历交互窗口
        if (nodes.size <= 2) {
            val allWindows = runCatching { windows }.getOrNull().orEmpty()
            for (win in allWindows) {
                if (nodes.size >= MAX_TRAVERSAL_NODES) break
                val winRoot = runCatching { win.root }.getOrNull() ?: continue
                try {
                    val winPkg = winRoot.packageName?.toString().orEmpty()
                    if (AccessibilityCaptureParser.isSupportedPackage(winPkg)) {
                        effectivePkg = winPkg
                        traverseNode(winRoot, depth = 0, out = nodes)
                    }
                } finally {
                    recycleSafely(winRoot)
                }
            }
        }

        if (!AccessibilityCaptureParser.isSupportedPackage(effectivePkg) || nodes.isEmpty()) return

        val snapshot = AccessibilityScreenSnapshot(
            packageName = effectivePkg,
            windowClassName = if (lastWindowPackage == effectivePkg) windowClassName else "",
            capturedAtMillis = System.currentTimeMillis(),
            nodes = nodes,
        )

        val app = applicationContext as? YuliangApp ?: return
        serviceScope.launch {
            val latest = runCatching { app.capturePreferences.currentSettings() }.getOrDefault(settings)
            if (!latest.captureEnabled || !latest.accessibilityCaptureEnabled) return@launch

            val config = CaptureIngestConfig(
                autoPostEnabled = latest.autoPostEnabled,
                recordRawEvents = latest.recordRawEvents,
                recordTraces = latest.recordTraces,
                defaultAccountId = latest.defaultCaptureAccountId,
            )
            val result = runCatching {
                app.captureRepository.ingestAccessibility(snapshot, config)
            }.getOrNull() ?: return@launch

            Log.d(
                "YuliangA11y",
                "pkg=${snapshot.packageName} cls=${snapshot.windowClassName} nodes=${nodes.size} action=${result.action} rule=${result.parsed?.matchedRule}",
            )
            CaptureFeedbackDispatcher.dispatch(applicationContext, result, latest)
        }
    }

    override fun onInterrupt() {
        // 系统中断无障碍反馈回调，无需额外操作
    }

    override fun onUnbind(intent: Intent?): Boolean {
        serviceRunning.set(false)
        mainHandler.removeCallbacksAndMessages(null)
        pendingCaptureRunnable = null
        firstPendingElapsedMillis = 0L
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        serviceRunning.set(false)
        mainHandler.removeCallbacksAndMessages(null)
        pendingCaptureRunnable = null
        firstPendingElapsedMillis = 0L
        settingsJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun traverseNode(
        node: AccessibilityNodeInfo,
        depth: Int,
        out: MutableList<AccessibilityNodeSnapshot>,
    ) {
        if (depth > MAX_TRAVERSAL_DEPTH || out.size >= MAX_TRAVERSAL_NODES) return

        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        if (text.isNotEmpty() || desc.isNotEmpty()) {
            out.add(
                AccessibilityNodeSnapshot(
                    text = text,
                    contentDescription = desc,
                    viewIdResourceName = node.viewIdResourceName.orEmpty(),
                    className = node.className?.toString().orEmpty(),
                    visibleToUser = node.isVisibleToUser,
                ),
            )
        }

        val childCount = node.childCount
        for (i in 0 until childCount) {
            if (out.size >= MAX_TRAVERSAL_NODES) break
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            try {
                traverseNode(child, depth + 1, out)
            } finally {
                recycleSafely(child)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun recycleSafely(node: AccessibilityNodeInfo) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            runCatching { node.recycle() }
        }
    }
}

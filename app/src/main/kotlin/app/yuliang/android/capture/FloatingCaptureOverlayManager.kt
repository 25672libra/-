package app.yuliang.android.capture

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.yuliang.android.MainActivity
import app.yuliang.android.R
import app.yuliang.android.YuliangApp
import app.yuliang.android.data.prefs.CaptureSettings
import app.yuliang.android.data.prefs.UiAppearanceSettings
import app.yuliang.android.data.repository.CaptureIngestAction
import app.yuliang.android.data.repository.CaptureIngestResult
import app.yuliang.android.ui.components.CirnoMood
import app.yuliang.android.ui.components.CirnoNineBadge
import app.yuliang.android.ui.components.CirnoStickerAvatar
import app.yuliang.android.ui.components.MicroTag
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.capture.BrakeSeverity
import app.yuliang.core.capture.CaptureBrakeAdvice
import app.yuliang.core.capture.CaptureSourceGroup
import app.yuliang.core.capture.ParsedCapture
import app.yuliang.core.model.CaptureChannel
import app.yuliang.core.model.PendingStatus
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs

/**
 * 原生 Compose 悬浮确认卡管理器（SYSTEM_ALERT_WINDOW）：
 * - API 30+ 使用标准 DisplayContext + createWindowContext(TYPE_APPLICATION_OVERLAY) 与 Theme 包装；
 * - 完整绑定 ViewTree LifecycleOwner / SavedStateRegistryOwner / ViewModelStoreOwner；
 * - 普通 PENDING 支持倒计时自动确认，确认后进入 4 秒撤销条；
 * - AUTO_POSTED 直接展示 6 秒可撤销确认条；
 * - ASK（微信红包/个人收款）与 REFUND_PENDING 仅提醒不自动确认，可一键直达待确认队列；
 * - 任何悬浮窗弹出受限异常打印诊断日志并自动回落 CaptureNotificationBanner。
 */
object FloatingCaptureOverlayManager : CaptureFloatingCardPresenter {

    private const val TAG = "YuliangOverlay"
    private const val DEFER_POLL_INTERVAL_MILLIS = 500L
    private const val DEFER_MAX_ATTEMPTS = 20 // 最多温和等待 10 秒（待用户退出支付安全保护页）

    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentOverlay: ActiveOverlay? = null
    private var deferredShowRunnable: Runnable? = null

    private data class ActiveOverlay(
        val windowManager: WindowManager,
        val view: ComposeView,
        val lifecycleOwner: OverlayLifecycleOwner,
    )

    private class OverlayLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
        private val registry = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)
        private val store = ViewModelStore()

        init {
            savedStateController.performAttach()
            savedStateController.performRestore(null)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        }

        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry
        override val viewModelStore: ViewModelStore get() = store

        fun moveToResumed() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun destroy() {
            runCatching {
                if (registry.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
                }
                if (registry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
                }
                if (registry.currentState != Lifecycle.State.DESTROYED) {
                    registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
                }
            }
            store.clear()
        }
    }

    override fun show(context: Context, result: CaptureIngestResult, settings: CaptureSettings): Boolean {
        val appContext = context.applicationContext
        if (result.parsed == null) return false

        mainHandler.post {
            cancelDeferredOnMainThread()
            tryShowOrDeferOnMainThread(appContext, result, settings, attempt = 0)
        }
        return true
    }

    private fun tryShowOrDeferOnMainThread(
        appContext: Context,
        result: CaptureIngestResult,
        settings: CaptureSettings,
        attempt: Int,
    ) {
        val canDraw = CapturePermissionHelper.canDrawOverlays(appContext)
        if (canDraw) {
            val shown = showOnMainThread(appContext, result, settings)
            if (shown) return
        }

        if (attempt < DEFER_MAX_ATTEMPTS) {
            if (attempt == 0) {
                Log.i(
                    TAG,
                    "overlay deferred pendingId=${result.pendingId} canDraw=$canDraw (waiting up to ${DEFER_MAX_ATTEMPTS * DEFER_POLL_INTERVAL_MILLIS}ms for secure payment window exit)",
                )
            }
            val next = Runnable {
                deferredShowRunnable = null
                tryShowOrDeferOnMainThread(appContext, result, settings, attempt + 1)
            }
            deferredShowRunnable = next
            mainHandler.postDelayed(next, DEFER_POLL_INTERVAL_MILLIS)
            return
        }

        Log.i(TAG, "overlay defer timeout pendingId=${result.pendingId} canDraw=$canDraw, fallback to banner")
        if (settings.localBannerEnabled) {
            CaptureNotificationBanner.showIfPermitted(appContext, result)
        }
    }

    private fun cancelDeferredOnMainThread() {
        deferredShowRunnable?.let { mainHandler.removeCallbacks(it) }
        deferredShowRunnable = null
    }

    /**
     * 仅供设置页自检验证悬浮确认卡 UI 弹出效果（纯预览，绝不写入数据库）。
     */
    fun showPreviewSample(context: Context, settings: CaptureSettings): Boolean {
        val appContext = context.applicationContext
        if (!CapturePermissionHelper.canDrawOverlays(appContext)) return false
        val now = System.currentTimeMillis()
        val sample = CaptureIngestResult(
            action = CaptureIngestAction.CREATED_PENDING,
            pendingId = null,
            status = PendingStatus.PENDING,
            parsed = ParsedCapture(
                type = TransactionType.EXPENSE,
                amountMinor = 1L,
                occurredAt = now,
                counterparty = "示例商户 · 悬浮卡测试",
                note = "仅供真机权限与样式测试",
                paymentInstrument = "微信零钱",
                matchedRule = "preview.overlay",
                sourceGroup = CaptureSourceGroup.PAYMENT_APP,
                sourcePackage = "app.yuliang.personal",
                sourceChannel = CaptureChannel.NOTIFICATION,
                dedupKey = "preview-$now",
            ),
            categoryName = "餐饮",
            accountName = "微信零钱",
            todayRemainingMinor = -1_200L,
            brakeAdvice = CaptureBrakeAdvice(
                todayRemainingMinor = -1_200L,
                paceLevel = null,
                availableAfterCommitmentsMinor = 128_000L,
                upcomingUncoveredBillsMinor = 0L,
                severity = BrakeSeverity.WARNING,
                headline = "刹车提醒：今日额度已超支",
                summaryLine = "今日已超 ¥12.00 · 30天承诺余量 ¥1,280.00",
            ),
        )
        mainHandler.post {
            showOnMainThread(appContext, sample, settings)
        }
        return true
    }

    fun dismiss() {
        mainHandler.post {
            cancelDeferredOnMainThread()
            dismissOnMainThread()
        }
    }

    private fun createOverlayWindowContext(appContext: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val dm = appContext.getSystemService(DisplayManager::class.java)
            val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
            if (display != null) {
                return runCatching {
                    appContext.createDisplayContext(display)
                        .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
                }.getOrElse { appContext }
            }
        }
        return appContext
    }

    private fun showOnMainThread(
        appContext: Context,
        result: CaptureIngestResult,
        settings: CaptureSettings,
    ): Boolean {
        dismissOnMainThread()

        var addedView: ComposeView? = null
        var wm: WindowManager? = null
        var owner: OverlayLifecycleOwner? = null

        return runCatching {
            val app = appContext as? YuliangApp
                ?: throw IllegalStateException("applicationContext is not YuliangApp: ${appContext::class.java.name}")
            val windowContext = createOverlayWindowContext(appContext)
            val themedContext = ContextThemeWrapper(windowContext, R.style.Theme_Yuliang)
            val windowManager = windowContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                ?: appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                ?: throw IllegalStateException("WindowManager unavailable")
            val lifecycleOwner = OverlayLifecycleOwner()
            wm = windowManager
            owner = lifecycleOwner

            val composeView = ComposeView(themedContext).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                setViewTreeLifecycleOwner(lifecycleOwner)
                setViewTreeSavedStateRegistryOwner(lifecycleOwner)
                setViewTreeViewModelStoreOwner(lifecycleOwner)
                setContent {
                    val appearance by app.themePreferences.appearance.collectAsState(initial = UiAppearanceSettings())
                    YuliangTheme(
                        themeMode = appearance.themeMode,
                        themeSkin = appearance.themeSkin,
                    ) {
                        FloatingCaptureCardContent(
                            app = app,
                            result = result,
                            settings = settings,
                            cirnoCompanionEnabled = appearance.cirnoCompanionEnabled,
                            onOpenQueue = { pendingId ->
                                dismissOnMainThread()
                                launchCaptureQueue(appContext, pendingId)
                            },
                            onDismiss = { dismissOnMainThread() },
                        )
                    }
                }
            }

            val topMarginPx = (48f * appContext.resources.displayMetrics.density).toInt()
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = topMarginPx
            }

            windowManager.addView(composeView, params)
            addedView = composeView
            lifecycleOwner.moveToResumed()
            currentOverlay = ActiveOverlay(windowManager, composeView, lifecycleOwner)
            Log.i(TAG, "overlay added ok pendingId=${result.pendingId} preview=${result.pendingId == null}")
            true
        }.getOrElse { err ->
            Log.w(TAG, "showOnMainThread failed pendingId=${result.pendingId}", err)
            addedView?.let { v -> runCatching { wm?.removeViewImmediate(v) } }
            owner?.destroy()
            false
        }
    }

    private fun dismissOnMainThread() {
        val active = currentOverlay ?: return
        currentOverlay = null
        runCatching { active.windowManager.removeViewImmediate(active.view) }
        active.lifecycleOwner.destroy()
    }

    private fun launchCaptureQueue(context: Context, pendingId: Long?) {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_OPEN_CAPTURE_QUEUE, true)
            pendingId?.let { putExtra(MainActivity.EXTRA_CAPTURE_PENDING_ID, it) }
        }
        runCatching { context.startActivity(intent) }
    }
}

private enum class OverlayCardStage {
    PENDING_COUNTDOWN,
    AUTO_OR_CONFIRMED_UNDO,
    INFO_ONLY,
    UNDONE_NOTICE,
}

@Composable
private fun FloatingCaptureCardContent(
    app: YuliangApp,
    result: CaptureIngestResult,
    settings: CaptureSettings,
    cirnoCompanionEnabled: Boolean,
    onOpenQueue: (Long?) -> Unit,
    onDismiss: () -> Unit,
) {
    val parsed = result.parsed ?: return
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    val scope = rememberCoroutineScope()

    val isPreview = result.pendingId == null
    val isRegularPending = result.action == CaptureIngestAction.CREATED_PENDING &&
        result.status == PendingStatus.PENDING &&
        result.pendingId != null
    val isAutoPosted = result.action == CaptureIngestAction.AUTO_POSTED && result.pendingId != null
    val autoConfirmSeconds = settings.floatingCardAutoConfirmSeconds.coerceIn(0, 30)

    var stage by remember(result.pendingId, parsed.dedupKey) {
        mutableStateOf(
            when {
                isAutoPosted -> OverlayCardStage.AUTO_OR_CONFIRMED_UNDO
                isRegularPending -> OverlayCardStage.PENDING_COUNTDOWN
                else -> OverlayCardStage.INFO_ONLY
            },
        )
    }
    var confirmedTxId by remember(result.pendingId) { mutableStateOf(result.linkedTxId) }
    var confirmedFromAuto by remember(result.pendingId) { mutableStateOf(isAutoPosted) }
    var busy by remember(result.pendingId) { mutableStateOf(false) }
    var statusNotice by remember(result.pendingId) { mutableStateOf<String?>(null) }
    var entered by remember(result.pendingId, parsed.dedupKey) { mutableStateOf(false) }
    LaunchedEffect(result.pendingId, parsed.dedupKey) {
        entered = true
    }

    val initialCountdown = when (stage) {
        OverlayCardStage.PENDING_COUNTDOWN -> if (autoConfirmSeconds > 0) autoConfirmSeconds else 8
        OverlayCardStage.AUTO_OR_CONFIRMED_UNDO -> if (confirmedFromAuto) 6 else 4
        OverlayCardStage.INFO_ONLY -> if (isPreview) 6 else 8
        OverlayCardStage.UNDONE_NOTICE -> 3
    }
    var remainingSeconds by remember(stage, result.pendingId, parsed.dedupKey) { mutableIntStateOf(initialCountdown) }

    fun performConfirmPending(autoTriggered: Boolean) {
        val pendingId = result.pendingId ?: return
        if (busy) return
        busy = true
        scope.launch {
            val txId = withContext(Dispatchers.IO) {
                runCatching {
                    val current = app.captureRepository.getPendingById(pendingId)
                    if (current == null || current.status != PendingStatus.PENDING) return@runCatching null
                    val epoch = app.database.settingsDao().getLocalMeta()?.epoch
                        ?: app.ledgerRepository.ensureInitialized().epoch
                    app.captureRepository.confirmPending(
                        pendingId = pendingId,
                        expectedEpoch = epoch,
                        operationId = "float_confirm_${pendingId}_${UUID.randomUUID()}",
                        learnMerchantRule = !autoTriggered,
                        markAsAutoConfirmed = autoTriggered,
                        recordAutoTrace = autoTriggered && settings.recordTraces,
                    )
                }.getOrNull()
            }
            busy = false
            if (txId != null) {
                confirmedTxId = txId
                confirmedFromAuto = autoTriggered
                statusNotice = if (autoTriggered) "已自动记账" else "已确认入账"
                stage = OverlayCardStage.AUTO_OR_CONFIRMED_UNDO
            } else {
                onDismiss()
            }
        }
    }

    fun performUndo() {
        val pendingId = result.pendingId ?: return
        if (busy) return
        busy = true
        scope.launch {
            val undone = withContext(Dispatchers.IO) {
                runCatching {
                    val epoch = app.database.settingsDao().getLocalMeta()?.epoch
                        ?: app.ledgerRepository.ensureInitialized().epoch
                    app.captureRepository.undoConfirmedPending(
                        pendingId = pendingId,
                        expectedEpoch = epoch,
                        operationId = "float_undo_${pendingId}_${UUID.randomUUID()}",
                        allowNegative = true,
                        returnToPending = true,
                    )
                    true
                }.getOrDefault(false)
            }
            busy = false
            if (undone) {
                statusNotice = "已撤销入账，已退回待确认队列"
                stage = OverlayCardStage.UNDONE_NOTICE
            } else {
                onDismiss()
            }
        }
    }

    LaunchedEffect(stage, result.pendingId, parsed.dedupKey) {
        val total = when (stage) {
            OverlayCardStage.PENDING_COUNTDOWN -> if (autoConfirmSeconds > 0) autoConfirmSeconds else 8
            OverlayCardStage.AUTO_OR_CONFIRMED_UNDO -> if (confirmedFromAuto) 6 else 4
            OverlayCardStage.INFO_ONLY -> if (isPreview) 6 else 8
            OverlayCardStage.UNDONE_NOTICE -> 3
        }
        remainingSeconds = total
        while (remainingSeconds > 0) {
            delay(1_000L)
            remainingSeconds -= 1
        }
        when (stage) {
            OverlayCardStage.PENDING_COUNTDOWN -> {
                if (autoConfirmSeconds > 0) {
                    performConfirmPending(autoTriggered = true)
                } else {
                    onDismiss()
                }
            }
            OverlayCardStage.AUTO_OR_CONFIRMED_UNDO,
            OverlayCardStage.INFO_ONLY,
            OverlayCardStage.UNDONE_NOTICE,
            -> onDismiss()
        }
    }

    val channelLabel = when (parsed.sourceChannel) {
        CaptureChannel.NOTIFICATION -> "通知"
        CaptureChannel.A11Y -> "支付页"
        CaptureChannel.SMS -> "银行短信"
    }
    val statusBadge = when {
        isPreview -> "悬浮卡测试"
        stage == OverlayCardStage.UNDONE_NOTICE -> "已撤销"
        stage == OverlayCardStage.AUTO_OR_CONFIRMED_UNDO -> if (confirmedFromAuto) "已自动记账" else "已确认入账"
        result.status == PendingStatus.REFUND_PENDING -> "退款待配对"
        result.status == PendingStatus.ASK -> "待确认入账"
        else -> "待确认记账"
    }
    val amountPrefix = if (parsed.type == TransactionType.INCOME) "+" else "-"
    val amountText = "$amountPrefix${Money.formatYuan(parsed.amountMinor, withSymbol = true)}"
    val merchant = parsed.counterparty.ifBlank { "消费记录" }
    val brakeAdvice = result.brakeAdvice
    val budgetHint = if (brakeAdvice == null) {
        result.todayRemainingMinor?.let { rem ->
            if (rem >= 0L) "本日剩余 ${Money.formatYuan(rem, withSymbol = true)}"
            else "今日已超支 ${Money.formatYuan(abs(rem), withSymbol = true)}"
        }
    } else {
        null
    }
    val metaLine = if (isPreview) {
        "样式与悬浮窗权限正常（本预览不会写入账本）"
    } else {
        listOfNotNull(
            result.categoryName?.let { "分类 $it" },
            result.accountName?.let { "账户 $it" },
            budgetHint,
        ).joinToString(" · ")
    }

    val radius = YuliangTheme.radius
    AnimatedVisibility(
        visible = entered,
        enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { -it / 3 },
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.screenHorizontal),
            shape = RoundedCornerShape(radius.card),
            color = colors.surface,
            border = BorderStroke(1.dp, colors.outlineStrong),
            shadowElevation = if (colors.isDark) 4.dp else 8.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        MicroTag(
                            text = statusBadge,
                            containerColor = when (stage) {
                                OverlayCardStage.AUTO_OR_CONFIRMED_UNDO -> colors.statusSafeSoft
                                OverlayCardStage.UNDONE_NOTICE -> colors.surfaceVariant
                                else -> if (result.status == PendingStatus.PENDING) colors.statusInfoSoft else colors.statusWarnSoft
                            },
                            contentColor = when (stage) {
                                OverlayCardStage.AUTO_OR_CONFIRMED_UNDO -> colors.statusSafe
                                OverlayCardStage.UNDONE_NOTICE -> colors.textSecondary
                                else -> if (result.status == PendingStatus.PENDING) colors.statusInfo else colors.statusWarn
                            },
                        )
                        MicroTag(
                            text = channelLabel,
                            containerColor = colors.surfaceVariant,
                            contentColor = colors.textSecondary,
                        )
                        if (cirnoCompanionEnabled) {
                            CirnoNineBadge()
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            tint = colors.textMuted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = statusNotice ?: merchant,
                        style = typography.cardTitle,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = amountText,
                        style = typography.amountMedium,
                        color = if (parsed.type == TransactionType.INCOME) colors.statusSafe else colors.textPrimary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }

                if (metaLine.isNotBlank() && stage != OverlayCardStage.UNDONE_NOTICE) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = metaLine,
                        style = typography.caption,
                        color = if (brakeAdvice == null && (result.todayRemainingMinor ?: 0L) < 0L) {
                            colors.statusDanger
                        } else {
                            colors.textSecondary
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (stage != OverlayCardStage.UNDONE_NOTICE && brakeAdvice != null) {
                    Spacer(Modifier.height(8.dp))
                    val brakeBg = when (brakeAdvice.severity) {
                        BrakeSeverity.DANGER -> colors.statusDangerSoft
                        BrakeSeverity.WARNING -> colors.statusWarnSoft
                        BrakeSeverity.CAUTION -> colors.statusInfoSoft
                        BrakeSeverity.SAFE -> colors.statusSafeSoft
                    }
                    val brakeBorder = when (brakeAdvice.severity) {
                        BrakeSeverity.DANGER -> colors.statusDangerBorder
                        BrakeSeverity.WARNING -> colors.statusWarnBorder
                        BrakeSeverity.CAUTION -> colors.statusInfoBorder
                        BrakeSeverity.SAFE -> colors.statusSafeBorder
                    }
                    val brakeAccent = when (brakeAdvice.severity) {
                        BrakeSeverity.DANGER -> colors.statusDanger
                        BrakeSeverity.WARNING -> colors.statusWarn
                        BrakeSeverity.CAUTION -> colors.statusInfo
                        BrakeSeverity.SAFE -> colors.statusSafe
                    }
                    Surface(
                        shape = RoundedCornerShape(radius.sm),
                        color = brakeBg,
                        border = BorderStroke(1.dp, brakeBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (cirnoCompanionEnabled) {
                                val mood = when (brakeAdvice.severity) {
                                    BrakeSeverity.DANGER -> CirnoMood.FROZEN
                                    BrakeSeverity.WARNING,
                                    BrakeSeverity.CAUTION,
                                    -> CirnoMood.CALM
                                    BrakeSeverity.SAFE -> CirnoMood.STRONG
                                }
                                CirnoStickerAvatar(
                                    mood = mood,
                                    size = 30.dp,
                                    borderColor = brakeBorder,
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = brakeAdvice.headline,
                                    style = typography.micro,
                                    color = brakeAccent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = brakeAdvice.summaryLine,
                                    style = typography.caption,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                if (stage == OverlayCardStage.PENDING_COUNTDOWN && autoConfirmSeconds > 0) {
                    Spacer(Modifier.height(8.dp))
                    val rawProgress = (remainingSeconds.toFloat() / autoConfirmSeconds.toFloat()).coerceIn(0f, 1f)
                    val animatedProgress by animateFloatAsState(
                        targetValue = rawProgress,
                        animationSpec = tween(260),
                        label = "overlay_countdown",
                    )
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape),
                        color = colors.statusSafe,
                        trackColor = colors.surfaceVariant,
                    )
                }

                AnimatedContent(
                    targetState = stage,
                    transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
                    label = "overlay_actions",
                ) { activeStage ->
                    if (activeStage != OverlayCardStage.UNDONE_NOTICE) {
                        Column {
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                when (activeStage) {
                                    OverlayCardStage.PENDING_COUNTDOWN -> {
                                        YuliangCapsule(
                                            text = if (autoConfirmSeconds > 0) "确认 (${remainingSeconds}s)" else "立即确认",
                                            containerColor = colors.primaryAction,
                                            contentColor = colors.onPrimaryAction,
                                            onClick = { performConfirmPending(autoTriggered = false) },
                                        )
                                        YuliangCapsule(
                                            text = "编辑",
                                            onClick = { onOpenQueue(result.pendingId) },
                                        )
                                        YuliangCapsule(
                                            text = "忽略",
                                            containerColor = colors.statusDangerSoft,
                                            contentColor = colors.statusDanger,
                                            borderColor = colors.statusDangerBorder,
                                            onClick = {
                                                val id = result.pendingId ?: return@YuliangCapsule
                                                scope.launch {
                                                    withContext(Dispatchers.IO) {
                                                        runCatching { app.captureRepository.discardPending(id) }
                                                    }
                                                    onDismiss()
                                                }
                                            },
                                        )
                                    }

                                    OverlayCardStage.AUTO_OR_CONFIRMED_UNDO -> {
                                        YuliangCapsule(
                                            text = "撤销 (${remainingSeconds}s)",
                                            containerColor = colors.statusDangerSoft,
                                            contentColor = colors.statusDanger,
                                            borderColor = colors.statusDangerBorder,
                                            onClick = { performUndo() },
                                        )
                                        YuliangCapsule(
                                            text = "查看队列",
                                            onClick = { onOpenQueue(result.pendingId) },
                                        )
                                    }

                                    OverlayCardStage.INFO_ONLY -> {
                                        if (isPreview) {
                                            YuliangCapsule(
                                                text = "已收到悬浮卡 (${remainingSeconds}s)",
                                                containerColor = colors.primaryAction,
                                                contentColor = colors.onPrimaryAction,
                                                onClick = onDismiss,
                                            )
                                        } else {
                                            YuliangCapsule(
                                                text = "去处理",
                                                containerColor = colors.primaryAction,
                                                contentColor = colors.onPrimaryAction,
                                                onClick = { onOpenQueue(result.pendingId) },
                                            )
                                            YuliangCapsule(
                                                text = "稍后 (${remainingSeconds}s)",
                                                onClick = onDismiss,
                                            )
                                        }
                                    }

                                    OverlayCardStage.UNDONE_NOTICE -> Unit
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

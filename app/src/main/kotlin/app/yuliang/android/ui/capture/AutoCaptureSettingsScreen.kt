package app.yuliang.android.ui.capture

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yuliang.android.capture.CapturePermissionHelper
import app.yuliang.android.capture.FloatingCaptureOverlayManager
import app.yuliang.android.capture.KeepAliveIntentHelper
import app.yuliang.android.capture.ListenerHealthStatus
import app.yuliang.android.capture.NotificationPermissionHelper
import app.yuliang.android.capture.YuliangAccessibilityService
import app.yuliang.android.capture.YuliangNotificationListenerService
import app.yuliang.android.data.db.entity.MerchantRuleEntity
import app.yuliang.android.ui.CaptureUiState
import app.yuliang.android.ui.YuliangUiState
import app.yuliang.android.ui.components.MicroTag
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangCard
import app.yuliang.android.ui.components.YuliangHairlineDivider
import app.yuliang.android.ui.components.YuliangPrimaryButton
import app.yuliang.android.ui.components.YuliangTopBar
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.capture.KeepAliveBrandGuide
import app.yuliang.core.model.CaptureChannel
import app.yuliang.core.model.TraceOutcome
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class CaptureLogTab(val label: String) {
    TRACES("入账溯源"),
    EVENTS("原始捕获日志"),
}

private val LOG_TIME_FORMATTER = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

/**
 * 自动记账（通知监听）设置、商户学习规则管理与真机联调排错日志页（P3A-T06）。
 */
@Composable
fun AutoCaptureSettingsScreen(
    uiState: YuliangUiState,
    captureState: CaptureUiState,
    onCaptureEnabledChange: (Boolean) -> Unit,
    onAutoPostEnabledChange: (Boolean) -> Unit,
    onDefaultAccountChange: (String?) -> Unit,
    onLocalBannerEnabledChange: (Boolean) -> Unit,
    onRecordRawEventsChange: (Boolean) -> Unit,
    onRecordTracesChange: (Boolean) -> Unit,
    onAccessibilityCaptureEnabledChange: (Boolean) -> Unit,
    onSmsCaptureEnabledChange: (Boolean) -> Unit,
    onFloatingCardEnabledChange: (Boolean) -> Unit,
    onFloatingCardAutoConfirmSecondsChange: (Int) -> Unit,
    onDeleteMerchantRule: (Long) -> Unit,
    onClearCapturedEvents: () -> Unit,
    onClearCaptureTraces: () -> Unit,
    onOpenPendingQueue: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing

    val liveState by YuliangNotificationListenerService.liveState.collectAsStateWithLifecycle()

    var listenerEnabled by remember { mutableStateOf(NotificationPermissionHelper.isNotificationListenerEnabled(context)) }
    var postNotifyGranted by remember { mutableStateOf(NotificationPermissionHelper.hasPostNotificationsPermission(context)) }
    var a11yEnabled by remember { mutableStateOf(CapturePermissionHelper.isAccessibilityServiceEnabled(context)) }
    var a11yRunning by remember { mutableStateOf(YuliangAccessibilityService.isServiceRunning()) }
    var smsGranted by remember { mutableStateOf(CapturePermissionHelper.hasReceiveSmsPermission(context)) }
    var overlayGranted by remember { mutableStateOf(CapturePermissionHelper.canDrawOverlays(context)) }
    var ignoringBatteryOpt by remember { mutableStateOf(KeepAliveIntentHelper.isIgnoringBatteryOptimizations(context)) }
    var rebindFeedback by remember { mutableStateOf<String?>(null) }

    val detectedBrand = remember { KeepAliveIntentHelper.detectCurrentBrand() }
    var selectedBrand by remember(detectedBrand) { mutableStateOf(detectedBrand) }

    DisposableEffect(lifecycleOwner, context, captureState.settings.captureEnabled) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                listenerEnabled = NotificationPermissionHelper.isNotificationListenerEnabled(context)
                postNotifyGranted = NotificationPermissionHelper.hasPostNotificationsPermission(context)
                a11yEnabled = CapturePermissionHelper.isAccessibilityServiceEnabled(context)
                a11yRunning = YuliangAccessibilityService.isServiceRunning()
                smsGranted = CapturePermissionHelper.hasReceiveSmsPermission(context)
                overlayGranted = CapturePermissionHelper.canDrawOverlays(context)
                ignoringBatteryOpt = KeepAliveIntentHelper.isIgnoringBatteryOptimizations(context)
                if (captureState.settings.captureEnabled) {
                    NotificationPermissionHelper.autoHealListenerIfNeeded(context, captureEnabled = true)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val postPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        postNotifyGranted = granted && NotificationPermissionHelper.hasPostNotificationsPermission(context)
    }

    val smsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        smsGranted = granted || CapturePermissionHelper.hasReceiveSmsPermission(context)
    }

    var selectedLogTab by remember { mutableStateOf(CaptureLogTab.TRACES) }
    var showRulesExpanded by remember { mutableStateOf(true) }
    var deletingRule by remember { mutableStateOf<MerchantRuleEntity?>(null) }

    val activeAccounts = remember(uiState.accounts) { uiState.accounts.filter { it.archivedAt == null } }
    val accountsById = remember(uiState.accounts) { uiState.accounts.associateBy { it.id } }
    val categoriesById = remember(uiState.categories) { uiState.categories.associateBy { it.id } }
    val zoneId = remember(uiState.settings.timeZone) {
        runCatching { ZoneId.of(uiState.settings.timeZone) }.getOrElse { ZoneId.of("Asia/Shanghai") }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        YuliangTopBar(
            title = "自动记账设置",
            onBack = onBack,
            actions = {
                if (captureState.unresolvedCount > 0) {
                    YuliangCapsule(
                        text = "待确认 (${captureState.unresolvedCount})",
                        containerColor = colors.statusWarnSoft,
                        contentColor = colors.statusWarn,
                        borderColor = colors.statusWarnBorder,
                        onClick = onOpenPendingQueue,
                    )
                } else {
                    YuliangCapsule(
                        text = "待确认队列",
                        onClick = onOpenPendingQueue,
                    )
                }
            },
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = spacing.screenHorizontal, vertical = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.sectionGap),
        ) {
            // 1. 通知使用权与真实存活自检卡片（Phase 3C 升级）
            item {
                val listenerHealth = when {
                    !listenerEnabled -> ListenerHealthStatus.NOT_GRANTED
                    liveState.connected -> ListenerHealthStatus.CONNECTED
                    else -> ListenerHealthStatus.GRANTED_BUT_DISCONNECTED
                }
                YuliangCard(
                    containerColor = when (listenerHealth) {
                        ListenerHealthStatus.CONNECTED -> colors.surface
                        ListenerHealthStatus.GRANTED_BUT_DISCONNECTED -> colors.statusWarnSoft
                        ListenerHealthStatus.NOT_GRANTED -> colors.statusWarnSoft
                    },
                    borderColor = when (listenerHealth) {
                        ListenerHealthStatus.CONNECTED -> colors.outlineSubtle
                        ListenerHealthStatus.GRANTED_BUT_DISCONNECTED -> colors.statusWarnBorder
                        ListenerHealthStatus.NOT_GRANTED -> colors.statusWarnBorder
                    },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.NotificationsActive,
                                contentDescription = null,
                                tint = when (listenerHealth) {
                                    ListenerHealthStatus.CONNECTED -> colors.statusSafe
                                    ListenerHealthStatus.GRANTED_BUT_DISCONNECTED -> colors.statusWarn
                                    ListenerHealthStatus.NOT_GRANTED -> colors.statusDanger
                                },
                            )
                            Text("通知监听与存活自检", style = typography.cardTitle, color = colors.textPrimary)
                        }
                        MicroTag(
                            text = when (listenerHealth) {
                                ListenerHealthStatus.CONNECTED -> "已连接 · 运行中"
                                ListenerHealthStatus.GRANTED_BUT_DISCONNECTED -> "已授权 · 未连接"
                                ListenerHealthStatus.NOT_GRANTED -> "未授权"
                            },
                            containerColor = when (listenerHealth) {
                                ListenerHealthStatus.CONNECTED -> colors.statusSafeSoft
                                ListenerHealthStatus.GRANTED_BUT_DISCONNECTED -> colors.statusWarnSoft
                                ListenerHealthStatus.NOT_GRANTED -> colors.statusDangerSoft
                            },
                            contentColor = when (listenerHealth) {
                                ListenerHealthStatus.CONNECTED -> colors.statusSafe
                                ListenerHealthStatus.GRANTED_BUT_DISCONNECTED -> colors.statusWarn
                                ListenerHealthStatus.NOT_GRANTED -> colors.statusDanger
                            },
                        )
                    }
                    Spacer(Modifier.height(spacing.xs))
                    Text(
                        text = when (listenerHealth) {
                            ListenerHealthStatus.CONNECTED ->
                                "服务已真实绑定（onListenerConnected），开启下方总开关后即可离线解析微信、支付宝、云闪付、主流电商及 15 家银行推送。"
                            ListenerHealthStatus.GRANTED_BUT_DISCONNECTED ->
                                "系统开关已开启，但尚未收到 onListenerConnected() 绑定回调（常见于覆盖安装后未重绑，或国产 ROM 未开启「自启动」导致服务被拦截）。可点击下方「立即自愈重绑」并检查本机保活引导。"
                            ListenerHealthStatus.NOT_GRANTED ->
                                "需要授予系统「通知使用权」才能监听支付与银行推送（全程纯本地离线解析，永久不申请网络权限）。"
                        },
                        style = typography.bodySecondary,
                        color = colors.textSecondary,
                    )
                    if (listenerHealth != ListenerHealthStatus.NOT_GRANTED) {
                        Spacer(Modifier.height(6.dp))
                        val diagParts = buildList {
                            add(if (ignoringBatteryOpt) "电池：无限制" else "电池：受省电限制")
                            if (liveState.lastConnectedAtMillis > 0L) {
                                add("最近连接 ${formatTimestamp(liveState.lastConnectedAtMillis, zoneId)}")
                            }
                            if (liveState.lastEventAtMillis > 0L) {
                                add("最近收包 ${formatTimestamp(liveState.lastEventAtMillis, zoneId)}")
                            }
                            if (liveState.rebindAttempts > 0) {
                                add("已触发重绑 ${liveState.rebindAttempts} 次")
                            }
                        }
                        Text(
                            text = diagParts.joinToString(" · "),
                            style = typography.numericCaption,
                            color = colors.textMuted,
                        )
                    }
                    rebindFeedback?.let { tip ->
                        Spacer(Modifier.height(4.dp))
                        Text(text = tip, style = typography.caption, color = colors.statusInfo)
                    }
                    if (!listenerEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Android 13+ / 澎湃 OS 侧载 APK 提示：若系统开关呈灰色无法开启，请先点击下方「应用详情」→ 右上角「⋮」→「允许受限制的设置」，再返回开启通知使用权。",
                            style = typography.caption,
                            color = colors.statusWarn,
                        )
                    }
                    Spacer(Modifier.height(spacing.sm))
                    if (!listenerEnabled) {
                        YuliangPrimaryButton(
                            text = "前往系统「通知使用权」授权",
                            onClick = {
                                runCatching {
                                    context.startActivity(NotificationPermissionHelper.createNotificationListenerSettingsIntent(context))
                                }
                            },
                        )
                        Spacer(Modifier.height(spacing.xs))
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        if (listenerEnabled) {
                            YuliangCapsule(
                                text = if (listenerHealth == ListenerHealthStatus.GRANTED_BUT_DISCONNECTED) {
                                    "立即自愈重绑"
                                } else {
                                    "重新绑定服务"
                                },
                                leadingIcon = Icons.Rounded.Refresh,
                                containerColor = if (listenerHealth == ListenerHealthStatus.GRANTED_BUT_DISCONNECTED) {
                                    colors.primaryAction
                                } else {
                                    colors.surfaceVariant
                                },
                                contentColor = if (listenerHealth == ListenerHealthStatus.GRANTED_BUT_DISCONNECTED) {
                                    colors.onPrimaryAction
                                } else {
                                    colors.textPrimary
                                },
                                onClick = {
                                    val requested = NotificationPermissionHelper.requestRebindWithThrottle(context, force = true)
                                    listenerEnabled = NotificationPermissionHelper.isNotificationListenerEnabled(context)
                                    rebindFeedback = if (requested) {
                                        "已向系统请求重新绑定监听服务；若仍未连接请先关闭再重开通知使用权或检查自启动。"
                                    } else {
                                        "未能触发重绑，请确认通知使用权已开启。"
                                    }
                                },
                            )
                            YuliangCapsule(
                                text = "系统通知使用权设置",
                                leadingIcon = Icons.Rounded.Settings,
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            NotificationPermissionHelper.createNotificationListenerSettingsIntent(context),
                                        )
                                    }
                                },
                            )
                        } else {
                            YuliangCapsule(
                                text = "打开应用详情（解锁受限设置）",
                                leadingIcon = Icons.Rounded.Settings,
                                onClick = {
                                    runCatching {
                                        val appInfoIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                            data = Uri.fromParts("package", context.packageName, null)
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        context.startActivity(appInfoIntent)
                                    }
                                },
                            )
                        }
                        if (!postNotifyGranted) {
                            YuliangCapsule(
                                text = "授予发送通知权限（横幅提醒）",
                                containerColor = colors.statusInfoSoft,
                                contentColor = colors.statusInfo,
                                borderColor = colors.statusInfoBorder,
                                onClick = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        postPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        runCatching {
                                            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                            context.startActivity(intent)
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }

            // 2. 自动记账开关与入账策略
            item {
                val cfg = captureState.settings
                YuliangCard {
                    Text("捕获开关与入账模式", style = typography.cardTitle, color = colors.textPrimary)
                    Spacer(Modifier.height(spacing.xs))

                    CaptureSwitchRow(
                        title = "启用自动记账（通知监听）",
                        subtitle = "默认关闭；未开启时服务收到任何通知均直接忽略。",
                        checked = cfg.captureEnabled,
                        onCheckedChange = onCaptureEnabledChange,
                    )

                    YuliangHairlineDivider()
                    Spacer(Modifier.height(spacing.sm))

                    Text("入账模式", style = typography.label, color = colors.textSecondary)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                        val pendingMode = !cfg.autoPostEnabled
                        YuliangCapsule(
                            text = "先入待确认队列（推荐）",
                            containerColor = if (pendingMode) colors.statusSafeSoft else colors.surfaceVariant,
                            contentColor = if (pendingMode) colors.statusSafe else colors.textSecondary,
                            borderColor = if (pendingMode) colors.statusSafeBorder else colors.outlineSubtle,
                            onClick = { onAutoPostEnabledChange(false) },
                        )
                        YuliangCapsule(
                            text = "信任规则自动入账",
                            containerColor = if (!pendingMode) colors.statusInfoSoft else colors.surfaceVariant,
                            contentColor = if (!pendingMode) colors.statusInfo else colors.textSecondary,
                            borderColor = if (!pendingMode) colors.statusInfoBorder else colors.outlineSubtle,
                            onClick = { onAutoPostEnabledChange(true) },
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (cfg.autoPostEnabled) {
                            "普通消费/收入将直接写入账本并支持撤销；微信红包/转账仍进待询问，退款仍强制进待配对队列。"
                        } else {
                            "所有捕获记录先进入待确认队列，经 180 秒跨通道融合补全后由你确认入账。"
                        },
                        style = typography.caption,
                        color = colors.textSecondary,
                    )

                    Spacer(Modifier.height(spacing.sm))
                    YuliangHairlineDivider()
                    Spacer(Modifier.height(spacing.sm))

                    Text("默认兜底账户（未匹配到卡尾号/渠道时使用）", style = typography.label, color = colors.textSecondary)
                    Spacer(Modifier.height(6.dp))
                    if (activeAccounts.isEmpty()) {
                        Text("暂无可用账户，请先在账户管理页创建账户。", style = typography.caption, color = colors.statusDanger)
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        ) {
                            val autoFirst = cfg.defaultCaptureAccountId == null
                            YuliangCapsule(
                                text = "自动顺位首个账户",
                                containerColor = if (autoFirst) colors.primaryAction else colors.surfaceVariant,
                                contentColor = if (autoFirst) colors.onPrimaryAction else colors.textPrimary,
                                onClick = { onDefaultAccountChange(null) },
                            )
                            activeAccounts.forEach { acc ->
                                val selected = cfg.defaultCaptureAccountId == acc.id
                                YuliangCapsule(
                                    text = acc.name,
                                    containerColor = if (selected) colors.primaryAction else colors.surfaceVariant,
                                    contentColor = if (selected) colors.onPrimaryAction else colors.textPrimary,
                                    onClick = { onDefaultAccountChange(acc.id) },
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(spacing.sm))
                    YuliangHairlineDivider()

                    CaptureSwitchRow(
                        title = "本地确认横幅通知",
                        subtitle = if (postNotifyGranted) {
                            "捕获或入账后发送本地横幅，展示金额与「本日剩余」提示。小米/澎湃 OS 需在系统「应用管理 → 通知管理 → 自动记账提醒」中开启「允许悬浮通知」。"
                        } else {
                            "尚未授予系统通知发送权限，点击上方「授予发送通知权限」即可开启横幅。小米/澎湃 OS 需在系统「应用管理 → 通知管理 → 自动记账提醒」中开启「允许悬浮通知」。"
                        },
                        checked = cfg.localBannerEnabled,
                        onCheckedChange = onLocalBannerEnabledChange,
                    )
                    YuliangHairlineDivider()
                    CaptureSwitchRow(
                        title = "记录原始捕获日志",
                        subtitle = "本地保留最近 7 天 / 最多 2000 条通知快照，用于规则漏记排查。",
                        checked = cfg.recordRawEvents,
                        onCheckedChange = onRecordRawEventsChange,
                    )
                    YuliangHairlineDivider()
                    CaptureSwitchRow(
                        title = "记录入账处置溯源",
                        subtitle = "保留最近 1000 条解析命中规则、融合合并与去重轨迹。",
                        checked = cfg.recordTraces,
                        onCheckedChange = onRecordTracesChange,
                    )
                }
            }

            // 2.5 多通道增强与悬浮确认卡（Phase 3B）
            item {
                val cfg = captureState.settings
                YuliangCard {
                    Text("多通道增强与悬浮确认卡", style = typography.cardTitle, color = colors.textPrimary)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "补充捕获微信好友私聊转账及通知受限场景，180 秒跨通道自动去重融合。",
                        style = typography.caption,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(spacing.sm))

                    // 无障碍支付页识别
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("无障碍支付页识别", style = typography.label, color = colors.textPrimary)
                        MicroTag(
                            text = when {
                                a11yRunning -> "运行中"
                                a11yEnabled -> "已启用"
                                else -> "未开启"
                            },
                            containerColor = if (a11yRunning || a11yEnabled) colors.statusSafeSoft else colors.surfaceVariant,
                            contentColor = if (a11yRunning || a11yEnabled) colors.statusSafe else colors.textMuted,
                        )
                    }
                    CaptureSwitchRow(
                        title = "启用支付页与微信好友转账识别",
                        subtitle = "仅本地识别微信/支付宝/云闪付支付成功页及微信好友转账结果页，拦截收银台与历史账单详情页。",
                        checked = cfg.accessibilityCaptureEnabled,
                        onCheckedChange = onAccessibilityCaptureEnabledChange,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        YuliangCapsule(
                            text = if (a11yEnabled) "管理无障碍服务" else "前往系统无障碍设置",
                            leadingIcon = Icons.Rounded.Settings,
                            containerColor = if (a11yEnabled) colors.surfaceVariant else colors.statusInfoSoft,
                            contentColor = if (a11yEnabled) colors.textPrimary else colors.statusInfo,
                            borderColor = if (a11yEnabled) colors.outlineSubtle else colors.statusInfoBorder,
                            onClick = {
                                runCatching {
                                    context.startActivity(CapturePermissionHelper.createAccessibilitySettingsIntent())
                                }
                            },
                        )
                    }

                    Spacer(Modifier.height(spacing.sm))
                    YuliangHairlineDivider()
                    Spacer(Modifier.height(spacing.sm))

                    // 银行动账短信监听
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("银行动账短信监听（可选）", style = typography.label, color = colors.textPrimary)
                        MicroTag(
                            text = if (smsGranted) "已授权" else "未授权",
                            containerColor = if (smsGranted) colors.statusSafeSoft else colors.surfaceVariant,
                            contentColor = if (smsGranted) colors.statusSafe else colors.textMuted,
                        )
                    }
                    CaptureSwitchRow(
                        title = "启用新到银行动账短信监听",
                        subtitle = "仅接收系统实时新到 SMS_RECEIVED 广播用于补全卡尾号，绝不申请读取历史收件箱权限。",
                        checked = cfg.smsCaptureEnabled,
                        onCheckedChange = onSmsCaptureEnabledChange,
                    )
                    if (!smsGranted) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        ) {
                            YuliangCapsule(
                                text = "授予接收新短信权限",
                                containerColor = colors.statusInfoSoft,
                                contentColor = colors.statusInfo,
                                borderColor = colors.statusInfoBorder,
                                onClick = { smsPermissionLauncher.launch(Manifest.permission.RECEIVE_SMS) },
                            )
                        }
                    }

                    Spacer(Modifier.height(spacing.sm))
                    YuliangHairlineDivider()
                    Spacer(Modifier.height(spacing.sm))

                    // 原生 Compose 悬浮确认卡
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("原生悬浮确认卡", style = typography.label, color = colors.textPrimary)
                        MicroTag(
                            text = if (overlayGranted) "已授权" else "未授权",
                            containerColor = if (overlayGranted) colors.statusSafeSoft else colors.surfaceVariant,
                            contentColor = if (overlayGranted) colors.statusSafe else colors.textMuted,
                        )
                    }
                    CaptureSwitchRow(
                        title = "启用悬浮确认卡与撤销条",
                        subtitle = "捕获新交易后在屏幕顶部弹出确认卡；默认仅展示并保留在待确认队列，如需自动入账可在下方开启倒计时；受限时自动回落本地横幅。",
                        checked = cfg.floatingCardEnabled,
                        onCheckedChange = onFloatingCardEnabledChange,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        if (!overlayGranted) {
                            YuliangCapsule(
                                text = "前往开启悬浮窗权限",
                                containerColor = colors.statusInfoSoft,
                                contentColor = colors.statusInfo,
                                borderColor = colors.statusInfoBorder,
                                onClick = {
                                    runCatching {
                                        context.startActivity(CapturePermissionHelper.createOverlaySettingsIntent(context))
                                    }
                                },
                            )
                        } else {
                            YuliangCapsule(
                                text = "测试悬浮确认卡",
                                containerColor = colors.statusSafeSoft,
                                contentColor = colors.statusSafe,
                                borderColor = colors.statusSafeBorder,
                                onClick = {
                                    FloatingCaptureOverlayManager.showPreviewSample(context, cfg)
                                },
                            )
                            YuliangCapsule(
                                text = "悬浮窗权限设置",
                                onClick = {
                                    runCatching {
                                        context.startActivity(CapturePermissionHelper.createOverlaySettingsIntent(context))
                                    }
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(spacing.xs))
                    Text("自动确认倒计时", style = typography.caption, color = colors.textSecondary)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        listOf(
                            0 to "关闭(仅展示·推荐)",
                            3 to "3秒",
                            5 to "5秒",
                            8 to "8秒",
                        ).forEach { (seconds, label) ->
                            val selected = cfg.floatingCardAutoConfirmSeconds == seconds
                            YuliangCapsule(
                                text = label,
                                containerColor = if (selected) colors.primaryAction else colors.surfaceVariant,
                                contentColor = if (selected) colors.onPrimaryAction else colors.textPrimary,
                                onClick = { onFloatingCardAutoConfirmSecondsChange(seconds) },
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (cfg.floatingCardAutoConfirmSeconds == 0) {
                            "仅展示悬浮提醒卡，交易保留在「待确认账单」队列中等待 180 秒跨通道补全与手动核对。"
                        } else {
                            "倒计时结束将自动入账（可在待确认队列「近期自动入账」撤销，不自动写入商户规则，手动确认或账本编辑后才学习）。"
                        },
                        style = typography.caption,
                        color = colors.textSecondary,
                    )
                }
            }

            // 2.8 分品牌后台保活引导（Phase 3C）
            item {
                val profile = remember(selectedBrand) { KeepAliveBrandGuide.profileFor(selectedBrand) }
                YuliangCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("品牌后台保活引导", style = typography.cardTitle, color = colors.textPrimary)
                        MicroTag(
                            text = if (ignoringBatteryOpt) "电池无限制" else "受省电限制",
                            containerColor = if (ignoringBatteryOpt) colors.statusSafeSoft else colors.statusWarnSoft,
                            contentColor = if (ignoringBatteryOpt) colors.statusSafe else colors.statusWarn,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "当前识别设备：${KeepAliveBrandGuide.profileFor(detectedBrand).displayName}（可切换查看其他品牌引导）。",
                        style = typography.caption,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(spacing.xs))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        KeepAliveBrandGuide.allSelectableBrands().forEach { brand ->
                            val selected = selectedBrand == brand
                            val chipLabel = if (brand == detectedBrand) "${brand.shortLabel}(本机)" else brand.shortLabel
                            YuliangCapsule(
                                text = chipLabel,
                                containerColor = if (selected) colors.primaryAction else colors.surfaceVariant,
                                contentColor = if (selected) colors.onPrimaryAction else colors.textPrimary,
                                onClick = { selectedBrand = brand },
                            )
                        }
                    }
                    Spacer(Modifier.height(spacing.xs))
                    Text(
                        text = profile.summary,
                        style = typography.bodySecondary,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(spacing.sm))
                    profile.steps.forEachIndexed { idx, step ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(step.title, style = typography.body, color = colors.textPrimary)
                            Text(step.detail, style = typography.caption, color = colors.textSecondary)
                            step.actionLabel?.let { label ->
                                Spacer(Modifier.height(2.dp))
                                Row {
                                    YuliangCapsule(
                                        text = label,
                                        containerColor = colors.statusInfoSoft,
                                        contentColor = colors.statusInfo,
                                        borderColor = colors.statusInfoBorder,
                                        onClick = {
                                            KeepAliveIntentHelper.openKeepAliveAction(
                                                context = context,
                                                brand = selectedBrand,
                                                actionType = step.actionType,
                                            )
                                        },
                                    )
                                }
                            }
                        }
                        if (idx < profile.steps.lastIndex) {
                            YuliangHairlineDivider()
                        }
                    }
                }
            }

            // 3. 商户学习规则管理
            item {
                YuliangCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "商户学习规则 (${captureState.merchantRules.size}/500)",
                                style = typography.cardTitle,
                                color = colors.textPrimary,
                            )
                            Text(
                                text = "每次确认入账自动按归一化商户名学习分类与账户（LRU 上限 500 条）。",
                                style = typography.caption,
                                color = colors.textSecondary,
                            )
                        }
                        YuliangCapsule(
                            text = if (showRulesExpanded) "收起" else "展开",
                            onClick = { showRulesExpanded = !showRulesExpanded },
                        )
                    }
                    if (showRulesExpanded) {
                        Spacer(Modifier.height(spacing.sm))
                        if (captureState.merchantRules.isEmpty()) {
                            Text("暂未学习商户规则，确认几笔待处理账单后会自动生成。", style = typography.caption, color = colors.textMuted)
                        } else {
                            captureState.merchantRules.take(30).forEachIndexed { idx, rule ->
                                val catName = categoriesById[rule.categoryId]?.name ?: "未知分类"
                                val accName = rule.accountId?.let { accountsById[it]?.name }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                text = rule.matchKey,
                                                style = typography.body,
                                                color = colors.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            MicroTag(
                                                text = if (rule.txType == TransactionType.INCOME) "收入" else "支出",
                                                containerColor = if (rule.txType == TransactionType.INCOME) colors.statusSafeSoft else colors.surfaceVariant,
                                                contentColor = if (rule.txType == TransactionType.INCOME) colors.statusSafe else colors.textSecondary,
                                            )
                                        }
                                        Text(
                                            text = listOfNotNull("分类：$catName", accName?.let { "账户：$it" }, "命中 ${rule.hits} 次").joinToString(" · "),
                                            style = typography.numericCaption,
                                            color = colors.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    IconButton(onClick = { deletingRule = rule }) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "删除规则",
                                            tint = colors.statusDanger,
                                        )
                                    }
                                }
                                if (idx < minOf(captureState.merchantRules.size, 30) - 1) {
                                    YuliangHairlineDivider()
                                }
                            }
                            if (captureState.merchantRules.size > 30) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "仅展示前 30 条高频规则（共 ${captureState.merchantRules.size} 条）",
                                    style = typography.caption,
                                    color = colors.textMuted,
                                )
                            }
                        }
                    }
                }
            }

            // 4. 排错日志与溯源控制条
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                        CaptureLogTab.entries.forEach { tab ->
                            val selected = selectedLogTab == tab
                            val count = if (tab == CaptureLogTab.TRACES) {
                                captureState.recentCaptureTraces.size
                            } else {
                                captureState.recentCapturedEvents.size
                            }
                            YuliangCapsule(
                                text = "${tab.label} ($count)",
                                containerColor = if (selected) colors.primaryAction else colors.surface,
                                contentColor = if (selected) colors.onPrimaryAction else colors.textPrimary,
                                onClick = { selectedLogTab = tab },
                            )
                        }
                    }
                    YuliangCapsule(
                        text = "清空日志",
                        containerColor = colors.statusDangerSoft,
                        contentColor = colors.statusDanger,
                        borderColor = colors.statusDangerBorder,
                        onClick = {
                            if (selectedLogTab == CaptureLogTab.TRACES) {
                                onClearCaptureTraces()
                            } else {
                                onClearCapturedEvents()
                            }
                        },
                    )
                }
            }

            if (selectedLogTab == CaptureLogTab.TRACES) {
                if (captureState.recentCaptureTraces.isEmpty()) {
                    item {
                        YuliangCard {
                            Text("暂无入账处置溯源记录", style = typography.bodySecondary, color = colors.textSecondary)
                        }
                    }
                } else {
                    items(captureState.recentCaptureTraces, key = { "trace-${it.id}" }) { trace ->
                        val (outcomeLabel, outcomeBg, outcomeFg) = when (trace.outcome) {
                            TraceOutcome.AUTO_ENTRY -> Triple("自动入账", colors.statusSafeSoft, colors.statusSafe)
                            TraceOutcome.PENDING -> Triple("进待确认", colors.statusInfoSoft, colors.statusInfo)
                            TraceOutcome.MERGED_CROSS_CHANNEL -> Triple("跨通道合并", colors.statusSafeSoft, colors.statusSafe)
                            TraceOutcome.MERGED_CROSS_APP -> Triple("跨应用合并", colors.statusSafeSoft, colors.statusSafe)
                            TraceOutcome.MERGED_PAGE -> Triple("页面融合", colors.statusSafeSoft, colors.statusSafe)
                            TraceOutcome.SKIPPED_DUPLICATE -> Triple("防重跳过", colors.surfaceVariant, colors.textMuted)
                        }
                        YuliangCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    MicroTag(outcomeLabel, outcomeBg, outcomeFg)
                                    MicroTag(
                                        text = channelLabel(trace.channel),
                                        containerColor = colors.surfaceVariant,
                                        contentColor = colors.textSecondary,
                                    )
                                    Text(
                                        text = trace.counterparty.ifBlank { trace.packageName },
                                        style = typography.cardTitle,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (trace.amountMinor > 0L) {
                                    Text(
                                        text = Money.formatYuan(trace.amountMinor, withSymbol = true),
                                        style = typography.amountSmall,
                                        color = colors.textPrimary,
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "${formatTimestamp(trace.createdAt, zoneId)} · ${trace.packageName} · 规则 ${trace.matchedRule.ifBlank { "-" }}",
                                style = typography.numericCaption,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (trace.snapshotSummary.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = trace.snapshotSummary,
                                    style = typography.caption,
                                    color = colors.textMuted,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            } else {
                if (captureState.recentCapturedEvents.isEmpty()) {
                    item {
                        YuliangCard {
                            Text("暂无原始通知捕获日志", style = typography.bodySecondary, color = colors.textSecondary)
                        }
                    }
                } else {
                    items(captureState.recentCapturedEvents, key = { "evt-${it.id}" }) { evt ->
                        YuliangCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = evt.title.ifBlank { evt.packageName },
                                    style = typography.cardTitle,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                MicroTag(
                                    text = channelLabel(evt.channel),
                                    containerColor = colors.surfaceVariant,
                                    contentColor = colors.textSecondary,
                                )
                                Spacer(Modifier.width(6.dp))
                                MicroTag(
                                    text = if (evt.queued) "已入队" else if (evt.matchedRule.isNotBlank()) "已合并/忽略" else "未匹配",
                                    containerColor = if (evt.queued) colors.statusSafeSoft else colors.surfaceVariant,
                                    contentColor = if (evt.queued) colors.statusSafe else colors.textMuted,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            if (evt.text.isNotBlank()) {
                                Text(
                                    text = evt.text,
                                    style = typography.bodySecondary,
                                    color = colors.textPrimary,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(4.dp))
                            }
                            Text(
                                text = "${formatTimestamp(evt.receivedAt, zoneId)} · ${evt.packageName} · 规则 ${evt.matchedRule.ifBlank { "无" }}",
                                style = typography.numericCaption,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(spacing.xl)) }
        }
    }

    deletingRule?.let { rule ->
        AlertDialog(
            onDismissRequest = { deletingRule = null },
            title = { Text("删除商户学习规则？", style = typography.sectionTitle) },
            text = {
                Text(
                    text = "将删除「${rule.matchKey}」的自动归类规则，后续遇到该商户将重新按默认关键词匹配。",
                    style = typography.bodySecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteMerchantRule(rule.id)
                        deletingRule = null
                    },
                ) { Text("确认删除", color = colors.statusDanger) }
            },
            dismissButton = {
                TextButton(onClick = { deletingRule = null }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun CaptureSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = typography.body, color = colors.textPrimary)
            Text(subtitle, style = typography.caption, color = colors.textSecondary)
        }
        Spacer(Modifier.width(spacing.sm))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun channelLabel(channel: CaptureChannel): String = when (channel) {
    CaptureChannel.NOTIFICATION -> "通知"
    CaptureChannel.A11Y -> "支付页"
    CaptureChannel.SMS -> "短信"
}

private fun formatTimestamp(millis: Long, zoneId: ZoneId): String = runCatching {
    Instant.ofEpochMilli(millis).atZone(zoneId).format(LOG_TIME_FORMATTER)
}.getOrDefault("")

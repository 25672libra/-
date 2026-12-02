package app.yuliang.android.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.yuliang.android.capture.NotificationPermissionHelper
import app.yuliang.android.data.prefs.ReminderSettings
import app.yuliang.android.data.prefs.ThemeMode
import app.yuliang.android.data.prefs.ThemeSkin
import app.yuliang.android.data.repository.LedgerRepository
import app.yuliang.android.ui.CaptureUiState
import app.yuliang.android.ui.YuliangUiState
import app.yuliang.android.ui.components.CirnoAudioPlayer
import app.yuliang.android.ui.components.MicroTag
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangCard
import app.yuliang.android.ui.components.YuliangHairlineDivider
import app.yuliang.android.ui.components.YuliangSectionHeader
import app.yuliang.android.ui.components.YuliangTopBar
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.model.BudgetMode
import app.yuliang.core.money.Money
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ProfileScreen(
    state: YuliangUiState,
    captureState: CaptureUiState = CaptureUiState(),
    reminderSettings: ReminderSettings = ReminderSettings(),
    onThemeModeChange: (ThemeMode) -> Unit,
    onThemeSkinChange: (ThemeSkin) -> Unit = {},
    onCirnoCompanionChange: (Boolean) -> Unit = {},
    onAnimationsEnabledChange: (Boolean) -> Unit = {},
    onUnlockCirnoEgg: () -> Unit = {},
    onConfigureLedger: (LedgerRepository.LedgerConfigCommand, onDone: () -> Unit, onError: (String) -> Unit) -> Unit,
    onBillReminderEnabledChange: (Boolean) -> Unit = {},
    onBillReminderLeadDaysChange: (Int) -> Unit = {},
    onBillReminderHourChange: (Int) -> Unit = {},
    onRunBillReminderNow: () -> Unit = {},
    onOpenAccounts: () -> Unit,
    onOpenCategories: () -> Unit,
    onOpenBillImport: () -> Unit,
    onOpenBackupMigration: () -> Unit,
    onOpenAiAnalysisExport: () -> Unit = {},
    onOpenAutoCaptureSettings: () -> Unit = {},
    onOpenPendingCapture: () -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    val scope = rememberCoroutineScope()

    var listenerEnabled by remember { mutableStateOf(false) }
    LaunchedEffect(context) {
        listenerEnabled = withContext(Dispatchers.IO) {
            NotificationPermissionHelper.isNotificationListenerEnabled(context)
        }
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    listenerEnabled = withContext(Dispatchers.IO) {
                        NotificationPermissionHelper.isNotificationListenerEnabled(context)
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var showBudgetConfigDialog by remember { mutableStateOf(false) }
    var eggTapCount by remember { mutableIntStateOf(0) }
    var eggLastTapMs by remember { mutableStateOf(0L) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        YuliangTopBar(
            title = "我的",
            actions = {
                YuliangCapsule(
                    text = "纯离线本地账本",
                    leadingDotColor = colors.statusSafe,
                    containerColor = colors.surface,
                    contentColor = colors.textSecondary,
                    borderColor = colors.outlineSubtle,
                    onClick = {
                        val now = System.currentTimeMillis()
                        val nextCount = if (now - eggLastTapMs <= 2_000L) eggTapCount + 1 else 1
                        eggLastTapMs = now
                        if (nextCount >= 9) {
                            eggTapCount = 0
                            CirnoAudioPlayer.playBaka(context)
                            onUnlockCirnoEgg()
                        } else {
                            eggTapCount = nextCount
                        }
                    },
                )
            },
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = spacing.screenHorizontal,
                end = spacing.screenHorizontal,
                top = spacing.xs,
                bottom = spacing.xl,
            ),
            verticalArrangement = Arrangement.spacedBy(spacing.sectionGap),
        ) {
            item {
                YuliangSectionHeader(title = "外观与周期")
            }

            // 外观主题切换
            item {
                YuliangCard(emphasized = true) {
                    Text("界面主题", style = typography.cardTitle, color = colors.textPrimary)
                    Spacer(Modifier.height(spacing.xs))
                    Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                        listOf(
                            ThemeMode.SYSTEM to "跟随系统",
                            ThemeMode.LIGHT to "浅色模式",
                            ThemeMode.DARK to "暗黑模式",
                        ).forEach { (mode, label) ->
                            val selected = state.themeMode == mode
                            YuliangCapsule(
                                text = label,
                                containerColor = if (selected) colors.statusSafeSoft else colors.surfaceVariant,
                                contentColor = if (selected) colors.statusSafe else colors.textSecondary,
                                borderColor = if (selected) colors.statusSafeBorder else colors.outlineSubtle,
                                onClick = { onThemeModeChange(mode) },
                            )
                        }
                    }

                    Spacer(Modifier.height(spacing.sm))
                    YuliangHairlineDivider()
                    Spacer(Modifier.height(spacing.xs))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text("显示动画", style = typography.body, color = colors.textPrimary)
                            Text(
                                text = "关闭后切页、卡片与图表将直接定格到位",
                                style = typography.caption,
                                color = colors.textSecondary,
                            )
                        }
                        Switch(
                            checked = state.appearance.animationsEnabled,
                            onCheckedChange = onAnimationsEnabledChange,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.onPrimaryAction,
                                checkedTrackColor = colors.statusSafe,
                                uncheckedThumbColor = colors.textMuted,
                                uncheckedTrackColor = colors.surfaceVariant,
                            ),
                        )
                    }
                }
            }

            if (state.appearance.cirnoEggUnlocked) {
                item {
                    YuliangCard(
                        containerColor = if (state.appearance.themeSkin == ThemeSkin.CIRNO) colors.statusSafeSoft else colors.surface,
                        borderColor = if (state.appearance.themeSkin == ThemeSkin.CIRNO) colors.statusSafeBorder else colors.outlineSubtle,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("雾之湖彩蛋 ⑨", style = typography.cardTitle, color = colors.textPrimary)
                            MicroTag(
                                text = "已解锁",
                                containerColor = colors.statusInfoSoft,
                                contentColor = colors.statusInfo,
                            )
                        }
                        Spacer(Modifier.height(spacing.xs))
                        Text("主题皮肤", style = typography.caption, color = colors.textSecondary)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                            listOf(
                                ThemeSkin.DEFAULT to "极简玉绿",
                                ThemeSkin.CIRNO to "雾之湖·琪露诺",
                            ).forEach { (skin, label) ->
                                val selected = state.appearance.themeSkin == skin
                                YuliangCapsule(
                                    text = label,
                                    containerColor = if (selected) colors.primaryAction else colors.surfaceVariant,
                                    contentColor = if (selected) colors.onPrimaryAction else colors.textSecondary,
                                    borderColor = if (selected) colors.primaryAction else colors.outlineSubtle,
                                    onClick = {
                                        if (skin == ThemeSkin.CIRNO) {
                                            CirnoAudioPlayer.playBaka(context)
                                        }
                                        onThemeSkinChange(skin)
                                    },
                                )
                            }
                        }

                        Spacer(Modifier.height(spacing.sm))
                        YuliangHairlineDivider()
                        Spacer(Modifier.height(spacing.sm))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text("最强状态看板与轻文案", style = typography.body, color = colors.textPrimary)
                                Text(
                                    text = "在首页节奏卡、买前模拟与悬浮卡展示 Q 版表情与轻点评",
                                    style = typography.caption,
                                    color = colors.textSecondary,
                                )
                            }
                            Switch(
                                checked = state.appearance.cirnoCompanionEnabled,
                                onCheckedChange = { enabled ->
                                    if (enabled && !state.appearance.cirnoCompanionEnabled) {
                                        CirnoAudioPlayer.playBaka(context)
                                    }
                                    onCirnoCompanionChange(enabled)
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = colors.onPrimaryAction,
                                    checkedTrackColor = colors.statusSafe,
                                    uncheckedThumbColor = colors.textMuted,
                                    uncheckedTrackColor = colors.surfaceVariant,
                                ),
                            )
                        }
                    }
                }
            }

            // 预算与账期配置卡片
            item {
                val s = state.settings
                val cycleText = if (s.accountingCycleStartDay == 0) "每月月末" else "每月 ${s.accountingCycleStartDay} 日"
                val budgetText = when (s.budgetMode) {
                    BudgetMode.MONTHLY -> if (s.monthlyBudgetMinor > 0L) "月预算 ${Money.formatYuan(s.monthlyBudgetMinor, withSymbol = true)}" else "未设月预算"
                    BudgetMode.DAILY -> if (s.dailyBudgetMinor > 0L) "日预算 ${Money.formatYuan(s.dailyBudgetMinor, withSymbol = true)}/天" else "未设日预算"
                }
                YuliangCard(onClick = { showBudgetConfigDialog = true }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("预算与会计周期", style = typography.cardTitle, color = colors.textPrimary)
                            Text(
                                text = "$cycleText · $budgetText · ${s.timeZone}",
                                style = typography.caption,
                                color = colors.textSecondary,
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = colors.textMuted,
                        )
                    }
                }
            }

            // 固定账单与订阅到期本地提醒配置卡片
            item {
                YuliangSectionHeader(title = "自动记账与提醒")
            }
            item {
                val leadText = if (reminderSettings.leadDays == 0) "到期当天" else "到期前 ${reminderSettings.leadDays} 天"
                val hourText = "${reminderSettings.reminderHour.toString().padStart(2, '0')}:00"
                val policySubtitle = if (reminderSettings.billReminderEnabled) {
                    "$leadText · $hourText 后本地检查"
                } else {
                    "已关闭到期前本地通知提醒"
                }
                YuliangCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text("固定账单与订阅提醒", style = typography.cardTitle, color = colors.textPrimary)
                            Text(policySubtitle, style = typography.caption, color = colors.textSecondary)
                        }
                        Switch(
                            checked = reminderSettings.billReminderEnabled,
                            onCheckedChange = onBillReminderEnabledChange,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.onPrimaryAction,
                                checkedTrackColor = colors.statusSafe,
                                uncheckedThumbColor = colors.textMuted,
                                uncheckedTrackColor = colors.surfaceVariant,
                            ),
                        )
                    }

                    AnimatedVisibility(visible = reminderSettings.billReminderEnabled) {
                        Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                            Spacer(Modifier.height(spacing.xs))
                            Text("提前提醒", style = typography.caption, color = colors.textSecondary)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                            ) {
                                listOf(0 to "当天", 1 to "1天", 3 to "3天", 7 to "7天").forEach { (days, label) ->
                                    val selected = reminderSettings.leadDays == days
                                    YuliangCapsule(
                                        text = label,
                                        containerColor = if (selected) colors.statusSafeSoft else colors.surfaceVariant,
                                        contentColor = if (selected) colors.statusSafe else colors.textSecondary,
                                        borderColor = if (selected) colors.statusSafeBorder else colors.outlineSubtle,
                                        onClick = { onBillReminderLeadDaysChange(days) },
                                    )
                                }
                            }

                            Text("最早时段", style = typography.caption, color = colors.textSecondary)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                            ) {
                                listOf(8, 9, 10, 12, 20).forEach { hour ->
                                    val selected = reminderSettings.reminderHour == hour
                                    val label = "${hour.toString().padStart(2, '0')}:00"
                                    YuliangCapsule(
                                        text = label,
                                        containerColor = if (selected) colors.statusInfoSoft else colors.surfaceVariant,
                                        contentColor = if (selected) colors.statusInfo else colors.textSecondary,
                                        borderColor = if (selected) colors.outlineSubtle else colors.outlineSubtle,
                                        onClick = { onBillReminderHourChange(hour) },
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = reminderSettings.lastCheckedDate?.let { "上次提醒：$it" } ?: "尚未触发提醒",
                                    style = typography.caption,
                                    color = colors.textMuted,
                                )
                                YuliangCapsule(
                                    text = "立即检查",
                                    containerColor = colors.primaryAction,
                                    contentColor = colors.onPrimaryAction,
                                    onClick = onRunBillReminderNow,
                                )
                            }
                        }
                    }
                }
            }

            // 基础账本管理入口
            item {
                YuliangSectionHeader(title = "账本与数据")
            }
            item {
                YuliangCard(contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.xs)) {
                    SettingsNavRow(
                        icon = Icons.Rounded.AccountBalance,
                        title = "账户管理与核对余额",
                        subtitle = "${state.accounts.count { it.archivedAt == null }} 个活跃账户",
                        onClick = onOpenAccounts,
                    )
                    YuliangHairlineDivider()
                    SettingsNavRow(
                        icon = Icons.Rounded.Category,
                        title = "分类与收入来源",
                        subtitle = "管理支出/收入分类与语义图标",
                        onClick = onOpenCategories,
                    )
                }
            }

            // 自动记账（通知监听）与待确认队列入口
            item {
                val captureOn = captureState.settings.captureEnabled
                val (badgeText, badgeBg, badgeFg) = when {
                    !listenerEnabled -> Triple("未授权", colors.statusWarnSoft, colors.statusWarn)
                    captureOn -> Triple("已开启", colors.statusSafeSoft, colors.statusSafe)
                    else -> Triple("已关闭", colors.surfaceVariant, colors.textMuted)
                }
                YuliangCard(contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.xs)) {
                    SettingsNavRow(
                        icon = Icons.Rounded.NotificationsActive,
                        title = "自动记账（通知监听）",
                        subtitle = if (listenerEnabled) "本地解析支付与 15 家银行推送、规则学习与排错日志" else "未授予通知使用权，点击去设置授权",
                        badgeText = badgeText,
                        badgeContainerColor = badgeBg,
                        badgeContentColor = badgeFg,
                        onClick = onOpenAutoCaptureSettings,
                    )
                    YuliangHairlineDivider()
                    SettingsNavRow(
                        icon = Icons.Rounded.Inbox,
                        title = "待确认账单队列",
                        subtitle = if (captureState.unresolvedCount > 0) {
                            "当前 ${captureState.unresolvedCount} 笔待确认 / 待配对退款"
                        } else {
                            "查看待确认记录、配对退款或撤销自动入账"
                        },
                        badgeText = if (captureState.unresolvedCount > 0) "${captureState.unresolvedCount} 笔" else null,
                        badgeContainerColor = colors.statusWarnSoft,
                        badgeContentColor = colors.statusWarn,
                        onClick = onOpenPendingCapture,
                    )
                }
            }

            // 账单导入与数据备份
            item {
                YuliangCard(contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.xs)) {
                    SettingsNavRow(
                        icon = Icons.Rounded.FileUpload,
                        title = "账单导入（微信 XLSX / 支付宝 CSV）",
                        subtitle = "自动匹配支付账户并按单号去重",
                        onClick = onOpenBillImport,
                    )
                    YuliangHairlineDivider()
                    SettingsNavRow(
                        icon = Icons.Rounded.SaveAlt,
                        title = "备份导出、恢复与旧版 JSON 迁移",
                        subtitle = "SAF 原生备份，兼容旧版 schema v1/v2",
                        onClick = onOpenBackupMigration,
                    )
                    YuliangHairlineDivider()
                    SettingsNavRow(
                        icon = Icons.Rounded.AutoAwesome,
                        title = "导出给 AI 分析（Gemini / Muse）",
                        subtitle = "本地生成财务全景与提示词，支持分享、复制或导出 .md / .csv",
                        onClick = onOpenAiAnalysisExport,
                    )
                }
            }
        }
    }

    if (showBudgetConfigDialog) {
        BudgetAndCycleDialog(
            state = state,
            onDismiss = { showBudgetConfigDialog = false },
            onSave = { cmd, onErr ->
                onConfigureLedger(cmd, { showBudgetConfigDialog = false }, onErr)
            },
        )
    }
}

@Composable
private fun SettingsNavRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    badgeText: String? = null,
    badgeContainerColor: Color = YuliangTheme.colors.surfaceVariant,
    badgeContentColor: Color = YuliangTheme.colors.textSecondary,
    onClick: () -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surfaceVariant)
                .border(spacing.hairline, colors.outlineSubtle, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(19.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(title, style = typography.body, color = colors.textPrimary)
                if (badgeText != null) {
                    MicroTag(badgeText, badgeContainerColor, badgeContentColor)
                }
            }
            Text(subtitle, style = typography.caption, color = colors.textSecondary)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = colors.textMuted)
    }
}

@Composable
private fun BudgetAndCycleDialog(
    state: YuliangUiState,
    onDismiss: () -> Unit,
    onSave: (LedgerRepository.LedgerConfigCommand, onError: (String) -> Unit) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    val s = state.settings

    var budgetMode by remember(s) { mutableStateOf(s.budgetMode) }
    var startDayText by remember(s) { mutableStateOf(s.accountingCycleStartDay.toString()) }
    var budgetAmountText by remember(s, budgetMode) {
        val current = if (budgetMode == BudgetMode.MONTHLY) s.monthlyBudgetMinor else s.dailyBudgetMinor
        mutableStateOf(if (current > 0L) Money.formatYuan(current) else "")
    }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("预算与周期设置", style = typography.sectionTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    YuliangCapsule(
                        text = "月预算模式",
                        containerColor = if (budgetMode == BudgetMode.MONTHLY) colors.statusSafeSoft else colors.surfaceVariant,
                        contentColor = if (budgetMode == BudgetMode.MONTHLY) colors.statusSafe else colors.textSecondary,
                        borderColor = if (budgetMode == BudgetMode.MONTHLY) colors.statusSafeBorder else colors.outlineSubtle,
                        onClick = { budgetMode = BudgetMode.MONTHLY },
                    )
                    YuliangCapsule(
                        text = "日预算模式",
                        containerColor = if (budgetMode == BudgetMode.DAILY) colors.statusSafeSoft else colors.surfaceVariant,
                        contentColor = if (budgetMode == BudgetMode.DAILY) colors.statusSafe else colors.textSecondary,
                        borderColor = if (budgetMode == BudgetMode.DAILY) colors.statusSafeBorder else colors.outlineSubtle,
                        onClick = { budgetMode = BudgetMode.DAILY },
                    )
                }
                OutlinedTextField(
                    value = budgetAmountText,
                    onValueChange = { budgetAmountText = it.trim(); err = null },
                    label = { Text(if (budgetMode == BudgetMode.MONTHLY) "周期总预算（元，0=关闭）" else "每日预算（元，0=关闭）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = startDayText,
                    onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 2) startDayText = it; err = null },
                    label = { Text("每月起始日（1–30，0=月末）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (err != null) Text(err!!, style = typography.caption, color = colors.statusDanger)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val startDay = startDayText.toIntOrNull()?.takeIf { it in 0..30 } ?: run {
                        err = "起始日须为 0..30"
                        return@TextButton
                    }
                    val amountMinor = if (budgetAmountText.isBlank()) {
                        0L
                    } else {
                        try {
                            Money.parseStrict(budgetAmountText, signed = false)
                        } catch (_: Exception) {
                            err = "请输入有效预算金额"
                            return@TextButton
                        }
                    }
                    onSave(
                        LedgerRepository.LedgerConfigCommand(
                            timeZone = s.timeZone,
                            accountingCycleStartDay = startDay,
                            budgetMode = budgetMode,
                            monthlyBudgetMinor = if (budgetMode == BudgetMode.MONTHLY) amountMinor else s.monthlyBudgetMinor,
                            dailyBudgetMinor = if (budgetMode == BudgetMode.DAILY) amountMinor else s.dailyBudgetMinor,
                        ),
                    ) { e -> err = e }
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

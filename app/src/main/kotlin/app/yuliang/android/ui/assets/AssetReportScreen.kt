package app.yuliang.android.ui.assets

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yuliang.android.ui.AssetReportUiState
import app.yuliang.android.ui.components.MicroTag
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangCard
import app.yuliang.android.ui.components.YuliangDecelerateEasing
import app.yuliang.android.ui.components.YuliangHairlineDivider
import app.yuliang.android.ui.components.yuliangCardEntrance
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.model.AccountType
import app.yuliang.core.money.Money
import app.yuliang.core.stats.AssetAccountItem
import app.yuliang.core.stats.AssetCalendarDay
import app.yuliang.core.stats.AssetCalendarMonth
import app.yuliang.core.stats.AssetDailyPoint
import app.yuliang.core.stats.AssetInsightTone
import app.yuliang.core.stats.AssetRangePreset
import app.yuliang.core.stats.AssetReport
import app.yuliang.core.stats.AssetScope
import java.time.YearMonth
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 底部第 5 个 Tab「资产」主页面（类币安资产报告风格）：
 * - 顶部视角筛选（「全部资产 / 按账户类型 / 单一账户」）与本地长图分享；
 * - 「资产分析」折线图（点击/滑动气泡 + 左右高亮分段）与状态洞察卡；
 * - 「交易分析」月历盈亏热力图 / 双向柱状图切换与按月翻页；
 * - 「账户资产分布」快速定位与筛选。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssetReportScreen(
    state: AssetReportUiState,
    onSelectScope: (AssetScope) -> Unit,
    onSelectPreset: (AssetRangePreset) -> Unit,
    onSelectCustomRange: (startIso: String, endIso: String) -> Unit,
    onSelectCalendarMonth: (yearMonth: String) -> Unit,
    onNotifyMessage: (String) -> Unit,
    onOpenAiAnalysisExport: () -> Unit = {},
) {
    val context = LocalContext.current
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    val radius = YuliangTheme.radius

    val report = state.report
    var showScopeSheet by remember { mutableStateOf(false) }
    var showCustomRangeDialog by remember { mutableStateOf(false) }
    var showAssetInfoDialog by remember { mutableStateOf(false) }
    var showPnlInfoDialog by remember { mutableStateOf(false) }
    var isCalendarMode by remember { mutableStateOf(true) }

    val scopeTitle = remember(state.scope, report?.accountBreakdown) {
        scopeDisplayLabel(state.scope, report?.accountBreakdown.orEmpty())
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        // 顶部居中筛选栏 + 左侧 AI 分析入口 + 右侧分享按钮
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.screenHorizontal, vertical = spacing.xs),
        ) {
            IconButton(
                onClick = onOpenAiAnalysisExport,
                modifier = Modifier.align(Alignment.CenterStart),
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = "导出给 AI 分析",
                    tint = colors.textSecondary,
                )
            }

            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 48.dp)
                    .clip(RoundedCornerShape(radius.pill))
                    .clickable(enabled = report != null) { showScopeSheet = true }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = if (state.scope is AssetScope.All) "资产报告" else scopeTitle,
                    style = typography.sectionTitle,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "切换资产视角",
                    tint = colors.textPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }

            IconButton(
                onClick = {
                    val currentReport = report ?: return@IconButton
                    AssetReportShareHelper.shareReportCard(
                        context = context,
                        report = currentReport,
                        scopeLabel = scopeTitle,
                        colors = colors,
                    ).onFailure { err ->
                        onNotifyMessage(err.message ?: "生成分享图片失败")
                    }
                },
                enabled = report != null,
                modifier = Modifier.align(Alignment.CenterEnd),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = "分享资产报告",
                    tint = colors.textSecondary,
                )
            }
        }

        // 时间范围胶囊切换行
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = spacing.screenHorizontal, vertical = spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AssetRangePreset.entries.forEach { preset ->
                val selected = state.preset == preset
                val label = if (preset == AssetRangePreset.CUSTOM && selected && report != null) {
                    "${report.startIso.substring(5)} ~ ${report.endIso.substring(5)}"
                } else {
                    preset.label
                }
                YuliangCapsule(
                    text = label,
                    containerColor = if (selected) colors.surface else colors.background,
                    contentColor = if (selected) colors.textPrimary else colors.textSecondary,
                    borderColor = if (selected) colors.outlineSubtle else Color.Transparent,
                    onClick = {
                        if (preset == AssetRangePreset.CUSTOM) {
                            showCustomRangeDialog = true
                        } else {
                            onSelectPreset(preset)
                        }
                    },
                )
            }
        }

        if (!state.isReady || report == null) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "正在整理本地资产走势…",
                    style = typography.bodySecondary,
                    color = colors.textSecondary,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = spacing.screenHorizontal,
                    end = spacing.screenHorizontal,
                    top = spacing.xs,
                    bottom = spacing.xl,
                ),
                verticalArrangement = Arrangement.spacedBy(spacing.sectionGap),
            ) {
                // 卡片一：资产分析（净资产走势折线 + 触摸气泡 + 洞察卡）
                item {
                    Box(modifier = Modifier.yuliangCardEntrance(0)) {
                        AssetAnalysisCard(
                            report = report,
                            onShowInfo = { showAssetInfoDialog = true },
                        )
                    }
                }

                // 卡片二：交易分析（月历盈亏热力图 & 双向柱状图双视图切换）
                item {
                    Box(modifier = Modifier.yuliangCardEntrance(1)) {
                        TradeAnalysisCard(
                            report = report,
                            isCalendarMode = isCalendarMode,
                            onToggleMode = { isCalendarMode = it },
                            onShowInfo = { showPnlInfoDialog = true },
                            onSelectCalendarMonth = onSelectCalendarMonth,
                        )
                    }
                }

                // 卡片三：账户资产分布（支持快捷切换至单账户视角）
                item {
                    Box(modifier = Modifier.yuliangCardEntrance(2)) {
                        AccountBreakdownCard(
                            scope = state.scope,
                            items = report.accountBreakdown,
                            onSelectAccount = { accountId ->
                                val alreadySelected = (state.scope as? AssetScope.SingleAccount)?.accountId == accountId
                                onSelectScope(if (alreadySelected) AssetScope.All else AssetScope.SingleAccount(accountId))
                            },
                        )
                    }
                }
            }
        }
    }

    if (showScopeSheet && report != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showScopeSheet = false },
            sheetState = sheetState,
            containerColor = colors.surface,
        ) {
            AssetScopeBottomSheetContent(
                currentScope = state.scope,
                accounts = report.accountBreakdown,
                onPickScope = { chosen ->
                    onSelectScope(chosen)
                    showScopeSheet = false
                },
            )
        }
    }

    if (showCustomRangeDialog) {
        CustomDateRangeDialog(
            initialStartIso = report?.startIso ?: state.customStartIso ?: LedgerDate.addDays(state.todayIso, -29L),
            initialEndIso = report?.endIso ?: state.customEndIso ?: state.todayIso,
            onDismiss = { showCustomRangeDialog = false },
            onConfirm = { s, e ->
                onSelectCustomRange(s, e)
                showCustomRangeDialog = false
            },
        )
    }

    if (showAssetInfoDialog) {
        AlertDialog(
            onDismissRequest = { showAssetInfoDialog = false },
            title = { Text("资产分析说明") },
            text = {
                Text(
                    "按每日期末余额串联净资产曲线，包含全部本地现金、银行卡、电子钱包及手动录入的储蓄/投资账户。\n\n" +
                        "• 全部资产视角下，账户间内部互转净影响为 0；\n" +
                        "• 通过「账户管理 → 余额校正」录入投资账户涨跌会即时体现为资产变动；\n" +
                        "• 涨跌幅仅在区间期初净资产大于 ¥0.00 时展示。",
                    style = typography.bodySecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = { showAssetInfoDialog = false }) { Text("知道了") }
            },
        )
    }

    if (showPnlInfoDialog) {
        AlertDialog(
            onDismissRequest = { showPnlInfoDialog = false },
            title = { Text("收支分析说明") },
            text = {
                Text(
                    "按日汇总选中范围的净结余与记账笔数：\n\n" +
                        "• 每日净结余 = 收入 − 支出 + 余额校正（如投资账户手动涨跌调整）；\n" +
                        "• 账户之间的内部转账不计入每日结余，也不计入收支笔数。",
                    style = typography.bodySecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = { showPnlInfoDialog = false }) { Text("知道了") }
            },
        )
    }
}

@Composable
private fun AssetAnalysisCard(
    report: AssetReport,
    onShowInfo: () -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    val radius = YuliangTheme.radius

    val isPositiveOrFlat = report.periodBalanceChangeMinor >= 0L
    val trendColor = if (isPositiveOrFlat) colors.statusSafe else colors.statusDanger
    val ratioText = report.periodChangeRatio?.let { r ->
        val pct = r * 100.0
        val prefix = if (pct > 0.0) "+" else ""
        String.format(Locale.CHINA, "%s%.2f%%", prefix, pct)
    } ?: "期初 ¥0.00"

    YuliangCard(
        shape = RoundedCornerShape(radius.cardLarge),
        emphasized = true,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("资产分析", style = typography.cardTitle, color = colors.textPrimary)
                IconButton(
                    onClick = onShowInfo,
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = "资产分析说明",
                        tint = colors.textMuted,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Text(
                text = "期末净资产 ${Money.formatYuan(report.endingBalanceMinor, withSymbol = true)}",
                style = typography.caption,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.height(spacing.xs))
        Text("${report.spanDays} 天变化", style = typography.caption, color = colors.textSecondary)
        Spacer(Modifier.height(2.dp))
        Text(
            text = Money.formatYuan(report.periodBalanceChangeMinor, withSymbol = true, showPlus = true),
            style = typography.amountLarge,
            color = trendColor,
        )
        Text(
            text = ratioText,
            style = typography.label,
            color = trendColor,
        )

        Spacer(Modifier.height(spacing.sm))

        AssetTrendLineChart(
            points = report.dailyPoints,
            minBalanceMinor = report.minBalanceMinor,
            maxBalanceMinor = report.maxBalanceMinor,
            lineColor = trendColor,
        )

        Spacer(Modifier.height(spacing.md))

        // 洞察卡片 + 原生 Canvas 几何饼图装饰
        val insightBg = when (report.insightTone) {
            AssetInsightTone.POSITIVE -> colors.statusSafeSoft
            AssetInsightTone.NEGATIVE -> colors.statusDangerSoft
            AssetInsightTone.NEUTRAL -> colors.surfaceVariant
        }
        val insightBorder = when (report.insightTone) {
            AssetInsightTone.POSITIVE -> colors.statusSafeBorder
            AssetInsightTone.NEGATIVE -> colors.statusDangerBorder
            AssetInsightTone.NEUTRAL -> colors.outlineSubtle
        }
        Surface(
            shape = RoundedCornerShape(radius.md),
            color = insightBg,
            border = BorderStroke(1.dp, insightBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = report.insightMessage,
                    style = typography.body,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                InsightMiniPieGraphic(
                    primaryColor = colors.statusSafe,
                    secondaryColor = colors.statusInfo,
                    tertiaryColor = colors.statusWarn,
                    trackColor = colors.outlineSubtle,
                )
            }
        }
    }
}

@Composable
private fun AssetTrendLineChart(
    points: List<AssetDailyPoint>,
    minBalanceMinor: Long,
    maxBalanceMinor: Long,
    lineColor: Color,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val density = LocalDensity.current

    if (points.isEmpty()) return

    var selectedIndex by remember(points.size, points.firstOrNull()?.date, points.lastOrNull()?.date) {
        mutableIntStateOf(points.lastIndex)
    }
    val safeIndex = selectedIndex.coerceIn(0, points.lastIndex)
    val selectedPoint = points[safeIndex]
    val animationsEnabled = YuliangTheme.animationsEnabled
    val revealProgress = remember(points.firstOrNull()?.date, points.lastOrNull()?.date, points.size) {
        Animatable(if (animationsEnabled) 0f else 1f)
    }
    LaunchedEffect(points.firstOrNull()?.date, points.lastOrNull()?.date, points.size, animationsEnabled) {
        if (!animationsEnabled) {
            revealProgress.snapTo(1f)
        } else {
            revealProgress.snapTo(0f)
            revealProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 450, easing = YuliangDecelerateEasing),
            )
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(176.dp),
        ) {
            val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
            val horizontalPadPx = with(density) { 10.dp.toPx() }
            val chartWidthPx = (widthPx - horizontalPadPx * 2f).coerceAtLeast(1f)

            val selectedRatio = if (points.size <= 1) {
                0.5f
            } else {
                safeIndex.toFloat() / (points.size - 1).toFloat()
            }
            val selectedX = horizontalPadPx + selectedRatio * chartWidthPx
            val bubbleWidthPx = with(density) { 126.dp.toPx() }
            val bubbleOffsetX = (selectedX - bubbleWidthPx / 2f)
                .coerceIn(0f, (widthPx - bubbleWidthPx).coerceAtLeast(0f))
                .roundToInt()

            // 触摸悬浮气泡
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = colors.surfaceElevated,
                border = BorderStroke(1.dp, colors.outlineStrong),
                shadowElevation = if (colors.isDark) 0.dp else 3.dp,
                modifier = Modifier
                    .offset { IntOffset(x = bubbleOffsetX, y = 0) }
                    .width(126.dp),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = Money.formatYuan(selectedPoint.balanceMinor, withSymbol = true),
                        style = typography.label,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = selectedPoint.date,
                        style = typography.micro,
                        color = colors.textSecondary,
                        maxLines = 1,
                    )
                }
            }

            // 折线 Canvas（支持点击与水平拖拽）
            val trackLineColor = lineColor.copy(alpha = 0.25f)
            val haloColor = lineColor.copy(alpha = 0.22f)
            val areaTopColor = lineColor.copy(alpha = if (colors.isDark) 0.24f else 0.18f)
            val guideColor = colors.outlineStrong
            val gridLineColor = colors.chartGrid
            val dotCenterColor = colors.surface

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(124.dp)
                    .align(Alignment.BottomCenter)
                    .pointerInput(points.size) {
                        fun updateAtX(rawX: Float) {
                            if (points.size <= 1) return
                            val usableW = (size.width - horizontalPadPx * 2f).coerceAtLeast(1f)
                            val norm = ((rawX - horizontalPadPx) / usableW).coerceIn(0f, 1f)
                            selectedIndex = (norm * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex)
                        }
                        detectTapGestures { offset -> updateAtX(offset.x) }
                    }
                    .pointerInput(points.size) {
                        fun updateAtX(rawX: Float) {
                            if (points.size <= 1) return
                            val usableW = (size.width - horizontalPadPx * 2f).coerceAtLeast(1f)
                            val norm = ((rawX - horizontalPadPx) / usableW).coerceIn(0f, 1f)
                            selectedIndex = (norm * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex)
                        }
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            updateAtX(change.position.x)
                        }
                    },
            ) {
                val topPad = 14.dp.toPx()
                val bottomPad = 14.dp.toPx()
                val usableH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
                val usableW = (size.width - horizontalPadPx * 2f).coerceAtLeast(1f)
                val span = (maxBalanceMinor - minBalanceMinor).takeIf { it > 0L } ?: 1L

                val coords = points.mapIndexed { index, pt ->
                    val x = if (points.size == 1) {
                        size.width / 2f
                    } else {
                        horizontalPadPx + (index.toFloat() / (points.size - 1).toFloat()) * usableW
                    }
                    val normY = if (maxBalanceMinor == minBalanceMinor) {
                        0.5f
                    } else {
                        (pt.balanceMinor - minBalanceMinor).toFloat() / span.toFloat()
                    }
                    val y = size.height - bottomPad - normY * usableH
                    Offset(x, y)
                }

                // 3 条水平参考网格线
                listOf(0.2f, 0.5f, 0.85f).forEach { frac ->
                    val gy = topPad + usableH * frac
                    drawLine(
                        color = gridLineColor,
                        start = Offset(horizontalPadPx, gy),
                        end = Offset(size.width - horizontalPadPx, gy),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f),
                    )
                }

                // 选中点纵向虚线参考
                val sel = coords[safeIndex]
                drawLine(
                    color = guideColor,
                    start = Offset(sel.x, 0f),
                    end = Offset(sel.x, size.height),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f),
                )

                // 左段面积渐变填充 + 实线（GPU 裁切从左到右展开）
                clipRect(right = size.width * revealProgress.value.coerceIn(0f, 1f)) {
                    if (safeIndex > 0) {
                        val baselineY = size.height - bottomPad + 4.dp.toPx()
                        val areaPath = Path().apply {
                            moveTo(coords[0].x, baselineY)
                            for (i in 0..safeIndex) {
                                lineTo(coords[i].x, coords[i].y)
                            }
                            lineTo(coords[safeIndex].x, baselineY)
                            close()
                        }
                        drawPath(
                            path = areaPath,
                            brush = Brush.verticalGradient(
                                colors = listOf(areaTopColor, Color.Transparent),
                                startY = topPad,
                                endY = baselineY,
                            ),
                        )
                        val leftPath = Path().apply {
                            moveTo(coords[0].x, coords[0].y)
                            for (i in 1..safeIndex) {
                                lineTo(coords[i].x, coords[i].y)
                            }
                        }
                        drawPath(
                            path = leftPath,
                            color = lineColor,
                            style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }

                    // 右段浅色续线
                    if (safeIndex < coords.lastIndex) {
                        val rightPath = Path().apply {
                            moveTo(coords[safeIndex].x, coords[safeIndex].y)
                            for (i in (safeIndex + 1)..coords.lastIndex) {
                                lineTo(coords[i].x, coords[i].y)
                            }
                        }
                        drawPath(
                            path = rightPath,
                            color = trackLineColor,
                            style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }
                }

                // 选中节点圆点与光环
                drawCircle(color = haloColor, radius = 9.dp.toPx(), center = sel)
                drawCircle(color = lineColor, radius = 4.5.dp.toPx(), center = sel)
                drawCircle(color = dotCenterColor, radius = 2.dp.toPx(), center = sel)
            }
        }

        Spacer(Modifier.height(4.dp))

        // X 轴均匀抽样日期（最多 5 个 MM-DD）
        val axisLabels = remember(points) { sampleAxisDates(points) }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            axisLabels.forEach { label ->
                Text(
                    text = label,
                    style = typography.micro,
                    color = colors.textMuted,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun InsightMiniPieGraphic(
    primaryColor: Color,
    secondaryColor: Color,
    tertiaryColor: Color,
    trackColor: Color,
) {
    Canvas(modifier = Modifier.size(40.dp)) {
        val stroke = 0f
        val d = size.minDimension - stroke
        val arcSize = Size(d, d)
        drawArc(
            color = trackColor,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = true,
            size = arcSize,
        )
        drawArc(
            color = primaryColor,
            startAngle = -90f,
            sweepAngle = 165f,
            useCenter = true,
            size = arcSize,
        )
        drawArc(
            color = secondaryColor,
            startAngle = 85f,
            sweepAngle = 95f,
            useCenter = true,
            size = arcSize,
        )
        drawArc(
            color = tertiaryColor,
            startAngle = 190f,
            sweepAngle = 65f,
            useCenter = true,
            size = arcSize,
        )
    }
}

@Composable
private fun TradeAnalysisCard(
    report: AssetReport,
    isCalendarMode: Boolean,
    onToggleMode: (Boolean) -> Unit,
    onShowInfo: () -> Unit,
    onSelectCalendarMonth: (String) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    val radius = YuliangTheme.radius

    val cal = report.calendarMonth
    var selectedCalDay by remember(cal.yearMonth) { mutableStateOf<AssetCalendarDay?>(null) }

    val pnlColor = when {
        report.periodPnlMinor > 0L -> colors.statusSafe
        report.periodPnlMinor < 0L -> colors.statusDanger
        else -> colors.textPrimary
    }

    YuliangCard(
        shape = RoundedCornerShape(radius.cardLarge),
        emphasized = true,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("收支分析", style = typography.cardTitle, color = colors.textPrimary)
                IconButton(
                    onClick = onShowInfo,
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = "收支分析说明",
                        tint = colors.textMuted,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            // 柱状图 / 日历热力图双图标切换槽
            Surface(
                shape = RoundedCornerShape(radius.sm),
                color = colors.surfaceVariant,
                border = BorderStroke(1.dp, colors.outlineSubtle),
            ) {
                Row(modifier = Modifier.padding(2.dp)) {
                    ModeIconChip(
                        selected = !isCalendarMode,
                        icon = Icons.Rounded.BarChart,
                        contentDescription = "每日结余柱状图",
                        onClick = { onToggleMode(false) },
                    )
                    ModeIconChip(
                        selected = isCalendarMode,
                        icon = Icons.Rounded.CalendarMonth,
                        contentDescription = "月历收支热力图",
                        onClick = { onToggleMode(true) },
                    )
                }
            }
        }

        Spacer(Modifier.height(spacing.xs))
        Text(
            text = "${report.spanDays} 天收支结余  ${report.periodPnlTxCount} 笔",
            style = typography.caption,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = Money.formatYuan(report.periodPnlMinor, withSymbol = true, showPlus = true),
            style = typography.amountLarge,
            color = pnlColor,
        )

        Spacer(Modifier.height(spacing.md))

        AnimatedContent(
            targetState = isCalendarMode,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
            label = "asset_trade_view_mode",
        ) { calendarView ->
            if (calendarView) {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    CalendarHeatmapSection(
                        calendar = cal,
                        selectedDay = selectedCalDay,
                        onPrevMonth = {
                            val ym = runCatching { YearMonth.parse(cal.yearMonth).minusMonths(1) }.getOrNull()
                            if (ym != null && ym.year >= 1900) {
                                selectedCalDay = null
                                onSelectCalendarMonth(ym.toString())
                            }
                        },
                        onNextMonth = {
                            val ym = runCatching { YearMonth.parse(cal.yearMonth).plusMonths(1) }.getOrNull()
                            if (ym != null && ym.year <= 9999) {
                                selectedCalDay = null
                                onSelectCalendarMonth(ym.toString())
                            }
                        },
                        onSelectDay = { clicked ->
                            selectedCalDay = if (selectedCalDay?.date == clicked.date) null else clicked
                        },
                    )
                }
            } else {
                DailyPnlBarChart(points = report.dailyPoints)
            }
        }
    }
}

@Composable
private fun ModeIconChip(
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val colors = YuliangTheme.colors
    val bg by animateColorAsState(
        targetValue = if (selected) colors.surface else colors.surfaceVariant,
        animationSpec = tween(160),
        label = "trade_mode_bg",
    )
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (selected) colors.textPrimary else colors.textMuted,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun CalendarHeatmapSection(
    calendar: AssetCalendarMonth,
    selectedDay: AssetCalendarDay?,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectDay: (AssetCalendarDay) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    val radius = YuliangTheme.radius

    // 月份翻页栏
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onPrevMonth, modifier = Modifier.size(32.dp)) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                contentDescription = "上个月",
                tint = colors.textSecondary,
            )
        }
        Spacer(Modifier.width(spacing.sm))
        Text(
            text = calendar.yearMonth,
            style = typography.cardTitle,
            color = colors.textPrimary,
        )
        Spacer(Modifier.width(spacing.sm))
        IconButton(onClick = onNextMonth, modifier = Modifier.size(32.dp)) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = "下个月",
                tint = colors.textSecondary,
            )
        }
    }

    // 星期表头（日 ~ 六）
    val weekHeaders = listOf("日", "一", "二", "三", "四", "五", "六")
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        weekHeaders.forEach { h ->
            Text(
                text = h,
                style = typography.micro,
                color = colors.textMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
        }
    }

    // 日历网格（按周切分 7 列）
    val paddedCells: List<AssetCalendarDay?> = buildList {
        repeat(calendar.firstDayOfWeekSundayZero.coerceIn(0, 6)) { add(null) }
        addAll(calendar.days)
        val remainder = size % 7
        if (remainder != 0) {
            repeat(7 - remainder) { add(null) }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        paddedCells.chunked(7).forEach { week ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                week.forEach { day ->
                    if (day == null) {
                        Spacer(modifier = Modifier.weight(1f).height(46.dp))
                    } else {
                        val isSelected = selectedDay?.date == day.date
                        val cellBg = when {
                            day.netPnlMinor > 0L -> colors.statusSafeSoft
                            day.netPnlMinor < 0L -> colors.statusDangerSoft
                            else -> colors.surfaceVariant
                        }
                        val cellTextColor = when {
                            day.netPnlMinor > 0L -> colors.statusSafe
                            day.netPnlMinor < 0L -> colors.statusDanger
                            else -> colors.textMuted
                        }
                        val borderColor = when {
                            isSelected -> colors.primaryAction
                            day.netPnlMinor > 0L -> colors.statusSafeBorder
                            day.netPnlMinor < 0L -> colors.statusDangerBorder
                            else -> Color.Transparent
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .clip(RoundedCornerShape(radius.sm))
                                .background(cellBg)
                                .then(
                                    if (borderColor != Color.Transparent) {
                                        Modifier.border(
                                            width = if (isSelected) 1.5.dp else 0.75.dp,
                                            color = borderColor,
                                            shape = RoundedCornerShape(radius.sm),
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                                .clickable { onSelectDay(day) }
                                .padding(horizontal = 2.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = day.dayOfMonth.toString(),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.textPrimary,
                                maxLines = 1,
                            )
                            Text(
                                text = formatCompactPnl(day.netPnlMinor),
                                fontSize = 9.sp,
                                color = cellTextColor,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Clip,
                            )
                        }
                    }
                }
            }
        }
    }

    // 选中日详情条
    if (selectedDay != null) {
        Surface(
            shape = RoundedCornerShape(radius.sm),
            color = colors.surfaceVariant,
            border = BorderStroke(1.dp, colors.outlineSubtle),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${selectedDay.date}（${selectedDay.txCount} 笔）",
                        style = typography.label,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "当日结余 ${Money.formatYuan(selectedDay.netPnlMinor, withSymbol = true, showPlus = true)}",
                        style = typography.label,
                        color = when {
                            selectedDay.netPnlMinor > 0L -> colors.statusSafe
                            selectedDay.netPnlMinor < 0L -> colors.statusDanger
                            else -> colors.textSecondary
                        },
                    )
                }
                val parts = listOfNotNull(
                    selectedDay.incomeMinor.takeIf { it > 0L }?.let { "收入 ${Money.formatYuan(it, withSymbol = true)}" },
                    selectedDay.expenseMinor.takeIf { it > 0L }?.let { "支出 ${Money.formatYuan(it, withSymbol = true)}" },
                    selectedDay.adjustmentMinor.takeIf { it != 0L }?.let {
                        "余额校正 ${Money.formatYuan(it, withSymbol = true, showPlus = true)}"
                    },
                )
                Text(
                    text = if (parts.isEmpty()) "当日无记账收支或余额校正" else parts.joinToString(" · "),
                    style = typography.caption,
                    color = colors.textSecondary,
                )
            }
        }
    }

    // 月度小结行
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "本月净结余 ${Money.formatYuan(calendar.monthNetPnlMinor, withSymbol = true, showPlus = true)}",
            style = typography.caption,
            color = colors.textSecondary,
        )
        Text(
            text = "净入 ${calendar.positiveDays} 天 · 净出 ${calendar.negativeDays} 天",
            style = typography.caption,
            color = colors.textMuted,
        )
    }
}

@Composable
private fun DailyPnlBarChart(points: List<AssetDailyPoint>) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    if (points.isEmpty()) return

    var selectedIndex by remember(points.size, points.firstOrNull()?.date, points.lastOrNull()?.date) {
        mutableIntStateOf(points.lastIndex)
    }
    val safeIndex = selectedIndex.coerceIn(0, points.lastIndex)
    val selected = points[safeIndex]

    val maxAbs = remember(points) {
        points.maxOfOrNull { abs(it.dailyPnlMinor) }?.coerceAtLeast(1L) ?: 1L
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${selected.date}（${selected.txCount} 笔）",
                style = typography.caption,
                color = colors.textSecondary,
            )
            Text(
                text = Money.formatYuan(selected.dailyPnlMinor, withSymbol = true, showPlus = true),
                style = typography.label,
                color = when {
                    selected.dailyPnlMinor > 0L -> colors.statusSafe
                    selected.dailyPnlMinor < 0L -> colors.statusDanger
                    else -> colors.textPrimary
                },
            )
        }

        val posColor = colors.statusSafe
        val negColor = colors.statusDanger
        val dimPosColor = colors.statusSafe.copy(alpha = 0.45f)
        val dimNegColor = colors.statusDanger.copy(alpha = 0.45f)
        val zeroLineColor = colors.outlineSubtle

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(136.dp)
                .pointerInput(points.size) {
                    fun pick(x: Float) {
                        val slot = (size.width / points.size.coerceAtLeast(1).toFloat()).coerceAtLeast(1f)
                        selectedIndex = (x / slot).toInt().coerceIn(0, points.lastIndex)
                    }
                    detectTapGestures { offset -> pick(offset.x) }
                }
                .pointerInput(points.size) {
                    fun pick(x: Float) {
                        val slot = (size.width / points.size.coerceAtLeast(1).toFloat()).coerceAtLeast(1f)
                        selectedIndex = (x / slot).toInt().coerceIn(0, points.lastIndex)
                    }
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        pick(change.position.x)
                    }
                },
        ) {
            val midY = size.height / 2f
            drawLine(
                color = zeroLineColor,
                start = Offset(0f, midY),
                end = Offset(size.width, midY),
                strokeWidth = 1.dp.toPx(),
            )
            val slotW = size.width / points.size.coerceAtLeast(1).toFloat()
            val barW = (slotW * 0.6f).coerceIn(2.dp.toPx(), 16.dp.toPx())
            val maxBarH = (midY - 8.dp.toPx()).coerceAtLeast(4f)

            points.forEachIndexed { idx, pt ->
                val v = pt.dailyPnlMinor
                if (v == 0L) return@forEachIndexed
                val h = ((abs(v).toFloat() / maxAbs.toFloat()) * maxBarH).coerceAtLeast(3.dp.toPx())
                val left = idx * slotW + (slotW - barW) / 2f
                val isSelected = idx == safeIndex
                val c = if (v > 0L) {
                    if (isSelected) posColor else dimPosColor
                } else {
                    if (isSelected) negColor else dimNegColor
                }
                val top = if (v > 0L) midY - h else midY
                drawRoundRect(
                    color = c,
                    topLeft = Offset(left, top),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                )
            }
        }

        val axisLabels = remember(points) { sampleAxisDates(points) }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            axisLabels.forEach { label ->
                Text(label, style = typography.micro, color = colors.textMuted)
            }
        }
    }
}

@Composable
private fun AccountBreakdownCard(
    scope: AssetScope,
    items: List<AssetAccountItem>,
    onSelectAccount: (String) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    val radius = YuliangTheme.radius

    val visibleItems = remember(items) {
        items.filter { it.archivedAt == null || it.balanceMinor != 0L }
    }

    YuliangCard(
        shape = RoundedCornerShape(radius.cardLarge),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("账户资产分布", style = typography.cardTitle, color = colors.textPrimary)
            Text("点击筛选", style = typography.caption, color = colors.textMuted)
        }
        Spacer(Modifier.height(spacing.xs))

        if (visibleItems.isEmpty()) {
            Text("暂无账户数据", style = typography.bodySecondary, color = colors.textSecondary)
        } else {
            visibleItems.forEachIndexed { idx, acc ->
                val selected = (scope as? AssetScope.SingleAccount)?.accountId == acc.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(radius.sm))
                        .background(if (selected) colors.statusSafeSoft else Color.Transparent)
                        .clickable { onSelectAccount(acc.id) }
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = acc.name,
                                    style = typography.body,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                MicroTag(
                                    text = accountTypeName(acc.type),
                                    containerColor = colors.surfaceVariant,
                                    contentColor = colors.textSecondary,
                                )
                                if (acc.archivedAt != null) {
                                    MicroTag(
                                        text = "已归档",
                                        containerColor = colors.surfaceVariant,
                                        contentColor = colors.textMuted,
                                    )
                                }
                            }
                            if (acc.periodChangeMinor != 0L) {
                                Text(
                                    text = "区间变动 ${Money.formatYuan(acc.periodChangeMinor, withSymbol = true, showPlus = true)}",
                                    style = typography.micro,
                                    color = if (acc.periodChangeMinor > 0L) colors.statusSafe else colors.statusDanger,
                                )
                            }
                        }
                    }
                    Text(
                        text = Money.formatYuan(acc.balanceMinor, withSymbol = true),
                        style = typography.amountSmall,
                        color = colors.textPrimary,
                    )
                }
                if (idx < visibleItems.lastIndex) {
                    YuliangHairlineDivider()
                }
            }
        }
    }
}

@Composable
private fun AssetScopeBottomSheetContent(
    currentScope: AssetScope,
    accounts: List<AssetAccountItem>,
    onPickScope: (AssetScope) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing

    val totalBalance = remember(accounts) { accounts.sumOf { it.balanceMinor } }

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.screenHorizontal),
        contentPadding = PaddingValues(bottom = spacing.xl),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item {
            Text(
                text = "选择资产视角",
                style = typography.sectionTitle,
                color = colors.textPrimary,
                modifier = Modifier.padding(bottom = spacing.sm),
            )
        }

        item {
            ScopeOptionRow(
                title = "全部资产",
                subtitle = "汇总全部本地账户（内部互转净值为 0）",
                balanceMinor = totalBalance,
                selected = currentScope is AssetScope.All,
                onClick = { onPickScope(AssetScope.All) },
            )
            YuliangHairlineDivider()
        }

        item {
            Text(
                text = "按账户类型",
                style = typography.caption,
                color = colors.textMuted,
                modifier = Modifier.padding(top = spacing.sm, bottom = 4.dp),
            )
        }

        AccountType.entries.forEach { type ->
            val typeAccounts = accounts.filter { it.type == type }
            if (typeAccounts.isNotEmpty()) {
                item {
                    val sum = typeAccounts.sumOf { it.balanceMinor }
                    ScopeOptionRow(
                        title = "${accountTypeName(type)}类资产",
                        subtitle = "${typeAccounts.size} 个账户",
                        balanceMinor = sum,
                        selected = (currentScope as? AssetScope.ByType)?.type == type,
                        onClick = { onPickScope(AssetScope.ByType(type)) },
                    )
                }
            }
        }

        item {
            YuliangHairlineDivider()
            Text(
                text = "按单一账户",
                style = typography.caption,
                color = colors.textMuted,
                modifier = Modifier.padding(top = spacing.sm, bottom = 4.dp),
            )
        }

        accounts.forEach { acc ->
            item {
                ScopeOptionRow(
                    title = acc.name,
                    subtitle = if (acc.archivedAt != null) "${accountTypeName(acc.type)} · 已归档" else accountTypeName(acc.type),
                    balanceMinor = acc.balanceMinor,
                    selected = (currentScope as? AssetScope.SingleAccount)?.accountId == acc.id,
                    onClick = { onPickScope(AssetScope.SingleAccount(acc.id)) },
                )
            }
        }
    }
}

@Composable
private fun ScopeOptionRow(
    title: String,
    subtitle: String,
    balanceMinor: Long,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val radius = YuliangTheme.radius

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(radius.sm))
            .background(if (selected) colors.statusSafeSoft else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(title, style = typography.body, color = colors.textPrimary)
            Text(subtitle, style = typography.micro, color = colors.textSecondary)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = Money.formatYuan(balanceMinor, withSymbol = true),
                style = typography.label,
                color = colors.textPrimary,
            )
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "已选中",
                    tint = colors.statusSafe,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun CustomDateRangeDialog(
    initialStartIso: String,
    initialEndIso: String,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    var startText by remember { mutableStateOf(initialStartIso) }
    var endText by remember { mutableStateOf(initialEndIso) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自定义时间范围") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("请输入 YYYY-MM-DD 格式日期（最多 366 天）：", style = typography.caption, color = colors.textSecondary)
                OutlinedTextField(
                    value = startText,
                    onValueChange = { startText = it.trim(); errorMsg = null },
                    label = { Text("开始日期") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = endText,
                    onValueChange = { endText = it.trim(); errorMsg = null },
                    label = { Text("结束日期") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (errorMsg != null) {
                    Text(errorMsg!!, style = typography.caption, color = colors.statusDanger)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!LedgerDate.isValid(startText) || !LedgerDate.isValid(endText)) {
                        errorMsg = "请填写有效日期，如 2026-11-01"
                        return@TextButton
                    }
                    onConfirm(startText, endText)
                },
            ) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

private fun sampleAxisDates(points: List<AssetDailyPoint>): List<String> {
    if (points.isEmpty()) return emptyList()
    if (points.size <= 5) return points.map { it.date.substring(5) }
    val indices = (0..4).map { step ->
        ((step.toFloat() / 4f) * (points.lastIndex.toFloat())).roundToInt().coerceIn(0, points.lastIndex)
    }.distinct()
    return indices.map { points[it].date.substring(5) }
}

private fun formatCompactPnl(minor: Long): String {
    if (minor == 0L) return "0.00"
    val absVal = abs(minor)
    val sign = if (minor > 0L) "+" else "-"
    return if (absVal >= 1_000_000L) {
        val wan = absVal / 1_000_000.0
        String.format(Locale.CHINA, "%s%.1f万", sign, wan)
    } else {
        Money.formatYuan(minor, withSymbol = false, showPlus = true)
    }
}

private fun scopeDisplayLabel(
    scope: AssetScope,
    accounts: List<AssetAccountItem>,
): String = when (scope) {
    AssetScope.All -> "全部资产"
    is AssetScope.ByType -> "${accountTypeName(scope.type)}类资产"
    is AssetScope.SingleAccount -> accounts.firstOrNull { it.id == scope.accountId }?.name ?: "单账户资产"
}

private fun accountTypeName(type: AccountType): String = when (type) {
    AccountType.CASH -> "现金"
    AccountType.BANK -> "银行卡"
    AccountType.WALLET -> "电子钱包"
    AccountType.SAVINGS -> "储蓄/投资"
    AccountType.FOREIGN_CARD -> "境外卡"
}

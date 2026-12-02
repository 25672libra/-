package app.yuliang.android.ui.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuliang.android.ui.StatsUiState
import app.yuliang.android.ui.YuliangUiState
import app.yuliang.android.ui.components.CategoryIconRegistry
import app.yuliang.android.ui.components.MicroTag
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangCard
import app.yuliang.android.ui.components.YuliangHairlineDivider
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.GoalStatus
import app.yuliang.core.money.Money
import app.yuliang.core.stats.CategoryStat
import app.yuliang.core.stats.MonthTrendPoint
import java.time.YearMonth
import java.util.Locale

/**
 * 统计分析页面（T16）：
 * - 按自然月或自定义会计周期展示实际收支（个人实际支出口径：扣除退款与 AA 代付；转账/校正/开户/预留/计划不入收支）
 * - 分类金额 + 占比可视化条，支持点击任意分类下钻到账本页对应筛选明细
 * - 近 6 个月收支趋势、账户分布（含负余额与已归档账户）及目标进度
 */
@Composable
fun StatsScreen(
    uiState: YuliangUiState,
    statsState: StatsUiState,
    onSelectMonth: (String) -> Unit,
    onSetUseAccountingCycle: (Boolean) -> Unit,
    onDrillDownCategory: (month: String, startIso: String, endIso: String, kind: CategoryKind, categoryId: String) -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenPlanningGoals: () -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    val radius = YuliangTheme.radius

    val selectedYm = remember(statsState.selectedMonth) {
        runCatching { YearMonth.parse(statsState.selectedMonth) }.getOrElse { YearMonth.now() }
    }
    var selectedCategoryTab by remember { mutableStateOf(CategoryKind.EXPENSE) }
    val report = statsState.report

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
        contentPadding = PaddingValues(
            start = spacing.screenHorizontal,
            end = spacing.screenHorizontal,
            top = spacing.xs,
            bottom = spacing.xl,
        ),
        verticalArrangement = Arrangement.spacedBy(spacing.sectionGap),
    ) {
        // 1. 月份与口径控制栏
        item {
            YuliangCard(contentPadding = PaddingValues(horizontal = spacing.sm, vertical = spacing.xs)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { onSelectMonth(selectedYm.minusMonths(1).toString()) }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                                contentDescription = "上月",
                                tint = colors.textSecondary,
                            )
                        }
                        Text(
                            text = "${selectedYm.year}年${selectedYm.monthValue}月",
                            style = typography.sectionTitle,
                            color = colors.textPrimary,
                        )
                        IconButton(onClick = { onSelectMonth(selectedYm.plusMonths(1).toString()) }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = "下月",
                                tint = colors.textSecondary,
                            )
                        }
                    }

                    if (uiState.settings.accountingCycleStartDay != 1) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            YuliangCapsule(
                                text = "自然月",
                                containerColor = if (!statsState.useAccountingCycle) colors.primaryAction else colors.surfaceVariant,
                                contentColor = if (!statsState.useAccountingCycle) colors.onPrimaryAction else colors.textPrimary,
                                onClick = { onSetUseAccountingCycle(false) },
                            )
                            YuliangCapsule(
                                text = "自定义账期",
                                containerColor = if (statsState.useAccountingCycle) colors.primaryAction else colors.surfaceVariant,
                                contentColor = if (statsState.useAccountingCycle) colors.onPrimaryAction else colors.textPrimary,
                                onClick = { onSetUseAccountingCycle(true) },
                            )
                        }
                    } else if (report != null) {
                        Text(
                            text = "${report.startIso.substring(5)} ~ ${report.endIso.substring(5)}",
                            style = typography.numericCaption,
                            color = colors.textSecondary,
                        )
                    }
                }
                if (uiState.settings.accountingCycleStartDay != 1 && report != null) {
                    Text(
                        text = "统计区间：${report.startIso} ~ ${report.endIso}",
                        style = typography.numericCaption,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(horizontal = spacing.sm, vertical = 4.dp),
                    )
                }
            }
        }

        if (report == null) {
            item {
                YuliangCard {
                    Text("正在聚合统计数据…", style = typography.bodySecondary, color = colors.textSecondary)
                }
            }
            return@LazyColumn
        }

        // 2. 实际收支总览卡
        item {
            YuliangCard {
                Text("实际收支汇总", style = typography.cardTitle, color = colors.textPrimary)
                Spacer(Modifier.height(spacing.sm))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    StatsSummaryTile(
                        label = "个人实际支出",
                        amountText = Money.formatYuan(report.expenseMinor, withSymbol = true),
                        valueColor = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    StatsSummaryTile(
                        label = "实际收入",
                        amountText = Money.formatYuan(report.incomeMinor, withSymbol = true),
                        valueColor = colors.income,
                        modifier = Modifier.weight(1f),
                    )
                    StatsSummaryTile(
                        label = "当期净结余",
                        amountText = Money.formatYuan(report.netMinor, withSymbol = true, showPlus = true),
                        valueColor = if (report.netMinor >= 0L) colors.statusSafe else colors.statusDanger,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(spacing.xs))
                Text(
                    text = "按个人实际支出口径（已扣退款与 AA 代付），账户间转账、余额校正、开户初值与专款预留不入收支。",
                    style = typography.caption,
                    color = colors.textSecondary,
                )
            }
        }

        // 3. 分类花了多少钱 / 收了多少钱（占比 + 下钻账本）
        item {
            val activeStats = if (selectedCategoryTab == CategoryKind.EXPENSE) {
                report.expenseCategories
            } else {
                report.incomeCategories
            }
            val totalForTab = if (selectedCategoryTab == CategoryKind.EXPENSE) report.expenseMinor else report.incomeMinor
            val palette = listOf(
                colors.statusSafe,
                colors.statusInfo,
                colors.statusWarn,
                colors.statusDanger,
                colors.textSecondary,
            )
            val categoriesById = remember(uiState.categories) { uiState.categories.associateBy { it.id } }

            YuliangCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (selectedCategoryTab == CategoryKind.EXPENSE) "支出分类分布" else "收入分类分布",
                        style = typography.cardTitle,
                        color = colors.textPrimary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        YuliangCapsule(
                            text = "支出",
                            containerColor = if (selectedCategoryTab == CategoryKind.EXPENSE) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (selectedCategoryTab == CategoryKind.EXPENSE) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { selectedCategoryTab = CategoryKind.EXPENSE },
                        )
                        YuliangCapsule(
                            text = "收入",
                            containerColor = if (selectedCategoryTab == CategoryKind.INCOME) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (selectedCategoryTab == CategoryKind.INCOME) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { selectedCategoryTab = CategoryKind.INCOME },
                        )
                    }
                }

                Spacer(Modifier.height(spacing.sm))
                CategoryStackedBar(
                    stats = activeStats,
                    totalMinor = totalForTab,
                    palette = palette,
                    emptyTrackColor = colors.surfaceVariant,
                )

                Spacer(Modifier.height(spacing.xs))
                Text(
                    text = "点击任意分类可下钻查看对应账本流水明细",
                    style = typography.caption,
                    color = colors.textMuted,
                )

                Spacer(Modifier.height(spacing.sm))
                if (activeStats.isEmpty()) {
                    Text("暂无可用分类", style = typography.bodySecondary, color = colors.textSecondary)
                } else {
                    activeStats.forEachIndexed { idx, stat ->
                        val cat = categoriesById[stat.id]
                        val barColor = palette[idx % palette.size]
                        val pctText = String.format(Locale.US, "%.1f%%", stat.ratio * 100.0)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(radius.sm))
                                .clickable {
                                    onDrillDownCategory(
                                        report.month,
                                        report.startIso,
                                        report.endIso,
                                        stat.kind,
                                        stat.id,
                                    )
                                }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(colors.surfaceVariant),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = CategoryIconRegistry.resolve(cat?.iconKey.orEmpty(), stat.name),
                                        contentDescription = null,
                                        tint = barColor,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                                Spacer(Modifier.width(spacing.xs))
                                Text(
                                    text = stat.name,
                                    style = typography.body,
                                    color = colors.textPrimary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = pctText,
                                    style = typography.numericCaption,
                                    color = colors.textSecondary,
                                )
                                Spacer(Modifier.width(spacing.sm))
                                Text(
                                    text = Money.formatYuan(stat.amountMinor, withSymbol = true),
                                    style = typography.amountSmall,
                                    color = colors.textPrimary,
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(CircleShape)
                                    .background(colors.surfaceVariant),
                            ) {
                                val fraction = stat.ratio.toFloat().coerceIn(0f, 1f)
                                if (fraction > 0f) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(fraction)
                                            .fillMaxHeight()
                                            .clip(CircleShape)
                                            .background(barColor),
                                    )
                                }
                            }
                        }
                        if (idx < activeStats.lastIndex) {
                            YuliangHairlineDivider()
                        }
                    }
                }
            }
        }

        // 4. 近 6 个月收支趋势
        item {
            YuliangCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("近 6 期收支趋势", style = typography.cardTitle, color = colors.textPrimary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MicroTag("收入", colors.statusSafeSoft, colors.statusSafe)
                        MicroTag("支出", colors.statusDangerSoft, colors.statusDanger)
                    }
                }
                Spacer(Modifier.height(spacing.sm))
                SixMonthTrendChart(
                    trend = report.trend,
                    incomeColor = colors.statusSafe,
                    expenseColor = colors.statusDanger,
                    trackColor = colors.outlineSubtle,
                )
                Spacer(Modifier.height(spacing.sm))
                report.trend.forEachIndexed { idx, point ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(point.month, style = typography.numericCaption, color = colors.textSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                            Text(
                                text = "收 ${Money.formatYuan(point.incomeMinor, withSymbol = true)}",
                                style = typography.numericCaption,
                                color = colors.income,
                            )
                            Text(
                                text = "支 ${Money.formatYuan(point.expenseMinor, withSymbol = true)}",
                                style = typography.numericCaption,
                                color = colors.textPrimary,
                            )
                            Text(
                                text = "净 ${Money.formatYuan(point.netMinor, withSymbol = true, showPlus = true)}",
                                style = typography.numericCaption,
                                color = if (point.netMinor >= 0L) colors.statusSafe else colors.statusDanger,
                            )
                        }
                    }
                    if (idx < report.trend.lastIndex) YuliangHairlineDivider()
                }
            }
        }

        // 5. 账户分布（含负余额与已归档账户）
        item {
            YuliangCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("账户余额分布（含负余额与归档）", style = typography.cardTitle, color = colors.textPrimary)
                    Text(
                        text = "管理账户",
                        style = typography.label,
                        color = colors.statusInfo,
                        modifier = Modifier.clickable(onClick = onOpenAccounts),
                    )
                }
                Spacer(Modifier.height(spacing.sm))
                if (report.accounts.isEmpty()) {
                    Text("暂无账户", style = typography.bodySecondary, color = colors.textSecondary)
                } else {
                    report.accounts.forEachIndexed { idx, acc ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = acc.name,
                                    style = typography.body,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                MicroTag(
                                    text = when (acc.type) {
                                        AccountType.CASH -> "现金"
                                        AccountType.BANK -> "银行卡"
                                        AccountType.WALLET -> "电子钱包"
                                        AccountType.SAVINGS -> "储蓄"
                                        AccountType.FOREIGN_CARD -> "境外卡"
                                    },
                                    containerColor = colors.surfaceVariant,
                                    contentColor = colors.textSecondary,
                                )
                                if (acc.archivedAt != null) {
                                    MicroTag("已归档", colors.statusWarnSoft, colors.statusWarn)
                                }
                            }
                            Text(
                                text = Money.formatYuan(acc.balanceMinor, withSymbol = true),
                                style = typography.amountSmall,
                                color = if (acc.balanceMinor < 0L) colors.statusDanger else colors.textPrimary,
                            )
                        }
                        if (idx < report.accounts.lastIndex) YuliangHairlineDivider()
                    }
                }
            }
        }

        // 6. 储蓄目标进度
        item {
            YuliangCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("目标专款进度", style = typography.cardTitle, color = colors.textPrimary)
                    Text(
                        text = "管理目标",
                        style = typography.label,
                        color = colors.statusInfo,
                        modifier = Modifier.clickable(onClick = onOpenPlanningGoals),
                    )
                }
                Spacer(Modifier.height(spacing.sm))
                if (report.goals.isEmpty()) {
                    Text(
                        text = "尚未设定储蓄目标，可在「计划与专款」中添加目标与目标专款。",
                        style = typography.bodySecondary,
                        color = colors.textSecondary,
                    )
                } else {
                    report.goals.forEachIndexed { idx, g ->
                        val statusTag = when (g.status) {
                            GoalStatus.ACTIVE -> Triple("进行中", colors.statusSafeSoft, colors.statusSafe)
                            GoalStatus.COMPLETED -> Triple("已完成", colors.statusInfoSoft, colors.statusInfo)
                            GoalStatus.ABANDONED -> Triple("已放弃", colors.surfaceVariant, colors.textMuted)
                        }
                        val pctText = String.format(Locale.US, "%.0f%%", (g.progressRatio * 100.0).coerceAtMost(999.0))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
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
                                    Text(
                                        text = g.name,
                                        style = typography.body,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    MicroTag(statusTag.first, statusTag.second, statusTag.third)
                                }
                                Text(pctText, style = typography.amountSmall, color = colors.statusSafe)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "已预留 ${Money.formatYuan(g.reservedMinor, withSymbol = true)} / 目标 ${Money.formatYuan(g.targetAmountMinor, withSymbol = true)}",
                                    style = typography.numericCaption,
                                    color = colors.textSecondary,
                                )
                                Text(
                                    text = "累计支出 ${Money.formatYuan(g.spentMinor, withSymbol = true)}",
                                    style = typography.numericCaption,
                                    color = colors.textMuted,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(CircleShape)
                                    .background(colors.surfaceVariant),
                            ) {
                                val fraction = g.progressRatio.toFloat().coerceIn(0f, 1f)
                                if (fraction > 0f) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(fraction)
                                            .fillMaxHeight()
                                            .clip(CircleShape)
                                            .background(colors.statusSafe),
                                    )
                                }
                            }
                            if (g.status == GoalStatus.ACTIVE && g.savingsAdvice.dailyMinor != null && g.savingsAdvice.gapMinor > 0L) {
                                Text(
                                    text = "距截止日 ${g.deadline} 还差 ${Money.formatYuan(g.savingsAdvice.gapMinor, withSymbol = true)}（建议每日存 ${Money.formatYuan(g.savingsAdvice.dailyMinor!!, withSymbol = true)}）",
                                    style = typography.caption,
                                    color = colors.statusInfo,
                                )
                            }
                        }
                        if (idx < report.goals.lastIndex) YuliangHairlineDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun StatsSummaryTile(
    label: String,
    amountText: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val radius = YuliangTheme.radius
    Surface(
        shape = RoundedCornerShape(radius.sm),
        color = colors.surfaceVariant,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = typography.micro,
                color = colors.textSecondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = amountText,
                style = typography.amountSmall,
                color = valueColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CategoryStackedBar(
    stats: List<CategoryStat>,
    totalMinor: Long,
    palette: List<Color>,
    emptyTrackColor: Color,
) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(CircleShape),
    ) {
        drawRect(color = emptyTrackColor)
        if (totalMinor <= 0L) return@Canvas
        var startX = 0f
        stats.forEachIndexed { idx, stat ->
            if (stat.amountMinor <= 0L) return@forEachIndexed
            val w = (stat.amountMinor.toFloat() / totalMinor.toFloat()) * size.width
            drawRect(
                color = palette[idx % palette.size],
                topLeft = Offset(startX, 0f),
                size = Size(w, size.height),
            )
            startX += w
        }
    }
}

@Composable
private fun SixMonthTrendChart(
    trend: List<MonthTrendPoint>,
    incomeColor: Color,
    expenseColor: Color,
    trackColor: Color,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val maxVal = trend.maxOfOrNull { maxOf(it.incomeMinor, it.expenseMinor) }?.coerceAtLeast(1L) ?: 1L

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp),
        ) {
            val baselineY = size.height - 4.dp.toPx()
            drawLine(
                color = trackColor,
                start = Offset(0f, baselineY),
                end = Offset(size.width, baselineY),
                strokeWidth = 1.dp.toPx(),
            )
            if (trend.isEmpty()) return@Canvas
            val groupWidth = size.width / trend.size.toFloat()
            val barWidth = (groupWidth * 0.28f).coerceAtMost(18.dp.toPx())
            val gap = 4.dp.toPx()
            val usableHeight = baselineY - 6.dp.toPx()

            trend.forEachIndexed { idx, point ->
                val centerX = groupWidth * idx + groupWidth / 2f
                val incH = (point.incomeMinor.toFloat() / maxVal.toFloat()) * usableHeight
                val expH = (point.expenseMinor.toFloat() / maxVal.toFloat()) * usableHeight
                if (incH > 0f) {
                    drawRoundRect(
                        color = incomeColor,
                        topLeft = Offset(centerX - barWidth - gap / 2f, baselineY - incH),
                        size = Size(barWidth, incH),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    )
                }
                if (expH > 0f) {
                    drawRoundRect(
                        color = expenseColor,
                        topLeft = Offset(centerX + gap / 2f, baselineY - expH),
                        size = Size(barWidth, expH),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround,
        ) {
            trend.forEach { point ->
                Text(
                    text = point.month.substring(5) + "月",
                    style = typography.micro,
                    color = colors.textMuted,
                    maxLines = 1,
                )
            }
        }
    }
}

package app.yuliang.android.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuliang.android.data.db.entity.OccurrenceEntity
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.android.data.prefs.ThemeSkin
import app.yuliang.android.ui.YuliangUiState
import app.yuliang.android.ui.components.BudgetPaceRingCard
import app.yuliang.android.ui.components.CategoryIconRegistry
import app.yuliang.android.ui.components.CirnoNineBadge
import app.yuliang.android.ui.components.MicroTag
import app.yuliang.android.ui.components.TransactionRowItem
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangCard
import app.yuliang.android.ui.components.YuliangEmptyState
import app.yuliang.android.ui.components.YuliangHairlineDivider
import app.yuliang.android.ui.components.YuliangSectionHeader
import app.yuliang.android.ui.components.yuliangCardEntrance
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.model.PlanKind
import app.yuliang.core.money.Money
import java.time.format.TextStyle
import java.util.Locale

/**
 * 余量首页：
 * - 顶栏去掉重复绿色头像图标，左上方账期胶囊单行显示
 * - 集成双环预算节奏卡、真实总余额与「承诺后自由余量 / 已预留 / 待付账单」拆解、近期未结清计划提醒
 * - 底部内容预留 88.dp 防止 FAB 遮挡
 */
@Composable
fun HomeScreen(
    state: YuliangUiState,
    pendingOccurrences: List<OccurrenceEntity> = emptyList(),
    unresolvedCaptureCount: Int = 0,
    onOpenPendingCapture: () -> Unit = {},
    onOpenLedger: () -> Unit,
    onOpenLedgerSearch: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenBudgetSettings: () -> Unit,
    onOpenForecastSection: (sectionIndex: Int) -> Unit = {},
    onEditTransaction: (TransactionEntity) -> Unit,
    onQuickAdd: () -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    val radius = YuliangTheme.radius

    val period = state.currentPeriod
    val todayDate = LedgerDate.parse(state.todayIso)
    val daysRemaining = period.daysRemainingInclusive(todayDate)
    val periodLabel = "${period.startIso.substring(5).replace('-', '/')} - ${period.endIso.substring(5).replace('-', '/')} · 距期末 $daysRemaining 天"

    val weekDayLabel = todayDate.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.SIMPLIFIED_CHINESE)
    val elapsedPct = ((period.daysElapsedInclusive(todayDate).toFloat() / period.totalDays.coerceAtLeast(1)) * 100f).toInt()
    val dateSubtitle = "${todayDate.monthValue}月${todayDate.dayOfMonth.toString().padStart(2, '0')}日 $weekDayLabel · 周期已过 $elapsedPct%"

    val categoriesById = remember(state.categories) { state.categories.associateBy { it.id } }
    val accountsById = remember(state.accounts) { state.accounts.associateBy { it.id } }
    val horizon14Iso = remember(state.todayIso) { LedgerDate.addDays(state.todayIso, 14L) }
    val upcomingOccurrences = remember(pendingOccurrences, horizon14Iso) {
        pendingOccurrences
            .filter { it.dueDate <= horizon14Iso }
            .sortedWith(compareBy<OccurrenceEntity> { it.dueDate }.thenBy { it.sequence })
            .take(4)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        // 顶栏（去掉重复头像，右侧仅保留搜索快捷入口跳转账本搜索）
        val showCirnoTopBadge = state.appearance.cirnoEggUnlocked &&
            (state.appearance.themeSkin == ThemeSkin.CIRNO || state.appearance.cirnoCompanionEnabled || todayDate.dayOfMonth == 9)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.screenHorizontal, vertical = spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f),
            ) {
                YuliangCapsule(
                    text = periodLabel,
                    leadingIcon = Icons.Rounded.CalendarToday,
                    containerColor = colors.surface,
                    contentColor = colors.textPrimary,
                    borderColor = colors.outlineSubtle,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (showCirnoTopBadge) {
                    CirnoNineBadge()
                }
            }
            Spacer(Modifier.width(spacing.xs))
            IconButton(
                onClick = onOpenLedgerSearch,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = "搜索账本流水",
                    tint = colors.textSecondary,
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = spacing.screenHorizontal,
                end = spacing.screenHorizontal,
                top = spacing.xxs,
                bottom = spacing.listBottomPaddingForFab,
            ),
            verticalArrangement = Arrangement.spacedBy(spacing.sectionGap),
        ) {
            item {
                Text(
                    text = dateSubtitle,
                    style = typography.bodySecondary,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (unresolvedCaptureCount > 0) {
                item {
                    YuliangCard(
                        containerColor = colors.statusWarnSoft,
                        borderColor = colors.statusWarnBorder,
                        contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.sm),
                        onClick = onOpenPendingCapture,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                                modifier = Modifier.weight(1f),
                            ) {
                                MicroTag(
                                    text = "待确认 ($unresolvedCaptureCount)",
                                    containerColor = colors.statusWarn,
                                    contentColor = colors.onPrimaryAction,
                                )
                                Text(
                                    text = "有自动捕获账单待核对入账",
                                    style = typography.bodySecondary,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = "前往待确认账单",
                                tint = colors.statusWarn,
                            )
                        }
                    }
                }
            }

            // 双同心环预算节奏卡
            item {
                BudgetPaceRingCard(
                    pace = state.budgetPace,
                    onConfigureBudget = onOpenBudgetSettings,
                    showCirnoCompanion = state.appearance.cirnoCompanionEnabled,
                    modifier = Modifier.yuliangCardEntrance(0),
                )
            }

            // 真实总余额主卡
            item {
                YuliangCard(
                    modifier = Modifier.yuliangCardEntrance(1),
                    onClick = onOpenAccounts,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("真实总余额", style = typography.cardTitle, color = colors.textPrimary)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "${state.accounts.count { it.archivedAt == null }} 个账户",
                                style = typography.caption,
                                color = colors.textSecondary,
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = colors.textMuted,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    Spacer(Modifier.height(spacing.xs))
                    Text(
                        text = Money.formatYuan(state.totalBalanceMinor, withSymbol = true),
                        style = typography.amountHero,
                        color = if (state.totalBalanceMinor < 0L) colors.statusDanger else colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(spacing.xxs))
                    Text(
                        text = "包含全部现金类账户，账户间转账不改变总额。",
                        style = typography.caption,
                        color = colors.textSecondary,
                    )

                    Spacer(Modifier.height(spacing.md))
                    YuliangHairlineDivider()
                    Spacer(Modifier.height(spacing.md))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        MetricTile(
                            label = "本周期支出",
                            amountText = Money.formatYuan(state.currentPeriodExpenseMinor, withSymbol = true),
                            modifier = Modifier.weight(1f),
                        )
                        MetricTile(
                            label = "本周期收入",
                            amountText = Money.formatYuan(state.currentPeriodIncomeMinor, withSymbol = true),
                            modifier = Modifier.weight(1f),
                        )
                        MetricTile(
                            label = "个人消费",
                            amountText = Money.formatYuan(state.currentPeriodPersonalExpenseMinor, withSymbol = true),
                            modifier = Modifier.weight(1f),
                            onClick = { onOpenForecastSection(2) },
                        )
                    }
                }
            }

            // 承诺后自由余量 & 专款/待付拆解卡
            state.commitments30?.let { comm ->
                item {
                    YuliangCard(
                        modifier = Modifier.yuliangCardEntrance(2),
                        emphasized = true,
                        onClick = { onOpenForecastSection(0) },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("30天承诺后余量", style = typography.cardTitle, color = colors.textPrimary)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "30/90天推演",
                                    style = typography.caption,
                                    color = colors.statusInfo,
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = colors.statusInfo,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }

                        Spacer(Modifier.height(spacing.xs))
                        Text(
                            text = Money.formatYuan(comm.availableAfterCommitmentsMinor, withSymbol = true),
                            style = typography.amountLarge,
                            color = if (comm.availableAfterCommitmentsMinor < 0L) colors.statusDanger else colors.statusSafe,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(spacing.xxs))
                        Text(
                            text = "已扣除全部专款预留与未被专款覆盖的 30 天待付账单。",
                            style = typography.caption,
                            color = colors.textSecondary,
                        )

                        if (comm.availableAfterCommitmentsMinor < 0L) {
                            Spacer(Modifier.height(spacing.xs))
                            Surface(
                                shape = RoundedCornerShape(radius.sm),
                                color = colors.statusDangerSoft,
                                border = androidx.compose.foundation.BorderStroke(spacing.hairline, colors.statusDangerBorder),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "存在资金缺口：未覆盖账单 ${Money.formatYuan(comm.uncoveredBillsMinor, withSymbol = true)}，建议进入预测页检查现金水位。",
                                    style = typography.caption,
                                    color = colors.statusDanger,
                                    modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.xs),
                                )
                            }
                        }

                        Spacer(Modifier.height(spacing.md))
                        YuliangHairlineDivider()
                        Spacer(Modifier.height(spacing.md))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        ) {
                            MetricTile(
                                label = "已预留专款",
                                amountText = Money.formatYuan(state.totalReservedMinor, withSymbol = true),
                                modifier = Modifier.weight(1f),
                                onClick = { onOpenForecastSection(1) },
                            )
                            MetricTile(
                                label = "30天待付账单",
                                amountText = Money.formatYuan(comm.billsMinor, withSymbol = true),
                                modifier = Modifier.weight(1f),
                                onClick = { onOpenForecastSection(1) },
                            )
                            MetricTile(
                                label = "30天预计收入",
                                amountText = Money.formatYuan(comm.incomeMinor, withSymbol = true),
                                modifier = Modifier.weight(1f),
                                onClick = { onOpenForecastSection(0) },
                            )
                        }
                    }
                }
            }

            // 近期未结清计划提醒（已逾期及未来 14 天到期）
            if (upcomingOccurrences.isNotEmpty() || state.pendingOccurrenceCount > 0) {
                item {
                    YuliangSectionHeader(
                        title = "待处理计划（共 ${state.pendingOccurrenceCount} 笔）",
                        actionLabel = "管理计划",
                        onAction = { onOpenForecastSection(1) },
                    )
                }

                item {
                    YuliangCard(
                        contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.xs),
                    ) {
                        if (upcomingOccurrences.isEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenForecastSection(1) }
                                    .padding(vertical = spacing.sm),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "近 14 天内无到期计划，共 ${state.pendingOccurrenceCount} 笔远期计划待确认",
                                    style = typography.caption,
                                    color = colors.textSecondary,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        } else {
                            upcomingOccurrences.forEachIndexed { idx, occ ->
                                val cat = categoriesById[occ.categoryId]
                                val accName = occ.accountId?.let { accountsById[it]?.name } ?: "待分配账户"
                                val isOverdue = occ.dueDate < state.todayIso
                                val isDueToday = occ.dueDate == state.todayIso
                                val dateTag = occ.dueDate.substring(5).replace('-', '/')
                                val (statusText, statusBg, statusFg) = when {
                                    isOverdue -> Triple("已逾期 · $dateTag", colors.statusDangerSoft, colors.statusDanger)
                                    isDueToday -> Triple("今天到期", colors.statusWarnSoft, colors.statusWarn)
                                    else -> Triple("$dateTag 到期", colors.statusInfoSoft, colors.statusInfo)
                                }
                                val isIncome = occ.kind == PlanKind.INCOME
                                val amountPrefix = if (isIncome) "+" else "-"
                                val amountColor = if (isIncome) colors.income else colors.expense

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(radius.sm))
                                        .clickable { onOpenForecastSection(1) }
                                        .padding(vertical = 10.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(androidx.compose.foundation.shape.CircleShape)
                                            .background(if (isIncome) colors.statusSafeSoft else colors.surfaceVariant),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = CategoryIconRegistry.resolve(cat?.iconKey.orEmpty(), cat?.name ?: occ.nameSnapshot),
                                            contentDescription = null,
                                            tint = if (isIncome) colors.statusSafe else colors.textPrimary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                text = occ.nameSnapshot,
                                                style = typography.body,
                                                color = colors.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            MicroTag(statusText, statusBg, statusFg)
                                        }
                                        Text(
                                            text = "${cat?.name ?: "计划"} · $accName",
                                            style = typography.caption,
                                            color = colors.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Text(
                                        text = "$amountPrefix${Money.formatYuan(occ.expectedAmountMinor, withSymbol = true)}",
                                        style = typography.amountSmall,
                                        color = amountColor,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                                if (idx < upcomingOccurrences.lastIndex) {
                                    YuliangHairlineDivider()
                                }
                            }
                        }
                    }
                }
            }

            // 今日支出卡片列表
            item {
                YuliangSectionHeader(
                    title = "今日记录（${state.todayTransactions.size}笔）",
                    actionLabel = "查看全部",
                    onAction = onOpenLedger,
                )
            }

            item {
                YuliangCard(
                    contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.xs),
                ) {
                    if (state.todayTransactions.isEmpty()) {
                        YuliangEmptyState(
                            icon = Icons.AutoMirrored.Rounded.ReceiptLong,
                            title = "今天还没有流水",
                            subtitle = "保持记账节奏，随时掌握本日剩余预算",
                            actionLabel = "记一笔",
                            onAction = onQuickAdd,
                        )
                    } else {
                        state.todayTransactions.forEachIndexed { index, tx ->
                            val cat = tx.categoryId?.let(categoriesById::get)
                            val acc = accountsById[tx.accountId]
                            val toAcc = tx.toAccountId?.let(accountsById::get)
                            TransactionRowItem(
                                transaction = tx,
                                categoryName = cat?.name ?: "未分类",
                                categoryIconKey = cat?.iconKey.orEmpty(),
                                accountName = acc?.name.orEmpty(),
                                toAccountName = toAcc?.name,
                                timeZone = state.settings.timeZone,
                                onClick = { onEditTransaction(tx) },
                            )
                            if (index < state.todayTransactions.lastIndex) {
                                YuliangHairlineDivider()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    amountText: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val radius = YuliangTheme.radius
    Surface(
        shape = RoundedCornerShape(radius.sm),
        color = colors.surfaceVariant,
        border = BorderStroke(YuliangTheme.spacing.hairline, colors.outlineSubtle),
        modifier = modifier
            .clip(RoundedCornerShape(radius.sm))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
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
                color = colors.textPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

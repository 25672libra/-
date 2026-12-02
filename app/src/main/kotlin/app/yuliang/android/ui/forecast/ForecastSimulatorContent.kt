package app.yuliang.android.ui.forecast

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.yuliang.android.ui.ForecastUiState
import app.yuliang.android.ui.PlanningUiState
import app.yuliang.android.ui.YuliangUiState
import app.yuliang.android.ui.components.CirnoMood
import app.yuliang.android.ui.components.CirnoStickerAvatar
import app.yuliang.android.ui.components.MicroTag
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangCard
import app.yuliang.android.ui.components.YuliangHairlineDivider
import app.yuliang.android.ui.components.yuliangCardEntrance
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.forecast.BudgetImpact
import app.yuliang.core.forecast.ForecastEngine
import app.yuliang.core.forecast.ForecastEvent
import app.yuliang.core.forecast.ForecastEventKind
import app.yuliang.core.forecast.ForecastOptions
import app.yuliang.core.forecast.PurchaseSimulation
import app.yuliang.core.model.BudgetPeriod
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.GoalStatus
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.money.Money
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * 30/90 天现金流预测与买前模拟沙盒视图（对齐设计图 + 买前决策评语）。
 */
@Composable
fun ForecastSimulatorContent(
    uiState: YuliangUiState,
    planningState: PlanningUiState,
    forecastState: ForecastUiState,
    onUpdateOptions: (ForecastOptions) -> Unit,
    onSetPurchaseSimulation: (PurchaseSimulation) -> Unit,
    onClearPurchaseSimulation: () -> Unit,
    onConvertTodaySimulationToExpense: (
        categoryId: String,
        note: String,
        allowNegative: Boolean,
        operationId: String,
        draftOverride: PurchaseSimulation?,
        onDone: () -> Unit,
        onNeedNegativeConfirm: (String) -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
    onOpenPlanningTab: () -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    val radius = YuliangTheme.radius

    val activeAccounts = remember(uiState.accounts) { uiState.accounts.filter { it.archivedAt == null } }
    val expenseCategories = remember(uiState.categories) {
        uiState.categories.filter { it.kind == CategoryKind.EXPENSE && it.archivedAt == null }
    }
    val categoriesById = remember(uiState.categories) { uiState.categories.associateBy { it.id } }
    val accountsById = remember(uiState.accounts) { uiState.accounts.associateBy { it.id } }

    // 仅允许目标（ACTIVE）或自由专款容器，禁止 OCCURRENCE 账单专款
    val activeGoalsById = remember(planningState.goals) { planningState.goals.associateBy { it.id } }
    val eligibleReservations = remember(planningState.reservations, planningState.reservationBalances, activeGoalsById) {
        planningState.reservations.filter { res ->
            if (res.archivedAt != null) return@filter false
            val bal = planningState.reservationBalances.getOrDefault(res.id, 0L)
            if (bal <= 0L) return@filter false
            when (res.targetType) {
                ReservationTargetType.FREE -> true
                ReservationTargetType.GOAL -> activeGoalsById[res.targetId]?.status == GoalStatus.ACTIVE
                ReservationTargetType.OCCURRENCE -> false
            }
        }
    }

    var chartShowCash by rememberSaveable { mutableStateOf(false) }

    // 购买模拟表单本地状态（不以 purchaseDraft 为 key，避免实时输入时重置光标）
    var amountText by rememberSaveable {
        mutableStateOf(forecastState.purchaseDraft?.let { Money.formatYuan(it.amountMinor) }.orEmpty())
    }
    var dateText by rememberSaveable(forecastState.todayIso) {
        mutableStateOf(forecastState.purchaseDraft?.date ?: forecastState.todayIso)
    }
    var accountId by rememberSaveable {
        mutableStateOf(forecastState.purchaseDraft?.accountId ?: activeAccounts.firstOrNull()?.id.orEmpty())
    }
    LaunchedEffect(activeAccounts) {
        if (accountId.isBlank() || activeAccounts.none { it.id == accountId }) {
            accountId = activeAccounts.firstOrNull()?.id.orEmpty()
        }
    }
    var categoryId by rememberSaveable { mutableStateOf(forecastState.purchaseDraft?.categoryId) }
    var reservationId by rememberSaveable { mutableStateOf(forecastState.purchaseDraft?.reservationId) }
    var usedText by rememberSaveable {
        mutableStateOf(
            forecastState.purchaseDraft?.usedMinor?.takeIf { it > 0L }?.let { Money.formatYuan(it) }.orEmpty(),
        )
    }
    var formError by remember { mutableStateOf<String?>(null) }

    // 下拉菜单与辅助展开状态
    var showDateMenu by remember { mutableStateOf(false) }
    var showAccountMenu by remember { mutableStateOf(false) }
    var showCustomDateDialog by remember { mutableStateOf(false) }
    var customDateInput by remember { mutableStateOf(dateText) }
    var showAdvancedOptions by rememberSaveable { mutableStateOf(false) }
    var showHelpDialog by remember { mutableStateOf(false) }
    var showEventsExpanded by rememberSaveable { mutableStateOf(false) }

    // 买前决策自测与评语状态（对齐图三）
    var itemName by rememberSaveable { mutableStateOf("") }
    var necessity by rememberSaveable { mutableIntStateOf(3) }
    var frequency by rememberSaveable { mutableIntStateOf(3) }
    var hasSimilarAtHome by rememberSaveable { mutableStateOf(false) }
    var showEvalPanel by rememberSaveable { mutableStateOf(true) }

    // 转真实支出二次确认状态
    var showConvertDialog by remember { mutableStateOf(false) }
    var convertCategoryId by remember { mutableStateOf(expenseCategories.firstOrNull()?.id.orEmpty()) }
    var convertNote by remember { mutableStateOf("模拟购买转真实支出") }
    var convertNegativePrompt by remember { mutableStateOf<String?>(null) }
    var convertError by remember { mutableStateOf<String?>(null) }
    var convertOpId by remember { mutableStateOf(UUID.randomUUID().toString()) }

    val base = forecastState.baseline
    val sim = forecastState.simulated
    val activeResult = sim ?: base

    // 输入金额/日期/账户/专款变化时自动防抖触发沙盒模拟（与图一实时体验对齐）
    LaunchedEffect(
        amountText,
        dateText,
        accountId,
        categoryId,
        reservationId,
        usedText,
        forecastState.todayIso,
        base?.end,
    ) {
        val rawAmt = amountText.trim()
        if (rawAmt.isEmpty()) {
            formError = null
            if (forecastState.purchaseDraft != null) {
                onClearPurchaseSimulation()
            }
            return@LaunchedEffect
        }
        delay(180L)
        val amt = runCatching { Money.parseStrict(rawAmt) }.getOrNull()
        val endLimit = base?.end ?: LedgerDate.addDays(forecastState.todayIso, forecastState.options.days.toLong() - 1L)
        val d = dateText.trim()
        val resObj = reservationId?.let { id -> eligibleReservations.find { it.id == id } }
        val resAvail = resObj?.let { planningState.reservationBalances.getOrDefault(it.id, 0L) } ?: 0L
        val usedMinor = if (resObj == null) {
            0L
        } else if (usedText.trim().isEmpty()) {
            amt?.let { minOf(it, resAvail) } ?: 0L
        } else {
            runCatching { Money.parseStrict(usedText.trim()) }.getOrNull() ?: -1L
        }

        when {
            amt == null || amt <= 0L -> {
                if (rawAmt != "0" && rawAmt != "0." && rawAmt != ".") {
                    formError = "请输入大于 0 的购买金额"
                } else {
                    formError = null
                }
            }
            !LedgerDate.isValid(d) || d < forecastState.todayIso || d > endLimit -> {
                formError = "购买日期须在 ${forecastState.todayIso} 至 $endLimit 之间"
            }
            accountId.isBlank() -> {
                formError = "请先创建或选择支付账户"
            }
            usedMinor < 0L || usedMinor > amt || usedMinor > resAvail -> {
                formError = "专款使用额须在 0 至 ${Money.formatYuan(minOf(amt, resAvail), withSymbol = true)} 之间"
            }
            else -> {
                formError = null
                val nextDraft = PurchaseSimulation(
                    amountMinor = amt,
                    date = d,
                    accountId = accountId,
                    categoryId = categoryId,
                    reservationId = resObj?.id,
                    usedMinor = usedMinor,
                    goalId = if (resObj?.targetType == ReservationTargetType.GOAL) resObj.targetId else null,
                )
                if (forecastState.purchaseDraft != nextDraft) {
                    onSetPurchaseSimulation(nextDraft)
                }
            }
        }
    }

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
        // 1. 顶部标题 + 30天/90天紧凑分段胶囊（对齐图一）
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "现金流预测",
                        style = typography.pageTitle,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "基于已承诺支出与日常预算测算",
                        style = typography.caption,
                        color = colors.textSecondary,
                    )
                }
                Spacer(Modifier.width(spacing.sm))
                Surface(
                    shape = RoundedCornerShape(radius.pill),
                    color = colors.surfaceVariant,
                    border = BorderStroke(spacing.hairline, colors.outlineSubtle),
                ) {
                    Row(
                        modifier = Modifier.padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        listOf(30 to "30 天", 90 to "90 天").forEach { (days, label) ->
                            val selected = forecastState.options.days == days
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(radius.pill))
                                    .background(if (selected) colors.primaryAction else Color.Transparent)
                                    .clickable { onUpdateOptions(forecastState.options.copy(days = days)) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    style = typography.micro.copy(
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (selected) colors.onPrimaryAction else colors.textSecondary,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (activeResult == null || base == null) {
            item {
                YuliangCard {
                    Text("正在生成预测推演…", style = typography.bodySecondary, color = colors.textSecondary)
                }
            }
            return@LazyColumn
        }

        // 2. 整合现金流预测主卡（主 KPI + 预期收入浮标 + 平滑双曲线 + 底部假设切换，对齐图一）
        item {
            val baseLow = if (chartShowCash) base.lowCash else base.lowFree
            val startVal = if (chartShowCash) {
                base.initialCashMinor
            } else {
                base.initialCashMinor - base.initialReservedMinor
            }
            val endVal = base.days.lastOrNull()?.let { if (chartShowCash) it.cashMinor else it.freeMinor } ?: startVal
            val netFlowMinor = endVal - startVal
            val topIncomeEvent = remember(base.events) {
                base.events
                    .filter { it.kind == ForecastEventKind.INCOME }
                    .maxByOrNull { it.amountMinor }
            }

            YuliangCard(
                modifier = Modifier.yuliangCardEntrance(0),
                emphasized = true,
            ) {
                // 顶栏双 KPI：保守预测最低点 + 周期净流向
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (baseLow.amountMinor < 0L) colors.statusDanger else colors.statusSafe),
                            )
                            Text(
                                text = "保守预测最低点",
                                style = typography.caption,
                                color = colors.textSecondary,
                                maxLines = 1,
                            )
                            // 轻量口径切换（自由余量 / 账面现金）
                            Surface(
                                shape = RoundedCornerShape(radius.pill),
                                color = colors.surfaceVariant,
                                modifier = Modifier.clickable { chartShowCash = !chartShowCash },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = if (chartShowCash) "账面现金" else "自由余量",
                                        style = typography.micro,
                                        color = colors.textSecondary,
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.SwapHoriz,
                                        contentDescription = "切换口径",
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(12.dp),
                                    )
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = Money.formatYuan(baseLow.amountMinor, withSymbol = true),
                                style = typography.amountLarge.copy(
                                    fontSize = 26.sp,
                                    lineHeight = 32.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = if (baseLow.amountMinor < 0L) colors.statusDanger else colors.statusSafe,
                                maxLines = 1,
                                softWrap = false,
                            )
                            Text(
                                text = "(${formatMonthDayZh(baseLow.date)})",
                                style = typography.caption,
                                color = colors.textSecondary,
                                modifier = Modifier.padding(bottom = 3.dp),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }

                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "周期净流向",
                            style = typography.caption,
                            color = colors.textSecondary,
                            maxLines = 1,
                        )
                        Text(
                            text = Money.formatYuan(netFlowMinor, withSymbol = true, showPlus = true),
                            style = typography.amountMedium.copy(
                                fontSize = 18.sp,
                                lineHeight = 24.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = if (netFlowMinor >= 0L) colors.statusInfo else colors.statusDanger,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                // 预期入账高亮浮标（有预期收入事件时展示，对齐图一 +¥2,500 发薪）
                if (topIncomeEvent != null) {
                    Spacer(Modifier.height(spacing.xs))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(radius.pill),
                            color = colors.statusInfoSoft,
                            border = BorderStroke(spacing.hairline, colors.statusInfoBorder),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Savings,
                                    contentDescription = null,
                                    tint = colors.statusInfo,
                                    modifier = Modifier.size(13.dp),
                                )
                                Text(
                                    text = "${formatCompactYuan(topIncomeEvent.amountMinor, showPlus = true)} ${topIncomeEvent.name}",
                                    style = typography.micro.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.statusInfo,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.height(spacing.xs))
                }

                // 平滑双曲线图表
                ForecastDualCurveChart(
                    baseline = base,
                    simulated = sim,
                    showCash = chartShowCash,
                    topIncomeEvent = topIncomeEvent,
                    baselineColor = colors.statusSafe,
                    simColor = if (sim != null && (sim.hasFreeGap || sim.hasCashGap)) {
                        colors.statusDanger
                    } else {
                        colors.statusInfo
                    },
                    deficitFillColor = colors.statusDangerSoft,
                    zeroLineColor = colors.textMuted,
                    gridColor = colors.chartGrid,
                )

                Spacer(Modifier.height(spacing.sm))

                // 底部假设开关胶囊（对齐图一卡片内双胶囊）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    StatusDotTogglePill(
                        label = "计入预期收入",
                        active = forecastState.options.includeIncome,
                        activeColor = colors.statusSafe,
                        activeSoft = colors.statusSafeSoft,
                        activeBorder = colors.statusSafeBorder,
                        onClick = {
                            onUpdateOptions(forecastState.options.copy(includeIncome = !forecastState.options.includeIncome))
                        },
                    )
                    StatusDotTogglePill(
                        label = "计入每日预算假设",
                        active = forecastState.options.includeDailyBudget,
                        activeColor = colors.statusSafe,
                        activeSoft = colors.statusSafeSoft,
                        activeBorder = colors.statusSafeBorder,
                        onClick = {
                            onUpdateOptions(
                                forecastState.options.copy(includeDailyBudget = !forecastState.options.includeDailyBudget),
                            )
                        },
                    )
                }

                if (activeResult.overdueIncomeIds.isNotEmpty()) {
                    Spacer(Modifier.height(spacing.xs))
                    Surface(
                        shape = RoundedCornerShape(radius.sm),
                        color = colors.statusWarnSoft,
                        border = BorderStroke(spacing.hairline, colors.statusWarnBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenPlanningTab),
                    ) {
                        Text(
                            text = "有 ${activeResult.overdueIncomeIds.size} 笔逾期预计收入未计入现金流，点击前往「计划与专款」处理。",
                            style = typography.caption,
                            color = colors.statusWarn,
                            modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.xs),
                        )
                    }
                }

                if (activeResult.hasIncompleteAccountForecast) {
                    Spacer(Modifier.height(spacing.xs))
                    Surface(
                        shape = RoundedCornerShape(radius.sm),
                        color = colors.statusInfoSoft,
                        border = BorderStroke(spacing.hairline, colors.statusInfoBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "注意：含 ${activeResult.unassigned.size} 项未指定账户的「待分配」计划或每日预算假设，单账户预测不完整。",
                            style = typography.caption,
                            color = colors.statusInfo,
                            modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.xs),
                        )
                    }
                }
            }
        }

        // 3. 买前模拟 · 测算余量 + 买前决策评语主卡（对齐图一 + 图三）
        item {
            val activeDraft = forecastState.purchaseDraft
            val selectedAccountName = activeAccounts.find { it.id == accountId }?.name ?: "选账户"
            val selectedCategoryName = categoryId?.let { categoriesById[it]?.name }
            val selectedReservationName = reservationId?.let { id -> eligibleReservations.find { it.id == id }?.name }

            val firstGap = sim?.gaps?.firstOrNull()
            val gapAmount = firstGap?.let { gap ->
                listOfNotNull(
                    gap.cashMinor.takeIf { it < 0L },
                    gap.freeMinor.takeIf { it < 0L },
                    gap.accountMinor?.takeIf { it < 0L },
                ).minOrNull()?.let { abs(it) } ?: 0L
            } ?: 0L

            val nextIncomeAfterGap = remember(sim, firstGap) {
                if (sim == null || firstGap == null) {
                    null
                } else {
                    sim.events.firstOrNull { it.kind == ForecastEventKind.INCOME && it.date > firstGap.date }
                }
            }

            val parsedAmountMinor = remember(amountText, activeDraft) {
                activeDraft?.amountMinor ?: runCatching { Money.parseStrict(amountText.trim()) }.getOrNull()?.takeIf { it > 0L }
            }

            val evaluation = remember(
                itemName,
                parsedAmountMinor,
                necessity,
                frequency,
                hasSimilarAtHome,
                base,
                sim,
                gapAmount,
                nextIncomeAfterGap,
                uiState.appearance.cirnoCompanionEnabled,
            ) {
                val amt = parsedAmountMinor ?: return@remember null
                PurchaseDecisionEvaluator.evaluate(
                    PurchaseEvaluationInput(
                        itemName = itemName.trim(),
                        amountMinor = amt,
                        necessity = necessity,
                        frequency = frequency,
                        hasSimilarAtHome = hasSimilarAtHome,
                        currentFreeMinor = base.initialCashMinor - base.initialReservedMinor,
                        baselineLowFreeMinor = base.lowFree.amountMinor,
                        simulatedLowFreeMinor = sim?.lowFree?.amountMinor ?: (base.lowFree.amountMinor - amt),
                        gapAmountMinor = gapAmount,
                        nextIncomeHint = nextIncomeAfterGap?.let { "${formatMonthDaySlash(it.date)} ${it.name}" },
                        cirnoCompanionEnabled = uiState.appearance.cirnoCompanionEnabled,
                    ),
                )
            }

            YuliangCard(modifier = Modifier.yuliangCardEntrance(1)) {
                // 标题行
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(radius.xs))
                                .background(colors.statusSafeSoft),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Calculate,
                                contentDescription = null,
                                tint = colors.statusSafe,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Text(
                            text = "买前模拟 · 测算余量",
                            style = typography.sectionTitle,
                            color = colors.textPrimary,
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (amountText.isNotBlank() || activeDraft != null) {
                            Text(
                                text = "清空",
                                style = typography.label,
                                color = colors.statusDanger,
                                modifier = Modifier.clickable {
                                    amountText = ""
                                    usedText = ""
                                    reservationId = null
                                    categoryId = null
                                    formError = null
                                    onClearPurchaseSimulation()
                                },
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.HelpOutline,
                            contentDescription = "模拟口径说明",
                            tint = colors.textMuted,
                            modifier = Modifier
                                .size(20.dp)
                                .clickable { showHelpDialog = true },
                        )
                    }
                }

                Spacer(Modifier.height(spacing.sm))

                // 一体化金额输入条 + 内嵌日期/账户下拉胶囊（对齐图一，修复裁切）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(radius.md))
                        .background(colors.surfaceVariant)
                        .border(spacing.hairline, colors.outlineSubtle, RoundedCornerShape(radius.md))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "¥",
                            style = typography.amountMedium.copy(fontWeight = FontWeight.Bold),
                            color = colors.textPrimary,
                        )
                        Spacer(Modifier.width(4.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            if (amountText.isEmpty()) {
                                Text(
                                    text = "0.00",
                                    style = typography.amountLarge.copy(
                                        fontSize = 24.sp,
                                        lineHeight = 30.sp,
                                        fontWeight = FontWeight.Bold,
                                    ),
                                    color = colors.textMuted,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                            BasicTextField(
                                value = amountText,
                                onValueChange = { next ->
                                    if (next.length <= 12 && next.all { it.isDigit() || it == '.' }) {
                                        amountText = next
                                    }
                                },
                                textStyle = typography.amountLarge.copy(
                                    fontSize = 24.sp,
                                    lineHeight = 30.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary,
                                ),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                cursorBrush = SolidColor(colors.primaryAction),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    // 日期下拉胶囊
                    Box {
                        InlineSelectorPill(
                            text = formatDateChipLabel(dateText, forecastState.todayIso),
                            onClick = { showDateMenu = true },
                        )
                        DropdownMenu(
                            expanded = showDateMenu,
                            onDismissRequest = { showDateMenu = false },
                        ) {
                            listOf(0L to "今天", 3L to "+3天", 7L to "+7天", 15L to "+15天").forEach { (offset, label) ->
                                val targetDate = LedgerDate.addDays(forecastState.todayIso, offset)
                                if (targetDate <= base.end) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = "$label (${formatMonthDaySlash(targetDate)})",
                                                style = typography.bodySecondary,
                                            )
                                        },
                                        onClick = {
                                            dateText = targetDate
                                            showDateMenu = false
                                        },
                                    )
                                }
                            }
                            DropdownMenuItem(
                                text = { Text("自定义日期…", style = typography.bodySecondary, color = colors.statusInfo) },
                                onClick = {
                                    customDateInput = dateText
                                    showDateMenu = false
                                    showCustomDateDialog = true
                                },
                            )
                        }
                    }

                    // 账户下拉胶囊
                    Box {
                        InlineSelectorPill(
                            text = selectedAccountName,
                            onClick = { showAccountMenu = true },
                            maxTextWidth = 68.dp,
                        )
                        DropdownMenu(
                            expanded = showAccountMenu,
                            onDismissRequest = { showAccountMenu = false },
                        ) {
                            activeAccounts.forEach { acc ->
                                DropdownMenuItem(
                                    text = { Text(acc.name, style = typography.bodySecondary) },
                                    onClick = {
                                        accountId = acc.id
                                        showAccountMenu = false
                                    },
                                )
                            }
                        }
                    }
                }

                // 可折叠高级项：支出分类与动用专款（不破坏图一清爽视觉，同时保留全部高级功能）
                Spacer(Modifier.height(spacing.xs))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(radius.sm))
                        .clickable { showAdvancedOptions = !showAdvancedOptions }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val summary = buildList {
                        add("分类：${selectedCategoryName ?: "暂不指定"}")
                        if (eligibleReservations.isNotEmpty()) {
                            add("专款：${selectedReservationName ?: "不使用"}")
                        }
                    }.joinToString(" · ")
                    Text(
                        text = summary,
                        style = typography.caption,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (showAdvancedOptions) "收起选项" else "分类/专款",
                            style = typography.micro,
                            color = colors.textMuted,
                        )
                        Icon(
                            imageVector = if (showAdvancedOptions) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = colors.textMuted,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                AnimatedVisibility(visible = showAdvancedOptions) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp, bottom = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("支出分类（转真实支出时必选）", style = typography.micro, color = colors.textSecondary)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            YuliangCapsule(
                                text = "暂不指定",
                                containerColor = if (categoryId == null) colors.primaryAction else colors.surfaceVariant,
                                contentColor = if (categoryId == null) colors.onPrimaryAction else colors.textPrimary,
                                onClick = { categoryId = null },
                            )
                            expenseCategories.forEach { cat ->
                                val sel = categoryId == cat.id
                                YuliangCapsule(
                                    text = cat.name,
                                    containerColor = if (sel) colors.primaryAction else colors.surfaceVariant,
                                    contentColor = if (sel) colors.onPrimaryAction else colors.textPrimary,
                                    onClick = { categoryId = cat.id },
                                )
                            }
                        }

                        if (eligibleReservations.isNotEmpty()) {
                            Text("动用专款（仅限目标/自由专款）", style = typography.micro, color = colors.textSecondary)
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                YuliangCapsule(
                                    text = "不使用专款",
                                    containerColor = if (reservationId == null) colors.primaryAction else colors.surfaceVariant,
                                    contentColor = if (reservationId == null) colors.onPrimaryAction else colors.textPrimary,
                                    onClick = {
                                        reservationId = null
                                        usedText = ""
                                    },
                                )
                                eligibleReservations.forEach { res ->
                                    val bal = planningState.reservationBalances.getOrDefault(res.id, 0L)
                                    val sel = reservationId == res.id
                                    YuliangCapsule(
                                        text = "${res.name} (${Money.formatYuan(bal, withSymbol = true)})",
                                        containerColor = if (sel) colors.primaryAction else colors.surfaceVariant,
                                        contentColor = if (sel) colors.onPrimaryAction else colors.textPrimary,
                                        onClick = {
                                            reservationId = res.id
                                            val amt = runCatching { Money.parseStrict(amountText.trim()) }.getOrNull()
                                            if (amt != null && amt > 0L) {
                                                usedText = Money.formatYuan(minOf(amt, bal))
                                            }
                                        },
                                    )
                                }
                            }
                            if (reservationId != null) {
                                OutlinedTextField(
                                    value = usedText,
                                    onValueChange = { usedText = it },
                                    label = { Text("动用专款金额（元）") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }

                val shownError = formError ?: forecastState.simulationError
                if (shownError != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(shownError, style = typography.caption, color = colors.statusDanger)
                }

                // 模拟前后对比双卡 + 缺口建议横幅（对齐图一）
                if (sim != null) {
                    Spacer(Modifier.height(spacing.sm))
                    Surface(
                        shape = RoundedCornerShape(radius.md),
                        color = colors.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    // 左：模拟前最低余量
                                    Surface(
                                        shape = RoundedCornerShape(radius.sm),
                                        color = colors.surface,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            Text(
                                                text = "模拟前最低余量",
                                                style = typography.micro,
                                                color = colors.textSecondary,
                                                maxLines = 1,
                                            )
                                            Text(
                                                text = Money.formatYuan(base.lowFree.amountMinor, withSymbol = true),
                                                style = typography.amountMedium.copy(
                                                    fontSize = 19.sp,
                                                    lineHeight = 25.sp,
                                                    fontWeight = FontWeight.Bold,
                                                ),
                                                color = if (base.lowFree.amountMinor < 0L) colors.statusDanger else colors.statusSafe,
                                                maxLines = 1,
                                                softWrap = false,
                                            )
                                            Text(
                                                text = "${formatMonthDaySlash(base.lowFree.date)} ${if (base.lowFree.amountMinor >= 0L) "保持正向" else "已有缺口"}",
                                                style = typography.micro,
                                                color = colors.textSecondary,
                                                maxLines = 1,
                                            )
                                        }
                                    }

                                    // 右：模拟后最低余量
                                    val simNegative = sim.lowFree.amountMinor < 0L
                                    Surface(
                                        shape = RoundedCornerShape(radius.sm),
                                        color = colors.surface,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = "模拟后最低余量",
                                                    style = typography.micro,
                                                    color = colors.textSecondary,
                                                    maxLines = 1,
                                                )
                                                Box(
                                                    modifier = Modifier
                                                        .size(7.dp)
                                                        .clip(CircleShape)
                                                        .background(if (simNegative) colors.statusDanger else colors.statusSafe),
                                                )
                                            }
                                            Text(
                                                text = Money.formatYuan(sim.lowFree.amountMinor, withSymbol = true),
                                                style = typography.amountMedium.copy(
                                                    fontSize = 19.sp,
                                                    lineHeight = 25.sp,
                                                    fontWeight = FontWeight.Bold,
                                                ),
                                                color = if (simNegative) colors.statusDanger else colors.statusSafe,
                                                maxLines = 1,
                                                softWrap = false,
                                            )
                                            Text(
                                                text = if (simNegative) "击穿安全水位" else "${formatMonthDaySlash(sim.lowFree.date)} 仍在安全水位",
                                                style = typography.micro,
                                                color = if (simNegative) colors.statusDanger else colors.statusSafe,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }

                                // 中央圆形箭头徽章
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(colors.surfaceVariant)
                                        .border(2.dp, colors.surface, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                        contentDescription = null,
                                        tint = colors.textSecondary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }

                            // 缺口预警横幅 / 安全状态横幅
                            if (firstGap != null) {
                                val daysToGap = (ChronoUnit.DAYS.between(
                                    LedgerDate.parse(sim.start),
                                    LedgerDate.parse(firstGap.date),
                                ) + 1L).coerceAtLeast(1L)
                                val dailyCut = if (gapAmount > 0L) (gapAmount + daysToGap - 1L) / daysToGap else 0L
                                Surface(
                                    shape = RoundedCornerShape(radius.sm),
                                    color = colors.statusDangerSoft,
                                    border = BorderStroke(spacing.hairline, colors.statusDangerBorder),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.ErrorOutline,
                                            contentDescription = null,
                                            tint = colors.statusDanger,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = "${formatMonthDayZh(firstGap.date)} 将产生 ${Money.formatYuan(gapAmount, withSymbol = true)} 缺口",
                                                style = typography.label.copy(fontWeight = FontWeight.SemiBold),
                                                color = colors.statusDanger,
                                            )
                                            val advice = buildString {
                                                if (nextIncomeAfterGap != null) {
                                                    append("建议推迟至 ${formatMonthDaySlash(nextIncomeAfterGap.date)} ${nextIncomeAfterGap.name}后购买，或")
                                                } else {
                                                    append("建议")
                                                }
                                                append("未来 $daysToGap 天每日缩减支出 ${Money.formatYuan(dailyCut, withSymbol = true)}")
                                            }
                                            Text(
                                                text = advice,
                                                style = typography.caption,
                                                color = colors.textSecondary,
                                            )
                                        }
                                        if (uiState.appearance.cirnoCompanionEnabled) {
                                            CirnoStickerAvatar(
                                                mood = CirnoMood.FROZEN,
                                                size = 34.dp,
                                                borderColor = colors.statusDangerBorder,
                                            )
                                        }
                                    }
                                }
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(radius.sm),
                                    color = colors.statusSafeSoft,
                                    border = BorderStroke(spacing.hairline, colors.statusSafeBorder),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircleOutline,
                                            contentDescription = null,
                                            tint = colors.statusSafe,
                                            modifier = Modifier.size(17.dp),
                                        )
                                        Text(
                                            text = "推演期内不会出现现金缺口，最低自由余量维持在 ${Money.formatYuan(sim.lowFree.amountMinor, withSymbol = true)}",
                                            style = typography.caption,
                                            color = colors.statusSafe,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 4. 买之前 · 理性决策自测与评语区块（对齐图三）
                Spacer(Modifier.height(spacing.md))
                YuliangHairlineDivider()
                Spacer(Modifier.height(spacing.sm))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(radius.xs))
                        .clickable { showEvalPanel = !showEvalPanel }
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("买前自测与评语", style = typography.cardTitle, color = colors.textPrimary)
                        MicroTag(
                            text = "理性参考",
                            containerColor = colors.statusInfoSoft,
                            contentColor = colors.statusInfo,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (showEvalPanel) "收起" else "展开",
                            style = typography.micro,
                            color = colors.textMuted,
                        )
                        Icon(
                            imageVector = if (showEvalPanel) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = colors.textMuted,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                AnimatedVisibility(visible = showEvalPanel) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = spacing.xs),
                        verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    ) {
                        // 自测表单（对齐图三：想买什么 / 必要性 / 使用频率 / 家里已有类似物品）
                        Surface(
                            shape = RoundedCornerShape(radius.md),
                            color = colors.surfaceVariant,
                            border = BorderStroke(spacing.hairline, colors.outlineSubtle),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                // 想买什么
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("想买什么", style = typography.bodySecondary, color = colors.textSecondary)
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(start = 12.dp),
                                        contentAlignment = Alignment.CenterEnd,
                                    ) {
                                        if (itemName.isEmpty()) {
                                            Text(
                                                text = "如：手柄、耳机（选填）",
                                                style = typography.bodySecondary,
                                                color = colors.textMuted,
                                                maxLines = 1,
                                            )
                                        }
                                        BasicTextField(
                                            value = itemName,
                                            onValueChange = { if (it.length <= 24) itemName = it },
                                            textStyle = typography.bodySecondary.copy(
                                                color = colors.textPrimary,
                                                fontWeight = FontWeight.Medium,
                                                textAlign = TextAlign.End,
                                            ),
                                            singleLine = true,
                                            cursorBrush = SolidColor(colors.primaryAction),
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }

                                YuliangHairlineDivider()

                                // 必要性 1~5
                                Column {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text("必要性", style = typography.bodySecondary, color = colors.textSecondary)
                                        Text(
                                            text = "$necessity · ${necessityLabel(necessity)}",
                                            style = typography.numericCaption.copy(fontWeight = FontWeight.SemiBold),
                                            color = colors.statusSafe,
                                        )
                                    }
                                    Slider(
                                        value = necessity.toFloat(),
                                        onValueChange = { necessity = it.roundToInt().coerceIn(1, 5) },
                                        valueRange = 1f..5f,
                                        steps = 3,
                                        colors = SliderDefaults.colors(
                                            thumbColor = colors.statusSafe,
                                            activeTrackColor = colors.statusSafe,
                                            inactiveTrackColor = colors.outlineStrong,
                                        ),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }

                                // 使用频率 1~5
                                Column {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text("使用频率", style = typography.bodySecondary, color = colors.textSecondary)
                                        Text(
                                            text = "$frequency · ${frequencyLabel(frequency)}",
                                            style = typography.numericCaption.copy(fontWeight = FontWeight.SemiBold),
                                            color = colors.statusSafe,
                                        )
                                    }
                                    Slider(
                                        value = frequency.toFloat(),
                                        onValueChange = { frequency = it.roundToInt().coerceIn(1, 5) },
                                        valueRange = 1f..5f,
                                        steps = 3,
                                        colors = SliderDefaults.colors(
                                            thumbColor = colors.statusSafe,
                                            activeTrackColor = colors.statusSafe,
                                            inactiveTrackColor = colors.outlineStrong,
                                        ),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }

                                YuliangHairlineDivider()

                                // 家里已有类似物品
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { hasSimilarAtHome = !hasSimilarAtHome },
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("家里已有类似物品", style = typography.bodySecondary, color = colors.textSecondary)
                                    Checkbox(
                                        checked = hasSimilarAtHome,
                                        onCheckedChange = { hasSimilarAtHome = it },
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = colors.statusSafe,
                                            uncheckedColor = colors.outlineStrong,
                                            checkmarkColor = colors.onPrimaryAction,
                                        ),
                                    )
                                }
                            }
                        }

                        // 实时决策评语结果卡（对齐图三）
                        if (evaluation != null) {
                            PurchaseEvaluationCard(
                                itemName = itemName.trim(),
                                result = evaluation,
                                cirnoCompanionEnabled = uiState.appearance.cirnoCompanionEnabled,
                            )
                        } else {
                            Surface(
                                shape = RoundedCornerShape(radius.sm),
                                color = colors.surfaceVariant,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "在上方输入商品价格后，这里会结合你的真实余量、必要性和估算单次成本实时生成买前评语。",
                                    style = typography.caption,
                                    color = colors.textMuted,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }

                // 底部主操作按钮（对齐图一深色全宽按钮）
                Spacer(Modifier.height(spacing.md))
                if (activeDraft != null) {
                    if (activeDraft.date == forecastState.todayIso) {
                        val hasRisk = sim != null && (sim.hasFreeGap || sim.hasCashGap || sim.gaps.isNotEmpty())
                        Button(
                            onClick = {
                                convertCategoryId = activeDraft.categoryId ?: expenseCategories.firstOrNull()?.id.orEmpty()
                                convertNote = itemName.trim().ifBlank { "模拟购买转真实支出" }
                                convertNegativePrompt = null
                                convertError = null
                                convertOpId = UUID.randomUUID().toString()
                                showConvertDialog = true
                            },
                            shape = RoundedCornerShape(radius.md),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (hasRisk) colors.statusDanger else colors.primaryAction,
                                contentColor = colors.onPrimaryAction,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ShoppingBag,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (hasRisk) "确认购买并转为真实支出（存在缺口风险）" else "确认购买并转为真实支出",
                                style = typography.label.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Text(
                            text = "未来日期模拟（${activeDraft.date}）仅用于沙盒推演，仅当日模拟支持转为真实支出。",
                            style = typography.caption,
                            color = colors.textMuted,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    Button(
                        onClick = {},
                        enabled = false,
                        shape = RoundedCornerShape(radius.md),
                        colors = ButtonDefaults.buttonColors(
                            disabledContainerColor = colors.surfaceVariant,
                            disabledContentColor = colors.textMuted,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ShoppingBag,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "输入金额后可确认购买并转为真实支出",
                            style = typography.label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // 页尾本地沙盒提示（对齐图一）
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.VerifiedUser,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "智能模拟仅在本地沙盒运算，不影响实际账目",
                    style = typography.caption,
                    color = colors.textMuted,
                )
            }
        }

        // 4. 三栏预算对比卡（有预算时保留展示）
        if (forecastState.budgetImpacts.isNotEmpty()) {
            item {
                YuliangCard {
                    Text("预算影响对比（三栏同口径）", style = typography.cardTitle, color = colors.textPrimary)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "实际使用仅含真实支出；基准与购买后均与上方预测事件同源。",
                        style = typography.caption,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(spacing.sm))
                    forecastState.budgetImpacts.forEachIndexed { idx, impact ->
                        BudgetImpactRow(
                            impact = impact,
                            categoryName = impact.categoryId?.let { categoriesById[it]?.name },
                        )
                        if (idx < forecastState.budgetImpacts.lastIndex) {
                            Spacer(Modifier.height(spacing.xs))
                            YuliangHairlineDivider()
                            Spacer(Modifier.height(spacing.xs))
                        }
                    }
                }
            }
        }

        // 5. 窗口内共享预测事件（默认紧凑折叠，点击展开）
        item {
            YuliangCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showEventsExpanded = !showEventsExpanded },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "窗口内预测事件 (${activeResult.events.size} 项)",
                            style = typography.cardTitle,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "同日支出先于收入计，点击${if (showEventsExpanded) "收起" else "展开明细"}",
                            style = typography.caption,
                            color = colors.textMuted,
                        )
                    }
                    Icon(
                        imageVector = if (showEventsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = colors.textMuted,
                    )
                }

                AnimatedVisibility(visible = showEventsExpanded) {
                    Column(modifier = Modifier.padding(top = spacing.sm)) {
                        if (activeResult.events.isEmpty()) {
                            Text(
                                text = "未来 ${forecastState.options.days} 天内无待发生收支事件",
                                style = typography.bodySecondary,
                                color = colors.textSecondary,
                            )
                        } else {
                            activeResult.events.take(25).forEachIndexed { idx, ev ->
                                ForecastEventRow(
                                    event = ev,
                                    accountName = ev.accountId?.let { accountsById[it]?.name },
                                )
                                if (idx < minOf(activeResult.events.lastIndex, 24)) {
                                    YuliangHairlineDivider()
                                }
                            }
                            if (activeResult.events.size > 25) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "仅预览前 25 条（共 ${activeResult.events.size} 条）",
                                    style = typography.caption,
                                    color = colors.textMuted,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 自定义日期输入弹窗
    if (showCustomDateDialog && base != null) {
        AlertDialog(
            onDismissRequest = { showCustomDateDialog = false },
            title = { Text("自定义计划购买日期", style = typography.sectionTitle) },
            text = {
                OutlinedTextField(
                    value = customDateInput,
                    onValueChange = { customDateInput = it },
                    label = { Text("日期 (${forecastState.todayIso} ~ ${base.end})") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        dateText = customDateInput.trim()
                        showCustomDateDialog = false
                    },
                ) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showCustomDateDialog = false }) { Text("取消") }
            },
        )
    }

    // 模拟口径说明弹窗
    if (showHelpDialog) {
        AlertDialog(
            onDismissRequest = { showHelpDialog = false },
            title = { Text("预测与沙盒口径说明", style = typography.sectionTitle) },
            text = {
                Text(
                    text = "1. 曲线基于当前自由余量、待发生计划账单、预期收入与可选每日预算推演；同日支出按先于收入保守计算。\n2. 买前模拟与自测评语均只在本地内存中运算，不会修改真实账本。\n3. 仅当日模拟支持一键转为真实支出，且转入账前需二次确认支出分类。",
                    style = typography.bodySecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = { showHelpDialog = false }) { Text("知道了") }
            },
        )
    }

    // 当日模拟转真实支出确认弹窗（必须已选支出分类）
    if (showConvertDialog && forecastState.purchaseDraft != null) {
        val draft = forecastState.purchaseDraft
        AlertDialog(
            onDismissRequest = { showConvertDialog = false },
            title = { Text("确认转为真实支出？", style = typography.sectionTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "金额 ${Money.formatYuan(draft.amountMinor, withSymbol = true)} · 日期 ${draft.date} · 账户 ${accountsById[draft.accountId]?.name.orEmpty()}",
                        style = typography.bodySecondary,
                    )
                    if (draft.usedMinor > 0L) {
                        Text(
                            text = "同时扣减专款 ${Money.formatYuan(draft.usedMinor, withSymbol = true)}",
                            style = typography.caption,
                            color = colors.statusSafe,
                        )
                    }
                    Text("选择支出分类（必选）：", style = typography.label, color = colors.textSecondary)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        expenseCategories.forEach { cat ->
                            val sel = convertCategoryId == cat.id
                            YuliangCapsule(
                                text = cat.name,
                                containerColor = if (sel) colors.primaryAction else colors.surfaceVariant,
                                contentColor = if (sel) colors.onPrimaryAction else colors.textPrimary,
                                onClick = { convertCategoryId = cat.id },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = convertNote,
                        onValueChange = { convertNote = it },
                        label = { Text("备注") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (convertNegativePrompt != null) {
                        Text(convertNegativePrompt!!, style = typography.caption, color = colors.statusWarn)
                    }
                    if (convertError != null) {
                        Text(convertError!!, style = typography.caption, color = colors.statusDanger)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (convertCategoryId.isBlank()) {
                            convertError = "请选择支出分类后再记账"
                            return@TextButton
                        }
                        onConvertTodaySimulationToExpense(
                            convertCategoryId,
                            convertNote.trim(),
                            convertNegativePrompt != null,
                            convertOpId,
                            draft,
                            {
                                showConvertDialog = false
                                amountText = ""
                                itemName = ""
                                usedText = ""
                                reservationId = null
                                categoryId = null
                            },
                            { msg -> convertNegativePrompt = "$msg（再次点击确认以允许负余额）" },
                            { convertError = it },
                        )
                    },
                ) { Text(if (convertNegativePrompt != null) "仍要负余额入账" else "确认入账") }
            },
            dismissButton = { TextButton(onClick = { showConvertDialog = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun StatusDotTogglePill(
    label: String,
    active: Boolean,
    activeColor: Color,
    activeSoft: Color,
    activeBorder: Color,
    onClick: () -> Unit,
) {
    val colors = YuliangTheme.colors
    val radius = YuliangTheme.radius
    val typography = YuliangTheme.typography
    Surface(
        shape = RoundedCornerShape(radius.pill),
        color = if (active) activeSoft else colors.surfaceVariant,
        border = BorderStroke(
            YuliangTheme.spacing.hairline,
            if (active) activeBorder else colors.outlineSubtle,
        ),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (active) activeColor else colors.textMuted),
            )
            Text(
                text = label,
                style = typography.micro.copy(
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = if (active) activeColor else colors.textSecondary,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun InlineSelectorPill(
    text: String,
    onClick: () -> Unit,
    maxTextWidth: androidx.compose.ui.unit.Dp = 64.dp,
) {
    val colors = YuliangTheme.colors
    val radius = YuliangTheme.radius
    val typography = YuliangTheme.typography
    Surface(
        shape = RoundedCornerShape(radius.sm),
        color = colors.surface,
        border = BorderStroke(YuliangTheme.spacing.hairline, colors.outlineSubtle),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = text,
                style = typography.caption.copy(fontWeight = FontWeight.Medium),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = maxTextWidth),
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

/**
 * 买前理性决策评语卡（对齐图三层次 + 适配明暗与琪露诺双皮肤）。
 */
@Composable
private fun PurchaseEvaluationCard(
    itemName: String,
    result: PurchaseEvaluationResult,
    cirnoCompanionEnabled: Boolean,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val radius = YuliangTheme.radius

    val accentColor = when (result.level) {
        PurchaseVerdictLevel.DONT_BUY -> colors.statusDanger
        PurchaseVerdictLevel.WAIT -> colors.statusWarn
        PurchaseVerdictLevel.CONSIDER -> colors.statusInfo
        PurchaseVerdictLevel.BUY -> colors.statusSafe
    }
    val containerColor = when (result.level) {
        PurchaseVerdictLevel.DONT_BUY -> colors.statusDangerSoft
        PurchaseVerdictLevel.WAIT -> colors.statusWarnSoft
        PurchaseVerdictLevel.CONSIDER -> colors.statusInfoSoft
        PurchaseVerdictLevel.BUY -> colors.statusSafeSoft
    }
    val borderColor = when (result.level) {
        PurchaseVerdictLevel.DONT_BUY -> colors.statusDangerBorder
        PurchaseVerdictLevel.WAIT -> colors.statusWarnBorder
        PurchaseVerdictLevel.CONSIDER -> colors.statusInfoBorder
        PurchaseVerdictLevel.BUY -> colors.statusSafeBorder
    }

    val subtitle = buildString {
        if (itemName.isNotEmpty()) {
            append("$itemName · ")
        }
        append("评分 ${result.score} / 100 · ${result.tagline}")
    }

    Surface(
        shape = RoundedCornerShape(radius.md),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = result.title,
                    style = typography.pageTitle.copy(fontSize = 22.sp, lineHeight = 28.sp),
                    color = accentColor,
                )
                Surface(
                    shape = RoundedCornerShape(radius.pill),
                    color = accentColor.copy(alpha = 0.14f),
                ) {
                    Text(
                        text = "${result.score} / 100",
                        style = typography.numericCaption.copy(fontWeight = FontWeight.Bold),
                        color = accentColor,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    )
                }
            }

            Text(
                text = subtitle,
                style = typography.caption.copy(fontWeight = FontWeight.Medium),
                color = colors.textSecondary,
            )

            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                result.reasons.forEach { reason ->
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 7.dp)
                                .size(4.5.dp)
                                .clip(CircleShape)
                                .background(accentColor),
                        )
                        Text(
                            text = reason,
                            style = typography.bodySecondary,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            if (cirnoCompanionEnabled && result.cirnoComment != null) {
                val mood = when (result.level) {
                    PurchaseVerdictLevel.DONT_BUY -> CirnoMood.FROZEN
                    PurchaseVerdictLevel.WAIT, PurchaseVerdictLevel.CONSIDER -> CirnoMood.CALM
                    PurchaseVerdictLevel.BUY -> CirnoMood.STRONG
                }
                YuliangHairlineDivider()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CirnoStickerAvatar(
                        mood = mood,
                        size = 28.dp,
                        borderColor = borderColor,
                    )
                    Text(
                        text = result.cirnoComment,
                        style = typography.caption.copy(fontWeight = FontWeight.Medium),
                        color = accentColor,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

private fun formatDateChipLabel(dateIso: String, todayIso: String): String {
    if (dateIso == todayIso) return "今天"
    if (LedgerDate.isValid(dateIso) && LedgerDate.isValid(todayIso)) {
        val diff = ChronoUnit.DAYS.between(LedgerDate.parse(todayIso), LedgerDate.parse(dateIso))
        if (diff in listOf(3L, 7L, 15L)) return "+${diff}天"
    }
    return formatMonthDaySlash(dateIso)
}

private fun necessityLabel(v: Int): String = when (v) {
    1 -> "纯想要"
    2 -> "偏想要"
    3 -> "一般"
    4 -> "较刚需"
    else -> "硬刚需"
}

private fun frequencyLabel(v: Int): String = when (v) {
    1 -> "极少用"
    2 -> "偶尔用"
    3 -> "常使用"
    4 -> "高频用"
    else -> "天天用"
}

@Composable
private fun BudgetImpactRow(
    impact: BudgetImpact,
    categoryName: String?,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val title = buildString {
        append(if (impact.period == BudgetPeriod.MONTHLY) "月预算" else "日预算")
        append(" · ")
        append(categoryName ?: "全支出")
        append(" (${impact.monthOrDay})")
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = typography.label, color = colors.textPrimary)
            Text(
                text = "限额 ${Money.formatYuan(impact.limitMinor, withSymbol = true)}",
                style = typography.numericCaption,
                color = colors.textSecondary,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (impact.partial) {
                MicroTag(ForecastEngine.PARTIAL_MONTH_NOTE, colors.statusWarnSoft, colors.statusWarn)
            }
            Text(
                text = "覆盖 ${impact.coveredFrom.substring(5)}~${impact.coveredTo.substring(5)}",
                style = typography.micro,
                color = colors.textMuted,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ImpactCol("实际已用", impact.actualMinor, impact.actualRemainingMinor)
            ImpactCol("基准预计", impact.baselineMinor, impact.baselineRemainingMinor)
            ImpactCol("模拟预计", impact.simulatedMinor, impact.simulatedRemainingMinor, impact.differenceMinor)
        }
    }
}

@Composable
private fun ImpactCol(
    title: String,
    usedMinor: Long,
    remainingMinor: Long,
    diffMinor: Long? = null,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(title, style = typography.micro, color = colors.textMuted)
        Text(
            text = Money.formatYuan(usedMinor, withSymbol = true),
            style = typography.amountSmall,
            color = if (remainingMinor < 0L) colors.statusDanger else colors.textPrimary,
        )
        val remText = if (remainingMinor < 0L) {
            "超支 ${Money.formatYuan(-remainingMinor, withSymbol = true)}"
        } else {
            "余 ${Money.formatYuan(remainingMinor, withSymbol = true)}"
        }
        Text(
            text = remText,
            style = typography.micro,
            color = if (remainingMinor < 0L) colors.statusDanger else colors.textSecondary,
        )
        if (diffMinor != null && diffMinor != 0L) {
            Text(
                text = "影响 ${Money.formatYuan(diffMinor, withSymbol = true, showPlus = true)}",
                style = typography.micro,
                color = colors.statusWarn,
            )
        }
    }
}

@Composable
private fun ForecastEventRow(
    event: ForecastEvent,
    accountName: String?,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val isIncome = event.kind == ForecastEventKind.INCOME
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = event.name,
                    style = typography.body,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (event.originalDueDate != null && event.originalDueDate != event.date) {
                    MicroTag("原到期 ${event.originalDueDate!!.substring(5)}", colors.statusWarnSoft, colors.statusWarn)
                }
                if (event.accountId == null) {
                    MicroTag("待分配", colors.statusInfoSoft, colors.statusInfo)
                }
            }
            val desc = buildList {
                add(event.date)
                add(accountName ?: "未指定账户")
                if (event.usedMinor > 0L) add("抵扣专款 ${Money.formatYuan(event.usedMinor, withSymbol = true)}")
            }.joinToString(" · ")
            Text(desc, style = typography.numericCaption, color = colors.textSecondary)
        }
        Text(
            text = "${if (isIncome) "+" else "-"}${Money.formatYuan(event.amountMinor, withSymbol = true)}",
            style = typography.amountSmall,
            color = if (isIncome) colors.income else colors.expense,
        )
    }
}

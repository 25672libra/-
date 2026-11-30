package app.yuliang.android.ui.forecast

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuliang.android.ui.ForecastUiState
import app.yuliang.android.ui.PlanningUiState
import app.yuliang.android.ui.YuliangUiState
import app.yuliang.android.ui.components.CirnoMood
import app.yuliang.android.ui.components.CirnoStickerAvatar
import app.yuliang.android.ui.components.MicroTag
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangCard
import app.yuliang.android.ui.components.YuliangDecelerateEasing
import app.yuliang.android.ui.components.YuliangHairlineDivider
import app.yuliang.android.ui.components.YuliangPrimaryButton
import app.yuliang.android.ui.components.yuliangCardEntrance
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.forecast.BudgetImpact
import app.yuliang.core.forecast.ForecastEngine
import app.yuliang.core.forecast.ForecastEvent
import app.yuliang.core.forecast.ForecastEventKind
import app.yuliang.core.forecast.ForecastOptions
import app.yuliang.core.forecast.ForecastResult
import app.yuliang.core.forecast.PurchaseSimulation
import app.yuliang.core.model.BudgetPeriod
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.money.Money
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * 30/90 天现金流预测与买前模拟沙盒视图（T14 + T15）。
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
    val activeGoalsById = remember(planningState.goals) {
        planningState.goals.associateBy { it.id }
    }
    val eligibleReservations = remember(planningState.reservations, planningState.reservationBalances, activeGoalsById) {
        planningState.reservations.filter { res ->
            if (res.archivedAt != null) return@filter false
            val bal = planningState.reservationBalances.getOrDefault(res.id, 0L)
            if (bal <= 0L) return@filter false
            when (res.targetType) {
                ReservationTargetType.FREE -> true
                ReservationTargetType.GOAL -> activeGoalsById[res.targetId]?.status == app.yuliang.core.model.GoalStatus.ACTIVE
                ReservationTargetType.OCCURRENCE -> false
            }
        }
    }

    var chartShowCash by remember { mutableStateOf(false) }

    // 购买模拟表单本地状态
    var amountText by remember(forecastState.purchaseDraft) {
        mutableStateOf(forecastState.purchaseDraft?.let { Money.formatYuan(it.amountMinor) }.orEmpty())
    }
    var dateText by remember(forecastState.purchaseDraft, forecastState.todayIso) {
        mutableStateOf(forecastState.purchaseDraft?.date ?: forecastState.todayIso)
    }
    var accountId by remember(forecastState.purchaseDraft, activeAccounts) {
        mutableStateOf(forecastState.purchaseDraft?.accountId ?: activeAccounts.firstOrNull()?.id.orEmpty())
    }
    var categoryId by remember(forecastState.purchaseDraft) {
        mutableStateOf(forecastState.purchaseDraft?.categoryId)
    }
    var reservationId by remember(forecastState.purchaseDraft) {
        mutableStateOf(forecastState.purchaseDraft?.reservationId)
    }
    var usedText by remember(forecastState.purchaseDraft) {
        mutableStateOf(
            forecastState.purchaseDraft?.usedMinor?.takeIf { it > 0L }?.let { Money.formatYuan(it) }.orEmpty(),
        )
    }
    var formError by remember { mutableStateOf<String?>(null) }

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

    fun tryApplySimulation() {
        val amt = runCatching { Money.parseStrict(amountText.trim()) }.getOrNull()
        val d = dateText.trim()
        val endLimit = base?.end ?: LedgerDate.addDays(forecastState.todayIso, forecastState.options.days.toLong() - 1L)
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
            amt == null || amt <= 0L -> formError = "请输入大于 0 的购买金额"
            !LedgerDate.isValid(d) || d < forecastState.todayIso || d > endLimit ->
                formError = "购买日期须在 ${forecastState.todayIso} 至 $endLimit 之间"
            accountId.isBlank() -> formError = "请选择支付账户"
            usedMinor < 0L || usedMinor > amt || usedMinor > resAvail ->
                formError = "专款使用额须在 0 至 ${Money.formatYuan(minOf(amt, resAvail), withSymbol = true)} 之间"
            else -> {
                formError = null
                onSetPurchaseSimulation(
                    PurchaseSimulation(
                        amountMinor = amt,
                        date = d,
                        accountId = accountId,
                        categoryId = categoryId,
                        reservationId = resObj?.id,
                        usedMinor = usedMinor,
                        goalId = if (resObj?.targetType == ReservationTargetType.GOAL) resObj.targetId else null,
                    ),
                )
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
        // 1. 预测参数切换条
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                YuliangCapsule(
                    text = "30 天",
                    containerColor = if (forecastState.options.days == 30) colors.primaryAction else colors.surface,
                    contentColor = if (forecastState.options.days == 30) colors.onPrimaryAction else colors.textPrimary,
                    onClick = { onUpdateOptions(forecastState.options.copy(days = 30)) },
                )
                YuliangCapsule(
                    text = "90 天",
                    containerColor = if (forecastState.options.days == 90) colors.primaryAction else colors.surface,
                    contentColor = if (forecastState.options.days == 90) colors.onPrimaryAction else colors.textPrimary,
                    onClick = { onUpdateOptions(forecastState.options.copy(days = 90)) },
                )
                YuliangCapsule(
                    text = if (forecastState.options.includeIncome) "计入预计收入 ✓" else "不计预计收入",
                    containerColor = if (forecastState.options.includeIncome) colors.statusSafeSoft else colors.surface,
                    contentColor = if (forecastState.options.includeIncome) colors.statusSafe else colors.textSecondary,
                    borderColor = if (forecastState.options.includeIncome) colors.statusSafeBorder else colors.outlineSubtle,
                    onClick = { onUpdateOptions(forecastState.options.copy(includeIncome = !forecastState.options.includeIncome)) },
                )
                YuliangCapsule(
                    text = if (forecastState.options.includeDailyBudget) "含每日预算假设 ✓" else "不含每日预算假设",
                    containerColor = if (forecastState.options.includeDailyBudget) colors.statusInfoSoft else colors.surface,
                    contentColor = if (forecastState.options.includeDailyBudget) colors.statusInfo else colors.textSecondary,
                    borderColor = if (forecastState.options.includeDailyBudget) colors.statusInfoBorder else colors.outlineSubtle,
                    onClick = { onUpdateOptions(forecastState.options.copy(includeDailyBudget = !forecastState.options.includeDailyBudget)) },
                )
            }
        }

        if (activeResult == null) {
            item {
                YuliangCard {
                    Text("正在生成预测推演…", style = typography.bodySecondary, color = colors.textSecondary)
                }
            }
            return@LazyColumn
        }

        // 2. 水位指标、缺口行动建议与提示条
        item {
            YuliangCard(modifier = Modifier.yuliangCardEntrance(0)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (sim != null) "模拟后现金水位（${forecastState.options.days}天）" else "基准现金水位（${forecastState.options.days}天）",
                        style = typography.cardTitle,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "${activeResult.start.substring(5)} ~ ${activeResult.end.substring(5)}",
                        style = typography.numericCaption,
                        color = colors.textSecondary,
                    )
                }

                Spacer(Modifier.height(spacing.sm))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    WaterLevelTile(
                        label = "起点自由余量",
                        amountMinor = activeResult.initialCashMinor - activeResult.initialReservedMinor,
                        subText = "总现金 ${Money.formatYuan(activeResult.initialCashMinor, withSymbol = true)}",
                        modifier = Modifier.weight(1f),
                    )
                    WaterLevelTile(
                        label = "最低自由余量",
                        amountMinor = activeResult.lowFree.amountMinor,
                        subText = "出现于 ${activeResult.lowFree.date.substring(5)}",
                        isAlert = activeResult.lowFree.amountMinor < 0L,
                        modifier = Modifier.weight(1f),
                    )
                    WaterLevelTile(
                        label = "最低账面现金",
                        amountMinor = activeResult.lowCash.amountMinor,
                        subText = "出现于 ${activeResult.lowCash.date.substring(5)}",
                        isAlert = activeResult.lowCash.amountMinor < 0L,
                        modifier = Modifier.weight(1f),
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

                val firstGap = activeResult.gaps.firstOrNull()
                if (firstGap != null) {
                    val gapAmount = listOfNotNull(
                        firstGap.cashMinor.takeIf { it < 0L },
                        firstGap.freeMinor.takeIf { it < 0L },
                        firstGap.accountMinor?.takeIf { it < 0L },
                    ).minOrNull()?.let { kotlin.math.abs(it) } ?: 0L

                    val nextIncome = activeResult.events.firstOrNull {
                        it.kind == ForecastEventKind.INCOME && it.date > firstGap.date
                    }
                    val daysToGap = (ChronoUnit.DAYS.between(
                        LedgerDate.parse(activeResult.start),
                        LedgerDate.parse(firstGap.date),
                    ) + 1L).coerceAtLeast(1L)
                    val dailyCut = if (gapAmount > 0L) (gapAmount + daysToGap - 1L) / daysToGap else 0L

                    Spacer(Modifier.height(spacing.xs))
                    Surface(
                        shape = RoundedCornerShape(radius.sm),
                        color = colors.statusDangerSoft,
                        border = BorderStroke(spacing.hairline, colors.statusDangerBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.xs),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = "水位缺口预警：${firstGap.date}「${firstGap.name}」触发负值（最大缺口 ${Money.formatYuan(gapAmount, withSymbol = true)}）",
                                        style = typography.label,
                                        color = colors.statusDanger,
                                    )
                                    val adviceText = buildString {
                                        if (nextIncome != null) {
                                            append("建议推迟至 ${nextIncome.date}（预计收入 ${nextIncome.name}）后执行，或")
                                        } else {
                                            append("建议")
                                        }
                                        append("未来 $daysToGap 天每日缩减支出 ${Money.formatYuan(dailyCut, withSymbol = true)}。")
                                    }
                                    Text(adviceText, style = typography.caption, color = colors.statusDanger)
                                }
                                if (uiState.appearance.cirnoCompanionEnabled) {
                                    CirnoStickerAvatar(
                                        mood = CirnoMood.FROZEN,
                                        size = 38.dp,
                                        borderColor = colors.statusDangerBorder,
                                    )
                                }
                            }
                            if (uiState.appearance.cirnoCompanionEnabled) {
                                Text(
                                    text = "❄️ 再买下去钱包就要变冰棍啦！",
                                    style = typography.caption,
                                    color = colors.statusDanger,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. 30/90 天双曲线走势图
        item {
            YuliangCard(
                modifier = Modifier.yuliangCardEntrance(1),
                emphasized = true,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("逐日水位曲线", style = typography.cardTitle, color = colors.textPrimary)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        YuliangCapsule(
                            text = "自由余量",
                            containerColor = if (!chartShowCash) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (!chartShowCash) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { chartShowCash = false },
                        )
                        YuliangCapsule(
                            text = "账面现金",
                            containerColor = if (chartShowCash) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (chartShowCash) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { chartShowCash = true },
                        )
                    }
                }

                Spacer(Modifier.height(spacing.xs))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    LegendDot("基准曲线", colors.statusSafe)
                    if (sim != null) {
                        val simColor = if (sim.hasFreeGap || sim.hasCashGap) colors.statusDanger else colors.statusInfo
                        LegendDot("购买后模拟", simColor)
                    }
                    LegendDot("¥0 警戒线", colors.textMuted)
                }

                Spacer(Modifier.height(spacing.sm))
                if (base != null) {
                    ForecastDualCurveChart(
                        baseline = base,
                        simulated = sim,
                        showCash = chartShowCash,
                        baselineColor = colors.statusSafe,
                        simColor = if (sim != null && (sim.hasFreeGap || sim.hasCashGap)) colors.statusDanger else colors.statusInfo,
                        deficitFillColor = colors.statusDangerSoft,
                        zeroLineColor = colors.textSecondary,
                        gridColor = colors.chartGrid,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "注：正值仅表示推演期不出现缺口，不构成消费建议；同日支出按先于收入计，曲线反映日终值与保守最低点。",
                    style = typography.caption,
                    color = colors.textMuted,
                )
            }
        }

        // 4. 单件购买模拟沙盒卡（T15，无外框大号金额输入）
        item {
            YuliangCard(modifier = Modifier.yuliangCardEntrance(2)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("买前模拟沙盒（不写库）", style = typography.cardTitle, color = colors.textPrimary)
                    if (forecastState.purchaseDraft != null) {
                        Text(
                            text = "清空模拟",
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
                }

                Spacer(Modifier.height(spacing.sm))
                Text("模拟购买价格（元）", style = typography.label, color = colors.textSecondary)
                Spacer(Modifier.height(4.dp))
                // 无外框大号等宽金额输入（对齐 design/README.md 3.4 修正规范）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(radius.sm))
                        .background(colors.surfaceVariant)
                        .border(spacing.hairline, colors.outlineSubtle, RoundedCornerShape(radius.sm))
                        .padding(horizontal = spacing.md, vertical = spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("¥", style = typography.amountLarge, color = colors.textSecondary)
                    Spacer(Modifier.width(spacing.xs))
                    Box(modifier = Modifier.weight(1f)) {
                        if (amountText.isEmpty()) {
                            Text(
                                text = "0.00",
                                style = typography.amountLarge,
                                color = colors.textMuted,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        BasicTextField(
                            value = amountText,
                            onValueChange = { amountText = it },
                            textStyle = typography.amountLarge.copy(color = colors.textPrimary),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            cursorBrush = SolidColor(colors.primaryAction),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                Spacer(Modifier.height(spacing.sm))
                Text("计划购买日期", style = typography.label, color = colors.textSecondary)
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(0L to "今天", 3L to "+3天", 7L to "+7天", 15L to "+15天").forEach { (offset, label) ->
                        val targetDate = LedgerDate.addDays(forecastState.todayIso, offset)
                        if (targetDate <= activeResult.end) {
                            val sel = dateText.trim() == targetDate
                            YuliangCapsule(
                                text = label,
                                containerColor = if (sel) colors.primaryAction else colors.surfaceVariant,
                                contentColor = if (sel) colors.onPrimaryAction else colors.textPrimary,
                                onClick = { dateText = targetDate },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = dateText,
                    onValueChange = { dateText = it },
                    label = { Text("购买日期 (${forecastState.todayIso} ~ ${activeResult.end})") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(spacing.sm))
                Text("支付账户", style = typography.label, color = colors.textSecondary)
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    activeAccounts.forEach { acc ->
                        val sel = accountId == acc.id
                        YuliangCapsule(
                            text = acc.name,
                            containerColor = if (sel) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (sel) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { accountId = acc.id },
                        )
                    }
                }

                Spacer(Modifier.height(spacing.sm))
                Text("支出分类（模拟可空，转真实支出时必选）", style = typography.label, color = colors.textSecondary)
                Spacer(Modifier.height(4.dp))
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
                    Spacer(Modifier.height(spacing.sm))
                    Text("动用专款（仅限目标/自由专款，禁用账单专款）", style = typography.label, color = colors.textSecondary)
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        YuliangCapsule(
                            text = "不使用专款",
                            containerColor = if (reservationId == null) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (reservationId == null) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { reservationId = null; usedText = "" },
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
                        Spacer(Modifier.height(6.dp))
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

                val shownError = formError ?: forecastState.simulationError
                if (shownError != null) {
                    Spacer(Modifier.height(spacing.xs))
                    Text(shownError, style = typography.caption, color = colors.statusDanger)
                }

                Spacer(Modifier.height(spacing.md))
                YuliangPrimaryButton(
                    text = "计算购买影响",
                    onClick = { tryApplySimulation() },
                )

                // 仅当日模拟允许转真实支出
                val activeDraft = forecastState.purchaseDraft
                if (activeDraft != null) {
                    Spacer(Modifier.height(spacing.xs))
                    if (activeDraft.date == forecastState.todayIso) {
                        val hasRisk = sim != null && (sim.hasFreeGap || sim.hasCashGap || sim.gaps.isNotEmpty())
                        if (hasRisk) {
                            OutlinedButton(
                                onClick = {
                                    convertCategoryId = activeDraft.categoryId ?: expenseCategories.firstOrNull()?.id.orEmpty()
                                    convertNegativePrompt = null
                                    convertError = null
                                    convertOpId = UUID.randomUUID().toString()
                                    showConvertDialog = true
                                },
                                border = BorderStroke(1.dp, colors.statusWarnBorder),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("确认已发生购买并转为真实支出（存在缺口风险）", color = colors.statusWarn)
                            }
                        } else {
                            YuliangPrimaryButton(
                                text = "确认购买并转为真实支出",
                                containerColor = colors.statusSafe,
                                contentColor = colors.onPrimaryAction,
                                onClick = {
                                    convertCategoryId = activeDraft.categoryId ?: expenseCategories.firstOrNull()?.id.orEmpty()
                                    convertNegativePrompt = null
                                    convertError = null
                                    convertOpId = UUID.randomUUID().toString()
                                    showConvertDialog = true
                                },
                            )
                        }
                    } else {
                        Text(
                            text = "未来日期模拟（${activeDraft.date}）仅用于沙盒推演，仅当日模拟支持转为真实支出。",
                            style = typography.caption,
                            color = colors.textMuted,
                        )
                    }
                }
            }
        }

        // 5. 三栏预算对比卡（actual / baseline / simulated + 截断末月标注）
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

        // 6. 共享预测事件清单预览
        item {
            YuliangCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("窗口内共享预测事件 (${activeResult.events.size} 项)", style = typography.cardTitle, color = colors.textPrimary)
                    Text("支出先于同日收入", style = typography.caption, color = colors.textMuted)
                }
                Spacer(Modifier.height(spacing.sm))
                if (activeResult.events.isEmpty()) {
                    Text("未来 ${forecastState.options.days} 天内无待发生收支事件", style = typography.bodySecondary, color = colors.textSecondary)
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

    // 当日模拟转真实支出确认弹窗（必须已选支出分类）
    if (showConvertDialog && forecastState.purchaseDraft != null) {
        val draft = forecastState.purchaseDraft!!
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
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
private fun WaterLevelTile(
    label: String,
    amountMinor: Long,
    subText: String,
    modifier: Modifier = Modifier,
    isAlert: Boolean = false,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val radius = YuliangTheme.radius
    Surface(
        shape = RoundedCornerShape(radius.sm),
        color = if (isAlert) colors.statusDangerSoft else colors.surfaceVariant,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(label, style = typography.micro, color = colors.textSecondary, maxLines = 1, softWrap = false)
            Text(
                text = Money.formatYuan(amountMinor, withSymbol = true),
                style = typography.amountSmall,
                color = if (amountMinor < 0L) colors.statusDanger else colors.textPrimary,
                maxLines = 1,
                softWrap = false,
            )
            Text(subText, style = typography.micro, color = colors.textMuted, maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(label, style = YuliangTheme.typography.micro, color = YuliangTheme.colors.textSecondary)
    }
}

@Composable
private fun ForecastDualCurveChart(
    baseline: ForecastResult,
    simulated: ForecastResult?,
    showCash: Boolean,
    baselineColor: Color,
    simColor: Color,
    deficitFillColor: Color,
    zeroLineColor: Color,
    gridColor: Color,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val baseValues = remember(baseline, showCash) {
        baseline.days.map { if (showCash) it.cashMinor else it.freeMinor }
    }
    val simValues = remember(simulated, showCash) {
        simulated?.days?.map { if (showCash) it.cashMinor else it.freeMinor }
    }
    val dataVals = remember(baseValues, simValues) {
        baseValues + simValues.orEmpty()
    }
    val displayMin = dataVals.minOrNull() ?: 0L
    val displayMax = dataVals.maxOrNull() ?: 0L
    val axisMin = minOf(displayMin, 0L)
    val axisMax = maxOf(displayMax, 0L)
    val span = (axisMax - axisMin).coerceAtLeast(100L)
    val animationsEnabled = YuliangTheme.animationsEnabled
    val revealProgress = remember(baseline.start, baseline.end, simulated != null, showCash) {
        Animatable(if (animationsEnabled) 0f else 1f)
    }
    LaunchedEffect(baseline.start, baseline.end, simulated != null, showCash, animationsEnabled) {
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

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("峰值 ${Money.formatYuan(displayMax, withSymbol = true)}", style = typography.micro, color = colors.textMuted)
            Text("谷值 ${Money.formatYuan(displayMin, withSymbol = true)}", style = typography.micro, color = if (displayMin < 0L) colors.statusDanger else colors.textMuted)
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp),
        ) {
            val padY = 8.dp.toPx()
            val usableH = (size.height - padY * 2f).coerceAtLeast(10f)
            fun yFor(v: Long): Float =
                padY + ((axisMax - v).toFloat() / span.toFloat()) * usableH

            val zeroY = yFor(0L)
            // 水平参考网格线（含 0 线以外的分位线）
            listOf(0.25f, 0.5f, 0.75f).forEach { frac ->
                val gy = padY + usableH * frac
                drawLine(
                    color = gridColor,
                    start = Offset(0f, gy),
                    end = Offset(size.width, gy),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
                )
            }

            // 赤字警戒区渐变填充
            if (axisMin < 0L && zeroY < size.height) {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(deficitFillColor, Color.Transparent),
                        startY = zeroY,
                        endY = size.height,
                    ),
                    topLeft = Offset(0f, zeroY),
                    size = androidx.compose.ui.geometry.Size(size.width, size.height - zeroY),
                )
            }

            // ¥0 水平虚线
            drawLine(
                color = zeroLineColor,
                start = Offset(0f, zeroY),
                end = Offset(size.width, zeroY),
                strokeWidth = 1.25.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
            )
            // 底部边框线
            drawLine(
                color = gridColor,
                start = Offset(0f, size.height - 1f),
                end = Offset(size.width, size.height - 1f),
                strokeWidth = 1.dp.toPx(),
            )

            clipRect(right = size.width * revealProgress.value.coerceIn(0f, 1f)) {
                if (baseValues.size >= 2) {
                    val basePath = Path()
                    val stepX = size.width / (baseValues.size - 1).toFloat()
                    baseValues.forEachIndexed { idx, v ->
                        val pt = Offset(idx * stepX, yFor(v))
                        if (idx == 0) basePath.moveTo(pt.x, pt.y) else basePath.lineTo(pt.x, pt.y)
                    }
                    drawPath(
                        path = basePath,
                        color = baselineColor,
                        style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }

                if (simValues != null && simValues.size >= 2) {
                    val simPath = Path()
                    val stepX = size.width / (simValues.size - 1).toFloat()
                    simValues.forEachIndexed { idx, v ->
                        val pt = Offset(idx * stepX, yFor(v))
                        if (idx == 0) simPath.moveTo(pt.x, pt.y) else simPath.lineTo(pt.x, pt.y)
                    }
                    drawPath(
                        path = simPath,
                        color = simColor,
                        style = Stroke(
                            width = 2.5.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 8f)),
                        ),
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(baseline.start.substring(5), style = typography.micro, color = colors.textMuted)
            Text(baseline.days.getOrNull(baseline.days.size / 2)?.date?.substring(5).orEmpty(), style = typography.micro, color = colors.textMuted)
            Text(baseline.end.substring(5), style = typography.micro, color = colors.textMuted)
        }
    }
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

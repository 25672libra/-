package app.yuliang.android.ui.forecast

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.android.data.repository.PlanningRepository
import app.yuliang.android.ui.ForecastUiState
import app.yuliang.android.ui.PlanningUiState
import app.yuliang.android.ui.StatsUiState
import app.yuliang.android.ui.YuliangUiState
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangDecelerateEasing
import app.yuliang.android.ui.components.YuliangSegmentedControl
import app.yuliang.android.ui.planning.PlanningScreen
import app.yuliang.android.ui.stats.StatsScreen
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.forecast.ForecastOptions
import app.yuliang.core.forecast.PurchaseSimulation
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.OccurrenceDisposition
import app.yuliang.core.planning.PlanTermsChange

enum class ForecastHubSection(val index: Int, val label: String) {
    SIMULATOR(0, "预测与模拟"),
    PLANNING(1, "计划与专款"),
    STATS(2, "统计分析"),
}

/**
 * 底部「预测」Tab 总控容器（P2-T07）：
 * - 进入自动执行 Planning.sync 补齐未来 90 日计划实例
 * - 顶栏左上方账期单行胶囊，下方清晰分段入口：「预测与模拟 / 计划与专款 / 统计分析」
 */
@Composable
fun ForecastHubScreen(
    uiState: YuliangUiState,
    planningState: PlanningUiState,
    forecastState: ForecastUiState,
    statsState: StatsUiState,
    sectionJumpRequest: Pair<Int, Int>? = null,
    onSyncPlans: () -> Unit,
    onUpdateForecastOptions: (ForecastOptions) -> Unit,
    onSetPurchaseSimulation: (PurchaseSimulation) -> Unit,
    onClearPurchaseSimulation: () -> Unit,
    onConvertTodaySimulationToExpense: (String, String, Boolean, String, PurchaseSimulation?, () -> Unit, (String) -> Unit, (String) -> Unit) -> Unit,
    onCreatePlan: (PlanningRepository.CreatePlanCommand, () -> Unit, (String) -> Unit) -> Unit,
    onRenamePlan: (String, Int, String, () -> Unit, (String) -> Unit) -> Unit,
    onChangePlanTerms: (String, Int, PlanTermsChange, () -> Unit, (String) -> Unit) -> Unit,
    onStopPlan: (String, Int, String, List<String>, () -> Unit, (String) -> Unit) -> Unit,
    onCreateSuccessorPlan: (String, Int, String, PlanningRepository.CreatePlanCommand, List<String>, () -> Unit, (String) -> Unit) -> Unit,
    onEditOccurrence: (String, Int, PlanningRepository.EditOccurrencePatch, () -> Unit, (String) -> Unit) -> Unit,
    onSetOccurrenceDisposition: (String, Int, OccurrenceDisposition, () -> Unit, (String) -> Unit) -> Unit,
    onSettleOccurrence: (PlanningRepository.SettleOccurrenceCommand, String, () -> Unit, (String) -> Unit, (String) -> Unit) -> Unit,
    onDetachTransaction: (String, Int, () -> Unit, (String) -> Unit) -> Unit,
    onDeleteSettledTransaction: (TransactionEntity, () -> Unit, (String) -> Unit) -> Unit,
    onSaveBudget: (PlanningRepository.SaveBudgetCommand, Int?, () -> Unit, (String) -> Unit) -> Unit,
    onDeleteBudget: (String, Int, () -> Unit, (String) -> Unit) -> Unit,
    onSaveGoal: (PlanningRepository.SaveGoalCommand, Int?, Boolean, () -> Unit, (String) -> Unit) -> Unit,
    onDeleteGoal: (String, Int, () -> Unit, (String) -> Unit) -> Unit,
    onCreateReservation: (PlanningRepository.CreateReservationCommand, () -> Unit, (String) -> Unit) -> Unit,
    onAdjustReservation: (String, Int, Long, () -> Unit, (String) -> Unit) -> Unit,
    onMoveReservation: (String, String, Long, () -> Unit, (String) -> Unit) -> Unit,
    onConsumeReservation: (PlanningRepository.ConsumeReservationCommand, String, () -> Unit, (String) -> Unit, (String) -> Unit) -> Unit,
    onArchiveReservation: (String, Int, () -> Unit, (String) -> Unit) -> Unit,
    onUnarchiveReservation: (String, Int, () -> Unit, (String) -> Unit) -> Unit,
    onDeleteReservation: (String, Int, () -> Unit, (String) -> Unit) -> Unit,
    onSelectStatsMonth: (String) -> Unit,
    onSetStatsUseAccountingCycle: (Boolean) -> Unit,
    onDrillDownCategoryToLedger: (month: String, startIso: String, endIso: String, kind: CategoryKind, categoryId: String) -> Unit,
    onOpenAccounts: () -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    val radius = YuliangTheme.radius

    var selectedSectionIndex by rememberSaveable { mutableIntStateOf(0) }
    var hasSwitchedSection by remember { mutableStateOf(false) }
    var lastSyncedEpoch by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(uiState.currentEpoch) {
        if (uiState.currentEpoch.isNotEmpty() && uiState.currentEpoch != lastSyncedEpoch) {
            lastSyncedEpoch = uiState.currentEpoch
            onSyncPlans()
        }
    }

    LaunchedEffect(sectionJumpRequest?.first) {
        val target = sectionJumpRequest?.second ?: return@LaunchedEffect
        val nextIndex = target.coerceIn(0, ForecastHubSection.entries.lastIndex)
        if (selectedSectionIndex != nextIndex) {
            hasSwitchedSection = true
            selectedSectionIndex = nextIndex
        }
    }

    val period = uiState.currentPeriod
    val todayDate = LedgerDate.parse(uiState.todayIso)
    val daysRemaining = period.daysRemainingInclusive(todayDate)
    val periodLabel = "${period.startIso.substring(5).replace('-', '/')} - ${period.endIso.substring(5).replace('-', '/')} · 距期末 $daysRemaining 天"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.screenHorizontal, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            YuliangCapsule(
                text = periodLabel,
                leadingIcon = Icons.Rounded.CalendarToday,
                containerColor = colors.surface,
                contentColor = colors.textPrimary,
                borderColor = colors.outlineSubtle,
                modifier = Modifier.weight(1f, fill = false),
            )
        }

        // 三段式统一分段切换槽
        YuliangSegmentedControl(
            items = ForecastHubSection.entries.map { it.label },
            selectedIndex = selectedSectionIndex,
            onSelect = { next ->
                if (selectedSectionIndex != next) {
                    hasSwitchedSection = true
                    selectedSectionIndex = next
                }
            },
            modifier = Modifier
                .padding(horizontal = spacing.screenHorizontal)
                .padding(bottom = spacing.xs),
        )

        val sectionStateHolder = rememberSaveableStateHolder()
        val animationsEnabled = YuliangTheme.animationsEnabled
        val sectionIn = remember(selectedSectionIndex) {
            Animatable(if (hasSwitchedSection && animationsEnabled) 0f else 1f)
        }
        LaunchedEffect(selectedSectionIndex, animationsEnabled) {
            if (!animationsEnabled) {
                sectionIn.snapTo(1f)
            } else if (hasSwitchedSection && sectionIn.value < 1f) {
                sectionIn.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 180, easing = YuliangDecelerateEasing),
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .graphicsLayer {
                    translationY = (1f - sectionIn.value) * 8.dp.toPx()
                },
        ) {
            sectionStateHolder.SaveableStateProvider(selectedSectionIndex) {
                when (selectedSectionIndex) {
                    ForecastHubSection.SIMULATOR.index -> {
                        ForecastSimulatorContent(
                            uiState = uiState,
                            planningState = planningState,
                            forecastState = forecastState,
                            onUpdateOptions = onUpdateForecastOptions,
                            onSetPurchaseSimulation = onSetPurchaseSimulation,
                            onClearPurchaseSimulation = onClearPurchaseSimulation,
                            onConvertTodaySimulationToExpense = onConvertTodaySimulationToExpense,
                            onOpenPlanningTab = {
                                hasSwitchedSection = true
                                selectedSectionIndex = ForecastHubSection.PLANNING.index
                            },
                        )
                    }
                    ForecastHubSection.PLANNING.index -> {
                        PlanningScreen(
                            uiState = uiState,
                            planningState = planningState,
                            onCreatePlan = onCreatePlan,
                            onRenamePlan = onRenamePlan,
                            onChangePlanTerms = onChangePlanTerms,
                            onStopPlan = onStopPlan,
                            onCreateSuccessorPlan = onCreateSuccessorPlan,
                            onEditOccurrence = onEditOccurrence,
                            onSetOccurrenceDisposition = onSetOccurrenceDisposition,
                            onSettleOccurrence = onSettleOccurrence,
                            onDetachTransaction = onDetachTransaction,
                            onDeleteSettledTransaction = onDeleteSettledTransaction,
                            onSaveBudget = onSaveBudget,
                            onDeleteBudget = onDeleteBudget,
                            onSaveGoal = onSaveGoal,
                            onDeleteGoal = onDeleteGoal,
                            onCreateReservation = onCreateReservation,
                            onAdjustReservation = onAdjustReservation,
                            onMoveReservation = onMoveReservation,
                            onConsumeReservation = onConsumeReservation,
                            onArchiveReservation = onArchiveReservation,
                            onUnarchiveReservation = onUnarchiveReservation,
                            onDeleteReservation = onDeleteReservation,
                        )
                    }
                    else -> {
                        StatsScreen(
                            uiState = uiState,
                            statsState = statsState,
                            onSelectMonth = onSelectStatsMonth,
                            onSetUseAccountingCycle = onSetStatsUseAccountingCycle,
                            onDrillDownCategory = onDrillDownCategoryToLedger,
                            onOpenAccounts = onOpenAccounts,
                            onOpenPlanningGoals = {
                                hasSwitchedSection = true
                                selectedSectionIndex = ForecastHubSection.PLANNING.index
                            },
                        )
                    }
                }
            }
        }
    }
}

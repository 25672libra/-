package app.yuliang.android.ui.planning

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuliang.android.data.db.entity.BudgetEntity
import app.yuliang.android.data.db.entity.GoalEntity
import app.yuliang.android.data.db.entity.OccurrenceEntity
import app.yuliang.android.data.db.entity.PlanEntity
import app.yuliang.android.data.db.entity.ReservationEntity
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.android.data.repository.PlanningRepository
import app.yuliang.android.ui.PlanningUiState
import app.yuliang.android.ui.YuliangUiState
import app.yuliang.android.ui.components.MicroTag
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangCard
import app.yuliang.android.ui.components.YuliangHairlineDivider
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.model.BudgetPeriod
import app.yuliang.core.model.BudgetScope
import app.yuliang.core.model.GoalStatus
import app.yuliang.core.model.OccurrenceDisposition
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.PlanSchedule
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.money.Money
import app.yuliang.core.planning.BudgetSnapshot
import app.yuliang.core.planning.PlanTermsChange
import app.yuliang.core.planning.PlanningEngine
import kotlinx.serialization.json.Json

private enum class PlanningSection(val label: String) {
    PENDING("待处理"),
    PLANS("周期计划"),
    BUDGETS("预算规则"),
    GOALS_RESERVATIONS("目标与专款"),
}

private val planJson = Json { ignoreUnknownKeys = true }

/**
 * 计划、预算、目标与专款预留主页面（P2-T06）。
 */
@Composable
fun PlanningScreen(
    uiState: YuliangUiState,
    planningState: PlanningUiState,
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
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing

    var activeSection by remember { mutableStateOf(PlanningSection.PENDING) }
    var actionError by remember { mutableStateOf<String?>(null) }

    // 弹窗状态
    var showCreatePlan by remember { mutableStateOf(false) }
    var renamingPlan by remember { mutableStateOf<PlanEntity?>(null) }
    var changingTermsPlan by remember { mutableStateOf<PlanEntity?>(null) }
    var stoppingPlan by remember { mutableStateOf<PlanEntity?>(null) }
    var successorOldPlan by remember { mutableStateOf<PlanEntity?>(null) }
    var settlingPair by remember { mutableStateOf<Pair<OccurrenceEntity, Boolean>?>(null) }
    var editingOcc by remember { mutableStateOf<OccurrenceEntity?>(null) }
    var undoingTx by remember { mutableStateOf<TransactionEntity?>(null) }
    var editingBudget by remember { mutableStateOf<Pair<Boolean, BudgetEntity?>?>(null) }
    var deletingBudget by remember { mutableStateOf<BudgetEntity?>(null) }
    var editingGoal by remember { mutableStateOf<Pair<Boolean, GoalEntity?>?>(null) }
    var deletingGoal by remember { mutableStateOf<GoalEntity?>(null) }
    var showCreateReservation by remember { mutableStateOf(false) }
    var adjustingRes by remember { mutableStateOf<Pair<ReservationEntity, Boolean>?>(null) }
    var showMoveReservation by remember { mutableStateOf(false) }
    var consumingRes by remember { mutableStateOf<ReservationEntity?>(null) }
    var deletingReservation by remember { mutableStateOf<ReservationEntity?>(null) }
    var expandedPlanId by remember { mutableStateOf<String?>(null) }
    var showArchivedReservations by remember { mutableStateOf(false) }

    val accountsById = remember(uiState.accounts) { uiState.accounts.associateBy { it.id } }
    val categoriesById = remember(uiState.categories) { uiState.categories.associateBy { it.id } }
    val settledOccIds = remember(uiState.transactions) {
        uiState.transactions.mapNotNullTo(HashSet()) { it.occurrenceId }
    }
    val billResByOccId = remember(planningState.reservations) {
        planningState.reservations
            .filter { it.targetType == ReservationTargetType.OCCURRENCE && it.targetId != null }
            .associateBy { it.targetId!! }
    }
    val goalResByGoalId = remember(planningState.reservations) {
        planningState.reservations
            .filter { it.targetType == ReservationTargetType.GOAL && it.targetId != null }
            .associateBy { it.targetId!! }
    }
    val settledTxs = remember(uiState.transactions) {
        uiState.transactions.filter { it.occurrenceId != null }.sortedByDescending { it.date }.take(15)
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
        // 顶部资金与余量摘要条
        item {
            YuliangCard(contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.sm)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    CompactAmountStat("总现金", planningState.totalCashMinor, colors.textPrimary)
                    CompactAmountStat("专款预留", planningState.totalReservedMinor, colors.statusInfo)
                    CompactAmountStat(
                        "自由现金",
                        planningState.freeCashMinor,
                        if (planningState.freeCashMinor < 0L) colors.statusDanger else colors.textPrimary,
                    )
                    val avail30 = planningState.commitments30?.availableAfterCommitmentsMinor ?: planningState.freeCashMinor
                    CompactAmountStat(
                        "30天余量",
                        avail30,
                        if (avail30 < 0L) colors.statusDanger else colors.statusSafe,
                    )
                }
            }
        }

        // 四分段单行胶囊导航
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                PlanningSection.entries.forEach { sec ->
                    val count = when (sec) {
                        PlanningSection.PENDING -> planningState.pendingOccurrences.size
                        PlanningSection.PLANS -> planningState.plans.count { it.active }
                        PlanningSection.BUDGETS -> planningState.budgets.size
                        PlanningSection.GOALS_RESERVATIONS -> planningState.reservations.count { it.archivedAt == null }
                    }
                    val selected = activeSection == sec
                    YuliangCapsule(
                        text = "${sec.label} ($count)",
                        containerColor = if (selected) colors.primaryAction else colors.surface,
                        contentColor = if (selected) colors.onPrimaryAction else colors.textPrimary,
                        onClick = { activeSection = sec; actionError = null },
                    )
                }
            }
        }

        if (actionError != null) {
            item {
                YuliangCard(containerColor = colors.statusDangerSoft, borderColor = colors.statusDangerBorder) {
                    Text(actionError!!, style = typography.caption, color = colors.statusDanger)
                }
            }
        }

        when (activeSection) {
            PlanningSection.PENDING -> {
                if (planningState.pendingOccurrences.isEmpty()) {
                    item {
                        YuliangCard {
                            Text("当前没有待处理计划实例", style = typography.body, color = colors.textSecondary)
                            Spacer(Modifier.height(4.dp))
                            Text("可在「周期计划」中添加固定收入或订阅账单。", style = typography.caption, color = colors.textMuted)
                        }
                    }
                } else {
                    items(planningState.pendingOccurrences, key = { it.id }) { occ ->
                        val catName = categoriesById[occ.categoryId]?.name ?: "未分类"
                        val accName = occ.accountId?.let { accountsById[it]?.name } ?: "待分配"
                        val billRes = billResByOccId[occ.id]
                        val resBal = billRes?.let { planningState.reservationBalances.getOrDefault(it.id, 0L) } ?: 0L
                        val isOverdue = occ.dueDate < planningState.todayIso
                        val isRescheduled = occ.dueDate != occ.scheduledDate
                        val isIncome = occ.kind == PlanKind.INCOME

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
                                    Text(occ.nameSnapshot, style = typography.cardTitle, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    MicroTag(
                                        text = if (isIncome) "收入" else "账单",
                                        containerColor = if (isIncome) colors.statusSafeSoft else colors.surfaceVariant,
                                        contentColor = if (isIncome) colors.statusSafe else colors.textSecondary,
                                    )
                                    if (isOverdue) {
                                        MicroTag("已逾期", colors.statusDangerSoft, colors.statusDanger)
                                    }
                                    if (isRescheduled) {
                                        MicroTag("已改期", colors.statusInfoSoft, colors.statusInfo)
                                    }
                                }
                                Text(
                                    text = "${if (isIncome) "+" else "-"}${Money.formatYuan(occ.expectedAmountMinor, withSymbol = true)}",
                                    style = typography.amountSmall,
                                    color = if (isIncome) colors.income else colors.expense,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "到期 ${occ.dueDate}（原账期 ${occ.scheduledDate}）· $catName · $accName",
                                style = typography.caption,
                                color = colors.textSecondary,
                            )
                            if (resBal > 0L) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "已备账单专款 ${Money.formatYuan(resBal, withSymbol = true)}",
                                    style = typography.numericCaption,
                                    color = colors.statusSafe,
                                )
                            }
                            Spacer(Modifier.height(spacing.xs))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                YuliangCapsule(
                                    text = "结清",
                                    containerColor = colors.primaryAction,
                                    contentColor = colors.onPrimaryAction,
                                    onClick = { settlingPair = occ to false },
                                )
                                YuliangCapsule(
                                    text = "关联流水",
                                    onClick = { settlingPair = occ to true },
                                )
                                YuliangCapsule(
                                    text = "改期/调额",
                                    onClick = { editingOcc = occ },
                                )
                                YuliangCapsule(
                                    text = "跳过",
                                    onClick = {
                                        onSetOccurrenceDisposition(occ.id, occ.revision, OccurrenceDisposition.SKIPPED, { actionError = null }) {
                                            actionError = it
                                        }
                                    },
                                )
                                YuliangCapsule(
                                    text = "取消",
                                    containerColor = colors.statusDangerSoft,
                                    contentColor = colors.statusDanger,
                                    borderColor = colors.statusDangerBorder,
                                    onClick = {
                                        onSetOccurrenceDisposition(occ.id, occ.revision, OccurrenceDisposition.CANCELLED, { actionError = null }) {
                                            actionError = it
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                if (settledTxs.isNotEmpty()) {
                    item {
                        Text(
                            text = "已结清记录（支持撤销或解除关联）",
                            style = typography.label,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(top = spacing.xs),
                        )
                    }
                    items(settledTxs, key = { "settled-${it.id}" }) { tx ->
                        YuliangCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = tx.note.ifBlank { "已结清计划" },
                                        style = typography.body,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${tx.date} · ${accountsById[tx.accountId]?.name.orEmpty()} · ${Money.formatYuan(tx.amountMinor, withSymbol = true)}",
                                        style = typography.numericCaption,
                                        color = colors.textSecondary,
                                    )
                                }
                                YuliangCapsule(
                                    text = "撤销结清",
                                    containerColor = colors.statusWarnSoft,
                                    contentColor = colors.statusWarn,
                                    borderColor = colors.statusWarnBorder,
                                    onClick = { undoingTx = tx },
                                )
                            }
                        }
                    }
                }
            }

            PlanningSection.PLANS -> {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("全部周期与一次性计划", style = typography.label, color = colors.textSecondary)
                        YuliangCapsule(
                            text = "新建计划",
                            leadingIcon = Icons.Rounded.Add,
                            containerColor = colors.primaryAction,
                            contentColor = colors.onPrimaryAction,
                            onClick = { showCreatePlan = true },
                        )
                    }
                }

                if (planningState.plans.isEmpty()) {
                    item {
                        YuliangCard {
                            Text("尚未创建任何周期计划", style = typography.body, color = colors.textSecondary)
                        }
                    }
                } else {
                    items(planningState.plans, key = { it.id }) { plan ->
                        val changes = remember(plan.changesJson) {
                            runCatching { planJson.decodeFromString<List<PlanTermsChange>>(plan.changesJson) }.getOrDefault(emptyList())
                        }
                        val planOccs = remember(planningState.occurrences, plan.id) {
                            planningState.occurrences.filter { it.planId == plan.id }.sortedBy { it.sequence }
                        }
                        val inactiveOccs = remember(planOccs) {
                            planOccs.filter { it.disposition != OccurrenceDisposition.OPEN }
                        }
                        val isExpanded = expandedPlanId == plan.id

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
                                    Text(plan.name, style = typography.cardTitle, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    MicroTag(
                                        text = if (plan.kind == PlanKind.INCOME) "收入" else "账单",
                                        containerColor = if (plan.kind == PlanKind.INCOME) colors.statusSafeSoft else colors.surfaceVariant,
                                        contentColor = if (plan.kind == PlanKind.INCOME) colors.statusSafe else colors.textSecondary,
                                    )
                                    MicroTag(
                                        text = if (plan.active) "进行中" else "已停止",
                                        containerColor = if (plan.active) colors.statusInfoSoft else colors.surfaceVariant,
                                        contentColor = if (plan.active) colors.statusInfo else colors.textMuted,
                                    )
                                }
                                Text(
                                    text = Money.formatYuan(plan.amountMinor, withSymbol = true),
                                    style = typography.amountSmall,
                                    color = colors.textPrimary,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            val schedDesc = if (plan.schedule == PlanSchedule.ONCE) "一次性" else "每 ${plan.intervalMonths} 个月"
                            Text(
                                text = "$schedDesc · 首期 ${plan.anchorDate}${plan.endDate?.let { " · 止于 $it" } ?: ""}",
                                style = typography.numericCaption,
                                color = colors.textSecondary,
                            )
                            if (changes.isNotEmpty() || plan.successorOfPlanId != null) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = buildList {
                                        if (changes.isNotEmpty()) add("未来条款版本 ${changes.size} 项")
                                        if (plan.successorOfPlanId != null) add("后继计划")
                                    }.joinToString(" · "),
                                    style = typography.caption,
                                    color = colors.statusInfo,
                                )
                            }
                            Spacer(Modifier.height(spacing.xs))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                YuliangCapsule(text = "改名", onClick = { renamingPlan = plan })
                                if (plan.active) {
                                    YuliangCapsule(text = "改未来条款", onClick = { changingTermsPlan = plan })
                                    YuliangCapsule(text = "建后继", onClick = { successorOldPlan = plan })
                                    YuliangCapsule(
                                        text = "停止",
                                        containerColor = colors.statusDangerSoft,
                                        contentColor = colors.statusDanger,
                                        borderColor = colors.statusDangerBorder,
                                        onClick = { stoppingPlan = plan },
                                    )
                                }
                                if (inactiveOccs.isNotEmpty()) {
                                    YuliangCapsule(
                                        text = if (isExpanded) "收起已跳过/取消" else "已跳过/取消 (${inactiveOccs.size})",
                                        onClick = { expandedPlanId = if (isExpanded) null else plan.id },
                                    )
                                }
                            }

                            if (isExpanded && inactiveOccs.isNotEmpty()) {
                                Spacer(Modifier.height(spacing.xs))
                                YuliangHairlineDivider()
                                inactiveOccs.forEach { occ ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "${occ.scheduledDate} · ${if (occ.disposition == OccurrenceDisposition.SKIPPED) "已跳过" else "已取消"}",
                                            style = typography.numericCaption,
                                            color = colors.textSecondary,
                                        )
                                        YuliangCapsule(
                                            text = "恢复待确认",
                                            onClick = {
                                                onSetOccurrenceDisposition(occ.id, occ.revision, OccurrenceDisposition.OPEN, { actionError = null }) {
                                                    actionError = it
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            PlanningSection.BUDGETS -> {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("版本化预算规则（同维度区间不重叠）", style = typography.label, color = colors.textSecondary)
                        YuliangCapsule(
                            text = "新建规则",
                            leadingIcon = Icons.Rounded.Add,
                            containerColor = colors.primaryAction,
                            contentColor = colors.onPrimaryAction,
                            onClick = { editingBudget = true to null },
                        )
                    }
                }

                if (planningState.budgets.isEmpty()) {
                    item {
                        YuliangCard {
                            Text("暂未配置版本化预算规则", style = typography.body, color = colors.textSecondary)
                            Spacer(Modifier.height(4.dp))
                            Text("每日分类预算规则可在预测页作为可关闭支出假设。", style = typography.caption, color = colors.textMuted)
                        }
                    }
                } else {
                    val txSnapshots = uiState.transactions.map { t ->
                        TransactionSnapshot(
                            id = t.id, type = t.type, date = t.date, amountMinor = t.amountMinor,
                            accountId = t.accountId, toAccountId = t.toAccountId, categoryId = t.categoryId,
                            sourceId = t.sourceId, direction = t.direction, refundMark = t.refundMark,
                            refundOfTxId = t.refundOfTxId, budgetExcluded = t.budgetExcluded, aaShares = t.aaShares,
                            occurrenceId = t.occurrenceId, goalId = t.goalId,
                        )
                    }
                    items(planningState.budgets, key = { it.id }) { budget ->
                        val scopeLabel = if (budget.scope == BudgetScope.ALL_EXPENSE) {
                            "全支出"
                        } else {
                            categoriesById[budget.categoryId]?.name ?: "指定分类"
                        }
                        val usedMinor = PlanningEngine.budgetUsed(
                            transactions = txSnapshots,
                            budget = BudgetSnapshot(
                                budget.id, budget.period, budget.scope, budget.categoryId,
                                budget.amountMinor, budget.ratioBps, budget.effectiveFrom, budget.effectiveTo,
                            ),
                            dateIso = planningState.todayIso,
                            accountingCycleStartDay = uiState.settings.accountingCycleStartDay,
                        )
                        val ratio = if (budget.amountMinor > 0L) (usedMinor.toFloat() / budget.amountMinor.toFloat()).coerceIn(0f, 1f) else 0f

                        YuliangCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(scopeLabel, style = typography.cardTitle, color = colors.textPrimary)
                                    MicroTag(
                                        text = if (budget.period == BudgetPeriod.MONTHLY) "月预算" else "日预算",
                                        containerColor = colors.statusInfoSoft,
                                        contentColor = colors.statusInfo,
                                    )
                                }
                                Text(Money.formatYuan(budget.amountMinor, withSymbol = true), style = typography.amountSmall, color = colors.textPrimary)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "生效 ${budget.effectiveFrom} ~ ${budget.effectiveTo ?: "长期"} · 当期已用 ${Money.formatYuan(usedMinor, withSymbol = true)}",
                                style = typography.numericCaption,
                                color = colors.textSecondary,
                            )
                            Spacer(Modifier.height(6.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(CircleShape)
                                    .background(colors.surfaceVariant),
                            ) {
                                if (ratio > 0f) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(ratio)
                                            .fillMaxHeight()
                                            .clip(CircleShape)
                                            .background(if (usedMinor > budget.amountMinor) colors.statusDanger else colors.statusSafe),
                                    )
                                }
                            }
                            Spacer(Modifier.height(spacing.xs))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                YuliangCapsule(
                                    text = "删除",
                                    containerColor = colors.statusDangerSoft,
                                    contentColor = colors.statusDanger,
                                    borderColor = colors.statusDangerBorder,
                                    onClick = { deletingBudget = budget },
                                )
                                YuliangCapsule(text = "修改规则", onClick = { editingBudget = true to budget })
                            }
                        }
                    }
                }
            }

            PlanningSection.GOALS_RESERVATIONS -> {
                // 储蓄目标区
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("储蓄目标（不自动产生应付账单）", style = typography.label, color = colors.textSecondary)
                        YuliangCapsule(
                            text = "新建目标",
                            leadingIcon = Icons.Rounded.Add,
                            containerColor = colors.primaryAction,
                            contentColor = colors.onPrimaryAction,
                            onClick = { editingGoal = true to null },
                        )
                    }
                }

                if (planningState.goals.isEmpty()) {
                    item {
                        YuliangCard { Text("尚未创建储蓄目标", style = typography.bodySecondary, color = colors.textSecondary) }
                    }
                } else {
                    items(planningState.goals, key = { "goal-${it.id}" }) { goal ->
                        val gRes = goalResByGoalId[goal.id]
                        val resBal = gRes?.let { planningState.reservationBalances.getOrDefault(it.id, 0L) } ?: 0L
                        val advice = PlanningEngine.computeSavingsAdvice(goal.targetAmountMinor, resBal, goal.deadline, planningState.todayIso)
                        val ratio = if (goal.targetAmountMinor > 0L) (resBal.toFloat() / goal.targetAmountMinor.toFloat()).coerceIn(0f, 1f) else 0f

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
                                    Text(goal.name, style = typography.cardTitle, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val st = when (goal.status) {
                                        GoalStatus.ACTIVE -> Triple("进行中", colors.statusSafeSoft, colors.statusSafe)
                                        GoalStatus.COMPLETED -> Triple("已完成", colors.statusInfoSoft, colors.statusInfo)
                                        GoalStatus.ABANDONED -> Triple("已放弃", colors.surfaceVariant, colors.textMuted)
                                    }
                                    MicroTag(st.first, st.second, st.third)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    YuliangCapsule(
                                        text = "删除",
                                        containerColor = colors.statusDangerSoft,
                                        contentColor = colors.statusDanger,
                                        borderColor = colors.statusDangerBorder,
                                        onClick = { deletingGoal = goal },
                                    )
                                    YuliangCapsule(text = "管理", onClick = { editingGoal = true to goal })
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "已预留 ${Money.formatYuan(resBal, withSymbol = true)} / 目标 ${Money.formatYuan(goal.targetAmountMinor, withSymbol = true)}${goal.deadline?.let { " · 截止 $it" } ?: ""}",
                                style = typography.numericCaption,
                                color = colors.textSecondary,
                            )
                            if (goal.status == GoalStatus.ACTIVE && advice.dailyMinor != null && advice.gapMinor > 0L) {
                                Text(
                                    text = "每日建议存 ${Money.formatYuan(advice.dailyMinor!!, withSymbol = true)}",
                                    style = typography.caption,
                                    color = colors.statusInfo,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(CircleShape)
                                    .background(colors.surfaceVariant),
                            ) {
                                if (ratio > 0f) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(ratio)
                                            .fillMaxHeight()
                                            .clip(CircleShape)
                                            .background(colors.statusSafe),
                                    )
                                }
                            }
                        }
                    }
                }

                // 专款容器区
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = spacing.xs),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("专款预留容器", style = typography.label, color = colors.textSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            YuliangCapsule(
                                text = "重分配",
                                leadingIcon = Icons.Rounded.SwapHoriz,
                                onClick = { showMoveReservation = true },
                            )
                            YuliangCapsule(
                                text = "新建专款",
                                leadingIcon = Icons.Rounded.Add,
                                containerColor = colors.primaryAction,
                                contentColor = colors.onPrimaryAction,
                                onClick = { showCreateReservation = true },
                            )
                        }
                    }
                }

                val activeReservations = planningState.reservations.filter { it.archivedAt == null }
                val archivedReservations = planningState.reservations.filter { it.archivedAt != null }

                if (activeReservations.isEmpty()) {
                    item {
                        YuliangCard { Text("暂无活跃专款容器", style = typography.bodySecondary, color = colors.textSecondary) }
                    }
                } else {
                    items(activeReservations, key = { "res-${it.id}" }) { res ->
                        val bal = planningState.reservationBalances.getOrDefault(res.id, 0L)
                        val typeLabel = when (res.targetType) {
                            ReservationTargetType.FREE -> "自由专款"
                            ReservationTargetType.GOAL -> "目标专款"
                            ReservationTargetType.OCCURRENCE -> "账单专款"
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
                                    Text(res.name, style = typography.cardTitle, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    MicroTag(typeLabel, colors.surfaceVariant, colors.textSecondary)
                                }
                                Text(
                                    text = Money.formatYuan(bal, withSymbol = true),
                                    style = typography.amountMedium,
                                    color = colors.statusSafe,
                                )
                            }
                            Spacer(Modifier.height(spacing.xs))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                YuliangCapsule(
                                    text = "+ 分配",
                                    containerColor = colors.statusSafeSoft,
                                    contentColor = colors.statusSafe,
                                    borderColor = colors.statusSafeBorder,
                                    onClick = { adjustingRes = res to true },
                                )
                                if (bal > 0L) {
                                    YuliangCapsule(
                                        text = "- 释放",
                                        onClick = { adjustingRes = res to false },
                                    )
                                }
                                if (res.targetType != ReservationTargetType.OCCURRENCE) {
                                    YuliangCapsule(
                                        text = "专款消费",
                                        onClick = { consumingRes = res },
                                    )
                                }
                                if (bal == 0L) {
                                    YuliangCapsule(
                                        text = "归档",
                                        onClick = {
                                            onArchiveReservation(res.id, res.revision, { actionError = null }) { actionError = it }
                                        },
                                    )
                                    YuliangCapsule(
                                        text = "删除",
                                        containerColor = colors.statusDangerSoft,
                                        contentColor = colors.statusDanger,
                                        borderColor = colors.statusDangerBorder,
                                        onClick = { deletingReservation = res },
                                    )
                                }
                            }
                        }
                    }
                }

                if (archivedReservations.isNotEmpty()) {
                    item {
                        Text(
                            text = if (showArchivedReservations) "收起已归档容器 (${archivedReservations.size})" else "查看已归档容器 (${archivedReservations.size})",
                            style = typography.label,
                            color = colors.statusInfo,
                            modifier = Modifier
                                .clickable { showArchivedReservations = !showArchivedReservations }
                                .padding(vertical = 4.dp),
                        )
                    }
                    if (showArchivedReservations) {
                        items(archivedReservations, key = { "archres-${it.id}" }) { res ->
                            YuliangCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(res.name, style = typography.body, color = colors.textSecondary, modifier = Modifier.weight(1f))
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        YuliangCapsule(
                                            text = "取消归档",
                                            onClick = {
                                                onUnarchiveReservation(res.id, res.revision, { actionError = null }) { actionError = it }
                                            },
                                        )
                                        YuliangCapsule(
                                            text = "删除",
                                            containerColor = colors.statusDangerSoft,
                                            contentColor = colors.statusDanger,
                                            borderColor = colors.statusDangerBorder,
                                            onClick = { deletingReservation = res },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ==================== 弹窗挂载区 ====================

    if (showCreatePlan) {
        CreatePlanDialog(
            accounts = uiState.accounts,
            categories = uiState.categories,
            sources = uiState.incomeSources,
            todayIso = planningState.todayIso,
            onDismiss = { showCreatePlan = false },
            onSubmit = onCreatePlan,
        )
    }
    renamingPlan?.let { p ->
        RenamePlanDialog(
            plan = p,
            onDismiss = { renamingPlan = null },
            onSubmit = onRenamePlan,
        )
    }
    changingTermsPlan?.let { p ->
        ChangePlanTermsDialog(
            plan = p,
            accounts = uiState.accounts,
            categories = uiState.categories,
            sources = uiState.incomeSources,
            todayIso = planningState.todayIso,
            onDismiss = { changingTermsPlan = null },
            onSubmit = onChangePlanTerms,
        )
    }
    stoppingPlan?.let { p ->
        StopPlanDialog(
            plan = p,
            planOccurrences = planningState.occurrences.filter { it.planId == p.id },
            settledOccurrenceIds = settledOccIds,
            todayIso = planningState.todayIso,
            onDismiss = { stoppingPlan = null },
            onSubmit = onStopPlan,
        )
    }
    successorOldPlan?.let { p ->
        SuccessorPlanDialog(
            oldPlan = p,
            oldPlanOccurrences = planningState.occurrences.filter { it.planId == p.id },
            settledOccurrenceIds = settledOccIds,
            accounts = uiState.accounts,
            categories = uiState.categories,
            sources = uiState.incomeSources,
            todayIso = planningState.todayIso,
            onDismiss = { successorOldPlan = null },
            onSubmit = onCreateSuccessorPlan,
        )
    }
    settlingPair?.let { (occ, linkMode) ->
        val billRes = billResByOccId[occ.id]
        val billBal = billRes?.let { planningState.reservationBalances.getOrDefault(it.id, 0L) } ?: 0L
        SettleOccurrenceDialog(
            occurrence = occ,
            accounts = uiState.accounts,
            transactions = uiState.transactions,
            billReservationBalanceMinor = billBal,
            todayIso = planningState.todayIso,
            initialLinkMode = linkMode,
            onDismiss = { settlingPair = null },
            onSubmit = onSettleOccurrence,
        )
    }
    editingOcc?.let { occ ->
        EditOccurrenceDialog(
            occurrence = occ,
            accounts = uiState.accounts,
            onDismiss = { editingOcc = null },
            onSubmit = onEditOccurrence,
        )
    }
    undoingTx?.let { tx ->
        UndoSettlementDialog(
            transaction = tx,
            onDismiss = { undoingTx = null },
            onDetachOnly = {
                onDetachTransaction(tx.id, tx.revision, { undoingTx = null; actionError = null }) {
                    undoingTx = null
                    actionError = it
                }
            },
            onDeleteTransaction = {
                onDeleteSettledTransaction(tx, { undoingTx = null; actionError = null }) {
                    undoingTx = null
                    actionError = it
                }
            },
        )
    }
    editingBudget?.let { (_, budget) ->
        SaveBudgetDialog(
            existing = budget,
            categories = uiState.categories,
            todayIso = planningState.todayIso,
            accountingCycleStartDay = uiState.settings.accountingCycleStartDay,
            onDismiss = { editingBudget = null },
            onSubmit = onSaveBudget,
        )
    }
    deletingBudget?.let { budget ->
        val scopeLabel = if (budget.scope == BudgetScope.ALL_EXPENSE) {
            "全支出"
        } else {
            categoriesById[budget.categoryId]?.name ?: "指定分类"
        }
        val periodLabel = if (budget.period == BudgetPeriod.MONTHLY) "月预算" else "日预算"
        AlertDialog(
            onDismissRequest = { deletingBudget = null },
            title = { Text("确认删除预算规则？", style = typography.sectionTitle) },
            text = {
                Text(
                    text = "将删除「$scopeLabel · $periodLabel」（限额 ${Money.formatYuan(budget.amountMinor, withSymbol = true)}，生效 ${budget.effectiveFrom} ~ ${budget.effectiveTo ?: "长期"}）。此操作不影响已有实际流水。",
                    style = typography.bodySecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteBudget(
                            budget.id,
                            budget.revision,
                            {
                                deletingBudget = null
                                actionError = null
                            },
                            { err ->
                                deletingBudget = null
                                actionError = err
                            },
                        )
                    },
                ) { Text("确认删除", color = colors.statusDanger) }
            },
            dismissButton = {
                TextButton(onClick = { deletingBudget = null }) { Text("取消") }
            },
        )
    }
    editingGoal?.let { (_, goal) ->
        val resBal = goal?.let { g ->
            goalResByGoalId[g.id]?.let { planningState.reservationBalances.getOrDefault(it.id, 0L) } ?: 0L
        } ?: 0L
        SaveGoalDialog(
            existing = goal,
            reservedMinor = resBal,
            onDismiss = { editingGoal = null },
            onSubmit = onSaveGoal,
        )
    }
    if (showCreateReservation) {
        CreateReservationDialog(
            goals = planningState.goals,
            pendingBillOccurrences = planningState.pendingOccurrences,
            existingReservations = planningState.reservations,
            onDismiss = { showCreateReservation = false },
            onSubmit = onCreateReservation,
        )
    }
    adjustingRes?.let { (res, isAllocate) ->
        AdjustReservationDialog(
            reservation = res,
            currentBalanceMinor = planningState.reservationBalances.getOrDefault(res.id, 0L),
            freeCashMinor = planningState.freeCashMinor,
            isAllocate = isAllocate,
            onDismiss = { adjustingRes = null },
            onSubmit = onAdjustReservation,
        )
    }
    if (showMoveReservation) {
        MoveReservationDialog(
            reservations = planningState.reservations,
            balances = planningState.reservationBalances,
            onDismiss = { showMoveReservation = false },
            onSubmit = onMoveReservation,
        )
    }
    consumingRes?.let { res ->
        ConsumeReservationDialog(
            reservation = res,
            reservationBalanceMinor = planningState.reservationBalances.getOrDefault(res.id, 0L),
            accounts = uiState.accounts,
            categories = uiState.categories,
            todayIso = planningState.todayIso,
            onDismiss = { consumingRes = null },
            onSubmit = onConsumeReservation,
        )
    }
    deletingGoal?.let { goal ->
        val resBal = goalResByGoalId[goal.id]?.let { planningState.reservationBalances.getOrDefault(it.id, 0L) } ?: 0L
        AlertDialog(
            onDismissRequest = { deletingGoal = null },
            title = { Text("确认删除储蓄目标？", style = typography.sectionTitle) },
            text = {
                Text(
                    text = if (resBal > 0L) {
                        "「${goal.name}」关联专款尚有 ${Money.formatYuan(resBal, withSymbol = true)}，请先释放或重分配专款余额后再删除。"
                    } else {
                        "将永久删除储蓄目标「${goal.name}」及空关联专款容器。若已关联真实消费流水则不允许硬删。"
                    },
                    style = typography.bodySecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteGoal(
                            goal.id,
                            goal.revision,
                            {
                                deletingGoal = null
                                actionError = null
                            },
                            { err ->
                                deletingGoal = null
                                actionError = err
                            },
                        )
                    },
                ) { Text("确认删除", color = colors.statusDanger) }
            },
            dismissButton = {
                TextButton(onClick = { deletingGoal = null }) { Text("取消") }
            },
        )
    }
    deletingReservation?.let { res ->
        AlertDialog(
            onDismissRequest = { deletingReservation = null },
            title = { Text("确认删除专款容器？", style = typography.sectionTitle) },
            text = {
                Text(
                    text = "将永久删除专款容器「${res.name}」及其非消费分配/释放记录。若已关联真实专款消费流水，请使用「归档」。",
                    style = typography.bodySecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteReservation(
                            res.id,
                            res.revision,
                            {
                                deletingReservation = null
                                actionError = null
                            },
                            { err ->
                                deletingReservation = null
                                actionError = err
                            },
                        )
                    },
                ) { Text("确认删除", color = colors.statusDanger) }
            },
            dismissButton = {
                TextButton(onClick = { deletingReservation = null }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun CompactAmountStat(
    label: String,
    amountMinor: Long,
    valueColor: androidx.compose.ui.graphics.Color,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = typography.micro, color = colors.textSecondary, maxLines = 1, softWrap = false)
        Text(
            text = Money.formatYuan(amountMinor, withSymbol = true),
            style = typography.amountSmall,
            color = valueColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

package app.yuliang.android.ui.planning

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuliang.android.data.db.entity.AccountEntity
import app.yuliang.android.data.db.entity.BudgetEntity
import app.yuliang.android.data.db.entity.CategoryEntity
import app.yuliang.android.data.db.entity.GoalEntity
import app.yuliang.android.data.db.entity.IncomeSourceEntity
import app.yuliang.android.data.db.entity.OccurrenceEntity
import app.yuliang.android.data.db.entity.PlanEntity
import app.yuliang.android.data.db.entity.ReservationEntity
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.android.data.repository.PatchField
import app.yuliang.android.data.repository.PlanningRepository
import app.yuliang.android.ui.components.MicroTag
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangHairlineDivider
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.calendar.AccountingPeriod
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.model.BudgetPeriod
import app.yuliang.core.model.BudgetScope
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.GoalStatus
import app.yuliang.core.model.OccurrenceDisposition
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.PlanSchedule
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
import app.yuliang.core.planning.OccurrenceSnapshot
import app.yuliang.core.planning.PlanTermsChange
import app.yuliang.core.planning.PlanningEngine
import java.util.UUID

@Composable
internal fun CreatePlanDialog(
    accounts: List<AccountEntity>,
    categories: List<CategoryEntity>,
    sources: List<IncomeSourceEntity>,
    todayIso: String,
    onDismiss: () -> Unit,
    onSubmit: (
        command: PlanningRepository.CreatePlanCommand,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val activeAccounts = remember(accounts) { accounts.filter { it.archivedAt == null } }
    val activeCategories = remember(categories) { categories.filter { it.archivedAt == null } }
    val activeSources = remember(sources) { sources.filter { it.archivedAt == null } }

    var kind by remember { mutableStateOf(PlanKind.BILL) }
    var name by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var schedule by remember { mutableStateOf(PlanSchedule.MONTHLY) }
    var intervalText by remember { mutableStateOf("1") }
    var anchorDate by remember { mutableStateOf(todayIso) }
    var accountId by remember { mutableStateOf<String?>(activeAccounts.firstOrNull()?.id) }

    val kindCategories = remember(activeCategories, kind) {
        val targetKind = if (kind == PlanKind.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        activeCategories.filter { it.kind == targetKind }
    }
    var categoryId by remember(kind) { mutableStateOf(kindCategories.firstOrNull()?.id.orEmpty()) }
    var sourceId by remember(kind) { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建计划", style = typography.sectionTitle) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    YuliangCapsule(
                        text = "定期账单(支出)",
                        containerColor = if (kind == PlanKind.BILL) colors.primaryAction else colors.surfaceVariant,
                        contentColor = if (kind == PlanKind.BILL) colors.onPrimaryAction else colors.textPrimary,
                        onClick = { kind = PlanKind.BILL },
                    )
                    YuliangCapsule(
                        text = "定期收入",
                        containerColor = if (kind == PlanKind.INCOME) colors.primaryAction else colors.surfaceVariant,
                        contentColor = if (kind == PlanKind.INCOME) colors.onPrimaryAction else colors.textPrimary,
                        onClick = { kind = PlanKind.INCOME },
                    )
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("计划名称（如 GPT / 工资）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("预计金额（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    YuliangCapsule(
                        text = "按月周期",
                        containerColor = if (schedule == PlanSchedule.MONTHLY) colors.primaryAction else colors.surfaceVariant,
                        contentColor = if (schedule == PlanSchedule.MONTHLY) colors.onPrimaryAction else colors.textPrimary,
                        onClick = { schedule = PlanSchedule.MONTHLY },
                    )
                    YuliangCapsule(
                        text = "一次性",
                        containerColor = if (schedule == PlanSchedule.ONCE) colors.primaryAction else colors.surfaceVariant,
                        contentColor = if (schedule == PlanSchedule.ONCE) colors.onPrimaryAction else colors.textPrimary,
                        onClick = { schedule = PlanSchedule.ONCE },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = anchorDate,
                        onValueChange = { anchorDate = it },
                        label = { Text("首期/锚点日") },
                        singleLine = true,
                        modifier = Modifier.weight(1.4f),
                    )
                    if (schedule == PlanSchedule.MONTHLY) {
                        OutlinedTextField(
                            value = intervalText,
                            onValueChange = { intervalText = it },
                            label = { Text("间隔月数") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Text("分类", style = typography.label, color = colors.textSecondary)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    kindCategories.forEach { cat ->
                        val selected = categoryId == cat.id
                        YuliangCapsule(
                            text = cat.name,
                            containerColor = if (selected) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (selected) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { categoryId = cat.id },
                        )
                    }
                }
                if (kind == PlanKind.INCOME && activeSources.isNotEmpty()) {
                    Text("收入来源（可选）", style = typography.label, color = colors.textSecondary)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        YuliangCapsule(
                            text = "不指定",
                            containerColor = if (sourceId == null) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (sourceId == null) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { sourceId = null },
                        )
                        activeSources.forEach { src ->
                            val selected = sourceId == src.id
                            YuliangCapsule(
                                text = src.name,
                                containerColor = if (selected) colors.primaryAction else colors.surfaceVariant,
                                contentColor = if (selected) colors.onPrimaryAction else colors.textPrimary,
                                onClick = { sourceId = src.id },
                            )
                        }
                    }
                }
                Text("默认账户（可选）", style = typography.label, color = colors.textSecondary)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    YuliangCapsule(
                        text = "待分配",
                        containerColor = if (accountId == null) colors.primaryAction else colors.surfaceVariant,
                        contentColor = if (accountId == null) colors.onPrimaryAction else colors.textPrimary,
                        onClick = { accountId = null },
                    )
                    activeAccounts.forEach { acc ->
                        val selected = accountId == acc.id
                        YuliangCapsule(
                            text = acc.name,
                            containerColor = if (selected) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (selected) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { accountId = acc.id },
                        )
                    }
                }
                if (errorText != null) {
                    Text(errorText!!, style = typography.caption, color = colors.statusDanger)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val amount = runCatching { Money.parseStrict(amountText.trim()) }.getOrNull()
                    val interval = if (schedule == PlanSchedule.ONCE) 1 else (intervalText.trim().toIntOrNull() ?: 0)
                    when {
                        name.isBlank() -> errorText = "请填写计划名称"
                        amount == null || amount <= 0L -> errorText = "请输入大于 0 的有效金额"
                        !LedgerDate.isValid(anchorDate.trim()) -> errorText = "首期日期格式须为 YYYY-MM-DD"
                        interval !in 1..120 -> errorText = "间隔月数须在 1–120 之间"
                        categoryId.isBlank() -> errorText = "请选择分类"
                        else -> onSubmit(
                            PlanningRepository.CreatePlanCommand(
                                id = UUID.randomUUID().toString(),
                                name = name.trim(),
                                kind = kind,
                                amountMinor = amount,
                                categoryId = categoryId,
                                sourceId = if (kind == PlanKind.INCOME) sourceId else null,
                                accountId = accountId,
                                schedule = schedule,
                                intervalMonths = interval,
                                anchorDate = anchorDate.trim(),
                            ),
                            onDismiss,
                            { errorText = it },
                        )
                    }
                },
            ) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun RenamePlanDialog(
    plan: PlanEntity,
    onDismiss: () -> Unit,
    onSubmit: (planId: String, expectedRevision: Int, newName: String, onDone: () -> Unit, onError: (String) -> Unit) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    var name by remember(plan) { mutableStateOf(plan.name) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名计划", style = typography.sectionTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("新名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (errorText != null) Text(errorText!!, style = typography.caption, color = colors.statusDanger)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (name.isBlank()) {
                        errorText = "名称不能为空"
                    } else {
                        onSubmit(plan.id, plan.revision, name.trim(), onDismiss) { errorText = it }
                    }
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun ChangePlanTermsDialog(
    plan: PlanEntity,
    accounts: List<AccountEntity>,
    categories: List<CategoryEntity>,
    sources: List<IncomeSourceEntity>,
    todayIso: String,
    onDismiss: () -> Unit,
    onSubmit: (
        planId: String,
        expectedRevision: Int,
        change: PlanTermsChange,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val activeAccounts = remember(accounts) { accounts.filter { it.archivedAt == null } }
    val kindCats = remember(categories, plan.kind) {
        val target = if (plan.kind == PlanKind.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        categories.filter { it.kind == target && it.archivedAt == null }
    }
    val activeSources = remember(sources) { sources.filter { it.archivedAt == null } }

    var effectiveFrom by remember { mutableStateOf(todayIso) }
    var amountText by remember { mutableStateOf(Money.formatYuan(plan.amountMinor)) }
    var categoryId by remember { mutableStateOf(plan.categoryId) }
    var sourceId by remember { mutableStateOf(plan.sourceId) }
    var accountId by remember { mutableStateOf(plan.accountId) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("变更未来条款 · ${plan.name}", style = typography.sectionTitle) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "仅影响 scheduledDate ≥ 生效日 的未结清实例，保留手动覆盖字段，已结与过去期不改。",
                    style = typography.caption,
                    color = colors.textSecondary,
                )
                OutlinedTextField(
                    value = effectiveFrom,
                    onValueChange = { effectiveFrom = it },
                    label = { Text("生效日期（≥ 今天 $todayIso）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("新预计金额（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("分类", style = typography.label, color = colors.textSecondary)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    kindCats.forEach { cat ->
                        val sel = categoryId == cat.id
                        YuliangCapsule(
                            text = cat.name,
                            containerColor = if (sel) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (sel) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { categoryId = cat.id },
                        )
                    }
                }
                if (plan.kind == PlanKind.INCOME && activeSources.isNotEmpty()) {
                    Text("收入来源", style = typography.label, color = colors.textSecondary)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        YuliangCapsule(
                            text = "不指定",
                            containerColor = if (sourceId == null) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (sourceId == null) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { sourceId = null },
                        )
                        activeSources.forEach { s ->
                            val sel = sourceId == s.id
                            YuliangCapsule(
                                text = s.name,
                                containerColor = if (sel) colors.primaryAction else colors.surfaceVariant,
                                contentColor = if (sel) colors.onPrimaryAction else colors.textPrimary,
                                onClick = { sourceId = s.id },
                            )
                        }
                    }
                }
                Text("默认账户", style = typography.label, color = colors.textSecondary)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    YuliangCapsule(
                        text = "待分配",
                        containerColor = if (accountId == null) colors.primaryAction else colors.surfaceVariant,
                        contentColor = if (accountId == null) colors.onPrimaryAction else colors.textPrimary,
                        onClick = { accountId = null },
                    )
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
                if (errorText != null) Text(errorText!!, style = typography.caption, color = colors.statusDanger)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val amt = runCatching { Money.parseStrict(amountText.trim()) }.getOrNull()
                    when {
                        !LedgerDate.isValid(effectiveFrom.trim()) || effectiveFrom.trim() < todayIso ->
                            errorText = "生效日期不能早于今天"
                        amt == null || amt <= 0L -> errorText = "金额无效"
                        else -> onSubmit(
                            plan.id,
                            plan.revision,
                            PlanTermsChange(
                                effectiveFrom = effectiveFrom.trim(),
                                amountMinor = amt,
                                categoryId = categoryId,
                                sourceId = if (plan.kind == PlanKind.INCOME) sourceId else null,
                                accountId = accountId,
                            ),
                            onDismiss,
                            { errorText = it },
                        )
                    }
                },
            ) { Text("应用变更") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun StopPlanDialog(
    plan: PlanEntity,
    planOccurrences: List<OccurrenceEntity>,
    settledOccurrenceIds: Set<String>,
    todayIso: String,
    onDismiss: () -> Unit,
    onSubmit: (
        planId: String,
        expectedRevision: Int,
        effectiveFrom: String,
        keepIds: List<String>,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    var effectiveFrom by remember { mutableStateOf(todayIso) }
    var keepIds by remember { mutableStateOf(setOf<String>()) }
    var errorText by remember { mutableStateOf<String?>(null) }

    // 跨界或未来可保留的 OPEN 实例（包含未结清与已提前结清实例）
    val boundaryOpenOccs = remember(planOccurrences, effectiveFrom) {
        planOccurrences
            .filter {
                it.disposition == OccurrenceDisposition.OPEN &&
                    (it.scheduledDate >= effectiveFrom || it.dueDate >= effectiveFrom)
            }
            .sortedBy { it.scheduledDate }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("停止计划 · ${plan.name}", style = typography.sectionTitle) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "停止生效日 exclusive，结束边界将设为生效日前一天。未保留的跨界待确认实例将自动取消并释放账单专款。",
                    style = typography.caption,
                    color = colors.textSecondary,
                )
                OutlinedTextField(
                    value = effectiveFrom,
                    onValueChange = { effectiveFrom = it },
                    label = { Text("停止生效日（≥ 今天 $todayIso）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (boundaryOpenOccs.isNotEmpty()) {
                    Text("明确保留跨界期次（含已提前结清）：", style = typography.label, color = colors.textPrimary)
                    boundaryOpenOccs.forEach { occ ->
                        val isSettled = occ.id in settledOccurrenceIds
                        val checked = occ.id in keepIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    keepIds = if (checked) keepIds - occ.id else keepIds + occ.id
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { c ->
                                    keepIds = if (c) keepIds + occ.id else keepIds - occ.id
                                },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "账期 ${occ.scheduledDate} / 到期 ${occ.dueDate}",
                                        style = typography.numericCaption,
                                        color = colors.textPrimary,
                                    )
                                    MicroTag(
                                        text = if (isSettled) "已提前结清" else "待确认",
                                        containerColor = if (isSettled) colors.statusInfoSoft else colors.statusWarnSoft,
                                        contentColor = if (isSettled) colors.statusInfo else colors.statusWarn,
                                    )
                                }
                                Text(
                                    text = Money.formatYuan(occ.expectedAmountMinor, withSymbol = true),
                                    style = typography.caption,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                    }
                }
                if (errorText != null) Text(errorText!!, style = typography.caption, color = colors.statusDanger)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val eff = effectiveFrom.trim()
                    if (!LedgerDate.isValid(eff) || eff < todayIso) {
                        errorText = "停止生效日不得早于今天"
                    } else {
                        val validKeepIds = keepIds.filter { id -> boundaryOpenOccs.any { it.id == id } }
                        onSubmit(plan.id, plan.revision, eff, validKeepIds, onDismiss) { errorText = it }
                    }
                },
            ) { Text("确认停止", color = colors.statusDanger) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun SuccessorPlanDialog(
    oldPlan: PlanEntity,
    oldPlanOccurrences: List<OccurrenceEntity>,
    settledOccurrenceIds: Set<String>,
    accounts: List<AccountEntity>,
    categories: List<CategoryEntity>,
    sources: List<IncomeSourceEntity>,
    todayIso: String,
    onDismiss: () -> Unit,
    onSubmit: (
        oldPlanId: String,
        expectedRevision: Int,
        effectiveFrom: String,
        successor: PlanningRepository.CreatePlanCommand,
        keepIds: List<String>,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val activeAccounts = remember(accounts) { accounts.filter { it.archivedAt == null } }
    val kindCats = remember(categories, oldPlan.kind) {
        val target = if (oldPlan.kind == PlanKind.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        categories.filter { it.kind == target && it.archivedAt == null }
    }
    val activeSources = remember(sources) { sources.filter { it.archivedAt == null } }

    var effectiveFrom by remember { mutableStateOf(todayIso) }
    var keepIds by remember { mutableStateOf(setOf<String>()) }

    val protectedMax = remember(oldPlanOccurrences, settledOccurrenceIds, keepIds, effectiveFrom) {
        val occSnaps = oldPlanOccurrences.map {
            OccurrenceSnapshot(
                id = it.id, planId = it.planId, sequence = it.sequence,
                scheduledDate = it.scheduledDate, dueDate = it.dueDate,
                expectedAmountMinor = it.expectedAmountMinor, kind = it.kind,
                nameSnapshot = it.nameSnapshot, categoryId = it.categoryId,
                sourceId = it.sourceId, accountId = it.accountId, disposition = it.disposition,
            )
        }
        PlanningEngine.findSuccessorProtectedMaxDate(
            planOccurrences = occSnaps,
            settledOccurrenceIds = settledOccurrenceIds,
            keepIds = keepIds,
            effectiveFrom = effectiveFrom,
        )
    }

    val defaultAnchor = remember(effectiveFrom, protectedMax) {
        if (protectedMax != null && protectedMax >= effectiveFrom) {
            LedgerDate.addDays(protectedMax, 1L)
        } else {
            effectiveFrom
        }
    }

    var nextName by remember { mutableStateOf("${oldPlan.name}（新周期）") }
    var amountText by remember { mutableStateOf(Money.formatYuan(oldPlan.amountMinor)) }
    var schedule by remember { mutableStateOf(PlanSchedule.MONTHLY) }
    var intervalText by remember { mutableStateOf("12") }
    var anchorDate by remember(defaultAnchor) { mutableStateOf(defaultAnchor) }
    var categoryId by remember { mutableStateOf(oldPlan.categoryId) }
    var sourceId by remember { mutableStateOf(oldPlan.sourceId) }
    var accountId by remember { mutableStateOf(oldPlan.accountId) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val boundaryOpenOccs = remember(oldPlanOccurrences, effectiveFrom) {
        oldPlanOccurrences.filter {
            it.disposition == OccurrenceDisposition.OPEN &&
                (it.scheduledDate >= effectiveFrom || it.dueDate >= effectiveFrom)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("创建后继计划 · ${oldPlan.name}", style = typography.sectionTitle) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (protectedMax != null) {
                        "检测到已预付/保留义务至 $protectedMax，后继首期须严格晚于该日期。"
                    } else {
                        "同事务停止旧计划并创建同向后继计划；后继首期不得早于停止生效日。"
                    },
                    style = typography.caption,
                    color = if (protectedMax != null) colors.statusWarn else colors.textSecondary,
                )
                OutlinedTextField(
                    value = effectiveFrom,
                    onValueChange = { effectiveFrom = it },
                    label = { Text("旧计划停止生效日") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (boundaryOpenOccs.isNotEmpty()) {
                    Text("保留旧计划跨界实例：", style = typography.label, color = colors.textSecondary)
                    boundaryOpenOccs.forEach { occ ->
                        val isSettled = occ.id in settledOccurrenceIds
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = occ.id in keepIds,
                                onCheckedChange = { c -> keepIds = if (c) keepIds + occ.id else keepIds - occ.id },
                            )
                            Text(
                                text = "${occ.scheduledDate} (${if (isSettled) "已预付" else "待确认"})",
                                style = typography.numericCaption,
                            )
                        }
                    }
                }
                YuliangHairlineDivider()
                OutlinedTextField(
                    value = nextName,
                    onValueChange = { nextName = it },
                    label = { Text("后继计划名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("后继预计金额（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = anchorDate,
                        onValueChange = { anchorDate = it },
                        label = { Text("后继首期日期") },
                        singleLine = true,
                        modifier = Modifier.weight(1.4f),
                    )
                    OutlinedTextField(
                        value = intervalText,
                        onValueChange = { intervalText = it },
                        label = { Text("间隔月数") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    kindCats.forEach { cat ->
                        val sel = categoryId == cat.id
                        YuliangCapsule(
                            text = cat.name,
                            containerColor = if (sel) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (sel) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { categoryId = cat.id },
                        )
                    }
                }
                if (oldPlan.kind == PlanKind.INCOME && activeSources.isNotEmpty()) {
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        YuliangCapsule(
                            text = "不指定来源",
                            containerColor = if (sourceId == null) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (sourceId == null) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { sourceId = null },
                        )
                        activeSources.forEach { s ->
                            val sel = sourceId == s.id
                            YuliangCapsule(
                                text = s.name,
                                containerColor = if (sel) colors.primaryAction else colors.surfaceVariant,
                                contentColor = if (sel) colors.onPrimaryAction else colors.textPrimary,
                                onClick = { sourceId = s.id },
                            )
                        }
                    }
                }
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    YuliangCapsule(
                        text = "待分配",
                        containerColor = if (accountId == null) colors.primaryAction else colors.surfaceVariant,
                        contentColor = if (accountId == null) colors.onPrimaryAction else colors.textPrimary,
                        onClick = { accountId = null },
                    )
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
                if (errorText != null) Text(errorText!!, style = typography.caption, color = colors.statusDanger)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val amt = runCatching { Money.parseStrict(amountText.trim()) }.getOrNull()
                    val interval = intervalText.trim().toIntOrNull() ?: 0
                    val eff = effectiveFrom.trim()
                    val anch = anchorDate.trim()
                    when {
                        !LedgerDate.isValid(eff) || eff < todayIso -> errorText = "停止生效日不得早于今天"
                        nextName.isBlank() -> errorText = "请填写后继计划名称"
                        amt == null || amt <= 0L -> errorText = "金额无效"
                        !LedgerDate.isValid(anch) -> errorText = "首期日期格式无效"
                        interval !in 1..120 -> errorText = "间隔月数须在 1–120 之间"
                        else -> {
                            val validKeep = keepIds.filter { id -> boundaryOpenOccs.any { it.id == id } }
                            onSubmit(
                                oldPlan.id,
                                oldPlan.revision,
                                eff,
                                PlanningRepository.CreatePlanCommand(
                                    id = UUID.randomUUID().toString(),
                                    name = nextName.trim(),
                                    kind = oldPlan.kind,
                                    amountMinor = amt,
                                    categoryId = categoryId,
                                    sourceId = if (oldPlan.kind == PlanKind.INCOME) sourceId else null,
                                    accountId = accountId,
                                    schedule = schedule,
                                    intervalMonths = interval,
                                    anchorDate = anch,
                                ),
                                validKeep,
                                onDismiss,
                                { errorText = it },
                            )
                        }
                    }
                },
            ) { Text("确认创建后继") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun SettleOccurrenceDialog(
    occurrence: OccurrenceEntity,
    accounts: List<AccountEntity>,
    transactions: List<TransactionEntity>,
    billReservationBalanceMinor: Long,
    todayIso: String,
    initialLinkMode: Boolean = false,
    onDismiss: () -> Unit,
    onSubmit: (
        command: PlanningRepository.SettleOccurrenceCommand,
        operationId: String,
        onSettled: () -> Unit,
        onNeedNegativeConfirm: (String) -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val activeAccounts = remember(accounts) { accounts.filter { it.archivedAt == null } }
    val targetTxType = if (occurrence.kind == PlanKind.INCOME) TransactionType.INCOME else TransactionType.EXPENSE

    val candidateExistingTxs = remember(transactions, targetTxType) {
        transactions
            .filter { it.type == targetTxType && it.occurrenceId == null && it.goalId == null }
            .sortedByDescending { it.date }
            .take(30)
    }

    var linkExisting by remember { mutableStateOf(initialLinkMode) }
    var selectedExistingTxId by remember { mutableStateOf(candidateExistingTxs.firstOrNull()?.id) }
    var accountId by remember { mutableStateOf(occurrence.accountId ?: activeAccounts.firstOrNull()?.id.orEmpty()) }
    var amountText by remember { mutableStateOf(Money.formatYuan(occurrence.expectedAmountMinor)) }
    var dateText by remember { mutableStateOf(if (occurrence.dueDate <= todayIso) occurrence.dueDate else todayIso) }
    val defaultReserve = remember(occurrence.expectedAmountMinor, billReservationBalanceMinor) {
        minOf(occurrence.expectedAmountMinor, billReservationBalanceMinor)
    }
    var reserveText by remember { mutableStateOf(if (defaultReserve > 0L) Money.formatYuan(defaultReserve) else "") }
    var negativePrompt by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    val operationId = remember(occurrence.id) { UUID.randomUUID().toString() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("结清 · ${occurrence.nameSnapshot}", style = typography.sectionTitle) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    YuliangCapsule(
                        text = "新建真实流水",
                        containerColor = if (!linkExisting) colors.primaryAction else colors.surfaceVariant,
                        contentColor = if (!linkExisting) colors.onPrimaryAction else colors.textPrimary,
                        onClick = { linkExisting = false; errorText = null },
                    )
                    YuliangCapsule(
                        text = "关联已有流水 (${candidateExistingTxs.size})",
                        containerColor = if (linkExisting) colors.primaryAction else colors.surfaceVariant,
                        contentColor = if (linkExisting) colors.onPrimaryAction else colors.textPrimary,
                        onClick = { linkExisting = true; errorText = null },
                    )
                }

                if (!linkExisting) {
                    Text("付款/收款账户", style = typography.label, color = colors.textSecondary)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                    OutlinedTextField(
                        value = amountText,
                        onValueChange = { amountText = it },
                        label = { Text("实际金额（元）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = dateText,
                        onValueChange = { dateText = it },
                        label = { Text("实际日期（≤ $todayIso）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    if (candidateExistingTxs.isEmpty()) {
                        Text("暂无可关联的同向未绑定流水。", style = typography.bodySecondary, color = colors.textSecondary)
                    } else {
                        val accMap = remember(accounts) { accounts.associateBy { it.id } }
                        candidateExistingTxs.forEach { tx ->
                            val selected = selectedExistingTxId == tx.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedExistingTxId = tx.id }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = selected, onCheckedChange = { if (it) selectedExistingTxId = tx.id })
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${tx.date} · ${Money.formatYuan(tx.amountMinor, withSymbol = true)}",
                                        style = typography.amountSmall,
                                        color = colors.textPrimary,
                                    )
                                    Text(
                                        text = "${accMap[tx.accountId]?.name.orEmpty()} · ${tx.note.ifBlank { tx.counterparty.ifBlank { "无备注" } }}",
                                        style = typography.caption,
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                if (occurrence.kind == PlanKind.BILL && billReservationBalanceMinor > 0L) {
                    OutlinedTextField(
                        value = reserveText,
                        onValueChange = { reserveText = it },
                        label = { Text("抵扣当期账单专款（可用 ${Money.formatYuan(billReservationBalanceMinor, withSymbol = true)}）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (negativePrompt != null) {
                    Text(negativePrompt!!, style = typography.caption, color = colors.statusWarn)
                }
                if (errorText != null) {
                    Text(errorText!!, style = typography.caption, color = colors.statusDanger)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val reserveMinor = if (occurrence.kind == PlanKind.BILL && billReservationBalanceMinor > 0L) {
                        val raw = reserveText.trim()
                        if (raw.isEmpty()) 0L else runCatching { Money.parseStrict(raw) }.getOrNull()
                    } else {
                        null
                    }
                    if (reserveText.trim().isNotEmpty() && occurrence.kind == PlanKind.BILL && billReservationBalanceMinor > 0L && reserveMinor == null) {
                        errorText = "专款抵扣额格式无效"
                        return@TextButton
                    }

                    if (linkExisting) {
                        val existing = candidateExistingTxs.find { it.id == selectedExistingTxId }
                        if (existing == null) {
                            errorText = "请选择一笔已有流水"
                            return@TextButton
                        }
                        onSubmit(
                            PlanningRepository.SettleOccurrenceCommand(
                                occurrenceId = occurrence.id,
                                expectedRevision = occurrence.revision,
                                accountId = existing.accountId,
                                amountMinor = existing.amountMinor,
                                date = existing.date,
                                existingTxId = existing.id,
                                existingTxRevision = existing.revision,
                                reserveMinor = reserveMinor,
                                allowNegative = true,
                            ),
                            operationId,
                            onDismiss,
                            { negativePrompt = it },
                            { errorText = it },
                        )
                    } else {
                        val amt = runCatching { Money.parseStrict(amountText.trim()) }.getOrNull()
                        val d = dateText.trim()
                        when {
                            accountId.isBlank() -> errorText = "请选择账户"
                            amt == null || amt <= 0L -> errorText = "请输入有效金额"
                            !LedgerDate.isValid(d) || d > todayIso -> errorText = "日期须合法且不晚于今天"
                            else -> onSubmit(
                                PlanningRepository.SettleOccurrenceCommand(
                                    occurrenceId = occurrence.id,
                                    expectedRevision = occurrence.revision,
                                    accountId = accountId,
                                    amountMinor = amt,
                                    date = d,
                                    reserveMinor = reserveMinor,
                                    allowNegative = negativePrompt != null,
                                ),
                                operationId,
                                onDismiss,
                                { msg -> negativePrompt = "$msg（再次点击确认以允许负余额）" },
                                { errorText = it },
                            )
                        }
                    }
                },
            ) { Text(if (negativePrompt != null) "仍要负余额结清" else "确认结清") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun EditOccurrenceDialog(
    occurrence: OccurrenceEntity,
    accounts: List<AccountEntity>,
    onDismiss: () -> Unit,
    onSubmit: (
        occurrenceId: String,
        expectedRevision: Int,
        patch: PlanningRepository.EditOccurrencePatch,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val activeAccounts = remember(accounts) { accounts.filter { it.archivedAt == null } }

    var dueDate by remember(occurrence) { mutableStateOf(occurrence.dueDate) }
    var amountText by remember(occurrence) { mutableStateOf(Money.formatYuan(occurrence.expectedAmountMinor)) }
    var accountId by remember(occurrence) { mutableStateOf(occurrence.accountId) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("调整单期 · ${occurrence.nameSnapshot}", style = typography.sectionTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "原账期 ${occurrence.scheduledDate} 与期次序号保持不变，手动调整字段不随未来条款变更被覆盖。",
                    style = typography.caption,
                    color = colors.textSecondary,
                )
                OutlinedTextField(
                    value = dueDate,
                    onValueChange = { dueDate = it },
                    label = { Text("到期日期 (YYYY-MM-DD)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("预计金额（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("指定账户", style = typography.label, color = colors.textSecondary)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    YuliangCapsule(
                        text = "待分配",
                        containerColor = if (accountId == null) colors.primaryAction else colors.surfaceVariant,
                        contentColor = if (accountId == null) colors.onPrimaryAction else colors.textPrimary,
                        onClick = { accountId = null },
                    )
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
                if (errorText != null) Text(errorText!!, style = typography.caption, color = colors.statusDanger)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val d = dueDate.trim()
                    val amt = runCatching { Money.parseStrict(amountText.trim()) }.getOrNull()
                    when {
                        !LedgerDate.isValid(d) -> errorText = "日期无效"
                        amt == null || amt <= 0L -> errorText = "金额无效"
                        else -> onSubmit(
                            occurrence.id,
                            occurrence.revision,
                            PlanningRepository.EditOccurrencePatch(
                                dueDate = if (d != occurrence.dueDate) PatchField.Set(d) else PatchField.Unchanged,
                                expectedAmountMinor = if (amt != occurrence.expectedAmountMinor) PatchField.Set(amt) else PatchField.Unchanged,
                                accountId = if (accountId != occurrence.accountId) PatchField.Set(accountId) else PatchField.Unchanged,
                            ),
                            onDismiss,
                            { errorText = it },
                        )
                    }
                },
            ) { Text("保存修改") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun UndoSettlementDialog(
    transaction: TransactionEntity,
    onDismiss: () -> Unit,
    onDetachOnly: () -> Unit,
    onDeleteTransaction: () -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("撤销计划结清", style = typography.sectionTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "流水金额 ${Money.formatYuan(transaction.amountMinor, withSymbol = true)}（${transaction.date}）。请选择撤销方式：",
                    style = typography.bodySecondary,
                    color = colors.textPrimary,
                )
                Text(
                    "• 仅解除关联保留流水：恢复专款消费记录，账户真实余额保持不变。",
                    style = typography.caption,
                    color = colors.textSecondary,
                )
                Text(
                    "• 删除实际流水：恢复专款并删除该实际流水，同步回退账户真实余额。",
                    style = typography.caption,
                    color = colors.statusDanger,
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = onDetachOnly) { Text("仅解除关联") }
                TextButton(onClick = onDeleteTransaction) { Text("删除流水", color = colors.statusDanger) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun SaveBudgetDialog(
    existing: BudgetEntity?,
    categories: List<CategoryEntity>,
    todayIso: String,
    accountingCycleStartDay: Int,
    onDismiss: () -> Unit,
    onSubmit: (
        command: PlanningRepository.SaveBudgetCommand,
        expectedRevision: Int?,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val expenseCats = remember(categories) { categories.filter { it.kind == CategoryKind.EXPENSE && it.archivedAt == null } }

    var period by remember(existing) { mutableStateOf(existing?.period ?: BudgetPeriod.MONTHLY) }
    var scope by remember(existing) { mutableStateOf(existing?.scope ?: BudgetScope.ALL_EXPENSE) }
    var categoryId by remember(existing) { mutableStateOf(existing?.categoryId ?: expenseCats.firstOrNull()?.id) }
    var amountText by remember(existing) { mutableStateOf(existing?.let { Money.formatYuan(it.amountMinor) }.orEmpty()) }

    val currentWindowStart = remember(period, todayIso, accountingCycleStartDay) {
        if (period == BudgetPeriod.MONTHLY) {
            if (accountingCycleStartDay == 1) LedgerDate.monthWindow(todayIso).first
            else AccountingPeriod.forDate(LedgerDate.parse(todayIso), accountingCycleStartDay).startIso
        } else {
            todayIso
        }
    }
    val nextWindowStart = remember(period, todayIso, accountingCycleStartDay) {
        if (period == BudgetPeriod.MONTHLY) {
            if (accountingCycleStartDay == 1) {
                val curEnd = LedgerDate.monthWindow(todayIso).second
                LedgerDate.addDays(curEnd, 1L)
            } else {
                val curEnd = AccountingPeriod.forDate(LedgerDate.parse(todayIso), accountingCycleStartDay).endIso
                LedgerDate.addDays(curEnd, 1L)
            }
        } else {
            LedgerDate.addDays(todayIso, 1L)
        }
    }

    var effectiveFrom by remember(existing, currentWindowStart, nextWindowStart) {
        mutableStateOf(
            if (existing == null) currentWindowStart else nextWindowStart,
        )
    }
    var effectiveTo by remember(existing) { mutableStateOf(existing?.effectiveTo.orEmpty()) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "新建预算规则" else "修改预算规则", style = typography.sectionTitle) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (existing == null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        YuliangCapsule(
                            text = "按自然月",
                            containerColor = if (period == BudgetPeriod.MONTHLY) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (period == BudgetPeriod.MONTHLY) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { period = BudgetPeriod.MONTHLY },
                        )
                        YuliangCapsule(
                            text = "按每日",
                            containerColor = if (period == BudgetPeriod.DAILY) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (period == BudgetPeriod.DAILY) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { period = BudgetPeriod.DAILY },
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        YuliangCapsule(
                            text = "全部支出",
                            containerColor = if (scope == BudgetScope.ALL_EXPENSE) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (scope == BudgetScope.ALL_EXPENSE) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { scope = BudgetScope.ALL_EXPENSE },
                        )
                        YuliangCapsule(
                            text = "按支出分类",
                            containerColor = if (scope == BudgetScope.CATEGORY) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (scope == BudgetScope.CATEGORY) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { scope = BudgetScope.CATEGORY },
                        )
                    }
                    if (scope == BudgetScope.CATEGORY) {
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            expenseCats.forEach { cat ->
                                val sel = categoryId == cat.id
                                YuliangCapsule(
                                    text = cat.name,
                                    containerColor = if (sel) colors.primaryAction else colors.surfaceVariant,
                                    contentColor = if (sel) colors.onPrimaryAction else colors.textPrimary,
                                    onClick = { categoryId = cat.id },
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        "快速选择生效窗口（修改默认从下个窗口生效；也可显式重算当前窗口）：",
                        style = typography.caption,
                        color = colors.textSecondary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        YuliangCapsule(
                            text = "下个窗口 ($nextWindowStart)",
                            containerColor = if (effectiveFrom == nextWindowStart) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (effectiveFrom == nextWindowStart) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { effectiveFrom = nextWindowStart },
                        )
                        if (existing.effectiveFrom <= currentWindowStart) {
                            YuliangCapsule(
                                text = "当前窗口重算",
                                containerColor = if (effectiveFrom == existing.effectiveFrom) colors.primaryAction else colors.surfaceVariant,
                                contentColor = if (effectiveFrom == existing.effectiveFrom) colors.onPrimaryAction else colors.textPrimary,
                                onClick = { effectiveFrom = existing.effectiveFrom },
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("预算限额（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = effectiveFrom,
                    onValueChange = { effectiveFrom = it },
                    label = { Text("生效开始日 (YYYY-MM-DD)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = effectiveTo,
                    onValueChange = { effectiveTo = it },
                    label = { Text("结束日期（可选，留空长期有效）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (errorText != null) Text(errorText!!, style = typography.caption, color = colors.statusDanger)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val amt = runCatching { Money.parseStrict(amountText.trim()) }.getOrNull()
                    val from = effectiveFrom.trim()
                    val to = effectiveTo.trim().takeIf { it.isNotEmpty() }
                    when {
                        amt == null -> errorText = "金额格式无效"
                        !LedgerDate.isValid(from) -> errorText = "生效开始日无效"
                        to != null && !LedgerDate.isValid(to) -> errorText = "结束日期无效"
                        scope == BudgetScope.CATEGORY && categoryId.isNullOrBlank() -> errorText = "请选择支出分类"
                        else -> onSubmit(
                            PlanningRepository.SaveBudgetCommand(
                                id = existing?.id ?: UUID.randomUUID().toString(),
                                period = period,
                                scope = scope,
                                categoryId = if (scope == BudgetScope.CATEGORY) categoryId else null,
                                amountMinor = amt,
                                effectiveFrom = from,
                                effectiveTo = to,
                            ),
                            existing?.revision,
                            onDismiss,
                            { errorText = it },
                        )
                    }
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun SaveGoalDialog(
    existing: GoalEntity?,
    reservedMinor: Long,
    onDismiss: () -> Unit,
    onSubmit: (
        command: PlanningRepository.SaveGoalCommand,
        expectedRevision: Int?,
        releaseRemaining: Boolean,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    var name by remember(existing) { mutableStateOf(existing?.name.orEmpty()) }
    var targetText by remember(existing) { mutableStateOf(existing?.let { Money.formatYuan(it.targetAmountMinor) }.orEmpty()) }
    var deadline by remember(existing) { mutableStateOf(existing?.deadline.orEmpty()) }
    var status by remember(existing) { mutableStateOf(existing?.status ?: GoalStatus.ACTIVE) }
    var releaseRemaining by remember { mutableStateOf(true) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "新建储蓄目标" else "编辑储蓄目标", style = typography.sectionTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("目标名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = targetText,
                    onValueChange = { targetText = it },
                    label = { Text("目标金额（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = deadline,
                    onValueChange = { deadline = it },
                    label = { Text("目标截止日（可选 YYYY-MM-DD）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (existing != null) {
                    Text("目标状态", style = typography.label, color = colors.textSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GoalStatus.entries.forEach { s ->
                            val label = when (s) {
                                GoalStatus.ACTIVE -> "进行中"
                                GoalStatus.COMPLETED -> "已完成"
                                GoalStatus.ABANDONED -> "已放弃"
                            }
                            YuliangCapsule(
                                text = label,
                                containerColor = if (status == s) colors.primaryAction else colors.surfaceVariant,
                                contentColor = if (status == s) colors.onPrimaryAction else colors.textPrimary,
                                onClick = { status = s },
                            )
                        }
                    }
                    if (status != GoalStatus.ACTIVE && reservedMinor > 0L) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("释放目标剩余专款", style = typography.body)
                                Text(
                                    "当前已预留 ${Money.formatYuan(reservedMinor, withSymbol = true)}，关闭开关则继续保留专款余额。",
                                    style = typography.caption,
                                    color = colors.textSecondary,
                                )
                            }
                            Switch(checked = releaseRemaining, onCheckedChange = { releaseRemaining = it })
                        }
                    }
                }
                if (errorText != null) Text(errorText!!, style = typography.caption, color = colors.statusDanger)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val target = runCatching { Money.parseStrict(targetText.trim()) }.getOrNull()
                    val dl = deadline.trim().takeIf { it.isNotEmpty() }
                    when {
                        name.isBlank() -> errorText = "请填写目标名称"
                        target == null || target <= 0L -> errorText = "请输入有效目标金额"
                        dl != null && !LedgerDate.isValid(dl) -> errorText = "截止日期格式无效"
                        else -> onSubmit(
                            PlanningRepository.SaveGoalCommand(
                                id = existing?.id ?: UUID.randomUUID().toString(),
                                name = name.trim(),
                                targetAmountMinor = target,
                                deadline = dl,
                                status = status,
                            ),
                            existing?.revision,
                            status != GoalStatus.ACTIVE && releaseRemaining,
                            onDismiss,
                            { errorText = it },
                        )
                    }
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun CreateReservationDialog(
    goals: List<GoalEntity>,
    pendingBillOccurrences: List<OccurrenceEntity>,
    existingReservations: List<ReservationEntity>,
    onDismiss: () -> Unit,
    onSubmit: (
        command: PlanningRepository.CreateReservationCommand,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography

    val usedGoalIds = remember(existingReservations) {
        existingReservations.filter { it.targetType == ReservationTargetType.GOAL }.mapNotNull { it.targetId }.toSet()
    }
    val usedOccIds = remember(existingReservations) {
        existingReservations.filter { it.targetType == ReservationTargetType.OCCURRENCE }.mapNotNull { it.targetId }.toSet()
    }
    val availableGoals = remember(goals, usedGoalIds) {
        goals.filter { it.status == GoalStatus.ACTIVE && it.id !in usedGoalIds }
    }
    val availableBills = remember(pendingBillOccurrences, usedOccIds) {
        pendingBillOccurrences.filter { it.kind == PlanKind.BILL && it.id !in usedOccIds }
    }

    var targetType by remember { mutableStateOf(ReservationTargetType.FREE) }
    var targetId by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建专款容器", style = typography.sectionTitle) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    YuliangCapsule(
                        text = "自由专款",
                        containerColor = if (targetType == ReservationTargetType.FREE) colors.primaryAction else colors.surfaceVariant,
                        contentColor = if (targetType == ReservationTargetType.FREE) colors.onPrimaryAction else colors.textPrimary,
                        onClick = { targetType = ReservationTargetType.FREE; targetId = null },
                    )
                    YuliangCapsule(
                        text = "目标专款 (${availableGoals.size})",
                        containerColor = if (targetType == ReservationTargetType.GOAL) colors.primaryAction else colors.surfaceVariant,
                        contentColor = if (targetType == ReservationTargetType.GOAL) colors.onPrimaryAction else colors.textPrimary,
                        onClick = {
                            targetType = ReservationTargetType.GOAL
                            targetId = availableGoals.firstOrNull()?.id
                            if (name.isBlank()) name = availableGoals.firstOrNull()?.name.orEmpty()
                        },
                    )
                    YuliangCapsule(
                        text = "账单专款 (${availableBills.size})",
                        containerColor = if (targetType == ReservationTargetType.OCCURRENCE) colors.primaryAction else colors.surfaceVariant,
                        contentColor = if (targetType == ReservationTargetType.OCCURRENCE) colors.onPrimaryAction else colors.textPrimary,
                        onClick = {
                            targetType = ReservationTargetType.OCCURRENCE
                            targetId = availableBills.firstOrNull()?.id
                            if (name.isBlank()) name = availableBills.firstOrNull()?.let { "${it.nameSnapshot}(${it.dueDate.substring(5)})" }.orEmpty()
                        },
                    )
                }

                if (targetType == ReservationTargetType.GOAL) {
                    if (availableGoals.isEmpty()) {
                        Text("暂无未绑定容器的进行中目标", style = typography.caption, color = colors.textSecondary)
                    } else {
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            availableGoals.forEach { g ->
                                val sel = targetId == g.id
                                YuliangCapsule(
                                    text = g.name,
                                    containerColor = if (sel) colors.primaryAction else colors.surfaceVariant,
                                    contentColor = if (sel) colors.onPrimaryAction else colors.textPrimary,
                                    onClick = { targetId = g.id; name = g.name },
                                )
                            }
                        }
                    }
                } else if (targetType == ReservationTargetType.OCCURRENCE) {
                    if (availableBills.isEmpty()) {
                        Text("暂无未绑定容器的待确认账单", style = typography.caption, color = colors.textSecondary)
                    } else {
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            availableBills.forEach { b ->
                                val sel = targetId == b.id
                                YuliangCapsule(
                                    text = "${b.nameSnapshot}·${b.dueDate.substring(5)}",
                                    containerColor = if (sel) colors.primaryAction else colors.surfaceVariant,
                                    contentColor = if (sel) colors.onPrimaryAction else colors.textPrimary,
                                    onClick = { targetId = b.id; name = "${b.nameSnapshot}(${b.dueDate.substring(5)})" },
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("容器名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (errorText != null) Text(errorText!!, style = typography.caption, color = colors.statusDanger)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    when {
                        name.isBlank() -> errorText = "请填写容器名称"
                        targetType != ReservationTargetType.FREE && targetId == null -> errorText = "请选择绑定对象"
                        else -> onSubmit(
                            PlanningRepository.CreateReservationCommand(
                                id = UUID.randomUUID().toString(),
                                name = name.trim(),
                                targetType = targetType,
                                targetId = if (targetType == ReservationTargetType.FREE) null else targetId,
                            ),
                            onDismiss,
                            { errorText = it },
                        )
                    }
                },
            ) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun AdjustReservationDialog(
    reservation: ReservationEntity,
    currentBalanceMinor: Long,
    freeCashMinor: Long,
    isAllocate: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (
        reservationId: String,
        expectedRevision: Int,
        deltaMinor: Long,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    var amountText by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "${if (isAllocate) "分配预留" else "释放专款"} · ${reservation.name}",
                style = typography.sectionTitle,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (isAllocate) {
                        "当前自由现金：${Money.formatYuan(freeCashMinor, withSymbol = true)}（分配不扣真实余额，但总预留不得超过真实余额）"
                    } else {
                        "容器当前余款：${Money.formatYuan(currentBalanceMinor, withSymbol = true)}（释放回自由余量，不写入支出流水）"
                    },
                    style = typography.caption,
                    color = colors.textSecondary,
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("金额（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (errorText != null) Text(errorText!!, style = typography.caption, color = colors.statusDanger)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val amt = runCatching { Money.parseStrict(amountText.trim()) }.getOrNull()
                    if (amt == null || amt <= 0L) {
                        errorText = "请输入大于 0 的有效金额"
                    } else {
                        val delta = if (isAllocate) amt else -amt
                        onSubmit(reservation.id, reservation.revision, delta, onDismiss) { errorText = it }
                    }
                },
            ) { Text(if (isAllocate) "确认分配" else "确认释放") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun MoveReservationDialog(
    reservations: List<ReservationEntity>,
    balances: Map<String, Long>,
    onDismiss: () -> Unit,
    onSubmit: (
        fromId: String,
        toId: String,
        amountMinor: Long,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val active = remember(reservations) { reservations.filter { it.archivedAt == null } }
    val sources = remember(active, balances) { active.filter { balances.getOrDefault(it.id, 0L) > 0L } }

    var fromId by remember { mutableStateOf(sources.firstOrNull()?.id.orEmpty()) }
    var toId by remember { mutableStateOf(active.firstOrNull { it.id != fromId }?.id.orEmpty()) }
    var amountText by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("专款重分配（总预留不变）", style = typography.sectionTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("转出容器", style = typography.label, color = colors.textSecondary)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    sources.forEach { res ->
                        val bal = balances.getOrDefault(res.id, 0L)
                        val sel = fromId == res.id
                        YuliangCapsule(
                            text = "${res.name} (${Money.formatYuan(bal, withSymbol = true)})",
                            containerColor = if (sel) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (sel) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { fromId = res.id },
                        )
                    }
                }
                Text("接收容器", style = typography.label, color = colors.textSecondary)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    active.filter { it.id != fromId }.forEach { res ->
                        val sel = toId == res.id
                        YuliangCapsule(
                            text = res.name,
                            containerColor = if (sel) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (sel) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { toId = res.id },
                        )
                    }
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("转移金额（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (errorText != null) Text(errorText!!, style = typography.caption, color = colors.statusDanger)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val amt = runCatching { Money.parseStrict(amountText.trim()) }.getOrNull()
                    when {
                        fromId.isBlank() || toId.isBlank() || fromId == toId -> errorText = "请选择不同的转出和接收容器"
                        amt == null || amt <= 0L -> errorText = "请输入大于 0 的金额"
                        else -> onSubmit(fromId, toId, amt, onDismiss) { errorText = it }
                    }
                },
            ) { Text("确认转移") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun ConsumeReservationDialog(
    reservation: ReservationEntity,
    reservationBalanceMinor: Long,
    accounts: List<AccountEntity>,
    categories: List<CategoryEntity>,
    todayIso: String,
    onDismiss: () -> Unit,
    onSubmit: (
        command: PlanningRepository.ConsumeReservationCommand,
        operationId: String,
        onDone: () -> Unit,
        onNeedNegativeConfirm: (String) -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val activeAccounts = remember(accounts) { accounts.filter { it.archivedAt == null } }
    val expenseCats = remember(categories) { categories.filter { it.kind == CategoryKind.EXPENSE && it.archivedAt == null } }

    var accountId by remember { mutableStateOf(activeAccounts.firstOrNull()?.id.orEmpty()) }
    var categoryId by remember { mutableStateOf(expenseCats.firstOrNull()?.id.orEmpty()) }
    var dateText by remember { mutableStateOf(todayIso) }
    var amountText by remember { mutableStateOf("") }
    var usedText by remember { mutableStateOf("") }
    var noteText by remember { mutableStateOf(reservation.name) }
    var negativePrompt by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    val operationId = remember(reservation.id) { UUID.randomUUID().toString() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("专款消费 · ${reservation.name}", style = typography.sectionTitle) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "可用专款余额：${Money.formatYuan(reservationBalanceMinor, withSymbol = true)}",
                    style = typography.caption,
                    color = colors.statusSafe,
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = {
                        amountText = it
                        val parsed = runCatching { Money.parseStrict(it.trim()) }.getOrNull()
                        if (parsed != null && usedText.isBlank()) {
                            usedText = Money.formatYuan(minOf(parsed, reservationBalanceMinor))
                        }
                    },
                    label = { Text("实际支出总额（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = usedText,
                    onValueChange = { usedText = it },
                    label = { Text("动用专款金额（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = dateText,
                    onValueChange = { dateText = it },
                    label = { Text("消费日期（≤ $todayIso）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("支付账户", style = typography.label, color = colors.textSecondary)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                Text("支出分类", style = typography.label, color = colors.textSecondary)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    expenseCats.forEach { cat ->
                        val sel = categoryId == cat.id
                        YuliangCapsule(
                            text = cat.name,
                            containerColor = if (sel) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (sel) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { categoryId = cat.id },
                        )
                    }
                }
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    label = { Text("备注") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (negativePrompt != null) Text(negativePrompt!!, style = typography.caption, color = colors.statusWarn)
                if (errorText != null) Text(errorText!!, style = typography.caption, color = colors.statusDanger)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val amt = runCatching { Money.parseStrict(amountText.trim()) }.getOrNull()
                    val used = if (usedText.trim().isEmpty()) 0L else runCatching { Money.parseStrict(usedText.trim()) }.getOrNull()
                    val d = dateText.trim()
                    when {
                        accountId.isBlank() -> errorText = "请选择支付账户"
                        categoryId.isBlank() -> errorText = "请选择支出分类"
                        amt == null || amt <= 0L -> errorText = "支出金额无效"
                        used == null || used < 0L -> errorText = "专款使用金额无效"
                        !LedgerDate.isValid(d) || d > todayIso -> errorText = "日期须合法且不晚于今天"
                        else -> onSubmit(
                            PlanningRepository.ConsumeReservationCommand(
                                accountId = accountId,
                                date = d,
                                amountMinor = amt,
                                categoryId = categoryId,
                                note = noteText.trim(),
                                reservationId = reservation.id,
                                usedMinor = used,
                                allowNegative = negativePrompt != null,
                            ),
                            operationId,
                            onDismiss,
                            { msg -> negativePrompt = "$msg（再次点击确认以允许负余额）" },
                            { errorText = it },
                        )
                    }
                },
            ) { Text(if (negativePrompt != null) "仍要负余额记账" else "确认消费") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

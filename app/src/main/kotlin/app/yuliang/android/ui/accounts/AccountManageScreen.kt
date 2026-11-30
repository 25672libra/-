package app.yuliang.android.ui.accounts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.unit.dp
import app.yuliang.android.data.db.entity.AccountEntity
import app.yuliang.android.data.repository.LedgerRepository
import app.yuliang.android.ui.YuliangUiState
import app.yuliang.android.ui.components.MicroTag
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangCard
import app.yuliang.android.ui.components.YuliangHairlineDivider
import app.yuliang.android.ui.components.YuliangTopBar
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.model.AccountType
import app.yuliang.core.money.Money
import java.util.UUID

@Composable
fun AccountManageScreen(
    state: YuliangUiState,
    onBack: () -> Unit,
    onSaveAccount: (LedgerRepository.SaveAccountCommand, onDone: () -> Unit, onError: (String) -> Unit) -> Unit,
    onReconcileAccount: (
        accountId: String,
        actualMinor: Long,
        expectedMinor: Long,
        reason: String,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
    onDeleteAccount: (
        accountId: String,
        expectedRevision: Int,
        deleteTransactions: Boolean,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) -> Unit = { _, _, _, _, _ -> },
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing

    var editingAccount by remember { mutableStateOf<AccountEntity?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var reconcilingTarget by remember { mutableStateOf<Pair<AccountEntity, Long>?>(null) }
    var deletingTarget by remember { mutableStateOf<AccountEntity?>(null) }
    var deleteDialogError by remember { mutableStateOf<String?>(null) }
    var confirmDeleteWithTx by remember { mutableStateOf(false) }
    var forceUnlinkPlans by remember { mutableStateOf(false) }
    var showArchived by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }

    val activeAccounts = remember(state.accounts) { state.accounts.filter { it.archivedAt == null } }
    val archivedAccounts = remember(state.accounts) { state.accounts.filter { it.archivedAt != null } }

    val txCounts = remember(state.transactions) {
        val map = HashMap<String, Int>()
        state.transactions.forEach { t ->
            map[t.accountId] = map.getOrDefault(t.accountId, 0) + 1
            t.toAccountId?.let { toId -> map[toId] = map.getOrDefault(toId, 0) + 1 }
        }
        map
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        YuliangTopBar(
            title = "账户管理",
            onBack = onBack,
            actions = {
                YuliangCapsule(
                    text = "新建账户",
                    leadingIcon = Icons.Rounded.Add,
                    containerColor = colors.primaryAction,
                    contentColor = colors.onPrimaryAction,
                    borderColor = colors.primaryAction,
                    onClick = { showCreateDialog = true },
                )
            },
        )

        if (actionError != null) {
            Text(
                text = actionError!!,
                style = typography.caption,
                color = colors.statusDanger,
                modifier = Modifier.padding(horizontal = spacing.screenHorizontal, vertical = spacing.xxs),
            )
        }

        val renderAccountCard: @Composable (AccountEntity) -> Unit = { acc ->
            val balance = state.accountBalances[acc.id] ?: acc.openingBalanceMinor
            val hasTx = txCounts.getOrDefault(acc.id, 0) > 0
            YuliangCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        Text(acc.name, style = typography.cardTitle, color = colors.textPrimary)
                        MicroTag(
                            text = accountTypeLabel(acc.type),
                            containerColor = colors.surfaceVariant,
                            contentColor = colors.textSecondary,
                        )
                        if (acc.archivedAt != null) {
                            MicroTag("已归档", colors.statusWarnSoft, colors.statusWarn)
                        }
                    }
                    Text(
                        text = Money.formatYuan(balance, withSymbol = true),
                        style = typography.amountMedium,
                        color = if (balance < 0L) colors.statusDanger else colors.textPrimary,
                    )
                }

                Spacer(Modifier.height(spacing.xs))
                val metaParts = buildList {
                    add("开户 ${acc.openingDate}")
                    add("初值 ${Money.formatYuan(acc.openingBalanceMinor, withSymbol = true)}")
                    acc.institutionName?.let { add(it) }
                    acc.cardLast4?.let { add("尾号$it") }
                }.joinToString(" · ")
                Text(metaParts, style = typography.caption, color = colors.textSecondary)
                if (hasTx) {
                    Spacer(Modifier.height(2.dp))
                    Text("已有流水，开户初值已锁定；核对差额将生成校正记录。", style = typography.micro, color = colors.textMuted)
                }

                Spacer(Modifier.height(spacing.sm))
                YuliangHairlineDivider()
                Spacer(Modifier.height(spacing.xs))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    YuliangCapsule(
                        text = "编辑",
                        onClick = { editingAccount = acc },
                    )
                    if (acc.archivedAt == null) {
                        YuliangCapsule(
                            text = "核对余额",
                            containerColor = colors.statusInfoSoft,
                            contentColor = colors.statusInfo,
                            borderColor = colors.statusInfoBorder,
                            onClick = { reconcilingTarget = acc to balance },
                        )
                    }
                    YuliangCapsule(
                        text = if (acc.archivedAt != null) "取消归档" else "归档",
                        onClick = {
                            actionError = null
                            onSaveAccount(
                                LedgerRepository.SaveAccountCommand(
                                    id = acc.id,
                                    name = acc.name,
                                    type = acc.type,
                                    openingDate = acc.openingDate,
                                    openingBalanceMinor = acc.openingBalanceMinor,
                                    cardLast4 = acc.cardLast4,
                                    institutionName = acc.institutionName,
                                    sortOrder = acc.sortOrder,
                                    archive = acc.archivedAt == null,
                                    expectedRevision = acc.revision,
                                ),
                                {},
                                { err -> actionError = err },
                            )
                        },
                    )
                    YuliangCapsule(
                        text = "删除",
                        containerColor = colors.statusDangerSoft,
                        contentColor = colors.statusDanger,
                        borderColor = colors.statusDangerBorder,
                        onClick = {
                            actionError = null
                            deleteDialogError = null
                            confirmDeleteWithTx = false
                            forceUnlinkPlans = false
                            deletingTarget = acc
                        },
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = spacing.screenHorizontal, vertical = spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            items(activeAccounts, key = { it.id }) { acc ->
                renderAccountCard(acc)
            }
            if (archivedAccounts.isNotEmpty()) {
                item(key = "archived-header") {
                    YuliangCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showArchived = !showArchived },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "已归档账户（${archivedAccounts.size}）",
                                style = typography.cardTitle,
                                color = colors.textSecondary,
                            )
                            Icon(
                                imageVector = if (showArchived) {
                                    Icons.Rounded.KeyboardArrowUp
                                } else {
                                    Icons.Rounded.KeyboardArrowDown
                                },
                                contentDescription = if (showArchived) "收起已归档账户" else "展开已归档账户",
                                tint = colors.textSecondary,
                            )
                        }
                    }
                }
                if (showArchived) {
                    items(archivedAccounts, key = { it.id }) { acc ->
                        renderAccountCard(acc)
                    }
                }
            }
        }
    }

    if (showCreateDialog || editingAccount != null) {
        val target = editingAccount
        val hasTx = target != null && txCounts.getOrDefault(target.id, 0) > 0
        AccountEditorDialog(
            initial = target,
            todayIso = state.todayIso,
            openingLocked = hasTx,
            onDismiss = {
                showCreateDialog = false
                editingAccount = null
            },
            onSave = { cmd, onErr ->
                onSaveAccount(
                    cmd,
                    {
                        showCreateDialog = false
                        editingAccount = null
                    },
                    onErr,
                )
            },
        )
    }

    if (reconcilingTarget != null) {
        val (acc, currentBal) = reconcilingTarget!!
        ReconcileBalanceDialog(
            account = acc,
            currentBalanceMinor = currentBal,
            onDismiss = { reconcilingTarget = null },
            onConfirm = { actualMinor, reason, onErr ->
                onReconcileAccount(
                    acc.id,
                    actualMinor,
                    currentBal,
                    reason,
                    { reconcilingTarget = null },
                    onErr,
                )
            },
        )
    }

    if (deletingTarget != null) {
        val acc = deletingTarget!!
        val balance = state.accountBalances[acc.id] ?: acc.openingBalanceMinor
        val txCount = txCounts.getOrDefault(acc.id, 0)
        val isLastAccount = state.accounts.size <= 1
        val canConfirmDelete = !isLastAccount && (txCount == 0 || confirmDeleteWithTx)
        AlertDialog(
            onDismissRequest = {
                deletingTarget = null
                deleteDialogError = null
                confirmDeleteWithTx = false
                forceUnlinkPlans = false
            },
            title = { Text("确认删除账户？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "账户：${acc.name}（当前余额 ${Money.formatYuan(balance, withSymbol = true)}）",
                        style = typography.body,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = when {
                            isLastAccount -> "当前仅剩这一个账户，为保障账本正常运行，不允许全部清空。"
                            txCount > 0 -> "该账户关联有 $txCount 笔历史流水。如仅需停用并保留流水，请改用「归档」；如需彻底移除，请勾选下方强清理选项。"
                            else -> "删除后无法恢复；关联的已停用计划、自动记账队列及学习规则中引用此账户的字段将同步置空。"
                        },
                        style = typography.caption,
                        color = colors.textSecondary,
                    )
                    if (!isLastAccount && txCount > 0) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { confirmDeleteWithTx = !confirmDeleteWithTx },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = confirmDeleteWithTx,
                                onCheckedChange = { confirmDeleteWithTx = it },
                            )
                            Spacer(Modifier.width(spacing.xs))
                            Text(
                                text = "同时删除该账户下全部 $txCount 笔流水，并将关联计划/账单账户置为待分配（不可恢复）",
                                style = typography.caption,
                                color = colors.statusDanger,
                            )
                        }
                    } else if (!isLastAccount && (acc.archivedAt != null || deleteDialogError != null)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { forceUnlinkPlans = !forceUnlinkPlans },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = forceUnlinkPlans,
                                onCheckedChange = { forceUnlinkPlans = it },
                            )
                            Spacer(Modifier.width(spacing.xs))
                            Text(
                                text = "解除关联计划/账单的账户引用（置为待分配）并彻底删除",
                                style = typography.caption,
                                color = colors.statusDanger,
                            )
                        }
                    }
                    if (deleteDialogError != null) {
                        Text(
                            text = deleteDialogError!!,
                            style = typography.caption,
                            color = colors.statusDanger,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = canConfirmDelete,
                    onClick = {
                        deleteDialogError = null
                        onDeleteAccount(
                            acc.id,
                            acc.revision,
                            (confirmDeleteWithTx && txCount > 0) || forceUnlinkPlans,
                            {
                                deletingTarget = null
                                deleteDialogError = null
                                confirmDeleteWithTx = false
                                forceUnlinkPlans = false
                            },
                            { err -> deleteDialogError = err },
                        )
                    },
                ) {
                    Text(
                        text = "确认删除",
                        color = if (canConfirmDelete) colors.statusDanger else colors.textMuted,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        deletingTarget = null
                        deleteDialogError = null
                        confirmDeleteWithTx = false
                        forceUnlinkPlans = false
                    },
                ) { Text("取消") }
            },
        )
    }
}

@Composable
private fun AccountEditorDialog(
    initial: AccountEntity?,
    todayIso: String,
    openingLocked: Boolean,
    onDismiss: () -> Unit,
    onSave: (LedgerRepository.SaveAccountCommand, onError: (String) -> Unit) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    val radius = YuliangTheme.radius

    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var type by remember(initial) { mutableStateOf(initial?.type ?: AccountType.BANK) }
    var openingDate by remember(initial, todayIso) { mutableStateOf(initial?.openingDate ?: todayIso) }
    var openingBalanceText by remember(initial) {
        mutableStateOf(if (initial != null) Money.formatYuan(initial.openingBalanceMinor) else "0.00")
    }
    var institutionName by remember(initial) { mutableStateOf(initial?.institutionName.orEmpty()) }
    var cardLast4 by remember(initial) { mutableStateOf(initial?.cardLast4.orEmpty()) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新建账户" else "编辑账户", style = typography.sectionTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("账户名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        AccountType.BANK to "银行卡",
                        AccountType.WALLET to "钱包",
                        AccountType.CASH to "现金",
                        AccountType.SAVINGS to "储蓄",
                    ).forEach { (t, label) ->
                        val selected = type == t
                        Surface(
                            shape = RoundedCornerShape(radius.xs),
                            color = if (selected) colors.statusSafeSoft else colors.surfaceVariant,
                            border = BorderStroke(1.dp, if (selected) colors.statusSafeBorder else colors.outlineSubtle),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { type = t },
                        ) {
                            Text(
                                text = label,
                                style = typography.micro,
                                color = if (selected) colors.statusSafe else colors.textSecondary,
                                modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = openingDate,
                    onValueChange = { openingDate = it.trim() },
                    enabled = !openingLocked,
                    label = { Text(if (openingLocked) "开户日期（已有流水锁定）" else "开户日期 (YYYY-MM-DD)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = openingBalanceText,
                    onValueChange = { openingBalanceText = it.trim() },
                    enabled = !openingLocked,
                    label = { Text(if (openingLocked) "开户余额（已有流水锁定）" else "开户余额（元）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    OutlinedTextField(
                        value = institutionName,
                        onValueChange = { institutionName = it },
                        label = { Text("银行/机构名（选填）") },
                        singleLine = true,
                        modifier = Modifier.weight(1.3f),
                    )
                    OutlinedTextField(
                        value = cardLast4,
                        onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 4) cardLast4 = it },
                        label = { Text("尾号4位") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (errorText != null) {
                    Text(errorText!!, style = typography.caption, color = colors.statusDanger)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val minor = try {
                        Money.parseStrict(openingBalanceText, signed = true)
                    } catch (_: Exception) {
                        errorText = "开户余额格式无效"
                        return@TextButton
                    }
                    if (!LedgerDate.isValid(openingDate)) {
                        errorText = "开户日期格式无效"
                        return@TextButton
                    }
                    onSave(
                        LedgerRepository.SaveAccountCommand(
                            id = initial?.id ?: UUID.randomUUID().toString(),
                            name = name,
                            type = type,
                            openingDate = openingDate,
                            openingBalanceMinor = minor,
                            cardLast4 = cardLast4.takeIf { it.isNotBlank() },
                            institutionName = institutionName.takeIf { it.isNotBlank() },
                            sortOrder = initial?.sortOrder ?: 0,
                            archive = initial?.archivedAt != null,
                            expectedRevision = initial?.revision,
                        ),
                    ) { err -> errorText = err }
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun ReconcileBalanceDialog(
    account: AccountEntity,
    currentBalanceMinor: Long,
    onDismiss: () -> Unit,
    onConfirm: (actualMinor: Long, reason: String, onError: (String) -> Unit) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing

    var actualText by remember { mutableStateOf(Money.formatYuan(currentBalanceMinor)) }
    var reason by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    val parsedActual = runCatching { Money.parseStrict(actualText, signed = true) }.getOrNull()
    val delta = parsedActual?.let { it - currentBalanceMinor }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${account.name} · 核对余额", style = typography.sectionTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                Text("当前账面余额：${Money.formatYuan(currentBalanceMinor, withSymbol = true)}", style = typography.bodySecondary)
                OutlinedTextField(
                    value = actualText,
                    onValueChange = { actualText = it.trim(); errorText = null },
                    label = { Text("实际余额（元）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = if (delta == null) "请输入有效金额" else "将生成校正差额：${Money.formatYuan(delta, withSymbol = true, showPlus = true)}（不计收支）",
                    style = typography.caption,
                    color = colors.textSecondary,
                )
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it; errorText = null },
                    label = { Text("校正原因（必填）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (errorText != null) {
                    Text(errorText!!, style = typography.caption, color = colors.statusDanger)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = parsedActual != null && delta != 0L,
                onClick = {
                    val actual = parsedActual ?: return@TextButton
                    if (reason.isBlank()) {
                        errorText = "请填写校正原因"
                        return@TextButton
                    }
                    onConfirm(actual, reason) { err -> errorText = err }
                },
            ) { Text("确认校正") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private fun accountTypeLabel(type: AccountType): String = when (type) {
    AccountType.CASH -> "现金"
    AccountType.BANK -> "银行卡"
    AccountType.WALLET -> "钱包"
    AccountType.SAVINGS -> "储蓄"
}

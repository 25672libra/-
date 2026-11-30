package app.yuliang.android.ui.capture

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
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
import app.yuliang.android.data.db.entity.CategoryEntity
import app.yuliang.android.data.db.entity.PendingTransactionEntity
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.android.data.repository.BatchConfirmResult
import app.yuliang.android.data.repository.LedgerRepository
import app.yuliang.android.ui.CaptureUiState
import app.yuliang.android.ui.YuliangUiState
import app.yuliang.android.ui.components.MicroTag
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangCard
import app.yuliang.android.ui.components.YuliangEmptyState
import app.yuliang.android.ui.components.YuliangHairlineDivider
import app.yuliang.android.ui.components.YuliangTopBar
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.PendingStatus
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val CAPTURE_TIME_FORMATTER = DateTimeFormatter.ofPattern("MM-dd HH:mm")

/**
 * 自动捕获待确认账单队列页（P3A-T07）：
 * - 普通待确认 (PENDING)：支持修改分类/账户/商户/备注后确认，顶部提供「全部确认」；
 * - 询问确认 (ASK，如微信红包)：单独标识，不参与「全部确认」；
 * - 待配对退款 (REFUND_PENDING)：提供「匹配原支出」弹窗释放预算或「记为普通退款收入」；
 * - 近期自动入账 (AUTO)：提供「撤销」入口。
 */
@Composable
fun PendingCaptureScreen(
    uiState: YuliangUiState,
    captureState: CaptureUiState,
    onUpdatePendingDraft: (
        pendingId: Long,
        type: TransactionType?,
        amountMinor: Long?,
        counterparty: String?,
        note: String?,
        suggestedCategoryId: String?,
        suggestedAccountId: String?,
        onDone: (PendingTransactionEntity) -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
    onConfirmPending: (
        pendingId: Long,
        accountId: String?,
        categoryId: String?,
        counterparty: String?,
        note: String?,
        amountMinor: Long?,
        onDone: (String) -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
    onBatchConfirmPending: (onDone: (BatchConfirmResult) -> Unit, onError: (String) -> Unit) -> Unit,
    onFindRefundCandidates: (Long, onReady: (List<TransactionEntity>) -> Unit, onError: (String) -> Unit) -> Unit,
    onPairRefundPending: (Long, String, String?, String?, onDone: (String) -> Unit, onError: (String) -> Unit) -> Unit,
    onConfirmRefundStandalone: (Long, String?, String?, onDone: (String) -> Unit, onError: (String) -> Unit) -> Unit,
    onDiscardPending: (Long, onDone: () -> Unit, onError: (String) -> Unit) -> Unit,
    onUndoAutoCaptured: (Long, onDone: () -> Unit, onError: (String) -> Unit) -> Unit,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing

    val normalPending = remember(captureState.activePending) {
        captureState.activePending.filter { it.status == PendingStatus.PENDING }
    }
    val askPending = remember(captureState.activePending) {
        captureState.activePending.filter { it.status == PendingStatus.ASK }
    }
    val refundPending = remember(captureState.activePending) {
        captureState.activePending.filter { it.status == PendingStatus.REFUND_PENDING }
    }
    val recentAuto = captureState.recentAutoCaptured

    val activeAccounts = remember(uiState.accounts) { uiState.accounts.filter { it.archivedAt == null } }
    val accountsById = remember(uiState.accounts) { uiState.accounts.associateBy { it.id } }
    val categoriesById = remember(uiState.categories) { uiState.categories.associateBy { it.id } }
    val zoneId = remember(uiState.settings.timeZone) {
        runCatching { ZoneId.of(uiState.settings.timeZone) }.getOrElse { ZoneId.of("Asia/Shanghai") }
    }

    var actionError by remember { mutableStateOf<String?>(null) }
    var editingPending by remember { mutableStateOf<PendingTransactionEntity?>(null) }
    var pairingState by remember { mutableStateOf<Pair<PendingTransactionEntity, List<TransactionEntity>>?>(null) }
    var standaloneRefundTarget by remember { mutableStateOf<PendingTransactionEntity?>(null) }
    var undoingAuto by remember { mutableStateOf<PendingTransactionEntity?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        YuliangTopBar(
            title = "待确认账单",
            onBack = onBack,
            actions = {
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Rounded.Settings, contentDescription = "自动记账设置", tint = colors.textSecondary)
                }
            },
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = spacing.screenHorizontal, vertical = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.sectionGap),
        ) {
            if (actionError != null) {
                item {
                    YuliangCard(containerColor = colors.statusDangerSoft, borderColor = colors.statusDangerBorder) {
                        Text(actionError!!, style = typography.caption, color = colors.statusDanger)
                    }
                }
            }

            if (normalPending.isNotEmpty()) {
                item {
                    YuliangCard(
                        containerColor = colors.statusSafeSoft,
                        borderColor = colors.statusSafeBorder,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("共 ${normalPending.size} 笔普通待确认", style = typography.cardTitle, color = colors.textPrimary)
                                Text(
                                    text = "全部确认将自动学习商户规则，并跳过红包询问与待配对退款。",
                                    style = typography.caption,
                                    color = colors.textSecondary,
                                )
                            }
                            Spacer(Modifier.width(spacing.sm))
                            YuliangCapsule(
                                text = "全部确认 (${normalPending.size})",
                                leadingIcon = Icons.Rounded.DoneAll,
                                containerColor = colors.primaryAction,
                                contentColor = colors.onPrimaryAction,
                                onClick = {
                                    onBatchConfirmPending(
                                        { actionError = null },
                                        { err -> actionError = err },
                                    )
                                },
                            )
                        }
                    }
                }
            }

            if (captureState.activePending.isEmpty() && recentAuto.isEmpty()) {
                item {
                    YuliangCard {
                        YuliangEmptyState(
                            icon = Icons.Rounded.Inbox,
                            title = "暂无待确认或近期自动捕获账单",
                            subtitle = if (captureState.settings.captureEnabled) {
                                "自动记账监听已开启，收到支付或银行动账推送后会在此呈现。"
                            } else {
                                "当前自动记账开关未开启，可前往设置开启通知监听。"
                            },
                            actionLabel = if (!captureState.settings.captureEnabled) "去开启设置" else null,
                            onAction = if (!captureState.settings.captureEnabled) onOpenSettings else null,
                        )
                    }
                }
            }

            // 1. 待配对退款 (REFUND_PENDING)
            if (refundPending.isNotEmpty()) {
                item {
                    Text(
                        text = "待配对退款 (${refundPending.size}) · 配对原支出后自动释放预算",
                        style = typography.label,
                        color = colors.statusInfo,
                    )
                }
                items(refundPending, key = { "ref-${it.id}" }) { item ->
                    PendingItemCard(
                        item = item,
                        badgeText = "待配对退款",
                        badgeContainerColor = colors.statusInfoSoft,
                        badgeContentColor = colors.statusInfo,
                        accountsById = accountsById,
                        categoriesById = categoriesById,
                        defaultAccountId = captureState.settings.defaultCaptureAccountId ?: activeAccounts.firstOrNull()?.id,
                        zoneId = zoneId,
                    ) {
                        YuliangCapsule(
                            text = "匹配原支出",
                            containerColor = colors.primaryAction,
                            contentColor = colors.onPrimaryAction,
                            onClick = {
                                onFindRefundCandidates(
                                    item.id,
                                    { candidates ->
                                        actionError = null
                                        pairingState = item to candidates
                                    },
                                    { err -> actionError = err },
                                )
                            },
                        )
                        YuliangCapsule(
                            text = "记为普通退款收入",
                            onClick = { standaloneRefundTarget = item },
                        )
                        YuliangCapsule(
                            text = "丢弃",
                            containerColor = colors.statusDangerSoft,
                            contentColor = colors.statusDanger,
                            borderColor = colors.statusDangerBorder,
                            onClick = {
                                onDiscardPending(item.id, { actionError = null }) { actionError = it }
                            },
                        )
                    }
                }
            }

            // 2. 询问确认 (ASK)
            if (askPending.isNotEmpty()) {
                item {
                    Text(
                        text = "待手动确认 (${askPending.size}) · 红包/不确定收入不参与全部确认",
                        style = typography.label,
                        color = colors.statusWarn,
                    )
                }
                items(askPending, key = { "ask-${it.id}" }) { item ->
                    val fallbackAccId = item.suggestedAccountId
                        ?: captureState.settings.defaultCaptureAccountId
                        ?: activeAccounts.firstOrNull()?.id
                    PendingItemCard(
                        item = item,
                        badgeText = "需确认",
                        badgeContainerColor = colors.statusWarnSoft,
                        badgeContentColor = colors.statusWarn,
                        accountsById = accountsById,
                        categoriesById = categoriesById,
                        defaultAccountId = fallbackAccId,
                        zoneId = zoneId,
                    ) {
                        YuliangCapsule(
                            text = "确认入账",
                            containerColor = colors.primaryAction,
                            contentColor = colors.onPrimaryAction,
                            onClick = {
                                onConfirmPending(
                                    item.id,
                                    fallbackAccId,
                                    item.suggestedCategoryId,
                                    null,
                                    null,
                                    null,
                                    { actionError = null },
                                    { err -> actionError = err },
                                )
                            },
                        )
                        YuliangCapsule(text = "编辑", onClick = { editingPending = item })
                        YuliangCapsule(
                            text = "丢弃",
                            containerColor = colors.statusDangerSoft,
                            contentColor = colors.statusDanger,
                            borderColor = colors.statusDangerBorder,
                            onClick = {
                                onDiscardPending(item.id, { actionError = null }) { actionError = it }
                            },
                        )
                    }
                }
            }

            // 3. 普通待确认 (PENDING)
            if (normalPending.isNotEmpty()) {
                item {
                    Text(
                        text = "普通待确认 (${normalPending.size})",
                        style = typography.label,
                        color = colors.textSecondary,
                    )
                }
                items(normalPending, key = { "pend-${it.id}" }) { item ->
                    val fallbackAccId = item.suggestedAccountId
                        ?: captureState.settings.defaultCaptureAccountId
                        ?: activeAccounts.firstOrNull()?.id
                    PendingItemCard(
                        item = item,
                        badgeText = "待确认",
                        badgeContainerColor = colors.surfaceVariant,
                        badgeContentColor = colors.textSecondary,
                        accountsById = accountsById,
                        categoriesById = categoriesById,
                        defaultAccountId = fallbackAccId,
                        zoneId = zoneId,
                    ) {
                        YuliangCapsule(
                            text = "确认入账",
                            containerColor = colors.primaryAction,
                            contentColor = colors.onPrimaryAction,
                            onClick = {
                                onConfirmPending(
                                    item.id,
                                    fallbackAccId,
                                    item.suggestedCategoryId,
                                    null,
                                    null,
                                    null,
                                    { actionError = null },
                                    { err -> actionError = err },
                                )
                            },
                        )
                        YuliangCapsule(text = "修改", onClick = { editingPending = item })
                        YuliangCapsule(
                            text = "丢弃",
                            containerColor = colors.statusDangerSoft,
                            contentColor = colors.statusDanger,
                            borderColor = colors.statusDangerBorder,
                            onClick = {
                                onDiscardPending(item.id, { actionError = null }) { actionError = it }
                            },
                        )
                    }
                }
            }

            // 4. 近期已自动入账 (AUTO)，支持撤销
            if (recentAuto.isNotEmpty()) {
                item {
                    Text(
                        text = "近期自动入账 (${recentAuto.size}) · 误记可一键撤销",
                        style = typography.label,
                        color = colors.textSecondary,
                    )
                }
                items(recentAuto, key = { "auto-${it.id}" }) { item ->
                    PendingItemCard(
                        item = item,
                        badgeText = "已自动入账",
                        badgeContainerColor = colors.statusSafeSoft,
                        badgeContentColor = colors.statusSafe,
                        accountsById = accountsById,
                        categoriesById = categoriesById,
                        defaultAccountId = item.suggestedAccountId,
                        zoneId = zoneId,
                    ) {
                        YuliangCapsule(
                            text = "撤销自动入账",
                            containerColor = colors.statusWarnSoft,
                            contentColor = colors.statusWarn,
                            borderColor = colors.statusWarnBorder,
                            onClick = { undoingAuto = item },
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(spacing.xl)) }
        }
    }

    // 修改待确认条目弹窗（保存即触发字段编辑锁）
    editingPending?.let { item ->
        EditPendingCaptureDialog(
            item = item,
            accounts = activeAccounts,
            categories = uiState.categories.filter { it.archivedAt == null },
            defaultAccountId = item.suggestedAccountId
                ?: captureState.settings.defaultCaptureAccountId
                ?: activeAccounts.firstOrNull()?.id,
            onDismiss = { editingPending = null },
            onSaveDraftOnly = { newType, newAmount, newCounterparty, newNote, newCatId, newAccId, onErr ->
                onUpdatePendingDraft(
                    item.id,
                    newType,
                    newAmount,
                    newCounterparty,
                    newNote,
                    newCatId,
                    newAccId,
                    {
                        editingPending = null
                        actionError = null
                    },
                    onErr,
                )
            },
            onSaveAndConfirm = { newAmount, newCounterparty, newNote, newCatId, newAccId, onErr ->
                onConfirmPending(
                    item.id,
                    newAccId,
                    newCatId,
                    newCounterparty,
                    newNote,
                    newAmount,
                    {
                        editingPending = null
                        actionError = null
                    },
                    onErr,
                )
            },
        )
    }

    // 退款匹配原支出弹窗
    pairingState?.let { (pending, candidates) ->
        PairRefundDialog(
            pending = pending,
            candidates = candidates,
            accounts = activeAccounts,
            accountsById = accountsById,
            defaultAccountId = pending.suggestedAccountId
                ?: captureState.settings.defaultCaptureAccountId
                ?: activeAccounts.firstOrNull()?.id,
            onDismiss = { pairingState = null },
            onPair = { originalTxId, targetAccId ->
                onPairRefundPending(
                    pending.id,
                    originalTxId,
                    targetAccId,
                    null,
                    {
                        pairingState = null
                        actionError = null
                    },
                    { err ->
                        pairingState = null
                        actionError = err
                    },
                )
            },
            onConfirmStandalone = { targetAccId ->
                onConfirmRefundStandalone(
                    pending.id,
                    targetAccId,
                    null,
                    {
                        pairingState = null
                        actionError = null
                    },
                    { err ->
                        pairingState = null
                        actionError = err
                    },
                )
            },
        )
    }

    standaloneRefundTarget?.let { pending ->
        val fallbackAccId = pending.suggestedAccountId
            ?: captureState.settings.defaultCaptureAccountId
            ?: activeAccounts.firstOrNull()?.id
        AlertDialog(
            onDismissRequest = { standaloneRefundTarget = null },
            title = { Text("直接记为普通退款收入？", style = typography.sectionTitle) },
            text = {
                Text(
                    text = "将 ${Money.formatYuan(pending.amountMinor, withSymbol = true)}（${pending.counterparty.ifBlank { "退款" }}）作为独立退款收入入账（不关联原支出，不扣减原支出预算占用）。",
                    style = typography.bodySecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onConfirmRefundStandalone(
                            pending.id,
                            fallbackAccId,
                            null,
                            {
                                standaloneRefundTarget = null
                                actionError = null
                            },
                            { err ->
                                standaloneRefundTarget = null
                                actionError = err
                            },
                        )
                    },
                ) { Text("确认入账") }
            },
            dismissButton = {
                TextButton(onClick = { standaloneRefundTarget = null }) { Text("取消") }
            },
        )
    }

    undoingAuto?.let { pending ->
        AlertDialog(
            onDismissRequest = { undoingAuto = null },
            title = { Text("撤销该笔自动入账？", style = typography.sectionTitle) },
            text = {
                Text(
                    text = "将删除已记入账本的「${pending.counterparty.ifBlank { "自动捕获流水" }}」(${Money.formatYuan(pending.amountMinor, withSymbol = true)}) 并恢复账户余额。",
                    style = typography.bodySecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUndoAutoCaptured(
                            pending.id,
                            {
                                undoingAuto = null
                                actionError = null
                            },
                            { err ->
                                undoingAuto = null
                                actionError = err
                            },
                        )
                    },
                ) { Text("确认撤销", color = colors.statusDanger) }
            },
            dismissButton = {
                TextButton(onClick = { undoingAuto = null }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun PendingItemCard(
    item: PendingTransactionEntity,
    badgeText: String,
    badgeContainerColor: androidx.compose.ui.graphics.Color,
    badgeContentColor: androidx.compose.ui.graphics.Color,
    accountsById: Map<String, AccountEntity>,
    categoriesById: Map<String, CategoryEntity>,
    defaultAccountId: String?,
    zoneId: ZoneId,
    actions: @Composable () -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing

    val isIncome = item.type == TransactionType.INCOME
    val amountPrefix = if (isIncome) "+" else "-"
    val amountColor = if (isIncome) colors.income else colors.expense
    val catName = item.suggestedCategoryId?.let { categoriesById[it]?.name } ?: "未分类"
    val accName = (item.suggestedAccountId ?: defaultAccountId)?.let { accountsById[it]?.name } ?: "未选账户"
    val timeStr = runCatching {
        Instant.ofEpochMilli(item.occurredAt).atZone(zoneId).format(CAPTURE_TIME_FORMATTER)
    }.getOrDefault("")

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
                Text(
                    text = item.counterparty.ifBlank { item.note.ifBlank { catName } },
                    style = typography.cardTitle,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                MicroTag(badgeText, badgeContainerColor, badgeContentColor)
                if (item.userEditedFieldsMask != 0) {
                    MicroTag("已编辑锁定", colors.statusInfoSoft, colors.statusInfo)
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "$amountPrefix${Money.formatYuan(item.amountMinor, withSymbol = true)}",
                style = typography.amountSmall,
                color = amountColor,
                maxLines = 1,
                softWrap = false,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "$timeStr · 分类：$catName · 账户：$accName${item.paymentInstrument.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}",
            style = typography.numericCaption,
            color = colors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (item.note.isNotBlank() && item.note != item.counterparty) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = item.note,
                style = typography.caption,
                color = colors.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(spacing.xs))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            actions()
        }
    }
}

@Composable
private fun EditPendingCaptureDialog(
    item: PendingTransactionEntity,
    accounts: List<AccountEntity>,
    categories: List<CategoryEntity>,
    defaultAccountId: String?,
    onDismiss: () -> Unit,
    onSaveDraftOnly: (
        type: TransactionType?,
        amountMinor: Long?,
        counterparty: String?,
        note: String?,
        categoryId: String?,
        accountId: String?,
        onError: (String) -> Unit,
    ) -> Unit,
    onSaveAndConfirm: (
        amountMinor: Long?,
        counterparty: String?,
        note: String?,
        categoryId: String?,
        accountId: String?,
        onError: (String) -> Unit,
    ) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing

    val kind = if (item.type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
    val availableCats = remember(categories, kind) { categories.filter { it.kind == kind } }

    var amountText by remember(item) { mutableStateOf(Money.formatYuan(item.amountMinor)) }
    var counterparty by remember(item) { mutableStateOf(item.counterparty) }
    var note by remember(item) { mutableStateOf(item.note) }
    var selectedCategoryId by remember(item) {
        mutableStateOf(
            item.suggestedCategoryId?.takeIf { id -> availableCats.any { it.id == id } }
                ?: availableCats.firstOrNull()?.id
                ?: if (item.type == TransactionType.INCOME) LedgerRepository.SYSTEM_INCOME_OTHER_ID else LedgerRepository.SYSTEM_EXPENSE_OTHER_ID,
        )
    }
    var selectedAccountId by remember(item) {
        mutableStateOf(item.suggestedAccountId ?: defaultAccountId ?: accounts.firstOrNull()?.id.orEmpty())
    }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑待确认记录", style = typography.sectionTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it.trim(); err = null },
                    label = { Text("金额（元）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = counterparty,
                    onValueChange = { counterparty = it; err = null },
                    label = { Text("商户 / 交易对方") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it; err = null },
                    label = { Text("备注") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("分类", style = typography.caption, color = colors.textSecondary)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    availableCats.forEach { cat ->
                        val selected = cat.id == selectedCategoryId
                        YuliangCapsule(
                            text = cat.name,
                            containerColor = if (selected) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (selected) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { selectedCategoryId = cat.id },
                        )
                    }
                }
                Text("账户", style = typography.caption, color = colors.textSecondary)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    accounts.forEach { acc ->
                        val selected = acc.id == selectedAccountId
                        YuliangCapsule(
                            text = acc.name,
                            containerColor = if (selected) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (selected) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { selectedAccountId = acc.id },
                        )
                    }
                }
                if (err != null) {
                    Text(err!!, style = typography.caption, color = colors.statusDanger)
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(
                    onClick = {
                        val minor = parsePositiveAmount(amountText) { msg -> err = msg } ?: return@TextButton
                        onSaveDraftOnly(null, minor, counterparty, note, selectedCategoryId, selectedAccountId) { err = it }
                    },
                ) { Text("仅保存草稿") }
                TextButton(
                    onClick = {
                        val minor = parsePositiveAmount(amountText) { msg -> err = msg } ?: return@TextButton
                        if (selectedAccountId.isBlank()) {
                            err = "请选择入账账户"
                            return@TextButton
                        }
                        onSaveAndConfirm(minor, counterparty, note, selectedCategoryId, selectedAccountId) { err = it }
                    },
                ) { Text("保存并入账") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun PairRefundDialog(
    pending: PendingTransactionEntity,
    candidates: List<TransactionEntity>,
    accounts: List<AccountEntity>,
    accountsById: Map<String, AccountEntity>,
    defaultAccountId: String?,
    onDismiss: () -> Unit,
    onPair: (originalExpenseTxId: String, targetAccountId: String?) -> Unit,
    onConfirmStandalone: (targetAccountId: String?) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    var selectedAccountId by remember(pending) {
        mutableStateOf(pending.suggestedAccountId ?: defaultAccountId ?: accounts.firstOrNull()?.id)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("匹配原支出（${Money.formatYuan(pending.amountMinor, withSymbol = true)}）", style = typography.sectionTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                Text("选择退回账户：", style = typography.caption, color = colors.textSecondary)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    accounts.forEach { acc ->
                        val selected = acc.id == selectedAccountId
                        YuliangCapsule(
                            text = acc.name,
                            containerColor = if (selected) colors.primaryAction else colors.surfaceVariant,
                            contentColor = if (selected) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { selectedAccountId = acc.id },
                        )
                    }
                }
                YuliangHairlineDivider()
                Text("近 60 天可配对原支出（点选即可配对并释放预算）：", style = typography.caption, color = colors.textSecondary)
                if (candidates.isEmpty()) {
                    Text(
                        text = "未找到近 60 天内金额 ≥ 该退款且未全额退款的支出流水，可直接记为普通退款收入。",
                        style = typography.bodySecondary,
                        color = colors.textMuted,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(candidates, key = { it.id }) { tx ->
                            val accName = accountsById[tx.accountId]?.name.orEmpty()
                            YuliangCard(
                                onClick = { onPair(tx.id, selectedAccountId) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = tx.counterparty.ifBlank { tx.note.ifBlank { "支出记录" } },
                                            style = typography.body,
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${tx.date} · $accName${if (tx.refundMark == RefundMark.PARTIAL_REFUNDED_EXPENSE) " · 已部分退款" else ""}",
                                            style = typography.numericCaption,
                                            color = colors.textSecondary,
                                        )
                                    }
                                    Text(
                                        text = "-${Money.formatYuan(tx.amountMinor, withSymbol = true)}",
                                        style = typography.amountSmall,
                                        color = colors.expense,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirmStandalone(selectedAccountId) }) {
                Text("直接记为退款收入")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

private fun parsePositiveAmount(raw: String, onError: (String) -> Unit): Long? = try {
    Money.parseStrict(raw, signed = false).also { Money.requirePositiveMinor(it) }
} catch (e: Exception) {
    onError(e.message ?: "请输入有效金额")
    null
}

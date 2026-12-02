package app.yuliang.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Source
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuliang.android.data.db.entity.AccountEntity
import app.yuliang.android.data.db.entity.CategoryEntity
import app.yuliang.android.data.db.entity.IncomeSourceEntity
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.android.data.repository.LedgerRepository
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.ledger.SameNameCandidate
import app.yuliang.core.ledger.SameNameCategoryMatcher
import app.yuliang.core.ledger.SameNameMatchScope
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
import java.util.Locale
import java.util.UUID

/**
 * 底部快速记账抽屉（对齐 02_ledger_quick_add_* 设计稿及修正清单）。
 * 业务逻辑通过回调交由 ViewModel，组件本身不直接操作数据库或硬编码色值。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAddSheet(
    accounts: List<AccountEntity>,
    categories: List<CategoryEntity>,
    sources: List<IncomeSourceEntity>,
    todayIso: String,
    editingTransaction: TransactionEntity?,
    allTransactions: List<TransactionEntity> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (
        command: LedgerRepository.SaveTransactionCommand,
        operationId: String,
        onSaved: () -> Unit,
        onNeedNegativeConfirm: (String) -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
    onDeleteRequest: ((TransactionEntity) -> Unit)? = null,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    val radius = YuliangTheme.radius

    val activeAccounts = remember(accounts, editingTransaction) {
        accounts.filter {
            it.archivedAt == null ||
                it.id == editingTransaction?.accountId ||
                it.id == editingTransaction?.toAccountId
        }
    }

    val linkedFxCompanion = remember(editingTransaction, allTransactions) {
        val tx = editingTransaction ?: return@remember null
        if (tx.type == TransactionType.TRANSFER && tx.flowId.startsWith(LedgerRepository.FX_TRANSFER_FLOW_PREFIX)) {
            allTransactions.firstOrNull { it.flowId == tx.flowId && it.id != tx.id }
        } else {
            null
        }
    }

    var txType by remember(editingTransaction) {
        mutableStateOf(
            when (editingTransaction?.type) {
                TransactionType.INCOME -> TransactionType.INCOME
                TransactionType.TRANSFER -> TransactionType.TRANSFER
                else -> TransactionType.EXPENSE
            },
        )
    }
    var amountText by remember(editingTransaction, linkedFxCompanion) {
        val initialMinor = when {
            editingTransaction == null -> null
            editingTransaction.type == TransactionType.TRANSFER && linkedFxCompanion?.type == TransactionType.EXPENSE ->
                editingTransaction.amountMinor + linkedFxCompanion.amountMinor
            else -> editingTransaction.amountMinor
        }
        mutableStateOf(
            if (initialMinor != null) Money.formatYuan(initialMinor) else "",
        )
    }
    var receivedAmountText by remember(editingTransaction, linkedFxCompanion) {
        val initialReceivedMinor = when {
            editingTransaction == null || editingTransaction.type != TransactionType.TRANSFER -> null
            linkedFxCompanion?.type == TransactionType.INCOME ->
                editingTransaction.amountMinor + linkedFxCompanion.amountMinor
            else -> editingTransaction.amountMinor
        }
        mutableStateOf(
            if (initialReceivedMinor != null) Money.formatYuan(initialReceivedMinor) else "",
        )
    }
    var receivedTouched by remember(editingTransaction, linkedFxCompanion) {
        mutableStateOf(linkedFxCompanion != null)
    }
    var activeTransferField by remember(editingTransaction) {
        mutableStateOf("sent")
    }
    var fxLossBudgetExcluded by remember(editingTransaction, linkedFxCompanion) {
        mutableStateOf(
            if (linkedFxCompanion?.type == TransactionType.EXPENSE) linkedFxCompanion.budgetExcluded else true,
        )
    }
    var selectedAccountId by remember(editingTransaction, activeAccounts) {
        mutableStateOf(editingTransaction?.accountId ?: activeAccounts.firstOrNull()?.id.orEmpty())
    }
    var selectedToAccountId by remember(editingTransaction, activeAccounts) {
        mutableStateOf(
            editingTransaction?.toAccountId
                ?: activeAccounts.firstOrNull { it.id != selectedAccountId }?.id
                ?: activeAccounts.firstOrNull()?.id.orEmpty(),
        )
    }

    val visibleCategories = remember(categories, txType, editingTransaction) {
        val kind = if (txType == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        categories.filter { c ->
            c.kind == kind &&
                (!c.archivedAt.isNotNull() || c.id == editingTransaction?.categoryId) &&
                !(c.id == LedgerRepository.SYSTEM_INCOME_REFUND_ID && editingTransaction?.categoryId != c.id)
        }
    }

    var selectedCategoryId by remember(editingTransaction, txType, visibleCategories) {
        val initial = if (editingTransaction != null && editingTransaction.type == txType) {
            editingTransaction.categoryId
        } else {
            null
        }
        mutableStateOf(initial ?: visibleCategories.firstOrNull()?.id.orEmpty())
    }
    var selectedSourceId by remember(editingTransaction) {
        mutableStateOf(editingTransaction?.sourceId)
    }
    var selectedDate by remember(editingTransaction, todayIso) {
        mutableStateOf(editingTransaction?.date ?: todayIso)
    }
    var noteText by remember(editingTransaction) {
        mutableStateOf(editingTransaction?.note.orEmpty())
    }
    var counterpartyText by remember(editingTransaction) {
        mutableStateOf(editingTransaction?.counterparty.orEmpty())
    }
    var aaShares by remember(editingTransaction) {
        mutableIntStateOf(editingTransaction?.aaShares ?: 0)
    }
    var budgetExcluded by remember(editingTransaction) {
        mutableStateOf(editingTransaction?.budgetExcluded ?: false)
    }

    var errorText by remember { mutableStateOf<String?>(null) }
    var negativeConfirmMessage by remember { mutableStateOf<String?>(null) }
    var pendingOpId by remember { mutableStateOf(UUID.randomUUID().toString()) }
    var isSaving by remember { mutableStateOf(false) }

    // 弹窗控制状态
    var pickAccountTarget by remember { mutableStateOf<String?>(null) } // "from" | "to"
    var showNoteDialog by remember { mutableStateOf(false) }
    var showAaDialog by remember { mutableStateOf(false) }
    var showSourceDialog by remember { mutableStateOf(false) }
    var showDateDialog by remember { mutableStateOf(false) }
    var showBatchPreviewDialog by remember { mutableStateOf(false) }

    val sameNameMatch = remember(
        allTransactions,
        editingTransaction,
        txType,
        selectedCategoryId,
        counterpartyText,
        noteText,
    ) {
        val spec = SameNameCategoryMatcher.resolveSpec(
            type = txType,
            counterparty = counterpartyText,
            note = noteText,
            targetCategoryId = selectedCategoryId,
            refundMark = editingTransaction?.refundMark ?: RefundMark.NONE,
        ) ?: return@remember null
        val candidates = allTransactions.map { tx ->
            SameNameCandidate(
                id = tx.id,
                type = tx.type,
                categoryId = tx.categoryId,
                counterparty = tx.counterparty,
                note = tx.note,
                refundMark = tx.refundMark,
            )
        }
        SameNameCategoryMatcher.findMatchingIds(
            spec = spec,
            targetType = txType,
            targetCategoryId = selectedCategoryId,
            excludeTxId = editingTransaction?.id,
            candidates = candidates,
            sourceCategoryId = editingTransaction?.categoryId,
        ).takeIf { it.allCount > 0 }
    }

    var userCustomizedBatch by remember(editingTransaction, txType, selectedCategoryId) {
        mutableStateOf(false)
    }
    val categoryChangedInEdit = editingTransaction != null &&
        editingTransaction.type == txType &&
        selectedCategoryId.isNotEmpty() &&
        selectedCategoryId != editingTransaction.categoryId

    val defaultRecommendedIds = remember(sameNameMatch, categoryChangedInEdit) {
        val m = sameNameMatch ?: return@remember emptySet<String>()
        if (categoryChangedInEdit && m.spec.recommendedDefaultOn && m.sameSourceCount > 0) {
            m.sameSourceCategoryIds.toSet()
        } else {
            emptySet()
        }
    }
    var selectedBatchIds by remember(editingTransaction, txType, selectedCategoryId) {
        mutableStateOf(defaultRecommendedIds)
    }
    var applyCategoryToSameName by remember(editingTransaction, txType, selectedCategoryId) {
        mutableStateOf(defaultRecommendedIds.isNotEmpty())
    }
    if (!userCustomizedBatch) {
        if (selectedBatchIds != defaultRecommendedIds) {
            selectedBatchIds = defaultRecommendedIds
        }
        val expectedOn = defaultRecommendedIds.isNotEmpty()
        if (applyCategoryToSameName != expectedOn) {
            applyCategoryToSameName = expectedOn
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val fromAccountObj = activeAccounts.find { it.id == selectedAccountId }
    val toAccountObj = activeAccounts.find { it.id == selectedToAccountId }
    val isForeignTransfer = txType == TransactionType.TRANSFER &&
        (fromAccountObj?.type == AccountType.FOREIGN_CARD || toAccountObj?.type == AccountType.FOREIGN_CARD)

    fun submit(allowNegative: Boolean) {
        if (isSaving) return
        val parsedMinor = try {
            Money.parseStrict(amountText.ifEmpty { "0" })
        } catch (_: Exception) {
            errorText = "请输入有效金额"
            return
        }
        if (parsedMinor <= 0L) {
            errorText = "金额须大于 ¥0.00"
            return
        }
        if (selectedAccountId.isEmpty()) {
            errorText = "请先创建并选择账户"
            return
        }
        if (txType == TransactionType.TRANSFER && selectedToAccountId == selectedAccountId) {
            errorText = "转出与转入账户不能相同"
            return
        }
        val parsedReceivedMinor: Long? = if (isForeignTransfer && receivedTouched && receivedAmountText.isNotBlank()) {
            val rec = try {
                Money.parseStrict(receivedAmountText)
            } catch (_: Exception) {
                errorText = "实际到账金额格式无效"
                return
            }
            if (rec <= 0L) {
                errorText = "实际到账金额须大于 ¥0.00"
                return
            }
            rec
        } else {
            null
        }
        if (txType != TransactionType.TRANSFER && selectedCategoryId.isEmpty()) {
            errorText = "请选择分类"
            return
        }

        errorText = null
        isSaving = true
        val effectiveBatchIds = if (applyCategoryToSameName && sameNameMatch != null) {
            val validSet = sameNameMatch.allMatchedIds.toHashSet()
            selectedBatchIds.filter { it in validSet }
        } else {
            emptyList()
        }
        val cmd = LedgerRepository.SaveTransactionCommand(
            id = editingTransaction?.id ?: UUID.randomUUID().toString(),
            type = txType,
            date = selectedDate,
            amountMinor = parsedMinor,
            accountId = selectedAccountId,
            toAccountId = if (txType == TransactionType.TRANSFER) selectedToAccountId else null,
            categoryId = if (txType != TransactionType.TRANSFER) selectedCategoryId else null,
            sourceId = if (txType == TransactionType.INCOME) selectedSourceId else null,
            counterparty = counterpartyText,
            note = noteText,
            budgetExcluded = if (txType == TransactionType.EXPENSE) budgetExcluded else false,
            aaShares = if (txType == TransactionType.EXPENSE) aaShares else 0,
            allowNegative = allowNegative,
            expectedRevision = editingTransaction?.revision,
            applyCategoryToSameName = effectiveBatchIds.isNotEmpty(),
            sameNameBatchTxIds = effectiveBatchIds.takeIf { it.isNotEmpty() },
            transferReceivedMinor = parsedReceivedMinor,
            fxLossBudgetExcluded = fxLossBudgetExcluded,
        )
        onSave(
            cmd,
            pendingOpId,
            {
                isSaving = false
                onDismiss()
            },
            { msg ->
                isSaving = false
                negativeConfirmMessage = msg
            },
            { err ->
                isSaving = false
                pendingOpId = UUID.randomUUID().toString()
                errorText = err
            },
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = radius.sheetTop, topEnd = radius.sheetTop),
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.screenHorizontal)
                .padding(bottom = spacing.md),
        ) {
            // 1. 顶部类型分段切换 + 编辑模式删除按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                TypeSegmentedBar(
                    selected = txType,
                    directionLocked = editingTransaction?.occurrenceId != null,
                    onSelect = { next ->
                        txType = next
                        pendingOpId = UUID.randomUUID().toString()
                        errorText = null
                    },
                    modifier = Modifier.weight(1f),
                )
                if (editingTransaction != null && onDeleteRequest != null) {
                    IconButton(
                        onClick = { onDeleteRequest(editingTransaction) },
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(colors.statusDangerSoft),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "删除流水",
                            tint = colors.statusDanger,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(spacing.md))

            // 2. 大号等宽金额区 + 右侧单行账户胶囊
            val heroActiveAmount = if (isForeignTransfer && activeTransferField == "received") {
                if (receivedTouched) receivedAmountText else amountText
            } else {
                amountText
            }
            val displayAmount = heroActiveAmount.ifEmpty { "0.00" }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = "¥",
                        style = typography.amountMedium,
                        color = colors.textPrimary,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = displayAmount,
                        style = typography.amountHero,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(4.dp))
                    Box(
                        modifier = Modifier
                            .width(2.5.dp)
                            .height(30.dp)
                            .clip(CircleShape)
                            .background(colors.statusSafe),
                    )
                }

                Spacer(Modifier.width(spacing.xs))

                if (txType == TransactionType.TRANSFER) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val fromName = fromAccountObj?.name ?: "转出"
                        val toName = toAccountObj?.name ?: "转入"
                        YuliangCapsule(
                            text = fromName,
                            onClick = { pickAccountTarget = "from" },
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = null,
                            tint = colors.textMuted,
                            modifier = Modifier.size(14.dp),
                        )
                        YuliangCapsule(
                            text = toName,
                            onClick = { pickAccountTarget = "to" },
                        )
                    }
                } else {
                    val accName = fromAccountObj?.name ?: "选账户"
                    YuliangCapsule(
                        text = accName,
                        leadingDotColor = colors.statusSafe,
                        trailingIcon = Icons.Rounded.KeyboardArrowDown,
                        onClick = { pickAccountTarget = "from" },
                    )
                }
            }

            Spacer(Modifier.height(spacing.sm))
            YuliangHairlineDivider()
            Spacer(Modifier.height(spacing.sm))

            // 3. 分类网格（或转账 / 境外卡双金额损耗卡）
            val sentMinorPreview = runCatching { Money.parseStrict(amountText.ifEmpty { "0" }) }.getOrNull()
            val effectiveReceivedText = if (receivedTouched) receivedAmountText else amountText
            val receivedMinorPreview = runCatching { Money.parseStrict(effectiveReceivedText.ifEmpty { "0" }) }.getOrNull()
            val fxDeltaMinorPreview = if (
                isForeignTransfer &&
                sentMinorPreview != null && sentMinorPreview > 0L &&
                receivedMinorPreview != null && receivedMinorPreview > 0L
            ) {
                sentMinorPreview - receivedMinorPreview
            } else {
                0L
            }

            if (txType == TransactionType.TRANSFER) {
                if (isForeignTransfer) {
                    Surface(
                        shape = RoundedCornerShape(radius.innerCard),
                        color = colors.surfaceVariant,
                        border = BorderStroke(spacing.hairline, colors.outlineSubtle),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(spacing.sm),
                            verticalArrangement = Arrangement.spacedBy(spacing.xs),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                            ) {
                                val sentSelected = activeTransferField == "sent"
                                Surface(
                                    shape = RoundedCornerShape(radius.sm),
                                    color = if (sentSelected) colors.surface else colors.surfaceVariant,
                                    border = BorderStroke(
                                        if (sentSelected) 1.5.dp else spacing.hairline,
                                        if (sentSelected) colors.statusSafe else colors.outlineSubtle,
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(radius.sm))
                                        .clickable { activeTransferField = "sent" },
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = spacing.sm, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = "转出金额（${fromAccountObj?.name ?: "转出"}）",
                                            style = typography.micro,
                                            color = if (sentSelected) colors.statusSafe else colors.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "¥${amountText.ifEmpty { "0.00" }}",
                                            style = typography.amountSmall,
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                val recSelected = activeTransferField == "received"
                                Surface(
                                    shape = RoundedCornerShape(radius.sm),
                                    color = if (recSelected) colors.surface else colors.surfaceVariant,
                                    border = BorderStroke(
                                        if (recSelected) 1.5.dp else spacing.hairline,
                                        if (recSelected) colors.statusInfo else colors.outlineSubtle,
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(radius.sm))
                                        .clickable {
                                            if (!receivedTouched && receivedAmountText.isEmpty() && amountText.isNotEmpty()) {
                                                receivedAmountText = amountText
                                            }
                                            activeTransferField = "received"
                                        },
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = spacing.sm, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = "实际到账（${toAccountObj?.name ?: "转入"}）",
                                            style = typography.micro,
                                            color = if (recSelected) colors.statusInfo else colors.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = if (receivedTouched) {
                                                "¥${receivedAmountText.ifEmpty { "0.00" }}"
                                            } else if (amountText.isNotEmpty()) {
                                                "¥$amountText（点此修改）"
                                            } else {
                                                "默认同转出"
                                            },
                                            style = typography.amountSmall,
                                            color = if (receivedTouched) colors.textPrimary else colors.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }

                            val fxSummaryText = when {
                                fxDeltaMinorPreview > 0L -> {
                                    val ratePct = (fxDeltaMinorPreview.toDouble() / sentMinorPreview!!.toDouble()) * 100.0
                                    "汇兑损耗 ${Money.formatYuan(fxDeltaMinorPreview, withSymbol = true)}（${String.format(Locale.US, "%.2f", ratePct)}%）· 计入分析"
                                }
                                fxDeltaMinorPreview < 0L -> {
                                    val gain = -fxDeltaMinorPreview
                                    val ratePct = (gain.toDouble() / sentMinorPreview!!.toDouble()) * 100.0
                                    "汇兑收益 +${Money.formatYuan(gain, withSymbol = true)}（+${String.format(Locale.US, "%.2f", ratePct)}%）· 计入分析"
                                }
                                else -> "点选上方框输入转出与实际到账，差额将自动计入汇兑统计分析。"
                            }
                            val fxSummaryColor = when {
                                fxDeltaMinorPreview > 0L -> colors.statusWarn
                                fxDeltaMinorPreview < 0L -> colors.statusSafe
                                else -> colors.textSecondary
                            }
                            Text(
                                text = fxSummaryText,
                                style = typography.caption,
                                color = fxSummaryColor,
                            )
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(radius.innerCard),
                        color = colors.surfaceVariant,
                        border = BorderStroke(spacing.hairline, colors.outlineSubtle),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "账户间转账不计入收支与预算，两账户余额等额一减一增。",
                            style = typography.bodySecondary,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(spacing.md),
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 176.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    val rows = visibleCategories.chunked(4)
                    for (rowItems in rows) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        ) {
                            for (cat in rowItems) {
                                val selected = cat.id == selectedCategoryId
                                CategoryGridCell(
                                    category = cat,
                                    selected = selected,
                                    onClick = { selectedCategoryId = cat.id },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(4 - rowItems.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(spacing.sm))

            if (sameNameMatch != null && txType != TransactionType.TRANSFER) {
                val targetCatName = visibleCategories.find { it.id == selectedCategoryId }?.name ?: "目标分类"
                val validSet = sameNameMatch.allMatchedIds.toHashSet()
                val currentSelectedCount = selectedBatchIds.count { it in validSet }
                val checked = applyCategoryToSameName && currentSelectedCount > 0
                val summaryText = when {
                    checked && sameNameMatch.sameSourceCount in 1 until sameNameMatch.allCount &&
                        currentSelectedCount == sameNameMatch.sameSourceCount ->
                        "同时归类同原分类 $currentSelectedCount/${sameNameMatch.allCount} 笔「${sameNameMatch.spec.displayName}」"
                    checked ->
                        "同时归类 $currentSelectedCount 笔「${sameNameMatch.spec.displayName}」→「$targetCatName」"
                    sameNameMatch.sameSourceCount == 0 ->
                        "另有 ${sameNameMatch.allCount} 笔已归其他分类的「${sameNameMatch.spec.displayName}」"
                    else ->
                        "另有 ${sameNameMatch.allCount} 笔同名「${sameNameMatch.spec.displayName}」，点此同步"
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(radius.sm))
                        .background(if (checked) colors.statusSafeSoft else colors.surfaceVariant)
                        .border(
                            width = spacing.hairline,
                            color = if (checked) colors.statusSafeBorder else colors.outlineSubtle,
                            shape = RoundedCornerShape(radius.sm),
                        )
                        .padding(start = spacing.sm, end = 6.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(radius.xs))
                            .clickable {
                                userCustomizedBatch = true
                                if (checked) {
                                    applyCategoryToSameName = false
                                } else {
                                    val targetPool = if (selectedBatchIds.any { it in validSet }) {
                                        selectedBatchIds.filterTo(HashSet()) { it in validSet }
                                    } else if (sameNameMatch.sameSourceCount > 0) {
                                        sameNameMatch.sameSourceCategoryIds.toSet()
                                    } else {
                                        sameNameMatch.allMatchedIds.toSet()
                                    }
                                    selectedBatchIds = targetPool
                                    applyCategoryToSameName = targetPool.isNotEmpty()
                                }
                            }
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = if (checked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                            contentDescription = null,
                            tint = if (checked) colors.statusSafe else colors.textMuted,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = summaryText,
                            style = typography.caption,
                            color = if (checked) colors.statusSafe else colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(radius.pill),
                        color = colors.surface,
                        border = BorderStroke(spacing.hairline, if (checked) colors.statusSafeBorder else colors.outlineSubtle),
                        modifier = Modifier
                            .clip(RoundedCornerShape(radius.pill))
                            .clickable { showBatchPreviewDialog = true },
                    ) {
                        Text(
                            text = "明细",
                            style = typography.numericCaption,
                            color = colors.textPrimary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
                Spacer(Modifier.height(spacing.xs))
            }

            // 4. 属性标签胶囊行（强制单行水平滚动）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val noteLabel = when {
                    counterpartyText.isNotBlank() -> counterpartyText
                    noteText.isNotBlank() -> noteText
                    else -> "备注"
                }
                YuliangCapsule(
                    text = noteLabel,
                    leadingIcon = Icons.Rounded.EditNote,
                    containerColor = if (noteText.isNotBlank() || counterpartyText.isNotBlank()) colors.statusSafeSoft else colors.surfaceVariant,
                    contentColor = if (noteText.isNotBlank() || counterpartyText.isNotBlank()) colors.statusSafe else colors.textSecondary,
                    borderColor = if (noteText.isNotBlank() || counterpartyText.isNotBlank()) colors.statusSafeBorder else colors.outlineSubtle,
                    onClick = { showNoteDialog = true },
                )

                if (txType == TransactionType.EXPENSE) {
                    YuliangCapsule(
                        text = if (aaShares >= 2) "AA 1/$aaShares" else "AA 均摊",
                        leadingIcon = Icons.Rounded.Group,
                        containerColor = if (aaShares >= 2) colors.statusInfoSoft else colors.surfaceVariant,
                        contentColor = if (aaShares >= 2) colors.statusInfo else colors.textSecondary,
                        borderColor = if (aaShares >= 2) colors.statusInfoBorder else colors.outlineSubtle,
                        onClick = { showAaDialog = true },
                    )
                    YuliangCapsule(
                        text = "不计入预算",
                        leadingIcon = Icons.Rounded.Block,
                        containerColor = if (budgetExcluded) colors.statusWarnSoft else colors.surfaceVariant,
                        contentColor = if (budgetExcluded) colors.statusWarn else colors.textSecondary,
                        borderColor = if (budgetExcluded) colors.statusWarnBorder else colors.outlineSubtle,
                        onClick = { budgetExcluded = !budgetExcluded },
                    )
                }

                if (txType == TransactionType.TRANSFER && isForeignTransfer && fxDeltaMinorPreview > 0L) {
                    YuliangCapsule(
                        text = "损耗不计入预算",
                        leadingIcon = Icons.Rounded.Block,
                        containerColor = if (fxLossBudgetExcluded) colors.statusWarnSoft else colors.surfaceVariant,
                        contentColor = if (fxLossBudgetExcluded) colors.statusWarn else colors.textSecondary,
                        borderColor = if (fxLossBudgetExcluded) colors.statusWarnBorder else colors.outlineSubtle,
                        onClick = { fxLossBudgetExcluded = !fxLossBudgetExcluded },
                    )
                }

                if (txType == TransactionType.INCOME) {
                    val sourceName = sources.find { it.id == selectedSourceId }?.name ?: "收入来源"
                    YuliangCapsule(
                        text = sourceName,
                        leadingIcon = Icons.Rounded.Source,
                        containerColor = if (selectedSourceId != null) colors.statusSafeSoft else colors.surfaceVariant,
                        contentColor = if (selectedSourceId != null) colors.statusSafe else colors.textSecondary,
                        borderColor = if (selectedSourceId != null) colors.statusSafeBorder else colors.outlineSubtle,
                        onClick = { showSourceDialog = true },
                    )
                }
            }

            if (errorText != null) {
                Spacer(Modifier.height(spacing.xs))
                Text(
                    text = errorText!!,
                    style = typography.caption,
                    color = colors.statusDanger,
                )
            }

            Spacer(Modifier.height(spacing.sm))

            // 5. 4x4 自定义数字键盘 + 跨两行主保存按钮
            val formattedSaveLabel = runCatching {
                val minor = Money.parseStrict(amountText.ifEmpty { "0" })
                Money.formatYuan(minor, withSymbol = true)
            }.getOrElse { "¥0.00" }
            val editingReceived = isForeignTransfer && activeTransferField == "received"

            CustomAmountKeypad(
                dateLabel = formatShortDateLabel(selectedDate, todayIso),
                saveAmountLabel = formattedSaveLabel,
                isSaving = isSaving,
                onDigit = { digit ->
                    if (editingReceived) {
                        val base = if (receivedTouched) receivedAmountText else ""
                        receivedAmountText = appendAmountDigit(base, digit)
                        receivedTouched = true
                    } else {
                        amountText = appendAmountDigit(amountText, digit)
                    }
                    errorText = null
                },
                onDecimal = {
                    if (editingReceived) {
                        val base = if (receivedTouched) receivedAmountText else ""
                        if (!base.contains('.')) {
                            receivedAmountText = if (base.isEmpty()) "0." else "$base."
                        }
                        receivedTouched = true
                    } else {
                        if (!amountText.contains('.')) {
                            amountText = if (amountText.isEmpty()) "0." else "$amountText."
                        }
                    }
                    errorText = null
                },
                onBackspace = {
                    if (editingReceived) {
                        val base = if (receivedTouched) receivedAmountText else amountText
                        if (base.isNotEmpty()) {
                            receivedAmountText = base.dropLast(1)
                        }
                        receivedTouched = true
                    } else {
                        if (amountText.isNotEmpty()) {
                            amountText = amountText.dropLast(1)
                        }
                    }
                    errorText = null
                },
                onClear = {
                    if (editingReceived) {
                        receivedAmountText = ""
                        receivedTouched = true
                    } else {
                        amountText = ""
                    }
                    errorText = null
                },
                onDateClick = { showDateDialog = true },
                onSaveClick = { submit(allowNegative = false) },
            )
        }
    }

    // 账户选择弹窗
    if (pickAccountTarget != null) {
        val isTo = pickAccountTarget == "to"
        AlertDialog(
            onDismissRequest = { pickAccountTarget = null },
            title = { Text(if (isTo) "选择转入账户" else "选择账户", style = typography.sectionTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    activeAccounts.forEach { acc ->
                        val isSelected = if (isTo) acc.id == selectedToAccountId else acc.id == selectedAccountId
                        Surface(
                            shape = RoundedCornerShape(radius.sm),
                            color = if (isSelected) colors.statusSafeSoft else colors.surfaceVariant,
                            border = BorderStroke(
                                spacing.hairline,
                                if (isSelected) colors.statusSafeBorder else colors.outlineSubtle,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (isTo) selectedToAccountId = acc.id else selectedAccountId = acc.id
                                    pickAccountTarget = null
                                },
                        ) {
                            Text(
                                text = acc.name,
                                style = typography.body,
                                color = colors.textPrimary,
                                modifier = Modifier.padding(horizontal = spacing.md, vertical = 12.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickAccountTarget = null }) { Text("关闭") }
            },
        )
    }

    // 备注/商户弹窗
    if (showNoteDialog) {
        var tempCounterparty by remember { mutableStateOf(counterpartyText) }
        var tempNote by remember { mutableStateOf(noteText) }
        AlertDialog(
            onDismissRequest = { showNoteDialog = false },
            title = { Text("商户与备注", style = typography.sectionTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    OutlinedTextField(
                        value = tempCounterparty,
                        onValueChange = { if (it.length <= 120) tempCounterparty = it },
                        label = { Text("交易对方 / 商户（可选）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = tempNote,
                        onValueChange = { if (it.length <= 1000) tempNote = it },
                        label = { Text("备注说明（可选）") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        counterpartyText = tempCounterparty.trim()
                        noteText = tempNote.trim()
                        showNoteDialog = false
                    },
                ) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showNoteDialog = false }) { Text("取消") }
            },
        )
    }

    // AA 人数弹窗
    if (showAaDialog) {
        var sharesInput by remember { mutableStateOf(if (aaShares >= 2) aaShares.toString() else "2") }
        AlertDialog(
            onDismissRequest = { showAaDialog = false },
            title = { Text("AA 均摊设置", style = typography.sectionTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    Text(
                        text = "账面仍按全额扣减账户余额，但计算个人实际支出与本日预算时按人数均摊。",
                        style = typography.bodySecondary,
                        color = colors.textSecondary,
                    )
                    OutlinedTextField(
                        value = sharesInput,
                        onValueChange = { raw ->
                            if (raw.all { it.isDigit() } && raw.length <= 2) sharesInput = raw
                        },
                        label = { Text("均摊总人数（2–99）") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val n = sharesInput.toIntOrNull()
                        if (n != null && n in 2..99) {
                            aaShares = n
                            showAaDialog = false
                        }
                    },
                ) { Text("启用 AA") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        aaShares = 0
                        showAaDialog = false
                    },
                ) { Text("关闭 AA") }
            },
        )
    }

    // 收入来源弹窗
    if (showSourceDialog) {
        val activeSources = sources.filter { it.archivedAt == null || it.id == selectedSourceId }
        AlertDialog(
            onDismissRequest = { showSourceDialog = false },
            title = { Text("选择收入来源", style = typography.sectionTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    Surface(
                        shape = RoundedCornerShape(radius.sm),
                        color = if (selectedSourceId == null) colors.statusSafeSoft else colors.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selectedSourceId = null
                                showSourceDialog = false
                            },
                    ) {
                        Text(
                            text = "未指定来源",
                            style = typography.body,
                            modifier = Modifier.padding(horizontal = spacing.md, vertical = 12.dp),
                        )
                    }
                    activeSources.forEach { src ->
                        Surface(
                            shape = RoundedCornerShape(radius.sm),
                            color = if (src.id == selectedSourceId) colors.statusSafeSoft else colors.surfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedSourceId = src.id
                                    showSourceDialog = false
                                },
                        ) {
                            Text(
                                text = src.name,
                                style = typography.body,
                                modifier = Modifier.padding(horizontal = spacing.md, vertical = 12.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSourceDialog = false }) { Text("关闭") } },
        )
    }

    // 日期快速选择与输入弹窗
    if (showDateDialog) {
        var dateInput by remember { mutableStateOf(selectedDate) }
        var dateErr by remember { mutableStateOf<String?>(null) }
        val yesterdayIso = remember(todayIso) { LedgerDate.addDays(todayIso, -1) }
        val twoDaysAgoIso = remember(todayIso) { LedgerDate.addDays(todayIso, -2) }
        AlertDialog(
            onDismissRequest = { showDateDialog = false },
            title = { Text("选择流水日期", style = typography.sectionTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                        YuliangCapsule("今天", onClick = { dateInput = todayIso; dateErr = null })
                        YuliangCapsule("昨天", onClick = { dateInput = yesterdayIso; dateErr = null })
                        YuliangCapsule("前天", onClick = { dateInput = twoDaysAgoIso; dateErr = null })
                    }
                    OutlinedTextField(
                        value = dateInput,
                        onValueChange = { dateInput = it.trim(); dateErr = null },
                        label = { Text("日期 (YYYY-MM-DD)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (dateErr != null) {
                        Text(dateErr!!, style = typography.caption, color = colors.statusDanger)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (!LedgerDate.isValid(dateInput)) {
                            dateErr = "请输入有效的 YYYY-MM-DD 日期"
                        } else if (dateInput > todayIso) {
                            dateErr = "真实流水日期不能晚于今天"
                        } else {
                            selectedDate = dateInput
                            showDateDialog = false
                        }
                    },
                ) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showDateDialog = false }) { Text("取消") } },
        )
    }

    // 同名流水明细预览与单笔勾选弹窗
    if (showBatchPreviewDialog && sameNameMatch != null) {
        val targetCatName = visibleCategories.find { it.id == selectedCategoryId }?.name ?: "目标分类"
        val accountMap = remember(accounts) { accounts.associateBy { it.id } }
        val categoryMap = remember(categories) { categories.associateBy { it.id } }
        val txById = remember(allTransactions) { allTransactions.associateBy { it.id } }

        val initialScope = remember(sameNameMatch, selectedBatchIds) {
            val validAll = sameNameMatch.allMatchedIds.toHashSet()
            val sameSet = sameNameMatch.sameSourceCategoryIds.toHashSet()
            val currentInAll = selectedBatchIds.filter { it in validAll }
            if (sameNameMatch.sameSourceCount > 0 &&
                (currentInAll.isEmpty() || currentInAll.all { it in sameSet })
            ) {
                SameNameMatchScope.SAME_SOURCE_CATEGORY
            } else {
                SameNameMatchScope.ALL_SAME_NAME
            }
        }
        var scope by remember(sameNameMatch) { mutableStateOf(initialScope) }
        var draftSelected by remember(sameNameMatch, showBatchPreviewDialog) {
            val validAll = sameNameMatch.allMatchedIds.toHashSet()
            val initIds = if (applyCategoryToSameName) {
                selectedBatchIds.filterTo(HashSet()) { it in validAll }
            } else {
                sameNameMatch.idsFor(initialScope).toHashSet()
            }
            mutableStateOf<Set<String>>(initIds)
        }

        val visibleCandidateTxs = remember(sameNameMatch, scope, txById) {
            sameNameMatch.idsFor(scope)
                .mapNotNull { txById[it] }
                .sortedWith(compareByDescending<TransactionEntity> { it.date }.thenByDescending { it.occurredAt })
        }
        val visibleIds = remember(visibleCandidateTxs) { visibleCandidateTxs.mapTo(HashSet()) { it.id } }
        val selectedInScopeCount = draftSelected.count { it in visibleIds }

        AlertDialog(
            onDismissRequest = { showBatchPreviewDialog = false },
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("确认同步归类「${sameNameMatch.spec.displayName}」", style = typography.sectionTitle)
                    Text(
                        text = "目标分类：$targetCatName · 点击条目可单独取消勾选",
                        style = typography.caption,
                        color = colors.textSecondary,
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    // 作用域切换（方案 2：同原分类保护 vs 全部同名）
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        val sameLabel = if (editingTransaction != null) {
                            "仅同原分类 (${sameNameMatch.sameSourceCount})"
                        } else {
                            "仅“其他”分类 (${sameNameMatch.sameSourceCount})"
                        }
                        val sameSelected = scope == SameNameMatchScope.SAME_SOURCE_CATEGORY
                        YuliangCapsule(
                            text = sameLabel,
                            containerColor = if (sameSelected) colors.statusSafeSoft else colors.surfaceVariant,
                            contentColor = if (sameSelected) colors.statusSafe else colors.textSecondary,
                            borderColor = if (sameSelected) colors.statusSafeBorder else colors.outlineSubtle,
                            onClick = {
                                scope = SameNameMatchScope.SAME_SOURCE_CATEGORY
                                val allowed = sameNameMatch.sameSourceCategoryIds.toHashSet()
                                draftSelected = draftSelected.filterTo(HashSet()) { it in allowed }
                            },
                        )

                        val allSelected = scope == SameNameMatchScope.ALL_SAME_NAME
                        YuliangCapsule(
                            text = "全部同名 (${sameNameMatch.allCount})",
                            containerColor = if (allSelected) colors.statusInfoSoft else colors.surfaceVariant,
                            contentColor = if (allSelected) colors.statusInfo else colors.textSecondary,
                            borderColor = if (allSelected) colors.statusInfoBorder else colors.outlineSubtle,
                            onClick = { scope = SameNameMatchScope.ALL_SAME_NAME },
                        )
                    }

                    // 全选 / 全不选 / 计数栏
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "已选 $selectedInScopeCount / ${visibleCandidateTxs.size} 笔",
                            style = typography.numericCaption,
                            color = colors.textSecondary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                            Text(
                                text = "全选",
                                style = typography.label,
                                color = colors.statusInfo,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(radius.xs))
                                    .clickable { draftSelected = visibleIds.toHashSet() }
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                            Text(
                                text = "全不选",
                                style = typography.label,
                                color = colors.textSecondary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(radius.xs))
                                    .clickable { draftSelected = emptySet() }
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }

                    YuliangHairlineDivider()

                    if (visibleCandidateTxs.isEmpty()) {
                        Text(
                            text = "当前作用域下暂无符合条件的同名流水，可切换为「全部同名」查看。",
                            style = typography.caption,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(vertical = spacing.md),
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 260.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(visibleCandidateTxs, key = { it.id }) { item ->
                                val isChecked = item.id in draftSelected
                                val oldCatName = categoryMap[item.categoryId]?.name ?: "未分类"
                                val isDiffSourceCat = editingTransaction?.categoryId != null &&
                                    item.categoryId != editingTransaction.categoryId
                                val accName = accountMap[item.accountId]?.name ?: "未知账户"
                                val detailText = listOfNotNull(
                                    accName,
                                    item.note.takeIf { it.isNotBlank() && it != sameNameMatch.spec.displayName },
                                ).joinToString(" · ")
                                val amountPrefix = if (item.type == TransactionType.INCOME) "+" else "-"

                                Surface(
                                    shape = RoundedCornerShape(radius.sm),
                                    color = if (isChecked) colors.statusSafeSoft else colors.surfaceVariant,
                                    border = BorderStroke(
                                        spacing.hairline,
                                        if (isChecked) colors.statusSafeBorder else colors.outlineSubtle,
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            draftSelected = if (isChecked) {
                                                draftSelected - item.id
                                            } else {
                                                draftSelected + item.id
                                            }
                                        },
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = spacing.sm, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = if (isChecked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                            contentDescription = null,
                                            tint = if (isChecked) colors.statusSafe else colors.textMuted,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = item.date,
                                                    style = typography.numericCaption,
                                                    color = colors.textSecondary,
                                                )
                                                Text(
                                                    text = "$amountPrefix${Money.formatYuan(item.amountMinor, withSymbol = true)}",
                                                    style = typography.amountSmall,
                                                    color = if (item.type == TransactionType.INCOME) colors.income else colors.expense,
                                                )
                                            }
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                MicroTag(
                                                    text = "原:$oldCatName",
                                                    containerColor = if (isDiffSourceCat) colors.statusWarnSoft else colors.surface,
                                                    contentColor = if (isDiffSourceCat) colors.statusWarn else colors.textSecondary,
                                                )
                                                Text(
                                                    text = detailText,
                                                    style = typography.caption,
                                                    color = colors.textSecondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        userCustomizedBatch = true
                        val finalSet = draftSelected.filterTo(HashSet()) { it in visibleIds }
                        selectedBatchIds = finalSet
                        applyCategoryToSameName = finalSet.isNotEmpty()
                        showBatchPreviewDialog = false
                    },
                ) {
                    Text("确认（$selectedInScopeCount 笔）")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchPreviewDialog = false }) { Text("取消") }
            },
        )
    }

    // 负余额二次确认弹窗
    if (negativeConfirmMessage != null) {
        AlertDialog(
            onDismissRequest = { negativeConfirmMessage = null },
            title = { Text("余额不足确认", style = typography.sectionTitle) },
            text = { Text(negativeConfirmMessage!!, style = typography.bodySecondary) },
            confirmButton = {
                TextButton(
                    onClick = {
                        negativeConfirmMessage = null
                        submit(allowNegative = true)
                    },
                ) { Text("确认已真实发生", color = colors.statusDanger) }
            },
            dismissButton = {
                TextButton(onClick = { negativeConfirmMessage = null }) { Text("返回修改") }
            },
        )
    }
}

@Composable
private fun TypeSegmentedBar(
    selected: TransactionType,
    directionLocked: Boolean,
    onSelect: (TransactionType) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YuliangTheme.colors
    val radius = YuliangTheme.radius
    val items = listOf(
        TransactionType.EXPENSE to "支出",
        TransactionType.INCOME to "收入",
        TransactionType.TRANSFER to "转账",
    )
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(radius.innerCard))
            .background(colors.surfaceVariant)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items.forEach { (type, label) ->
            val isSelected = selected == type
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isSelected) colors.primaryAction else Color.Transparent)
                    .clickable(enabled = !directionLocked || isSelected) { onSelect(type) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = YuliangTheme.typography.label,
                    color = if (isSelected) colors.onPrimaryAction else colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun CategoryGridCell(
    category: CategoryEntity,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YuliangTheme.colors
    val radius = YuliangTheme.radius
    val icon = CategoryIconRegistry.resolve(category.iconKey, category.name)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(radius.innerCard))
            .background(if (selected) colors.statusSafeSoft else colors.surfaceVariant.copy(alpha = 0.6f))
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) colors.statusSafe else Color.Transparent,
                shape = RoundedCornerShape(radius.innerCard),
            )
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (selected) colors.primaryAction else colors.surface),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = category.name,
                tint = if (selected) colors.onPrimaryAction else colors.textSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            text = category.name,
            style = YuliangTheme.typography.caption,
            color = if (selected) colors.textPrimary else colors.textSecondary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CustomAmountKeypad(
    dateLabel: String,
    saveAmountLabel: String,
    isSaving: Boolean,
    onDigit: (Char) -> Unit,
    onDecimal: () -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    onDateClick: () -> Unit,
    onSaveClick: () -> Unit,
) {
    val spacing = YuliangTheme.spacing
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val radius = YuliangTheme.radius
    val keyHeight = 48.dp

    Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        // 第 1 行: 1 2 3 退格
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
            KeypadButton("1", Modifier.weight(1f).height(keyHeight)) { onDigit('1') }
            KeypadButton("2", Modifier.weight(1f).height(keyHeight)) { onDigit('2') }
            KeypadButton("3", Modifier.weight(1f).height(keyHeight)) { onDigit('3') }
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(keyHeight)
                    .clip(RoundedCornerShape(radius.key))
                    .clickable(onClick = onBackspace),
                shape = RoundedCornerShape(radius.key),
                color = colors.surfaceVariant,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Backspace,
                        contentDescription = "退格",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        // 第 2 行: 4 5 6 今天
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
            KeypadButton("4", Modifier.weight(1f).height(keyHeight)) { onDigit('4') }
            KeypadButton("5", Modifier.weight(1f).height(keyHeight)) { onDigit('5') }
            KeypadButton("6", Modifier.weight(1f).height(keyHeight)) { onDigit('6') }
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(keyHeight)
                    .clip(RoundedCornerShape(radius.key))
                    .clickable(onClick = onDateClick),
                shape = RoundedCornerShape(radius.key),
                color = colors.surfaceVariant,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CalendarToday,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(13.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = dateLabel,
                        style = typography.numericCaption,
                        color = colors.textPrimary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        // 第 3-4 行: 7 8 9 / . 0 清空 + 右侧跨两行保存主按钮
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            Column(
                modifier = Modifier.weight(3f),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    KeypadButton("7", Modifier.weight(1f).height(keyHeight)) { onDigit('7') }
                    KeypadButton("8", Modifier.weight(1f).height(keyHeight)) { onDigit('8') }
                    KeypadButton("9", Modifier.weight(1f).height(keyHeight)) { onDigit('9') }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    KeypadButton(".", Modifier.weight(1f).height(keyHeight), onClick = onDecimal)
                    KeypadButton("0", Modifier.weight(1f).height(keyHeight)) { onDigit('0') }
                    KeypadButton("清空", Modifier.weight(1f).height(keyHeight), isTextAction = true, onClick = onClear)
                }
            }

            Surface(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(radius.key))
                    .clickable(enabled = !isSaving, onClick = onSaveClick),
                shape = RoundedCornerShape(radius.key),
                color = colors.primaryAction,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 4.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = if (isSaving) "保存中" else "保存",
                        style = typography.cardTitle,
                        color = colors.onPrimaryAction,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = saveAmountLabel,
                        style = typography.numericCaption,
                        color = if (colors.isDark) colors.onPrimaryAction else colors.statusSafe,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun KeypadButton(
    label: String,
    modifier: Modifier = Modifier,
    isTextAction: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(YuliangTheme.radius.key))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(YuliangTheme.radius.key),
        color = colors.surfaceVariant,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = if (isTextAction) typography.label else typography.amountMedium,
                color = if (isTextAction) colors.textSecondary else colors.textPrimary,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

private fun appendAmountDigit(current: String, digit: Char): String {
    if (current == "0") return digit.toString()
    val dotIndex = current.indexOf('.')
    if (dotIndex >= 0) {
        if (current.length - dotIndex - 1 >= 2) return current
        return current + digit
    }
    if (current.length >= 8) return current
    return current + digit
}

private fun formatShortDateLabel(date: String, todayIso: String): String {
    if (date == todayIso) return "今天"
    if (date == LedgerDate.addDays(todayIso, -1)) return "昨天"
    return if (date.length >= 10) date.substring(5).replace('-', '/') else date
}

private fun Long?.isNotNull(): Boolean = this != null

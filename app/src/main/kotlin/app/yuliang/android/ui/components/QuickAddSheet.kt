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
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.KeyboardArrowDown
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
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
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

    var txType by remember(editingTransaction) {
        mutableStateOf(
            when (editingTransaction?.type) {
                TransactionType.INCOME -> TransactionType.INCOME
                TransactionType.TRANSFER -> TransactionType.TRANSFER
                else -> TransactionType.EXPENSE
            },
        )
    }
    var amountText by remember(editingTransaction) {
        mutableStateOf(
            if (editingTransaction != null) Money.formatYuan(editingTransaction.amountMinor) else "",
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

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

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
        if (txType != TransactionType.TRANSFER && selectedCategoryId.isEmpty()) {
            errorText = "请选择分类"
            return
        }

        errorText = null
        isSaving = true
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
            val displayAmount = amountText.ifEmpty { "0.00" }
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
                        val fromName = activeAccounts.find { it.id == selectedAccountId }?.name ?: "转出"
                        val toName = activeAccounts.find { it.id == selectedToAccountId }?.name ?: "转入"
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
                    val accName = activeAccounts.find { it.id == selectedAccountId }?.name ?: "选账户"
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

            // 3. 分类网格（或转账提示卡）
            if (txType == TransactionType.TRANSFER) {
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

            CustomAmountKeypad(
                dateLabel = formatShortDateLabel(selectedDate, todayIso),
                saveAmountLabel = formattedSaveLabel,
                isSaving = isSaving,
                onDigit = { digit ->
                    amountText = appendAmountDigit(amountText, digit)
                    errorText = null
                },
                onDecimal = {
                    if (!amountText.contains('.')) {
                        amountText = if (amountText.isEmpty()) "0." else "$amountText."
                    }
                    errorText = null
                },
                onBackspace = {
                    if (amountText.isNotEmpty()) {
                        amountText = amountText.dropLast(1)
                    }
                    errorText = null
                },
                onClear = {
                    amountText = ""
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

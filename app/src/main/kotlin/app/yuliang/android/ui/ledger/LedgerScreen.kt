package app.yuliang.android.ui.ledger

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FilterListOff
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.android.ui.YuliangUiState
import app.yuliang.android.ui.components.MicroTag
import app.yuliang.android.ui.components.TransactionRowItem
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangCard
import app.yuliang.android.ui.components.YuliangEmptyState
import app.yuliang.android.ui.components.YuliangHairlineDivider
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.calendar.AccountingPeriod
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.model.TransactionType
import app.yuliang.core.model.TxSource
import app.yuliang.core.money.Money

private const val PAGE_SIZE = 40

data class LedgerDrillDownFilter(
    val nonce: Int,
    val anchorMonth: java.time.YearMonth,
    val customRange: Pair<String, String>?,
    val type: TransactionType,
    val categoryId: String,
)

/**
 * 账本流水页：
 * - 支持自定义会计月切换
 * - 支持关键词 + 金额区间搜索，以及交易类型 / 账户 / 分类 / 来源多维筛选与统计页下钻区间筛选
 * - 列表按 40 条增量分页加载，底部预留 88.dp 防止 FAB 遮挡
 */
@Composable
fun LedgerScreen(
    state: YuliangUiState,
    searchTriggerNonce: Int = 0,
    drillDownFilter: LedgerDrillDownFilter? = null,
    unresolvedCaptureCount: Int = 0,
    onOpenPendingCapture: () -> Unit = {},
    onUnlockCirnoEgg: () -> Unit = {},
    onEditTransaction: (TransactionEntity) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing

    var anchorMonth by remember(state.currentPeriod.anchorMonth) {
        mutableStateOf(state.currentPeriod.anchorMonth)
    }
    val period = remember(anchorMonth, state.settings.accountingCycleStartDay) {
        AccountingPeriod.forAnchorMonth(anchorMonth, state.settings.accountingCycleStartDay)
    }

    var showSearchPanel by remember { mutableStateOf(false) }
    var showFilterPanel by remember { mutableStateOf(false) }

    var keyword by remember { mutableStateOf("") }
    var minYuanText by remember { mutableStateOf("") }
    var maxYuanText by remember { mutableStateOf("") }

    var selectedType by remember { mutableStateOf<TransactionType?>(null) }
    var selectedAccountId by remember { mutableStateOf<String?>(null) }
    var selectedCategoryId by remember { mutableStateOf<String?>(null) }
    var selectedSourceGroup by remember { mutableStateOf<SourceFilterGroup?>(null) }
    var customDateRange by remember { mutableStateOf<Pair<String, String>?>(null) }
    var visibleLimit by remember { mutableIntStateOf(PAGE_SIZE) }

    LaunchedEffect(searchTriggerNonce) {
        if (searchTriggerNonce > 0) {
            showSearchPanel = true
        }
    }

    LaunchedEffect(drillDownFilter?.nonce) {
        val req = drillDownFilter ?: return@LaunchedEffect
        anchorMonth = req.anchorMonth
        selectedType = req.type
        selectedCategoryId = req.categoryId
        selectedAccountId = null
        selectedSourceGroup = null
        keyword = ""
        minYuanText = ""
        maxYuanText = ""
        customDateRange = req.customRange
        showFilterPanel = true
    }

    val categoriesById = remember(state.categories) { state.categories.associateBy { it.id } }
    val accountsById = remember(state.accounts) { state.accounts.associateBy { it.id } }

    val minMinor = remember(minYuanText) {
        minYuanText.trim().takeIf { it.isNotEmpty() }?.let { raw -> Money.parseFlexible(raw)?.takeIf { it >= 0L } }
    }
    val maxMinor = remember(maxYuanText) {
        maxYuanText.trim().takeIf { it.isNotEmpty() }?.let { raw -> Money.parseFlexible(raw)?.takeIf { it >= 0L } }
    }

    val hasActiveFilters = keyword.isNotBlank() ||
        minMinor != null ||
        maxMinor != null ||
        selectedType != null ||
        selectedAccountId != null ||
        selectedCategoryId != null ||
        selectedSourceGroup != null ||
        customDateRange != null

    LaunchedEffect(
        period,
        customDateRange,
        keyword,
        minMinor,
        maxMinor,
        selectedType,
        selectedAccountId,
        selectedCategoryId,
        selectedSourceGroup,
    ) {
        visibleLimit = PAGE_SIZE
    }

    val effectiveRange = customDateRange ?: (period.startIso to period.endIso)
    val periodTransactions = remember(state.transactions, effectiveRange) {
        state.transactions
            .filter { it.date >= effectiveRange.first && it.date <= effectiveRange.second }
            .sortedWith(compareByDescending<TransactionEntity> { it.date }.thenByDescending { it.occurredAt })
    }

    val filteredTransactions = remember(
        periodTransactions,
        keyword,
        minMinor,
        maxMinor,
        selectedType,
        selectedAccountId,
        selectedCategoryId,
        selectedSourceGroup,
        categoriesById,
        accountsById,
    ) {
        val q = keyword.trim().lowercase()
        periodTransactions.filter { tx ->
            if (selectedType != null && tx.type != selectedType) return@filter false
            if (selectedAccountId != null && tx.accountId != selectedAccountId && tx.toAccountId != selectedAccountId) {
                return@filter false
            }
            if (selectedCategoryId != null && tx.categoryId != selectedCategoryId) return@filter false
            if (selectedSourceGroup != null && !selectedSourceGroup!!.matches(tx.txSource)) return@filter false
            if (minMinor != null && tx.amountMinor < minMinor) return@filter false
            if (maxMinor != null && tx.amountMinor > maxMinor) return@filter false
            if (q.isNotEmpty()) {
                val catName = tx.categoryId?.let { categoriesById[it]?.name }.orEmpty()
                val accName = accountsById[tx.accountId]?.name.orEmpty()
                val toAccName = tx.toAccountId?.let { accountsById[it]?.name }.orEmpty()
                val reasonText = tx.reason.orEmpty()
                val haystack = "${tx.note} ${tx.counterparty} $reasonText $catName $accName $toAccName ${tx.paymentInstrument}".lowercase()
                if (!haystack.contains(q)) return@filter false
            }
            true
        }
    }

    val expenseMinor = remember(filteredTransactions) {
        filteredTransactions.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountMinor }
    }
    val incomeMinor = remember(filteredTransactions) {
        filteredTransactions.filter { it.type == TransactionType.INCOME }.sumOf { it.amountMinor }
    }
    val netMinor = incomeMinor - expenseMinor

    val visibleTransactions = remember(filteredTransactions, visibleLimit) {
        filteredTransactions.take(visibleLimit)
    }
    val hasMore = filteredTransactions.size > visibleTransactions.size

    val groupedByDate = remember(visibleTransactions) {
        visibleTransactions.groupBy { it.date }.toSortedMap(compareByDescending { it })
    }
    val yesterdayIso = remember(state.todayIso) { LedgerDate.addDays(state.todayIso, -1) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        // 顶部会计月切换栏 + 搜索/筛选入口
        val searchActive = showSearchPanel || keyword.isNotBlank() || minMinor != null || maxMinor != null
        val filterActive = showFilterPanel || selectedType != null || selectedAccountId != null || selectedCategoryId != null || selectedSourceGroup != null || customDateRange != null
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.screenHorizontal, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        customDateRange = null
                        anchorMonth = anchorMonth.minusMonths(1)
                    },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = "上一周期",
                        tint = colors.textSecondary,
                    )
                }
                YuliangCapsule(
                    text = "${anchorMonth.year}年${anchorMonth.monthValue}月",
                    containerColor = colors.surface,
                    contentColor = colors.textPrimary,
                )
                IconButton(
                    onClick = {
                        customDateRange = null
                        anchorMonth = anchorMonth.plusMonths(1)
                    },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "下一周期",
                        tint = colors.textSecondary,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(YuliangTheme.radius.sm))
                        .background(if (searchActive) colors.statusInfoSoft else colors.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    IconButton(onClick = { showSearchPanel = !showSearchPanel }) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = "搜索流水",
                            tint = if (searchActive) colors.statusInfo else colors.textSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    if (keyword.isNotBlank() || minMinor != null || maxMinor != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(colors.statusInfo),
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(YuliangTheme.radius.sm))
                        .background(if (filterActive) colors.statusInfoSoft else colors.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    IconButton(onClick = { showFilterPanel = !showFilterPanel }) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "多维筛选",
                            tint = if (filterActive) colors.statusInfo else colors.textSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    if (selectedType != null || selectedAccountId != null || selectedCategoryId != null || selectedSourceGroup != null || customDateRange != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(colors.statusInfo),
                        )
                    }
                }
            }
        }

        if (unresolvedCaptureCount > 0) {
            YuliangCard(
                modifier = Modifier.padding(horizontal = spacing.screenHorizontal, vertical = 4.dp),
                containerColor = colors.statusWarnSoft,
                borderColor = colors.statusWarnBorder,
                contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.xs),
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
                            text = "待确认账单 ($unresolvedCaptureCount)",
                            containerColor = colors.statusWarn,
                            contentColor = colors.onPrimaryAction,
                        )
                        Text(
                            text = "点击处理自动捕获记录",
                            style = typography.caption,
                            color = colors.textPrimary,
                            maxLines = 1,
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = colors.statusWarn,
                    )
                }
            }
        }

        // 关键词与金额区间搜索面板
        AnimatedVisibility(visible = showSearchPanel) {
            YuliangCard(
                modifier = Modifier
                    .padding(horizontal = spacing.screenHorizontal)
                    .padding(bottom = spacing.xs),
                contentPadding = PaddingValues(spacing.md),
            ) {
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { raw ->
                        val normalized = raw.trim().lowercase()
                        if (normalized == "⑨" || normalized == "cirno" || normalized == "琪露诺") {
                            keyword = ""
                            onUnlockCirnoEgg()
                        } else {
                            keyword = raw
                        }
                    },
                    placeholder = { Text("搜索备注、商户、分类或账户") },
                    singleLine = true,
                    trailingIcon = {
                        if (keyword.isNotEmpty()) {
                            IconButton(onClick = { keyword = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "清空关键词")
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(spacing.xs))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    OutlinedTextField(
                        value = minYuanText,
                        onValueChange = { minYuanText = it },
                        label = { Text("最低金额(元)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = maxYuanText,
                        onValueChange = { maxYuanText = it },
                        label = { Text("最高金额(元)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // 多维单行胶囊筛选栏
        AnimatedVisibility(visible = showFilterPanel || hasActiveFilters) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = spacing.xs),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = spacing.screenHorizontal),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (hasActiveFilters) {
                        YuliangCapsule(
                            text = "重置筛选",
                            containerColor = colors.statusDangerSoft,
                            contentColor = colors.statusDanger,
                            borderColor = colors.statusDangerBorder,
                            onClick = {
                                keyword = ""
                                minYuanText = ""
                                maxYuanText = ""
                                selectedType = null
                                selectedAccountId = null
                                selectedCategoryId = null
                                selectedSourceGroup = null
                                customDateRange = null
                            },
                        )
                    }
                    if (customDateRange != null) {
                        YuliangCapsule(
                            text = "区间 ${customDateRange!!.first.substring(5)}~${customDateRange!!.second.substring(5)} ×",
                            containerColor = colors.statusInfoSoft,
                            contentColor = colors.statusInfo,
                            borderColor = colors.statusInfoBorder,
                            onClick = { customDateRange = null },
                        )
                    }
                    FilterTypeOption(null, "全部类型", selectedType) { selectedType = it }
                    FilterTypeOption(TransactionType.EXPENSE, "支出", selectedType) { selectedType = it }
                    FilterTypeOption(TransactionType.INCOME, "收入", selectedType) { selectedType = it }
                    FilterTypeOption(TransactionType.TRANSFER, "转账", selectedType) { selectedType = it }
                    FilterTypeOption(TransactionType.ADJUSTMENT, "校正", selectedType) { selectedType = it }
                }

                if (showFilterPanel) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = spacing.screenHorizontal),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        YuliangCapsule(
                            text = "全部账户",
                            containerColor = if (selectedAccountId == null) colors.primaryAction else colors.surface,
                            contentColor = if (selectedAccountId == null) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { selectedAccountId = null },
                        )
                        state.accounts.filter { it.archivedAt == null }.forEach { acc ->
                            val selected = selectedAccountId == acc.id
                            YuliangCapsule(
                                text = acc.name,
                                containerColor = if (selected) colors.primaryAction else colors.surface,
                                contentColor = if (selected) colors.onPrimaryAction else colors.textPrimary,
                                onClick = { selectedAccountId = if (selected) null else acc.id },
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = spacing.screenHorizontal),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        YuliangCapsule(
                            text = "全部分类",
                            containerColor = if (selectedCategoryId == null) colors.primaryAction else colors.surface,
                            contentColor = if (selectedCategoryId == null) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { selectedCategoryId = null },
                        )
                        state.categories.filter { it.archivedAt == null }.forEach { cat ->
                            val selected = selectedCategoryId == cat.id
                            YuliangCapsule(
                                text = cat.name,
                                containerColor = if (selected) colors.primaryAction else colors.surface,
                                contentColor = if (selected) colors.onPrimaryAction else colors.textPrimary,
                                onClick = { selectedCategoryId = if (selected) null else cat.id },
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = spacing.screenHorizontal),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        YuliangCapsule(
                            text = "全部来源",
                            containerColor = if (selectedSourceGroup == null) colors.primaryAction else colors.surface,
                            contentColor = if (selectedSourceGroup == null) colors.onPrimaryAction else colors.textPrimary,
                            onClick = { selectedSourceGroup = null },
                        )
                        SourceFilterGroup.entries.forEach { group ->
                            val selected = selectedSourceGroup == group
                            YuliangCapsule(
                                text = group.label,
                                containerColor = if (selected) colors.primaryAction else colors.surface,
                                contentColor = if (selected) colors.onPrimaryAction else colors.textPrimary,
                                onClick = { selectedSourceGroup = if (selected) null else group },
                            )
                        }
                    }
                }
            }
        }

        // 周期账面汇总条
        YuliangCard(
            modifier = Modifier.padding(horizontal = spacing.screenHorizontal),
            emphasized = true,
            contentPadding = PaddingValues(horizontal = spacing.md, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "区间 ${effectiveRange.first.substring(5).replace('-', '/')} - ${effectiveRange.second.substring(5).replace('-', '/')}",
                    style = typography.numericCaption,
                    color = colors.textMuted,
                )
                Text(
                    text = "${filteredTransactions.size} 笔记录",
                    style = typography.numericCaption,
                    color = colors.textMuted,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("支出 ", style = typography.caption, color = colors.textSecondary)
                        Text(Money.formatYuan(expenseMinor, withSymbol = true), style = typography.amountSmall, color = colors.textPrimary)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("收入 ", style = typography.caption, color = colors.textSecondary)
                        Text(Money.formatYuan(incomeMinor, withSymbol = true), style = typography.amountSmall, color = colors.income)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "结余 ",
                        style = typography.caption,
                        color = colors.textSecondary,
                    )
                    Text(
                        text = Money.formatYuan(netMinor, withSymbol = true, showPlus = true),
                        style = typography.amountSmall,
                        color = if (netMinor >= 0L) colors.statusSafe else colors.statusDanger,
                    )
                }
            }
        }

        Spacer(Modifier.height(spacing.sm))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = spacing.screenHorizontal,
                end = spacing.screenHorizontal,
                top = spacing.xxs,
                bottom = spacing.listBottomPaddingForFab,
            ),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            if (groupedByDate.isEmpty()) {
                item {
                    YuliangCard {
                        if (hasActiveFilters) {
                            YuliangEmptyState(
                                icon = Icons.Rounded.FilterListOff,
                                title = "没有符合筛选条件的记录",
                                subtitle = "尝试放宽关键词、金额区间或切换筛选标签",
                                actionLabel = "重置筛选",
                                onAction = {
                                    keyword = ""
                                    minYuanText = ""
                                    maxYuanText = ""
                                    selectedType = null
                                    selectedAccountId = null
                                    selectedCategoryId = null
                                    selectedSourceGroup = null
                                    customDateRange = null
                                },
                            )
                        } else {
                            YuliangEmptyState(
                                icon = Icons.AutoMirrored.Rounded.ReceiptLong,
                                title = "本周期暂无流水记录",
                                subtitle = "点击右下角 + 记一笔，或切换上方月份查看历史账单",
                            )
                        }
                    }
                }
            } else {
                items(groupedByDate.entries.toList(), key = { it.key }) { (dateIso, dayTxs) ->
                    val dayExpense = dayTxs.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountMinor }
                    val dayIncome = dayTxs.filter { it.type == TransactionType.INCOME }.sumOf { it.amountMinor }
                    val dayLabel = when (dateIso) {
                        state.todayIso -> "${dateIso.substring(5).replace('-', '/')} · 今天"
                        yesterdayIso -> "${dateIso.substring(5).replace('-', '/')} · 昨天"
                        else -> dateIso.substring(5).replace('-', '/')
                    }
                    val daySummary = buildList {
                        if (dayExpense > 0L) add("支 ${Money.formatYuan(dayExpense, withSymbol = true)}")
                        if (dayIncome > 0L) add("收 ${Money.formatYuan(dayIncome, withSymbol = true)}")
                    }.joinToString(" · ")

                    YuliangCard(
                        contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.xs),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(dayLabel, style = typography.numericCaption, color = colors.textSecondary)
                            if (daySummary.isNotEmpty()) {
                                Text(daySummary, style = typography.numericCaption, color = colors.textMuted)
                            }
                        }
                        YuliangHairlineDivider()
                        dayTxs.forEachIndexed { idx, tx ->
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
                            if (idx < dayTxs.lastIndex) {
                                YuliangHairlineDivider()
                            }
                        }
                    }
                }

                if (hasMore) {
                    item {
                        OutlinedButton(
                            onClick = { visibleLimit += PAGE_SIZE },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("加载更多（已显示 ${visibleTransactions.size} / ${filteredTransactions.size} 笔）")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterTypeOption(
    value: TransactionType?,
    label: String,
    selectedValue: TransactionType?,
    onSelect: (TransactionType?) -> Unit,
) {
    val colors = YuliangTheme.colors
    val selected = selectedValue == value
    YuliangCapsule(
        text = label,
        containerColor = if (selected) colors.primaryAction else colors.surface,
        contentColor = if (selected) colors.onPrimaryAction else colors.textPrimary,
        onClick = { onSelect(value) },
    )
}

private enum class SourceFilterGroup(val label: String) {
    MANUAL("手动记账"),
    WECHAT("微信导入"),
    ALIPAY("支付宝导入"),
    LEGACY("旧版迁移"),
    CAPTURE("自动记账");

    fun matches(source: TxSource): Boolean = when (this) {
        MANUAL -> source == TxSource.MANUAL
        WECHAT -> source == TxSource.IMPORT_WECHAT
        ALIPAY -> source == TxSource.IMPORT_ALIPAY
        LEGACY -> source == TxSource.IMPORT_LEGACY_V2
        CAPTURE -> source == TxSource.CAPTURE_NOTIFICATION || source == TxSource.CAPTURE_A11Y || source == TxSource.CAPTURE_SMS
    }
}

package app.yuliang.android.data.repository

import androidx.room.withTransaction
import app.yuliang.android.data.db.YuliangDatabase
import app.yuliang.android.data.db.dao.AccountBalanceRow
import app.yuliang.android.data.db.entity.AccountEntity
import app.yuliang.android.data.db.entity.CategoryEntity
import app.yuliang.android.data.db.entity.CommandReceiptEntity
import app.yuliang.android.data.db.entity.IncomeSourceEntity
import app.yuliang.android.data.db.entity.LedgerSettingsEntity
import app.yuliang.android.data.db.entity.LocalMetaEntity
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.core.calendar.AccountingPeriod
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.capture.CaptureFieldLock
import app.yuliang.core.ledger.BalanceCalculator
import app.yuliang.core.ledger.SameNameCandidate
import app.yuliang.core.ledger.SameNameCategoryMatcher
import app.yuliang.core.model.AccountSnapshot
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.AdjustmentDirection
import app.yuliang.core.model.BudgetMode
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import app.yuliang.core.model.TxSource
import app.yuliang.core.money.Money
import app.yuliang.core.planning.RefField
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Clock
import java.util.UUID

/**
 * 核心账本事务仓库。
 * 所有写命令均在 Room @Transaction 内执行：
 * - epoch 校验防恢复后旧草稿写入
 * - command_receipts 严格幂等（同 ID 同参返回原结果，同 ID 异参拒绝）
 * - revision 乐观并发锁
 * - 增量 SQL 校验与持久化（不扫描或重写全库）
 */
class LedgerRepository(
    private val db: YuliangDatabase,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val settingsDao = db.settingsDao()
    private val ledgerDao = db.ledgerDao()
    private val planningDao = db.planningDao()

    private val json = Json { encodeDefaults = true }

    companion object {
        const val SYSTEM_EXPENSE_OTHER_ID = "sys_expense_other"
        const val SYSTEM_INCOME_OTHER_ID = "sys_income_other"
        const val SYSTEM_INCOME_REFUND_ID = "sys_income_refund"
        const val SYSTEM_EXPENSE_FX_LOSS_ID = "sys_expense_fx_loss"
        const val SYSTEM_INCOME_FX_GAIN_ID = "sys_income_fx_gain"
        const val FX_TRANSFER_FLOW_PREFIX = "FX_XFER:"
    }

    fun observeSettings(): Flow<LedgerSettingsEntity?> = settingsDao.observeSettings()
    fun observeLocalMeta(): Flow<LocalMetaEntity?> = settingsDao.observeLocalMeta()
    fun observeAccounts(): Flow<List<AccountEntity>> = ledgerDao.observeAccounts()
    fun observeAccountBalances(): Flow<List<AccountBalanceRow>> = ledgerDao.observeAccountBalances()
    fun observeCategories(): Flow<List<CategoryEntity>> = ledgerDao.observeCategories()
    fun observeIncomeSources(): Flow<List<IncomeSourceEntity>> = ledgerDao.observeIncomeSources()
    fun observeAllTransactions(): Flow<List<TransactionEntity>> = ledgerDao.observeAllTransactions()
    fun observeTransactionsInRange(startDate: String, endDate: String): Flow<List<TransactionEntity>> =
        ledgerDao.observeTransactionsInRange(startDate, endDate)

    /** 初始化单例配置、本地代次元数据及受保护系统分类（幂等） */
    suspend fun ensureInitialized(): LocalMetaEntity = db.withTransaction {
        val now = clock.millis()
        if (settingsDao.getSettings() == null) {
            settingsDao.upsertSettings(LedgerSettingsEntity(updatedAt = now))
        }
        val meta = settingsDao.getLocalMeta() ?: LocalMetaEntity(
            epoch = UUID.randomUUID().toString(),
            changeVersion = 0L,
        ).also { settingsDao.upsertLocalMeta(it) }

        ensureSystemCategory(SYSTEM_EXPENSE_OTHER_ID, "其他", CategoryKind.EXPENSE, 999, now)
        ensureSystemCategory(SYSTEM_EXPENSE_FX_LOSS_ID, "汇兑损耗", CategoryKind.EXPENSE, 998, now, iconKey = "fx")
        ensureSystemCategory(SYSTEM_INCOME_OTHER_ID, "其他", CategoryKind.INCOME, 998, now)
        ensureSystemCategory(SYSTEM_INCOME_FX_GAIN_ID, "汇兑收益", CategoryKind.INCOME, 997, now, iconKey = "fx")
        ensureSystemCategory(SYSTEM_INCOME_REFUND_ID, "退款", CategoryKind.INCOME, 999, now)
        meta
    }

    private suspend fun ensureSystemCategory(
        id: String,
        name: String,
        kind: CategoryKind,
        sortOrder: Int,
        now: Long,
        iconKey: String = "",
    ) {
        if (ledgerDao.getCategoryById(id) == null) {
            ledgerDao.upsertCategory(
                CategoryEntity(
                    id = id,
                    name = name,
                    kind = kind,
                    iconKey = iconKey,
                    sortOrder = sortOrder,
                    isSystem = true,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        }
    }

    data class LedgerConfigCommand(
        val timeZone: String,
        val accountingCycleStartDay: Int,
        val budgetMode: BudgetMode,
        val monthlyBudgetMinor: Long,
        val dailyBudgetMinor: Long,
    )

    suspend fun configureLedger(
        cmd: LedgerConfigCommand,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val payloadKey = "cfg:${cmd.timeZone}:${cmd.accountingCycleStartDay}:${cmd.budgetMode}:${cmd.monthlyBudgetMinor}:${cmd.dailyBudgetMinor}"
        return executeCommand(operationId, expectedEpoch, "configureLedger", payloadKey) {
            val current = settingsDao.getSettings() ?: LedgerSettingsEntity(updatedAt = clock.millis())
            LedgerDate.requireSupportedTimeZone(cmd.timeZone)
            AccountingPeriod.requireValidStartDay(cmd.accountingCycleStartDay)
            require(cmd.monthlyBudgetMinor in 0L..Money.MAX_MINOR) { "月预算超出范围" }
            require(cmd.dailyBudgetMinor in 0L..Money.MAX_MINOR) { "日预算超出范围" }
            if (cmd.timeZone != current.timeZone && ledgerDao.countAccounts() > 0) {
                throw IllegalStateException("建账后账本时区不可变更")
            }
            settingsDao.upsertSettings(
                current.copy(
                    timeZone = cmd.timeZone,
                    accountingCycleStartDay = cmd.accountingCycleStartDay,
                    budgetMode = cmd.budgetMode,
                    monthlyBudgetMinor = cmd.monthlyBudgetMinor,
                    dailyBudgetMinor = cmd.dailyBudgetMinor,
                    updatedAt = clock.millis(),
                ),
            )
            listOf(LedgerSettingsEntity.SINGLETON_ID)
        }
    }

    data class SaveAccountCommand(
        val id: String,
        val name: String,
        val type: AccountType,
        val openingDate: String,
        val openingBalanceMinor: Long,
        val cardLast4: String? = null,
        val institutionName: String? = null,
        val sortOrder: Int = 0,
        val archive: Boolean = false,
        val expectedRevision: Int? = null,
    )

    suspend fun saveAccount(
        cmd: SaveAccountCommand,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val trimmedName = cmd.name.trim()
        val payloadKey = "acc:${cmd.id}:$trimmedName:${cmd.type}:${cmd.openingDate}:${cmd.openingBalanceMinor}:${cmd.cardLast4}:${cmd.institutionName}:${cmd.sortOrder}:${cmd.archive}:${cmd.expectedRevision}"
        return executeCommand(operationId, expectedEpoch, "saveAccount", payloadKey) {
            require(trimmedName.isNotEmpty() && trimmedName.length <= 100) { "账户名称须为 1–100 个字符" }
            Money.requireSignedMinor(cmd.openingBalanceMinor)
            val settings = requireSettings()
            val todayIso = LedgerDate.todayIso(settings.timeZone, clock)
            val openingDate = LedgerDate.format(LedgerDate.parse(cmd.openingDate))
            require(openingDate <= todayIso) { "开户日期不能在未来" }
            val cleanLast4 = cmd.cardLast4?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanLast4 != null) require(Regex("^\\d{4}$").matches(cleanLast4)) { "卡尾号须为 4 位数字" }

            val old = ledgerDao.getAccountById(cmd.id)
            checkRevision(old?.revision, cmd.expectedRevision)

            if (old != null) {
                val txCount = ledgerDao.countTransactionsForAccount(old.id)
                if (txCount > 0 && (old.openingDate != openingDate || old.openingBalanceMinor != cmd.openingBalanceMinor)) {
                    throw IllegalStateException("已有流水，开户初值已锁定，请使用余额校正")
                }
            }
            if (cmd.archive) {
                if (old == null) throw IllegalArgumentException("不能直接新建已归档账户")
                val balance = ledgerDao.computeAccountBalance(old.id) ?: old.openingBalanceMinor
                if (balance != 0L) throw IllegalStateException("归档账户余额必须为零")
                if (PlanningTransactionHelper.hasLiveReference(planningDao, RefField.ACCOUNT_ID, old.id, todayIso)) {
                    throw IllegalStateException("账户仍被活动计划或待确认账单引用")
                }
            }

            val now = clock.millis()
            val entity = AccountEntity(
                id = cmd.id,
                name = trimmedName,
                type = cmd.type,
                openingDate = openingDate,
                openingBalanceMinor = cmd.openingBalanceMinor,
                cardLast4 = cleanLast4,
                institutionName = cmd.institutionName?.trim()?.takeIf { it.isNotEmpty() },
                sortOrder = cmd.sortOrder,
                archivedAt = if (cmd.archive) (old?.archivedAt ?: now) else null,
                revision = if (old == null) 0 else old.revision + 1,
                createdAt = old?.createdAt ?: now,
                updatedAt = now,
            )
            ledgerDao.upsertAccount(entity)
            listOf(entity.id)
        }
    }

    suspend fun deleteAccount(
        accountId: String,
        expectedRevision: Int,
        expectedEpoch: String,
        operationId: String,
        deleteTransactions: Boolean = false,
    ): List<String> {
        val payloadKey = "delAcc:$accountId:$expectedRevision:$deleteTransactions"
        return executeCommand(operationId, expectedEpoch, "deleteAccount", payloadKey) {
            val old = ledgerDao.getAccountById(accountId) ?: throw IllegalArgumentException("账户不存在")
            checkRevision(old.revision, expectedRevision)
            if (ledgerDao.countAccounts() <= 1) {
                throw IllegalStateException("至少需保留一个账户")
            }
            val accountTxs = ledgerDao.getTransactionsForAccount(accountId)
            val settings = requireSettings()
            val todayIso = LedgerDate.todayIso(settings.timeZone, clock)
            val now = clock.millis()
            val hasLivePlanRef = PlanningTransactionHelper.hasLiveReference(
                planningDao = planningDao,
                field = RefField.ACCOUNT_ID,
                targetId = accountId,
                todayIso = todayIso,
            )
            if (!deleteTransactions && accountTxs.isNotEmpty()) {
                throw IllegalStateException("该账户存在 ${accountTxs.size} 笔历史流水；如需彻底移除，请勾选下方强清理选项，或改用「归档」")
            }
            if (!deleteTransactions && hasLivePlanRef) {
                throw IllegalStateException("该账户仍被活跃计划或待处理账单实例引用；如需彻底移除，请勾选「强制清理关联流水并解绑计划/账单账户」")
            }

            // 先安全解绑计划（含未来条款 changesJson）与账单实例的 accountId 引用置为待分配（null），
            // 避免后续 undoSettlementInTx 对已归档账户触发「账户已归档不可用」拦截及外键 RESTRICT。
            for (plan in planningDao.getAllPlans()) {
                val changes = PlanningTransactionHelper.decodePlanChanges(plan.changesJson)
                val hasSelf = plan.accountId == accountId
                val hasChangeRef = changes.any { it.accountId == accountId }
                if (hasSelf || hasChangeRef) {
                    val updatedChanges = if (hasChangeRef) {
                        PlanningTransactionHelper.encodePlanChanges(
                            changes.map { c -> if (c.accountId == accountId) c.copy(accountId = null) else c },
                        )
                    } else {
                        plan.changesJson
                    }
                    planningDao.upsertPlan(
                        plan.copy(
                            accountId = if (hasSelf) null else plan.accountId,
                            changesJson = updatedChanges,
                            revision = plan.revision + 1,
                            updatedAt = now,
                        ),
                    )
                }
            }
            for (occ in planningDao.getAllOccurrences()) {
                if (occ.accountId == accountId) {
                    planningDao.upsertOccurrence(
                        occ.copy(
                            accountId = null,
                            revision = occ.revision + 1,
                            updatedAt = now,
                        ),
                    )
                }
            }

            val captureDao = db.captureDao()
            if (accountTxs.isNotEmpty()) {
                val deletedIds = accountTxs.mapTo(HashSet(accountTxs.size)) { it.id }

                for (tx in accountTxs) {
                    if (tx.type == TransactionType.EXPENSE) {
                        val linkedRefunds = ledgerDao.getRefundIncomesForExpense(tx.id)
                        for (refundTx in linkedRefunds) {
                            if (refundTx.id !in deletedIds) {
                                ledgerDao.upsertTransaction(
                                    refundTx.copy(
                                        refundOfTxId = null,
                                        revision = refundTx.revision + 1,
                                        updatedAt = now,
                                    ),
                                )
                            }
                        }
                    }
                }

                val externalExpenseIdsToRecompute = accountTxs
                    .mapNotNull { it.refundOfTxId }
                    .filter { it !in deletedIds }
                    .distinct()

                for (tx in accountTxs) {
                    PlanningTransactionHelper.undoSettlementInTx(
                        ledgerDao = ledgerDao,
                        planningDao = planningDao,
                        tx = tx,
                        operationId = operationId,
                        todayIso = todayIso,
                        now = now,
                    )
                    captureDao.clearLinkedTxId(tx.id)
                    ledgerDao.deleteTransactionById(tx.id)
                }

                for (expenseId in externalExpenseIdsToRecompute) {
                    val expense = ledgerDao.getTransactionById(expenseId) ?: continue
                    val survivingRefundSum = ledgerDao.getRefundIncomesForExpense(expenseId).sumOf { it.amountMinor }
                    val newMark = when {
                        survivingRefundSum <= 0L -> RefundMark.NONE
                        survivingRefundSum >= expense.amountMinor -> RefundMark.REFUNDED_EXPENSE
                        else -> RefundMark.PARTIAL_REFUNDED_EXPENSE
                    }
                    if (expense.refundMark != newMark) {
                        ledgerDao.upsertTransaction(
                            expense.copy(
                                refundMark = newMark,
                                revision = expense.revision + 1,
                                updatedAt = now,
                            ),
                        )
                    }
                }
            }
            captureDao.clearSuggestedAccount(accountId)
            captureDao.clearMerchantRuleAccount(accountId)
            ledgerDao.deleteAccountById(accountId)
            listOf(accountId)
        }
    }

    data class SaveCategoryCommand(
        val id: String,
        val name: String,
        val kind: CategoryKind,
        val iconKey: String = "",
        val sortOrder: Int = 0,
        val archive: Boolean = false,
        val expectedRevision: Int? = null,
    )

    suspend fun saveCategory(
        cmd: SaveCategoryCommand,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val trimmedName = cmd.name.trim()
        val payloadKey = "cat:${cmd.id}:$trimmedName:${cmd.kind}:${cmd.iconKey}:${cmd.sortOrder}:${cmd.archive}:${cmd.expectedRevision}"
        return executeCommand(operationId, expectedEpoch, "saveCategory", payloadKey) {
            require(trimmedName.isNotEmpty() && trimmedName.length <= 100) { "分类名称须为 1–100 个字符" }
            val old = ledgerDao.getCategoryById(cmd.id)
            checkRevision(old?.revision, cmd.expectedRevision)
            if (old != null) {
                if (old.kind != cmd.kind) throw IllegalStateException("分类方向不可改变")
                if (old.isSystem && (old.name != trimmedName || cmd.archive)) {
                    throw IllegalStateException("系统内置分类不可改名或归档")
                }
            }
            if (cmd.archive) {
                val todayIso = LedgerDate.todayIso(requireSettings().timeZone, clock)
                if (PlanningTransactionHelper.hasLiveReference(planningDao, RefField.CATEGORY_ID, cmd.id, todayIso)) {
                    throw IllegalStateException("分类仍被计划引用，请先修改或停止相关计划")
                }
            }
            val now = clock.millis()
            val entity = CategoryEntity(
                id = cmd.id,
                name = trimmedName,
                kind = cmd.kind,
                iconKey = cmd.iconKey.trim(),
                sortOrder = cmd.sortOrder,
                isSystem = old?.isSystem ?: false,
                archivedAt = if (cmd.archive) (old?.archivedAt ?: now) else null,
                revision = if (old == null) 0 else old.revision + 1,
                createdAt = old?.createdAt ?: now,
                updatedAt = now,
            )
            ledgerDao.upsertCategory(entity)
            listOf(entity.id)
        }
    }

    data class SaveIncomeSourceCommand(
        val id: String,
        val name: String,
        val archive: Boolean = false,
        val expectedRevision: Int? = null,
    )

    suspend fun saveIncomeSource(
        cmd: SaveIncomeSourceCommand,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val trimmedName = cmd.name.trim()
        val payloadKey = "src:${cmd.id}:$trimmedName:${cmd.archive}:${cmd.expectedRevision}"
        return executeCommand(operationId, expectedEpoch, "saveIncomeSource", payloadKey) {
            require(trimmedName.isNotEmpty() && trimmedName.length <= 100) { "收入来源名称须为 1–100 个字符" }
            val old = ledgerDao.getIncomeSourceById(cmd.id)
            checkRevision(old?.revision, cmd.expectedRevision)
            if (cmd.archive) {
                val todayIso = LedgerDate.todayIso(requireSettings().timeZone, clock)
                if (PlanningTransactionHelper.hasLiveReference(planningDao, RefField.SOURCE_ID, cmd.id, todayIso)) {
                    throw IllegalStateException("收入来源仍被计划引用")
                }
            }
            val now = clock.millis()
            val entity = IncomeSourceEntity(
                id = cmd.id,
                name = trimmedName,
                archivedAt = if (cmd.archive) (old?.archivedAt ?: now) else null,
                revision = if (old == null) 0 else old.revision + 1,
                createdAt = old?.createdAt ?: now,
                updatedAt = now,
            )
            ledgerDao.upsertIncomeSource(entity)
            listOf(entity.id)
        }
    }

    data class SaveTransactionCommand(
        val id: String,
        val type: TransactionType,
        val date: String,
        val occurredAt: Long? = null,
        val amountMinor: Long,
        val accountId: String,
        val toAccountId: String? = null,
        val categoryId: String? = null,
        val sourceId: String? = null,
        val direction: AdjustmentDirection? = null,
        val reason: String? = null,
        val counterparty: String = "",
        val note: String = "",
        val budgetExcluded: Boolean = false,
        val aaShares: Int = 0,
        val allowNegative: Boolean = false,
        val expectedRevision: Int? = null,
        val applyCategoryToSameName: Boolean = false,
        val sameNameBatchTxIds: List<String>? = null,
        val transferReceivedMinor: Long? = null,
        val fxLossBudgetExcluded: Boolean = true,
    )

    suspend fun saveTransaction(
        cmd: SaveTransactionCommand,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val payloadKey = listOf(
            "tx", cmd.id, cmd.type, cmd.date, cmd.amountMinor, cmd.accountId, cmd.toAccountId,
            cmd.categoryId, cmd.sourceId, cmd.direction, cmd.reason?.trim(), cmd.counterparty.trim(),
            cmd.note.trim(), cmd.budgetExcluded, cmd.aaShares, cmd.allowNegative, cmd.expectedRevision,
            cmd.applyCategoryToSameName,
            cmd.sameNameBatchTxIds?.sorted()?.joinToString(","),
            cmd.transferReceivedMinor,
            cmd.fxLossBudgetExcluded,
        ).joinToString("|")

        return executeCommand(operationId, expectedEpoch, "saveTransaction", payloadKey) {
            Money.requirePositiveMinor(cmd.amountMinor)
            val date = LedgerDate.format(LedgerDate.parse(cmd.date))
            val settings = requireSettings()
            val todayIso = LedgerDate.todayIso(settings.timeZone, clock)
            require(date <= todayIso) { "真实流水日期不能晚于今天（$todayIso）" }

            val old = ledgerDao.getTransactionById(cmd.id)
            checkRevision(old?.revision, cmd.expectedRevision)
            if (old?.occurrenceId != null && old.type != cmd.type) {
                throw IllegalStateException("先解除计划关联再修改收支方向")
            }
            if (old?.goalId != null && cmd.type != TransactionType.EXPENSE) {
                throw IllegalStateException("先解除目标关联再修改收支方向")
            }

            val account = ledgerDao.getAccountById(cmd.accountId)
                ?: throw IllegalArgumentException("账户不存在")
            if (account.archivedAt != null) throw IllegalStateException("账户已归档，请先取消归档")
            require(date >= account.openingDate) { "流水日期不得早于账户开户日（${account.openingDate}）" }

            if (old != null && old.accountId != cmd.accountId) {
                val oldAcc = ledgerDao.getAccountById(old.accountId)
                if (oldAcc?.archivedAt != null) throw IllegalStateException("原账户已归档，请先取消归档")
            }
            if (old?.toAccountId != null) {
                val oldTo = ledgerDao.getAccountById(old.toAccountId)
                if (oldTo?.archivedAt != null) throw IllegalStateException("原转入账户已归档，请先取消归档")
            }

            val cleanNote = cmd.note.trim()
            val cleanCounterparty = cmd.counterparty.trim()
            require(cleanNote.length <= 1000) { "备注不能超过 1000 字" }
            require(cleanCounterparty.length <= 120) { "交易对方不能超过 120 字" }

            var budgetExcluded = false
            var aaShares = 0
            var toAccForFx: AccountEntity? = null
            when (cmd.type) {
                TransactionType.TRANSFER -> {
                    val toId = cmd.toAccountId ?: throw IllegalArgumentException("转账须指定转入账户")
                    require(toId != cmd.accountId) { "转出与转入账户不能相同" }
                    val toAcc = ledgerDao.getAccountById(toId) ?: throw IllegalArgumentException("转入账户不存在")
                    if (toAcc.archivedAt != null) throw IllegalStateException("转入账户已归档，请先取消归档")
                    require(date >= toAcc.openingDate) { "转账日期不得早于转入账户开户日（${toAcc.openingDate}）" }
                    require(cmd.categoryId == null && cmd.sourceId == null && cmd.direction == null && cmd.reason == null) {
                        "转账不能包含分类、来源或校正字段"
                    }
                    cmd.transferReceivedMinor?.let { Money.requirePositiveMinor(it) }
                    toAccForFx = toAcc
                }
                TransactionType.ADJUSTMENT -> {
                    requireNotNull(cmd.direction) { "余额校正须指定方向" }
                    val cleanReason = cmd.reason?.trim().orEmpty()
                    require(cleanReason.isNotEmpty() && cleanReason.length <= 500) { "余额校正须填写 1–500 字原因" }
                    require(cmd.toAccountId == null && cmd.categoryId == null && cmd.sourceId == null) {
                        "余额校正不能包含分类、来源或转入账户"
                    }
                }
                TransactionType.INCOME, TransactionType.EXPENSE -> {
                    require(cmd.toAccountId == null && cmd.direction == null && cmd.reason == null) {
                        "普通收支不能包含转账或校正字段"
                    }
                    val catId = cmd.categoryId ?: throw IllegalArgumentException("请选择分类")
                    val category = ledgerDao.getCategoryById(catId) ?: throw IllegalArgumentException("分类不存在")
                    val expectedKind = if (cmd.type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                    require(category.kind == expectedKind) { "分类方向与流水类型不匹配" }
                    if (category.id != old?.categoryId && category.archivedAt != null) {
                        throw IllegalStateException("不能选择已归档分类")
                    }
                    if (cmd.type == TransactionType.INCOME) {
                        if (cmd.sourceId != null) {
                            val src = ledgerDao.getIncomeSourceById(cmd.sourceId) ?: throw IllegalArgumentException("收入来源不存在")
                            if (src.id != old?.sourceId && src.archivedAt != null) {
                                throw IllegalStateException("不能选择已归档收入来源")
                            }
                        }
                    } else {
                        require(cmd.sourceId == null) { "支出流水不能关联收入来源" }
                        budgetExcluded = cmd.budgetExcluded
                        app.yuliang.core.budget.BudgetShare.requireValidAaShares(cmd.aaShares)
                        aaShares = cmd.aaShares
                    }
                }
            }

            val existingFxCompanions = if (old != null && old.flowId.startsWith(FX_TRANSFER_FLOW_PREFIX)) {
                ledgerDao.getTransactionsByFlowId(old.flowId).filter { it.id != old.id }
            } else {
                emptyList()
            }
            val existingCompanion = existingFxCompanions.firstOrNull()

            // 负余额检测（增量对比改动前后，包含伴生汇兑流水可能涉及的账户）
            val affectedIds = listOfNotNull(
                cmd.accountId,
                cmd.toAccountId,
                old?.accountId,
                old?.toAccountId,
                existingCompanion?.accountId,
            ).distinct()
            val beforeBalances = affectedIds.associateWith { id -> ledgerDao.computeAccountBalance(id) ?: 0L }

            val now = clock.millis()
            val occurredAt = cmd.occurredAt ?: old?.occurredAt ?: now
            val fxDeltaMinor = if (cmd.type == TransactionType.TRANSFER) {
                val receivedMinor = cmd.transferReceivedMinor ?: cmd.amountMinor
                cmd.amountMinor - receivedMinor
            } else {
                0L
            }
            val hasFxDelta = cmd.type == TransactionType.TRANSFER && fxDeltaMinor != 0L
            val effectiveTransferAmountMinor = if (hasFxDelta) {
                minOf(cmd.amountMinor, cmd.transferReceivedMinor ?: cmd.amountMinor)
            } else {
                cmd.amountMinor
            }
            val effectiveFlowId = when {
                hasFxDelta -> old?.flowId?.takeIf { it.startsWith(FX_TRANSFER_FLOW_PREFIX) }
                    ?: "$FX_TRANSFER_FLOW_PREFIX${UUID.randomUUID()}"
                old != null && old.flowId.startsWith(FX_TRANSFER_FLOW_PREFIX) -> ""
                else -> old?.flowId ?: ""
            }

            val entity = TransactionEntity(
                id = cmd.id,
                operationId = old?.operationId ?: operationId,
                type = cmd.type,
                date = date,
                occurredAt = occurredAt,
                amountMinor = effectiveTransferAmountMinor,
                accountId = cmd.accountId,
                toAccountId = cmd.toAccountId,
                categoryId = cmd.categoryId,
                sourceId = cmd.sourceId,
                direction = cmd.direction,
                reason = cmd.reason?.trim()?.takeIf { it.isNotEmpty() },
                counterparty = cleanCounterparty,
                note = cleanNote,
                occurrenceId = old?.occurrenceId,
                goalId = old?.goalId,
                budgetExcluded = budgetExcluded,
                aaShares = aaShares,
                refundMark = old?.refundMark ?: RefundMark.NONE,
                refundOfTxId = old?.refundOfTxId,
                refundPending = old?.refundPending ?: false,
                txSource = old?.txSource ?: TxSource.MANUAL,
                externalId = old?.externalId,
                paymentInstrument = old?.paymentInstrument ?: "",
                flowId = effectiveFlowId,
                revision = if (old == null) 0 else old.revision + 1,
                createdAt = old?.createdAt ?: now,
                updatedAt = now,
            )
            ledgerDao.upsertTransaction(entity)

            if (hasFxDelta && toAccForFx != null) {
                val sentMinor = cmd.amountMinor
                val receivedMinor = cmd.transferReceivedMinor ?: sentMinor
                val isLoss = fxDeltaMinor > 0L
                val companionCategoryId = if (isLoss) SYSTEM_EXPENSE_FX_LOSS_ID else SYSTEM_INCOME_FX_GAIN_ID
                if (isLoss) {
                    ensureSystemCategory(SYSTEM_EXPENSE_FX_LOSS_ID, "汇兑损耗", CategoryKind.EXPENSE, 998, now, iconKey = "fx")
                } else {
                    ensureSystemCategory(SYSTEM_INCOME_FX_GAIN_ID, "汇兑收益", CategoryKind.INCOME, 997, now, iconKey = "fx")
                }
                val fxLabel = if (isLoss) "汇兑损耗" else "汇兑收益"
                val fxNote = buildString {
                    append(fxLabel)
                    append("（转出 ")
                    append(Money.formatYuan(sentMinor, withSymbol = true))
                    append(" → 实收 ")
                    append(Money.formatYuan(receivedMinor, withSymbol = true))
                    append("）")
                    if (cleanNote.isNotEmpty()) {
                        append(" · ")
                        append(cleanNote)
                    }
                }.take(1000)

                val companionEntity = TransactionEntity(
                    id = existingCompanion?.id ?: UUID.randomUUID().toString(),
                    operationId = existingCompanion?.operationId ?: UUID.randomUUID().toString(),
                    type = if (isLoss) TransactionType.EXPENSE else TransactionType.INCOME,
                    date = date,
                    occurredAt = occurredAt,
                    amountMinor = kotlin.math.abs(fxDeltaMinor),
                    accountId = if (isLoss) account.id else toAccForFx.id,
                    toAccountId = null,
                    categoryId = companionCategoryId,
                    sourceId = null,
                    direction = null,
                    reason = null,
                    counterparty = "${account.name} → ${toAccForFx.name}".take(120),
                    note = fxNote,
                    budgetExcluded = if (isLoss) cmd.fxLossBudgetExcluded else false,
                    aaShares = 0,
                    txSource = TxSource.MANUAL,
                    flowId = effectiveFlowId,
                    revision = if (existingCompanion == null) 0 else existingCompanion.revision + 1,
                    createdAt = existingCompanion?.createdAt ?: now,
                    updatedAt = now,
                )
                ledgerDao.upsertTransaction(companionEntity)
                for (extra in existingFxCompanions.drop(1)) {
                    ledgerDao.deleteTransactionById(extra.id)
                }
            } else if (existingFxCompanions.isNotEmpty()) {
                for (extra in existingFxCompanions) {
                    ledgerDao.deleteTransactionById(extra.id)
                }
            }

            if (old != null) {
                val oldSpents = PlanningTransactionHelper.undoSpendInTx(planningDao, old.id, now)
                if (oldSpents.isNotEmpty() && entity.type == TransactionType.EXPENSE) {
                    val spent = oldSpents.first()
                    val keptMinor = minOf(entity.amountMinor, -spent.deltaMinor)
                    if (keptMinor > 0L) {
                        planningDao.insertReservationEntry(
                            spent.copy(
                                deltaMinor = -keptMinor,
                                date = entity.date,
                                revision = spent.revision + 1,
                                updatedAt = now,
                            ),
                        )
                    }
                }
            }

            if (!cmd.allowNegative) {
                for (id in affectedIds) {
                    val after = ledgerDao.computeAccountBalance(id) ?: 0L
                    val before = beforeBalances.getValue(id)
                    if (after < 0L && after < before) {
                        throw IllegalStateException("余额不足：如确已发生，请确认负余额后保存")
                    }
                }
            }

            val captureDao = db.captureDao()
            val canLearnMerchantRule = (entity.type == TransactionType.EXPENSE || entity.type == TransactionType.INCOME) &&
                entity.categoryId != null &&
                entity.categoryId != SYSTEM_INCOME_REFUND_ID &&
                entity.categoryId != SYSTEM_EXPENSE_FX_LOSS_ID &&
                entity.categoryId != SYSTEM_INCOME_FX_GAIN_ID &&
                entity.refundMark != RefundMark.REFUND_INCOME &&
                entity.counterparty.isNotBlank()
            if (canLearnMerchantRule) {
                val isCapturedTx = old?.txSource in setOf(
                    TxSource.CAPTURE_NOTIFICATION,
                    TxSource.CAPTURE_A11Y,
                    TxSource.CAPTURE_SMS,
                )
                val classificationChanged = old == null ||
                    entity.categoryId != old.categoryId ||
                    entity.accountId != old.accountId ||
                    entity.counterparty != old.counterparty
                if (classificationChanged || isCapturedTx) {
                    CaptureRepository.learnMerchantRuleInTx(
                        captureDao = captureDao,
                        counterparty = entity.counterparty,
                        txType = entity.type,
                        categoryId = entity.categoryId!!,
                        accountId = entity.accountId,
                        now = now,
                    )
                }
            }

            if (old != null) {
                val linkedPending = captureDao.getPendingByLinkedTxId(entity.id)
                if (linkedPending != null) {
                    var mask = linkedPending.userEditedFieldsMask
                    if (entity.type != old.type) {
                        mask = CaptureFieldLock.lock(mask, CaptureFieldLock.TYPE)
                    }
                    if (entity.amountMinor != old.amountMinor) {
                        mask = CaptureFieldLock.lock(mask, CaptureFieldLock.AMOUNT)
                    }
                    if (entity.counterparty != old.counterparty) {
                        mask = CaptureFieldLock.lock(mask, CaptureFieldLock.COUNTERPARTY)
                    }
                    if (entity.note != old.note) {
                        mask = CaptureFieldLock.lock(mask, CaptureFieldLock.NOTE)
                    }
                    if (entity.categoryId != old.categoryId) {
                        mask = CaptureFieldLock.lock(mask, CaptureFieldLock.CATEGORY)
                    }
                    if (entity.accountId != old.accountId) {
                        mask = CaptureFieldLock.lock(mask, CaptureFieldLock.ACCOUNT)
                    }
                    val updatedCategoryId = if (entity.type == TransactionType.INCOME || entity.type == TransactionType.EXPENSE) {
                        entity.categoryId
                    } else {
                        linkedPending.suggestedCategoryId
                    }
                    val updatedType = if (entity.type == TransactionType.INCOME || entity.type == TransactionType.EXPENSE) {
                        entity.type
                    } else {
                        linkedPending.type
                    }
                    val updatedPending = linkedPending.copy(
                        type = updatedType,
                        amountMinor = entity.amountMinor,
                        counterparty = entity.counterparty,
                        note = entity.note,
                        suggestedCategoryId = updatedCategoryId,
                        suggestedAccountId = entity.accountId,
                        userEditedFieldsMask = mask,
                    )
                    if (updatedPending != linkedPending) {
                        captureDao.updatePending(updatedPending)
                    }
                }
            }

            val batchUpdatedIds = ArrayList<String>()
            val targetCategoryId = entity.categoryId
            if (cmd.applyCategoryToSameName && targetCategoryId != null) {
                val spec = SameNameCategoryMatcher.resolveSpec(
                    type = entity.type,
                    counterparty = entity.counterparty,
                    note = entity.note,
                    targetCategoryId = targetCategoryId,
                    refundMark = entity.refundMark,
                )
                if (spec != null) {
                    val rawCandidates = ledgerDao.getTransactionsForBatchRecategorize(
                        type = entity.type,
                        excludeId = entity.id,
                        targetCategoryId = targetCategoryId,
                    )
                    val validAllIds = SameNameCategoryMatcher.findMatchingIds(
                        spec = spec,
                        targetType = entity.type,
                        targetCategoryId = targetCategoryId,
                        excludeTxId = entity.id,
                        candidates = rawCandidates.map { tx ->
                            SameNameCandidate(
                                id = tx.id,
                                type = tx.type,
                                categoryId = tx.categoryId,
                                counterparty = tx.counterparty,
                                note = tx.note,
                                refundMark = tx.refundMark,
                            )
                        },
                    ).allMatchedIds
                    val validSet = validAllIds.toHashSet()
                    val matchedSet = if (cmd.sameNameBatchTxIds != null) {
                        cmd.sameNameBatchTxIds.filterTo(HashSet()) { it in validSet }
                    } else {
                        validSet
                    }
                    if (matchedSet.isNotEmpty()) {
                        for (other in rawCandidates) {
                            if (other.id !in matchedSet) continue
                            ledgerDao.upsertTransaction(
                                other.copy(
                                    categoryId = targetCategoryId,
                                    revision = other.revision + 1,
                                    updatedAt = now,
                                ),
                            )
                            val otherPending = captureDao.getPendingByLinkedTxId(other.id)
                            if (otherPending != null) {
                                captureDao.updatePending(
                                    otherPending.copy(
                                        suggestedCategoryId = targetCategoryId,
                                        userEditedFieldsMask = CaptureFieldLock.lock(
                                            otherPending.userEditedFieldsMask,
                                            CaptureFieldLock.CATEGORY,
                                        ),
                                    ),
                                )
                            }
                            batchUpdatedIds += other.id
                        }
                    }
                }
            }

            listOf(entity.id) + batchUpdatedIds
        }
    }

    suspend fun reconcileAccount(
        accountId: String,
        actualBalanceMinor: Long,
        expectedBalanceMinor: Long,
        reason: String,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val cleanReason = reason.trim()
        val payloadKey = "rec:$accountId:$actualBalanceMinor:$expectedBalanceMinor:$cleanReason"
        return executeCommand(operationId, expectedEpoch, "reconcileAccount", payloadKey) {
            Money.requireSignedMinor(actualBalanceMinor)
            require(cleanReason.isNotEmpty() && cleanReason.length <= 500) { "请填写校正原因" }
            val account = ledgerDao.getAccountById(accountId) ?: throw IllegalArgumentException("账户不存在")
            if (account.archivedAt != null) throw IllegalStateException("账户已归档，请先取消归档")

            val current = ledgerDao.computeAccountBalance(accountId) ?: account.openingBalanceMinor
            if (current != expectedBalanceMinor) {
                throw IllegalStateException("核对期间余额已变化，请重新核对")
            }
            val delta = actualBalanceMinor - current
            if (delta == 0L) throw IllegalStateException("账面余额一致，无需校正")

            val settings = requireSettings()
            val now = clock.millis()
            val todayIso = LedgerDate.todayIso(settings.timeZone, clock)
            val entity = TransactionEntity(
                id = operationId,
                operationId = operationId,
                type = TransactionType.ADJUSTMENT,
                date = todayIso,
                occurredAt = now,
                amountMinor = kotlin.math.abs(delta),
                accountId = accountId,
                direction = if (delta > 0L) AdjustmentDirection.INCREASE else AdjustmentDirection.DECREASE,
                reason = cleanReason,
                note = "余额核对",
                createdAt = now,
                updatedAt = now,
            )
            ledgerDao.upsertTransaction(entity)
            listOf(entity.id)
        }
    }

    suspend fun deleteTransaction(
        txId: String,
        expectedRevision: Int,
        expectedChangeVersion: Long?,
        allowNegative: Boolean,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val payloadKey = "del:$txId:$expectedRevision:$expectedChangeVersion:$allowNegative"
        return executeCommand(operationId, expectedEpoch, "deleteTransaction", payloadKey) {
            val old = ledgerDao.getTransactionById(txId) ?: throw IllegalArgumentException("流水不存在")
            checkRevision(old.revision, expectedRevision)
            val acc = ledgerDao.getAccountById(old.accountId)
            if (acc?.archivedAt != null) throw IllegalStateException("账户已归档，请先取消归档再删除流水")
            if (old.toAccountId != null) {
                val toAcc = ledgerDao.getAccountById(old.toAccountId)
                if (toAcc?.archivedAt != null) throw IllegalStateException("转入账户已归档，请先取消归档再删除流水")
            }
            val meta = settingsDao.getLocalMeta() ?: throw IllegalStateException("账本未初始化")
            if (expectedChangeVersion != null && expectedChangeVersion != meta.changeVersion) {
                throw IllegalStateException("确认后账本已变化，请重新查看删除影响")
            }

            // 联动查找同 FX_XFER flowId 的伴生流水（如主转账删除时一并清理汇兑损耗/收益）
            val fxCompanions = if (old.type == TransactionType.TRANSFER && old.flowId.startsWith(FX_TRANSFER_FLOW_PREFIX)) {
                ledgerDao.getTransactionsByFlowId(old.flowId).filter { it.id != old.id }
            } else {
                emptyList()
            }
            for (comp in fxCompanions) {
                val compAcc = ledgerDao.getAccountById(comp.accountId)
                if (compAcc?.archivedAt != null) throw IllegalStateException("关联汇兑流水账户已归档，请先取消归档再删除")
            }

            // 预判删除后的负余额风险（仅读取涉及账户）
            val allTargets = listOf(old) + fxCompanions
            val affectedIds = allTargets.flatMap { listOfNotNull(it.accountId, it.toAccountId) }.distinct()
            val beforeBalances = affectedIds.associateWith { id -> ledgerDao.computeAccountBalance(id) ?: 0L }

            val settings = requireSettings()
            val todayIso = LedgerDate.todayIso(settings.timeZone, clock)
            val now = clock.millis()
            // 先统一处理计划撤销（M2-P1-01 / M2-P2-03）并解除 reservation_entries.transaction_id 外键引用
            for (target in allTargets) {
                PlanningTransactionHelper.undoSettlementInTx(
                    ledgerDao = ledgerDao,
                    planningDao = planningDao,
                    tx = target,
                    operationId = operationId,
                    todayIso = todayIso,
                    now = now,
                )
            }

            val deletedIds = ArrayList<String>(allTargets.size)
            val deletedCount = ledgerDao.deleteTransactionById(txId)
            if (deletedCount != 1) throw IllegalStateException("删除流水失败")
            deletedIds += txId
            for (comp in fxCompanions) {
                if (ledgerDao.deleteTransactionById(comp.id) == 1) {
                    deletedIds += comp.id
                }
            }

            if (!allowNegative) {
                for (id in affectedIds) {
                    val after = ledgerDao.computeAccountBalance(id) ?: 0L
                    val before = beforeBalances.getValue(id)
                    if (after < 0L && after < before) {
                        throw IllegalStateException("删除将造成或加重负余额，请确认后重试")
                    }
                }
            }
            deletedIds
        }
    }

    /** 预览删除一笔流水对相关账户的余额影响（只读） */
    suspend fun previewDeletionImpact(txId: String) = db.withTransaction {
        val old = ledgerDao.getTransactionById(txId) ?: throw IllegalArgumentException("流水不存在")
        val fxCompanions = if (old.type == TransactionType.TRANSFER && old.flowId.startsWith(FX_TRANSFER_FLOW_PREFIX)) {
            ledgerDao.getTransactionsByFlowId(old.flowId).filter { it.id != old.id }
        } else {
            emptyList()
        }
        val allTargets = listOf(old) + fxCompanions
        val relatedAccounts = allTargets.flatMap { listOfNotNull(it.accountId, it.toAccountId) }.distinct().map { id ->
            val a = ledgerDao.getAccountById(id) ?: throw IllegalArgumentException("账户不存在")
            val currentBalance = ledgerDao.computeAccountBalance(id) ?: a.openingBalanceMinor
            AccountSnapshot(
                id = a.id,
                name = a.name,
                type = a.type,
                openingDate = a.openingDate,
                openingBalanceMinor = currentBalance, // 用当前总余额作为基线计算单笔反演
                archivedAt = a.archivedAt,
            )
        }
        // 构造一个反向的空账本切片：把 currentBalance 当作全量，通过移除该组流水前后差额还原 before/after
        val txSnaps = allTargets.map { target ->
            TransactionSnapshot(
                id = target.id,
                type = target.type,
                date = target.date,
                amountMinor = target.amountMinor,
                accountId = target.accountId,
                toAccountId = target.toAccountId,
                direction = target.direction,
            )
        }
        val afterMap = BalanceCalculator.computeAccountBalances(
            relatedAccounts,
            emptyList(),
        )
        // 计算移除流水对账户的逆向增量
        val delta = BalanceCalculator.computeAccountBalances(
            relatedAccounts.map { it.copy(openingBalanceMinor = 0L) },
            txSnaps,
        )
        relatedAccounts.map { a ->
            val before = afterMap.getValue(a.id)
            val after = Money.safeAdd(before, -delta.getValue(a.id))
            app.yuliang.core.ledger.AccountBalanceDelta(
                accountId = a.id,
                accountName = a.name,
                beforeMinor = before,
                afterMinor = after,
            )
        }
    }

    suspend fun executeCommand(
        operationId: String,
        expectedEpoch: String,
        commandType: String,
        payloadKey: String,
        work: suspend () -> List<String>,
    ): List<String> = db.withTransaction {
        val meta = settingsDao.getLocalMeta() ?: throw IllegalStateException("账本尚未初始化")
        if (meta.epoch != expectedEpoch) {
            throw IllegalStateException("账本已恢复或重置，请刷新页面并重建草稿")
        }
        val existing = settingsDao.getReceipt(operationId)
        if (existing != null) {
            if (existing.commandType != commandType || existing.payloadKey != payloadKey) {
                throw IllegalStateException("同一操作ID的参数不能变化")
            }
            return@withTransaction json.decodeFromString<List<String>>(existing.resultRefsJson)
        }

        val refs = work()
        settingsDao.insertReceipt(
            CommandReceiptEntity(
                operationId = operationId,
                commandType = commandType,
                payloadKey = payloadKey,
                resultRefsJson = json.encodeToString(refs),
                committedAt = clock.millis(),
            ),
        )
        settingsDao.upsertLocalMeta(meta.copy(changeVersion = meta.changeVersion + 1L))
        refs
    }

    private suspend fun requireSettings(): LedgerSettingsEntity =
        settingsDao.getSettings() ?: throw IllegalStateException("账本设置尚未初始化")

    private fun checkRevision(actual: Int?, expected: Int?) {
        if (actual != expected) {
            throw IllegalStateException("记录已变化，请重新加载后编辑")
        }
    }
}

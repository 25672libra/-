package app.yuliang.android.data.repository

import androidx.room.withTransaction
import app.yuliang.android.data.db.YuliangDatabase
import app.yuliang.android.data.db.dao.ReservationBalanceRow
import app.yuliang.android.data.db.entity.BudgetEntity
import app.yuliang.android.data.db.entity.GoalEntity
import app.yuliang.android.data.db.entity.OccurrenceEntity
import app.yuliang.android.data.db.entity.PlanEntity
import app.yuliang.android.data.db.entity.ReservationEntity
import app.yuliang.android.data.db.entity.ReservationEntryEntity
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.core.calendar.AccountingPeriod
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.model.AccountSnapshot
import app.yuliang.core.model.BudgetPeriod
import app.yuliang.core.model.BudgetScope
import app.yuliang.core.model.CategorySnapshot
import app.yuliang.core.model.GoalStatus
import app.yuliang.core.model.IncomeSourceSnapshot
import app.yuliang.core.model.OccurrenceDisposition
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.PlanSchedule
import app.yuliang.core.model.ReservationEntryReason
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import app.yuliang.core.model.TxSource
import app.yuliang.core.money.Money
import app.yuliang.core.planning.BudgetSnapshot
import app.yuliang.core.planning.GoalSnapshot
import app.yuliang.core.planning.LedgerPlanningSnapshot
import app.yuliang.core.planning.OccurrenceOverrideFields
import app.yuliang.core.planning.OccurrenceSnapshot
import app.yuliang.core.planning.PlanSnapshot
import app.yuliang.core.planning.PlanTermsChange
import app.yuliang.core.planning.PlanningEngine
import app.yuliang.core.planning.ReservationEntrySnapshot
import app.yuliang.core.planning.ReservationSnapshot
import kotlinx.coroutines.flow.Flow
import java.time.Clock
import java.util.UUID

sealed interface PatchField<out T> {
    data object Unchanged : PatchField<Nothing>
    data class Set<T>(val value: T) : PatchField<T>
}

/**
 * 计划生命周期、预算规则、目标与专款预留事务仓库。
 * 所有写命令均委托 LedgerRepository.executeCommand 在单 Room @Transaction 内增量执行，
 * 遵循 CommandReceipt 幂等、revision 乐观锁及 local_meta.change_version 递增契约。
 */
class PlanningRepository(
    private val db: YuliangDatabase,
    private val ledgerRepository: LedgerRepository,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val settingsDao = db.settingsDao()
    private val ledgerDao = db.ledgerDao()
    private val planningDao = db.planningDao()

    // ---------- Reactive Streams ----------

    fun observePlans(): Flow<List<PlanEntity>> = planningDao.observePlans()
    fun observeOccurrences(): Flow<List<OccurrenceEntity>> = planningDao.observeOccurrences()
    fun observePendingOccurrences(): Flow<List<OccurrenceEntity>> = planningDao.observePendingOccurrences()
    fun observeBudgets(): Flow<List<BudgetEntity>> = planningDao.observeBudgets()
    fun observeGoals(): Flow<List<GoalEntity>> = planningDao.observeGoals()
    fun observeReservations(): Flow<List<ReservationEntity>> = planningDao.observeReservations()
    fun observeReservationEntries(): Flow<List<ReservationEntryEntity>> = planningDao.observeReservationEntries()
    fun observeReservationBalances(): Flow<List<ReservationBalanceRow>> = planningDao.observeReservationBalances()

    // ---------- Read-Only Snapshot Builder ----------

    suspend fun loadPlanningSnapshot(): LedgerPlanningSnapshot = db.withTransaction {
        val settings = settingsDao.getSettings()
            ?: throw IllegalStateException("账本尚未初始化")
        val accounts = ledgerDao.getAllAccounts().map { a ->
            AccountSnapshot(a.id, a.name, a.type, a.openingDate, a.openingBalanceMinor, a.archivedAt)
        }
        val categories = ledgerDao.getAllCategories().map { c ->
            CategorySnapshot(c.id, c.name, c.kind, c.archivedAt)
        }
        val sources = ledgerDao.getAllIncomeSources().map { s ->
            IncomeSourceSnapshot(s.id, s.name, s.archivedAt)
        }
        val transactions = ledgerDao.getAllTransactions().map { t ->
            TransactionSnapshot(
                id = t.id,
                type = t.type,
                date = t.date,
                amountMinor = t.amountMinor,
                accountId = t.accountId,
                toAccountId = t.toAccountId,
                categoryId = t.categoryId,
                sourceId = t.sourceId,
                direction = t.direction,
                refundMark = t.refundMark,
                refundOfTxId = t.refundOfTxId,
                budgetExcluded = t.budgetExcluded,
                aaShares = t.aaShares,
                occurrenceId = t.occurrenceId,
                goalId = t.goalId,
            )
        }
        val plans = planningDao.getAllPlans().map { with(PlanningTransactionHelper) { it.toSnapshot() } }
        val occurrences = planningDao.getAllOccurrences().map { with(PlanningTransactionHelper) { it.toSnapshot() } }
        val budgets = planningDao.getAllBudgets().map { b ->
            BudgetSnapshot(
                id = b.id,
                period = b.period,
                scope = b.scope,
                categoryId = b.categoryId,
                amountMinor = b.amountMinor,
                ratioBps = b.ratioBps,
                effectiveFrom = b.effectiveFrom,
                effectiveTo = b.effectiveTo,
            )
        }
        val goals = planningDao.getAllGoals().map { g ->
            GoalSnapshot(g.id, g.name, g.targetAmountMinor, g.deadline, g.status)
        }
        val reservations = planningDao.getAllReservations().map { r ->
            ReservationSnapshot(r.id, r.name, r.targetType, r.targetId, r.archivedAt)
        }
        val entries = planningDao.getAllReservationEntries().map { e ->
            ReservationEntrySnapshot(
                id = e.id,
                operationId = e.operationId,
                reservationId = e.reservationId,
                date = e.date,
                deltaMinor = e.deltaMinor,
                reason = e.reason,
                transactionId = e.transactionId,
            )
        }
        LedgerPlanningSnapshot(
            timeZone = settings.timeZone,
            accountingCycleStartDay = settings.accountingCycleStartDay,
            accounts = accounts,
            categories = categories,
            sources = sources,
            transactions = transactions,
            plans = plans,
            occurrences = occurrences,
            budgets = budgets,
            goals = goals,
            reservations = reservations,
            reservationEntries = entries,
        )
    }

    // ---------- Plan Lifecycle ----------

    data class CreatePlanCommand(
        val id: String,
        val name: String,
        val kind: PlanKind,
        val amountMinor: Long,
        val categoryId: String,
        val sourceId: String? = null,
        val accountId: String? = null,
        val schedule: PlanSchedule,
        val intervalMonths: Int = 1,
        val anchorDate: String,
    )

    suspend fun createPlan(
        cmd: CreatePlanCommand,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val trimmedName = cmd.name.trim()
        val payloadKey = listOf(
            "cplan", cmd.id, trimmedName, cmd.kind, cmd.amountMinor,
            cmd.categoryId, cmd.sourceId, cmd.accountId, cmd.schedule,
            cmd.intervalMonths, cmd.anchorDate,
        ).joinToString("|")

        return ledgerRepository.executeCommand(operationId, expectedEpoch, "createPlan", payloadKey) {
            val todayIso = currentTodayIso()
            val now = clock.millis()
            val entity = insertPlanInTx(cmd, successorOfPlanId = null, now = now)
            val planSnap = with(PlanningTransactionHelper) { entity.toSnapshot() }
            val horizon = PlanningEngine.syncHorizon(todayIso)
            val batch = PlanningEngine.planMaterializeBatch(
                plans = listOf(planSnap),
                existingSequencesByPlan = emptyMap(),
                throughDate = horizon,
                sharedLimit = PlanningEngine.MAX_GENERATE_BATCH,
            )
            if (batch.specs.isNotEmpty()) {
                planningDao.upsertOccurrences(batch.specs.map { it.toEntity(now) })
            }
            listOf(entity.id)
        }
    }

    suspend fun renamePlan(
        planId: String,
        expectedRevision: Int,
        newName: String,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val trimmed = newName.trim()
        val payloadKey = "rplan:$planId:$expectedRevision:$trimmed"
        return ledgerRepository.executeCommand(operationId, expectedEpoch, "renamePlan", payloadKey) {
            require(trimmed.isNotEmpty() && trimmed.length <= 100) { "计划名称须为 1–100 个字符" }
            val old = planningDao.getPlanById(planId) ?: throw IllegalArgumentException("计划不存在")
            checkRevision(old.revision, expectedRevision)
            val now = clock.millis()
            planningDao.upsertPlan(old.copy(name = trimmed, revision = old.revision + 1, updatedAt = now))
            listOf(planId)
        }
    }

    suspend fun generateOccurrences(
        throughDate: String,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val payloadKey = "gen:$throughDate"
        return ledgerRepository.executeCommand(operationId, expectedEpoch, "generate", payloadKey) {
            val todayIso = currentTodayIso()
            LedgerDate.parse(throughDate)
            val horizon = PlanningEngine.syncHorizon(todayIso)
            if (throughDate < todayIso || throughDate > horizon) {
                throw IllegalArgumentException("补齐范围只到未来三个月")
            }
            val plans = planningDao.getAllPlans().map { with(PlanningTransactionHelper) { it.toSnapshot() } }
            val seqsByPlan = planningDao.getAllPlanSequences()
                .groupBy({ it.planId }, { it.sequence })
                .mapValues { (_, list) -> list.toSet() }
            val batch = PlanningEngine.planMaterializeBatch(
                plans = plans,
                existingSequencesByPlan = seqsByPlan,
                throughDate = throughDate,
                sharedLimit = PlanningEngine.MAX_GENERATE_BATCH,
            )
            val now = clock.millis()
            if (batch.specs.isNotEmpty()) {
                planningDao.upsertOccurrences(batch.specs.map { it.toEntity(now) })
            }
            listOf(if (batch.complete) "complete" else "more")
        }
    }

    /**
     * 只读探测并在存在缺漏时分批（每批 512 共享额度）补齐至未来 3 个月。
     * 返回 true 表示触发了至少一次补齐写入，false 表示账本已完整未发生写入。
     */
    suspend fun syncOccurrences(expectedEpoch: String): Boolean {
        var didWrite = false
        for (attempt in 0 until 250) {
            val probe = db.withTransaction {
                val settings = settingsDao.getSettings()
                    ?: throw IllegalStateException("账本尚未初始化")
                val todayIso = LedgerDate.todayIso(settings.timeZone, clock)
                val through = PlanningEngine.syncHorizon(todayIso)
                val plans = planningDao.getAllPlans().map { with(PlanningTransactionHelper) { it.toSnapshot() } }
                val seqsByPlan = planningDao.getAllPlanSequences()
                    .groupBy({ it.planId }, { it.sequence })
                    .mapValues { (_, list) -> list.toSet() }
                val needed = PlanningEngine.needsMaterialization(plans, seqsByPlan, through)
                through to needed
            }
            if (!probe.second) {
                return didWrite
            }
            val res = generateOccurrences(probe.first, expectedEpoch, UUID.randomUUID().toString())
            didWrite = true
            if (res.firstOrNull() == "complete") {
                return true
            }
        }
        throw IllegalStateException("历史实例较多，请再次补齐")
    }

    suspend fun changePlanTerms(
        planId: String,
        expectedRevision: Int,
        change: PlanTermsChange,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val payloadKey = listOf(
            "cterm", planId, expectedRevision, change.effectiveFrom,
            change.amountMinor, change.categoryId, change.sourceId, change.accountId,
        ).joinToString("|")

        return ledgerRepository.executeCommand(operationId, expectedEpoch, "changeTerms", payloadKey) {
            val todayIso = currentTodayIso()
            val plan = planningDao.getPlanById(planId) ?: throw IllegalArgumentException("计划不存在")
            checkRevision(plan.revision, expectedRevision)
            if (!plan.active || change.effectiveFrom < todayIso) {
                throw IllegalStateException("只能修改活动计划今天及未来条款")
            }
            Money.requirePositiveMinor(change.amountMinor)
            LedgerDate.parse(change.effectiveFrom)
            PlanningTransactionHelper.assertAvailableTerms(
                ledgerDao = ledgerDao,
                kind = plan.kind,
                categoryId = change.categoryId,
                sourceId = change.sourceId,
                accountId = change.accountId,
            )

            val updatedChanges = PlanningTransactionHelper.decodePlanChanges(plan.changesJson)
                .filterNot { it.effectiveFrom == change.effectiveFrom }
                .plus(change)
                .sortedBy { it.effectiveFrom }

            val now = clock.millis()
            val updatedPlan = plan.copy(
                changesJson = PlanningTransactionHelper.encodePlanChanges(updatedChanges),
                revision = plan.revision + 1,
                updatedAt = now,
            )
            planningDao.upsertPlan(updatedPlan)
            val planSnap = with(PlanningTransactionHelper) { updatedPlan.toSnapshot() }

            val pendingFuture = planningDao.getPendingOccurrencesByPlanId(planId)
                .filter { it.scheduledDate >= change.effectiveFrom }
            for (occ in pendingFuture) {
                val occSnap = with(PlanningTransactionHelper) { occ.toSnapshot() }
                val refreshed = PlanningEngine.applyTermsChangeToOccurrence(planSnap, occSnap)
                planningDao.upsertOccurrence(
                    occ.copy(
                        expectedAmountMinor = refreshed.expectedAmountMinor,
                        accountId = refreshed.accountId,
                        categoryId = refreshed.categoryId,
                        sourceId = refreshed.sourceId,
                        revision = occ.revision + 1,
                        updatedAt = now,
                    ),
                )
            }
            listOf(planId)
        }
    }

    suspend fun stopPlan(
        planId: String,
        expectedRevision: Int,
        effectiveFrom: String,
        keepIds: List<String>,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val payloadKey = "stop:$planId:$expectedRevision:$effectiveFrom:${keepIds.joinToString(",")}"
        return ledgerRepository.executeCommand(operationId, expectedEpoch, "stopPlan", payloadKey) {
            val todayIso = currentTodayIso()
            val plan = planningDao.getPlanById(planId) ?: throw IllegalArgumentException("计划不存在")
            checkRevision(plan.revision, expectedRevision)
            if (!plan.active) throw IllegalStateException("计划已停止")
            stopPlanInTx(plan, effectiveFrom, keepIds, todayIso, operationId, clock.millis())
            listOf(planId)
        }
    }

    suspend fun createSuccessorPlan(
        oldPlanId: String,
        expectedRevision: Int,
        effectiveFrom: String,
        successor: CreatePlanCommand,
        keepIds: List<String>,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val trimmedSuccName = successor.name.trim()
        val payloadKey = listOf(
            "succ", oldPlanId, expectedRevision, effectiveFrom, keepIds.joinToString(","),
            successor.id, trimmedSuccName, successor.kind, successor.amountMinor,
            successor.categoryId, successor.sourceId, successor.accountId,
            successor.schedule, successor.intervalMonths, successor.anchorDate,
        ).joinToString("|")

        return ledgerRepository.executeCommand(operationId, expectedEpoch, "successor", payloadKey) {
            val todayIso = currentTodayIso()
            val now = clock.millis()
            val oldPlan = planningDao.getPlanById(oldPlanId) ?: throw IllegalArgumentException("计划不存在")
            checkRevision(oldPlan.revision, expectedRevision)
            if (!oldPlan.active || oldPlan.kind != successor.kind) {
                throw IllegalStateException("后继必须继承活动计划的收支方向")
            }

            val generatedByStop = stopPlanInTx(oldPlan, effectiveFrom, keepIds, todayIso, operationId, now)

            val allOldOccs = planningDao.getOccurrencesByPlanId(oldPlanId)
                .map { with(PlanningTransactionHelper) { it.toSnapshot() } }
            val settledIds = ledgerDao.getSettledOccurrenceIdsByPlanId(oldPlanId).toSet()
            val protectedMax = PlanningEngine.findSuccessorProtectedMaxDate(
                planOccurrences = allOldOccs,
                settledOccurrenceIds = settledIds,
                keepIds = keepIds.toSet(),
                effectiveFrom = effectiveFrom,
            )
            LedgerDate.parse(successor.anchorDate)
            PlanningEngine.validateSuccessorAnchorDate(successor.anchorDate, effectiveFrom, protectedMax)

            val nextPlan = insertPlanInTx(successor, successorOfPlanId = oldPlanId, now = now)
            val nextSnap = with(PlanningTransactionHelper) { nextPlan.toSnapshot() }
            val remainingQuota = (PlanningEngine.MAX_GENERATE_BATCH - generatedByStop).coerceAtLeast(0)
            val batch = PlanningEngine.planMaterializeBatch(
                plans = listOf(nextSnap),
                existingSequencesByPlan = emptyMap(),
                throughDate = PlanningEngine.syncHorizon(todayIso),
                sharedLimit = remainingQuota,
            )
            if (batch.specs.isNotEmpty()) {
                planningDao.upsertOccurrences(batch.specs.map { it.toEntity(now) })
            }
            listOf(oldPlanId, nextPlan.id)
        }
    }

    // ---------- Occurrence Commands ----------

    data class EditOccurrencePatch(
        val dueDate: PatchField<String> = PatchField.Unchanged,
        val expectedAmountMinor: PatchField<Long> = PatchField.Unchanged,
        val accountId: PatchField<String?> = PatchField.Unchanged,
    )

    suspend fun editOccurrence(
        occurrenceId: String,
        expectedRevision: Int,
        patch: EditOccurrencePatch,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val payloadKey = "editOcc:$occurrenceId:$expectedRevision:${patch.dueDate}:${patch.expectedAmountMinor}:${patch.accountId}"
        return ledgerRepository.executeCommand(operationId, expectedEpoch, "editOccurrence", payloadKey) {
            val occ = planningDao.getOccurrenceById(occurrenceId) ?: throw IllegalArgumentException("计划实例不存在")
            checkRevision(occ.revision, expectedRevision)
            val isPending = occ.disposition == OccurrenceDisposition.OPEN &&
                ledgerDao.getTransactionByOccurrenceId(occ.id) == null
            if (!isPending) throw IllegalStateException("只能修改待确认实例")

            val overrides = PlanningTransactionHelper.decodeStringList(occ.overrideFieldsJson).toMutableSet()
            var nextDueDate = occ.dueDate
            var nextAmount = occ.expectedAmountMinor
            var nextAccountId = occ.accountId

            if (patch.dueDate is PatchField.Set) {
                nextDueDate = LedgerDate.format(LedgerDate.parse(patch.dueDate.value))
                overrides.add(OccurrenceOverrideFields.DUE_DATE)
            }
            if (patch.expectedAmountMinor is PatchField.Set) {
                Money.requirePositiveMinor(patch.expectedAmountMinor.value)
                nextAmount = patch.expectedAmountMinor.value
                overrides.add(OccurrenceOverrideFields.EXPECTED_AMOUNT_MINOR)
            }
            if (patch.accountId is PatchField.Set) {
                val targetAcc = patch.accountId.value
                if (targetAcc != null) {
                    PlanningTransactionHelper.assertAvailableAccount(ledgerDao, targetAcc)
                }
                nextAccountId = targetAcc
                overrides.add(OccurrenceOverrideFields.ACCOUNT_ID)
            }

            val now = clock.millis()
            planningDao.upsertOccurrence(
                occ.copy(
                    dueDate = nextDueDate,
                    expectedAmountMinor = nextAmount,
                    accountId = nextAccountId,
                    overrideFieldsJson = PlanningTransactionHelper.encodeStringList(overrides.toList()),
                    revision = occ.revision + 1,
                    updatedAt = now,
                ),
            )
            listOf(occurrenceId)
        }
    }

    suspend fun setOccurrenceDisposition(
        occurrenceId: String,
        expectedRevision: Int,
        disposition: OccurrenceDisposition,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val payloadKey = "disp:$occurrenceId:$expectedRevision:$disposition"
        return ledgerRepository.executeCommand(operationId, expectedEpoch, "disposition", payloadKey) {
            val occ = planningDao.getOccurrenceById(occurrenceId) ?: throw IllegalArgumentException("计划实例不存在")
            checkRevision(occ.revision, expectedRevision)
            if (ledgerDao.getTransactionByOccurrenceId(occurrenceId) != null) {
                throw IllegalStateException("先撤销结清")
            }
            val todayIso = currentTodayIso()
            val now = clock.millis()
            if (disposition == OccurrenceDisposition.OPEN) {
                PlanningTransactionHelper.assertAvailableTerms(
                    ledgerDao = ledgerDao,
                    kind = occ.kind,
                    categoryId = occ.categoryId,
                    sourceId = occ.sourceId,
                    accountId = occ.accountId,
                )
                val plan = planningDao.getPlanById(occ.planId) ?: throw IllegalStateException("所属计划不存在")
                val planSnap = with(PlanningTransactionHelper) { plan.toSnapshot() }
                val occSnap = with(PlanningTransactionHelper) { occ.toSnapshot() }
                if (PlanningEngine.isOutsideStoppedRange(planSnap, occSnap) && occ.id !in planSnap.retainedIds) {
                    throw IllegalStateException("停止范围外实例不能重新开启，请建立新计划")
                }
            } else {
                releaseOccurrenceReservationInTx(occurrenceId, operationId, todayIso, now)
            }
            planningDao.upsertOccurrence(
                occ.copy(
                    disposition = disposition,
                    revision = occ.revision + 1,
                    updatedAt = now,
                ),
            )
            listOf(occurrenceId)
        }
    }

    data class SettleOccurrenceCommand(
        val occurrenceId: String,
        val expectedRevision: Int,
        val accountId: String,
        val amountMinor: Long,
        val date: String,
        val existingTxId: String? = null,
        val existingTxRevision: Int? = null,
        val reserveMinor: Long? = null,
        val allowNegative: Boolean = false,
    )

    suspend fun settleOccurrence(
        cmd: SettleOccurrenceCommand,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val payloadKey = listOf(
            "settle", cmd.occurrenceId, cmd.expectedRevision, cmd.accountId, cmd.amountMinor,
            cmd.date, cmd.existingTxId, cmd.existingTxRevision, cmd.reserveMinor, cmd.allowNegative,
        ).joinToString("|")

        return ledgerRepository.executeCommand(operationId, expectedEpoch, "settle", payloadKey) {
            val occ = planningDao.getOccurrenceById(cmd.occurrenceId) ?: throw IllegalArgumentException("计划实例不存在")
            checkRevision(occ.revision, cmd.expectedRevision)
            val isPending = occ.disposition == OccurrenceDisposition.OPEN &&
                ledgerDao.getTransactionByOccurrenceId(occ.id) == null
            if (!isPending) {
                throw IllegalStateException("该期已结清或非待确认")
            }

            PlanningTransactionHelper.assertAvailableTerms(
                ledgerDao = ledgerDao,
                kind = occ.kind,
                categoryId = occ.categoryId,
                sourceId = occ.sourceId,
                accountId = occ.accountId,
            )
            PlanningTransactionHelper.assertAvailableAccount(ledgerDao, cmd.accountId)

            val todayIso = currentTodayIso()
            val payDate = LedgerDate.format(LedgerDate.parse(cmd.date))
            require(payDate <= todayIso) { "结清日期不能晚于今天（$todayIso）" }
            Money.requirePositiveMinor(cmd.amountMinor)

            val expectedTxType = if (occ.kind == PlanKind.INCOME) TransactionType.INCOME else TransactionType.EXPENSE
            val now = clock.millis()
            val tx: TransactionEntity

            if (cmd.existingTxId != null) {
                val oldTx = ledgerDao.getTransactionById(cmd.existingTxId)
                    ?: throw IllegalArgumentException("关联流水不存在")
                checkRevision(oldTx.revision, cmd.existingTxRevision)
                if (oldTx.type != expectedTxType || oldTx.goalId != null || oldTx.occurrenceId != null) {
                    throw IllegalStateException("已有流水方向不符或已有用途")
                }
                PlanningTransactionHelper.assertAvailableAccount(ledgerDao, oldTx.accountId)
                // P17：解除已有流水原有专款占用（例如自由专款或目标专款消费）
                PlanningTransactionHelper.undoSpendInTx(planningDao, oldTx.id, now)
                tx = oldTx.copy(
                    occurrenceId = occ.id,
                    revision = oldTx.revision + 1,
                    updatedAt = now,
                )
                ledgerDao.upsertTransaction(tx)
            } else {
                val payAcc = ledgerDao.getAccountById(cmd.accountId)
                    ?: throw IllegalArgumentException("付款账户不存在")
                require(payDate >= payAcc.openingDate) { "结清日期不得早于账户开户日（${payAcc.openingDate}）" }
                tx = TransactionEntity(
                    id = UUID.randomUUID().toString(),
                    operationId = operationId,
                    type = expectedTxType,
                    date = payDate,
                    occurredAt = now,
                    amountMinor = cmd.amountMinor,
                    accountId = cmd.accountId,
                    categoryId = occ.categoryId,
                    sourceId = occ.sourceId,
                    note = occ.nameSnapshot,
                    occurrenceId = occ.id,
                    txSource = TxSource.MANUAL,
                    revision = 0,
                    createdAt = now,
                    updatedAt = now,
                )
                ledgerDao.upsertTransaction(tx)
            }

            planningDao.upsertOccurrence(
                occ.copy(
                    revision = occ.revision + 1,
                    updatedAt = now,
                ),
            )

            val billRes = planningDao.getReservationByTarget(ReservationTargetType.OCCURRENCE, occ.id)
            if (expectedTxType == TransactionType.EXPENSE && billRes != null) {
                val resBalance = planningDao.getReservationBalance(billRes.id)
                val used = cmd.reserveMinor ?: minOf(tx.amountMinor, resBalance)
                if (used < 0L || used > tx.amountMinor || used > resBalance) {
                    throw IllegalArgumentException("预留消费金额无效")
                }
                if (used > 0L) {
                    planningDao.insertReservationEntry(
                        ReservationEntryEntity(
                            id = UUID.randomUUID().toString(),
                            operationId = operationId,
                            reservationId = billRes.id,
                            date = todayIso,
                            deltaMinor = -used,
                            reason = ReservationEntryReason.SPEND,
                            transactionId = tx.id,
                            revision = 0,
                            createdAt = now,
                            updatedAt = now,
                        ),
                    )
                    planningDao.upsertReservation(
                        billRes.copy(
                            revision = billRes.revision + 1,
                            updatedAt = now,
                        ),
                    )
                }
            } else if (cmd.reserveMinor != null && cmd.reserveMinor > 0L) {
                throw IllegalStateException("没有对应预留")
            }

            if (cmd.existingTxId == null && !cmd.allowNegative) {
                val afterBalance = ledgerDao.computeAccountBalance(cmd.accountId) ?: 0L
                if (afterBalance < 0L) {
                    throw IllegalStateException("余额不足，请确认真实付款")
                }
            }

            listOf(tx.id, occ.id)
        }
    }

    /** 仅解除流水与计划实例/目标的关联，保留实际流水，完整遵循 M2-P1-01 与 M2-P2-03 */
    suspend fun detachTransaction(
        transactionId: String,
        expectedRevision: Int,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val payloadKey = "detach:$transactionId:$expectedRevision"
        return ledgerRepository.executeCommand(operationId, expectedEpoch, "detach", payloadKey) {
            val tx = ledgerDao.getTransactionById(transactionId) ?: throw IllegalArgumentException("流水不存在")
            checkRevision(tx.revision, expectedRevision)
            if (tx.occurrenceId == null && tx.goalId == null) {
                throw IllegalStateException("没有关联")
            }
            PlanningTransactionHelper.assertAvailableAccount(ledgerDao, tx.accountId)
            if (tx.toAccountId != null) {
                PlanningTransactionHelper.assertAvailableAccount(ledgerDao, tx.toAccountId)
            }

            val todayIso = currentTodayIso()
            val now = clock.millis()
            PlanningTransactionHelper.undoSettlementInTx(
                ledgerDao = ledgerDao,
                planningDao = planningDao,
                tx = tx,
                operationId = operationId,
                todayIso = todayIso,
                now = now,
            )

            ledgerDao.upsertTransaction(
                tx.copy(
                    occurrenceId = null,
                    goalId = null,
                    revision = tx.revision + 1,
                    updatedAt = now,
                ),
            )
            listOf(tx.id)
        }
    }

    // ---------- Budget / Goal / Reservation Commands ----------

    data class SaveBudgetCommand(
        val id: String,
        val period: BudgetPeriod,
        val scope: BudgetScope,
        val categoryId: String? = null,
        val amountMinor: Long,
        val ratioBps: Int? = null,
        val effectiveFrom: String,
        val effectiveTo: String? = null,
    )

    suspend fun saveBudget(
        cmd: SaveBudgetCommand,
        expectedRevision: Int? = null,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val payloadKey = listOf(
            "bud", cmd.id, cmd.period, cmd.scope, cmd.categoryId, cmd.amountMinor,
            cmd.ratioBps, cmd.effectiveFrom, cmd.effectiveTo, expectedRevision,
        ).joinToString("|")

        return ledgerRepository.executeCommand(operationId, expectedEpoch, "saveBudget", payloadKey) {
            val settings = settingsDao.getSettings() ?: throw IllegalStateException("账本尚未初始化")
            val todayIso = LedgerDate.todayIso(settings.timeZone, clock)
            val now = clock.millis()
            val categoriesById = ledgerDao.getAllCategories().associate {
                it.id to CategorySnapshot(it.id, it.name, it.kind, it.archivedAt)
            }
            val old = planningDao.getBudgetById(cmd.id)
            if (old != null) {
                checkRevision(old.revision, expectedRevision)
                if (cmd.period != old.period || cmd.scope != old.scope || cmd.categoryId != old.categoryId) {
                    throw IllegalStateException("预算维度不能直接改动")
                }
                val currentWinStart = if (old.period == BudgetPeriod.MONTHLY) {
                    if (settings.accountingCycleStartDay == 1) {
                        LedgerDate.monthWindow(todayIso).first
                    } else {
                        AccountingPeriod.forDate(LedgerDate.parse(todayIso), settings.accountingCycleStartDay).startIso
                    }
                } else {
                    todayIso
                }
                if (cmd.effectiveFrom < currentWinStart) {
                    throw IllegalStateException("预算变更不能重写过去窗口")
                }
                if (cmd.effectiveFrom < old.effectiveFrom) {
                    throw IllegalStateException("不能重写过去预算")
                }

                val sameDim = planningDao.getBudgetsByDimension(cmd.period, cmd.scope, cmd.categoryId)
                    .map { b ->
                        BudgetSnapshot(b.id, b.period, b.scope, b.categoryId, b.amountMinor, b.ratioBps, b.effectiveFrom, b.effectiveTo)
                    }

                if (cmd.effectiveFrom > old.effectiveFrom) {
                    val closeDate = LedgerDate.addDays(cmd.effectiveFrom, -1L)
                    val oldEnd = if (old.effectiveTo != null && old.effectiveTo < closeDate) old.effectiveTo else closeDate
                    val updatedOld = old.copy(effectiveTo = oldEnd, revision = old.revision + 1, updatedAt = now)
                    val newId = UUID.randomUUID().toString()
                    val candidateSnap = BudgetSnapshot(
                        id = newId,
                        period = cmd.period,
                        scope = cmd.scope,
                        categoryId = cmd.categoryId,
                        amountMinor = cmd.amountMinor,
                        ratioBps = cmd.ratioBps,
                        effectiveFrom = cmd.effectiveFrom,
                        effectiveTo = cmd.effectiveTo,
                    )
                    val adjustedList = sameDim.map {
                        if (it.id == updatedOld.id) it.copy(effectiveTo = oldEnd) else it
                    }
                    PlanningEngine.validateBudgetRule(
                        candidate = candidateSnap,
                        existingSameDimension = adjustedList,
                        categoriesById = categoriesById,
                        accountingCycleStartDay = settings.accountingCycleStartDay,
                    )
                    planningDao.upsertBudget(updatedOld)
                    planningDao.upsertBudget(
                        BudgetEntity(
                            id = newId,
                            period = cmd.period,
                            scope = cmd.scope,
                            categoryId = cmd.categoryId,
                            amountMinor = cmd.amountMinor,
                            ratioBps = cmd.ratioBps,
                            effectiveFrom = cmd.effectiveFrom,
                            effectiveTo = cmd.effectiveTo,
                            revision = 0,
                            createdAt = now,
                            updatedAt = now,
                        ),
                    )
                    listOf(newId)
                } else {
                    val candidateSnap = BudgetSnapshot(
                        id = old.id,
                        period = cmd.period,
                        scope = cmd.scope,
                        categoryId = cmd.categoryId,
                        amountMinor = cmd.amountMinor,
                        ratioBps = cmd.ratioBps,
                        effectiveFrom = cmd.effectiveFrom,
                        effectiveTo = cmd.effectiveTo,
                    )
                    PlanningEngine.validateBudgetRule(
                        candidate = candidateSnap,
                        existingSameDimension = sameDim,
                        categoriesById = categoriesById,
                        accountingCycleStartDay = settings.accountingCycleStartDay,
                    )
                    planningDao.upsertBudget(
                        old.copy(
                            amountMinor = cmd.amountMinor,
                            ratioBps = cmd.ratioBps,
                            effectiveFrom = cmd.effectiveFrom,
                            effectiveTo = cmd.effectiveTo,
                            revision = old.revision + 1,
                            updatedAt = now,
                        ),
                    )
                    listOf(old.id)
                }
            } else {
                if (expectedRevision != null) throw IllegalArgumentException("预算不存在")
                val sameDim = planningDao.getBudgetsByDimension(cmd.period, cmd.scope, cmd.categoryId)
                    .map { b ->
                        BudgetSnapshot(b.id, b.period, b.scope, b.categoryId, b.amountMinor, b.ratioBps, b.effectiveFrom, b.effectiveTo)
                    }
                val candidateSnap = BudgetSnapshot(
                    id = cmd.id,
                    period = cmd.period,
                    scope = cmd.scope,
                    categoryId = cmd.categoryId,
                    amountMinor = cmd.amountMinor,
                    ratioBps = cmd.ratioBps,
                    effectiveFrom = cmd.effectiveFrom,
                    effectiveTo = cmd.effectiveTo,
                )
                PlanningEngine.validateBudgetRule(
                    candidate = candidateSnap,
                    existingSameDimension = sameDim,
                    categoriesById = categoriesById,
                    accountingCycleStartDay = settings.accountingCycleStartDay,
                )
                planningDao.upsertBudget(
                    BudgetEntity(
                        id = cmd.id,
                        period = cmd.period,
                        scope = cmd.scope,
                        categoryId = cmd.categoryId,
                        amountMinor = cmd.amountMinor,
                        ratioBps = cmd.ratioBps,
                        effectiveFrom = cmd.effectiveFrom,
                        effectiveTo = cmd.effectiveTo,
                        revision = 0,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
                listOf(cmd.id)
            }
        }
    }

    suspend fun deleteBudget(
        budgetId: String,
        expectedRevision: Int,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val payloadKey = "delBud:$budgetId:$expectedRevision"
        return ledgerRepository.executeCommand(operationId, expectedEpoch, "deleteBudget", payloadKey) {
            val old = planningDao.getBudgetById(budgetId) ?: throw IllegalArgumentException("预算规则不存在")
            checkRevision(old.revision, expectedRevision)
            val deleted = planningDao.deleteBudgetById(budgetId)
            if (deleted != 1) throw IllegalStateException("删除预算规则失败")
            listOf(budgetId)
        }
    }

    data class SaveGoalCommand(
        val id: String,
        val name: String,
        val targetAmountMinor: Long,
        val deadline: String? = null,
        val status: GoalStatus = GoalStatus.ACTIVE,
    )

    suspend fun saveGoal(
        cmd: SaveGoalCommand,
        expectedRevision: Int? = null,
        releaseRemaining: Boolean = false,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val trimmedName = cmd.name.trim()
        val payloadKey = "goal:${cmd.id}:$trimmedName:${cmd.targetAmountMinor}:${cmd.deadline}:${cmd.status}:$expectedRevision:$releaseRemaining"
        return ledgerRepository.executeCommand(operationId, expectedEpoch, "saveGoal", payloadKey) {
            require(trimmedName.isNotEmpty() && trimmedName.length <= 100) { "目标名称须为 1–100 个字符" }
            Money.requirePositiveMinor(cmd.targetAmountMinor)
            cmd.deadline?.let(LedgerDate::parse)

            val old = planningDao.getGoalById(cmd.id)
            if (old != null) checkRevision(old.revision, expectedRevision)
            else if (expectedRevision != null) throw IllegalArgumentException("目标不存在")

            val todayIso = currentTodayIso()
            val now = clock.millis()
            val entity = GoalEntity(
                id = cmd.id,
                name = trimmedName,
                targetAmountMinor = cmd.targetAmountMinor,
                deadline = cmd.deadline,
                status = cmd.status,
                revision = if (old == null) 0 else old.revision + 1,
                createdAt = old?.createdAt ?: now,
                updatedAt = now,
            )
            planningDao.upsertGoal(entity)

            if (cmd.status != GoalStatus.ACTIVE && releaseRemaining) {
                val goalRes = planningDao.getReservationByTarget(ReservationTargetType.GOAL, cmd.id)
                if (goalRes != null) {
                    val remaining = planningDao.getReservationBalance(goalRes.id)
                    if (remaining > 0L) {
                        planningDao.insertReservationEntry(
                            ReservationEntryEntity(
                                id = UUID.randomUUID().toString(),
                                operationId = operationId,
                                reservationId = goalRes.id,
                                date = todayIso,
                                deltaMinor = -remaining,
                                reason = ReservationEntryReason.RELEASE,
                                transactionId = null,
                                revision = 0,
                                createdAt = now,
                                updatedAt = now,
                            ),
                        )
                        planningDao.upsertReservation(
                            goalRes.copy(revision = goalRes.revision + 1, updatedAt = now),
                        )
                    }
                }
            }
            listOf(entity.id)
        }
    }

    data class CreateReservationCommand(
        val id: String,
        val name: String,
        val targetType: ReservationTargetType,
        val targetId: String? = null,
    )

    suspend fun createReservation(
        cmd: CreateReservationCommand,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val trimmedName = cmd.name.trim()
        val payloadKey = "cres:${cmd.id}:$trimmedName:${cmd.targetType}:${cmd.targetId}"
        return ledgerRepository.executeCommand(operationId, expectedEpoch, "createReservation", payloadKey) {
            require(trimmedName.isNotEmpty() && trimmedName.length <= 100) { "专款名称须为 1–100 个字符" }
            if (planningDao.getReservationById(cmd.id) != null) throw IllegalStateException("容器已存在")

            when (cmd.targetType) {
                ReservationTargetType.FREE -> require(cmd.targetId == null) { "自由专款不能有目标" }
                ReservationTargetType.GOAL -> {
                    val gid = cmd.targetId ?: throw IllegalArgumentException("目标专款缺少目标ID")
                    if (planningDao.getGoalById(gid) == null) throw IllegalArgumentException("目标不存在")
                    if (planningDao.getReservationByTarget(ReservationTargetType.GOAL, gid) != null) {
                        throw IllegalStateException("同一用途只能有一个专款")
                    }
                }
                ReservationTargetType.OCCURRENCE -> {
                    val oid = cmd.targetId ?: throw IllegalArgumentException("账单专款缺少实例ID")
                    val occ = planningDao.getOccurrenceById(oid) ?: throw IllegalArgumentException("账单实例不存在")
                    require(occ.kind == PlanKind.BILL) { "账单专款只能指向支出账单实例" }
                    if (planningDao.getReservationByTarget(ReservationTargetType.OCCURRENCE, oid) != null) {
                        throw IllegalStateException("同一用途只能有一个专款")
                    }
                }
            }
            val now = clock.millis()
            planningDao.upsertReservation(
                ReservationEntity(
                    id = cmd.id,
                    name = trimmedName,
                    targetType = cmd.targetType,
                    targetId = cmd.targetId,
                    archivedAt = null,
                    revision = 0,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            listOf(cmd.id)
        }
    }

    suspend fun adjustReservation(
        reservationId: String,
        expectedRevision: Int,
        deltaMinor: Long,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val payloadKey = "reserve:$reservationId:$expectedRevision:$deltaMinor"
        return ledgerRepository.executeCommand(operationId, expectedEpoch, "reserve", payloadKey) {
            val res = planningDao.getReservationById(reservationId) ?: throw IllegalArgumentException("专款容器不存在")
            checkRevision(res.revision, expectedRevision)
            if (res.archivedAt != null) throw IllegalStateException("容器已归档")
            require(deltaMinor != 0L) { "变动金额须为非零整数分" }
            Money.requireSignedMinor(deltaMinor)

            if (deltaMinor > 0L) {
                assertReceiverEligibleInTx(res)
                val totalBalance = Money.safeSum(ledgerDao.getAllAccountBalances().map { it.balanceMinor })
                val totalReserved = planningDao.getTotalReservedMinor()
                val freeCash = Money.safeAdd(totalBalance, -totalReserved)
                if (freeCash < deltaMinor) {
                    throw IllegalStateException("自由余额不足，不能新增预留")
                }
            } else {
                val cur = planningDao.getReservationBalance(reservationId)
                if (Money.safeAdd(cur, deltaMinor) < 0L) {
                    throw IllegalStateException("专款余额不足，无法释放")
                }
            }

            val todayIso = currentTodayIso()
            val now = clock.millis()
            planningDao.insertReservationEntry(
                ReservationEntryEntity(
                    id = UUID.randomUUID().toString(),
                    operationId = operationId,
                    reservationId = reservationId,
                    date = todayIso,
                    deltaMinor = deltaMinor,
                    reason = if (deltaMinor > 0L) ReservationEntryReason.ALLOCATE else ReservationEntryReason.RELEASE,
                    transactionId = null,
                    revision = 0,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            planningDao.upsertReservation(res.copy(revision = res.revision + 1, updatedAt = now))
            listOf(reservationId)
        }
    }

    suspend fun moveReservation(
        fromReservationId: String,
        toReservationId: String,
        amountMinor: Long,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val payloadKey = "moveRes:$fromReservationId:$toReservationId:$amountMinor"
        return ledgerRepository.executeCommand(operationId, expectedEpoch, "moveReservation", payloadKey) {
            val from = planningDao.getReservationById(fromReservationId)
            val to = planningDao.getReservationById(toReservationId)
            if (from == null || to == null ||
                from.archivedAt != null || to.archivedAt != null ||
                fromReservationId == toReservationId ||
                amountMinor <= 0L
            ) {
                throw IllegalStateException("专款重分配无效")
            }
            val fromBal = planningDao.getReservationBalance(fromReservationId)
            if (fromBal < amountMinor) {
                throw IllegalStateException("专款重分配无效")
            }
            assertReceiverEligibleInTx(to)

            val todayIso = currentTodayIso()
            val now = clock.millis()
            planningDao.insertReservationEntry(
                ReservationEntryEntity(
                    id = UUID.randomUUID().toString(),
                    operationId = operationId,
                    reservationId = fromReservationId,
                    date = todayIso,
                    deltaMinor = -amountMinor,
                    reason = ReservationEntryReason.RELEASE,
                    transactionId = null,
                    revision = 0,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            planningDao.insertReservationEntry(
                ReservationEntryEntity(
                    id = UUID.randomUUID().toString(),
                    operationId = operationId,
                    reservationId = toReservationId,
                    date = todayIso,
                    deltaMinor = amountMinor,
                    reason = ReservationEntryReason.ALLOCATE,
                    transactionId = null,
                    revision = 0,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            planningDao.upsertReservation(from.copy(revision = from.revision + 1, updatedAt = now))
            planningDao.upsertReservation(to.copy(revision = to.revision + 1, updatedAt = now))
            listOf(fromReservationId, toReservationId)
        }
    }

    data class ConsumeReservationCommand(
        val accountId: String,
        val date: String,
        val amountMinor: Long,
        val categoryId: String,
        val note: String = "",
        val reservationId: String,
        val usedMinor: Long,
        val budgetExcluded: Boolean = false,
        val aaShares: Int = 0,
        val allowNegative: Boolean = false,
    )

    suspend fun consumeReservation(
        cmd: ConsumeReservationCommand,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val cleanNote = cmd.note.trim()
        val payloadKey = listOf(
            "consume", cmd.accountId, cmd.date, cmd.amountMinor, cmd.categoryId,
            cleanNote, cmd.reservationId, cmd.usedMinor, cmd.budgetExcluded, cmd.aaShares, cmd.allowNegative,
        ).joinToString("|")

        return ledgerRepository.executeCommand(operationId, expectedEpoch, "consume", payloadKey) {
            val res = planningDao.getReservationById(cmd.reservationId)
            if (res == null || res.archivedAt != null || res.targetType == ReservationTargetType.OCCURRENCE) {
                throw IllegalStateException("普通消费仅使用目标/自由专款")
            }
            Money.requirePositiveMinor(cmd.amountMinor)
            app.yuliang.core.budget.BudgetShare.requireValidAaShares(cmd.aaShares)
            require(cleanNote.length <= 1000) { "备注不能超过 1000 字" }

            PlanningTransactionHelper.assertAvailableTerms(
                ledgerDao = ledgerDao,
                kind = PlanKind.BILL,
                categoryId = cmd.categoryId,
                sourceId = null,
                accountId = cmd.accountId,
            )

            val todayIso = currentTodayIso()
            val txDate = LedgerDate.format(LedgerDate.parse(cmd.date))
            require(txDate <= todayIso) { "真实流水日期不能晚于今天（$todayIso）" }
            val acc = ledgerDao.getAccountById(cmd.accountId) ?: throw IllegalArgumentException("账户不存在")
            require(txDate >= acc.openingDate) { "流水日期不得早于账户开户日（${acc.openingDate}）" }

            val resBalance = planningDao.getReservationBalance(res.id)
            if (cmd.usedMinor < 0L || cmd.usedMinor > resBalance || cmd.usedMinor > cmd.amountMinor) {
                throw IllegalArgumentException("专款消费金额无效")
            }

            val now = clock.millis()
            val tx = TransactionEntity(
                id = operationId,
                operationId = operationId,
                type = TransactionType.EXPENSE,
                date = txDate,
                occurredAt = now,
                amountMinor = cmd.amountMinor,
                accountId = cmd.accountId,
                categoryId = cmd.categoryId,
                note = cleanNote,
                goalId = if (res.targetType == ReservationTargetType.GOAL) res.targetId else null,
                budgetExcluded = cmd.budgetExcluded,
                aaShares = cmd.aaShares,
                txSource = TxSource.MANUAL,
                revision = 0,
                createdAt = now,
                updatedAt = now,
            )
            ledgerDao.upsertTransaction(tx)

            if (cmd.usedMinor > 0L) {
                planningDao.insertReservationEntry(
                    ReservationEntryEntity(
                        id = UUID.randomUUID().toString(),
                        operationId = operationId,
                        reservationId = res.id,
                        date = todayIso,
                        deltaMinor = -cmd.usedMinor,
                        reason = ReservationEntryReason.SPEND,
                        transactionId = tx.id,
                        revision = 0,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
                planningDao.upsertReservation(res.copy(revision = res.revision + 1, updatedAt = now))
            }

            if (!cmd.allowNegative) {
                val afterBal = ledgerDao.computeAccountBalance(cmd.accountId) ?: 0L
                if (afterBal < 0L) {
                    throw IllegalStateException("余额不足，请确认真实消费")
                }
            }
            listOf(tx.id)
        }
    }

    /** M3 T15：仅允许当日且已选择支出分类的购买模拟转为真实支出，严格复用相同事务与幂等契约 */
    suspend fun convertTodaySimulationToExpense(
        accountId: String,
        date: String,
        amountMinor: Long,
        categoryId: String?,
        note: String = "模拟购买转真实支出",
        reservationId: String? = null,
        usedMinor: Long = 0L,
        allowNegative: Boolean = false,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val todayIso = db.withTransaction { currentTodayIso() }
        val parsedDate = LedgerDate.format(LedgerDate.parse(date))
        require(parsedDate == todayIso) { "仅支持将当日模拟购买转为真实支出" }
        val catId = categoryId?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("转为真实支出前须先选择支出分类")

        return if (reservationId != null) {
            consumeReservation(
                cmd = ConsumeReservationCommand(
                    accountId = accountId,
                    date = parsedDate,
                    amountMinor = amountMinor,
                    categoryId = catId,
                    note = note,
                    reservationId = reservationId,
                    usedMinor = usedMinor,
                    allowNegative = allowNegative,
                ),
                expectedEpoch = expectedEpoch,
                operationId = operationId,
            )
        } else {
            require(usedMinor == 0L) { "未选择专款时使用额须为 0" }
            ledgerRepository.saveTransaction(
                cmd = LedgerRepository.SaveTransactionCommand(
                    id = operationId,
                    type = TransactionType.EXPENSE,
                    date = parsedDate,
                    amountMinor = amountMinor,
                    accountId = accountId,
                    categoryId = catId,
                    note = note,
                    allowNegative = allowNegative,
                ),
                expectedEpoch = expectedEpoch,
                operationId = operationId,
            )
        }
    }

    suspend fun archiveReservation(
        reservationId: String,
        expectedRevision: Int,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val payloadKey = "archRes:$reservationId:$expectedRevision"
        return ledgerRepository.executeCommand(operationId, expectedEpoch, "archiveReservation", payloadKey) {
            val res = planningDao.getReservationById(reservationId) ?: throw IllegalArgumentException("专款容器不存在")
            checkRevision(res.revision, expectedRevision)
            if (planningDao.getReservationBalance(reservationId) != 0L) {
                throw IllegalStateException("归档容器前请先释放余款")
            }
            val now = clock.millis()
            planningDao.upsertReservation(
                res.copy(archivedAt = res.archivedAt ?: now, revision = res.revision + 1, updatedAt = now),
            )
            listOf(reservationId)
        }
    }

    suspend fun unarchiveReservation(
        reservationId: String,
        expectedRevision: Int,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val payloadKey = "unarchRes:$reservationId:$expectedRevision"
        return ledgerRepository.executeCommand(operationId, expectedEpoch, "unarchiveReservation", payloadKey) {
            val res = planningDao.getReservationById(reservationId) ?: throw IllegalArgumentException("专款容器不存在")
            checkRevision(res.revision, expectedRevision)
            val now = clock.millis()
            planningDao.upsertReservation(
                res.copy(archivedAt = null, revision = res.revision + 1, updatedAt = now),
            )
            listOf(reservationId)
        }
    }

    suspend fun deleteReservation(
        reservationId: String,
        expectedRevision: Int,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val payloadKey = "delRes:$reservationId:$expectedRevision"
        return ledgerRepository.executeCommand(operationId, expectedEpoch, "deleteReservation", payloadKey) {
            val res = planningDao.getReservationById(reservationId)
                ?: throw IllegalArgumentException("专款容器不存在")
            checkRevision(res.revision, expectedRevision)
            deleteReservationInTx(res)
            listOf(reservationId)
        }
    }

    suspend fun deleteGoal(
        goalId: String,
        expectedRevision: Int,
        expectedEpoch: String,
        operationId: String,
    ): List<String> {
        val payloadKey = "delGoal:$goalId:$expectedRevision"
        return ledgerRepository.executeCommand(operationId, expectedEpoch, "deleteGoal", payloadKey) {
            val goal = planningDao.getGoalById(goalId)
                ?: throw IllegalArgumentException("储蓄目标不存在")
            checkRevision(goal.revision, expectedRevision)
            if (planningDao.countTransactionsForGoal(goalId) > 0) {
                throw IllegalStateException("该目标已关联真实消费流水，无法删除")
            }
            val goalRes = planningDao.getReservationByTarget(ReservationTargetType.GOAL, goalId)
            if (goalRes != null) {
                deleteReservationInTx(goalRes)
            }
            val deleted = planningDao.deleteGoalById(goalId)
            if (deleted != 1) throw IllegalStateException("删除储蓄目标失败")
            listOf(goalId)
        }
    }

    private suspend fun deleteReservationInTx(res: ReservationEntity) {
        if (planningDao.getReservationBalance(res.id) != 0L) {
            throw IllegalStateException("请先释放或重分配专款余额后再删除")
        }
        if (planningDao.countSpentEntriesForReservation(res.id) > 0) {
            throw IllegalStateException("该容器已关联真实消费记录，请使用归档")
        }
        planningDao.deleteNonSpendReservationEntries(res.id)
        val deleted = planningDao.deleteReservationById(res.id)
        if (deleted != 1) throw IllegalStateException("删除专款容器失败")
    }

    // ---------- Private Helpers ----------

    private suspend fun insertPlanInTx(
        cmd: CreatePlanCommand,
        successorOfPlanId: String?,
        now: Long,
    ): PlanEntity {
        val trimmedName = cmd.name.trim()
        require(trimmedName.isNotEmpty() && trimmedName.length <= 100) { "计划名称须为 1–100 个字符" }
        Money.requirePositiveMinor(cmd.amountMinor)
        LedgerDate.parse(cmd.anchorDate)
        require(cmd.intervalMonths in 1..120) { "周期月数须在 1–120 之间" }
        if (planningDao.getPlanById(cmd.id) != null) throw IllegalStateException("计划ID已存在")
        PlanningTransactionHelper.assertAvailableTerms(
            ledgerDao = ledgerDao,
            kind = cmd.kind,
            categoryId = cmd.categoryId,
            sourceId = cmd.sourceId,
            accountId = cmd.accountId,
        )
        val entity = PlanEntity(
            id = cmd.id,
            name = trimmedName,
            kind = cmd.kind,
            amountMinor = cmd.amountMinor,
            categoryId = cmd.categoryId,
            sourceId = cmd.sourceId,
            accountId = cmd.accountId,
            schedule = cmd.schedule,
            intervalMonths = cmd.intervalMonths,
            anchorDate = cmd.anchorDate,
            endDate = null,
            active = true,
            successorOfPlanId = successorOfPlanId,
            changesJson = "[]",
            retainedIdsJson = "[]",
            revision = 0,
            createdAt = now,
            updatedAt = now,
        )
        planningDao.upsertPlan(entity)
        return entity
    }

    private suspend fun stopPlanInTx(
        plan: PlanEntity,
        effectiveFrom: String,
        keepIds: List<String>,
        todayIso: String,
        operationId: String,
        now: Long,
    ): Int {
        LedgerDate.parse(effectiveFrom)
        if (effectiveFrom < todayIso) throw IllegalStateException("停止生效日不得早于今天")

        val planSnap = with(PlanningTransactionHelper) { plan.toSnapshot() }
        val existingOccs = planningDao.getOccurrencesByPlanId(plan.id)
        val existingSeqs = existingOccs.mapTo(HashSet()) { it.sequence }
        val batch = PlanningEngine.planMaterializeBatch(
            plans = listOf(planSnap),
            existingSequencesByPlan = mapOf(plan.id to existingSeqs),
            throughDate = PlanningEngine.syncHorizon(todayIso),
            sharedLimit = PlanningEngine.MAX_GENERATE_BATCH,
        )
        if (!batch.complete) {
            throw IllegalStateException("请先继续补齐历史实例后停止计划")
        }
        val newOccEntities = batch.specs.map { it.toEntity(now) }
        if (newOccEntities.isNotEmpty()) {
            planningDao.upsertOccurrences(newOccEntities)
        }

        val allOccs = existingOccs + newOccEntities
        val allOccSnaps = allOccs.map { with(PlanningTransactionHelper) { it.toSnapshot() } }
        PlanningEngine.validateStopKeepIds(planSnap, allOccSnaps, keepIds)

        val settledIds = ledgerDao.getSettledOccurrenceIdsByPlanId(plan.id).toSet()
        val keepSet = keepIds.toSet()

        for (occ in allOccs) {
            val isPending = occ.disposition == OccurrenceDisposition.OPEN && occ.id !in settledIds
            val crossesBoundary = occ.scheduledDate >= effectiveFrom || occ.dueDate >= effectiveFrom
            if (isPending && crossesBoundary && occ.id !in keepSet) {
                planningDao.upsertOccurrence(
                    occ.copy(
                        disposition = OccurrenceDisposition.CANCELLED,
                        revision = occ.revision + 1,
                        updatedAt = now,
                    ),
                )
                releaseOccurrenceReservationInTx(occ.id, operationId, todayIso, now)
            }
        }

        planningDao.upsertPlan(
            plan.copy(
                endDate = PlanningEngine.stopEndDate(effectiveFrom),
                active = false,
                retainedIdsJson = PlanningTransactionHelper.encodeStringList(keepIds),
                revision = plan.revision + 1,
                updatedAt = now,
            ),
        )
        return batch.generatedCount
    }

    private suspend fun releaseOccurrenceReservationInTx(
        occurrenceId: String,
        operationId: String,
        todayIso: String,
        now: Long,
    ) {
        val res = planningDao.getReservationByTarget(ReservationTargetType.OCCURRENCE, occurrenceId) ?: return
        val remaining = planningDao.getReservationBalance(res.id)
        if (remaining > 0L) {
            planningDao.insertReservationEntry(
                ReservationEntryEntity(
                    id = UUID.randomUUID().toString(),
                    operationId = operationId,
                    reservationId = res.id,
                    date = todayIso,
                    deltaMinor = -remaining,
                    reason = ReservationEntryReason.RELEASE,
                    transactionId = null,
                    revision = 0,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            planningDao.upsertReservation(res.copy(revision = res.revision + 1, updatedAt = now))
        }
    }

    private suspend fun assertReceiverEligibleInTx(res: ReservationEntity) {
        if (res.archivedAt != null) throw IllegalStateException("容器已归档")
        val occMap = if (res.targetType == ReservationTargetType.OCCURRENCE && res.targetId != null) {
            planningDao.getOccurrenceById(res.targetId)?.let {
                mapOf(it.id to with(PlanningTransactionHelper) { it.toSnapshot() })
            } ?: emptyMap()
        } else {
            emptyMap()
        }
        val settledSet = if (res.targetType == ReservationTargetType.OCCURRENCE && res.targetId != null) {
            if (ledgerDao.getTransactionByOccurrenceId(res.targetId) != null) setOf(res.targetId) else emptySet()
        } else {
            emptySet()
        }
        val goalMap = if (res.targetType == ReservationTargetType.GOAL && res.targetId != null) {
            planningDao.getGoalById(res.targetId)?.let {
                mapOf(it.id to GoalSnapshot(it.id, it.name, it.targetAmountMinor, it.deadline, it.status))
            } ?: emptyMap()
        } else {
            emptyMap()
        }
        PlanningEngine.assertReservationReceiver(
            reservation = ReservationSnapshot(res.id, res.name, res.targetType, res.targetId, res.archivedAt),
            occurrencesById = occMap,
            settledOccurrenceIds = settledSet,
            goalsById = goalMap,
        )
    }

    private suspend fun currentTodayIso(): String {
        val settings = settingsDao.getSettings() ?: throw IllegalStateException("账本尚未初始化")
        return LedgerDate.todayIso(settings.timeZone, clock)
    }

    private fun checkRevision(actual: Int, expected: Int?) {
        if (expected == null || actual != expected) {
            throw IllegalStateException("记录已变化，请重新加载")
        }
    }

    private fun app.yuliang.core.planning.PlannedOccurrenceSpec.toEntity(now: Long): OccurrenceEntity =
        OccurrenceEntity(
            id = UUID.randomUUID().toString(),
            planId = planId,
            sequence = sequence,
            scheduledDate = scheduledDate,
            dueDate = dueDate,
            expectedAmountMinor = expectedAmountMinor,
            kind = kind,
            nameSnapshot = nameSnapshot,
            categoryId = categoryId,
            sourceId = sourceId,
            accountId = accountId,
            disposition = OccurrenceDisposition.OPEN,
            overrideFieldsJson = "[]",
            revision = 0,
            createdAt = now,
            updatedAt = now,
        )
}

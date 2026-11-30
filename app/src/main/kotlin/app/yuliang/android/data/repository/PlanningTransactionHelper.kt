package app.yuliang.android.data.repository

import app.yuliang.android.data.db.dao.LedgerDao
import app.yuliang.android.data.db.dao.PlanningDao
import app.yuliang.android.data.db.entity.OccurrenceEntity
import app.yuliang.android.data.db.entity.PlanEntity
import app.yuliang.android.data.db.entity.ReservationEntryEntity
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.OccurrenceDisposition
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.ReservationEntryReason
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.planning.OccurrenceSnapshot
import app.yuliang.core.planning.PlanSnapshot
import app.yuliang.core.planning.PlanTermsChange
import app.yuliang.core.planning.PlanningEngine
import app.yuliang.core.planning.RefField
import app.yuliang.core.planning.SettlementUndoOutcome
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * 供 LedgerRepository 与 PlanningRepository 在同一 Room @Transaction 内共用的增量校验与专款维护辅助工具。
 */
internal object PlanningTransactionHelper {

    private val json = Json { encodeDefaults = true }

    fun decodePlanChanges(raw: String): List<PlanTermsChange> =
        if (raw.isBlank() || raw == "[]") emptyList() else json.decodeFromString(raw)

    fun encodePlanChanges(changes: List<PlanTermsChange>): String =
        json.encodeToString(changes)

    fun decodeStringList(raw: String): List<String> =
        if (raw.isBlank() || raw == "[]") emptyList() else json.decodeFromString(raw)

    fun encodeStringList(list: List<String>): String =
        json.encodeToString(list)

    fun PlanEntity.toSnapshot(): PlanSnapshot = PlanSnapshot(
        id = id,
        name = name,
        kind = kind,
        amountMinor = amountMinor,
        categoryId = categoryId,
        sourceId = sourceId,
        accountId = accountId,
        schedule = schedule,
        intervalMonths = intervalMonths,
        anchorDate = anchorDate,
        endDate = endDate,
        active = active,
        successorOfPlanId = successorOfPlanId,
        changes = decodePlanChanges(changesJson),
        retainedIds = decodeStringList(retainedIdsJson),
    )

    fun OccurrenceEntity.toSnapshot(): OccurrenceSnapshot = OccurrenceSnapshot(
        id = id,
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
        disposition = disposition,
        overrideFields = decodeStringList(overrideFieldsJson).toSet(),
    )

    /** 完整检查活动计划、未来停订计划（含 changes_json 未来条款）及所有 pending 实例对指定对象的活引用 */
    suspend fun hasLiveReference(
        planningDao: PlanningDao,
        field: RefField,
        targetId: String,
        todayIso: String,
    ): Boolean {
        val livePlans = planningDao.getActiveOrFuturePlans(todayIso)
        for (plan in livePlans) {
            val selfMatch = when (field) {
                RefField.ACCOUNT_ID -> plan.accountId == targetId
                RefField.CATEGORY_ID -> plan.categoryId == targetId
                RefField.SOURCE_ID -> plan.sourceId == targetId
            }
            if (selfMatch) return true
            val changes = decodePlanChanges(plan.changesJson)
            val changeMatch = changes.any { c ->
                when (field) {
                    RefField.ACCOUNT_ID -> c.accountId == targetId
                    RefField.CATEGORY_ID -> c.categoryId == targetId
                    RefField.SOURCE_ID -> c.sourceId == targetId
                }
            }
            if (changeMatch) return true
        }
        val pendingCount = when (field) {
            RefField.ACCOUNT_ID -> planningDao.countPendingOccurrencesForAccount(targetId)
            RefField.CATEGORY_ID -> planningDao.countPendingOccurrencesForCategory(targetId)
            RefField.SOURCE_ID -> planningDao.countPendingOccurrencesForSource(targetId)
        }
        return pendingCount > 0
    }

    suspend fun assertAvailableAccount(ledgerDao: LedgerDao, accountId: String) {
        val acc = ledgerDao.getAccountById(accountId)
        if (acc == null || acc.archivedAt != null) {
            throw IllegalStateException("账户不存在或已归档，不可用")
        }
    }

    /** M2-P2-03：恢复 open、结清入口及撤销恢复 pending 时的可用对象校验（报错同时覆盖「归档」与「不可用」关键字） */
    suspend fun assertAvailableTerms(
        ledgerDao: LedgerDao,
        kind: PlanKind,
        categoryId: String,
        sourceId: String?,
        accountId: String?,
    ) {
        if (accountId != null) {
            assertAvailableAccount(ledgerDao, accountId)
        }
        val cat = ledgerDao.getCategoryById(categoryId)
            ?: throw IllegalStateException("分类不存在，不可用")
        if (cat.archivedAt != null) {
            throw IllegalStateException("分类已归档，不可用")
        }
        val expectedKind = if (kind == PlanKind.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        require(cat.kind == expectedKind) { "分类方向与计划不匹配" }
        if (sourceId != null) {
            require(kind == PlanKind.INCOME) { "支出计划不能关联收入来源" }
            val src = ledgerDao.getIncomeSourceById(sourceId)
                ?: throw IllegalStateException("收入来源不存在，不可用")
            if (src.archivedAt != null) {
                throw IllegalStateException("收入来源已归档，不可用")
            }
        }
    }

    /** 撤销某笔支出关联的专款消费，解除已归档容器状态并递增容器 revision */
    suspend fun undoSpendInTx(
        planningDao: PlanningDao,
        transactionId: String,
        now: Long,
    ): List<ReservationEntryEntity> {
        val spentEntries = planningDao.getReservationEntriesByTransactionId(transactionId)
        if (spentEntries.isEmpty()) return emptyList()
        planningDao.deleteReservationEntriesByTransactionId(transactionId)
        val resIds = spentEntries.map { it.reservationId }.distinct()
        for (resId in resIds) {
            val res = planningDao.getReservationById(resId) ?: continue
            planningDao.upsertReservation(
                res.copy(
                    archivedAt = null,
                    revision = res.revision + 1,
                    updatedAt = now,
                ),
            )
        }
        return spentEntries
    }

    /**
     * M2-P1-01 + M2-P2-03：统一结清撤销策略（由 deleteTransaction 与 detachTransaction 共用）。
     * 在移除流水或其 occurrenceId 前调用：
     * - 先校验若恢复为 pending 则关联分类/来源/账户未归档；
     * - 撤销原 spend（释放 transaction_id 外键引用并恢复容器）；
     * - 范围外且未保留的实例转为 CANCELLED 并释放账单专款全部剩余余额（写 RELEASE 记录，无 transactionId）；
     * - 范围外修订原计划 revision（保留 retainedIds 不变）。
     */
    suspend fun undoSettlementInTx(
        ledgerDao: LedgerDao,
        planningDao: PlanningDao,
        tx: TransactionEntity,
        operationId: String,
        todayIso: String,
        now: Long,
    ) {
        val occId = tx.occurrenceId
        val occ = occId?.let { planningDao.getOccurrenceById(it) }
        val plan = occ?.let { planningDao.getPlanById(it.planId) }
        val occSnap = occ?.toSnapshot()
        val planSnap = plan?.toSnapshot()

        val outcome = if (planSnap != null && occSnap != null) {
            PlanningEngine.settlementUndoOutcome(planSnap, occSnap)
        } else {
            SettlementUndoOutcome.PENDING
        }

        if (occ != null && outcome == SettlementUndoOutcome.PENDING) {
            assertAvailableTerms(ledgerDao, occ.kind, occ.categoryId, occ.sourceId, occ.accountId)
        }

        undoSpendInTx(planningDao, tx.id, now)

        if (occ != null) {
            val nextDisposition = if (outcome == SettlementUndoOutcome.CANCELLED) {
                OccurrenceDisposition.CANCELLED
            } else {
                OccurrenceDisposition.OPEN
            }
            planningDao.upsertOccurrence(
                occ.copy(
                    disposition = nextDisposition,
                    revision = occ.revision + 1,
                    updatedAt = now,
                ),
            )
            if (plan != null && planSnap != null && occSnap != null &&
                PlanningEngine.isOutsideStoppedRange(planSnap, occSnap)
            ) {
                planningDao.upsertPlan(
                    plan.copy(
                        revision = plan.revision + 1,
                        updatedAt = now,
                    ),
                )
            }
            if (outcome == SettlementUndoOutcome.CANCELLED) {
                val billRes = planningDao.getReservationByTarget(ReservationTargetType.OCCURRENCE, occ.id)
                if (billRes != null) {
                    val remaining = planningDao.getReservationBalance(billRes.id)
                    if (remaining > 0L) {
                        planningDao.insertReservationEntry(
                            ReservationEntryEntity(
                                id = UUID.randomUUID().toString(),
                                operationId = operationId,
                                reservationId = billRes.id,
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
                            billRes.copy(
                                archivedAt = null,
                                revision = billRes.revision + 1,
                                updatedAt = now,
                            ),
                        )
                    }
                }
            }
        }
    }
}

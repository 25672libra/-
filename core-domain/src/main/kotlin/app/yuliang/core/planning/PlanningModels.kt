package app.yuliang.core.planning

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
import kotlinx.serialization.Serializable

/**
 * 计划条款版本化变更快照（与 plans.changes_json 及旧版 LegacyPlanChange 结构完全对齐）。
 */
@Serializable
data class PlanTermsChange(
    val effectiveFrom: String,
    val amountMinor: Long,
    val categoryId: String,
    val sourceId: String? = null,
    val accountId: String? = null,
)

object OccurrenceOverrideFields {
    const val DUE_DATE = "dueDate"
    const val EXPECTED_AMOUNT_MINOR = "expectedAmountMinor"
    const val ACCOUNT_ID = "accountId"
    val ALL: Set<String> = setOf(DUE_DATE, EXPECTED_AMOUNT_MINOR, ACCOUNT_ID)
}

data class PlanSnapshot(
    val id: String,
    val name: String,
    val kind: PlanKind,
    val amountMinor: Long,
    val categoryId: String,
    val sourceId: String? = null,
    val accountId: String? = null,
    val schedule: PlanSchedule,
    val intervalMonths: Int,
    val anchorDate: String,
    val endDate: String? = null,
    val active: Boolean = true,
    val successorOfPlanId: String? = null,
    val changes: List<PlanTermsChange> = emptyList(),
    val retainedIds: List<String> = emptyList(),
)

data class OccurrenceSnapshot(
    val id: String,
    val planId: String,
    val sequence: Int,
    val scheduledDate: String,
    val dueDate: String,
    val expectedAmountMinor: Long,
    val kind: PlanKind,
    val nameSnapshot: String,
    val categoryId: String,
    val sourceId: String? = null,
    val accountId: String? = null,
    val disposition: OccurrenceDisposition = OccurrenceDisposition.OPEN,
    val overrideFields: Set<String> = emptySet(),
)

data class BudgetSnapshot(
    val id: String,
    val period: BudgetPeriod,
    val scope: BudgetScope,
    val categoryId: String? = null,
    val amountMinor: Long,
    val ratioBps: Int? = null,
    val effectiveFrom: String,
    val effectiveTo: String? = null,
)

data class GoalSnapshot(
    val id: String,
    val name: String,
    val targetAmountMinor: Long,
    val deadline: String? = null,
    val status: GoalStatus = GoalStatus.ACTIVE,
)

data class ReservationSnapshot(
    val id: String,
    val name: String,
    val targetType: ReservationTargetType,
    val targetId: String? = null,
    val archivedAt: Long? = null,
)

data class ReservationEntrySnapshot(
    val id: String,
    val operationId: String,
    val reservationId: String,
    val date: String,
    val deltaMinor: Long,
    val reason: ReservationEntryReason,
    val transactionId: String? = null,
)

data class LedgerPlanningSnapshot(
    val timeZone: String,
    val accountingCycleStartDay: Int = 1,
    val accounts: List<AccountSnapshot>,
    val categories: List<CategorySnapshot>,
    val sources: List<IncomeSourceSnapshot>,
    val transactions: List<TransactionSnapshot>,
    val plans: List<PlanSnapshot>,
    val occurrences: List<OccurrenceSnapshot>,
    val budgets: List<BudgetSnapshot>,
    val goals: List<GoalSnapshot>,
    val reservations: List<ReservationSnapshot>,
    val reservationEntries: List<ReservationEntrySnapshot>,
)

data class EffectiveTerms(
    val amountMinor: Long,
    val categoryId: String,
    val sourceId: String? = null,
    val accountId: String? = null,
)

data class PlannedOccurrenceSpec(
    val planId: String,
    val sequence: Int,
    val scheduledDate: String,
    val dueDate: String,
    val expectedAmountMinor: Long,
    val kind: PlanKind,
    val nameSnapshot: String,
    val categoryId: String,
    val sourceId: String?,
    val accountId: String?,
)

data class MaterializeResult(
    val specs: List<PlannedOccurrenceSpec>,
    val generatedCount: Int,
    val complete: Boolean,
)

enum class SettlementUndoOutcome {
    PENDING,
    CANCELLED,
}

enum class RefField {
    ACCOUNT_ID,
    CATEGORY_ID,
    SOURCE_ID,
}

data class CommitmentsSummary(
    val totalReservedMinor: Long,
    val billsMinor: Long,
    val incomeMinor: Long,
    val uncoveredBillsMinor: Long,
    val availableAfterCommitmentsMinor: Long,
)

data class SavingsAdvice(
    val gapMinor: Long,
    val dailyMinor: Long?,
)

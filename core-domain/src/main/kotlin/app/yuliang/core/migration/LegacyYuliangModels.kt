package app.yuliang.core.migration

import app.yuliang.core.model.AccountType
import app.yuliang.core.model.AdjustmentDirection
import app.yuliang.core.model.BudgetMode
import app.yuliang.core.model.BudgetPeriod
import app.yuliang.core.model.BudgetScope
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.GoalStatus
import app.yuliang.core.model.OccurrenceDisposition
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.PlanSchedule
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.ReservationEntryReason
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.model.TransactionType
import app.yuliang.core.model.TxSource
import kotlinx.serialization.Serializable

// ==================== 旧版余量 v1 / v2 JSON 模型 ====================

@Serializable
data class LegacyBackupEnvelopeV1(
    val appId: String,
    val formatVersion: Int,
    val schemaVersion: Int,
    val scope: String,
    val exportedAt: String,
    val currency: String,
    val timeZone: String,
    val records: LegacyM1Records,
)

@Serializable
data class LegacyBackupEnvelopeV2(
    val appId: String,
    val formatVersion: Int,
    val schemaVersion: Int,
    val scope: String,
    val exportedAt: String,
    val currency: String,
    val timeZone: String,
    val records: LegacyM2Records,
)

@Serializable
data class LegacyM1Records(
    val accounts: List<LegacyAccount>,
    val categories: List<LegacyCategory>,
    val sources: List<LegacySource>,
    val transactions: List<LegacyTransaction>,
    val receipts: List<LegacyReceipt>,
    val settings: List<LegacySettings>,
)

@Serializable
data class LegacyM2Records(
    val accounts: List<LegacyAccount>,
    val categories: List<LegacyCategory>,
    val sources: List<LegacySource>,
    val transactions: List<LegacyTransaction>,
    val receipts: List<LegacyReceipt>,
    val settings: List<LegacySettings>,
    val plans: List<LegacyPlan>,
    val occurrences: List<LegacyOccurrence>,
    val budgets: List<LegacyBudget>,
    val goals: List<LegacyGoal>,
    val reservations: List<LegacyReservation>,
    val reservationEntries: List<LegacyReservationEntry>,
)

@Serializable
data class LegacyAccount(
    val id: String,
    val revision: Int,
    val createdAt: String,
    val updatedAt: String,
    val name: String,
    val type: String,
    val openingDate: String,
    val openingBalanceMinor: Long,
    val archivedAt: String? = null,
)

@Serializable
data class LegacyCategory(
    val id: String,
    val revision: Int,
    val createdAt: String,
    val updatedAt: String,
    val name: String,
    val kind: String,
    val archivedAt: String? = null,
)

@Serializable
data class LegacySource(
    val id: String,
    val revision: Int,
    val createdAt: String,
    val updatedAt: String,
    val name: String,
    val archivedAt: String? = null,
)

@Serializable
data class LegacyTransaction(
    val id: String,
    val revision: Int,
    val createdAt: String,
    val updatedAt: String,
    val operationId: String,
    val type: String,
    val date: String,
    val amountMinor: Long,
    val accountId: String,
    val toAccountId: String? = null,
    val categoryId: String? = null,
    val sourceId: String? = null,
    val direction: String? = null,
    val reason: String? = null,
    val note: String,
    val occurrenceId: String? = null,
    val goalId: String? = null,
)

@Serializable
data class LegacyReceipt(
    val operationId: String,
    val commandType: String,
    val payloadKey: String,
    val resultRefs: List<String>,
    val committedAt: String,
)

@Serializable
data class LegacySettings(
    val id: String,
    val currency: String,
    val timeZone: String,
    val lastExportedAt: String? = null,
)

@Serializable
data class LegacyPlanChange(
    val effectiveFrom: String,
    val amountMinor: Long,
    val categoryId: String,
    val sourceId: String? = null,
    val accountId: String? = null,
)

@Serializable
data class LegacyPlan(
    val id: String,
    val revision: Int,
    val createdAt: String,
    val updatedAt: String,
    val name: String,
    val kind: String,
    val amountMinor: Long,
    val categoryId: String,
    val sourceId: String? = null,
    val accountId: String? = null,
    val schedule: String,
    val intervalMonths: Int,
    val anchorDate: String,
    val endDate: String? = null,
    val active: Boolean,
    val successorOfPlanId: String? = null,
    val changes: List<LegacyPlanChange>,
    val retainedIds: List<String>,
)

@Serializable
data class LegacyOccurrence(
    val id: String,
    val revision: Int,
    val createdAt: String,
    val updatedAt: String,
    val planId: String,
    val sequence: Int,
    val scheduledDate: String,
    val dueDate: String,
    val expectedAmountMinor: Long,
    val kind: String,
    val nameSnapshot: String,
    val categoryId: String,
    val sourceId: String? = null,
    val accountId: String? = null,
    val disposition: String,
    val overrideFields: List<String>,
)

@Serializable
data class LegacyBudget(
    val id: String,
    val revision: Int,
    val createdAt: String,
    val updatedAt: String,
    val period: String,
    val scope: String,
    val categoryId: String? = null,
    val amountMinor: Long,
    val effectiveFrom: String,
    val effectiveTo: String? = null,
)

@Serializable
data class LegacyGoal(
    val id: String,
    val revision: Int,
    val createdAt: String,
    val updatedAt: String,
    val name: String,
    val targetAmountMinor: Long,
    val deadline: String? = null,
    val status: String,
)

@Serializable
data class LegacyReservation(
    val id: String,
    val revision: Int,
    val createdAt: String,
    val updatedAt: String,
    val name: String,
    val targetType: String,
    val targetId: String? = null,
    val archivedAt: String? = null,
)

@Serializable
data class LegacyReservationEntry(
    val id: String,
    val revision: Int,
    val createdAt: String,
    val updatedAt: String,
    val operationId: String,
    val reservationId: String,
    val date: String,
    val deltaMinor: Long,
    val reason: String,
    val transactionId: String? = null,
)

// ==================== 原生 v3 JSON 备份模型 ====================

@Serializable
data class NativeBackupV3(
    val appId: String = "yuliang",
    val formatVersion: Int = 3,
    val schemaVersion: Int = 1,
    val currency: String = "CNY",
    val timeZone: String,
    val exportedAt: String,
    val records: NativeRecordsV3,
)

@Serializable
data class NativeRecordsV3(
    val settings: SettingsBackupV3,
    val accounts: List<AccountBackupV3>,
    val categories: List<CategoryBackupV3>,
    val sources: List<IncomeSourceBackupV3>,
    val transactions: List<TransactionBackupV3>,
    val receipts: List<ReceiptBackupV3>,
    val plans: List<PlanBackupV3> = emptyList(),
    val occurrences: List<OccurrenceBackupV3> = emptyList(),
    val budgets: List<BudgetBackupV3> = emptyList(),
    val goals: List<GoalBackupV3> = emptyList(),
    val reservations: List<ReservationBackupV3> = emptyList(),
    val reservationEntries: List<ReservationEntryBackupV3> = emptyList(),
    val merchantRules: List<MerchantRuleBackupV3> = emptyList(),
)

@Serializable
data class SettingsBackupV3(
    val id: String = "settings",
    val currency: String = "CNY",
    val timeZone: String,
    val accountingCycleStartDay: Int = 1,
    val budgetMode: BudgetMode = BudgetMode.MONTHLY,
    val monthlyBudgetMinor: Long = 0L,
    val dailyBudgetMinor: Long = 0L,
    val defaultForecastDays: Int = 30,
    val lastExportedAt: Long? = null,
    val updatedAt: Long,
)

@Serializable
data class AccountBackupV3(
    val id: String,
    val name: String,
    val type: AccountType,
    val openingDate: String,
    val openingBalanceMinor: Long,
    val cardLast4: String? = null,
    val institutionName: String? = null,
    val sortOrder: Int = 0,
    val archivedAt: Long? = null,
    val revision: Int = 0,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class CategoryBackupV3(
    val id: String,
    val name: String,
    val kind: CategoryKind,
    val iconKey: String = "",
    val sortOrder: Int = 0,
    val isSystem: Boolean = false,
    val archivedAt: Long? = null,
    val revision: Int = 0,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class IncomeSourceBackupV3(
    val id: String,
    val name: String,
    val archivedAt: Long? = null,
    val revision: Int = 0,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class TransactionBackupV3(
    val id: String,
    val operationId: String,
    val type: TransactionType,
    val date: String,
    val occurredAt: Long,
    val amountMinor: Long,
    val accountId: String,
    val toAccountId: String? = null,
    val categoryId: String? = null,
    val sourceId: String? = null,
    val direction: AdjustmentDirection? = null,
    val reason: String? = null,
    val counterparty: String = "",
    val note: String = "",
    val occurrenceId: String? = null,
    val goalId: String? = null,
    val budgetExcluded: Boolean = false,
    val aaShares: Int = 0,
    val refundMark: RefundMark = RefundMark.NONE,
    val refundOfTxId: String? = null,
    val refundPending: Boolean = false,
    val txSource: TxSource = TxSource.MANUAL,
    val externalId: String? = null,
    val paymentInstrument: String = "",
    val flowId: String = "",
    val revision: Int = 0,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class ReceiptBackupV3(
    val operationId: String,
    val commandType: String,
    val payloadKey: String,
    val resultRefsJson: String,
    val committedAt: Long,
)

@Serializable
data class PlanBackupV3(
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
    val changesJson: String = "[]",
    val retainedIdsJson: String = "[]",
    val revision: Int = 0,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class OccurrenceBackupV3(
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
    val overrideFieldsJson: String = "[]",
    val revision: Int = 0,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class BudgetBackupV3(
    val id: String,
    val period: BudgetPeriod,
    val scope: BudgetScope,
    val categoryId: String? = null,
    val amountMinor: Long,
    val ratioBps: Int? = null,
    val effectiveFrom: String,
    val effectiveTo: String? = null,
    val revision: Int = 0,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class GoalBackupV3(
    val id: String,
    val name: String,
    val targetAmountMinor: Long,
    val deadline: String? = null,
    val status: GoalStatus = GoalStatus.ACTIVE,
    val revision: Int = 0,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class ReservationBackupV3(
    val id: String,
    val name: String,
    val targetType: ReservationTargetType,
    val targetId: String? = null,
    val archivedAt: Long? = null,
    val revision: Int = 0,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class ReservationEntryBackupV3(
    val id: String,
    val operationId: String,
    val reservationId: String,
    val date: String,
    val deltaMinor: Long,
    val reason: ReservationEntryReason,
    val transactionId: String? = null,
    val revision: Int = 0,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class MerchantRuleBackupV3(
    val matchKey: String,
    val txType: TransactionType,
    val categoryId: String,
    val accountId: String? = null,
    val hits: Int = 1,
    val updatedAt: Long,
)

data class BackupPreviewSummary(
    val sourceFormatVersion: Int,
    val exportedAt: String,
    val timeZone: String,
    val isLegacyUpgrade: Boolean,
    val firstDate: String?,
    val lastDate: String?,
    val totalBalanceMinor: Long,
    val totalReservedMinor: Long,
    val accountCount: Int,
    val categoryCount: Int,
    val sourceCount: Int,
    val transactionCount: Int,
    val receiptCount: Int,
    val planCount: Int,
    val occurrenceCount: Int,
    val budgetCount: Int,
    val goalCount: Int,
    val reservationCount: Int,
    val reservationEntryCount: Int,
    val merchantRuleCount: Int,
)

data class ParsedBackupResult(
    val backup: NativeBackupV3,
    val summary: BackupPreviewSummary,
)

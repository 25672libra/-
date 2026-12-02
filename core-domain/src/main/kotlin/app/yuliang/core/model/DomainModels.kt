package app.yuliang.core.model

enum class AccountType { CASH, BANK, WALLET, SAVINGS, FOREIGN_CARD }

enum class CategoryKind { INCOME, EXPENSE }

enum class TransactionType { INCOME, EXPENSE, TRANSFER, ADJUSTMENT }

enum class AdjustmentDirection { INCREASE, DECREASE }

enum class RefundMark {
    NONE,
    REFUNDED_EXPENSE,
    PARTIAL_REFUNDED_EXPENSE,
    REFUND_INCOME,
}

enum class TxSource {
    MANUAL,
    IMPORT_WECHAT,
    IMPORT_ALIPAY,
    IMPORT_LEGACY_V2,
    CAPTURE_NOTIFICATION,
    CAPTURE_A11Y,
    CAPTURE_SMS,
}

enum class BudgetMode { MONTHLY, DAILY }

enum class BudgetPeriod { DAILY, MONTHLY }

enum class BudgetScope { ALL_EXPENSE, CATEGORY }

enum class PlanKind { INCOME, BILL }

enum class PlanSchedule { ONCE, MONTHLY }

enum class OccurrenceDisposition { OPEN, SKIPPED, CANCELLED }

enum class GoalStatus { ACTIVE, COMPLETED, ABANDONED }

enum class ReservationTargetType { GOAL, OCCURRENCE, FREE }

enum class ReservationEntryReason { ALLOCATE, RELEASE, SPEND }

enum class PendingStatus { PENDING, AUTO, ASK, REFUND_PENDING, CONFIRMED, DISCARDED }

enum class CaptureChannel { NOTIFICATION, A11Y, SMS }

enum class TraceOutcome {
    AUTO_ENTRY,
    PENDING,
    MERGED_PAGE,
    MERGED_CROSS_APP,
    MERGED_CROSS_CHANNEL,
    SKIPPED_DUPLICATE,
}

data class AccountSnapshot(
    val id: String,
    val name: String,
    val type: AccountType,
    val openingDate: String,
    val openingBalanceMinor: Long,
    val archivedAt: Long? = null,
)

data class TransactionSnapshot(
    val id: String,
    val type: TransactionType,
    val date: String,
    val amountMinor: Long,
    val accountId: String,
    val toAccountId: String? = null,
    val categoryId: String? = null,
    val sourceId: String? = null,
    val direction: AdjustmentDirection? = null,
    val refundMark: RefundMark = RefundMark.NONE,
    val refundOfTxId: String? = null,
    val budgetExcluded: Boolean = false,
    val aaShares: Int = 0,
    val occurrenceId: String? = null,
    val goalId: String? = null,
)

data class CategorySnapshot(
    val id: String,
    val name: String,
    val kind: CategoryKind,
    val archivedAt: Long? = null,
)

data class IncomeSourceSnapshot(
    val id: String,
    val name: String,
    val archivedAt: Long? = null,
)

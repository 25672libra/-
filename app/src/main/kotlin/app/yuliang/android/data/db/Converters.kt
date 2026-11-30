package app.yuliang.android.data.db

import androidx.room.TypeConverter
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.AdjustmentDirection
import app.yuliang.core.model.BudgetMode
import app.yuliang.core.model.BudgetPeriod
import app.yuliang.core.model.BudgetScope
import app.yuliang.core.model.CaptureChannel
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.GoalStatus
import app.yuliang.core.model.OccurrenceDisposition
import app.yuliang.core.model.PendingStatus
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.PlanSchedule
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.ReservationEntryReason
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.model.TraceOutcome
import app.yuliang.core.model.TransactionType
import app.yuliang.core.model.TxSource

class Converters {
    @TypeConverter fun fromAccountType(v: AccountType): String = v.name
    @TypeConverter fun toAccountType(v: String): AccountType = AccountType.valueOf(v)

    @TypeConverter fun fromCategoryKind(v: CategoryKind): String = v.name
    @TypeConverter fun toCategoryKind(v: String): CategoryKind = CategoryKind.valueOf(v)

    @TypeConverter fun fromTransactionType(v: TransactionType): String = v.name
    @TypeConverter fun toTransactionType(v: String): TransactionType = TransactionType.valueOf(v)

    @TypeConverter fun fromAdjustmentDirection(v: AdjustmentDirection?): String? = v?.name
    @TypeConverter fun toAdjustmentDirection(v: String?): AdjustmentDirection? = v?.let(AdjustmentDirection::valueOf)

    @TypeConverter fun fromRefundMark(v: RefundMark): String = v.name
    @TypeConverter fun toRefundMark(v: String): RefundMark = RefundMark.valueOf(v)

    @TypeConverter fun fromTxSource(v: TxSource): String = v.name
    @TypeConverter fun toTxSource(v: String): TxSource = TxSource.valueOf(v)

    @TypeConverter fun fromBudgetMode(v: BudgetMode): String = v.name
    @TypeConverter fun toBudgetMode(v: String): BudgetMode = BudgetMode.valueOf(v)

    @TypeConverter fun fromBudgetPeriod(v: BudgetPeriod): String = v.name
    @TypeConverter fun toBudgetPeriod(v: String): BudgetPeriod = BudgetPeriod.valueOf(v)

    @TypeConverter fun fromBudgetScope(v: BudgetScope): String = v.name
    @TypeConverter fun toBudgetScope(v: String): BudgetScope = BudgetScope.valueOf(v)

    @TypeConverter fun fromPlanKind(v: PlanKind): String = v.name
    @TypeConverter fun toPlanKind(v: String): PlanKind = PlanKind.valueOf(v)

    @TypeConverter fun fromPlanSchedule(v: PlanSchedule): String = v.name
    @TypeConverter fun toPlanSchedule(v: String): PlanSchedule = PlanSchedule.valueOf(v)

    @TypeConverter fun fromOccurrenceDisposition(v: OccurrenceDisposition): String = v.name
    @TypeConverter fun toOccurrenceDisposition(v: String): OccurrenceDisposition = OccurrenceDisposition.valueOf(v)

    @TypeConverter fun fromGoalStatus(v: GoalStatus): String = v.name
    @TypeConverter fun toGoalStatus(v: String): GoalStatus = GoalStatus.valueOf(v)

    @TypeConverter fun fromReservationTargetType(v: ReservationTargetType): String = v.name
    @TypeConverter fun toReservationTargetType(v: String): ReservationTargetType = ReservationTargetType.valueOf(v)

    @TypeConverter fun fromReservationEntryReason(v: ReservationEntryReason): String = v.name
    @TypeConverter fun toReservationEntryReason(v: String): ReservationEntryReason = ReservationEntryReason.valueOf(v)

    @TypeConverter fun fromPendingStatus(v: PendingStatus): String = v.name
    @TypeConverter fun toPendingStatus(v: String): PendingStatus = PendingStatus.valueOf(v)

    @TypeConverter fun fromCaptureChannel(v: CaptureChannel): String = v.name
    @TypeConverter fun toCaptureChannel(v: String): CaptureChannel = CaptureChannel.valueOf(v)

    @TypeConverter fun fromTraceOutcome(v: TraceOutcome): String = v.name
    @TypeConverter fun toTraceOutcome(v: String): TraceOutcome = TraceOutcome.valueOf(v)
}

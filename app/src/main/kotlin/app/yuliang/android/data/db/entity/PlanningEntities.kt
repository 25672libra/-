package app.yuliang.android.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import app.yuliang.core.model.BudgetPeriod
import app.yuliang.core.model.BudgetScope
import app.yuliang.core.model.GoalStatus
import app.yuliang.core.model.OccurrenceDisposition
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.PlanSchedule
import app.yuliang.core.model.ReservationEntryReason
import app.yuliang.core.model.ReservationTargetType

@Entity(
    tableName = "plans",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = IncomeSourceEntity::class,
            parentColumns = ["id"],
            childColumns = ["source_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = PlanEntity::class,
            parentColumns = ["id"],
            childColumns = ["successor_of_plan_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["active", "kind"]),
        Index(value = ["category_id"]),
        Index(value = ["source_id"]),
        Index(value = ["account_id"]),
        Index(value = ["successor_of_plan_id"]),
    ],
)
data class PlanEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val kind: PlanKind,
    @ColumnInfo(name = "amount_minor")
    val amountMinor: Long,
    @ColumnInfo(name = "category_id")
    val categoryId: String,
    @ColumnInfo(name = "source_id")
    val sourceId: String? = null,
    @ColumnInfo(name = "account_id")
    val accountId: String? = null,
    val schedule: PlanSchedule,
    @ColumnInfo(name = "interval_months")
    val intervalMonths: Int,
    @ColumnInfo(name = "anchor_date")
    val anchorDate: String,
    @ColumnInfo(name = "end_date")
    val endDate: String? = null,
    val active: Boolean = true,
    @ColumnInfo(name = "successor_of_plan_id")
    val successorOfPlanId: String? = null,
    @ColumnInfo(name = "changes_json")
    val changesJson: String = "[]",
    @ColumnInfo(name = "retained_ids_json")
    val retainedIdsJson: String = "[]",
    val revision: Int = 0,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "occurrences",
    foreignKeys = [
        ForeignKey(
            entity = PlanEntity::class,
            parentColumns = ["id"],
            childColumns = ["plan_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = IncomeSourceEntity::class,
            parentColumns = ["id"],
            childColumns = ["source_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["plan_id", "sequence"], unique = true),
        Index(value = ["kind", "disposition", "due_date"]),
        Index(value = ["due_date"]),
        Index(value = ["category_id"]),
        Index(value = ["source_id"]),
        Index(value = ["account_id"]),
    ],
)
data class OccurrenceEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "plan_id")
    val planId: String,
    val sequence: Int,
    @ColumnInfo(name = "scheduled_date")
    val scheduledDate: String,
    @ColumnInfo(name = "due_date")
    val dueDate: String,
    @ColumnInfo(name = "expected_amount_minor")
    val expectedAmountMinor: Long,
    val kind: PlanKind,
    @ColumnInfo(name = "name_snapshot")
    val nameSnapshot: String,
    @ColumnInfo(name = "category_id")
    val categoryId: String,
    @ColumnInfo(name = "source_id")
    val sourceId: String? = null,
    @ColumnInfo(name = "account_id")
    val accountId: String? = null,
    val disposition: OccurrenceDisposition = OccurrenceDisposition.OPEN,
    @ColumnInfo(name = "override_fields_json")
    val overrideFieldsJson: String = "[]",
    val revision: Int = 0,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "budgets",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["period", "scope", "category_id", "effective_from"]),
        Index(value = ["category_id"]),
    ],
)
data class BudgetEntity(
    @PrimaryKey
    val id: String,
    val period: BudgetPeriod,
    val scope: BudgetScope,
    @ColumnInfo(name = "category_id")
    val categoryId: String? = null,
    @ColumnInfo(name = "amount_minor")
    val amountMinor: Long,
    @ColumnInfo(name = "ratio_bps")
    val ratioBps: Int? = null,
    @ColumnInfo(name = "effective_from")
    val effectiveFrom: String,
    @ColumnInfo(name = "effective_to")
    val effectiveTo: String? = null,
    val revision: Int = 0,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "goals",
    indices = [Index(value = ["status"])],
)
data class GoalEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    @ColumnInfo(name = "target_amount_minor")
    val targetAmountMinor: Long,
    val deadline: String? = null,
    val status: GoalStatus = GoalStatus.ACTIVE,
    val revision: Int = 0,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "reservations",
    indices = [
        Index(value = ["target_type", "target_id"], unique = true),
        Index(value = ["archived_at"]),
    ],
)
data class ReservationEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    @ColumnInfo(name = "target_type")
    val targetType: ReservationTargetType,
    @ColumnInfo(name = "target_id")
    val targetId: String? = null,
    @ColumnInfo(name = "archived_at")
    val archivedAt: Long? = null,
    val revision: Int = 0,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "reservation_entries",
    foreignKeys = [
        ForeignKey(
            entity = ReservationEntity::class,
            parentColumns = ["id"],
            childColumns = ["reservation_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["transaction_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["reservation_id"]),
        Index(value = ["transaction_id"], unique = true),
        Index(value = ["operation_id"]),
    ],
)
data class ReservationEntryEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "operation_id")
    val operationId: String,
    @ColumnInfo(name = "reservation_id")
    val reservationId: String,
    val date: String,
    @ColumnInfo(name = "delta_minor")
    val deltaMinor: Long,
    val reason: ReservationEntryReason,
    @ColumnInfo(name = "transaction_id")
    val transactionId: String? = null,
    val revision: Int = 0,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

package app.yuliang.android.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.AdjustmentDirection
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.TransactionType
import app.yuliang.core.model.TxSource

@Entity(
    tableName = "accounts",
    indices = [
        Index(value = ["archived_at", "sort_order"]),
        Index(value = ["card_last4"]),
    ],
)
data class AccountEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val type: AccountType,
    @ColumnInfo(name = "opening_date")
    val openingDate: String,
    @ColumnInfo(name = "opening_balance_minor")
    val openingBalanceMinor: Long,
    @ColumnInfo(name = "card_last4")
    val cardLast4: String? = null,
    @ColumnInfo(name = "institution_name")
    val institutionName: String? = null,
    @ColumnInfo(name = "sort_order")
    val sortOrder: Int = 0,
    @ColumnInfo(name = "archived_at")
    val archivedAt: Long? = null,
    val revision: Int = 0,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "categories",
    indices = [Index(value = ["kind", "archived_at", "sort_order"])],
)
data class CategoryEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val kind: CategoryKind,
    @ColumnInfo(name = "icon_key")
    val iconKey: String = "",
    @ColumnInfo(name = "sort_order")
    val sortOrder: Int = 0,
    @ColumnInfo(name = "is_system")
    val isSystem: Boolean = false,
    @ColumnInfo(name = "archived_at")
    val archivedAt: Long? = null,
    val revision: Int = 0,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "income_sources",
    indices = [Index(value = ["archived_at"])],
)
data class IncomeSourceEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    @ColumnInfo(name = "archived_at")
    val archivedAt: Long? = null,
    val revision: Int = 0,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["to_account_id"],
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
            entity = OccurrenceEntity::class,
            parentColumns = ["id"],
            childColumns = ["occurrence_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = GoalEntity::class,
            parentColumns = ["id"],
            childColumns = ["goal_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["refund_of_tx_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["operation_id"], unique = true),
        Index(value = ["occurrence_id"], unique = true),
        Index(value = ["external_id"], unique = true),
        Index(value = ["date", "occurred_at"]),
        Index(value = ["account_id", "date"]),
        Index(value = ["to_account_id", "date"]),
        Index(value = ["category_id", "date"]),
        Index(value = ["source_id"]),
        Index(value = ["goal_id"]),
        Index(value = ["refund_of_tx_id"]),
        Index(value = ["type", "amount_minor", "date"]),
    ],
)
data class TransactionEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "operation_id")
    val operationId: String,
    val type: TransactionType,
    val date: String,
    @ColumnInfo(name = "occurred_at")
    val occurredAt: Long,
    @ColumnInfo(name = "amount_minor")
    val amountMinor: Long,
    @ColumnInfo(name = "account_id")
    val accountId: String,
    @ColumnInfo(name = "to_account_id")
    val toAccountId: String? = null,
    @ColumnInfo(name = "category_id")
    val categoryId: String? = null,
    @ColumnInfo(name = "source_id")
    val sourceId: String? = null,
    val direction: AdjustmentDirection? = null,
    val reason: String? = null,
    val counterparty: String = "",
    val note: String = "",
    @ColumnInfo(name = "occurrence_id")
    val occurrenceId: String? = null,
    @ColumnInfo(name = "goal_id")
    val goalId: String? = null,
    @ColumnInfo(name = "budget_excluded")
    val budgetExcluded: Boolean = false,
    @ColumnInfo(name = "aa_shares")
    val aaShares: Int = 0,
    @ColumnInfo(name = "refund_mark")
    val refundMark: RefundMark = RefundMark.NONE,
    @ColumnInfo(name = "refund_of_tx_id")
    val refundOfTxId: String? = null,
    @ColumnInfo(name = "refund_pending")
    val refundPending: Boolean = false,
    @ColumnInfo(name = "tx_source")
    val txSource: TxSource = TxSource.MANUAL,
    @ColumnInfo(name = "external_id")
    val externalId: String? = null,
    @ColumnInfo(name = "payment_instrument")
    val paymentInstrument: String = "",
    @ColumnInfo(name = "flow_id")
    val flowId: String = "",
    val revision: Int = 0,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

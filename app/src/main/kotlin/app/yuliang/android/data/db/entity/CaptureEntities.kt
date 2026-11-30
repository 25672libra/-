package app.yuliang.android.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.yuliang.core.model.CaptureChannel
import app.yuliang.core.model.PendingStatus
import app.yuliang.core.model.TraceOutcome
import app.yuliang.core.model.TransactionType

@Entity(
    tableName = "pending_transactions",
    indices = [
        Index(value = ["dedup_key"], unique = true),
        Index(value = ["status", "captured_at"]),
        Index(value = ["linked_tx_id"]),
        Index(value = ["type", "amount_minor", "captured_at"]),
    ],
)
data class PendingTransactionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val status: PendingStatus,
    val type: TransactionType,
    @ColumnInfo(name = "amount_minor")
    val amountMinor: Long,
    @ColumnInfo(name = "occurred_at")
    val occurredAt: Long,
    @ColumnInfo(name = "captured_at")
    val capturedAt: Long,
    val counterparty: String = "",
    val note: String = "",
    @ColumnInfo(name = "payment_instrument")
    val paymentInstrument: String = "",
    @ColumnInfo(name = "source_channel")
    val sourceChannel: CaptureChannel,
    @ColumnInfo(name = "source_package")
    val sourcePackage: String,
    @ColumnInfo(name = "matched_rule")
    val matchedRule: String = "",
    @ColumnInfo(name = "dedup_key")
    val dedupKey: String,
    @ColumnInfo(name = "flow_id")
    val flowId: String = "",
    @ColumnInfo(name = "notification_key")
    val notificationKey: String = "",
    @ColumnInfo(name = "bank_event_key")
    val bankEventKey: String = "",
    @ColumnInfo(name = "suggested_category_id")
    val suggestedCategoryId: String? = null,
    @ColumnInfo(name = "suggested_account_id")
    val suggestedAccountId: String? = null,
    @ColumnInfo(name = "linked_tx_id")
    val linkedTxId: String? = null,
    @ColumnInfo(name = "is_refund")
    val isRefund: Boolean = false,
    @ColumnInfo(name = "user_edited_fields_mask")
    val userEditedFieldsMask: Int = 0,
)

@Entity(
    tableName = "captured_events",
    indices = [
        Index(value = ["received_at"]),
        Index(value = ["package_name", "received_at"]),
    ],
)
data class CapturedEventEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val channel: CaptureChannel,
    @ColumnInfo(name = "package_name")
    val packageName: String,
    val title: String = "",
    val text: String = "",
    @ColumnInfo(name = "extra_text")
    val extraText: String = "",
    @ColumnInfo(name = "event_time")
    val eventTime: Long,
    @ColumnInfo(name = "received_at")
    val receivedAt: Long,
    @ColumnInfo(name = "matched_rule")
    val matchedRule: String = "",
    val queued: Boolean = false,
)

@Entity(
    tableName = "capture_traces",
    indices = [
        Index(value = ["dedup_key"]),
        Index(value = ["created_at"]),
    ],
)
data class CaptureTraceEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val channel: CaptureChannel,
    @ColumnInfo(name = "package_name")
    val packageName: String,
    @ColumnInfo(name = "matched_rule")
    val matchedRule: String = "",
    @ColumnInfo(name = "dedup_key")
    val dedupKey: String,
    val outcome: TraceOutcome,
    @ColumnInfo(name = "amount_minor")
    val amountMinor: Long = 0L,
    val counterparty: String = "",
    @ColumnInfo(name = "snapshot_summary")
    val snapshotSummary: String = "",
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
)

@Entity(
    tableName = "merchant_rules",
    indices = [Index(value = ["match_key", "tx_type"], unique = true)],
)
data class MerchantRuleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    @ColumnInfo(name = "match_key")
    val matchKey: String,
    @ColumnInfo(name = "tx_type")
    val txType: TransactionType,
    @ColumnInfo(name = "category_id")
    val categoryId: String,
    @ColumnInfo(name = "account_id")
    val accountId: String? = null,
    val hits: Int = 1,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

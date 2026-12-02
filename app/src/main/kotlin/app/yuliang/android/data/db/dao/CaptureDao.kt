package app.yuliang.android.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import app.yuliang.android.data.db.entity.CaptureTraceEntity
import app.yuliang.android.data.db.entity.CapturedEventEntity
import app.yuliang.android.data.db.entity.MerchantRuleEntity
import app.yuliang.android.data.db.entity.PendingTransactionEntity
import app.yuliang.core.model.PendingStatus
import app.yuliang.core.model.TransactionType
import kotlinx.coroutines.flow.Flow

@Dao
interface CaptureDao {

    // ---------- pending_transactions ----------

    @Query(
        """
        SELECT * FROM pending_transactions
        WHERE status IN ('PENDING', 'ASK', 'REFUND_PENDING')
        ORDER BY captured_at DESC, id DESC
        """,
    )
    fun observeActivePending(): Flow<List<PendingTransactionEntity>>

    @Query(
        """
        SELECT COUNT(*) FROM pending_transactions
        WHERE status IN ('PENDING', 'ASK', 'REFUND_PENDING')
        """,
    )
    fun observeUnresolvedCount(): Flow<Int>

    @Query(
        """
        SELECT * FROM pending_transactions
        WHERE status = 'AUTO'
        ORDER BY captured_at DESC, id DESC
        LIMIT :limit
        """,
    )
    fun observeRecentAutoPending(limit: Int = 50): Flow<List<PendingTransactionEntity>>

    @Query(
        """
        SELECT * FROM pending_transactions
        WHERE status = :status
        ORDER BY captured_at DESC, id DESC
        """,
    )
    fun observePendingByStatus(status: PendingStatus): Flow<List<PendingTransactionEntity>>

    @Query("SELECT * FROM pending_transactions WHERE id = :id LIMIT 1")
    suspend fun getPendingById(id: Long): PendingTransactionEntity?

    @Query("SELECT * FROM pending_transactions WHERE dedup_key = :dedupKey LIMIT 1")
    suspend fun getPendingByDedupKey(dedupKey: String): PendingTransactionEntity?

    @Query("SELECT * FROM pending_transactions WHERE linked_tx_id = :txId LIMIT 1")
    suspend fun getPendingByLinkedTxId(txId: String): PendingTransactionEntity?

    @Query("SELECT * FROM pending_transactions WHERE status = :status ORDER BY captured_at ASC, id ASC")
    suspend fun getPendingByStatus(status: PendingStatus): List<PendingTransactionEntity>

    @Query(
        """
        SELECT * FROM pending_transactions
        WHERE type = :type
          AND amount_minor = :amountMinor
          AND captured_at >= :minCapturedAt
          AND captured_at <= :maxCapturedAt
        ORDER BY captured_at ASC, id ASC
        """,
    )
    suspend fun findFusionCandidates(
        type: TransactionType,
        amountMinor: Long,
        minCapturedAt: Long,
        maxCapturedAt: Long,
    ): List<PendingTransactionEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPending(entity: PendingTransactionEntity): Long

    @Update
    suspend fun updatePending(entity: PendingTransactionEntity): Int

    @Query("DELETE FROM pending_transactions WHERE id = :id")
    suspend fun deletePendingById(id: Long): Int

    @Query("DELETE FROM pending_transactions")
    suspend fun deleteAllPending()

    // ---------- captured_events ----------

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCapturedEvent(event: CapturedEventEntity): Long

    @Query("SELECT * FROM captured_events ORDER BY received_at DESC, id DESC LIMIT :limit")
    fun observeRecentCapturedEvents(limit: Int = 100): Flow<List<CapturedEventEntity>>

    @Query("SELECT * FROM captured_events ORDER BY received_at DESC, id DESC LIMIT :limit")
    suspend fun getRecentCapturedEvents(limit: Int = 100): List<CapturedEventEntity>

    @Query("DELETE FROM captured_events WHERE received_at < :cutoffMillis")
    suspend fun deleteCapturedEventsOlderThan(cutoffMillis: Long): Int

    @Query(
        """
        DELETE FROM captured_events
        WHERE id NOT IN (
            SELECT id FROM captured_events
            ORDER BY received_at DESC, id DESC
            LIMIT :maxRows
        )
        """,
    )
    suspend fun trimCapturedEventsToLimit(maxRows: Int = 2000): Int

    @Query("SELECT COUNT(*) FROM captured_events")
    suspend fun countCapturedEvents(): Int

    @Query("DELETE FROM captured_events")
    suspend fun deleteAllCapturedEvents()

    // ---------- capture_traces ----------

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCaptureTrace(trace: CaptureTraceEntity): Long

    @Query("SELECT * FROM capture_traces ORDER BY created_at DESC, id DESC LIMIT :limit")
    fun observeRecentCaptureTraces(limit: Int = 100): Flow<List<CaptureTraceEntity>>

    @Query("SELECT * FROM capture_traces ORDER BY created_at DESC, id DESC LIMIT :limit")
    suspend fun getRecentCaptureTraces(limit: Int = 100): List<CaptureTraceEntity>

    @Query(
        """
        DELETE FROM capture_traces
        WHERE id NOT IN (
            SELECT id FROM capture_traces
            ORDER BY created_at DESC, id DESC
            LIMIT :maxRows
        )
        """,
    )
    suspend fun trimCaptureTracesToLimit(maxRows: Int = 1000): Int

    @Query("SELECT COUNT(*) FROM capture_traces")
    suspend fun countCaptureTraces(): Int

    @Query("DELETE FROM capture_traces")
    suspend fun deleteAllCaptureTraces()

    // ---------- merchant_rules ----------

    @Query("SELECT * FROM merchant_rules ORDER BY hits DESC, updated_at DESC")
    fun observeMerchantRules(): Flow<List<MerchantRuleEntity>>

    @Query("SELECT * FROM merchant_rules ORDER BY hits DESC, updated_at DESC")
    suspend fun getAllMerchantRules(): List<MerchantRuleEntity>

    @Query("SELECT * FROM merchant_rules WHERE match_key = :matchKey AND tx_type = :txType LIMIT 1")
    suspend fun findMerchantRule(matchKey: String, txType: TransactionType): MerchantRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMerchantRule(rule: MerchantRuleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMerchantRules(rules: List<MerchantRuleEntity>)

    @Query("DELETE FROM merchant_rules WHERE id = :id")
    suspend fun deleteMerchantRuleById(id: Long): Int

    @Query("SELECT COUNT(*) FROM merchant_rules")
    suspend fun countMerchantRules(): Int

    @Query(
        """
        DELETE FROM merchant_rules
        WHERE id NOT IN (
            SELECT id FROM merchant_rules
            ORDER BY updated_at DESC, hits DESC, id DESC
            LIMIT :maxRows
        )
        """,
    )
    suspend fun trimMerchantRulesLru(maxRows: Int = 500): Int

    @Query("DELETE FROM merchant_rules")
    suspend fun deleteAllMerchantRules()

    @Query("UPDATE pending_transactions SET suggested_account_id = NULL WHERE suggested_account_id = :accountId")
    suspend fun clearSuggestedAccount(accountId: String)

    @Query("UPDATE merchant_rules SET account_id = NULL WHERE account_id = :accountId")
    suspend fun clearMerchantRuleAccount(accountId: String)

    @Query("UPDATE pending_transactions SET linked_tx_id = NULL WHERE linked_tx_id = :txId")
    suspend fun clearLinkedTxId(txId: String)
}

package app.yuliang.android.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import app.yuliang.android.data.db.entity.AccountEntity
import app.yuliang.android.data.db.entity.CategoryEntity
import app.yuliang.android.data.db.entity.IncomeSourceEntity
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.TransactionType
import kotlinx.coroutines.flow.Flow

data class AccountBalanceRow(
    val accountId: String,
    val balanceMinor: Long,
)

@Dao
interface LedgerDao {
    // ---------- Accounts ----------

    @Query("SELECT * FROM accounts ORDER BY sort_order ASC, created_at ASC")
    fun observeAccounts(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY sort_order ASC, created_at ASC")
    suspend fun getAllAccounts(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id LIMIT 1")
    suspend fun getAccountById(id: String): AccountEntity?

    @Query("SELECT COUNT(*) FROM accounts")
    suspend fun countAccounts(): Int

    @Upsert
    suspend fun upsertAccount(account: AccountEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAccounts(accounts: List<AccountEntity>)

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun deleteAccountById(id: String)

    @Query("DELETE FROM accounts")
    suspend fun deleteAllAccounts()

    // ---------- Categories ----------

    @Query("SELECT * FROM categories ORDER BY kind ASC, sort_order ASC, created_at ASC")
    fun observeCategories(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY kind ASC, sort_order ASC, created_at ASC")
    suspend fun getAllCategories(): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE id = :id LIMIT 1")
    suspend fun getCategoryById(id: String): CategoryEntity?

    @Query("SELECT * FROM categories WHERE kind = :kind AND archived_at IS NULL ORDER BY sort_order ASC, created_at ASC")
    suspend fun getActiveCategoriesByKind(kind: CategoryKind): List<CategoryEntity>

    @Query("SELECT COUNT(*) FROM categories")
    suspend fun countCategories(): Int

    @Upsert
    suspend fun upsertCategory(category: CategoryEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCategories(categories: List<CategoryEntity>)

    @Query("DELETE FROM categories")
    suspend fun deleteAllCategories()

    // ---------- Income Sources ----------

    @Query("SELECT * FROM income_sources ORDER BY created_at ASC")
    fun observeIncomeSources(): Flow<List<IncomeSourceEntity>>

    @Query("SELECT * FROM income_sources ORDER BY created_at ASC")
    suspend fun getAllIncomeSources(): List<IncomeSourceEntity>

    @Query("SELECT * FROM income_sources WHERE id = :id LIMIT 1")
    suspend fun getIncomeSourceById(id: String): IncomeSourceEntity?

    @Upsert
    suspend fun upsertIncomeSource(source: IncomeSourceEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertIncomeSources(sources: List<IncomeSourceEntity>)

    @Query("DELETE FROM income_sources")
    suspend fun deleteAllIncomeSources()

    // ---------- Transactions ----------

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getTransactionById(id: String): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE flow_id = :flowId AND flow_id != '' ORDER BY occurred_at ASC")
    suspend fun getTransactionsByFlowId(flowId: String): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE occurrence_id = :occurrenceId LIMIT 1")
    suspend fun getTransactionByOccurrenceId(occurrenceId: String): TransactionEntity?

    @Query("SELECT occurrence_id FROM transactions WHERE occurrence_id IS NOT NULL")
    suspend fun getSettledOccurrenceIds(): List<String>

    @Query(
        """
        SELECT t.occurrence_id FROM transactions t
        INNER JOIN occurrences o ON t.occurrence_id = o.id
        WHERE o.plan_id = :planId
        """,
    )
    suspend fun getSettledOccurrenceIdsByPlanId(planId: String): List<String>

    @Query(
        """
        SELECT * FROM transactions
        WHERE date >= :startDate AND date <= :endDate
        ORDER BY date ASC, occurred_at ASC
        """,
    )
    suspend fun getTransactionsInRange(startDate: String, endDate: String): List<TransactionEntity>

    @Query("SELECT COUNT(*) FROM transactions WHERE account_id = :accountId OR to_account_id = :accountId")
    suspend fun countTransactionsForAccount(accountId: String): Int

    @Query("SELECT * FROM transactions WHERE account_id = :accountId OR to_account_id = :accountId ORDER BY occurred_at DESC")
    suspend fun getTransactionsForAccount(accountId: String): List<TransactionEntity>

    @Query("SELECT * FROM transactions ORDER BY date DESC, occurred_at DESC LIMIT :limit OFFSET :offset")
    suspend fun getTransactionsPage(limit: Int, offset: Int): List<TransactionEntity>

    @Query(
        """
        SELECT * FROM transactions
        WHERE date >= :startDate AND date <= :endDate
        ORDER BY date DESC, occurred_at DESC
        """,
    )
    fun observeTransactionsInRange(startDate: String, endDate: String): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions ORDER BY date DESC, occurred_at DESC")
    fun observeAllTransactions(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions ORDER BY date ASC, occurred_at ASC")
    suspend fun getAllTransactions(): List<TransactionEntity>

    @RawQuery(observedEntities = [TransactionEntity::class])
    fun observeTransactionsRaw(query: SupportSQLiteQuery): Flow<List<TransactionEntity>>

    @RawQuery
    suspend fun queryTransactionsRaw(query: SupportSQLiteQuery): List<TransactionEntity>

    @Query(
        """
        SELECT a.id AS accountId,
               a.opening_balance_minor
               + COALESCE(
                   (SELECT SUM(
                       CASE
                           WHEN t.type = 'INCOME' THEN t.amount_minor
                           WHEN t.type = 'EXPENSE' THEN -t.amount_minor
                           WHEN t.type = 'ADJUSTMENT' AND t.direction = 'INCREASE' THEN t.amount_minor
                           WHEN t.type = 'ADJUSTMENT' AND t.direction = 'DECREASE' THEN -t.amount_minor
                           WHEN t.type = 'TRANSFER' THEN -t.amount_minor
                           ELSE 0
                       END
                   ) FROM transactions t WHERE t.account_id = a.id),
                   0
               )
               + COALESCE(
                   (SELECT SUM(t.amount_minor)
                    FROM transactions t
                    WHERE t.to_account_id = a.id AND t.type = 'TRANSFER'),
                   0
               ) AS balanceMinor
        FROM accounts a
        ORDER BY a.sort_order ASC, a.created_at ASC
        """,
    )
    fun observeAccountBalances(): Flow<List<AccountBalanceRow>>

    @Query(
        """
        SELECT a.id AS accountId,
               a.opening_balance_minor
               + COALESCE(
                   (SELECT SUM(
                       CASE
                           WHEN t.type = 'INCOME' THEN t.amount_minor
                           WHEN t.type = 'EXPENSE' THEN -t.amount_minor
                           WHEN t.type = 'ADJUSTMENT' AND t.direction = 'INCREASE' THEN t.amount_minor
                           WHEN t.type = 'ADJUSTMENT' AND t.direction = 'DECREASE' THEN -t.amount_minor
                           WHEN t.type = 'TRANSFER' THEN -t.amount_minor
                           ELSE 0
                       END
                   ) FROM transactions t WHERE t.account_id = a.id),
                   0
               )
               + COALESCE(
                   (SELECT SUM(t.amount_minor)
                    FROM transactions t
                    WHERE t.to_account_id = a.id AND t.type = 'TRANSFER'),
                   0
               ) AS balanceMinor
        FROM accounts a
        ORDER BY a.sort_order ASC, a.created_at ASC
        """,
    )
    suspend fun getAllAccountBalances(): List<AccountBalanceRow>

    @Query(
        """
        SELECT a.opening_balance_minor
            + COALESCE(
                (SELECT SUM(
                    CASE
                        WHEN t.type = 'INCOME' THEN t.amount_minor
                        WHEN t.type = 'EXPENSE' THEN -t.amount_minor
                        WHEN t.type = 'ADJUSTMENT' AND t.direction = 'INCREASE' THEN t.amount_minor
                        WHEN t.type = 'ADJUSTMENT' AND t.direction = 'DECREASE' THEN -t.amount_minor
                        WHEN t.type = 'TRANSFER' THEN -t.amount_minor
                        ELSE 0
                    END
                ) FROM transactions t WHERE t.account_id = :accountId),
                0
            )
            + COALESCE(
                (SELECT SUM(t.amount_minor)
                 FROM transactions t
                 WHERE t.to_account_id = :accountId AND t.type = 'TRANSFER'),
                0
            )
        FROM accounts a WHERE a.id = :accountId LIMIT 1
        """,
    )
    suspend fun computeAccountBalance(accountId: String): Long?

    @Query("SELECT external_id FROM transactions WHERE external_id IN (:externalIds)")
    suspend fun findExistingExternalIds(externalIds: List<String>): List<String>

    @Query(
        """
        SELECT * FROM transactions
        WHERE type = :type
          AND amount_minor = :amountMinor
          AND date >= :minDate
          AND date <= :maxDate
        ORDER BY occurred_at ASC
        """,
    )
    suspend fun findCrossSourceCandidates(
        type: TransactionType,
        amountMinor: Long,
        minDate: String,
        maxDate: String,
    ): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE refund_of_tx_id = :expenseTxId ORDER BY occurred_at ASC")
    suspend fun getRefundIncomesForExpense(expenseTxId: String): List<TransactionEntity>

    @Query(
        """
        SELECT * FROM transactions
        WHERE type = :type
          AND id != :excludeId
          AND refund_mark != 'REFUND_INCOME'
          AND (category_id IS NULL OR category_id != :targetCategoryId)
        """,
    )
    suspend fun getTransactionsForBatchRecategorize(
        type: TransactionType,
        excludeId: String,
        targetCategoryId: String,
    ): List<TransactionEntity>

    @Query(
        """
        SELECT * FROM transactions
        WHERE type = 'EXPENSE'
          AND date >= :minDate
          AND date <= :maxDate
          AND amount_minor >= :minAmountMinor
        ORDER BY date DESC, occurred_at DESC
        """,
    )
    suspend fun getRecentExpensesForRefundMatch(
        minDate: String,
        maxDate: String,
        minAmountMinor: Long,
    ): List<TransactionEntity>

    @Upsert
    suspend fun upsertTransaction(transaction: TransactionEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTransactionsIgnore(transactions: List<TransactionEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTransactionsAbort(transactions: List<TransactionEntity>)

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteTransactionById(id: String): Int

    @Query("DELETE FROM transactions")
    suspend fun deleteAllTransactions()
}

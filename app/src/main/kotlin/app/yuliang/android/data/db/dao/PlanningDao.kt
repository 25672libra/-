package app.yuliang.android.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import app.yuliang.android.data.db.entity.BudgetEntity
import app.yuliang.android.data.db.entity.GoalEntity
import app.yuliang.android.data.db.entity.OccurrenceEntity
import app.yuliang.android.data.db.entity.PlanEntity
import app.yuliang.android.data.db.entity.ReservationEntity
import app.yuliang.android.data.db.entity.ReservationEntryEntity
import app.yuliang.core.model.BudgetPeriod
import app.yuliang.core.model.BudgetScope
import app.yuliang.core.model.ReservationTargetType
import kotlinx.coroutines.flow.Flow

data class ReservationBalanceRow(
    val reservationId: String,
    val balanceMinor: Long,
)

data class PlanSequenceRow(
    val planId: String,
    val sequence: Int,
)

@Dao
interface PlanningDao {
    // ---------- Reactive Observation Streams ----------

    @Query("SELECT * FROM plans ORDER BY created_at ASC")
    fun observePlans(): Flow<List<PlanEntity>>

    @Query("SELECT * FROM occurrences ORDER BY due_date ASC, scheduled_date ASC, sequence ASC")
    fun observeOccurrences(): Flow<List<OccurrenceEntity>>

    @Query(
        """
        SELECT o.* FROM occurrences o
        WHERE o.disposition = 'OPEN'
          AND NOT EXISTS (SELECT 1 FROM transactions t WHERE t.occurrence_id = o.id)
        ORDER BY o.due_date ASC, o.scheduled_date ASC, o.sequence ASC
        """,
    )
    fun observePendingOccurrences(): Flow<List<OccurrenceEntity>>

    @Query("SELECT * FROM budgets ORDER BY effective_from ASC, created_at ASC")
    fun observeBudgets(): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM goals ORDER BY created_at ASC")
    fun observeGoals(): Flow<List<GoalEntity>>

    @Query("SELECT * FROM reservations ORDER BY created_at ASC")
    fun observeReservations(): Flow<List<ReservationEntity>>

    @Query("SELECT * FROM reservation_entries ORDER BY date ASC, created_at ASC")
    fun observeReservationEntries(): Flow<List<ReservationEntryEntity>>

    @Query(
        """
        SELECT r.id AS reservationId,
               COALESCE(SUM(e.delta_minor), 0) AS balanceMinor
        FROM reservations r
        LEFT JOIN reservation_entries e ON e.reservation_id = r.id
        GROUP BY r.id
        """,
    )
    fun observeReservationBalances(): Flow<List<ReservationBalanceRow>>

    // ---------- Incremental Point & Scope Queries ----------

    @Query("SELECT * FROM plans WHERE id = :id LIMIT 1")
    suspend fun getPlanById(id: String): PlanEntity?

    @Query(
        """
        SELECT * FROM plans
        WHERE active = 1 OR (end_date IS NOT NULL AND end_date >= :todayIso)
        ORDER BY created_at ASC
        """,
    )
    suspend fun getActiveOrFuturePlans(todayIso: String): List<PlanEntity>

    @Query("SELECT * FROM occurrences WHERE id = :id LIMIT 1")
    suspend fun getOccurrenceById(id: String): OccurrenceEntity?

    @Query("SELECT * FROM occurrences WHERE plan_id = :planId ORDER BY sequence ASC")
    suspend fun getOccurrencesByPlanId(planId: String): List<OccurrenceEntity>

    @Query("SELECT plan_id AS planId, sequence FROM occurrences")
    suspend fun getAllPlanSequences(): List<PlanSequenceRow>

    @Query(
        """
        SELECT o.* FROM occurrences o
        WHERE o.disposition = 'OPEN'
          AND NOT EXISTS (SELECT 1 FROM transactions t WHERE t.occurrence_id = o.id)
        ORDER BY o.due_date ASC, o.scheduled_date ASC, o.sequence ASC
        """,
    )
    suspend fun getPendingOccurrences(): List<OccurrenceEntity>

    @Query(
        """
        SELECT o.* FROM occurrences o
        WHERE o.plan_id = :planId
          AND o.disposition = 'OPEN'
          AND NOT EXISTS (SELECT 1 FROM transactions t WHERE t.occurrence_id = o.id)
        ORDER BY o.sequence ASC
        """,
    )
    suspend fun getPendingOccurrencesByPlanId(planId: String): List<OccurrenceEntity>

    @Query("SELECT * FROM budgets WHERE id = :id LIMIT 1")
    suspend fun getBudgetById(id: String): BudgetEntity?

    @Query(
        """
        SELECT * FROM budgets
        WHERE period = :period
          AND scope = :scope
          AND ((category_id IS NULL AND :categoryId IS NULL) OR category_id = :categoryId)
        ORDER BY effective_from ASC
        """,
    )
    suspend fun getBudgetsByDimension(
        period: BudgetPeriod,
        scope: BudgetScope,
        categoryId: String?,
    ): List<BudgetEntity>

    @Query("SELECT * FROM goals WHERE id = :id LIMIT 1")
    suspend fun getGoalById(id: String): GoalEntity?

    @Query("SELECT * FROM reservations WHERE id = :id LIMIT 1")
    suspend fun getReservationById(id: String): ReservationEntity?

    @Query(
        """
        SELECT * FROM reservations
        WHERE target_type = :targetType AND target_id = :targetId
        LIMIT 1
        """,
    )
    suspend fun getReservationByTarget(
        targetType: ReservationTargetType,
        targetId: String,
    ): ReservationEntity?

    @Query("SELECT COALESCE(SUM(delta_minor), 0) FROM reservation_entries WHERE reservation_id = :reservationId")
    suspend fun getReservationBalance(reservationId: String): Long

    @Query("SELECT COALESCE(SUM(delta_minor), 0) FROM reservation_entries")
    suspend fun getTotalReservedMinor(): Long

    @Query(
        """
        SELECT r.id AS reservationId,
               COALESCE(SUM(e.delta_minor), 0) AS balanceMinor
        FROM reservations r
        LEFT JOIN reservation_entries e ON e.reservation_id = r.id
        GROUP BY r.id
        """,
    )
    suspend fun getReservationBalances(): List<ReservationBalanceRow>

    @Query("SELECT * FROM reservation_entries WHERE reservation_id = :reservationId ORDER BY date ASC, created_at ASC")
    suspend fun getReservationEntriesByReservationId(reservationId: String): List<ReservationEntryEntity>

    @Query("SELECT * FROM reservation_entries WHERE transaction_id = :transactionId")
    suspend fun getReservationEntriesByTransactionId(transactionId: String): List<ReservationEntryEntity>

    @Query("DELETE FROM reservation_entries WHERE transaction_id = :transactionId")
    suspend fun deleteReservationEntriesByTransactionId(transactionId: String): Int

    @Query("SELECT COUNT(*) FROM reservation_entries WHERE reservation_id = :reservationId AND transaction_id IS NOT NULL")
    suspend fun countSpentEntriesForReservation(reservationId: String): Int

    @Query("DELETE FROM reservation_entries WHERE reservation_id = :reservationId AND transaction_id IS NULL")
    suspend fun deleteNonSpendReservationEntries(reservationId: String): Int

    @Query("DELETE FROM reservations WHERE id = :id")
    suspend fun deleteReservationById(id: String): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE goal_id = :goalId")
    suspend fun countTransactionsForGoal(goalId: String): Int

    @Query("DELETE FROM goals WHERE id = :id")
    suspend fun deleteGoalById(id: String): Int

    @Query("DELETE FROM budgets WHERE id = :id")
    suspend fun deleteBudgetById(id: String): Int

    // ---------- Incremental Upserts ----------

    @Upsert
    suspend fun upsertPlan(plan: PlanEntity)

    @Upsert
    suspend fun upsertOccurrence(occurrence: OccurrenceEntity)

    @Upsert
    suspend fun upsertOccurrences(occurrences: List<OccurrenceEntity>)

    @Upsert
    suspend fun upsertBudget(budget: BudgetEntity)

    @Upsert
    suspend fun upsertGoal(goal: GoalEntity)

    @Upsert
    suspend fun upsertReservation(reservation: ReservationEntity)

    @Upsert
    suspend fun upsertReservationEntry(entry: ReservationEntryEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertReservationEntry(entry: ReservationEntryEntity)

    // ---------- Live Reference Checks ----------

    @Query(
        """
        SELECT COUNT(*) FROM plans
        WHERE account_id = :accountId
          AND (active = 1 OR (end_date IS NOT NULL AND end_date >= :todayIso))
        """,
    )
    suspend fun countLivePlansForAccount(accountId: String, todayIso: String): Int

    @Query(
        """
        SELECT COUNT(*) FROM occurrences o
        WHERE o.account_id = :accountId
          AND o.disposition = 'OPEN'
          AND NOT EXISTS (SELECT 1 FROM transactions t WHERE t.occurrence_id = o.id)
        """,
    )
    suspend fun countPendingOccurrencesForAccount(accountId: String): Int

    @Query(
        """
        SELECT COUNT(*) FROM plans
        WHERE category_id = :categoryId
          AND (active = 1 OR (end_date IS NOT NULL AND end_date >= :todayIso))
        """,
    )
    suspend fun countLivePlansForCategory(categoryId: String, todayIso: String): Int

    @Query(
        """
        SELECT COUNT(*) FROM occurrences o
        WHERE o.category_id = :categoryId
          AND o.disposition = 'OPEN'
          AND NOT EXISTS (SELECT 1 FROM transactions t WHERE t.occurrence_id = o.id)
        """,
    )
    suspend fun countPendingOccurrencesForCategory(categoryId: String): Int

    @Query(
        """
        SELECT COUNT(*) FROM plans
        WHERE source_id = :sourceId
          AND (active = 1 OR (end_date IS NOT NULL AND end_date >= :todayIso))
        """,
    )
    suspend fun countLivePlansForSource(sourceId: String, todayIso: String): Int

    @Query(
        """
        SELECT COUNT(*) FROM occurrences o
        WHERE o.source_id = :sourceId
          AND o.disposition = 'OPEN'
          AND NOT EXISTS (SELECT 1 FROM transactions t WHERE t.occurrence_id = o.id)
        """,
    )
    suspend fun countPendingOccurrencesForSource(sourceId: String): Int

    // ---------- Bulk Read / Backup / Migration ----------

    @Query("SELECT * FROM plans ORDER BY created_at ASC")
    suspend fun getAllPlans(): List<PlanEntity>

    @Query("SELECT * FROM occurrences ORDER BY scheduled_date ASC, sequence ASC")
    suspend fun getAllOccurrences(): List<OccurrenceEntity>

    @Query("SELECT * FROM budgets ORDER BY effective_from ASC")
    suspend fun getAllBudgets(): List<BudgetEntity>

    @Query("SELECT * FROM goals ORDER BY created_at ASC")
    suspend fun getAllGoals(): List<GoalEntity>

    @Query("SELECT * FROM reservations ORDER BY created_at ASC")
    suspend fun getAllReservations(): List<ReservationEntity>

    @Query("SELECT * FROM reservation_entries ORDER BY date ASC, created_at ASC")
    suspend fun getAllReservationEntries(): List<ReservationEntryEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPlans(plans: List<PlanEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertOccurrences(occurrences: List<OccurrenceEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertBudgets(budgets: List<BudgetEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertGoals(goals: List<GoalEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertReservations(reservations: List<ReservationEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertReservationEntries(entries: List<ReservationEntryEntity>)

    @Query("DELETE FROM reservation_entries")
    suspend fun deleteAllReservationEntries()

    @Query("DELETE FROM reservations")
    suspend fun deleteAllReservations()

    @Query("DELETE FROM goals")
    suspend fun deleteAllGoals()

    @Query("DELETE FROM budgets")
    suspend fun deleteAllBudgets()

    @Query("DELETE FROM occurrences")
    suspend fun deleteAllOccurrences()

    @Query("DELETE FROM plans")
    suspend fun deleteAllPlans()

    @Query("SELECT COUNT(*) FROM plans WHERE account_id = :accountId")
    suspend fun countPlansByAccountId(accountId: String): Int

    @Query("SELECT COUNT(*) FROM occurrences WHERE account_id = :accountId")
    suspend fun countOccurrencesByAccountId(accountId: String): Int
}

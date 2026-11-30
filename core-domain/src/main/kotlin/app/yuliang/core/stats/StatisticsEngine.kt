package app.yuliang.core.stats

import app.yuliang.core.budget.BudgetShare
import app.yuliang.core.calendar.AccountingPeriod
import app.yuliang.core.ledger.BalanceCalculator
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.GoalStatus
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
import app.yuliang.core.planning.LedgerPlanningSnapshot
import app.yuliang.core.planning.PlanningEngine
import app.yuliang.core.planning.SavingsAdvice
import java.time.YearMonth

data class CategoryStat(
    val id: String,
    val name: String,
    val kind: CategoryKind,
    val amountMinor: Long,
    val ratio: Double,
)

data class MonthTrendPoint(
    val month: String,
    val startIso: String,
    val endIso: String,
    val incomeMinor: Long,
    val expenseMinor: Long,
) {
    val netMinor: Long get() = Money.safeAdd(incomeMinor, -expenseMinor)
}

data class AccountDistributionItem(
    val id: String,
    val name: String,
    val type: AccountType,
    val balanceMinor: Long,
    val archivedAt: Long?,
)

data class GoalProgressItem(
    val id: String,
    val name: String,
    val status: GoalStatus,
    val deadline: String?,
    val targetAmountMinor: Long,
    val reservedMinor: Long,
    val spentMinor: Long,
    val progressRatio: Double,
    val savingsAdvice: SavingsAdvice,
)

data class StatisticsReport(
    val month: String,
    val startIso: String,
    val endIso: String,
    val useAccountingCycle: Boolean,
    val incomeMinor: Long,
    val expenseMinor: Long,
    val trend: List<MonthTrendPoint>,
    val expenseCategories: List<CategoryStat>,
    val incomeCategories: List<CategoryStat>,
    val accounts: List<AccountDistributionItem>,
    val goals: List<GoalProgressItem>,
) {
    val netMinor: Long get() = Money.safeAdd(incomeMinor, -expenseMinor)
}

/**
 * M3 实际收支、分类占比、近 6 月趋势、账户分布与目标进度统计引擎（只读派生查询）。
 * 严格遵循 M3_RULES.md T16 与个人实际支出口径（扣除全额/部分退款及 AA 折算；转账/校正/开户/预留/计划不入收支）。
 */
object StatisticsEngine {

    private val MONTH_PATTERN = Regex("^\\d{4}-\\d{2}$")

    fun compute(
        snapshot: LedgerPlanningSnapshot,
        month: String,
        useAccountingCycle: Boolean = false,
        todayIso: String = app.yuliang.core.calendar.LedgerDate.todayIso(snapshot.timeZone),
    ): StatisticsReport {
        require(MONTH_PATTERN.matches(month)) { "月份格式须为 YYYY-MM: $month" }
        val anchorMonth = YearMonth.parse(month)
        val cycleStartDay = if (useAccountingCycle) snapshot.accountingCycleStartDay else 1
        val currentWindow = AccountingPeriod.forAnchorMonth(anchorMonth, cycleStartDay)
        val startIso = currentWindow.startIso
        val endIso = currentWindow.endIso

        // 先基于全量交易聚合部分退款（支持跨月退款抵扣原消费）
        val partialRefundMap = buildPartialRefundMap(snapshot.transactions)

        val currentTotals = computePeriodTotals(snapshot.transactions, partialRefundMap, startIso, endIso)

        // 近 6 个月收支趋势（含当期，过滤掉 1900 年之前的非法年份）
        val trend = (5 downTo 0).mapNotNull { offset ->
            val ym = anchorMonth.minusMonths(offset.toLong())
            if (ym.year < 1900) return@mapNotNull null
            val win = AccountingPeriod.forAnchorMonth(ym, cycleStartDay)
            val totals = computePeriodTotals(snapshot.transactions, partialRefundMap, win.startIso, win.endIso)
            MonthTrendPoint(
                month = ym.toString(),
                startIso = win.startIso,
                endIso = win.endIso,
                incomeMinor = totals.first,
                expenseMinor = totals.second,
            )
        }

        // 分类收支金额及占比（零分母严格返回 0.0）
        val expenseByCategory = HashMap<String, Long>()
        val incomeByCategory = HashMap<String, Long>()
        for (tx in snapshot.transactions) {
            if (tx.date < startIso || tx.date > endIso) continue
            val catId = tx.categoryId ?: continue
            when (tx.type) {
                TransactionType.EXPENSE -> {
                    val personal = BudgetShare.personalExpenseContribution(
                        amountMinor = tx.amountMinor,
                        refundMark = tx.refundMark,
                        refundedMinor = partialRefundMap.getOrDefault(tx.id, 0L),
                        aaShares = tx.aaShares,
                    )
                    expenseByCategory[catId] = Money.safeAdd(expenseByCategory.getOrDefault(catId, 0L), personal)
                }
                TransactionType.INCOME -> {
                    if (tx.refundMark != RefundMark.REFUND_INCOME) {
                        incomeByCategory[catId] = Money.safeAdd(incomeByCategory.getOrDefault(catId, 0L), tx.amountMinor)
                    }
                }
                TransactionType.TRANSFER, TransactionType.ADJUSTMENT -> Unit
            }
        }

        val expenseCategories = snapshot.categories
            .filter { it.kind == CategoryKind.EXPENSE }
            .map { c ->
                val amt = expenseByCategory.getOrDefault(c.id, 0L)
                CategoryStat(
                    id = c.id,
                    name = c.name,
                    kind = CategoryKind.EXPENSE,
                    amountMinor = amt,
                    ratio = if (currentTotals.second > 0L) amt.toDouble() / currentTotals.second.toDouble() else 0.0,
                )
            }
            .sortedWith(compareByDescending<CategoryStat> { it.amountMinor }.thenBy { it.name })

        val incomeCategories = snapshot.categories
            .filter { it.kind == CategoryKind.INCOME }
            .map { c ->
                val amt = incomeByCategory.getOrDefault(c.id, 0L)
                CategoryStat(
                    id = c.id,
                    name = c.name,
                    kind = CategoryKind.INCOME,
                    amountMinor = amt,
                    ratio = if (currentTotals.first > 0L) amt.toDouble() / currentTotals.first.toDouble() else 0.0,
                )
            }
            .sortedWith(compareByDescending<CategoryStat> { it.amountMinor }.thenBy { it.name })

        // 账户分布（来源 balances，含负数与归档账户）
        val balancesMap = BalanceCalculator.computeAccountBalances(snapshot.accounts, snapshot.transactions)
        val accounts = snapshot.accounts.map { a ->
            AccountDistributionItem(
                id = a.id,
                name = a.name,
                type = a.type,
                balanceMinor = balancesMap.getValue(a.id),
                archivedAt = a.archivedAt,
            )
        }

        // 目标进度（当前预留、目标额、关联实际累计支出）
        val resBalances = PlanningEngine.allReservationBalances(snapshot.reservationEntries)
        val goalResByGoalId = snapshot.reservations
            .filter { it.targetType == ReservationTargetType.GOAL && it.targetId != null }
            .associateBy { it.targetId!! }
        val spentByGoalId = HashMap<String, Long>()
        for (tx in snapshot.transactions) {
            if (tx.type == TransactionType.EXPENSE && tx.goalId != null) {
                val personal = BudgetShare.personalExpenseContribution(
                    amountMinor = tx.amountMinor,
                    refundMark = tx.refundMark,
                    refundedMinor = partialRefundMap.getOrDefault(tx.id, 0L),
                    aaShares = tx.aaShares,
                )
                spentByGoalId[tx.goalId] = Money.safeAdd(spentByGoalId.getOrDefault(tx.goalId, 0L), personal)
            }
        }
        val goals = snapshot.goals.map { g ->
            val resId = goalResByGoalId[g.id]?.id
            val reserved = if (resId != null) resBalances.getOrDefault(resId, 0L) else 0L
            val spent = spentByGoalId.getOrDefault(g.id, 0L)
            val ratio = if (g.targetAmountMinor > 0L) {
                (reserved.toDouble() / g.targetAmountMinor.toDouble()).coerceAtLeast(0.0)
            } else {
                0.0
            }
            GoalProgressItem(
                id = g.id,
                name = g.name,
                status = g.status,
                deadline = g.deadline,
                targetAmountMinor = g.targetAmountMinor,
                reservedMinor = reserved,
                spentMinor = spent,
                progressRatio = ratio,
                savingsAdvice = PlanningEngine.computeSavingsAdvice(
                    targetMinor = g.targetAmountMinor,
                    currentMinor = reserved,
                    deadline = g.deadline,
                    todayIso = todayIso,
                ),
            )
        }

        return StatisticsReport(
            month = month,
            startIso = startIso,
            endIso = endIso,
            useAccountingCycle = useAccountingCycle,
            incomeMinor = currentTotals.first,
            expenseMinor = currentTotals.second,
            trend = trend,
            expenseCategories = expenseCategories,
            incomeCategories = incomeCategories,
            accounts = accounts,
            goals = goals,
        )
    }

    private fun buildPartialRefundMap(transactions: List<TransactionSnapshot>): Map<String, Long> {
        val map = HashMap<String, Long>()
        for (tx in transactions) {
            if (tx.type == TransactionType.INCOME &&
                tx.refundMark == RefundMark.REFUND_INCOME &&
                tx.refundOfTxId != null
            ) {
                map[tx.refundOfTxId] = Money.safeAdd(map.getOrDefault(tx.refundOfTxId, 0L), tx.amountMinor)
            }
        }
        return map
    }

    private fun computePeriodTotals(
        transactions: List<TransactionSnapshot>,
        partialRefundMap: Map<String, Long>,
        startIso: String,
        endIso: String,
    ): Pair<Long, Long> {
        var income = 0L
        var expense = 0L
        for (tx in transactions) {
            if (tx.date < startIso || tx.date > endIso) continue
            when (tx.type) {
                TransactionType.INCOME -> {
                    if (tx.refundMark != RefundMark.REFUND_INCOME) {
                        income = Money.safeAdd(income, tx.amountMinor)
                    }
                }
                TransactionType.EXPENSE -> {
                    val personal = BudgetShare.personalExpenseContribution(
                        amountMinor = tx.amountMinor,
                        refundMark = tx.refundMark,
                        refundedMinor = partialRefundMap.getOrDefault(tx.id, 0L),
                        aaShares = tx.aaShares,
                    )
                    expense = Money.safeAdd(expense, personal)
                }
                TransactionType.TRANSFER, TransactionType.ADJUSTMENT -> Unit
            }
        }
        return income to expense
    }
}

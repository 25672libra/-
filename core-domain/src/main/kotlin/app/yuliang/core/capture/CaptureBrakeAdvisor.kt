package app.yuliang.core.capture

import app.yuliang.core.budget.BudgetPaceEngine
import app.yuliang.core.budget.BudgetShare
import app.yuliang.core.calendar.AccountingPeriod
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.ledger.BalanceCalculator
import app.yuliang.core.model.BudgetMode
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
import app.yuliang.core.planning.LedgerPlanningSnapshot
import app.yuliang.core.planning.PlanningEngine

enum class BrakeSeverity {
    SAFE,
    CAUTION,
    WARNING,
    DANGER,
}

data class CaptureBrakeAdvice(
    val todayRemainingMinor: Long?,
    val paceLevel: BudgetPaceEngine.PaceLevel?,
    val availableAfterCommitmentsMinor: Long,
    val upcomingUncoveredBillsMinor: Long,
    val severity: BrakeSeverity,
    val headline: String,
    val summaryLine: String,
)

/**
 * 自动记账实时刹车建议引擎（纯 JVM、无副作用）：
 * - 对未正式入账的 CREATED_PENDING 支出进行单次预扣，对已入账的 AUTO_POSTED 直接复用快照防重复扣减；
 * - 联合 BudgetPaceEngine（本日剩余/账期预算节奏）与 PlanningEngine（30 天承诺后余量）生成刹车分级与短文案。
 */
object CaptureBrakeAdvisor {

    const val COMMITMENT_HORIZON_DAYS: Long = 30L

    fun evaluate(
        parsed: ParsedCapture,
        alreadyPosted: Boolean,
        snapshot: LedgerPlanningSnapshot,
        budgetMode: BudgetMode,
        monthlyBudgetMinor: Long,
        dailyBudgetMinor: Long,
        todayIso: String,
    ): CaptureBrakeAdvice {
        val today = LedgerDate.parse(todayIso)
        val period = AccountingPeriod.forDate(today, snapshot.accountingCycleStartDay)

        val balances = BalanceCalculator.computeAccountBalances(snapshot.accounts, snapshot.transactions)
        val totalBalanceMinor = BalanceCalculator.computeTotalBalance(balances)

        val pendingExpenseDelta = if (!alreadyPosted && parsed.type == TransactionType.EXPENSE) {
            parsed.amountMinor
        } else {
            0L
        }

        val periodTxs = snapshot.transactions.filter { it.date >= period.startIso && it.date <= period.endIso }
        val periodSummary = BudgetShare.summarizeExpenses(periodTxs)
        val todaySummary = BudgetShare.summarizeExpenses(periodTxs.filter { it.date == todayIso })

        val effectivePeriodSpent = Money.safeAdd(periodSummary.budgetExpenseMinor, pendingExpenseDelta)
        val effectiveTodaySpent = Money.safeAdd(todaySummary.budgetExpenseMinor, pendingExpenseDelta)

        val pace = BudgetPaceEngine.compute(
            mode = budgetMode,
            monthlyBudgetMinor = monthlyBudgetMinor,
            dailyBudgetMinor = dailyBudgetMinor,
            periodSpentMinor = effectivePeriodSpent,
            todaySpentMinor = effectiveTodaySpent,
            today = today,
            period = period,
        )

        val commitEndIso = LedgerDate.format(today.plusDays(COMMITMENT_HORIZON_DAYS - 1L))
        val commitments = PlanningEngine.computeCommitments(
            snapshot = snapshot,
            totalBalanceMinor = totalBalanceMinor,
            startIso = todayIso,
            endIso = commitEndIso,
        )
        val availableAfterCommitments = if (pendingExpenseDelta > 0L) {
            Money.safeAdd(commitments.availableAfterCommitmentsMinor, -pendingExpenseDelta)
        } else {
            commitments.availableAfterCommitmentsMinor
        }

        val severity = if (parsed.type == TransactionType.INCOME) {
            if (availableAfterCommitments < 0L) BrakeSeverity.CAUTION else BrakeSeverity.SAFE
        } else {
            when {
                availableAfterCommitments < 0L ||
                    pace?.paceLevel == BudgetPaceEngine.PaceLevel.OVER_BUDGET -> BrakeSeverity.DANGER
                (pace != null && pace.todayRemainingMinor < 0L) ||
                    pace?.paceLevel == BudgetPaceEngine.PaceLevel.TIGHT -> BrakeSeverity.WARNING
                pace?.paceLevel == BudgetPaceEngine.PaceLevel.WATCH -> BrakeSeverity.CAUTION
                else -> BrakeSeverity.SAFE
            }
        }

        val headline = if (parsed.type == TransactionType.INCOME) {
            "入账后余量参考"
        } else {
            when (severity) {
                BrakeSeverity.DANGER -> {
                    if (availableAfterCommitments < 0L) "刹车预警：承诺余量不足" else "刹车预警：本期预算超支"
                }
                BrakeSeverity.WARNING -> {
                    if (pace != null && pace.todayRemainingMinor < 0L) "刹车提醒：今日额度已超支" else "注意节流：今日额度已偏紧"
                }
                BrakeSeverity.CAUTION -> "节奏偏快，留意余量"
                BrakeSeverity.SAFE -> "余量充足，安心消费"
            }
        }

        val commitPart = "30天承诺余量 ${Money.formatYuan(availableAfterCommitments, withSymbol = true)}"
        val summaryLine = if (pace != null) {
            val todayRem = pace.todayRemainingMinor
            val todayPart = if (todayRem >= 0L) {
                "本日剩余 ${Money.formatYuan(todayRem, withSymbol = true)}"
            } else {
                "今日已超 ${Money.formatYuan(-todayRem, withSymbol = true)}"
            }
            "$todayPart · $commitPart"
        } else {
            commitPart
        }

        return CaptureBrakeAdvice(
            todayRemainingMinor = pace?.todayRemainingMinor,
            paceLevel = pace?.paceLevel,
            availableAfterCommitmentsMinor = availableAfterCommitments,
            upcomingUncoveredBillsMinor = commitments.uncoveredBillsMinor,
            severity = severity,
            headline = headline,
            summaryLine = summaryLine,
        )
    }
}

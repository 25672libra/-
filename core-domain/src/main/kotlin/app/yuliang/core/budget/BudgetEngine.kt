package app.yuliang.core.budget

import app.yuliang.core.calendar.AccountingPeriod
import app.yuliang.core.model.BudgetMode
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
import java.time.LocalDate

/**
 * 个人实际支出与预算支出的三口径折算规则：
 * - AA 支出按人数 n (2..99) 逐笔四舍五入折算到分：(m + n/2) / n
 * - 已全额退款支出对实际支出与预算消耗均贡献 0
 * - 部分退款支出先扣减已关联退款额再折算 AA
 * - 「不计入预算」的支出仍计入个人实际支出，但预算消耗贡献 0
 */
object BudgetShare {
    const val MIN_AA_SHARES = 2
    const val MAX_AA_SHARES = 99
    const val MAX_RATIO_BPS = 9_999

    fun requireValidAaShares(aaShares: Int) {
        require(aaShares == 0 || aaShares in MIN_AA_SHARES..MAX_AA_SHARES) {
            "AA 人数须为 0（未开启）或 $MIN_AA_SHARES..$MAX_AA_SHARES"
        }
    }

    fun aaPersonalAmount(amountMinor: Long, aaShares: Int): Long {
        require(amountMinor >= 0L) { "金额不能为负" }
        requireValidAaShares(aaShares)
        if (aaShares < MIN_AA_SHARES) return amountMinor
        return (amountMinor + aaShares / 2L) / aaShares
    }

    fun personalExpenseContribution(
        amountMinor: Long,
        refundMark: RefundMark = RefundMark.NONE,
        refundedMinor: Long = 0L,
        aaShares: Int = 0,
    ): Long {
        require(amountMinor >= 0L && refundedMinor >= 0L) { "金额不能为负" }
        return when (refundMark) {
            RefundMark.REFUNDED_EXPENSE -> 0L
            RefundMark.PARTIAL_REFUNDED_EXPENSE -> {
                val net = (amountMinor - refundedMinor).coerceAtLeast(0L)
                aaPersonalAmount(net, aaShares)
            }
            RefundMark.NONE, RefundMark.REFUND_INCOME -> aaPersonalAmount(amountMinor, aaShares)
        }
    }

    fun budgetExpenseContribution(
        amountMinor: Long,
        refundMark: RefundMark = RefundMark.NONE,
        refundedMinor: Long = 0L,
        aaShares: Int = 0,
        budgetExcluded: Boolean = false,
    ): Long {
        if (budgetExcluded) return 0L
        return personalExpenseContribution(amountMinor, refundMark, refundedMinor, aaShares)
    }

    /** 汇总一组流水中的账面支出、个人实际支出与计入预算支出（自动识别 refundOfTxId 部分退款） */
    data class ExpenseSummary(
        val faceExpenseMinor: Long,
        val personalExpenseMinor: Long,
        val budgetExpenseMinor: Long,
    )

    fun summarizeExpenses(transactions: List<TransactionSnapshot>): ExpenseSummary {
        val partialRefundMap = HashMap<String, Long>()
        for (tx in transactions) {
            if (tx.type == TransactionType.INCOME &&
                tx.refundMark == RefundMark.REFUND_INCOME &&
                tx.refundOfTxId != null
            ) {
                partialRefundMap[tx.refundOfTxId] = Money.safeAdd(
                    partialRefundMap.getOrDefault(tx.refundOfTxId, 0L),
                    tx.amountMinor,
                )
            }
        }
        var face = 0L
        var personal = 0L
        var budget = 0L
        for (tx in transactions) {
            if (tx.type != TransactionType.EXPENSE) continue
            face = Money.safeAdd(face, tx.amountMinor)
            val refunded = partialRefundMap.getOrDefault(tx.id, 0L)
            val personalPart = personalExpenseContribution(
                amountMinor = tx.amountMinor,
                refundMark = tx.refundMark,
                refundedMinor = refunded,
                aaShares = tx.aaShares,
            )
            val budgetPart = if (tx.budgetExcluded) 0L else personalPart
            personal = Money.safeAdd(personal, personalPart)
            budget = Money.safeAdd(budget, budgetPart)
        }
        return ExpenseSummary(face, personal, budget)
    }

    /** 万分比（100 = 1%）转分类预算分值 */
    fun ratioBpsToMinor(monthlyBudgetMinor: Long, ratioBps: Int): Long {
        require(monthlyBudgetMinor >= 0L) { "月预算不能为负" }
        require(ratioBps in 0..MAX_RATIO_BPS) { "万分比须在 0..$MAX_RATIO_BPS" }
        return (monthlyBudgetMinor * ratioBps.toLong() + 5_000L) / 10_000L
    }

    /** 分类预算分值转万分比 */
    fun minorToRatioBps(categoryMinor: Long, monthlyBudgetMinor: Long): Int {
        if (monthlyBudgetMinor <= 0L || categoryMinor <= 0L) return 0
        val raw = (categoryMinor * 10_000L + monthlyBudgetMinor / 2L) / monthlyBudgetMinor
        return raw.coerceIn(0L, MAX_RATIO_BPS.toLong()).toInt()
    }
}

/**
 * 动态预算节奏引擎：
 * 用「剩余预算比例」实时对照「剩余时间比例」计算绿 / 黄 / 红档位，
 * 并推导当日建议限额与实时「本日剩余」。
 */
object BudgetPaceEngine {
    enum class PaceLevel { COMFORTABLE, WATCH, TIGHT, OVER_BUDGET }

    data class PaceThresholds(
        val comfortableAbove: Float,
        val tightBelow: Float,
    )

    data class PaceSnapshot(
        val effectiveBudgetMinor: Long,
        val spentMinor: Long,
        val remainingMinor: Long,
        val remainingRatio: Float,
        val spentRatio: Float,
        val daysRemaining: Int,
        val totalDays: Int,
        val thresholds: PaceThresholds,
        val paceLevel: PaceLevel,
        val alertIntensity: Float,
        val suggestedDailyMinor: Long,
        val todaySpentMinor: Long,
        val todayRemainingMinor: Long,
    )

    fun thresholds(daysRemaining: Int, totalDays: Int): PaceThresholds {
        val d = totalDays.coerceAtLeast(1).toFloat()
        return PaceThresholds(
            comfortableAbove = (daysRemaining - 1).coerceAtLeast(0) / d,
            tightBelow = (daysRemaining / 2f) / d,
        )
    }

    fun paceLevel(remainingRatio: Float, thresholds: PaceThresholds): PaceLevel = when {
        remainingRatio < 0f -> PaceLevel.OVER_BUDGET
        remainingRatio > thresholds.comfortableAbove -> PaceLevel.COMFORTABLE
        remainingRatio >= thresholds.tightBelow -> PaceLevel.WATCH
        else -> PaceLevel.TIGHT
    }

    /** 跌破偏紧线后的视觉告警强度 0..1（超支 30% 封顶 1.0） */
    fun alertIntensity(remainingRatio: Float, tightBelow: Float): Float =
        ((tightBelow - remainingRatio) / (tightBelow + 0.3f)).coerceIn(0f, 1f)

    fun compute(
        mode: BudgetMode,
        monthlyBudgetMinor: Long,
        dailyBudgetMinor: Long,
        periodSpentMinor: Long,
        todaySpentMinor: Long,
        today: LocalDate,
        period: AccountingPeriod.Window,
    ): PaceSnapshot? {
        val effectiveBudget = when (mode) {
            BudgetMode.MONTHLY -> monthlyBudgetMinor
            BudgetMode.DAILY -> dailyBudgetMinor * period.totalDays.toLong()
        }
        if (effectiveBudget <= 0L) return null

        val daysLeft = period.daysRemainingInclusive(today)
        val remaining = effectiveBudget - periodSpentMinor
        val remainingRatio = (remaining.toDouble() / effectiveBudget.toDouble()).toFloat()
        val spentRatio = (periodSpentMinor.toDouble() / effectiveBudget.toDouble()).toFloat()
        val thresholds = thresholds(daysLeft, period.totalDays)
        val level = paceLevel(remainingRatio, thresholds)
        val suggestedDaily = when (mode) {
            BudgetMode.DAILY -> dailyBudgetMinor
            BudgetMode.MONTHLY -> if (remaining > 0L) remaining / daysLeft.toLong() else 0L
        }

        return PaceSnapshot(
            effectiveBudgetMinor = effectiveBudget,
            spentMinor = periodSpentMinor,
            remainingMinor = remaining,
            remainingRatio = remainingRatio,
            spentRatio = spentRatio,
            daysRemaining = daysLeft,
            totalDays = period.totalDays,
            thresholds = thresholds,
            paceLevel = level,
            alertIntensity = alertIntensity(remainingRatio, thresholds.tightBelow),
            suggestedDailyMinor = suggestedDaily,
            todaySpentMinor = todaySpentMinor,
            todayRemainingMinor = suggestedDaily - todaySpentMinor,
        )
    }
}

package app.yuliang.core.forecast

import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.ledger.BalanceCalculator
import app.yuliang.core.model.BudgetPeriod
import app.yuliang.core.model.BudgetScope
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.money.Money
import app.yuliang.core.planning.LedgerPlanningSnapshot
import app.yuliang.core.planning.PlanningEngine

data class ForecastOptions(
    val days: Int = 30,
    val includeIncome: Boolean = true,
    val includeDailyBudget: Boolean = false,
)

data class PurchaseSimulation(
    val amountMinor: Long,
    val date: String,
    val accountId: String,
    val categoryId: String? = null,
    val reservationId: String? = null,
    val usedMinor: Long = 0L,
    val goalId: String? = null,
)

enum class ForecastEventKind {
    INCOME,
    BILL,
    DAILY_BUDGET,
    PURCHASE,
}

data class ForecastEvent(
    val id: String,
    val date: String,
    val kind: ForecastEventKind,
    val name: String,
    val amountMinor: Long,
    val accountId: String? = null,
    val categoryId: String? = null,
    val occurrenceId: String? = null,
    val originalDueDate: String? = null,
    val reservationId: String? = null,
    val usedMinor: Long = 0L,
) {
    val isUnassigned: Boolean get() = accountId == null
}

data class ForecastLow(
    val date: String,
    val amountMinor: Long,
)

data class ForecastGap(
    val date: String,
    val eventId: String,
    val name: String,
    val cashMinor: Long,
    val freeMinor: Long,
    val accountMinor: Long? = null,
)

data class ForecastDay(
    val date: String,
    val cashMinor: Long,
    val reservedMinor: Long,
    val freeMinor: Long,
    val lowCashMinor: Long,
    val lowFreeMinor: Long,
    val accounts: Map<String, Long>,
    val accountLows: Map<String, Long>,
)

data class ForecastResult(
    val start: String,
    val end: String,
    val initialCashMinor: Long,
    val initialReservedMinor: Long,
    val events: List<ForecastEvent>,
    val days: List<ForecastDay>,
    val lowCash: ForecastLow,
    val lowFree: ForecastLow,
    val accountLows: Map<String, ForecastLow>,
    val unassigned: List<ForecastEvent>,
    val overdueIncomeIds: List<String>,
    val reservationBalances: Map<String, Long>,
    val gaps: List<ForecastGap>,
) {
    val hasIncompleteAccountForecast: Boolean get() = unassigned.isNotEmpty()
    val hasFreeGap: Boolean get() = lowFree.amountMinor < 0L
    val hasCashGap: Boolean get() = lowCash.amountMinor < 0L
}

data class BudgetImpact(
    val budgetId: String,
    val period: BudgetPeriod,
    val categoryId: String?,
    val monthOrDay: String,
    val limitMinor: Long,
    val actualMinor: Long,
    val actualRemainingMinor: Long,
    val baselineMinor: Long,
    val simulatedMinor: Long,
    val differenceMinor: Long,
    val baselineRemainingMinor: Long,
    val simulatedRemainingMinor: Long,
    val coveredFrom: String,
    val coveredTo: String,
    val partial: Boolean,
) {
    val coverageLabel: String
        get() = if (partial) "部分月份，未覆盖日期未估计（$coveredFrom ~ $coveredTo）" else "完整覆盖（$coveredFrom ~ $coveredTo）"
}

/**
 * M3 30/90 天逐日现金流预测与单件购买模拟引擎（纯只读，不修改输入快照、不写库、不写回执）。
 * 严格遵循 M3_RULES.md T14 与 T15 契约。
 */
object ForecastEngine {

    val SUPPORTED_DAYS: Set<Int> = setOf(30, 90)
    const val PARTIAL_MONTH_NOTE = "部分月份，未覆盖日期未估计"

    fun validatePurchase(
        snapshot: LedgerPlanningSnapshot,
        purchase: PurchaseSimulation,
        startIso: String,
        endIso: String,
    ) {
        Money.requirePositiveMinor(purchase.amountMinor)
        LedgerDate.parse(purchase.date)
        require(purchase.date in startIso..endIso) { "购买日期须在今天至预测末日" }

        val acc = snapshot.accounts.find { it.id == purchase.accountId && it.archivedAt == null }
        require(acc != null) { "支付账户不可用" }

        if (purchase.categoryId != null) {
            val cat = snapshot.categories.find {
                it.id == purchase.categoryId && it.kind == CategoryKind.EXPENSE && it.archivedAt == null
            }
            require(cat != null) { "购买分类不可用" }
        }

        require(purchase.usedMinor in 0L..purchase.amountMinor) { "专款使用金额无效" }
        val res = purchase.reservationId?.let { id -> snapshot.reservations.find { it.id == id } }
        if (purchase.reservationId != null) {
            if (res == null ||
                res.archivedAt != null ||
                res.targetType == ReservationTargetType.OCCURRENCE ||
                (res.targetType == ReservationTargetType.GOAL && res.targetId != purchase.goalId)
            ) {
                throw IllegalArgumentException("普通购买仅使用匹配目标或自由专款")
            }
        }
        val availableRes = if (res != null) PlanningEngine.reservationBalance(snapshot.reservationEntries, res.id) else 0L
        require(purchase.usedMinor <= availableRes) { "专款不足或目标不匹配" }
        if (purchase.goalId != null) {
            require(res != null && res.targetType == ReservationTargetType.GOAL && res.targetId == purchase.goalId) {
                "专款不足或目标不匹配"
            }
        }
    }

    fun canConvertPurchaseToRealExpense(
        purchase: PurchaseSimulation?,
        todayIso: String,
    ): Boolean = purchase != null && purchase.date == todayIso && !purchase.categoryId.isNullOrBlank()

    fun forecast(
        snapshot: LedgerPlanningSnapshot,
        options: ForecastOptions,
        purchase: PurchaseSimulation? = null,
        startIso: String = LedgerDate.todayIso(snapshot.timeZone),
    ): ForecastResult {
        LedgerDate.parse(startIso)
        require(options.days in SUPPORTED_DAYS) { "预测范围须为 30 或 90 天" }
        val endIso = LedgerDate.addDays(startIso, options.days.toLong() - 1L)
        if (purchase != null) {
            validatePurchase(snapshot, purchase, startIso, endIso)
        }

        val settledIds = PlanningEngine.settledOccurrenceIds(snapshot.transactions)
        val resBalances = PlanningEngine.allReservationBalances(snapshot.reservationEntries)
        val billResByOcc = snapshot.reservations
            .filter { it.targetType == ReservationTargetType.OCCURRENCE && it.targetId != null }
            .associateBy { it.targetId!! }

        val events = ArrayList<ForecastEvent>()
        val overdueIncomeIds = ArrayList<String>()

        for (occ in snapshot.occurrences) {
            if (!PlanningEngine.isPending(occ, settledIds)) continue
            if (occ.kind == PlanKind.INCOME && occ.dueDate < startIso) {
                overdueIncomeIds.add(occ.id)
                continue
            }
            if (occ.dueDate > endIso) continue
            if (occ.kind == PlanKind.INCOME && !options.includeIncome) continue

            val eventKind = if (occ.kind == PlanKind.INCOME) ForecastEventKind.INCOME else ForecastEventKind.BILL
            val billRes = if (occ.kind == PlanKind.BILL) billResByOcc[occ.id] else null
            val usedMinor = if (billRes != null) {
                minOf(occ.expectedAmountMinor, resBalances.getOrDefault(billRes.id, 0L).coerceAtLeast(0L))
            } else {
                0L
            }
            events.add(
                ForecastEvent(
                    id = "occurrence:${occ.id}",
                    date = if (occ.dueDate < startIso) startIso else occ.dueDate,
                    kind = eventKind,
                    name = occ.nameSnapshot,
                    amountMinor = occ.expectedAmountMinor,
                    accountId = occ.accountId,
                    categoryId = occ.categoryId,
                    occurrenceId = occ.id,
                    originalDueDate = occ.dueDate,
                    reservationId = billRes?.id,
                    usedMinor = usedMinor,
                ),
            )
        }

        if (purchase != null) {
            events.add(
                ForecastEvent(
                    id = "simulation:purchase",
                    date = purchase.date,
                    kind = ForecastEventKind.PURCHASE,
                    name = "模拟购买",
                    amountMinor = purchase.amountMinor,
                    accountId = purchase.accountId,
                    categoryId = purchase.categoryId,
                    reservationId = purchase.reservationId,
                    usedMinor = purchase.usedMinor,
                ),
            )
        }

        if (options.includeDailyBudget) {
            val dailyCategoryBudgets = snapshot.budgets.filter {
                it.period == BudgetPeriod.DAILY && it.scope == BudgetScope.CATEGORY
            }
            for (n in 0 until options.days) {
                val date = LedgerDate.addDays(startIso, n.toLong())
                for (b in dailyCategoryBudgets) {
                    if (!isBudgetActiveOn(b.effectiveFrom, b.effectiveTo, date)) continue
                    var known = 0L
                    for (e in events) {
                        if (e.date == date && e.kind != ForecastEventKind.INCOME && e.categoryId == b.categoryId) {
                            known = Money.safeAdd(known, e.amountMinor)
                        }
                    }
                    val actual = if (date == startIso) {
                        PlanningEngine.budgetUsed(snapshot.transactions, b, date, snapshot.accountingCycleStartDay)
                    } else {
                        0L
                    }
                    val assumed = (b.amountMinor - actual - known).coerceAtLeast(0L)
                    if (assumed > 0L) {
                        events.add(
                            ForecastEvent(
                                id = "budget:${b.id}:$date",
                                date = date,
                                kind = ForecastEventKind.DAILY_BUDGET,
                                name = "每日分类预算假设",
                                amountMinor = assumed,
                                accountId = null,
                                categoryId = b.categoryId,
                                usedMinor = 0L,
                            ),
                        )
                    }
                }
            }
        }

        // 同日排序：支出类先于收入类，按 id 稳定排序
        events.sortWith(
            compareBy<ForecastEvent> { it.date }
                .thenBy { if (it.kind == ForecastEventKind.INCOME) 1 else 0 }
                .thenBy { it.id },
        )

        val accountBalances = BalanceCalculator.computeAccountBalances(
            snapshot.accounts,
            snapshot.transactions,
        ).toMutableMap()
        var cash = BalanceCalculator.computeTotalBalance(accountBalances)
        val initialCashMinor = cash

        val remainingRes = LinkedHashMap<String, Long>(snapshot.reservations.size)
        for (res in snapshot.reservations) {
            remainingRes[res.id] = resBalances.getOrDefault(res.id, 0L)
        }
        var totalReserve = Money.safeSum(remainingRes.values)
        val initialReservedMinor = totalReserve

        val accountLows = LinkedHashMap<String, ForecastLow>(accountBalances.size)
        for ((id, bal) in accountBalances) {
            accountLows[id] = ForecastLow(date = startIso, amountMinor = bal)
        }
        var lowCash = ForecastLow(date = startIso, amountMinor = cash)
        var lowFree = ForecastLow(date = startIso, amountMinor = Money.safeAdd(cash, -totalReserve))

        val eventsByDate = events.groupBy { it.date }
        val days = ArrayList<ForecastDay>(options.days)
        val gaps = ArrayList<ForecastGap>()

        for (n in 0 until options.days) {
            val date = LedgerDate.addDays(startIso, n.toLong())
            var dayLowCash = cash
            var dayLowFree = Money.safeAdd(cash, -totalReserve)
            val dayAccountLows = HashMap<String, Long>(accountBalances)

            for (e in eventsByDate[date].orEmpty()) {
                val delta = if (e.kind == ForecastEventKind.INCOME) e.amountMinor else -e.amountMinor
                cash = Money.safeAdd(cash, delta)
                if (e.reservationId != null && e.usedMinor != 0L) {
                    val currentRes = remainingRes.getOrDefault(e.reservationId, 0L)
                    remainingRes[e.reservationId] = Money.safeAdd(currentRes, -e.usedMinor)
                    totalReserve = Money.safeAdd(totalReserve, -e.usedMinor)
                }
                val accBalAfter = if (e.accountId != null) {
                    val nextAcc = Money.safeAdd(accountBalances.getValue(e.accountId), delta)
                    accountBalances[e.accountId] = nextAcc
                    dayAccountLows[e.accountId] = minOf(dayAccountLows.getValue(e.accountId), nextAcc)
                    nextAcc
                } else {
                    null
                }
                val free = Money.safeAdd(cash, -totalReserve)
                dayLowCash = minOf(dayLowCash, cash)
                dayLowFree = minOf(dayLowFree, free)

                if (e.kind != ForecastEventKind.INCOME &&
                    (cash < 0L || free < 0L || (accBalAfter != null && accBalAfter < 0L))
                ) {
                    gaps.add(
                        ForecastGap(
                            date = date,
                            eventId = e.id,
                            name = e.name,
                            cashMinor = cash,
                            freeMinor = free,
                            accountMinor = accBalAfter,
                        ),
                    )
                }
            }

            if (dayLowCash < lowCash.amountMinor) {
                lowCash = ForecastLow(date = date, amountMinor = dayLowCash)
            }
            if (dayLowFree < lowFree.amountMinor) {
                lowFree = ForecastLow(date = date, amountMinor = dayLowFree)
            }
            for ((id, low) in dayAccountLows) {
                if (low < accountLows.getValue(id).amountMinor) {
                    accountLows[id] = ForecastLow(date = date, amountMinor = low)
                }
            }

            days.add(
                ForecastDay(
                    date = date,
                    cashMinor = cash,
                    reservedMinor = totalReserve,
                    freeMinor = Money.safeAdd(cash, -totalReserve),
                    lowCashMinor = dayLowCash,
                    lowFreeMinor = dayLowFree,
                    accounts = HashMap(accountBalances),
                    accountLows = dayAccountLows,
                ),
            )
        }

        return ForecastResult(
            start = startIso,
            end = endIso,
            initialCashMinor = initialCashMinor,
            initialReservedMinor = initialReservedMinor,
            events = events,
            days = days,
            lowCash = lowCash,
            lowFree = lowFree,
            accountLows = accountLows,
            unassigned = events.filter { it.accountId == null },
            overdueIncomeIds = overdueIncomeIds,
            reservationBalances = remainingRes,
            gaps = gaps,
        )
    }

    /**
     * 统一三栏预算对比：
     * - 实际使用/剩余（仅真实 EXPENSE）
     * - 基准预计使用（真实 EXPENSE + 窗口内共享基准事件）
     * - 购买后预计使用（真实 EXPENSE + 模拟事件清单，自动合并重算后的 dailyBudget）
     */
    fun computeBudgetImpacts(
        snapshot: LedgerPlanningSnapshot,
        base: ForecastResult,
        simulated: ForecastResult,
        purchaseDate: String = base.start,
    ): List<BudgetImpact> {
        val result = ArrayList<BudgetImpact>()
        val monthStarts = base.days.map { it.date.substring(0, 7) + "-01" }.distinct()

        for (b in snapshot.budgets) {
            val windows = if (b.period == BudgetPeriod.MONTHLY) monthStarts else listOf(purchaseDate)
            for (at in windows) {
                val (winStart, winEnd) = if (b.period == BudgetPeriod.MONTHLY) {
                    LedgerDate.monthWindow(at)
                } else {
                    at to at
                }
                if (!overlapsBudget(b.effectiveFrom, b.effectiveTo, winStart, winEnd)) continue
                val coveredFrom = maxOf(winStart, base.start)
                val coveredTo = minOf(winEnd, base.end)
                if (coveredFrom > coveredTo) continue

                val actualMinor = PlanningEngine.budgetUsed(snapshot.transactions, b, at, accountingCycleStartDay = 1)
                val baselineProjected = sumProjected(base, b, winStart, winEnd, actualMinor)
                val simulatedProjected = sumProjected(simulated, b, winStart, winEnd, actualMinor)
                val partial = coveredTo < winEnd || (winStart > base.start && coveredFrom > winStart)

                result.add(
                    BudgetImpact(
                        budgetId = b.id,
                        period = b.period,
                        categoryId = b.categoryId,
                        monthOrDay = if (b.period == BudgetPeriod.MONTHLY) at.substring(0, 7) else at,
                        limitMinor = b.amountMinor,
                        actualMinor = actualMinor,
                        actualRemainingMinor = Money.safeAdd(b.amountMinor, -actualMinor),
                        baselineMinor = baselineProjected,
                        simulatedMinor = simulatedProjected,
                        differenceMinor = Money.safeAdd(simulatedProjected, -baselineProjected),
                        baselineRemainingMinor = Money.safeAdd(b.amountMinor, -baselineProjected),
                        simulatedRemainingMinor = Money.safeAdd(b.amountMinor, -simulatedProjected),
                        coveredFrom = coveredFrom,
                        coveredTo = coveredTo,
                        partial = partial,
                    ),
                )
            }
        }
        return result
    }

    private fun sumProjected(
        view: ForecastResult,
        budget: app.yuliang.core.planning.BudgetSnapshot,
        winStart: String,
        winEnd: String,
        actualMinor: Long,
    ): Long {
        var total = actualMinor
        for (e in view.events) {
            if (e.kind == ForecastEventKind.INCOME) continue
            if (e.date < winStart || e.date > winEnd) continue
            if (budget.scope == BudgetScope.CATEGORY && e.categoryId != budget.categoryId) continue
            total = Money.safeAdd(total, e.amountMinor)
        }
        return total
    }

    private fun isBudgetActiveOn(effectiveFrom: String, effectiveTo: String?, date: String): Boolean =
        effectiveFrom <= date && (effectiveTo == null || effectiveTo >= date)

    private fun overlapsBudget(
        effectiveFrom: String,
        effectiveTo: String?,
        winStart: String,
        winEnd: String,
    ): Boolean = effectiveFrom <= winEnd && (effectiveTo == null || effectiveTo >= winStart)
}

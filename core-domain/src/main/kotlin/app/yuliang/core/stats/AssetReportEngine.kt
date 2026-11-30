package app.yuliang.core.stats

import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.AdjustmentDirection
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
import app.yuliang.core.planning.LedgerPlanningSnapshot
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

sealed interface AssetScope {
    data object All : AssetScope
    data class ByType(val type: AccountType) : AssetScope
    data class SingleAccount(val accountId: String) : AssetScope
}

enum class AssetRangePreset(val days: Int?, val label: String) {
    DAYS_7(7, "7天"),
    DAYS_30(30, "30天"),
    DAYS_90(90, "90天"),
    CUSTOM(null, "自定义"),
}

enum class AssetInsightTone {
    POSITIVE,
    NEUTRAL,
    NEGATIVE,
}

data class AssetDailyPoint(
    val date: String,
    val balanceMinor: Long,
    val dailyBalanceDeltaMinor: Long,
    val dailyPnlMinor: Long,
    val txCount: Int,
)

data class AssetCalendarDay(
    val date: String,
    val dayOfMonth: Int,
    val dayOfWeekValue: Int,
    val netPnlMinor: Long,
    val incomeMinor: Long,
    val expenseMinor: Long,
    val adjustmentMinor: Long,
    val txCount: Int,
    val inSelectedRange: Boolean,
)

data class AssetCalendarMonth(
    val yearMonth: String,
    val firstDayOfWeekSundayZero: Int,
    val days: List<AssetCalendarDay>,
    val monthNetPnlMinor: Long,
    val monthTxCount: Int,
    val positiveDays: Int,
    val negativeDays: Int,
)

data class AssetAccountItem(
    val id: String,
    val name: String,
    val type: AccountType,
    val balanceMinor: Long,
    val periodChangeMinor: Long,
    val archivedAt: Long?,
)

data class AssetReport(
    val scope: AssetScope,
    val preset: AssetRangePreset,
    val startIso: String,
    val endIso: String,
    val spanDays: Int,
    val openingBalanceMinor: Long,
    val endingBalanceMinor: Long,
    val periodBalanceChangeMinor: Long,
    val periodChangeRatio: Double?,
    val minBalanceMinor: Long,
    val maxBalanceMinor: Long,
    val dailyPoints: List<AssetDailyPoint>,
    val periodPnlMinor: Long,
    val periodPnlTxCount: Int,
    val insightTone: AssetInsightTone,
    val insightMessage: String,
    val calendarMonth: AssetCalendarMonth,
    val accountBreakdown: List<AssetAccountItem>,
)

/**
 * 纯本地资产报告核心计算引擎（零持久化副作用、零网络依赖）：
 * - 基于 BalanceCalculator 同源流水+余额校正推导任意区间的逐日净资产曲线；
 * - 全部视角下内部转账净值为 0，分类型/单账户视角下跨边界转账如实反映资产增减；
 * - 交易分析（月历盈亏热力图/柱状图）统计收入、支出及余额校正（如投资账户手动净值变动），排除内部互转。
 */
object AssetReportEngine {

    const val MAX_CUSTOM_SPAN_DAYS: Int = 366
    private val MONTH_PATTERN = Regex("^\\d{4}-\\d{2}$")

    fun resolveRange(
        preset: AssetRangePreset,
        todayIso: String,
        customStartIso: String? = null,
        customEndIso: String? = null,
    ): Pair<String, String> {
        val today = LedgerDate.parse(todayIso)
        if (preset != AssetRangePreset.CUSTOM) {
            val days = preset.days ?: 30
            val start = today.minusDays((days - 1).toLong())
            return LedgerDate.format(start) to todayIso
        }

        val parsedEnd = customEndIso?.takeIf(LedgerDate::isValid)?.let(LedgerDate::parse) ?: today
        val rawStart = customStartIso?.takeIf(LedgerDate::isValid)?.let(LedgerDate::parse)
            ?: parsedEnd.minusDays(29L)
        val (orderedStart, orderedEnd) = if (rawStart.isAfter(parsedEnd)) {
            parsedEnd to rawStart
        } else {
            rawStart to parsedEnd
        }
        val span = ChronoUnit.DAYS.between(orderedStart, orderedEnd) + 1L
        val clampedStart = if (span > MAX_CUSTOM_SPAN_DAYS.toLong()) {
            orderedEnd.minusDays((MAX_CUSTOM_SPAN_DAYS - 1).toLong())
        } else {
            orderedStart
        }
        return LedgerDate.format(clampedStart) to LedgerDate.format(orderedEnd)
    }

    fun compute(
        snapshot: LedgerPlanningSnapshot,
        scope: AssetScope = AssetScope.All,
        preset: AssetRangePreset = AssetRangePreset.DAYS_30,
        todayIso: String = LedgerDate.todayIso(snapshot.timeZone),
        customStartIso: String? = null,
        customEndIso: String? = null,
        calendarMonth: String? = null,
    ): AssetReport {
        val (startIso, endIso) = resolveRange(preset, todayIso, customStartIso, customEndIso)
        val startDate = LedgerDate.parse(startIso)
        val endDate = LedgerDate.parse(endIso)
        val spanDays = (ChronoUnit.DAYS.between(startDate, endDate) + 1L).toInt()

        val targetAccounts = when (scope) {
            AssetScope.All -> snapshot.accounts
            is AssetScope.ByType -> snapshot.accounts.filter { it.type == scope.type }
            is AssetScope.SingleAccount -> snapshot.accounts.filter { it.id == scope.accountId }
        }
        val targetIds = targetAccounts.mapTo(HashSet()) { it.id }

        val targetYearMonth = resolveYearMonth(calendarMonth, endIso)
        val monthStartIso = LedgerDate.format(targetYearMonth.atDay(1))
        val monthEndIso = LedgerDate.format(targetYearMonth.atEndOfMonth())

        // 1) 计算开盘前基准余额与区间每日余额变动
        var openingBeforeStart = 0L
        val dailyBalanceDelta = HashMap<String, Long>()
        for (acc in targetAccounts) {
            when {
                acc.openingDate < startIso -> {
                    openingBeforeStart = Money.safeAdd(openingBeforeStart, acc.openingBalanceMinor)
                }
                acc.openingDate <= endIso -> {
                    dailyBalanceDelta[acc.openingDate] = Money.safeAdd(
                        dailyBalanceDelta.getOrDefault(acc.openingDate, 0L),
                        acc.openingBalanceMinor,
                    )
                }
            }
        }

        // 2) 同步按日聚合区间 & 日历月的盈亏与笔数
        val incomeByDay = HashMap<String, Long>()
        val expenseByDay = HashMap<String, Long>()
        val adjustmentByDay = HashMap<String, Long>()
        val txCountByDay = HashMap<String, Int>()

        // 3) 顺便计算每个账户截至 endIso 的余额与 [startIso, endIso] 区间变动
        val allAccEndBal = LinkedHashMap<String, Long>(snapshot.accounts.size)
        val allAccPeriodChange = LinkedHashMap<String, Long>(snapshot.accounts.size)
        for (acc in snapshot.accounts) {
            allAccEndBal[acc.id] = if (acc.openingDate <= endIso) acc.openingBalanceMinor else 0L
            allAccPeriodChange[acc.id] = if (acc.openingDate in startIso..endIso) acc.openingBalanceMinor else 0L
        }

        for (tx in snapshot.transactions) {
            if (tx.date <= endIso) {
                applyTxToAccountMaps(tx, startIso, endIso, allAccEndBal, allAccPeriodChange)
            }

            val balImpact = balanceImpactForScope(tx, targetIds)
            if (balImpact != 0L) {
                when {
                    tx.date < startIso -> {
                        openingBeforeStart = Money.safeAdd(openingBeforeStart, balImpact)
                    }
                    tx.date <= endIso -> {
                        dailyBalanceDelta[tx.date] = Money.safeAdd(
                            dailyBalanceDelta.getOrDefault(tx.date, 0L),
                            balImpact,
                        )
                    }
                }
            }

            val inRange = tx.date in startIso..endIso
            val inCalendarMonth = tx.date in monthStartIso..monthEndIso
            if ((inRange || inCalendarMonth) && tx.accountId in targetIds) {
                when (tx.type) {
                    TransactionType.INCOME -> {
                        incomeByDay[tx.date] = Money.safeAdd(incomeByDay.getOrDefault(tx.date, 0L), tx.amountMinor)
                        txCountByDay[tx.date] = txCountByDay.getOrDefault(tx.date, 0) + 1
                    }
                    TransactionType.EXPENSE -> {
                        expenseByDay[tx.date] = Money.safeAdd(expenseByDay.getOrDefault(tx.date, 0L), tx.amountMinor)
                        txCountByDay[tx.date] = txCountByDay.getOrDefault(tx.date, 0) + 1
                    }
                    TransactionType.ADJUSTMENT -> {
                        val adjDelta = when (tx.direction) {
                            AdjustmentDirection.INCREASE -> tx.amountMinor
                            AdjustmentDirection.DECREASE -> -tx.amountMinor
                            null -> 0L
                        }
                        if (adjDelta != 0L) {
                            adjustmentByDay[tx.date] = Money.safeAdd(adjustmentByDay.getOrDefault(tx.date, 0L), adjDelta)
                            txCountByDay[tx.date] = txCountByDay.getOrDefault(tx.date, 0) + 1
                        }
                    }
                    TransactionType.TRANSFER -> Unit
                }
            }
        }

        // 4) 逐日生成净资产折线点位与区间盈亏汇总
        val dailyPoints = ArrayList<AssetDailyPoint>(spanDays)
        var runningBalance = openingBeforeStart
        var minBal = Long.MAX_VALUE
        var maxBal = Long.MIN_VALUE
        var periodPnl = 0L
        var periodPnlCount = 0

        var cursor: LocalDate = startDate
        while (!cursor.isAfter(endDate)) {
            val iso = LedgerDate.format(cursor)
            val delta = dailyBalanceDelta.getOrDefault(iso, 0L)
            runningBalance = Money.safeAdd(runningBalance, delta)
            if (runningBalance < minBal) minBal = runningBalance
            if (runningBalance > maxBal) maxBal = runningBalance

            val inc = incomeByDay.getOrDefault(iso, 0L)
            val exp = expenseByDay.getOrDefault(iso, 0L)
            val adj = adjustmentByDay.getOrDefault(iso, 0L)
            val dayPnl = Money.safeAdd(Money.safeAdd(inc, -exp), adj)
            val dayCount = txCountByDay.getOrDefault(iso, 0)

            periodPnl = Money.safeAdd(periodPnl, dayPnl)
            periodPnlCount += dayCount

            dailyPoints += AssetDailyPoint(
                date = iso,
                balanceMinor = runningBalance,
                dailyBalanceDeltaMinor = delta,
                dailyPnlMinor = dayPnl,
                txCount = dayCount,
            )
            cursor = cursor.plusDays(1L)
        }

        val endingBalance = dailyPoints.lastOrNull()?.balanceMinor ?: openingBeforeStart
        if (minBal == Long.MAX_VALUE) minBal = endingBalance
        if (maxBal == Long.MIN_VALUE) maxBal = endingBalance

        val periodChange = Money.safeAdd(endingBalance, -openingBeforeStart)
        val changeRatio = if (openingBeforeStart > 0L) {
            periodChange.toDouble() / openingBeforeStart.toDouble()
        } else {
            null
        }

        val (tone, message) = buildInsight(
            hasAnyAccount = targetAccounts.isNotEmpty(),
            openingMinor = openingBeforeStart,
            endingMinor = endingBalance,
            changeMinor = periodChange,
            periodTxCount = periodPnlCount,
        )

        // 5) 构建所选月历热力图网格
        val calendar = buildCalendarMonth(
            ym = targetYearMonth,
            startIso = startIso,
            endIso = endIso,
            incomeByDay = incomeByDay,
            expenseByDay = expenseByDay,
            adjustmentByDay = adjustmentByDay,
            txCountByDay = txCountByDay,
        )

        // 6) 构建全账户分布摘要（未归档优先，再按余额降序、名称升序）
        val breakdown = snapshot.accounts
            .map { acc ->
                AssetAccountItem(
                    id = acc.id,
                    name = acc.name,
                    type = acc.type,
                    balanceMinor = allAccEndBal.getOrDefault(acc.id, 0L),
                    periodChangeMinor = allAccPeriodChange.getOrDefault(acc.id, 0L),
                    archivedAt = acc.archivedAt,
                )
            }
            .sortedWith(
                compareBy<AssetAccountItem>({ it.archivedAt != null }, { -it.balanceMinor }, { it.name }),
            )

        return AssetReport(
            scope = scope,
            preset = preset,
            startIso = startIso,
            endIso = endIso,
            spanDays = spanDays,
            openingBalanceMinor = openingBeforeStart,
            endingBalanceMinor = endingBalance,
            periodBalanceChangeMinor = periodChange,
            periodChangeRatio = changeRatio,
            minBalanceMinor = minBal,
            maxBalanceMinor = maxBal,
            dailyPoints = dailyPoints,
            periodPnlMinor = periodPnl,
            periodPnlTxCount = periodPnlCount,
            insightTone = tone,
            insightMessage = message,
            calendarMonth = calendar,
            accountBreakdown = breakdown,
        )
    }

    private fun resolveYearMonth(raw: String?, fallbackIso: String): YearMonth {
        if (raw != null && MONTH_PATTERN.matches(raw)) {
            val parsed = runCatching { YearMonth.parse(raw) }.getOrNull()
            if (parsed != null && parsed.year in 1900..9999) {
                return parsed
            }
        }
        return YearMonth.from(LedgerDate.parse(fallbackIso))
    }

    private fun balanceImpactForScope(tx: TransactionSnapshot, targetIds: Set<String>): Long = when (tx.type) {
        TransactionType.INCOME -> if (tx.accountId in targetIds) tx.amountMinor else 0L
        TransactionType.EXPENSE -> if (tx.accountId in targetIds) -tx.amountMinor else 0L
        TransactionType.TRANSFER -> {
            var delta = 0L
            if (tx.accountId in targetIds) {
                delta = Money.safeAdd(delta, -tx.amountMinor)
            }
            val toId = tx.toAccountId
            if (toId != null && toId in targetIds) {
                delta = Money.safeAdd(delta, tx.amountMinor)
            }
            delta
        }
        TransactionType.ADJUSTMENT -> {
            if (tx.accountId !in targetIds) {
                0L
            } else {
                when (tx.direction) {
                    AdjustmentDirection.INCREASE -> tx.amountMinor
                    AdjustmentDirection.DECREASE -> -tx.amountMinor
                    null -> 0L
                }
            }
        }
    }

    private fun applyTxToAccountMaps(
        tx: TransactionSnapshot,
        startIso: String,
        endIso: String,
        endBalMap: MutableMap<String, Long>,
        periodChangeMap: MutableMap<String, Long>,
    ) {
        val inPeriod = tx.date in startIso..endIso
        fun add(accountId: String, delta: Long) {
            if (accountId !in endBalMap) return
            endBalMap[accountId] = Money.safeAdd(endBalMap.getValue(accountId), delta)
            if (inPeriod) {
                periodChangeMap[accountId] = Money.safeAdd(periodChangeMap.getValue(accountId), delta)
            }
        }
        when (tx.type) {
            TransactionType.INCOME -> add(tx.accountId, tx.amountMinor)
            TransactionType.EXPENSE -> add(tx.accountId, -tx.amountMinor)
            TransactionType.TRANSFER -> {
                add(tx.accountId, -tx.amountMinor)
                tx.toAccountId?.let { add(it, tx.amountMinor) }
            }
            TransactionType.ADJUSTMENT -> {
                val delta = when (tx.direction) {
                    AdjustmentDirection.INCREASE -> tx.amountMinor
                    AdjustmentDirection.DECREASE -> -tx.amountMinor
                    null -> 0L
                }
                if (delta != 0L) add(tx.accountId, delta)
            }
        }
    }

    private fun buildCalendarMonth(
        ym: YearMonth,
        startIso: String,
        endIso: String,
        incomeByDay: Map<String, Long>,
        expenseByDay: Map<String, Long>,
        adjustmentByDay: Map<String, Long>,
        txCountByDay: Map<String, Int>,
    ): AssetCalendarMonth {
        val totalDays = ym.lengthOfMonth()
        val firstDay = ym.atDay(1)
        val firstSundayZero = firstDay.dayOfWeek.value % 7
        val days = ArrayList<AssetCalendarDay>(totalDays)
        var monthNet = 0L
        var monthTx = 0
        var positiveDays = 0
        var negativeDays = 0

        for (dayNum in 1..totalDays) {
            val date = ym.atDay(dayNum)
            val iso = LedgerDate.format(date)
            val inc = incomeByDay.getOrDefault(iso, 0L)
            val exp = expenseByDay.getOrDefault(iso, 0L)
            val adj = adjustmentByDay.getOrDefault(iso, 0L)
            val net = Money.safeAdd(Money.safeAdd(inc, -exp), adj)
            val count = txCountByDay.getOrDefault(iso, 0)

            monthNet = Money.safeAdd(monthNet, net)
            monthTx += count
            if (net > 0L) positiveDays++ else if (net < 0L) negativeDays++

            days += AssetCalendarDay(
                date = iso,
                dayOfMonth = dayNum,
                dayOfWeekValue = date.dayOfWeek.value,
                netPnlMinor = net,
                incomeMinor = inc,
                expenseMinor = exp,
                adjustmentMinor = adj,
                txCount = count,
                inSelectedRange = iso in startIso..endIso,
            )
        }

        return AssetCalendarMonth(
            yearMonth = ym.toString(),
            firstDayOfWeekSundayZero = firstSundayZero,
            days = days,
            monthNetPnlMinor = monthNet,
            monthTxCount = monthTx,
            positiveDays = positiveDays,
            negativeDays = negativeDays,
        )
    }

    private fun buildInsight(
        hasAnyAccount: Boolean,
        openingMinor: Long,
        endingMinor: Long,
        changeMinor: Long,
        periodTxCount: Int,
    ): Pair<AssetInsightTone, String> = when {
        !hasAnyAccount || (openingMinor == 0L && endingMinor == 0L && periodTxCount == 0) -> {
            AssetInsightTone.NEUTRAL to "记录账户余额与日常流水后，这里将为您绘制净资产变化曲线。"
        }
        changeMinor > 0L -> {
            AssetInsightTone.POSITIVE to "您的资产正在稳步增加，财富源自积累。"
        }
        changeMinor < 0L -> {
            AssetInsightTone.NEGATIVE to "区间内资产有所回落，建议留意大额支出与固定账单。"
        }
        else -> {
            AssetInsightTone.NEUTRAL to "区间内资产保持平稳，收支节奏均衡。"
        }
    }
}

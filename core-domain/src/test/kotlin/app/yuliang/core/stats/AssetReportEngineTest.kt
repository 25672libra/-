package app.yuliang.core.stats

import app.yuliang.core.ledger.BalanceCalculator
import app.yuliang.core.model.AccountSnapshot
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.AdjustmentDirection
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.CategorySnapshot
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import app.yuliang.core.planning.LedgerPlanningSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssetReportEngineTest {

    private fun buildSnapshot(
        accounts: List<AccountSnapshot>,
        transactions: List<TransactionSnapshot> = emptyList(),
    ): LedgerPlanningSnapshot = LedgerPlanningSnapshot(
        timeZone = "Asia/Shanghai",
        accountingCycleStartDay = 1,
        accounts = accounts,
        categories = listOf(
            CategorySnapshot("cat-exp", "餐饮", CategoryKind.EXPENSE),
            CategorySnapshot("cat-inc", "工资", CategoryKind.INCOME),
        ),
        sources = emptyList(),
        transactions = transactions,
        plans = emptyList(),
        occurrences = emptyList(),
        budgets = emptyList(),
        goals = emptyList(),
        reservations = emptyList(),
        reservationEntries = emptyList(),
    )

    @Test
    fun allScopeDailyBalancesMatchBalanceCalculatorAtEnd() {
        val accounts = listOf(
            AccountSnapshot("acc-cash", "现金", AccountType.CASH, "2026-10-01", 10_000L),
            AccountSnapshot("acc-bank", "招行卡", AccountType.BANK, "2026-10-01", 100_000L),
            AccountSnapshot("acc-wx", "微信钱包", AccountType.WALLET, "2026-11-10", 20_000L),
            AccountSnapshot("acc-inv", "基金账户", AccountType.SAVINGS, "2026-10-15", 50_000L),
        )
        val txs = listOf(
            TransactionSnapshot("t1", TransactionType.INCOME, "2026-10-20", 30_000L, "acc-bank", categoryId = "cat-inc"),
            TransactionSnapshot("t2", TransactionType.EXPENSE, "2026-11-05", 5_000L, "acc-cash", categoryId = "cat-exp"),
            TransactionSnapshot("t3", TransactionType.TRANSFER, "2026-11-12", 15_000L, "acc-bank", toAccountId = "acc-wx"),
            TransactionSnapshot("t4", TransactionType.ADJUSTMENT, "2026-11-20", 8_000L, "acc-inv", direction = AdjustmentDirection.INCREASE),
            TransactionSnapshot("t5", TransactionType.EXPENSE, "2026-11-24", 2_000L, "acc-wx", categoryId = "cat-exp"),
        )
        val snapshot = buildSnapshot(accounts, txs)

        val expectedMap = BalanceCalculator.computeAccountBalances(accounts, txs)
        val expectedTotal = BalanceCalculator.computeTotalBalance(expectedMap)

        val report = AssetReportEngine.compute(
            snapshot = snapshot,
            scope = AssetScope.All,
            preset = AssetRangePreset.DAYS_30,
            todayIso = "2026-11-24",
        )

        assertEquals(30, report.dailyPoints.size)
        assertEquals(expectedTotal, report.endingBalanceMinor)
        assertEquals(4, report.accountBreakdown.size)
        report.accountBreakdown.forEach { item ->
            assertEquals(expectedMap.getValue(item.id), item.balanceMinor)
        }
    }

    @Test
    fun accountOpeningDateMidRangeStartsFromZeroBeforeOpening() {
        val acc = AccountSnapshot("acc-new", "新银行卡", AccountType.BANK, "2026-11-22", 50_000L)
        val txs = listOf(
            TransactionSnapshot("t1", TransactionType.EXPENSE, "2026-11-23", 10_000L, "acc-new", categoryId = "cat-exp"),
        )
        val report = AssetReportEngine.compute(
            snapshot = buildSnapshot(listOf(acc), txs),
            scope = AssetScope.SingleAccount("acc-new"),
            preset = AssetRangePreset.DAYS_7,
            todayIso = "2026-11-24",
        )

        // 7天窗口：2026-11-18 .. 2026-11-24
        assertEquals("2026-11-18", report.startIso)
        assertEquals("2026-11-24", report.endIso)
        assertEquals(0L, report.openingBalanceMinor)
        val byDate = report.dailyPoints.associateBy { it.date }
        assertEquals(0L, byDate.getValue("2026-11-21").balanceMinor)
        assertEquals(50_000L, byDate.getValue("2026-11-22").balanceMinor)
        assertEquals(40_000L, byDate.getValue("2026-11-23").balanceMinor)
        assertEquals(40_000L, report.endingBalanceMinor)
        assertEquals(40_000L, report.periodBalanceChangeMinor)
        assertNull(report.periodChangeRatio)
    }

    @Test
    fun internalTransferIsZeroNetInAllScopeButReflectsInSingleAccountScope() {
        val accounts = listOf(
            AccountSnapshot("acc-bank", "招行卡", AccountType.BANK, "2026-10-01", 100_000L),
            AccountSnapshot("acc-wx", "微信钱包", AccountType.WALLET, "2026-10-01", 10_000L),
        )
        val transfer = TransactionSnapshot("tr-1", TransactionType.TRANSFER, "2026-11-20", 30_000L, "acc-bank", toAccountId = "acc-wx")
        val snapshot = buildSnapshot(accounts, listOf(transfer))

        val allReport = AssetReportEngine.compute(snapshot, AssetScope.All, AssetRangePreset.DAYS_7, todayIso = "2026-11-24")
        assertEquals(0L, allReport.periodBalanceChangeMinor)
        assertEquals(0L, allReport.periodPnlMinor)
        assertEquals(0, allReport.periodPnlTxCount)

        val wxReport = AssetReportEngine.compute(snapshot, AssetScope.SingleAccount("acc-wx"), AssetRangePreset.DAYS_7, todayIso = "2026-11-24")
        assertEquals(10_000L, wxReport.openingBalanceMinor)
        assertEquals(40_000L, wxReport.endingBalanceMinor)
        assertEquals(30_000L, wxReport.periodBalanceChangeMinor)
        // 内部转账仍不计入交易盈亏日历或交易次数
        assertEquals(0L, wxReport.periodPnlMinor)
        assertEquals(0, wxReport.periodPnlTxCount)
    }

    @Test
    fun adjustmentReflectsInvestmentGainAndLossInBothCurveAndCalendar() {
        val inv = AccountSnapshot("acc-inv", "沪深300定投", AccountType.SAVINGS, "2026-10-01", 200_000L)
        val txs = listOf(
            TransactionSnapshot("adj-up", TransactionType.ADJUSTMENT, "2026-11-20", 12_000L, "acc-inv", direction = AdjustmentDirection.INCREASE),
            TransactionSnapshot("adj-dn", TransactionType.ADJUSTMENT, "2026-11-22", 4_500L, "acc-inv", direction = AdjustmentDirection.DECREASE),
        )
        val report = AssetReportEngine.compute(
            snapshot = buildSnapshot(listOf(inv), txs),
            scope = AssetScope.SingleAccount("acc-inv"),
            preset = AssetRangePreset.DAYS_7,
            todayIso = "2026-11-24",
            calendarMonth = "2026-11",
        )

        assertEquals(207_500L, report.endingBalanceMinor)
        assertEquals(7_500L, report.periodBalanceChangeMinor)
        assertEquals(7_500L, report.periodPnlMinor)
        assertEquals(2, report.periodPnlTxCount)

        val calByDate = report.calendarMonth.days.associateBy { it.date }
        assertEquals(12_000L, calByDate.getValue("2026-11-20").netPnlMinor)
        assertEquals(-4_500L, calByDate.getValue("2026-11-22").netPnlMinor)
    }

    @Test
    fun rangePresets7_30_90AndCustomSpanClamping() {
        val acc = AccountSnapshot("acc-1", "主卡", AccountType.BANK, "2025-01-01", 10_000L)
        val snap = buildSnapshot(listOf(acc))

        val r7 = AssetReportEngine.compute(snap, preset = AssetRangePreset.DAYS_7, todayIso = "2026-11-24")
        assertEquals("2026-11-18" to "2026-11-24", r7.startIso to r7.endIso)
        assertEquals(7, r7.spanDays)

        val r30 = AssetReportEngine.compute(snap, preset = AssetRangePreset.DAYS_30, todayIso = "2026-11-24")
        assertEquals(30, r30.spanDays)

        val r90 = AssetReportEngine.compute(snap, preset = AssetRangePreset.DAYS_90, todayIso = "2026-11-24")
        assertEquals(90, r90.spanDays)

        // 传入倒序与超 366 天范围 -> 自动规范顺序并按 endIso 向前夹取最多 366 天
        val rCustom = AssetReportEngine.compute(
            snapshot = snap,
            preset = AssetRangePreset.CUSTOM,
            todayIso = "2026-11-24",
            customStartIso = "2026-11-24",
            customEndIso = "2024-01-01",
        )
        assertEquals(AssetReportEngine.MAX_CUSTOM_SPAN_DAYS, rCustom.spanDays)
        assertEquals("2026-11-24", rCustom.endIso)
        assertEquals("2025-11-24", rCustom.startIso)
    }

    @Test
    fun zeroOrNegativeBaselineProducesNullChangeRatioSafely() {
        val zeroAcc = AccountSnapshot("acc-zero", "零基卡", AccountType.BANK, "2026-11-01", 0L)
        val rZero = AssetReportEngine.compute(
            snapshot = buildSnapshot(
                listOf(zeroAcc),
                listOf(TransactionSnapshot("t1", TransactionType.INCOME, "2026-11-22", 5_000L, "acc-zero", categoryId = "cat-inc")),
            ),
            preset = AssetRangePreset.DAYS_7,
            todayIso = "2026-11-24",
        )
        assertEquals(0L, rZero.openingBalanceMinor)
        assertNull(rZero.periodChangeRatio)

        val negAcc = AccountSnapshot("acc-neg", "透支卡", AccountType.BANK, "2026-10-01", -10_000L)
        val rNeg = AssetReportEngine.compute(
            snapshot = buildSnapshot(
                listOf(negAcc),
                listOf(TransactionSnapshot("t2", TransactionType.INCOME, "2026-11-22", 20_000L, "acc-neg", categoryId = "cat-inc")),
            ),
            preset = AssetRangePreset.DAYS_7,
            todayIso = "2026-11-24",
        )
        assertEquals(-10_000L, rNeg.openingBalanceMinor)
        assertEquals(10_000L, rNeg.endingBalanceMinor)
        assertNull(rNeg.periodChangeRatio)
    }

    @Test
    fun calendarMonthGridBuildsExactDaysAndMonthlyTotals() {
        val acc = AccountSnapshot("acc-1", "主卡", AccountType.BANK, "2024-01-01", 100_000L)
        val txs = listOf(
            TransactionSnapshot("t1", TransactionType.INCOME, "2024-02-05", 50_000L, "acc-1", categoryId = "cat-inc"),
            TransactionSnapshot("t2", TransactionType.EXPENSE, "2024-02-29", 12_000L, "acc-1", categoryId = "cat-exp"),
            TransactionSnapshot("t3", TransactionType.EXPENSE, "2024-02-10", 8_000L, "acc-1", categoryId = "cat-exp"),
        )
        // 2024-02 闰年 29 天；2024-02-01 为周四 (firstDayOfWeekSundayZero = 4)
        val report = AssetReportEngine.compute(
            snapshot = buildSnapshot(listOf(acc), txs),
            preset = AssetRangePreset.DAYS_7,
            todayIso = "2024-02-29",
            calendarMonth = "2024-02",
        )
        val cal = report.calendarMonth
        assertEquals("2024-02", cal.yearMonth)
        assertEquals(4, cal.firstDayOfWeekSundayZero)
        assertEquals(29, cal.days.size)
        assertEquals(30_000L, cal.monthNetPnlMinor)
        assertEquals(3, cal.monthTxCount)
        assertEquals(1, cal.positiveDays)
        assertEquals(2, cal.negativeDays)
        assertTrue(cal.days.last().inSelectedRange)
        assertFalse(cal.days.first().inSelectedRange)
    }

    @Test
    fun byTypeScopeFiltersCashBankWalletSavingsAccurately() {
        val accounts = listOf(
            AccountSnapshot("a-cash", "现金", AccountType.CASH, "2026-10-01", 5_000L),
            AccountSnapshot("a-bank", "银行卡", AccountType.BANK, "2026-10-01", 80_000L),
            AccountSnapshot("a-wal1", "微信", AccountType.WALLET, "2026-10-01", 20_000L),
            AccountSnapshot("a-wal2", "支付宝", AccountType.WALLET, "2026-10-01", 30_000L),
            AccountSnapshot("a-sav", "投资", AccountType.SAVINGS, "2026-10-01", 100_000L),
        )
        val txs = listOf(
            TransactionSnapshot("t1", TransactionType.EXPENSE, "2026-11-22", 4_000L, "a-wal1", categoryId = "cat-exp"),
            TransactionSnapshot("t2", TransactionType.INCOME, "2026-11-23", 10_000L, "a-bank", categoryId = "cat-inc"),
        )
        val walletReport = AssetReportEngine.compute(
            snapshot = buildSnapshot(accounts, txs),
            scope = AssetScope.ByType(AccountType.WALLET),
            preset = AssetRangePreset.DAYS_7,
            todayIso = "2026-11-24",
        )

        assertEquals(50_000L, walletReport.openingBalanceMinor)
        assertEquals(46_000L, walletReport.endingBalanceMinor)
        assertEquals(-4_000L, walletReport.periodBalanceChangeMinor)
        assertEquals(1, walletReport.periodPnlTxCount)
    }

    @Test
    fun insightToneAndHeadlineMatchPositiveNeutralNegativeAndEmpty() {
        val emptyReport = AssetReportEngine.compute(buildSnapshot(emptyList()), todayIso = "2026-11-24")
        assertEquals(AssetInsightTone.NEUTRAL, emptyReport.insightTone)
        assertTrue(emptyReport.insightMessage.contains("记录账户余额"))

        val acc = AccountSnapshot("acc-1", "卡", AccountType.BANK, "2026-10-01", 100_000L)
        val posReport = AssetReportEngine.compute(
            buildSnapshot(listOf(acc), listOf(TransactionSnapshot("t1", TransactionType.INCOME, "2026-11-24", 1_000L, "acc-1"))),
            preset = AssetRangePreset.DAYS_7,
            todayIso = "2026-11-24",
        )
        assertEquals(AssetInsightTone.POSITIVE, posReport.insightTone)
        assertNotNull(posReport.periodChangeRatio)

        val negReport = AssetReportEngine.compute(
            buildSnapshot(listOf(acc), listOf(TransactionSnapshot("t2", TransactionType.EXPENSE, "2026-11-24", 2_000L, "acc-1"))),
            preset = AssetRangePreset.DAYS_7,
            todayIso = "2026-11-24",
        )
        assertEquals(AssetInsightTone.NEGATIVE, negReport.insightTone)

        val flatReport = AssetReportEngine.compute(
            buildSnapshot(listOf(acc)),
            preset = AssetRangePreset.DAYS_7,
            todayIso = "2026-11-24",
        )
        assertEquals(AssetInsightTone.NEUTRAL, flatReport.insightTone)
    }

    @Test
    fun archivedAccountHistoricalBalancePreservedInAllScope() {
        val active = AccountSnapshot("acc-live", "主力卡", AccountType.BANK, "2026-10-01", 50_000L)
        val archived = AccountSnapshot("acc-old", "旧停用卡", AccountType.BANK, "2026-10-01", 30_000L, archivedAt = 1_795_000_000_000L)

        val report = AssetReportEngine.compute(
            snapshot = buildSnapshot(listOf(active, archived)),
            scope = AssetScope.All,
            preset = AssetRangePreset.DAYS_7,
            todayIso = "2026-11-24",
        )

        assertEquals(80_000L, report.endingBalanceMinor)
        // accountBreakdown 未归档账户排前
        assertEquals("acc-live", report.accountBreakdown.first().id)
        assertEquals("acc-old", report.accountBreakdown.last().id)
        assertNotNull(report.accountBreakdown.last().archivedAt)
    }
}

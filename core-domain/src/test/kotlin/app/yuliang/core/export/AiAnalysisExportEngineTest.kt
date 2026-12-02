package app.yuliang.core.export

import app.yuliang.core.model.AccountSnapshot
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.BudgetMode
import app.yuliang.core.model.BudgetPeriod
import app.yuliang.core.model.BudgetScope
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.CategorySnapshot
import app.yuliang.core.model.GoalStatus
import app.yuliang.core.model.IncomeSourceSnapshot
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.PlanSchedule
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.ReservationEntryReason
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import app.yuliang.core.planning.BudgetSnapshot
import app.yuliang.core.planning.GoalSnapshot
import app.yuliang.core.planning.LedgerPlanningSnapshot
import app.yuliang.core.planning.OccurrenceSnapshot
import app.yuliang.core.planning.PlanSnapshot
import app.yuliang.core.planning.ReservationEntrySnapshot
import app.yuliang.core.planning.ReservationSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiAnalysisExportEngineTest {

    private fun sampleInput(): AiAnalysisExportInput {
        val snapshot = LedgerPlanningSnapshot(
            timeZone = "Asia/Shanghai",
            accountingCycleStartDay = 15,
            accounts = listOf(
                AccountSnapshot("acc-bank", "招商银行储蓄卡", AccountType.BANK, "2026-10-01", 500_000L),
                AccountSnapshot("acc-wx", "微信零钱", AccountType.WALLET, "2026-10-01", 100_000L),
            ),
            categories = listOf(
                CategorySnapshot("cat-food", "餐饮美食", CategoryKind.EXPENSE),
                CategorySnapshot("cat-rent", "房租居住", CategoryKind.EXPENSE),
                CategorySnapshot("cat-salary", "工资薪金", CategoryKind.INCOME),
            ),
            sources = listOf(
                IncomeSourceSnapshot("src-main", "主业公司"),
            ),
            transactions = listOf(
                // 账期内收入 10,000.00
                TransactionSnapshot(
                    id = "tx-inc",
                    type = TransactionType.INCOME,
                    date = "2026-11-16",
                    amountMinor = 1_000_000L,
                    accountId = "acc-bank",
                    categoryId = "cat-salary",
                    sourceId = "src-main",
                ),
                // 账期内餐饮 AA 两人共付 200.00 -> 个人 100.00
                TransactionSnapshot(
                    id = "tx-aa",
                    type = TransactionType.EXPENSE,
                    date = "2026-11-20",
                    amountMinor = 20_000L,
                    accountId = "acc-wx",
                    categoryId = "cat-food",
                    aaShares = 2,
                ),
                // 账期内支出 500.00，部分退款 150.00 -> 个人 350.00
                TransactionSnapshot(
                    id = "tx-part",
                    type = TransactionType.EXPENSE,
                    date = "2026-11-22",
                    amountMinor = 50_000L,
                    accountId = "acc-bank",
                    categoryId = "cat-food",
                    refundMark = RefundMark.PARTIAL_REFUNDED_EXPENSE,
                ),
                TransactionSnapshot(
                    id = "tx-refund",
                    type = TransactionType.INCOME,
                    date = "2026-11-23",
                    amountMinor = 15_000L,
                    accountId = "acc-bank",
                    refundMark = RefundMark.REFUND_INCOME,
                    refundOfTxId = "tx-part",
                ),
                // 上月区间外支出（仅用于近90天窗口区分）
                TransactionSnapshot(
                    id = "tx-old",
                    type = TransactionType.EXPENSE,
                    date = "2026-10-05",
                    amountMinor = 30_000L,
                    accountId = "acc-wx",
                    categoryId = "cat-food",
                ),
            ),
            plans = listOf(
                PlanSnapshot(
                    id = "plan-rent",
                    name = "月度房租",
                    kind = PlanKind.BILL,
                    amountMinor = 300_000L,
                    categoryId = "cat-rent",
                    accountId = "acc-bank",
                    schedule = PlanSchedule.MONTHLY,
                    intervalMonths = 1,
                    anchorDate = "2026-12-05",
                ),
            ),
            occurrences = listOf(
                OccurrenceSnapshot(
                    id = "occ-rent-1",
                    planId = "plan-rent",
                    sequence = 0,
                    scheduledDate = "2026-12-05",
                    dueDate = "2026-12-05",
                    expectedAmountMinor = 300_000L,
                    kind = PlanKind.BILL,
                    nameSnapshot = "月度房租",
                    categoryId = "cat-rent",
                    accountId = "acc-bank",
                ),
            ),
            budgets = listOf(
                BudgetSnapshot(
                    id = "b-food",
                    period = BudgetPeriod.MONTHLY,
                    scope = BudgetScope.CATEGORY,
                    categoryId = "cat-food",
                    amountMinor = 100_000L,
                    effectiveFrom = "2026-01-01",
                ),
            ),
            goals = listOf(
                GoalSnapshot(
                    id = "goal-1",
                    name = "应急储备金",
                    targetAmountMinor = 2_000_000L,
                    deadline = "2027-06-01",
                    status = GoalStatus.ACTIVE,
                ),
            ),
            reservations = listOf(
                ReservationSnapshot(
                    id = "res-goal",
                    name = "应急专款",
                    targetType = ReservationTargetType.GOAL,
                    targetId = "goal-1",
                ),
            ),
            reservationEntries = listOf(
                ReservationEntrySnapshot(
                    id = "re-1",
                    operationId = "op-1",
                    reservationId = "res-goal",
                    date = "2026-11-01",
                    deltaMinor = 200_000L,
                    reason = ReservationEntryReason.ALLOCATE,
                ),
            ),
        )

        val meta = mapOf(
            "tx-aa" to AiExportTransactionMeta("tx-aa", "=危险商户, Inc.", "聚餐\"AA\"\n第二行"),
            "tx-part" to AiExportTransactionMeta("tx-part", "云端超市", "退了一件"),
        )
        return AiAnalysisExportInput(
            snapshot = snapshot,
            budgetMode = BudgetMode.MONTHLY,
            monthlyBudgetMinor = 500_000L,
            dailyBudgetMinor = 0L,
            todayIso = "2026-11-29",
            txMetaById = meta,
        )
    }

    @Test
    fun buildsComprehensiveReportWithExactPersonalAmountsAndFiveSections() {
        val bundle = AiAnalysisExportEngine.build(
            input = sampleInput(),
            options = AiAnalysisExportOptions(
                range = AiAnalysisRange.CURRENT_CYCLE,
                promptPreset = AiPromptPreset.COMPREHENSIVE,
            ),
        )

        // 15日为起始日，2026-11-29 属于 2026-11-15 ~ 2026-12-14
        assertEquals("2026-11-15", bundle.startIso)
        assertEquals("2026-12-14", bundle.endIso)
        assertEquals(4, bundle.transactionCountInRange)

        val md = bundle.markdownReport
        assertTrue(md.contains("给 AI 财务助手的分析委托（全面财务体检）"))
        assertTrue(md.contains("## 一、账本概览与承诺后余量"))
        assertTrue(md.contains("## 二、当期预算节奏"))
        assertTrue(md.contains("## 三、区间收支结构与资产变化"))
        assertTrue(md.contains("## 四、固定账单、订阅与专款目标"))
        assertTrue(md.contains("## 五、30 天与 90 天现金流预测摘要"))
        assertFalse(md.contains("## 六、区间流水明细"))

        // 总余额：5000 + 1000 + 10000 - 200 - 500 + 150 - 300 = 15,150.00
        assertTrue(md.contains("总净余额：**¥15150.00**"))
        // 区间总收入 10,000.00（排除退款入账 150.00）
        assertTrue(md.contains("区间总收入（不含退款）：**¥10000.00**"))
        // 区间个人实际支出：AA 100 + 部分退款净额 350 = 450.00；账面 700.00
        assertTrue(md.contains("区间个人实际支出（已扣退款/按 AA 折算）：**¥450.00**（账面支出 ¥700.00）"))
        assertTrue(md.contains("招商银行储蓄卡"))
    }

    @Test
    fun anonymizationHidesAccountNamesCounterpartyAndNotes() {
        val bundle = AiAnalysisExportEngine.build(
            input = sampleInput(),
            options = AiAnalysisExportOptions(
                range = AiAnalysisRange.LAST_30_DAYS,
                promptPreset = AiPromptPreset.RAW_DATA_ONLY,
                includeTransactionsInMarkdown = true,
                anonymizeSensitiveFields = true,
            ),
        )

        assertEquals("2026-10-31", bundle.startIso)
        assertEquals("2026-11-29", bundle.endIso)
        assertFalse(bundle.markdownReport.contains("给 AI 财务助手的分析委托"))
        assertTrue(bundle.markdownReport.contains("## 六、区间流水明细"))
        assertFalse(bundle.markdownReport.contains("招商银行储蓄卡"))
        assertFalse(bundle.markdownReport.contains("微信零钱"))
        assertFalse(bundle.markdownReport.contains("云端超市"))
        assertFalse(bundle.markdownReport.contains("退了一件"))
        assertTrue(bundle.markdownReport.contains("银行卡 #1"))
        assertTrue(bundle.markdownReport.contains("电子钱包 #1"))

        assertFalse(bundle.csvTransactions.contains("招商银行储蓄卡"))
        assertFalse(bundle.csvTransactions.contains("云端超市"))
        assertTrue(bundle.csvTransactions.contains("银行卡 #1"))
    }

    @Test
    fun csvIncludesUtf8BomEscapesRfc4180AndNeutralizesFormulaInjection() {
        val bundle = AiAnalysisExportEngine.build(
            input = sampleInput(),
            options = AiAnalysisExportOptions(
                range = AiAnalysisRange.LAST_90_DAYS,
                includeTransactionsInMarkdown = true,
                maxMarkdownTransactions = 2,
            ),
        )

        assertEquals(5, bundle.transactionCountInRange)
        assertTrue(bundle.markdownReport.contains("仅展示最近 2 笔"))

        val csv = bundle.csvTransactions
        assertTrue(csv.startsWith("\uFEFF日期,类型,分类/来源"))
        // "=危险商户, Inc." 被防公式注入且含逗号被双引号包裹
        assertTrue(csv.contains("\"'=危险商户, Inc.\""))
        // 含双引号与换行被规范转义
        assertTrue(csv.contains("\"聚餐\"\"AA\"\" 第二行\""))
        // AA 个人支出 100.00
        assertTrue(csv.contains("2026-11-20,支出,餐饮美食,200.00,100.00,微信零钱"))
    }

    @Test
    fun emptyLedgerDoesNotCrashOrDivideByZero() {
        val emptySnapshot = LedgerPlanningSnapshot(
            timeZone = "Asia/Shanghai",
            accountingCycleStartDay = 1,
            accounts = emptyList(),
            categories = emptyList(),
            sources = emptyList(),
            transactions = emptyList(),
            plans = emptyList(),
            occurrences = emptyList(),
            budgets = emptyList(),
            goals = emptyList(),
            reservations = emptyList(),
            reservationEntries = emptyList(),
        )
        val bundle = AiAnalysisExportEngine.build(
            input = AiAnalysisExportInput(
                snapshot = emptySnapshot,
                budgetMode = BudgetMode.MONTHLY,
                monthlyBudgetMinor = 0L,
                dailyBudgetMinor = 0L,
                todayIso = "2026-11-29",
            ),
            options = AiAnalysisExportOptions(includeTransactionsInMarkdown = true),
        )

        assertEquals(0, bundle.transactionCountInRange)
        assertTrue(bundle.markdownReport.contains("储蓄率：**-**"))
        assertTrue(bundle.markdownReport.contains("暂无流水记录"))
        assertTrue(bundle.csvTransactions.startsWith("\uFEFF日期,"))
    }
}

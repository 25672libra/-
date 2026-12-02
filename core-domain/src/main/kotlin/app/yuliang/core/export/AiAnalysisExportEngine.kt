package app.yuliang.core.export

import app.yuliang.core.budget.BudgetPaceEngine
import app.yuliang.core.budget.BudgetShare
import app.yuliang.core.calendar.AccountingPeriod
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.forecast.ForecastEngine
import app.yuliang.core.forecast.ForecastEventKind
import app.yuliang.core.forecast.ForecastOptions
import app.yuliang.core.ledger.BalanceCalculator
import app.yuliang.core.model.AccountSnapshot
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.AdjustmentDirection
import app.yuliang.core.model.BudgetMode
import app.yuliang.core.model.BudgetPeriod
import app.yuliang.core.model.BudgetScope
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.GoalStatus
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.PlanSchedule
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
import app.yuliang.core.planning.LedgerPlanningSnapshot
import app.yuliang.core.planning.PlanningEngine
import app.yuliang.core.stats.AssetRangePreset
import app.yuliang.core.stats.AssetReportEngine
import app.yuliang.core.stats.AssetScope
import app.yuliang.core.stats.StatisticsEngine
import java.util.Locale

enum class AiAnalysisRange(val label: String) {
    CURRENT_CYCLE("本账期"),
    LAST_30_DAYS("近30天"),
    LAST_90_DAYS("近90天"),
}

enum class AiPromptPreset(val label: String, val subtitle: String) {
    COMPREHENSIVE("全面财务体检", "收支结构、余量安全度、储蓄率与优化建议"),
    SAVING_HABITS("省钱与消费诊断", "识别高频/非必要消费、隐形订阅与降本空间"),
    CASHFLOW_DECISION("现金流与消费评估", "结合 30/90 天预测评估抗风险与大额消费空间"),
    RAW_DATA_ONLY("纯数据（无提示词）", "仅导出结构化财务数据，方便自定义提问"),
}

data class AiExportTransactionMeta(
    val id: String,
    val counterparty: String = "",
    val note: String = "",
)

data class AiAnalysisExportOptions(
    val range: AiAnalysisRange = AiAnalysisRange.CURRENT_CYCLE,
    val promptPreset: AiPromptPreset = AiPromptPreset.COMPREHENSIVE,
    val includeTransactionsInMarkdown: Boolean = false,
    val anonymizeSensitiveFields: Boolean = false,
    val maxMarkdownTransactions: Int = 120,
)

data class AiAnalysisExportInput(
    val snapshot: LedgerPlanningSnapshot,
    val budgetMode: BudgetMode,
    val monthlyBudgetMinor: Long,
    val dailyBudgetMinor: Long,
    val todayIso: String,
    val txMetaById: Map<String, AiExportTransactionMeta> = emptyMap(),
)

data class AiAnalysisBundle(
    val startIso: String,
    val endIso: String,
    val rangeLabel: String,
    val markdownReport: String,
    val csvTransactions: String,
    val transactionCountInRange: Int,
    val markdownCharCount: Int,
    val suggestedMdFileName: String,
    val suggestedCsvFileName: String,
)

/**
 * 纯本地 AI 财务分析打包引擎（零持久化副作用、零网络依赖）：
 * 将个人财务全景（承诺后余量、预算节奏、区间收支与分类排行、固定账单与专款目标、30/90 天预测及明细 CSV）
 * 格式化为适配 ChatGPT / Claude / Gemini / DeepSeek 等主流 AI 的高质量中文 Markdown 分析包与 RFC-4180 CSV。
 */
object AiAnalysisExportEngine {

    fun resolveRange(
        range: AiAnalysisRange,
        todayIso: String,
        accountingCycleStartDay: Int,
    ): Pair<String, String> {
        val today = LedgerDate.parse(todayIso)
        return when (range) {
            AiAnalysisRange.CURRENT_CYCLE -> {
                val period = AccountingPeriod.forDate(today, accountingCycleStartDay)
                period.startIso to period.endIso
            }
            AiAnalysisRange.LAST_30_DAYS -> {
                LedgerDate.format(today.minusDays(29L)) to todayIso
            }
            AiAnalysisRange.LAST_90_DAYS -> {
                LedgerDate.format(today.minusDays(89L)) to todayIso
            }
        }
    }

    fun build(
        input: AiAnalysisExportInput,
        options: AiAnalysisExportOptions = AiAnalysisExportOptions(),
    ): AiAnalysisBundle {
        val snapshot = input.snapshot
        val todayIso = input.todayIso
        val today = LedgerDate.parse(todayIso)
        val (startIso, endIso) = resolveRange(
            range = options.range,
            todayIso = todayIso,
            accountingCycleStartDay = snapshot.accountingCycleStartDay,
        )

        val accountNameMap = buildAccountNameMap(snapshot.accounts, options.anonymizeSensitiveFields)
        val categoryMap = snapshot.categories.associateBy { it.id }
        val sourceMap = snapshot.sources.associateBy { it.id }
        val partialRefundMap = buildPartialRefundMap(snapshot.transactions)

        val accountBalances = BalanceCalculator.computeAccountBalances(snapshot.accounts, snapshot.transactions)
        val totalBalanceMinor = BalanceCalculator.computeTotalBalance(accountBalances)
        val resBalances = PlanningEngine.allReservationBalances(snapshot.reservationEntries)
        val totalReservedMinor = PlanningEngine.totalReserved(snapshot.reservationEntries)
        val freeCashMinor = Money.safeAdd(totalBalanceMinor, -totalReservedMinor)

        val end30Iso = LedgerDate.addDays(todayIso, 29L)
        val end90Iso = LedgerDate.addDays(todayIso, 89L)
        val commitments30 = PlanningEngine.computeCommitments(snapshot, totalBalanceMinor, todayIso, end30Iso)
        val commitments90 = PlanningEngine.computeCommitments(snapshot, totalBalanceMinor, todayIso, end90Iso)

        val currentPeriod = AccountingPeriod.forDate(today, snapshot.accountingCycleStartDay)
        val periodSnapshots = snapshot.transactions.filter { it.date in currentPeriod.startIso..currentPeriod.endIso }
        val periodExpenseSummary = BudgetShare.summarizeExpenses(periodSnapshots)
        val todayExpenseSummary = BudgetShare.summarizeExpenses(snapshot.transactions.filter { it.date == todayIso })
        val budgetPace = BudgetPaceEngine.compute(
            mode = input.budgetMode,
            monthlyBudgetMinor = input.monthlyBudgetMinor,
            dailyBudgetMinor = input.dailyBudgetMinor,
            periodSpentMinor = periodExpenseSummary.budgetExpenseMinor,
            todaySpentMinor = todayExpenseSummary.budgetExpenseMinor,
            today = today,
            period = currentPeriod,
        )

        val rangeTxs = snapshot.transactions
            .filter { it.date in startIso..endIso }
            .sortedWith(compareByDescending<TransactionSnapshot> { it.date }.thenBy { it.id })

        val rangeSummary = computeRangeSummary(
            rangeTxs = rangeTxs,
            partialRefundMap = partialRefundMap,
            categoryMap = categoryMap,
        )

        val assetReport = AssetReportEngine.compute(
            snapshot = snapshot,
            scope = AssetScope.All,
            preset = AssetRangePreset.CUSTOM,
            todayIso = todayIso,
            customStartIso = startIso,
            customEndIso = endIso,
        )

        val statsReport = StatisticsEngine.compute(
            snapshot = snapshot,
            month = todayIso.substring(0, 7),
            useAccountingCycle = options.range == AiAnalysisRange.CURRENT_CYCLE,
            todayIso = todayIso,
        )

        val forecast30 = ForecastEngine.forecast(
            snapshot = snapshot,
            options = ForecastOptions(days = 30),
            startIso = todayIso,
        )
        val forecast90 = ForecastEngine.forecast(
            snapshot = snapshot,
            options = ForecastOptions(days = 90),
            startIso = todayIso,
        )

        val md = buildString {
            appendPromptHeader(options, startIso, endIso, todayIso)
            appendOverviewSection(
                snapshot = snapshot,
                todayIso = todayIso,
                startIso = startIso,
                endIso = endIso,
                rangeLabel = options.range.label,
                totalBalanceMinor = totalBalanceMinor,
                totalReservedMinor = totalReservedMinor,
                freeCashMinor = freeCashMinor,
                commitments30 = commitments30,
                commitments90 = commitments90,
                accountBalances = accountBalances,
                accountNameMap = accountNameMap,
                anonymized = options.anonymizeSensitiveFields,
            )
            appendBudgetPaceSection(
                snapshot = snapshot,
                currentPeriod = currentPeriod,
                todayIso = todayIso,
                budgetMode = input.budgetMode,
                budgetPace = budgetPace,
                categoryMap = categoryMap,
            )
            appendIncomeExpenseSection(
                rangeLabel = options.range.label,
                startIso = startIso,
                endIso = endIso,
                summary = rangeSummary,
                assetOpeningMinor = assetReport.openingBalanceMinor,
                assetEndingMinor = assetReport.endingBalanceMinor,
                assetChangeMinor = assetReport.periodBalanceChangeMinor,
                assetChangeRatio = assetReport.periodChangeRatio,
                trend = statsReport.trend,
            )
            appendPlanningSection(
                snapshot = snapshot,
                todayIso = todayIso,
                end30Iso = end30Iso,
                accountNameMap = accountNameMap,
                categoryMap = categoryMap,
                resBalances = resBalances,
                goals = statsReport.goals,
            )
            appendForecastSection(
                forecast30 = forecast30,
                forecast90 = forecast90,
                accountNameMap = accountNameMap,
            )
            if (options.includeTransactionsInMarkdown) {
                appendMarkdownTransactionsSection(
                    rangeTxs = rangeTxs,
                    txMetaById = input.txMetaById,
                    partialRefundMap = partialRefundMap,
                    accountNameMap = accountNameMap,
                    categoryMap = categoryMap,
                    sourceMap = sourceMap,
                    anonymized = options.anonymizeSensitiveFields,
                    maxRows = options.maxMarkdownTransactions.coerceAtLeast(1),
                )
            }
        }

        val csv = buildCsv(
            rangeTxs = rangeTxs,
            txMetaById = input.txMetaById,
            partialRefundMap = partialRefundMap,
            accountNameMap = accountNameMap,
            categoryMap = categoryMap,
            sourceMap = sourceMap,
            anonymized = options.anonymizeSensitiveFields,
        )

        return AiAnalysisBundle(
            startIso = startIso,
            endIso = endIso,
            rangeLabel = options.range.label,
            markdownReport = md,
            csvTransactions = csv,
            transactionCountInRange = rangeTxs.size,
            markdownCharCount = md.length,
            suggestedMdFileName = "yuliang-ai-report-$endIso.md",
            suggestedCsvFileName = "yuliang-transactions-${startIso}_$endIso.csv",
        )
    }

    private fun buildAccountNameMap(
        accounts: List<AccountSnapshot>,
        anonymized: Boolean,
    ): Map<String, String> {
        if (!anonymized) {
            return accounts.associate { it.id to it.name }
        }
        val counters = HashMap<AccountType, Int>()
        val result = LinkedHashMap<String, String>(accounts.size)
        for (acc in accounts) {
            val next = counters.getOrDefault(acc.type, 0) + 1
            counters[acc.type] = next
            result[acc.id] = "${accountTypeLabel(acc.type)} #$next"
        }
        return result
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

    private data class CategoryAggregate(
        val name: String,
        val amountMinor: Long,
        val count: Int,
        val ratio: Double,
    )

    private data class RangeSummary(
        val incomeMinor: Long,
        val faceExpenseMinor: Long,
        val personalExpenseMinor: Long,
        val netMinor: Long,
        val savingRatePercent: Double?,
        val txCount: Int,
        val expenseCategories: List<CategoryAggregate>,
        val incomeCategories: List<CategoryAggregate>,
    )

    private fun computeRangeSummary(
        rangeTxs: List<TransactionSnapshot>,
        partialRefundMap: Map<String, Long>,
        categoryMap: Map<String, app.yuliang.core.model.CategorySnapshot>,
    ): RangeSummary {
        var income = 0L
        var faceExpense = 0L
        var personalExpense = 0L
        val expByCat = HashMap<String, Pair<Long, Int>>()
        val incByCat = HashMap<String, Pair<Long, Int>>()

        for (tx in rangeTxs) {
            when (tx.type) {
                TransactionType.INCOME -> {
                    if (tx.refundMark != RefundMark.REFUND_INCOME) {
                        income = Money.safeAdd(income, tx.amountMinor)
                        val catKey = tx.categoryId ?: "__uncategorized_income__"
                        val prev = incByCat[catKey] ?: (0L to 0)
                        incByCat[catKey] = Money.safeAdd(prev.first, tx.amountMinor) to (prev.second + 1)
                    }
                }
                TransactionType.EXPENSE -> {
                    faceExpense = Money.safeAdd(faceExpense, tx.amountMinor)
                    val personal = BudgetShare.personalExpenseContribution(
                        amountMinor = tx.amountMinor,
                        refundMark = tx.refundMark,
                        refundedMinor = partialRefundMap.getOrDefault(tx.id, 0L),
                        aaShares = tx.aaShares,
                    )
                    personalExpense = Money.safeAdd(personalExpense, personal)
                    val catKey = tx.categoryId ?: "__uncategorized_expense__"
                    val prev = expByCat[catKey] ?: (0L to 0)
                    expByCat[catKey] = Money.safeAdd(prev.first, personal) to (prev.second + 1)
                }
                TransactionType.TRANSFER, TransactionType.ADJUSTMENT -> Unit
            }
        }

        val net = Money.safeAdd(income, -personalExpense)
        val savingRate = if (income > 0L) (net.toDouble() / income.toDouble()) * 100.0 else null

        val expenseCategories = expByCat.entries
            .map { (catId, pair) ->
                val name = categoryMap[catId]?.name ?: "未分类"
                val ratio = if (personalExpense > 0L) pair.first.toDouble() / personalExpense.toDouble() else 0.0
                CategoryAggregate(name = name, amountMinor = pair.first, count = pair.second, ratio = ratio)
            }
            .sortedWith(compareByDescending<CategoryAggregate> { it.amountMinor }.thenBy { it.name })

        val incomeCategories = incByCat.entries
            .map { (catId, pair) ->
                val name = categoryMap[catId]?.name ?: "其他收入"
                val ratio = if (income > 0L) pair.first.toDouble() / income.toDouble() else 0.0
                CategoryAggregate(name = name, amountMinor = pair.first, count = pair.second, ratio = ratio)
            }
            .sortedWith(compareByDescending<CategoryAggregate> { it.amountMinor }.thenBy { it.name })

        return RangeSummary(
            incomeMinor = income,
            faceExpenseMinor = faceExpense,
            personalExpenseMinor = personalExpense,
            netMinor = net,
            savingRatePercent = savingRate,
            txCount = rangeTxs.size,
            expenseCategories = expenseCategories,
            incomeCategories = incomeCategories,
        )
    }

    private fun StringBuilder.appendPromptHeader(
        options: AiAnalysisExportOptions,
        startIso: String,
        endIso: String,
        todayIso: String,
    ) {
        if (options.promptPreset != AiPromptPreset.RAW_DATA_ONLY) {
            appendLine("# 给 AI 财务助手的分析委托（${options.promptPreset.label}）")
            appendLine()
            appendLine("请你作为一名严谨、务实的个人财务分析顾问，基于下方由「余量 Yuliang」离线账本导出的结构化财务数据（统计区间 `$startIso` 至 `$endIso`，基准日 `$todayIso`），为我输出一份清晰的中文分析报告。")
            appendLine()
            when (options.promptPreset) {
                AiPromptPreset.COMPREHENSIVE -> {
                    appendLine("## 重点分析目标")
                    appendLine("1. **财务健康总评**：评估当前真实余量、自由现金与 30/90 天待付承诺后的安全垫是否充足。")
                    appendLine("2. **收支与储蓄结构**：拆解收入来源、个人实际支出排行与储蓄率变化，指出最值得关注的 2-3 个开支项。")
                    appendLine("3. **预算与现金流节奏**：对照当前预算进度与未来 30/90 天预测，指出潜在缺口或紧缩时段，并给出 **3 条可直接落地的行动建议**。")
                }
                AiPromptPreset.SAVING_HABITS -> {
                    appendLine("## 重点分析目标")
                    appendLine("1. **高频与非必要消费诊断**：从分类占比、笔数与单笔均值出发，识别容易产生隐形流失的消费习惯。")
                    appendLine("2. **固定订阅与周期账单审视**：检查活跃固定账单与订阅项目占自由现金的比例，找出可优化或整合的固定开销。")
                    appendLine("3. **具体降本方案**：在不明显降低生活质量的前提下，给出 **3 条可量化的月度省钱建议**（注明预计可节省金额区间）。")
                }
                AiPromptPreset.CASHFLOW_DECISION -> {
                    appendLine("## 重点分析目标")
                    appendLine("1. **未来 30/90 天现金流压力测试**：重点检查最低自由余量出现日期、未覆盖待付账单与赤字风险点。")
                    appendLine("2. **专款与大额消费评估**：结合当前自由现金、目标预留进度与已承诺账单，评估当前最多能安全拿出多少资金用于非必要大额消费或投资。")
                    appendLine("3. **资金调拨与节奏建议**：给出 **3 条资金安排建议**（如提前预留、分批消费或错开账单高峰）。")
                }
                AiPromptPreset.RAW_DATA_ONLY -> Unit
            }
            appendLine()
            appendLine("## 数据口径说明")
            appendLine("- 支出金额已按「余量」个人实际口径折算：自动扣除全额/部分退款，AA 消费仅计入个人承担份额；内部转账与余额校正不计入收支。")
            appendLine("- `承诺后可支配余量 = 总净余额 - 专款预留总额 - 窗口内未覆盖待付账单`。")
            appendLine("- 请先给出「一句话核心结论」，再分点输出「风险与异常提醒」和「3 条可执行建议」。")
            appendLine()
            appendLine("---")
            appendLine()
        } else {
            appendLine("# 余量 Yuliang 财务数据导出（$startIso 至 $endIso）")
            appendLine()
        }
    }

    private fun StringBuilder.appendOverviewSection(
        snapshot: LedgerPlanningSnapshot,
        todayIso: String,
        startIso: String,
        endIso: String,
        rangeLabel: String,
        totalBalanceMinor: Long,
        totalReservedMinor: Long,
        freeCashMinor: Long,
        commitments30: app.yuliang.core.planning.CommitmentsSummary,
        commitments90: app.yuliang.core.planning.CommitmentsSummary,
        accountBalances: Map<String, Long>,
        accountNameMap: Map<String, String>,
        anonymized: Boolean,
    ) {
        appendLine("## 一、账本概览与承诺后余量")
        appendLine("- 统计区间：**$rangeLabel**（`$startIso` ~ `$endIso`）｜基准日：`$todayIso`｜会计周期起始日：每月 ${if (snapshot.accountingCycleStartDay == 0) "月末" else "${snapshot.accountingCycleStartDay} 日"}｜时区：`${snapshot.timeZone}`")
        if (anonymized) {
            appendLine("- 隐私模式：**已开启脱敏**（账户名已按类型编号替代，商户与备注已隐藏）")
        }
        appendLine("- 总净余额：**${Money.formatYuan(totalBalanceMinor, withSymbol = true)}**")
        appendLine("- 专款预留总额：${Money.formatYuan(totalReservedMinor, withSymbol = true)}")
        appendLine("- 当前自由现金（总净余额 - 专款预留）：**${Money.formatYuan(freeCashMinor, withSymbol = true)}**")
        appendLine("- 未来 30 天承诺：待付账单 ${Money.formatYuan(commitments30.billsMinor, withSymbol = true)}（未覆盖 ${Money.formatYuan(commitments30.uncoveredBillsMinor, withSymbol = true)}），预计收入 ${Money.formatYuan(commitments30.incomeMinor, withSymbol = true)}，**30天承诺后余量 ${Money.formatYuan(commitments30.availableAfterCommitmentsMinor, withSymbol = true)}**")
        appendLine("- 未来 90 天承诺：待付账单 ${Money.formatYuan(commitments90.billsMinor, withSymbol = true)}（未覆盖 ${Money.formatYuan(commitments90.uncoveredBillsMinor, withSymbol = true)}），预计收入 ${Money.formatYuan(commitments90.incomeMinor, withSymbol = true)}，**90天承诺后余量 ${Money.formatYuan(commitments90.availableAfterCommitmentsMinor, withSymbol = true)}**")
        appendLine()

        val displayAccounts = snapshot.accounts
            .filter { it.archivedAt == null || accountBalances.getOrDefault(it.id, 0L) != 0L }
            .sortedWith(compareBy<AccountSnapshot>({ it.archivedAt != null }, { -accountBalances.getOrDefault(it.id, 0L) }, { it.name }))
        if (displayAccounts.isNotEmpty()) {
            appendLine("### 账户余额分布")
            appendLine("| 账户 | 类型 | 当前余额 | 状态 |")
            appendLine("| --- | --- | ---: | --- |")
            for (acc in displayAccounts) {
                val bal = accountBalances.getOrDefault(acc.id, 0L)
                val name = sanitizeMarkdownCell(accountNameMap[acc.id] ?: acc.name)
                val status = if (acc.archivedAt == null) "活跃" else "已归档"
                appendLine("| $name | ${accountTypeLabel(acc.type)} | ${Money.formatYuan(bal, withSymbol = true)} | $status |")
            }
            appendLine()
        }
    }

    private fun StringBuilder.appendBudgetPaceSection(
        snapshot: LedgerPlanningSnapshot,
        currentPeriod: AccountingPeriod.Window,
        todayIso: String,
        budgetMode: BudgetMode,
        budgetPace: BudgetPaceEngine.PaceSnapshot?,
        categoryMap: Map<String, app.yuliang.core.model.CategorySnapshot>,
    ) {
        appendLine("## 二、当期预算节奏（${currentPeriod.startIso} ~ ${currentPeriod.endIso}）")
        if (budgetPace == null) {
            appendLine("- 全局预算：未设置周期预算或日预算。")
        } else {
            val modeText = if (budgetMode == BudgetMode.MONTHLY) "月预算模式" else "日预算模式"
            appendLine("- 预算模式：$modeText｜周期有效总预算：**${Money.formatYuan(budgetPace.effectiveBudgetMinor, withSymbol = true)}**")
            appendLine("- 本期已用预算：${Money.formatYuan(budgetPace.spentMinor, withSymbol = true)}（${formatPercent(budgetPace.spentRatio)}）｜周期剩余：**${Money.formatYuan(budgetPace.remainingMinor, withSymbol = true)}**（${formatPercent(budgetPace.remainingRatio)}）")
            appendLine("- 剩余天数：${budgetPace.daysRemaining}/${budgetPace.totalDays} 天｜节奏状态：**${paceLevelLabel(budgetPace.paceLevel)}**")
            appendLine("- 建议日均额度：${Money.formatYuan(budgetPace.suggestedDailyMinor, withSymbol = true)}｜今日已用：${Money.formatYuan(budgetPace.todaySpentMinor, withSymbol = true)}｜本日剩余：${Money.formatYuan(budgetPace.todayRemainingMinor, withSymbol = true)}")
        }

        val activeCategoryBudgets = snapshot.budgets.filter {
            it.scope == BudgetScope.CATEGORY &&
                it.effectiveFrom <= todayIso &&
                (it.effectiveTo == null || it.effectiveTo >= todayIso)
        }
        if (activeCategoryBudgets.isNotEmpty()) {
            appendLine()
            appendLine("### 分类预算执行情况")
            appendLine("| 分类 | 周期 | 限额 | 已使用 | 剩余 |")
            appendLine("| --- | --- | ---: | ---: | ---: |")
            for (b in activeCategoryBudgets) {
                val catName = sanitizeMarkdownCell(categoryMap[b.categoryId]?.name ?: "未命名分类")
                val periodText = if (b.period == BudgetPeriod.MONTHLY) "每账期" else "每日"
                val used = PlanningEngine.budgetUsed(snapshot.transactions, b, todayIso, snapshot.accountingCycleStartDay)
                val rem = Money.safeAdd(b.amountMinor, -used)
                appendLine("| $catName | $periodText | ${Money.formatYuan(b.amountMinor, withSymbol = true)} | ${Money.formatYuan(used, withSymbol = true)} | ${Money.formatYuan(rem, withSymbol = true)} |")
            }
        }
        appendLine()
    }

    private fun StringBuilder.appendIncomeExpenseSection(
        rangeLabel: String,
        startIso: String,
        endIso: String,
        summary: RangeSummary,
        assetOpeningMinor: Long,
        assetEndingMinor: Long,
        assetChangeMinor: Long,
        assetChangeRatio: Double?,
        trend: List<app.yuliang.core.stats.MonthTrendPoint>,
    ) {
        appendLine("## 三、区间收支结构与资产变化（$rangeLabel：$startIso ~ $endIso）")
        val savingRateText = summary.savingRatePercent?.let {
            String.format(Locale.CHINA, "%.1f%%", it)
        } ?: "-"
        appendLine("- 区间总收入（不含退款）：**${Money.formatYuan(summary.incomeMinor, withSymbol = true)}**")
        appendLine("- 区间个人实际支出（已扣退款/按 AA 折算）：**${Money.formatYuan(summary.personalExpenseMinor, withSymbol = true)}**（账面支出 ${Money.formatYuan(summary.faceExpenseMinor, withSymbol = true)}）")
        appendLine("- 区间净结余：**${Money.formatYuan(summary.netMinor, withSymbol = true, showPlus = true)}**｜储蓄率：**$savingRateText**｜区间流水总数：${summary.txCount} 笔")
        val ratioText = assetChangeRatio?.let { String.format(Locale.CHINA, "%+.2f%%", it * 100.0) } ?: "期初为 ¥0.00"
        appendLine("- 期间净资产变动：期初 ${Money.formatYuan(assetOpeningMinor, withSymbol = true)} → 期末 ${Money.formatYuan(assetEndingMinor, withSymbol = true)}（净变化 ${Money.formatYuan(assetChangeMinor, withSymbol = true, showPlus = true)}，$ratioText）")
        appendLine()

        if (summary.expenseCategories.isNotEmpty()) {
            appendLine("### 支出分类排行（按个人实际支出）")
            appendLine("| 分类 | 金额 | 占比 | 笔数 |")
            appendLine("| --- | ---: | ---: | ---: |")
            for (cat in summary.expenseCategories) {
                appendLine("| ${sanitizeMarkdownCell(cat.name)} | ${Money.formatYuan(cat.amountMinor, withSymbol = true)} | ${formatPercent(cat.ratio.toFloat())} | ${cat.count} |")
            }
            appendLine()
        }

        if (summary.incomeCategories.isNotEmpty()) {
            appendLine("### 收入分类汇总")
            appendLine("| 分类 | 金额 | 占比 | 笔数 |")
            appendLine("| --- | ---: | ---: | ---: |")
            for (cat in summary.incomeCategories) {
                appendLine("| ${sanitizeMarkdownCell(cat.name)} | ${Money.formatYuan(cat.amountMinor, withSymbol = true)} | ${formatPercent(cat.ratio.toFloat())} | ${cat.count} |")
            }
            appendLine()
        }

        if (trend.isNotEmpty()) {
            appendLine("### 近 6 期月度收支趋势")
            appendLine("| 期次 | 区间 | 收入 | 支出 | 净结余 |")
            appendLine("| --- | --- | ---: | ---: | ---: |")
            for (pt in trend) {
                appendLine("| ${pt.month} | ${pt.startIso}~${pt.endIso} | ${Money.formatYuan(pt.incomeMinor, withSymbol = true)} | ${Money.formatYuan(pt.expenseMinor, withSymbol = true)} | ${Money.formatYuan(pt.netMinor, withSymbol = true, showPlus = true)} |")
            }
            appendLine()
        }
    }

    private fun StringBuilder.appendPlanningSection(
        snapshot: LedgerPlanningSnapshot,
        todayIso: String,
        end30Iso: String,
        accountNameMap: Map<String, String>,
        categoryMap: Map<String, app.yuliang.core.model.CategorySnapshot>,
        resBalances: Map<String, Long>,
        goals: List<app.yuliang.core.stats.GoalProgressItem>,
    ) {
        appendLine("## 四、固定账单、订阅与专款目标")
        val activePlans = snapshot.plans.filter { it.active }
        if (activePlans.isEmpty()) {
            appendLine("- 活跃固定计划/订阅：暂无。")
        } else {
            appendLine("### 活跃固定计划（共 ${activePlans.size} 项）")
            appendLine("| 名称 | 类型 | 周期 | 金额 | 分类 | 账户 |")
            appendLine("| --- | --- | --- | ---: | --- | --- |")
            for (p in activePlans) {
                val kindText = if (p.kind == PlanKind.INCOME) "预计收入" else "固定账单"
                val schedText = when (p.schedule) {
                    PlanSchedule.ONCE -> "单次"
                    PlanSchedule.MONTHLY -> if (p.intervalMonths == 1) "每月" else "每 ${p.intervalMonths} 个月"
                }
                val catName = sanitizeMarkdownCell(categoryMap[p.categoryId]?.name ?: "-")
                val accName = sanitizeMarkdownCell(p.accountId?.let { accountNameMap[it] } ?: "未指定账户")
                appendLine("| ${sanitizeMarkdownCell(p.name)} | $kindText | $schedText | ${Money.formatYuan(p.amountMinor, withSymbol = true)} | $catName | $accName |")
            }
        }
        appendLine()

        val settledIds = PlanningEngine.settledOccurrenceIds(snapshot.transactions)
        val pending30 = snapshot.occurrences
            .filter { PlanningEngine.isPending(it, settledIds) && it.dueDate <= end30Iso }
            .sortedBy { it.dueDate }
        if (pending30.isNotEmpty()) {
            appendLine("### 未来 30 天待处理计划明细（共 ${pending30.size} 笔）")
            appendLine("| 到期日 | 名称 | 类型 | 金额 | 账户 |")
            appendLine("| --- | --- | --- | ---: | --- |")
            for (occ in pending30.take(20)) {
                val kindText = if (occ.kind == PlanKind.INCOME) "收入" else "账单"
                val accName = sanitizeMarkdownCell(occ.accountId?.let { accountNameMap[it] } ?: "未指定")
                val overdueTag = if (occ.dueDate < todayIso) "（已逾期）" else ""
                appendLine("| ${occ.dueDate}$overdueTag | ${sanitizeMarkdownCell(occ.nameSnapshot)} | $kindText | ${Money.formatYuan(occ.expectedAmountMinor, withSymbol = true)} | $accName |")
            }
            if (pending30.size > 20) {
                appendLine("- （仅展示前 20 笔，其余 ${pending30.size - 20} 笔已纳入余量与现金流预测计算）")
            }
            appendLine()
        }

        val activeGoals = goals.filter { it.status == GoalStatus.ACTIVE }
        if (activeGoals.isNotEmpty()) {
            appendLine("### 活跃储蓄/消费目标")
            appendLine("| 目标 | 目标金额 | 已预留 | 进度 | 截止日 | 缺口与日均建议 |")
            appendLine("| --- | ---: | ---: | ---: | --- | --- |")
            for (g in activeGoals) {
                val pct = formatPercent(g.progressRatio.toFloat())
                val adviceText = if (g.savingsAdvice.gapMinor <= 0L) {
                    "已达成"
                } else {
                    val daily = g.savingsAdvice.dailyMinor?.let { "，日均需存 ${Money.formatYuan(it, withSymbol = true)}" }.orEmpty()
                    "还差 ${Money.formatYuan(g.savingsAdvice.gapMinor, withSymbol = true)}$daily"
                }
                appendLine("| ${sanitizeMarkdownCell(g.name)} | ${Money.formatYuan(g.targetAmountMinor, withSymbol = true)} | ${Money.formatYuan(g.reservedMinor, withSymbol = true)} | $pct | ${g.deadline ?: "-"} | $adviceText |")
            }
            appendLine()
        }

        val activeReservations = snapshot.reservations.filter { it.archivedAt == null }
        if (activeReservations.isNotEmpty()) {
            appendLine("### 专款容器当前余额")
            for (r in activeReservations) {
                val bal = resBalances.getOrDefault(r.id, 0L)
                val targetLabel = when (r.targetType) {
                    ReservationTargetType.GOAL -> "目标专款"
                    ReservationTargetType.OCCURRENCE -> "账单专款"
                    ReservationTargetType.FREE -> "自由专款"
                }
                appendLine("- ${sanitizeMarkdownCell(r.name)}（$targetLabel）：${Money.formatYuan(bal, withSymbol = true)}")
            }
            appendLine()
        }
    }

    private fun StringBuilder.appendForecastSection(
        forecast30: app.yuliang.core.forecast.ForecastResult,
        forecast90: app.yuliang.core.forecast.ForecastResult,
        accountNameMap: Map<String, String>,
    ) {
        appendLine("## 五、30 天与 90 天现金流预测摘要")
        appendForecastWindowSummary("30天预测", forecast30)
        appendForecastWindowSummary("90天预测", forecast90)

        if (forecast30.events.isNotEmpty()) {
            appendLine()
            appendLine("### 未来 30 天关键预测事件（最多展示 15 条）")
            appendLine("| 日期 | 事项 | 类型 | 金额 | 账户 |")
            appendLine("| --- | --- | --- | ---: | --- |")
            for (ev in forecast30.events.take(15)) {
                val kindText = when (ev.kind) {
                    ForecastEventKind.INCOME -> "预计收入"
                    ForecastEventKind.BILL -> "固定账单"
                    ForecastEventKind.DAILY_BUDGET -> "预算假设"
                    ForecastEventKind.PURCHASE -> "模拟购买"
                }
                val accName = sanitizeMarkdownCell(ev.accountId?.let { accountNameMap[it] } ?: "未指定账户")
                appendLine("| ${ev.date} | ${sanitizeMarkdownCell(ev.name)} | $kindText | ${Money.formatYuan(ev.amountMinor, withSymbol = true)} | $accName |")
            }
        }
        appendLine()
    }

    private fun StringBuilder.appendForecastWindowSummary(
        title: String,
        f: app.yuliang.core.forecast.ForecastResult,
    ) {
        val gapStatus = when {
            f.gaps.isEmpty() -> "无缺口风险"
            else -> {
                val first = f.gaps.first()
                "存在 ${f.gaps.size} 处资金缺口预警（首个：${first.date}「${sanitizeMarkdownCell(first.name)}」，自由余量 ${Money.formatYuan(first.freeMinor, withSymbol = true)}）"
            }
        }
        appendLine("- **$title（${f.start} ~ ${f.end}）**：最低总现金 **${Money.formatYuan(f.lowCash.amountMinor, withSymbol = true)}**（${f.lowCash.date}）｜最低自由余量 **${Money.formatYuan(f.lowFree.amountMinor, withSymbol = true)}**（${f.lowFree.date}）｜$gapStatus")
    }

    private fun StringBuilder.appendMarkdownTransactionsSection(
        rangeTxs: List<TransactionSnapshot>,
        txMetaById: Map<String, AiExportTransactionMeta>,
        partialRefundMap: Map<String, Long>,
        accountNameMap: Map<String, String>,
        categoryMap: Map<String, app.yuliang.core.model.CategorySnapshot>,
        sourceMap: Map<String, app.yuliang.core.model.IncomeSourceSnapshot>,
        anonymized: Boolean,
        maxRows: Int,
    ) {
        appendLine("## 六、区间流水明细")
        if (rangeTxs.isEmpty()) {
            appendLine("- 所选区间内暂无流水记录。")
            appendLine()
            return
        }
        val slice = rangeTxs.take(maxRows)
        if (rangeTxs.size > slice.size) {
            appendLine("- 共 ${rangeTxs.size} 笔流水，为控制上下文长度仅展示最近 ${slice.size} 笔（完整明细请附带导出的 CSV 文件）。")
        } else {
            appendLine("- 共 ${rangeTxs.size} 笔流水（按日期倒序）：")
        }
        appendLine()
        if (anonymized) {
            appendLine("| 日期 | 类型 | 分类/来源 | 账面金额 | 个人实际支出 | 账户 | 属性 |")
            appendLine("| --- | --- | --- | ---: | ---: | --- | --- |")
        } else {
            appendLine("| 日期 | 类型 | 分类/来源 | 账面金额 | 个人实际支出 | 账户 | 对方与备注 | 属性 |")
            appendLine("| --- | --- | --- | ---: | ---: | --- | --- | --- |")
        }

        for (tx in slice) {
            val typeLabel = txTypeLabel(tx)
            val catOrSource = resolveCategoryOrSource(tx, categoryMap, sourceMap)
            val accText = resolveAccountColumn(tx, accountNameMap)
            val personalText = resolvePersonalExpenseDisplay(tx, partialRefundMap)
            val tags = resolveTags(tx)
            if (anonymized) {
                appendLine("| ${tx.date} | $typeLabel | ${sanitizeMarkdownCell(catOrSource)} | ${Money.formatYuan(tx.amountMinor, withSymbol = true)} | $personalText | ${sanitizeMarkdownCell(accText)} | $tags |")
            } else {
                val meta = txMetaById[tx.id]
                val detail = listOfNotNull(
                    meta?.counterparty?.takeIf { it.isNotBlank() },
                    meta?.note?.takeIf { it.isNotBlank() },
                ).joinToString(" · ").ifBlank { "-" }
                appendLine("| ${tx.date} | $typeLabel | ${sanitizeMarkdownCell(catOrSource)} | ${Money.formatYuan(tx.amountMinor, withSymbol = true)} | $personalText | ${sanitizeMarkdownCell(accText)} | ${sanitizeMarkdownCell(detail)} | $tags |")
            }
        }
        appendLine()
    }

    private fun buildCsv(
        rangeTxs: List<TransactionSnapshot>,
        txMetaById: Map<String, AiExportTransactionMeta>,
        partialRefundMap: Map<String, Long>,
        accountNameMap: Map<String, String>,
        categoryMap: Map<String, app.yuliang.core.model.CategorySnapshot>,
        sourceMap: Map<String, app.yuliang.core.model.IncomeSourceSnapshot>,
        anonymized: Boolean,
    ): String = buildString {
        append('\uFEFF')
        appendLine("日期,类型,分类/来源,账面金额(元),个人实际支出(元),账户,转入账户,属性标签,交易对方,备注")
        for (tx in rangeTxs) {
            val typeLabel = txTypeLabel(tx)
            val catOrSource = resolveCategoryOrSource(tx, categoryMap, sourceMap)
            val faceAmount = when (tx.type) {
                TransactionType.ADJUSTMENT -> {
                    val signed = if (tx.direction == AdjustmentDirection.DECREASE) -tx.amountMinor else tx.amountMinor
                    Money.formatYuan(signed, withSymbol = false)
                }
                else -> Money.formatYuan(tx.amountMinor, withSymbol = false)
            }
            val personalExpense = if (tx.type == TransactionType.EXPENSE) {
                val personal = BudgetShare.personalExpenseContribution(
                    amountMinor = tx.amountMinor,
                    refundMark = tx.refundMark,
                    refundedMinor = partialRefundMap.getOrDefault(tx.id, 0L),
                    aaShares = tx.aaShares,
                )
                Money.formatYuan(personal, withSymbol = false)
            } else {
                ""
            }
            val accountName = accountNameMap[tx.accountId] ?: tx.accountId
            val toAccountName = tx.toAccountId?.let { accountNameMap[it] ?: it }.orEmpty()
            val tags = resolveTags(tx)
            val meta = txMetaById[tx.id]
            val counterparty = if (anonymized) "" else meta?.counterparty.orEmpty()
            val note = if (anonymized) "" else meta?.note.orEmpty()

            val row = listOf(
                escapeCsvTextCell(tx.date, neutralizeFormula = false),
                escapeCsvTextCell(typeLabel, neutralizeFormula = true),
                escapeCsvTextCell(catOrSource, neutralizeFormula = true),
                escapeCsvTextCell(faceAmount, neutralizeFormula = false),
                escapeCsvTextCell(personalExpense, neutralizeFormula = false),
                escapeCsvTextCell(accountName, neutralizeFormula = true),
                escapeCsvTextCell(toAccountName, neutralizeFormula = true),
                escapeCsvTextCell(tags, neutralizeFormula = true),
                escapeCsvTextCell(counterparty, neutralizeFormula = true),
                escapeCsvTextCell(note, neutralizeFormula = true),
            )
            appendLine(row.joinToString(","))
        }
    }

    private fun escapeCsvTextCell(raw: String, neutralizeFormula: Boolean): String {
        val cleaned = raw.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
        val safe = if (neutralizeFormula && cleaned.isNotEmpty() && cleaned[0] in charArrayOf('=', '+', '-', '@', '\t')) {
            "'$cleaned"
        } else {
            cleaned
        }
        val needsQuote = safe.contains(',') || safe.contains('"') || safe.contains('\n') || safe.contains('\r')
        return if (needsQuote) {
            "\"${safe.replace("\"", "\"\"")}\""
        } else {
            safe
        }
    }

    private fun sanitizeMarkdownCell(raw: String): String =
        raw.replace("|", "\\|").replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').trim().ifEmpty { "-" }

    private fun resolveCategoryOrSource(
        tx: TransactionSnapshot,
        categoryMap: Map<String, app.yuliang.core.model.CategorySnapshot>,
        sourceMap: Map<String, app.yuliang.core.model.IncomeSourceSnapshot>,
    ): String = when (tx.type) {
        TransactionType.EXPENSE -> categoryMap[tx.categoryId]?.name ?: "未分类"
        TransactionType.INCOME -> {
            val cat = categoryMap[tx.categoryId]?.name
            val src = tx.sourceId?.let { sourceMap[it]?.name }
            listOfNotNull(cat, src).joinToString(" / ").ifBlank { "未分类收入" }
        }
        TransactionType.TRANSFER -> "账户互转"
        TransactionType.ADJUSTMENT -> "余额校正"
    }

    private fun resolveAccountColumn(
        tx: TransactionSnapshot,
        accountNameMap: Map<String, String>,
    ): String {
        val from = accountNameMap[tx.accountId] ?: tx.accountId
        return if (tx.type == TransactionType.TRANSFER && tx.toAccountId != null) {
            val to = accountNameMap[tx.toAccountId] ?: tx.toAccountId
            "$from → $to"
        } else {
            from
        }
    }

    private fun resolvePersonalExpenseDisplay(
        tx: TransactionSnapshot,
        partialRefundMap: Map<String, Long>,
    ): String {
        if (tx.type != TransactionType.EXPENSE) return "-"
        val personal = BudgetShare.personalExpenseContribution(
            amountMinor = tx.amountMinor,
            refundMark = tx.refundMark,
            refundedMinor = partialRefundMap.getOrDefault(tx.id, 0L),
            aaShares = tx.aaShares,
        )
        return Money.formatYuan(personal, withSymbol = true)
    }

    private fun resolveTags(tx: TransactionSnapshot): String {
        val tags = ArrayList<String>()
        if (tx.aaShares >= 2) tags += "AA(${tx.aaShares}人)"
        if (tx.budgetExcluded) tags += "不计预算"
        when (tx.refundMark) {
            RefundMark.REFUNDED_EXPENSE -> tags += "已全额退款"
            RefundMark.PARTIAL_REFUNDED_EXPENSE -> tags += "部分退款"
            RefundMark.REFUND_INCOME -> tags += "退款入账"
            RefundMark.NONE -> Unit
        }
        return if (tags.isEmpty()) "-" else tags.joinToString("·")
    }

    private fun txTypeLabel(tx: TransactionSnapshot): String = when (tx.type) {
        TransactionType.INCOME -> if (tx.refundMark == RefundMark.REFUND_INCOME) "退款收入" else "收入"
        TransactionType.EXPENSE -> "支出"
        TransactionType.TRANSFER -> "转账"
        TransactionType.ADJUSTMENT -> when (tx.direction) {
            AdjustmentDirection.INCREASE -> "校正(+)"
            AdjustmentDirection.DECREASE -> "校正(-)"
            null -> "校正"
        }
    }

    private fun accountTypeLabel(type: AccountType): String = when (type) {
        AccountType.CASH -> "现金"
        AccountType.BANK -> "银行卡"
        AccountType.WALLET -> "电子钱包"
        AccountType.SAVINGS -> "储蓄账户"
        AccountType.FOREIGN_CARD -> "境外卡"
    }

    private fun paceLevelLabel(level: BudgetPaceEngine.PaceLevel): String = when (level) {
        BudgetPaceEngine.PaceLevel.COMFORTABLE -> "节奏充裕"
        BudgetPaceEngine.PaceLevel.WATCH -> "接近均衡线"
        BudgetPaceEngine.PaceLevel.TIGHT -> "消费偏紧"
        BudgetPaceEngine.PaceLevel.OVER_BUDGET -> "已超预算"
    }

    private fun formatPercent(ratio: Float): String =
        String.format(Locale.CHINA, "%.1f%%", ratio * 100.0)
}

package app.yuliang.core.planning

import app.yuliang.core.budget.BudgetShare
import app.yuliang.core.calendar.AccountingPeriod
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.calendar.OccurrenceCalendar
import app.yuliang.core.model.AccountSnapshot
import app.yuliang.core.model.BudgetPeriod
import app.yuliang.core.model.BudgetScope
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.CategorySnapshot
import app.yuliang.core.model.GoalStatus
import app.yuliang.core.model.IncomeSourceSnapshot
import app.yuliang.core.model.OccurrenceDisposition
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.PlanSchedule
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.ReservationEntryReason
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
import java.time.temporal.ChronoUnit

/**
 * M2 计划生命周期、预算区间与专款预留核心领域引擎（纯 JVM，零持久化副作用）。
 * 严格遵循 M2_RULES.md 与 M3_RULES.md 前置修复契约（M2-P2-01、M2-P2-03）。
 */
object PlanningEngine {

    const val MAX_GENERATE_BATCH: Int = 512
    const val MAX_MATERIALIZE_SEQUENCES: Int = 120_000
    const val SYNC_HORIZON_MONTHS: Int = 3

    /** 唯一 pending 谓词：disposition == OPEN 且无关联实际流水 */
    fun isPending(occurrence: OccurrenceSnapshot, settledOccurrenceIds: Set<String>): Boolean =
        occurrence.disposition == OccurrenceDisposition.OPEN && occurrence.id !in settledOccurrenceIds

    fun settledOccurrenceIds(transactions: List<TransactionSnapshot>): Set<String> =
        transactions.mapNotNullTo(HashSet()) { it.occurrenceId }

    fun isOutsideStoppedRange(plan: PlanSnapshot, occurrence: OccurrenceSnapshot): Boolean {
        val endDate = plan.endDate ?: return false
        return occurrence.scheduledDate > endDate || occurrence.dueDate > endDate
    }

    /** M2-P1-01：停止/后继后撤销结清时的实例状态决策 */
    fun settlementUndoOutcome(
        plan: PlanSnapshot,
        occurrence: OccurrenceSnapshot,
    ): SettlementUndoOutcome =
        if (isOutsideStoppedRange(plan, occurrence) && occurrence.id !in plan.retainedIds) {
            SettlementUndoOutcome.CANCELLED
        } else {
            SettlementUndoOutcome.PENDING
        }

    /** 按 scheduledDate 解析生效条款（取 effectiveFrom <= date 的最后一条变更，否则回退模板初始值） */
    fun termsAt(plan: PlanSnapshot, date: String): EffectiveTerms {
        val matched = plan.changes
            .sortedBy { it.effectiveFrom }
            .lastOrNull { it.effectiveFrom <= date }
        return if (matched != null) {
            EffectiveTerms(
                amountMinor = matched.amountMinor,
                categoryId = matched.categoryId,
                sourceId = matched.sourceId,
                accountId = matched.accountId,
            )
        } else {
            EffectiveTerms(
                amountMinor = plan.amountMinor,
                categoryId = plan.categoryId,
                sourceId = plan.sourceId,
                accountId = plan.accountId,
            )
        }
    }

    /** 条款变更刷新未来 pending 实例（保留手动 overrideFields） */
    fun applyTermsChangeToOccurrence(
        plan: PlanSnapshot,
        occurrence: OccurrenceSnapshot,
    ): OccurrenceSnapshot {
        val effective = termsAt(plan, occurrence.scheduledDate)
        val amount = if (OccurrenceOverrideFields.EXPECTED_AMOUNT_MINOR in occurrence.overrideFields) {
            occurrence.expectedAmountMinor
        } else {
            effective.amountMinor
        }
        val accountId = if (OccurrenceOverrideFields.ACCOUNT_ID in occurrence.overrideFields) {
            occurrence.accountId
        } else {
            effective.accountId
        }
        return occurrence.copy(
            expectedAmountMinor = amount,
            accountId = accountId,
            categoryId = effective.categoryId,
            sourceId = effective.sourceId,
        )
    }

    /** 标准补齐截止日期：今天起 3 个日历月（约 90 日） */
    fun syncHorizon(todayIso: String): String =
        OccurrenceCalendar.occurrenceDate(todayIso, SYNC_HORIZON_MONTHS, 1)

    /**
     * 只读探测是否存在需要补齐的计划实例（不创建实体、不修改数据）。
     * 包含已停用计划（active = false）在 endDate 及以前遗漏的历史实例。
     */
    fun needsMaterialization(
        plans: List<PlanSnapshot>,
        existingSequencesByPlan: Map<String, Set<Int>>,
        throughDate: String,
    ): Boolean {
        for (plan in plans) {
            val existing = existingSequencesByPlan[plan.id].orEmpty()
            for (n in 0 until MAX_MATERIALIZE_SEQUENCES) {
                val scheduledDate = OccurrenceCalendar.occurrenceDate(plan.anchorDate, plan.intervalMonths, n)
                if (scheduledDate > throughDate || (plan.endDate != null && scheduledDate > plan.endDate)) {
                    break
                }
                if (n !in existing) {
                    return true
                }
                if (plan.schedule == PlanSchedule.ONCE) break
            }
        }
        return false
    }

    /**
     * 规划单批补齐实例清单：
     * - 同一批所有计划共享 sharedLimit（默认 512）额度
     * - 不跳过 active=false 的历史补漏（仅受 endDate 截断）
     * - 条款快照按每期 scheduledDate 生效
     */
    fun planMaterializeBatch(
        plans: List<PlanSnapshot>,
        existingSequencesByPlan: Map<String, Set<Int>>,
        throughDate: String,
        sharedLimit: Int = MAX_GENERATE_BATCH,
    ): MaterializeResult {
        require(sharedLimit >= 0) { "补齐额度不能为负" }
        val specs = ArrayList<PlannedOccurrenceSpec>()
        var remaining = sharedLimit
        var complete = true

        for (plan in plans) {
            val existing = existingSequencesByPlan[plan.id].orEmpty()
            for (n in 0 until MAX_MATERIALIZE_SEQUENCES) {
                val scheduledDate = OccurrenceCalendar.occurrenceDate(plan.anchorDate, plan.intervalMonths, n)
                if (scheduledDate > throughDate || (plan.endDate != null && scheduledDate > plan.endDate)) {
                    break
                }
                if (n !in existing) {
                    if (remaining <= 0) {
                        complete = false
                        break
                    }
                    val terms = termsAt(plan, scheduledDate)
                    specs.add(
                        PlannedOccurrenceSpec(
                            planId = plan.id,
                            sequence = n,
                            scheduledDate = scheduledDate,
                            dueDate = scheduledDate,
                            expectedAmountMinor = terms.amountMinor,
                            kind = plan.kind,
                            nameSnapshot = plan.name,
                            categoryId = terms.categoryId,
                            sourceId = terms.sourceId,
                            accountId = terms.accountId,
                        ),
                    )
                    remaining--
                }
                if (plan.schedule == PlanSchedule.ONCE) break
            }
        }
        return MaterializeResult(
            specs = specs,
            generatedCount = specs.size,
            complete = complete,
        )
    }

    fun stopEndDate(effectiveFrom: String): String = LedgerDate.addDays(effectiveFrom, -1)

    fun validateStopKeepIds(
        plan: PlanSnapshot,
        planOccurrences: List<OccurrenceSnapshot>,
        keepIds: List<String>,
    ) {
        require(keepIds.distinct().size == keepIds.size) { "保留实例重复" }
        val occById = planOccurrences.associateBy { it.id }
        for (id in keepIds) {
            val occ = occById[id]
            if (occ == null || occ.planId != plan.id || occ.disposition != OccurrenceDisposition.OPEN) {
                throw IllegalArgumentException("保留实例无效")
            }
        }
    }

    fun findSuccessorProtectedMaxDate(
        planOccurrences: List<OccurrenceSnapshot>,
        settledOccurrenceIds: Set<String>,
        keepIds: Set<String>,
        effectiveFrom: String,
    ): String? {
        var maxDate: String? = null
        for (occ in planOccurrences) {
            val isProtected = occ.id in settledOccurrenceIds || occ.id in keepIds
            val crossesStop = occ.scheduledDate >= effectiveFrom || occ.dueDate >= effectiveFrom
            if (isProtected && crossesStop) {
                val candidate = maxOf(occ.scheduledDate, occ.dueDate)
                if (maxDate == null || candidate > maxDate) {
                    maxDate = candidate
                }
            }
        }
        return maxDate
    }

    fun validateSuccessorAnchorDate(
        anchorDate: String,
        effectiveFrom: String,
        protectedMaxDate: String?,
    ) {
        if (anchorDate < effectiveFrom || (protectedMaxDate != null && anchorDate <= protectedMaxDate)) {
            throw IllegalArgumentException(
                "后继首期须晚于已预付/保留义务 ${protectedMaxDate ?: effectiveFrom}",
            )
        }
    }

    // ==================== 专款预留与承诺后余量 ====================

    fun reservationBalance(
        entries: List<ReservationEntrySnapshot>,
        reservationId: String,
    ): Long {
        var acc = 0L
        for (entry in entries) {
            if (entry.reservationId == reservationId) {
                acc = Money.safeAdd(acc, entry.deltaMinor)
            }
        }
        return acc
    }

    fun allReservationBalances(entries: List<ReservationEntrySnapshot>): Map<String, Long> {
        val result = LinkedHashMap<String, Long>()
        for (entry in entries) {
            result[entry.reservationId] = Money.safeAdd(result.getOrDefault(entry.reservationId, 0L), entry.deltaMinor)
        }
        return result
    }

    fun totalReserved(entries: List<ReservationEntrySnapshot>): Long {
        var acc = 0L
        for (entry in entries) {
            acc = Money.safeAdd(acc, entry.deltaMinor)
        }
        return acc
    }

    /**
     * M2-P2-01：直接新增预留与重分配接收方共用资格检查（仅约束新接收，不重写历史余额或消费）：
     * - 未归档容器
     * - 账单专款仅允许 pending 账单
     * - 目标专款仅允许 ACTIVE 目标
     * - 自由专款可接收
     */
    fun assertReservationReceiver(
        reservation: ReservationSnapshot,
        occurrencesById: Map<String, OccurrenceSnapshot>,
        settledOccurrenceIds: Set<String>,
        goalsById: Map<String, GoalSnapshot>,
    ) {
        if (reservation.archivedAt != null) {
            throw IllegalStateException("容器已归档")
        }
        when (reservation.targetType) {
            ReservationTargetType.OCCURRENCE -> {
                val occ = reservation.targetId?.let(occurrencesById::get)
                if (occ == null || occ.kind != PlanKind.BILL || !isPending(occ, settledOccurrenceIds)) {
                    throw IllegalStateException("不能给非待确认账单新增预留")
                }
            }
            ReservationTargetType.GOAL -> {
                val goal = reservation.targetId?.let(goalsById::get)
                if (goal == null || goal.status != GoalStatus.ACTIVE) {
                    throw IllegalStateException("目标已结束")
                }
            }
            ReservationTargetType.FREE -> Unit
        }
    }

    /** 计算 30/90 天窗口内承诺后余量（不重复扣减已有账单专款） */
    fun computeCommitments(
        snapshot: LedgerPlanningSnapshot,
        totalBalanceMinor: Long,
        startIso: String,
        endIso: String,
    ): CommitmentsSummary {
        val settled = settledOccurrenceIds(snapshot.transactions)
        val balancesByRes = allReservationBalances(snapshot.reservationEntries)
        val totalRes = totalReserved(snapshot.reservationEntries)
        val billResByOccId = snapshot.reservations
            .filter { it.targetType == ReservationTargetType.OCCURRENCE && it.targetId != null }
            .associate { it.targetId!! to balancesByRes.getOrDefault(it.id, 0L) }

        var billsMinor = 0L
        var incomeMinor = 0L
        var uncoveredMinor = 0L

        for (occ in snapshot.occurrences) {
            if (!isPending(occ, settled) || occ.dueDate > endIso) continue
            when (occ.kind) {
                PlanKind.BILL -> {
                    billsMinor = Money.safeAdd(billsMinor, occ.expectedAmountMinor)
                    val covered = billResByOccId.getOrDefault(occ.id, 0L)
                    val uncovered = (occ.expectedAmountMinor - covered).coerceAtLeast(0L)
                    uncoveredMinor = Money.safeAdd(uncoveredMinor, uncovered)
                }
                PlanKind.INCOME -> {
                    if (occ.dueDate >= startIso) {
                        incomeMinor = Money.safeAdd(incomeMinor, occ.expectedAmountMinor)
                    }
                }
            }
        }

        val available = Money.safeAdd(Money.safeAdd(totalBalanceMinor, -totalRes), -uncoveredMinor)
        return CommitmentsSummary(
            totalReservedMinor = totalRes,
            billsMinor = billsMinor,
            incomeMinor = incomeMinor,
            uncoveredBillsMinor = uncoveredMinor,
            availableAfterCommitmentsMinor = available,
        )
    }

    fun computeSavingsAdvice(
        targetMinor: Long,
        currentMinor: Long,
        deadline: String?,
        todayIso: String,
    ): SavingsAdvice {
        val gap = (targetMinor - currentMinor).coerceAtLeast(0L)
        if (deadline == null || deadline < todayIso) {
            return SavingsAdvice(gapMinor = gap, dailyMinor = null)
        }
        val today = LedgerDate.parse(todayIso)
        val end = LedgerDate.parse(deadline)
        val days = ChronoUnit.DAYS.between(today, end) + 1L
        val daily = if (gap == 0L) 0L else (gap + days - 1L) / days
        return SavingsAdvice(gapMinor = gap, dailyMinor = daily)
    }

    // ==================== 可用条款与活引用校验（M2-P2-03） ====================

    fun assertAvailableAccount(
        accountsById: Map<String, AccountSnapshot>,
        accountId: String,
    ) {
        val acc = accountsById[accountId]
        if (acc == null || acc.archivedAt != null) {
            throw IllegalStateException("账户不存在或已归档")
        }
    }

    fun assertAvailableTerms(
        kind: PlanKind,
        categoryId: String,
        sourceId: String?,
        accountId: String?,
        accountsById: Map<String, AccountSnapshot>,
        categoriesById: Map<String, CategorySnapshot>,
        sourcesById: Map<String, IncomeSourceSnapshot>,
    ) {
        if (accountId != null) {
            assertAvailableAccount(accountsById, accountId)
        }
        val cat = categoriesById[categoryId]
        if (cat == null || cat.archivedAt != null) {
            throw IllegalStateException("分类不可用")
        }
        val expectedKind = if (kind == PlanKind.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        require(cat.kind == expectedKind) { "分类方向与计划类型不匹配" }
        if (sourceId != null) {
            require(kind == PlanKind.INCOME) { "支出计划不能指定收入来源" }
            val src = sourcesById[sourceId]
            if (src == null || src.archivedAt != null) {
                throw IllegalStateException("来源不可用")
            }
        }
    }

    fun hasLiveReference(
        plans: List<PlanSnapshot>,
        occurrences: List<OccurrenceSnapshot>,
        settledOccurrenceIds: Set<String>,
        field: RefField,
        targetId: String,
        todayIso: String,
    ): Boolean {
        val livePlanHit = plans.any { p ->
            val isLivePlan = p.active || (p.endDate != null && p.endDate >= todayIso)
            if (!isLivePlan) return@any false
            val selfMatch = when (field) {
                RefField.ACCOUNT_ID -> p.accountId == targetId
                RefField.CATEGORY_ID -> p.categoryId == targetId
                RefField.SOURCE_ID -> p.sourceId == targetId
            }
            val changeMatch = p.changes.any { c ->
                when (field) {
                    RefField.ACCOUNT_ID -> c.accountId == targetId
                    RefField.CATEGORY_ID -> c.categoryId == targetId
                    RefField.SOURCE_ID -> c.sourceId == targetId
                }
            }
            selfMatch || changeMatch
        }
        if (livePlanHit) return true

        return occurrences.any { o ->
            if (!isPending(o, settledOccurrenceIds)) return@any false
            when (field) {
                RefField.ACCOUNT_ID -> o.accountId == targetId
                RefField.CATEGORY_ID -> o.categoryId == targetId
                RefField.SOURCE_ID -> o.sourceId == targetId
            }
        }
    }

    // ==================== 预算使用与区间重叠 ====================

    /**
     * 按三口径（预算控制口径）计算预算规则在指定日期对应窗口的已使用金额：
     * - 仅统计 EXPENSE，忽略 budgetExcluded=true
     * - 扣除全额/部分退款（基于全量流水识别跨日/跨月部分退款）并按 aaShares 折算
     */
    fun budgetUsed(
        transactions: List<TransactionSnapshot>,
        budget: BudgetSnapshot,
        dateIso: String,
        accountingCycleStartDay: Int = 1,
    ): Long {
        val (winStart, winEnd) = when (budget.period) {
            BudgetPeriod.DAILY -> dateIso to dateIso
            BudgetPeriod.MONTHLY -> {
                if (accountingCycleStartDay == 1) {
                    LedgerDate.monthWindow(dateIso)
                } else {
                    val w = AccountingPeriod.forDate(LedgerDate.parse(dateIso), accountingCycleStartDay)
                    w.startIso to w.endIso
                }
            }
        }
        val partialRefunds = HashMap<String, Long>()
        for (tx in transactions) {
            if (tx.type == TransactionType.INCOME &&
                tx.refundMark == RefundMark.REFUND_INCOME &&
                tx.refundOfTxId != null
            ) {
                partialRefunds[tx.refundOfTxId] = Money.safeAdd(
                    partialRefunds.getOrDefault(tx.refundOfTxId, 0L),
                    tx.amountMinor,
                )
            }
        }

        var sum = 0L
        for (tx in transactions) {
            if (tx.type != TransactionType.EXPENSE) continue
            if (tx.date < winStart || tx.date > winEnd) continue
            if (budget.scope == BudgetScope.CATEGORY && tx.categoryId != budget.categoryId) continue
            val contribution = BudgetShare.budgetExpenseContribution(
                amountMinor = tx.amountMinor,
                refundMark = tx.refundMark,
                refundedMinor = partialRefunds.getOrDefault(tx.id, 0L),
                aaShares = tx.aaShares,
                budgetExcluded = tx.budgetExcluded,
            )
            sum = Money.safeAdd(sum, contribution)
        }
        return sum
    }

    fun validateBudgetRule(
        candidate: BudgetSnapshot,
        existingSameDimension: List<BudgetSnapshot>,
        categoriesById: Map<String, CategorySnapshot>,
        accountingCycleStartDay: Int = 1,
    ) {
        require(candidate.amountMinor in 0L..Money.MAX_MINOR) { "预算金额超出范围" }
        LedgerDate.parse(candidate.effectiveFrom)
        candidate.effectiveTo?.let(LedgerDate::parse)

        if (candidate.scope == BudgetScope.CATEGORY) {
            val cat = candidate.categoryId?.let(categoriesById::get)
                ?: throw IllegalArgumentException("预算分类无效")
            require(cat.kind == CategoryKind.EXPENSE) { "预算分类须为支出分类" }
        } else {
            require(candidate.categoryId == null) { "全支出预算不能指定分类" }
        }

        if (candidate.effectiveTo != null) {
            require(candidate.effectiveTo >= candidate.effectiveFrom) { "预算结束早于开始" }
        }
        if (candidate.period == BudgetPeriod.MONTHLY && accountingCycleStartDay == 1) {
            require(candidate.effectiveFrom.endsWith("-01")) { "月预算须对齐自然月" }
            if (candidate.effectiveTo != null) {
                require(LedgerDate.monthWindow(candidate.effectiveTo).second == candidate.effectiveTo) {
                    "月预算须对齐自然月"
                }
            }
        }

        val cEnd = candidate.effectiveTo ?: "9999-12-31"
        for (other in existingSameDimension) {
            if (other.id == candidate.id) continue
            if (other.period != candidate.period ||
                other.scope != candidate.scope ||
                other.categoryId != candidate.categoryId
            ) {
                continue
            }
            val oEnd = other.effectiveTo ?: "9999-12-31"
            if (other.effectiveFrom <= cEnd && candidate.effectiveFrom <= oEnd) {
                throw IllegalStateException("预算有效区间重叠")
            }
        }
    }

    // ==================== 全量快照不变量校验 ====================

    fun validatePlanningSnapshot(
        snapshot: LedgerPlanningSnapshot,
        todayIso: String = LedgerDate.todayIso(snapshot.timeZone),
    ) {
        val accountsById = snapshot.accounts.associateBy { it.id }
        val categoriesById = snapshot.categories.associateBy { it.id }
        val sourcesById = snapshot.sources.associateBy { it.id }
        val plansById = snapshot.plans.associateBy { it.id }
        val occsById = snapshot.occurrences.associateBy { it.id }
        val goalsById = snapshot.goals.associateBy { it.id }
        val txById = snapshot.transactions.associateBy { it.id }
        val settledIds = settledOccurrenceIds(snapshot.transactions)

        fun checkTermsRef(kind: PlanKind, categoryId: String, sourceId: String?, accountId: String?) {
            if (accountId != null) require(accountsById.containsKey(accountId)) { "计划账户引用无效" }
            val cat = categoriesById[categoryId] ?: throw IllegalArgumentException("计划分类方向无效")
            val expectedKind = if (kind == PlanKind.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
            require(cat.kind == expectedKind) { "计划分类方向无效" }
            if (sourceId != null) {
                require(kind == PlanKind.INCOME && sourcesById.containsKey(sourceId)) { "计划收入来源无效" }
            }
        }

        for (p in snapshot.plans) {
            Money.requirePositiveMinor(p.amountMinor)
            LedgerDate.parse(p.anchorDate)
            p.endDate?.let(LedgerDate::parse)
            checkTermsRef(p.kind, p.categoryId, p.sourceId, p.accountId)
            require(p.changes.map { it.effectiveFrom }.distinct().size == p.changes.size) { "重复变更生效日" }
            for (c in p.changes) {
                Money.requirePositiveMinor(c.amountMinor)
                LedgerDate.parse(c.effectiveFrom)
                checkTermsRef(p.kind, c.categoryId, c.sourceId, c.accountId)
            }
            if (p.successorOfPlanId != null) {
                val prev = plansById[p.successorOfPlanId]
                require(prev != null && prev.id != p.id && prev.kind == p.kind && !prev.active) { "后继计划引用无效" }
            }
            if (!p.active) require(p.endDate != null) { "停止计划必须有结束边界" }
            require(p.retainedIds.distinct().size == p.retainedIds.size) { "保留实例引用无效" }
            for (rid in p.retainedIds) {
                val occ = occsById[rid]
                require(occ != null && occ.planId == p.id) { "保留实例引用无效" }
            }
        }

        val planSeqPairs = HashSet<String>(snapshot.occurrences.size)
        for (o in snapshot.occurrences) {
            val plan = plansById[o.planId] ?: throw IllegalArgumentException("实例所属计划不存在")
            require(o.kind == plan.kind) { "实例原始账期无效" }
            Money.requirePositiveMinor(o.expectedAmountMinor)
            LedgerDate.parse(o.scheduledDate)
            LedgerDate.parse(o.dueDate)
            require(o.scheduledDate == OccurrenceCalendar.occurrenceDate(plan.anchorDate, plan.intervalMonths, o.sequence)) {
                "实例原始账期无效"
            }
            if (plan.schedule == PlanSchedule.ONCE) require(o.sequence == 0) { "实例原始账期无效" }
            if (isOutsideStoppedRange(plan, o) && isPending(o, settledIds) && o.id !in plan.retainedIds) {
                throw IllegalArgumentException("停止范围外待确认实例未明确保留")
            }
            require(planSeqPairs.add("${o.planId}|${o.sequence}")) { "重复计划实例" }
            checkTermsRef(o.kind, o.categoryId, o.sourceId, o.accountId)
        }

        val linkedOccurrences = HashSet<String>()
        for (t in snapshot.transactions) {
            if (t.occurrenceId != null) {
                val occ = occsById[t.occurrenceId]
                    ?: throw IllegalArgumentException("流水结清关联无效")
                val expectedType = if (occ.kind == PlanKind.INCOME) TransactionType.INCOME else TransactionType.EXPENSE
                require(occ.disposition == OccurrenceDisposition.OPEN && t.type == expectedType && t.goalId == null) {
                    "流水结清关联无效"
                }
                require(linkedOccurrences.add(t.occurrenceId)) { "流水结清关联无效" }
            }
            if (t.goalId != null) {
                require(t.type == TransactionType.EXPENSE && goalsById.containsKey(t.goalId)) {
                    "目标消费引用无效"
                }
            }
        }

        val resById = snapshot.reservations.associateBy { it.id }
        val targetPairs = HashSet<String>()
        val balancesByRes = allReservationBalances(snapshot.reservationEntries)
        for (res in snapshot.reservations) {
            when (res.targetType) {
                ReservationTargetType.FREE -> require(res.targetId == null) { "自由专款不能有目标" }
                ReservationTargetType.GOAL -> {
                    val tid = res.targetId ?: throw IllegalArgumentException("专款用途引用无效")
                    require(targetPairs.add("GOAL|$tid") && goalsById.containsKey(tid)) { "专款用途引用无效" }
                }
                ReservationTargetType.OCCURRENCE -> {
                    val tid = res.targetId ?: throw IllegalArgumentException("专款用途引用无效")
                    val occ = occsById[tid]
                    require(targetPairs.add("OCCURRENCE|$tid") && occ != null && occ.kind == PlanKind.BILL) {
                        "专款用途引用无效"
                    }
                }
            }
            val bal = balancesByRes.getOrDefault(res.id, 0L)
            require(bal >= 0L && (res.archivedAt == null || bal == 0L)) { "专款余额无效" }
        }

        val spentTxIds = HashSet<String>()
        for (e in snapshot.reservationEntries) {
            val res = resById[e.reservationId] ?: throw IllegalArgumentException("预留容器无效")
            LedgerDate.parse(e.date)
            require(e.date <= todayIso) { "预留日期不能在未来" }
            require(e.deltaMinor != 0L) { "预留变动不能为零" }
            if (e.reason == ReservationEntryReason.ALLOCATE) {
                require(e.deltaMinor > 0L && e.transactionId == null) { "预留方向无效" }
            } else {
                require(e.deltaMinor < 0L) { "预留方向无效" }
            }
            if (e.reason == ReservationEntryReason.SPEND) {
                val txId = e.transactionId ?: throw IllegalArgumentException("重复或无效专款消费")
                val tx = txById[txId] ?: throw IllegalArgumentException("重复或无效专款消费")
                require(tx.type == TransactionType.EXPENSE && -e.deltaMinor <= tx.amountMinor && spentTxIds.add(txId)) {
                    "重复或无效专款消费"
                }
                when (res.targetType) {
                    ReservationTargetType.GOAL -> require(res.targetId == tx.goalId) { "消费专款用途不匹配" }
                    ReservationTargetType.OCCURRENCE -> require(res.targetId == tx.occurrenceId) { "消费专款用途不匹配" }
                    ReservationTargetType.FREE -> Unit
                }
            } else {
                require(e.transactionId == null) { "非消费释放不能关联流水" }
            }
        }

        for (a in snapshot.accounts) {
            if (a.archivedAt != null &&
                hasLiveReference(snapshot.plans, snapshot.occurrences, settledIds, RefField.ACCOUNT_ID, a.id, todayIso)
            ) {
                throw IllegalStateException("归档账户仍被计划引用")
            }
        }
        for (c in snapshot.categories) {
            if (c.archivedAt != null &&
                hasLiveReference(snapshot.plans, snapshot.occurrences, settledIds, RefField.CATEGORY_ID, c.id, todayIso)
            ) {
                throw IllegalStateException("归档分类仍被计划引用，请先取消归档")
            }
        }
        for (s in snapshot.sources) {
            if (s.archivedAt != null &&
                hasLiveReference(snapshot.plans, snapshot.occurrences, settledIds, RefField.SOURCE_ID, s.id, todayIso)
            ) {
                throw IllegalStateException("归档来源仍被计划引用，请先取消归档")
            }
        }

        for (i in snapshot.budgets.indices) {
            validateBudgetRule(
                candidate = snapshot.budgets[i],
                existingSameDimension = snapshot.budgets.subList(0, i),
                categoriesById = categoriesById,
                accountingCycleStartDay = snapshot.accountingCycleStartDay,
            )
        }
    }
}

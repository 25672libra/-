package app.yuliang.core.migration

import app.yuliang.core.budget.BudgetShare
import app.yuliang.core.calendar.AccountingPeriod
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.calendar.OccurrenceCalendar
import app.yuliang.core.ledger.BalanceCalculator
import app.yuliang.core.model.AccountSnapshot
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.AdjustmentDirection
import app.yuliang.core.model.BudgetPeriod
import app.yuliang.core.model.BudgetScope
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.GoalStatus
import app.yuliang.core.model.OccurrenceDisposition
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.PlanSchedule
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.ReservationEntryReason
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import app.yuliang.core.model.TxSource
import app.yuliang.core.money.Money
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Clock
import java.time.Instant

/**
 * 统一备份编解码与旧版余量（v1 / v2）无损迁移校验器。
 */
object BackupCodecAndMigrator {

    const val LEGACY_V1_FORMAT_VERSION = 1
    const val LEGACY_V2_FORMAT_VERSION = 2
    const val NATIVE_V3_FORMAT_VERSION = 3

    private val strictJson = Json {
        ignoreUnknownKeys = false
        encodeDefaults = true
    }

    fun encodeV3(backup: NativeBackupV3): String = strictJson.encodeToString(backup)

    fun parseAndValidate(
        jsonText: String,
        clock: Clock = Clock.systemUTC(),
    ): ParsedBackupResult {
        val root = strictJson.parseToJsonElement(jsonText).jsonObject
        val appId = root["appId"]?.jsonPrimitive?.content
            ?: throw IllegalArgumentException("备份缺少 appId")
        require(appId == "yuliang") { "不支持的应用备份: $appId" }

        val formatVersion = root["formatVersion"]?.jsonPrimitive?.intOrNull
            ?: throw IllegalArgumentException("备份缺少 formatVersion")

        return when (formatVersion) {
            LEGACY_V1_FORMAT_VERSION -> {
                val v1 = strictJson.decodeFromString<LegacyBackupEnvelopeV1>(jsonText)
                require(v1.schemaVersion == 1 && v1.scope == "m1") { "M1 备份版本或 scope 不匹配" }
                require(v1.currency == "CNY") { "仅支持人民币 CNY 账本" }
                val upgraded = LegacyBackupEnvelopeV2(
                    appId = v1.appId,
                    formatVersion = 2,
                    schemaVersion = 2,
                    scope = "m2",
                    exportedAt = v1.exportedAt,
                    currency = v1.currency,
                    timeZone = v1.timeZone,
                    records = LegacyM2Records(
                        accounts = v1.records.accounts,
                        categories = v1.records.categories,
                        sources = v1.records.sources,
                        transactions = v1.records.transactions,
                        receipts = v1.records.receipts,
                        settings = v1.records.settings,
                        plans = emptyList(),
                        occurrences = emptyList(),
                        budgets = emptyList(),
                        goals = emptyList(),
                        reservations = emptyList(),
                        reservationEntries = emptyList(),
                    ),
                )
                val converted = convertLegacyV2(upgraded)
                validateBackup(converted, requireLegacyReceipts = true, clock = clock)
                buildResult(converted, sourceFormatVersion = LEGACY_V1_FORMAT_VERSION, isLegacyUpgrade = true)
            }
            LEGACY_V2_FORMAT_VERSION -> {
                val v2 = strictJson.decodeFromString<LegacyBackupEnvelopeV2>(jsonText)
                require(v2.schemaVersion == 2 && v2.scope == "m2") { "M2 备份版本或 scope 不匹配" }
                require(v2.currency == "CNY") { "仅支持人民币 CNY 账本" }
                val converted = convertLegacyV2(v2)
                validateBackup(converted, requireLegacyReceipts = true, clock = clock)
                buildResult(converted, sourceFormatVersion = LEGACY_V2_FORMAT_VERSION, isLegacyUpgrade = true)
            }
            NATIVE_V3_FORMAT_VERSION -> {
                val v3 = strictJson.decodeFromString<NativeBackupV3>(jsonText)
                require(v3.schemaVersion == 1) { "不支持的数据库版本: v${v3.schemaVersion}" }
                require(v3.currency == "CNY") { "仅支持人民币 CNY 账本" }
                validateBackup(v3, requireLegacyReceipts = false, clock = clock)
                buildResult(v3, sourceFormatVersion = NATIVE_V3_FORMAT_VERSION, isLegacyUpgrade = false)
            }
            else -> throw IllegalArgumentException("不支持或过高版本的备份文件（formatVersion=$formatVersion）")
        }
    }

    private fun convertLegacyV2(v2: LegacyBackupEnvelopeV2): NativeBackupV3 {
        val exportedMs = parseIsoTimestamp(v2.exportedAt)
        val settingsList = v2.records.settings
        require(settingsList.size == 1) { "settings 记录数必须为 1" }
        val legacySettings = settingsList.single()
        require(legacySettings.id == "settings" && legacySettings.currency == "CNY") { "settings 字段无效" }
        require(legacySettings.timeZone == v2.timeZone) { "备份时区不一致" }

        val r = v2.records
        return NativeBackupV3(
            appId = "yuliang",
            formatVersion = NATIVE_V3_FORMAT_VERSION,
            schemaVersion = 1,
            currency = "CNY",
            timeZone = v2.timeZone,
            exportedAt = v2.exportedAt,
            records = NativeRecordsV3(
                settings = SettingsBackupV3(
                    id = "settings",
                    currency = "CNY",
                    timeZone = legacySettings.timeZone,
                    accountingCycleStartDay = 1,
                    lastExportedAt = legacySettings.lastExportedAt?.let(::parseIsoTimestamp),
                    updatedAt = exportedMs,
                ),
                accounts = r.accounts.mapIndexed { idx, a ->
                    AccountBackupV3(
                        id = a.id,
                        name = a.name.trim(),
                        type = mapAccountType(a.type),
                        openingDate = a.openingDate,
                        openingBalanceMinor = a.openingBalanceMinor,
                        sortOrder = idx,
                        archivedAt = a.archivedAt?.let(::parseIsoTimestamp),
                        revision = a.revision,
                        createdAt = parseIsoTimestamp(a.createdAt),
                        updatedAt = parseIsoTimestamp(a.updatedAt),
                    )
                },
                categories = r.categories.mapIndexed { idx, c ->
                    CategoryBackupV3(
                        id = c.id,
                        name = c.name.trim(),
                        kind = mapCategoryKind(c.kind),
                        sortOrder = idx,
                        isSystem = false,
                        archivedAt = c.archivedAt?.let(::parseIsoTimestamp),
                        revision = c.revision,
                        createdAt = parseIsoTimestamp(c.createdAt),
                        updatedAt = parseIsoTimestamp(c.updatedAt),
                    )
                },
                sources = r.sources.map { s ->
                    IncomeSourceBackupV3(
                        id = s.id,
                        name = s.name.trim(),
                        archivedAt = s.archivedAt?.let(::parseIsoTimestamp),
                        revision = s.revision,
                        createdAt = parseIsoTimestamp(s.createdAt),
                        updatedAt = parseIsoTimestamp(s.updatedAt),
                    )
                },
                transactions = r.transactions.map { t ->
                    val createdMs = parseIsoTimestamp(t.createdAt)
                    TransactionBackupV3(
                        id = t.id,
                        operationId = t.operationId,
                        type = mapTransactionType(t.type),
                        date = t.date,
                        occurredAt = createdMs,
                        amountMinor = t.amountMinor,
                        accountId = t.accountId,
                        toAccountId = t.toAccountId,
                        categoryId = t.categoryId,
                        sourceId = t.sourceId,
                        direction = t.direction?.let(::mapAdjustmentDirection),
                        reason = t.reason?.trim(),
                        note = t.note,
                        occurrenceId = t.occurrenceId,
                        goalId = t.goalId,
                        txSource = TxSource.IMPORT_LEGACY_V2,
                        revision = t.revision,
                        createdAt = createdMs,
                        updatedAt = parseIsoTimestamp(t.updatedAt),
                    )
                },
                receipts = r.receipts.map { rec ->
                    ReceiptBackupV3(
                        operationId = rec.operationId,
                        commandType = rec.commandType,
                        payloadKey = rec.payloadKey,
                        resultRefsJson = strictJson.encodeToString(rec.resultRefs),
                        committedAt = parseIsoTimestamp(rec.committedAt),
                    )
                },
                plans = r.plans.map { p ->
                    PlanBackupV3(
                        id = p.id,
                        name = p.name.trim(),
                        kind = mapPlanKind(p.kind),
                        amountMinor = p.amountMinor,
                        categoryId = p.categoryId,
                        sourceId = p.sourceId,
                        accountId = p.accountId,
                        schedule = mapPlanSchedule(p.schedule),
                        intervalMonths = p.intervalMonths,
                        anchorDate = p.anchorDate,
                        endDate = p.endDate,
                        active = p.active,
                        successorOfPlanId = p.successorOfPlanId,
                        changesJson = strictJson.encodeToString(p.changes),
                        retainedIdsJson = strictJson.encodeToString(p.retainedIds),
                        revision = p.revision,
                        createdAt = parseIsoTimestamp(p.createdAt),
                        updatedAt = parseIsoTimestamp(p.updatedAt),
                    )
                },
                occurrences = r.occurrences.map { o ->
                    OccurrenceBackupV3(
                        id = o.id,
                        planId = o.planId,
                        sequence = o.sequence,
                        scheduledDate = o.scheduledDate,
                        dueDate = o.dueDate,
                        expectedAmountMinor = o.expectedAmountMinor,
                        kind = mapPlanKind(o.kind),
                        nameSnapshot = o.nameSnapshot.trim(),
                        categoryId = o.categoryId,
                        sourceId = o.sourceId,
                        accountId = o.accountId,
                        disposition = mapDisposition(o.disposition),
                        overrideFieldsJson = strictJson.encodeToString(o.overrideFields),
                        revision = o.revision,
                        createdAt = parseIsoTimestamp(o.createdAt),
                        updatedAt = parseIsoTimestamp(o.updatedAt),
                    )
                },
                budgets = r.budgets.map { b ->
                    BudgetBackupV3(
                        id = b.id,
                        period = mapBudgetPeriod(b.period),
                        scope = mapBudgetScope(b.scope),
                        categoryId = b.categoryId,
                        amountMinor = b.amountMinor,
                        effectiveFrom = b.effectiveFrom,
                        effectiveTo = b.effectiveTo,
                        revision = b.revision,
                        createdAt = parseIsoTimestamp(b.createdAt),
                        updatedAt = parseIsoTimestamp(b.updatedAt),
                    )
                },
                goals = r.goals.map { g ->
                    GoalBackupV3(
                        id = g.id,
                        name = g.name.trim(),
                        targetAmountMinor = g.targetAmountMinor,
                        deadline = g.deadline,
                        status = mapGoalStatus(g.status),
                        revision = g.revision,
                        createdAt = parseIsoTimestamp(g.createdAt),
                        updatedAt = parseIsoTimestamp(g.updatedAt),
                    )
                },
                reservations = r.reservations.map { res ->
                    ReservationBackupV3(
                        id = res.id,
                        name = res.name.trim(),
                        targetType = mapTargetType(res.targetType),
                        targetId = res.targetId,
                        archivedAt = res.archivedAt?.let(::parseIsoTimestamp),
                        revision = res.revision,
                        createdAt = parseIsoTimestamp(res.createdAt),
                        updatedAt = parseIsoTimestamp(res.updatedAt),
                    )
                },
                reservationEntries = r.reservationEntries.map { e ->
                    ReservationEntryBackupV3(
                        id = e.id,
                        operationId = e.operationId,
                        reservationId = e.reservationId,
                        date = e.date,
                        deltaMinor = e.deltaMinor,
                        reason = mapEntryReason(e.reason),
                        transactionId = e.transactionId,
                        revision = e.revision,
                        createdAt = parseIsoTimestamp(e.createdAt),
                        updatedAt = parseIsoTimestamp(e.updatedAt),
                    )
                },
                merchantRules = emptyList(),
            ),
        )
    }

    fun validateBackup(
        backup: NativeBackupV3,
        requireLegacyReceipts: Boolean,
        clock: Clock = Clock.systemUTC(),
    ) {
        val r = backup.records
        parseIsoTimestamp(backup.exportedAt)
        LedgerDate.requireSupportedTimeZone(backup.timeZone)
        require(backup.timeZone == r.settings.timeZone) { "备份时区不一致" }
        AccountingPeriod.requireValidStartDay(r.settings.accountingCycleStartDay)
        val day = LedgerDate.todayIso(r.settings.timeZone, clock)

        // 1. 唯一 ID 校验
        ensureUniqueIds(r.accounts.map { it.id }, "账户")
        ensureUniqueIds(r.categories.map { it.id }, "分类")
        ensureUniqueIds(r.sources.map { it.id }, "收入来源")
        ensureUniqueIds(r.transactions.map { it.id }, "流水")
        ensureUniqueIds(r.receipts.map { it.operationId }, "操作回执")
        ensureUniqueIds(r.plans.map { it.id }, "计划")
        ensureUniqueIds(r.occurrences.map { it.id }, "计划实例")
        ensureUniqueIds(r.budgets.map { it.id }, "预算")
        ensureUniqueIds(r.goals.map { it.id }, "目标")
        ensureUniqueIds(r.reservations.map { it.id }, "专款容器")
        ensureUniqueIds(r.reservationEntries.map { it.id }, "预留变动")

        val accountsById = r.accounts.associateBy { it.id }
        val categoriesById = r.categories.associateBy { it.id }
        val sourcesById = r.sources.associateBy { it.id }
        val plansById = r.plans.associateBy { it.id }
        val occurrencesById = r.occurrences.associateBy { it.id }
        val goalsById = r.goals.associateBy { it.id }
        val receiptsByOp = r.receipts.associateBy { it.operationId }

        // 2. 账户校验
        for (a in r.accounts) {
            require(a.name.isNotBlank() && a.name.length <= 100) { "账户名称无效" }
            require(a.revision >= 0) { "账户 revision 无效" }
            LedgerDate.parse(a.openingDate)
            require(a.openingDate <= day) { "开户日期不能在未来: ${a.openingDate}" }
            Money.requireSignedMinor(a.openingBalanceMinor)
        }

        // 3. 流水校验
        val seenTxOps = HashSet<String>(r.transactions.size)
        val seenExternalIds = HashSet<String>()
        val linkedOccurrences = HashSet<String>()
        val txById = r.transactions.associateBy { it.id }

        for (t in r.transactions) {
            require(t.revision >= 0) { "流水 revision 无效" }
            require(seenTxOps.add(t.operationId)) { "重复流水操作 ID: ${t.operationId}" }
            if (t.externalId != null) require(seenExternalIds.add(t.externalId)) { "重复外部单号: ${t.externalId}" }
            Money.requirePositiveMinor(t.amountMinor)
            LedgerDate.parse(t.date)
            val acc = accountsById[t.accountId] ?: throw IllegalArgumentException("流水账户不存在: ${t.accountId}")
            require(t.date >= acc.openingDate && t.date <= day) { "流水日期无效: ${t.date}" }
            BudgetShare.requireValidAaShares(t.aaShares)
            if (t.type != TransactionType.EXPENSE) {
                require(!t.budgetExcluded && t.aaShares == 0) { "仅支出流水可设预算标记或 AA" }
            }

            when (t.type) {
                TransactionType.TRANSFER -> {
                    val toAcc = t.toAccountId?.let(accountsById::get)
                        ?: throw IllegalArgumentException("转账转入账户无效")
                    require(toAcc.id != acc.id && t.date >= toAcc.openingDate) { "转账账户或日期无效" }
                    require(t.categoryId == null && t.sourceId == null && t.direction == null && t.reason == null) {
                        "转账字段无效"
                    }
                }
                TransactionType.INCOME, TransactionType.EXPENSE -> {
                    require(t.toAccountId == null && t.direction == null && t.reason == null) { "收支字段无效" }
                    val cat = t.categoryId?.let(categoriesById::get)
                        ?: throw IllegalArgumentException("收支分类无效")
                    val expectedKind = if (t.type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                    require(cat.kind == expectedKind) { "收支分类方向无效" }
                    if (t.sourceId != null) {
                        require(t.type == TransactionType.INCOME && sourcesById.containsKey(t.sourceId)) {
                            "收入来源无效"
                        }
                    }
                }
                TransactionType.ADJUSTMENT -> {
                    require(t.direction != null && !t.reason.isNullOrBlank()) { "校正须有方向和原因" }
                    require(t.toAccountId == null && t.categoryId == null && t.sourceId == null) { "校正字段无效" }
                }
            }

            if (t.occurrenceId != null) {
                val occ = occurrencesById[t.occurrenceId]
                    ?: throw IllegalArgumentException("结清关联实例不存在: ${t.occurrenceId}")
                require(occ.disposition == OccurrenceDisposition.OPEN) { "已跳过或取消的实例不能关联流水" }
                val expectedType = if (occ.kind == PlanKind.INCOME) TransactionType.INCOME else TransactionType.EXPENSE
                require(t.type == expectedType && t.goalId == null) { "流水结清关联无效" }
                require(linkedOccurrences.add(t.occurrenceId)) { "重复结清实例: ${t.occurrenceId}" }
            }
            if (t.goalId != null) {
                require(t.type == TransactionType.EXPENSE && goalsById.containsKey(t.goalId)) {
                    "目标消费引用无效"
                }
            }
            if (requireLegacyReceipts) {
                val receipt = receiptsByOp[t.operationId]
                    ?: throw IllegalArgumentException("流水缺少创建回执: ${t.operationId}")
                val refs = strictJson.decodeFromString<List<String>>(receipt.resultRefsJson)
                require(receipt.commandType in setOf("saveTransaction", "reconcile", "settle", "consume") && t.id in refs) {
                    "流水回执不匹配: ${t.id}"
                }
            }
        }

        // 归档账户余额必须为零
        val accountSnaps = r.accounts.map {
            AccountSnapshot(it.id, it.name, it.type, it.openingDate, it.openingBalanceMinor, it.archivedAt)
        }
        val txSnaps = r.transactions.map {
            TransactionSnapshot(
                it.id, it.type, it.date, it.amountMinor, it.accountId, it.toAccountId,
                it.categoryId, it.sourceId, it.direction, it.refundMark, it.refundOfTxId,
                it.budgetExcluded, it.aaShares,
            )
        }
        val balances = BalanceCalculator.computeAccountBalances(accountSnaps, txSnaps)
        BalanceCalculator.computeTotalBalance(balances)
        for (a in r.accounts) {
            if (a.archivedAt != null && balances.getValue(a.id) != 0L) {
                throw IllegalArgumentException("归档账户余额必须为零: ${a.name}")
            }
        }

        // 4. 计划 / 实例 / 预算 / 目标 / 预留校验
        validatePlanningRecords(r, accountsById, categoriesById, sourcesById, plansById, occurrencesById, goalsById, txById, linkedOccurrences, day)
    }

    private fun validatePlanningRecords(
        r: NativeRecordsV3,
        accountsById: Map<String, AccountBackupV3>,
        categoriesById: Map<String, CategoryBackupV3>,
        sourcesById: Map<String, IncomeSourceBackupV3>,
        plansById: Map<String, PlanBackupV3>,
        occurrencesById: Map<String, OccurrenceBackupV3>,
        goalsById: Map<String, GoalBackupV3>,
        txById: Map<String, TransactionBackupV3>,
        linkedOccurrences: Set<String>,
        day: String,
    ) {
        fun checkTerms(kind: PlanKind, categoryId: String, sourceId: String?, accountId: String?) {
            if (accountId != null) require(accountsById.containsKey(accountId)) { "计划账户引用无效" }
            val cat = categoriesById[categoryId] ?: throw IllegalArgumentException("计划分类引用无效")
            val expectedKind = if (kind == PlanKind.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
            require(cat.kind == expectedKind) { "计划分类方向无效" }
            if (sourceId != null) {
                require(kind == PlanKind.INCOME && sourcesById.containsKey(sourceId)) { "计划收入来源无效" }
            }
        }

        val liveAccountIds = HashSet<String>()
        val liveCategoryIds = HashSet<String>()
        val liveSourceIds = HashSet<String>()

        for (p in r.plans) {
            Money.requirePositiveMinor(p.amountMinor)
            LedgerDate.parse(p.anchorDate)
            p.endDate?.let(LedgerDate::parse)
            checkTerms(p.kind, p.categoryId, p.sourceId, p.accountId)
            val changes = strictJson.decodeFromString<List<LegacyPlanChange>>(p.changesJson)
            require(changes.map { it.effectiveFrom }.distinct().size == changes.size) { "重复变更生效日" }
            for (c in changes) {
                Money.requirePositiveMinor(c.amountMinor)
                LedgerDate.parse(c.effectiveFrom)
                checkTerms(p.kind, c.categoryId, c.sourceId, c.accountId)
            }
            if (p.successorOfPlanId != null) {
                val prev = plansById[p.successorOfPlanId]
                    ?: throw IllegalArgumentException("后继计划引用无效")
                require(prev.id != p.id && prev.kind == p.kind && !prev.active) { "后继计划引用无效" }
            }
            if (!p.active) require(p.endDate != null) { "停止计划必须有结束边界" }
            val retained = strictJson.decodeFromString<List<String>>(p.retainedIdsJson)
            require(retained.distinct().size == retained.size) { "保留实例重复" }
            for (rid in retained) {
                val occ = occurrencesById[rid] ?: throw IllegalArgumentException("保留实例引用无效")
                require(occ.planId == p.id) { "保留实例不属于当前计划" }
            }
            if (p.active || (p.endDate != null && p.endDate >= day)) {
                p.accountId?.let(liveAccountIds::add)
                liveCategoryIds.add(p.categoryId)
                p.sourceId?.let(liveSourceIds::add)
                changes.forEach { c ->
                    c.accountId?.let(liveAccountIds::add)
                    liveCategoryIds.add(c.categoryId)
                    c.sourceId?.let(liveSourceIds::add)
                }
            }
        }

        val planSeqPairs = HashSet<String>(r.occurrences.size)
        for (o in r.occurrences) {
            val plan = plansById[o.planId] ?: throw IllegalArgumentException("实例所属计划不存在")
            require(o.kind == plan.kind) { "实例方向无效" }
            Money.requirePositiveMinor(o.expectedAmountMinor)
            LedgerDate.parse(o.scheduledDate)
            LedgerDate.parse(o.dueDate)
            require(o.scheduledDate == OccurrenceCalendar.occurrenceDate(plan.anchorDate, plan.intervalMonths, o.sequence)) {
                "实例原始账期无效"
            }
            if (plan.schedule == PlanSchedule.ONCE) require(o.sequence == 0) { "一次性计划期次必须为 0" }
            val isPending = o.disposition == OccurrenceDisposition.OPEN && o.id !in linkedOccurrences
            val outsideStopped = plan.endDate != null && (o.scheduledDate > plan.endDate || o.dueDate > plan.endDate)
            if (outsideStopped && isPending) {
                val retained = strictJson.decodeFromString<List<String>>(plan.retainedIdsJson)
                require(o.id in retained) { "停止范围外待确认实例未明确保留" }
            }
            require(planSeqPairs.add("${o.planId}|${o.sequence}")) { "重复计划实例" }
            checkTerms(o.kind, o.categoryId, o.sourceId, o.accountId)
            if (isPending) {
                o.accountId?.let(liveAccountIds::add)
                liveCategoryIds.add(o.categoryId)
                o.sourceId?.let(liveSourceIds::add)
            }
        }

        for (a in r.accounts) if (a.archivedAt != null) require(a.id !in liveAccountIds) { "归档账户仍被计划引用" }
        for (c in r.categories) if (c.archivedAt != null) require(c.id !in liveCategoryIds) { "归档分类仍被计划引用" }
        for (s in r.sources) if (s.archivedAt != null) require(s.id !in liveSourceIds) { "归档来源仍被计划引用" }

        // 预算校验
        for (i in r.budgets.indices) {
            val b = r.budgets[i]
            require(b.amountMinor in 0L..Money.MAX_MINOR) { "预算金额无效" }
            LedgerDate.parse(b.effectiveFrom)
            b.effectiveTo?.let(LedgerDate::parse)
            if (b.scope == BudgetScope.CATEGORY) {
                val cat = b.categoryId?.let(categoriesById::get)
                    ?: throw IllegalArgumentException("预算分类无效")
                require(cat.kind == CategoryKind.EXPENSE) { "预算分类必须为支出分类" }
            } else {
                require(b.categoryId == null) { "全支出预算不能指定分类" }
            }
            if (b.effectiveTo != null) require(b.effectiveTo >= b.effectiveFrom) { "预算结束早于开始" }
            if (b.period == BudgetPeriod.MONTHLY && r.settings.accountingCycleStartDay == 1) {
                require(b.effectiveFrom.endsWith("-01")) { "自然月预算起始须为月初" }
                if (b.effectiveTo != null) {
                    require(LedgerDate.monthWindow(b.effectiveTo).second == b.effectiveTo) { "自然月预算结束须为月末" }
                }
            }
            val bEnd = b.effectiveTo ?: "9999-12-31"
            for (j in 0 until i) {
                val prev = r.budgets[j]
                val prevEnd = prev.effectiveTo ?: "9999-12-31"
                if (prev.period == b.period && prev.scope == b.scope && prev.categoryId == b.categoryId &&
                    prev.effectiveFrom <= bEnd && b.effectiveFrom <= prevEnd
                ) {
                    throw IllegalArgumentException("预算有效区间重叠")
                }
            }
        }

        // 专款容器与变动校验
        val reservationsById = r.reservations.associateBy { it.id }
        val targetPairs = HashSet<String>()
        for (res in r.reservations) {
            when (res.targetType) {
                ReservationTargetType.FREE -> require(res.targetId == null) { "自由专款不能有目标" }
                ReservationTargetType.GOAL -> {
                    val tid = res.targetId ?: throw IllegalArgumentException("目标专款缺少目标ID")
                    require(targetPairs.add("GOAL|$tid")) { "同一用途只能有一个专款" }
                    require(goalsById.containsKey(tid)) { "专款目标不存在" }
                }
                ReservationTargetType.OCCURRENCE -> {
                    val tid = res.targetId ?: throw IllegalArgumentException("账单专款缺少实例ID")
                    require(targetPairs.add("OCCURRENCE|$tid")) { "同一用途只能有一个专款" }
                    val occ = occurrencesById[tid] ?: throw IllegalArgumentException("专款账单实例不存在")
                    require(occ.kind == PlanKind.BILL) { "账单专款只能指向支出账单实例" }
                }
            }
        }

        val balanceByRes = HashMap<String, Long>()
        val spentTxIds = HashSet<String>()
        for (e in r.reservationEntries) {
            val res = reservationsById[e.reservationId]
                ?: throw IllegalArgumentException("预留容器不存在")
            LedgerDate.parse(e.date)
            require(e.date <= day) { "预留日期不能在未来" }
            require(e.deltaMinor != 0L) { "预留变动不能为零" }
            if (e.reason == ReservationEntryReason.ALLOCATE) {
                require(e.deltaMinor > 0L && e.transactionId == null) { "分配预留须为正且不关联流水" }
            } else {
                require(e.deltaMinor < 0L) { "释放或消费须为负数" }
            }
            if (e.reason == ReservationEntryReason.SPEND) {
                val txId = e.transactionId ?: throw IllegalArgumentException("专款消费必须关联支出流水")
                val tx = txById[txId] ?: throw IllegalArgumentException("专款消费关联流水不存在")
                require(tx.type == TransactionType.EXPENSE && -e.deltaMinor <= tx.amountMinor) {
                    "专款消费金额超出支出"
                }
                require(spentTxIds.add(txId)) { "同一流水重复专款消费" }
                when (res.targetType) {
                    ReservationTargetType.GOAL -> require(res.targetId == tx.goalId) { "消费专款目标不匹配" }
                    ReservationTargetType.OCCURRENCE -> require(res.targetId == tx.occurrenceId) { "消费专款账单不匹配" }
                    ReservationTargetType.FREE -> Unit
                }
            } else {
                require(e.transactionId == null) { "非消费释放不能关联流水" }
            }
            balanceByRes[res.id] = Money.safeAdd(balanceByRes.getOrDefault(res.id, 0L), e.deltaMinor)
        }

        for (res in r.reservations) {
            val bal = balanceByRes.getOrDefault(res.id, 0L)
            require(bal >= 0L) { "专款余额不能为负: ${res.name}" }
            if (res.archivedAt != null) require(bal == 0L) { "归档专款余额必须为零: ${res.name}" }
        }
    }

    private fun buildResult(
        backup: NativeBackupV3,
        sourceFormatVersion: Int,
        isLegacyUpgrade: Boolean,
    ): ParsedBackupResult {
        val r = backup.records
        val dates = r.transactions.map { it.date }.sorted()
        val balances = BalanceCalculator.computeAccountBalances(
            r.accounts.map { AccountSnapshot(it.id, it.name, it.type, it.openingDate, it.openingBalanceMinor, it.archivedAt) },
            r.transactions.map {
                TransactionSnapshot(
                    it.id, it.type, it.date, it.amountMinor, it.accountId, it.toAccountId,
                    it.categoryId, it.sourceId, it.direction, it.refundMark, it.refundOfTxId,
                    it.budgetExcluded, it.aaShares,
                )
            },
        )
        val totalBalance = BalanceCalculator.computeTotalBalance(balances)
        val totalReserved = Money.safeSum(r.reservationEntries.map { it.deltaMinor })
        return ParsedBackupResult(
            backup = backup,
            summary = BackupPreviewSummary(
                sourceFormatVersion = sourceFormatVersion,
                exportedAt = backup.exportedAt,
                timeZone = backup.timeZone,
                isLegacyUpgrade = isLegacyUpgrade,
                firstDate = dates.firstOrNull(),
                lastDate = dates.lastOrNull(),
                totalBalanceMinor = totalBalance,
                totalReservedMinor = totalReserved,
                accountCount = r.accounts.size,
                categoryCount = r.categories.size,
                sourceCount = r.sources.size,
                transactionCount = r.transactions.size,
                receiptCount = r.receipts.size,
                planCount = r.plans.size,
                occurrenceCount = r.occurrences.size,
                budgetCount = r.budgets.size,
                goalCount = r.goals.size,
                reservationCount = r.reservations.size,
                reservationEntryCount = r.reservationEntries.size,
                merchantRuleCount = r.merchantRules.size,
            ),
        )
    }

    private fun ensureUniqueIds(ids: List<String>, label: String) {
        val seen = HashSet<String>(ids.size)
        for (id in ids) {
            require(id.isNotBlank() && id.length <= 100) { "${label}ID 无效" }
            require(seen.add(id)) { "重复${label}ID: $id" }
        }
    }

    private fun parseIsoTimestamp(iso: String): Long = try {
        Instant.parse(iso).toEpochMilli()
    } catch (_: Exception) {
        throw IllegalArgumentException("无效时间戳: $iso")
    }

    private fun mapAccountType(raw: String): AccountType = when (raw) {
        "cash" -> AccountType.CASH
        "bank" -> AccountType.BANK
        "wallet" -> AccountType.WALLET
        "savings" -> AccountType.SAVINGS
        "foreign_card" -> AccountType.FOREIGN_CARD
        else -> throw IllegalArgumentException("未知账户类型: $raw")
    }

    private fun mapCategoryKind(raw: String): CategoryKind = when (raw) {
        "income" -> CategoryKind.INCOME
        "expense" -> CategoryKind.EXPENSE
        else -> throw IllegalArgumentException("未知分类方向: $raw")
    }

    private fun mapTransactionType(raw: String): TransactionType = when (raw) {
        "income" -> TransactionType.INCOME
        "expense" -> TransactionType.EXPENSE
        "transfer" -> TransactionType.TRANSFER
        "adjustment" -> TransactionType.ADJUSTMENT
        else -> throw IllegalArgumentException("未知流水类型: $raw")
    }

    private fun mapAdjustmentDirection(raw: String): AdjustmentDirection = when (raw) {
        "increase" -> AdjustmentDirection.INCREASE
        "decrease" -> AdjustmentDirection.DECREASE
        else -> throw IllegalArgumentException("未知校正方向: $raw")
    }

    private fun mapPlanKind(raw: String): PlanKind = when (raw) {
        "income" -> PlanKind.INCOME
        "bill" -> PlanKind.BILL
        else -> throw IllegalArgumentException("未知计划方向: $raw")
    }

    private fun mapPlanSchedule(raw: String): PlanSchedule = when (raw) {
        "once" -> PlanSchedule.ONCE
        "monthly" -> PlanSchedule.MONTHLY
        else -> throw IllegalArgumentException("未知计划周期: $raw")
    }

    private fun mapDisposition(raw: String): OccurrenceDisposition = when (raw) {
        "open" -> OccurrenceDisposition.OPEN
        "skipped" -> OccurrenceDisposition.SKIPPED
        "cancelled" -> OccurrenceDisposition.CANCELLED
        else -> throw IllegalArgumentException("未知实例状态: $raw")
    }

    private fun mapBudgetPeriod(raw: String): BudgetPeriod = when (raw) {
        "daily" -> BudgetPeriod.DAILY
        "monthly" -> BudgetPeriod.MONTHLY
        else -> throw IllegalArgumentException("未知预算周期: $raw")
    }

    private fun mapBudgetScope(raw: String): BudgetScope = when (raw) {
        "allExpense" -> BudgetScope.ALL_EXPENSE
        "category" -> BudgetScope.CATEGORY
        else -> throw IllegalArgumentException("未知预算范围: $raw")
    }

    private fun mapGoalStatus(raw: String): GoalStatus = when (raw) {
        "active" -> GoalStatus.ACTIVE
        "completed" -> GoalStatus.COMPLETED
        "abandoned" -> GoalStatus.ABANDONED
        else -> throw IllegalArgumentException("未知目标状态: $raw")
    }

    private fun mapTargetType(raw: String): ReservationTargetType = when (raw) {
        "goal" -> ReservationTargetType.GOAL
        "occurrence" -> ReservationTargetType.OCCURRENCE
        "free" -> ReservationTargetType.FREE
        else -> throw IllegalArgumentException("未知专款类型: $raw")
    }

    private fun mapEntryReason(raw: String): ReservationEntryReason = when (raw) {
        "allocate" -> ReservationEntryReason.ALLOCATE
        "release" -> ReservationEntryReason.RELEASE
        "spend" -> ReservationEntryReason.SPEND
        else -> throw IllegalArgumentException("未知预留原因: $raw")
    }
}

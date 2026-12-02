package app.yuliang.android.data.repository

import androidx.room.withTransaction
import app.yuliang.android.data.db.YuliangDatabase
import app.yuliang.android.data.db.dao.CaptureDao
import app.yuliang.android.data.db.entity.AccountEntity
import app.yuliang.android.data.db.entity.CaptureTraceEntity
import app.yuliang.android.data.db.entity.CapturedEventEntity
import app.yuliang.android.data.db.entity.CategoryEntity
import app.yuliang.android.data.db.entity.LedgerSettingsEntity
import app.yuliang.android.data.db.entity.MerchantRuleEntity
import app.yuliang.android.data.db.entity.PendingTransactionEntity
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.core.budget.BudgetPaceEngine
import app.yuliang.core.budget.BudgetShare
import app.yuliang.core.calendar.AccountingPeriod
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.capture.AccessibilityCaptureParser
import app.yuliang.core.capture.AccessibilityScreenSnapshot
import app.yuliang.core.capture.CaptureBrakeAdvice
import app.yuliang.core.capture.CaptureBrakeAdvisor
import app.yuliang.core.capture.CaptureFieldLock
import app.yuliang.core.capture.CaptureFusionEngine
import app.yuliang.core.capture.CategoryCandidate
import app.yuliang.core.capture.FusionDecision
import app.yuliang.core.capture.MerchantNormalizer
import app.yuliang.core.capture.MerchantRuleMatcher
import app.yuliang.core.capture.MerchantRuleRecord
import app.yuliang.core.capture.NotificationCaptureParser
import app.yuliang.core.capture.NotificationInput
import app.yuliang.core.capture.ParsedCapture
import app.yuliang.core.capture.PendingFusionCandidate
import app.yuliang.core.capture.SmsCaptureParser
import app.yuliang.core.capture.SmsInput
import app.yuliang.core.importer.AccountMatchCandidate
import app.yuliang.core.model.AccountSnapshot
import app.yuliang.core.model.CaptureChannel
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.CategorySnapshot
import app.yuliang.core.model.IncomeSourceSnapshot
import app.yuliang.core.model.PendingStatus
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.TraceOutcome
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import app.yuliang.core.model.TxSource
import app.yuliang.core.money.Money
import app.yuliang.core.planning.BudgetSnapshot
import app.yuliang.core.planning.GoalSnapshot
import app.yuliang.core.planning.LedgerPlanningSnapshot
import app.yuliang.core.planning.ReservationEntrySnapshot
import app.yuliang.core.planning.ReservationSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.time.Instant
import java.util.UUID

data class CaptureIngestConfig(
    val autoPostEnabled: Boolean = false,
    val recordRawEvents: Boolean = true,
    val recordTraces: Boolean = true,
    val defaultAccountId: String? = null,
)

enum class CaptureIngestAction {
    IGNORED,
    CREATED_PENDING,
    AUTO_POSTED,
    MERGED,
    SKIPPED_DUPLICATE,
}

data class CaptureIngestResult(
    val action: CaptureIngestAction,
    val pendingId: Long? = null,
    val status: PendingStatus? = null,
    val linkedTxId: String? = null,
    val parsed: ParsedCapture? = null,
    val categoryName: String? = null,
    val accountName: String? = null,
    val todayRemainingMinor: Long? = null,
    val brakeAdvice: CaptureBrakeAdvice? = null,
)

data class BatchConfirmResult(
    val confirmedCount: Int,
    val skippedAskCount: Int,
    val skippedRefundCount: Int,
    val createdTxIds: List<String>,
)

/**
 * 自动记账捕获仓库：
 * - 原始事件（7天/2000条）与溯源（1000条）自动裁剪；
 * - 180 秒跨通道融合与字段编辑锁；
 * - 凡写入/更新/删除正式流水 transactions 均经 LedgerRepository.executeCommand 事务边界；
 * - 商户学习规则（hits+1 + 上限 500 条 LRU 淘汰）；
 * - 退款配对原支出（写 REFUND_INCOME 并更新原支出 refundMark 释放预算占用）。
 */
class CaptureRepository(
    private val db: YuliangDatabase,
    private val ledgerRepository: LedgerRepository,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val settingsDao = db.settingsDao()
    private val ledgerDao = db.ledgerDao()
    private val planningDao = db.planningDao()
    private val captureDao = db.captureDao()
    private val ingestMutex = Mutex()

    companion object {
        const val RAW_EVENT_RETENTION_MILLIS: Long = 7L * 24L * 60L * 60L * 1000L
        const val MAX_RAW_EVENTS: Int = 2000
        const val MAX_CAPTURE_TRACES: Int = 1000
        const val MAX_MERCHANT_RULES: Int = 500

        /**
         * 在既有数据库事务中按归一化商户名学习或强化一条商户规则（hits + 1 + 500 条 LRU 淘汰）。
         */
        internal suspend fun learnMerchantRuleInTx(
            captureDao: CaptureDao,
            counterparty: String,
            txType: TransactionType,
            categoryId: String,
            accountId: String?,
            now: Long,
        ) {
            if (categoryId == LedgerRepository.SYSTEM_INCOME_REFUND_ID) return
            val matchKey = MerchantNormalizer.normalize(counterparty)
            if (matchKey.isEmpty()) return

            val existing = captureDao.findMerchantRule(matchKey, txType)
            if (existing != null) {
                captureDao.upsertMerchantRule(
                    existing.copy(
                        categoryId = categoryId,
                        accountId = accountId ?: existing.accountId,
                        hits = existing.hits + 1,
                        updatedAt = now,
                    ),
                )
            } else {
                captureDao.upsertMerchantRule(
                    MerchantRuleEntity(
                        matchKey = matchKey,
                        txType = txType,
                        categoryId = categoryId,
                        accountId = accountId,
                        hits = 1,
                        updatedAt = now,
                    ),
                )
            }
            if (captureDao.countMerchantRules() > MAX_MERCHANT_RULES) {
                captureDao.trimMerchantRulesLru(MAX_MERCHANT_RULES)
            }
        }
    }

    fun observeActivePending(): Flow<List<PendingTransactionEntity>> = captureDao.observeActivePending()
    fun observeUnresolvedCount(): Flow<Int> = captureDao.observeUnresolvedCount()
    fun observeRecentAutoPending(limit: Int = 50): Flow<List<PendingTransactionEntity>> =
        captureDao.observeRecentAutoPending(limit)
    fun observeRecentCapturedEvents(limit: Int = 100): Flow<List<CapturedEventEntity>> =
        captureDao.observeRecentCapturedEvents(limit)
    fun observeRecentCaptureTraces(limit: Int = 100): Flow<List<CaptureTraceEntity>> =
        captureDao.observeRecentCaptureTraces(limit)
    fun observeMerchantRules(): Flow<List<MerchantRuleEntity>> = captureDao.observeMerchantRules()

    suspend fun getPendingById(pendingId: Long): PendingTransactionEntity? = captureDao.getPendingById(pendingId)

    suspend fun ingestNotification(
        input: NotificationInput,
        config: CaptureIngestConfig = CaptureIngestConfig(),
    ): CaptureIngestResult {
        val now = clock.millis()
        val parsed = NotificationCaptureParser.parse(input)

        // 无论是否解析命中，若是支持包且开启原始事件记录，保留用于排错（7天/2000条自动清理）
        if (parsed == null) {
            if (config.recordRawEvents && NotificationCaptureParser.isSupportedPackage(input.packageName)) {
                db.withTransaction {
                    recordRawEventInTx(
                        rawEvent = RawEventDraft(
                            channel = input.channel,
                            packageName = input.packageName,
                            title = input.title,
                            text = input.text,
                            extraText = input.extraText,
                            eventTime = input.postedAtMillis,
                        ),
                        matchedRule = "",
                        queued = false,
                        now = now,
                    )
                }
            }
            return CaptureIngestResult(action = CaptureIngestAction.IGNORED)
        }

        return ingestParsedCapture(
            parsed = parsed,
            rawEvent = RawEventDraft(
                channel = input.channel,
                packageName = input.packageName,
                title = input.title,
                text = input.text,
                extraText = input.extraText,
                eventTime = input.postedAtMillis,
            ),
            config = config,
            now = now,
        )
    }

    suspend fun ingestAccessibility(
        snapshot: AccessibilityScreenSnapshot,
        config: CaptureIngestConfig = CaptureIngestConfig(),
    ): CaptureIngestResult {
        val now = clock.millis()
        val parsed = AccessibilityCaptureParser.parse(snapshot) ?: return CaptureIngestResult(action = CaptureIngestAction.IGNORED)

        // 隐私保护：仅在明确命中支付成功/转账页时记录脱敏摘要，不记录普通聊天或未命中屏幕内容
        return ingestParsedCapture(
            parsed = parsed,
            rawEvent = RawEventDraft(
                channel = CaptureChannel.A11Y,
                packageName = snapshot.packageName,
                title = snapshot.windowClassName.ifBlank { parsed.matchedRule },
                text = "${parsed.counterparty} ${Money.formatYuan(parsed.amountMinor, withSymbol = true)}",
                extraText = parsed.paymentInstrument,
                eventTime = snapshot.capturedAtMillis,
            ),
            config = config,
            now = now,
        )
    }

    suspend fun ingestSms(
        input: SmsInput,
        config: CaptureIngestConfig = CaptureIngestConfig(),
    ): CaptureIngestResult {
        val now = clock.millis()
        val parsed = SmsCaptureParser.parse(input) ?: return CaptureIngestResult(action = CaptureIngestAction.IGNORED)

        // 隐私保护：仅在命中银行动账短信时记录事件，严禁将验证码/私人短信落库
        return ingestParsedCapture(
            parsed = parsed,
            rawEvent = RawEventDraft(
                channel = CaptureChannel.SMS,
                packageName = parsed.sourcePackage,
                title = input.sender,
                text = input.body,
                extraText = parsed.paymentInstrument,
                eventTime = input.receivedAtMillis,
            ),
            config = config,
            now = now,
        )
    }

    private suspend fun ingestParsedCapture(
        parsed: ParsedCapture,
        rawEvent: RawEventDraft,
        config: CaptureIngestConfig,
        now: Long,
    ): CaptureIngestResult = ingestMutex.withLock {
        // 先行读写只读快照与非事务预备，若需 AUTO 入账或回填正式流水则进入 LedgerRepository.executeCommand
        val prep = db.withTransaction {
            val settings = settingsDao.getSettings()
            val meta = settingsDao.getLocalMeta()
            val activeAccounts = ledgerDao.getAllAccounts().filter { it.archivedAt == null }
            val activeCategories = ledgerDao.getAllCategories().filter { it.archivedAt == null }
            val rules = captureDao.getAllMerchantRules().map { r ->
                MerchantRuleRecord(r.matchKey, r.txType, r.categoryId, r.accountId, r.hits, r.updatedAt)
            }
            val accountCandidates = activeAccounts.map { a ->
                AccountMatchCandidate(a.id, a.name, a.type, a.cardLast4, a.institutionName)
            }
            val categoryCandidates = activeCategories.map { c ->
                CategoryCandidate(c.id, c.name, c.kind)
            }
            val fallbackAccId = resolveDefaultAccountId(config.defaultAccountId, activeAccounts)
            val classification = MerchantRuleMatcher.classify(
                type = parsed.type,
                counterparty = parsed.counterparty,
                note = parsed.note,
                paymentInstrument = parsed.paymentInstrument,
                isRefund = parsed.isRefund,
                learnedRules = rules,
                categories = categoryCandidates,
                accounts = accountCandidates,
                defaultAccountId = fallbackAccId,
                systemExpenseOtherId = LedgerRepository.SYSTEM_EXPENSE_OTHER_ID,
                systemIncomeOtherId = LedgerRepository.SYSTEM_INCOME_OTHER_ID,
                systemIncomeRefundId = LedgerRepository.SYSTEM_INCOME_REFUND_ID,
            )

            val minCapturedAt = now - CaptureFusionEngine.FUSION_WINDOW_MILLIS
            val maxCapturedAt = now + CaptureFusionEngine.FUSION_WINDOW_MILLIS
            val windowEntities = captureDao.findFusionCandidates(
                type = parsed.type,
                amountMinor = parsed.amountMinor,
                minCapturedAt = minCapturedAt,
                maxCapturedAt = maxCapturedAt,
            )
            val dedupEntity = captureDao.getPendingByDedupKey(parsed.dedupKey)
            val candidates = (windowEntities + listOfNotNull(dedupEntity))
                .distinctBy { it.id }
                .map { it.toFusionCandidate() }

            val decision = CaptureFusionEngine.evaluate(
                incoming = parsed,
                incomingCapturedAt = now,
                incomingClassification = classification,
                candidates = candidates,
                autoPostEnabled = config.autoPostEnabled,
                accounts = accountCandidates,
                categories = categoryCandidates,
                learnedRules = rules,
                defaultAccountId = fallbackAccId,
                systemExpenseOtherId = LedgerRepository.SYSTEM_EXPENSE_OTHER_ID,
                systemIncomeOtherId = LedgerRepository.SYSTEM_INCOME_OTHER_ID,
                systemIncomeRefundId = LedgerRepository.SYSTEM_INCOME_REFUND_ID,
            )

            IngestPrep(
                settings = settings,
                epoch = meta?.epoch,
                activeAccounts = activeAccounts,
                activeCategories = activeCategories,
                decision = decision,
                existingEntitiesById = (windowEntities + listOfNotNull(dedupEntity)).associateBy { it.id },
            )
        }

        return@withLock when (val decision = prep.decision) {
            is FusionDecision.SkipDuplicate -> {
                db.withTransaction {
                    if (config.recordRawEvents) {
                        recordRawEventInTx(rawEvent, parsed.matchedRule, queued = false, now = now)
                    }
                    if (config.recordTraces) {
                        recordTraceInTx(
                            channel = rawEvent.channel,
                            packageName = rawEvent.packageName,
                            matchedRule = parsed.matchedRule,
                            dedupKey = parsed.dedupKey,
                            outcome = decision.outcome,
                            amountMinor = parsed.amountMinor,
                            counterparty = parsed.counterparty,
                            summary = decision.reason,
                            now = now,
                        )
                    }
                }
                CaptureIngestResult(
                    action = CaptureIngestAction.SKIPPED_DUPLICATE,
                    pendingId = decision.targetId,
                    parsed = parsed,
                )
            }

            is FusionDecision.MergeIntoExisting -> {
                val target = prep.existingEntitiesById.getValue(decision.targetId)
                val updatedPending = target.copy(
                    counterparty = decision.mergedCounterparty.take(120),
                    note = decision.mergedNote.take(1000),
                    paymentInstrument = decision.mergedPaymentInstrument.take(120),
                    suggestedCategoryId = decision.mergedCategoryId,
                    suggestedAccountId = decision.mergedAccountId,
                    bankEventKey = decision.mergedBankEventKey,
                    notificationKey = decision.mergedNotificationKey,
                    flowId = decision.mergedFlowId,
                )

                val linkedTxId = decision.linkedTxId
                if (decision.targetStatus == PendingStatus.AUTO && linkedTxId != null && prep.epoch != null) {
                    val opId = "cap_merge_${target.id}_${parsed.dedupKey}"
                    val payloadKey = "capMerge:${target.id}:${parsed.dedupKey}:${updatedPending.counterparty}:${updatedPending.paymentInstrument}:${updatedPending.suggestedCategoryId}:${updatedPending.suggestedAccountId}"
                    ledgerRepository.executeCommand(opId, prep.epoch, "captureMergeAuto", payloadKey) {
                        captureDao.updatePending(updatedPending)
                        val existingTx = ledgerDao.getTransactionById(linkedTxId)
                        if (existingTx != null) {
                            val newCategoryId = validateMergedCategoryId(
                                txType = existingTx.type,
                                candidateCategoryId = updatedPending.suggestedCategoryId,
                                fallbackCategoryId = existingTx.categoryId,
                            )
                            val newAccountId = validateMergedAccountId(
                                txDate = existingTx.date,
                                candidateAccountId = updatedPending.suggestedAccountId,
                                fallbackAccountId = existingTx.accountId,
                            )
                            ledgerDao.upsertTransaction(
                                existingTx.copy(
                                    counterparty = updatedPending.counterparty,
                                    note = updatedPending.note,
                                    paymentInstrument = updatedPending.paymentInstrument,
                                    categoryId = newCategoryId,
                                    accountId = newAccountId,
                                    revision = existingTx.revision + 1,
                                    updatedAt = now,
                                ),
                            )
                        }
                        if (config.recordRawEvents) {
                            recordRawEventInTx(rawEvent, parsed.matchedRule, queued = false, now = now)
                        }
                        if (config.recordTraces) {
                            recordTraceInTx(
                                channel = rawEvent.channel,
                                packageName = rawEvent.packageName,
                                matchedRule = parsed.matchedRule,
                                dedupKey = parsed.dedupKey,
                                outcome = decision.outcome,
                                amountMinor = parsed.amountMinor,
                                counterparty = updatedPending.counterparty,
                                summary = "融合到已有记录#${target.id}",
                                now = now,
                            )
                        }
                        listOfNotNull(linkedTxId)
                    }
                } else {
                    db.withTransaction {
                        captureDao.updatePending(updatedPending)
                        if (config.recordRawEvents) {
                            recordRawEventInTx(rawEvent, parsed.matchedRule, queued = false, now = now)
                        }
                        if (config.recordTraces) {
                            recordTraceInTx(
                                channel = rawEvent.channel,
                                packageName = rawEvent.packageName,
                                matchedRule = parsed.matchedRule,
                                dedupKey = parsed.dedupKey,
                                outcome = decision.outcome,
                                amountMinor = parsed.amountMinor,
                                counterparty = updatedPending.counterparty,
                                summary = "融合到已有待确认#${target.id}",
                                now = now,
                            )
                        }
                    }
                }

                val todayRem = computeTodayRemainingMinorSafe()
                CaptureIngestResult(
                    action = CaptureIngestAction.MERGED,
                    pendingId = updatedPending.id,
                    status = updatedPending.status,
                    linkedTxId = linkedTxId,
                    parsed = parsed,
                    categoryName = prep.activeCategories.firstOrNull { it.id == updatedPending.suggestedCategoryId }?.name,
                    accountName = prep.activeAccounts.firstOrNull { it.id == updatedPending.suggestedAccountId }?.name,
                    todayRemainingMinor = todayRem,
                )
            }

            is FusionDecision.CreateNew -> {
                val canAutoPost = decision.initialStatus == PendingStatus.AUTO &&
                    prep.settings != null &&
                    prep.epoch != null &&
                    canAutoWriteToAccount(
                        accountId = decision.suggestedAccountId,
                        occurredAt = parsed.occurredAt,
                        settings = prep.settings,
                        activeAccounts = prep.activeAccounts,
                    )

                if (canAutoPost && prep.settings != null && prep.epoch != null) {
                    val txId = UUID.randomUUID().toString()
                    val opId = "cap_auto_${parsed.dedupKey}"
                    val dateIso = dateIsoInSettings(parsed.occurredAt, prep.settings)
                    val targetAccId = decision.suggestedAccountId!!
                    val targetCatId = resolveSafeCategoryId(
                        type = parsed.type,
                        candidateCategoryId = decision.suggestedCategoryId,
                        activeCategories = prep.activeCategories,
                        isRefund = false,
                    )
                    val payloadKey = "capAuto:${parsed.dedupKey}:$targetAccId:$targetCatId:${parsed.amountMinor}:$dateIso"
                    var insertedPendingId = 0L

                    ledgerRepository.executeCommand(opId, prep.epoch, "captureAutoPost", payloadKey) {
                        val txEntity = TransactionEntity(
                            id = txId,
                            operationId = opId,
                            type = parsed.type,
                            date = dateIso,
                            occurredAt = parsed.occurredAt,
                            amountMinor = parsed.amountMinor,
                            accountId = targetAccId,
                            categoryId = targetCatId,
                            counterparty = decision.counterparty.take(120),
                            note = decision.note.take(1000),
                            txSource = channelToTxSource(rawEvent.channel),
                            externalId = "CAP:${parsed.dedupKey}",
                            paymentInstrument = decision.paymentInstrument.take(120),
                            flowId = parsed.matchedRule,
                            createdAt = now,
                            updatedAt = now,
                        )
                        ledgerDao.upsertTransaction(txEntity)

                        insertedPendingId = captureDao.insertPending(
                            PendingTransactionEntity(
                                status = PendingStatus.AUTO,
                                type = parsed.type,
                                amountMinor = parsed.amountMinor,
                                occurredAt = parsed.occurredAt,
                                capturedAt = now,
                                counterparty = decision.counterparty.take(120),
                                note = decision.note.take(1000),
                                paymentInstrument = decision.paymentInstrument.take(120),
                                sourceChannel = rawEvent.channel,
                                sourcePackage = parsed.sourcePackage,
                                matchedRule = parsed.matchedRule,
                                dedupKey = parsed.dedupKey,
                                flowId = parsed.matchedRule,
                                notificationKey = parsed.notificationKey,
                                bankEventKey = parsed.bankEventKey,
                                suggestedCategoryId = targetCatId,
                                suggestedAccountId = targetAccId,
                                linkedTxId = txId,
                                isRefund = false,
                                userEditedFieldsMask = CaptureFieldLock.NONE,
                            ),
                        )
                        if (config.recordRawEvents) {
                            recordRawEventInTx(rawEvent, parsed.matchedRule, queued = true, now = now)
                        }
                        if (config.recordTraces) {
                            recordTraceInTx(
                                channel = rawEvent.channel,
                                packageName = rawEvent.packageName,
                                matchedRule = parsed.matchedRule,
                                dedupKey = parsed.dedupKey,
                                outcome = TraceOutcome.AUTO_ENTRY,
                                amountMinor = parsed.amountMinor,
                                counterparty = decision.counterparty,
                                summary = "自动入账 tx=$txId",
                                now = now,
                            )
                        }
                        listOf(txId)
                    }

                    val advice = computeBrakeAdviceSafe(parsed = parsed, alreadyPosted = true)
                    val todayRem = advice?.todayRemainingMinor ?: computeTodayRemainingMinorSafe()
                    CaptureIngestResult(
                        action = CaptureIngestAction.AUTO_POSTED,
                        pendingId = insertedPendingId,
                        status = PendingStatus.AUTO,
                        linkedTxId = txId,
                        parsed = parsed,
                        categoryName = prep.activeCategories.firstOrNull { it.id == targetCatId }?.name,
                        accountName = prep.activeAccounts.firstOrNull { it.id == targetAccId }?.name,
                        todayRemainingMinor = todayRem,
                        brakeAdvice = advice,
                    )
                } else {
                    val effectiveStatus = if (decision.initialStatus == PendingStatus.AUTO) {
                        PendingStatus.PENDING
                    } else {
                        decision.initialStatus
                    }
                    val insertedPendingId = db.withTransaction {
                        val id = captureDao.insertPending(
                            PendingTransactionEntity(
                                status = effectiveStatus,
                                type = parsed.type,
                                amountMinor = parsed.amountMinor,
                                occurredAt = parsed.occurredAt,
                                capturedAt = now,
                                counterparty = decision.counterparty.take(120),
                                note = decision.note.take(1000),
                                paymentInstrument = decision.paymentInstrument.take(120),
                                sourceChannel = rawEvent.channel,
                                sourcePackage = parsed.sourcePackage,
                                matchedRule = parsed.matchedRule,
                                dedupKey = parsed.dedupKey,
                                flowId = parsed.matchedRule,
                                notificationKey = parsed.notificationKey,
                                bankEventKey = parsed.bankEventKey,
                                suggestedCategoryId = decision.suggestedCategoryId,
                                suggestedAccountId = decision.suggestedAccountId,
                                linkedTxId = null,
                                isRefund = decision.isRefund,
                                userEditedFieldsMask = CaptureFieldLock.NONE,
                            ),
                        )
                        if (config.recordRawEvents) {
                            recordRawEventInTx(rawEvent, parsed.matchedRule, queued = true, now = now)
                        }
                        if (config.recordTraces) {
                            recordTraceInTx(
                                channel = rawEvent.channel,
                                packageName = rawEvent.packageName,
                                matchedRule = parsed.matchedRule,
                                dedupKey = parsed.dedupKey,
                                outcome = TraceOutcome.PENDING,
                                amountMinor = parsed.amountMinor,
                                counterparty = decision.counterparty,
                                summary = "入待处理队列(${effectiveStatus.name})",
                                now = now,
                            )
                        }
                        id
                    }
                    val advice = computeBrakeAdviceSafe(parsed = parsed, alreadyPosted = false)
                    val todayRem = advice?.todayRemainingMinor ?: computeTodayRemainingMinorSafe()
                    CaptureIngestResult(
                        action = CaptureIngestAction.CREATED_PENDING,
                        pendingId = insertedPendingId,
                        status = effectiveStatus,
                        parsed = parsed,
                        categoryName = prep.activeCategories.firstOrNull { it.id == decision.suggestedCategoryId }?.name,
                        accountName = prep.activeAccounts.firstOrNull { it.id == decision.suggestedAccountId }?.name,
                        todayRemainingMinor = todayRem,
                        brakeAdvice = advice,
                    )
                }
            }
        }
    }

    /**
     * 修改待确认草稿字段并持久化字段编辑锁（userEditedFieldsMask），防止后续跨通道通知覆盖用户修改。
     */
    suspend fun updatePendingDraft(
        pendingId: Long,
        type: TransactionType? = null,
        amountMinor: Long? = null,
        counterparty: String? = null,
        note: String? = null,
        suggestedCategoryId: String? = null,
        suggestedAccountId: String? = null,
    ): PendingTransactionEntity = db.withTransaction {
        val existing = captureDao.getPendingById(pendingId)
            ?: throw IllegalArgumentException("待确认记录不存在")
        require(existing.status in setOf(PendingStatus.PENDING, PendingStatus.ASK, PendingStatus.REFUND_PENDING)) {
            "仅支持编辑待处理队列记录"
        }

        var mask = existing.userEditedFieldsMask
        if (type != null && type != existing.type) {
            require(type == TransactionType.INCOME || type == TransactionType.EXPENSE) { "仅支持收入或支出类型" }
            mask = CaptureFieldLock.lock(mask, CaptureFieldLock.TYPE)
        }
        if (amountMinor != null && amountMinor != existing.amountMinor) {
            Money.requirePositiveMinor(amountMinor)
            mask = CaptureFieldLock.lock(mask, CaptureFieldLock.AMOUNT)
        }
        if (counterparty != null && counterparty.trim() != existing.counterparty) {
            mask = CaptureFieldLock.lock(mask, CaptureFieldLock.COUNTERPARTY)
        }
        if (note != null && note.trim() != existing.note) {
            mask = CaptureFieldLock.lock(mask, CaptureFieldLock.NOTE)
        }
        if (suggestedCategoryId != null && suggestedCategoryId != existing.suggestedCategoryId) {
            mask = CaptureFieldLock.lock(mask, CaptureFieldLock.CATEGORY)
        }
        if (suggestedAccountId != null && suggestedAccountId != existing.suggestedAccountId) {
            mask = CaptureFieldLock.lock(mask, CaptureFieldLock.ACCOUNT)
        }

        val updated = existing.copy(
            type = type ?: existing.type,
            amountMinor = amountMinor ?: existing.amountMinor,
            counterparty = (counterparty?.trim() ?: existing.counterparty).take(120),
            note = (note?.trim() ?: existing.note).take(1000),
            suggestedCategoryId = suggestedCategoryId ?: existing.suggestedCategoryId,
            suggestedAccountId = suggestedAccountId ?: existing.suggestedAccountId,
            userEditedFieldsMask = mask,
        )
        captureDao.updatePending(updated)
        updated
    }

    /**
     * 确认 PENDING / ASK 条目写入正式流水，可选学习 merchant_rules 与标记为 AUTO（悬浮卡倒计时自动确认）。
     */
    suspend fun confirmPending(
        pendingId: Long,
        accountId: String? = null,
        categoryId: String? = null,
        counterparty: String? = null,
        note: String? = null,
        amountMinor: Long? = null,
        dateOverride: String? = null,
        budgetExcluded: Boolean = false,
        aaShares: Int = 0,
        allowNegative: Boolean = true,
        expectedEpoch: String,
        operationId: String,
        learnMerchantRule: Boolean = true,
        markAsAutoConfirmed: Boolean = false,
        recordAutoTrace: Boolean = false,
    ): String {
        val payloadKey = listOf(
            "confirmPending", pendingId, accountId, categoryId, counterparty?.trim(),
            note?.trim(), amountMinor, dateOverride, budgetExcluded, aaShares, allowNegative,
            learnMerchantRule, markAsAutoConfirmed,
        ).joinToString("|")

        val refs = ledgerRepository.executeCommand(operationId, expectedEpoch, "confirmPending", payloadKey) {
            val pending = captureDao.getPendingById(pendingId)
                ?: throw IllegalArgumentException("待确认记录不存在")
            if (pending.status != PendingStatus.PENDING && pending.status != PendingStatus.ASK) {
                throw IllegalStateException("当前状态(${pending.status})不能作为普通待确认入账")
            }

            val finalAmount = amountMinor ?: pending.amountMinor
            Money.requirePositiveMinor(finalAmount)
            val finalCounterparty = (counterparty?.trim() ?: pending.counterparty).take(120)
            val finalNote = (note?.trim() ?: pending.note).take(1000)

            val settings = settingsDao.getSettings() ?: throw IllegalStateException("账本设置尚未初始化")
            val todayIso = LedgerDate.todayIso(settings.timeZone, clock)
            val txDate = dateOverride?.let { LedgerDate.format(LedgerDate.parse(it)) }
                ?: dateIsoInSettings(pending.occurredAt, settings)
            require(txDate <= todayIso) { "流水日期不能晚于今天（$todayIso）" }

            val targetAccId = accountId ?: pending.suggestedAccountId
                ?: throw IllegalArgumentException("请选择入账账户")
            val account = ledgerDao.getAccountById(targetAccId)
                ?: throw IllegalArgumentException("账户不存在")
            if (account.archivedAt != null) throw IllegalStateException("账户已归档")
            require(txDate >= account.openingDate) { "流水日期不得早于账户开户日（${account.openingDate}）" }

            val targetCatId = categoryId ?: pending.suggestedCategoryId
                ?: if (pending.type == TransactionType.INCOME) {
                    LedgerRepository.SYSTEM_INCOME_OTHER_ID
                } else {
                    LedgerRepository.SYSTEM_EXPENSE_OTHER_ID
                }
            val category = ledgerDao.getCategoryById(targetCatId)
                ?: throw IllegalArgumentException("分类不存在")
            val expectedKind = if (pending.type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
            require(category.kind == expectedKind) { "分类方向与流水类型不匹配" }
            if (category.archivedAt != null) throw IllegalStateException("不能选择已归档分类")

            if (pending.type == TransactionType.EXPENSE) {
                BudgetShare.requireValidAaShares(aaShares)
            }

            val beforeBalance = ledgerDao.computeAccountBalance(targetAccId) ?: account.openingBalanceMinor
            val now = clock.millis()
            val txId = UUID.randomUUID().toString()
            val tx = TransactionEntity(
                id = txId,
                operationId = "cap_confirm_${pending.id}_$operationId",
                type = pending.type,
                date = txDate,
                occurredAt = pending.occurredAt,
                amountMinor = finalAmount,
                accountId = targetAccId,
                categoryId = targetCatId,
                counterparty = finalCounterparty,
                note = finalNote,
                budgetExcluded = if (pending.type == TransactionType.EXPENSE) budgetExcluded else false,
                aaShares = if (pending.type == TransactionType.EXPENSE) aaShares else 0,
                txSource = channelToTxSource(pending.sourceChannel),
                externalId = "CAP:${pending.dedupKey}",
                paymentInstrument = pending.paymentInstrument.take(120),
                flowId = pending.flowId,
                createdAt = now,
                updatedAt = now,
            )
            ledgerDao.upsertTransaction(tx)

            if (!allowNegative) {
                val afterBalance = ledgerDao.computeAccountBalance(targetAccId) ?: 0L
                if (afterBalance < 0L && afterBalance < beforeBalance) {
                    throw IllegalStateException("余额不足：如确已发生，请确认负余额后保存")
                }
            }

            captureDao.updatePending(
                pending.copy(
                    status = if (markAsAutoConfirmed) PendingStatus.AUTO else PendingStatus.CONFIRMED,
                    amountMinor = finalAmount,
                    counterparty = finalCounterparty,
                    note = finalNote,
                    suggestedAccountId = targetAccId,
                    suggestedCategoryId = targetCatId,
                    linkedTxId = txId,
                ),
            )

            if (learnMerchantRule) {
                learnMerchantRuleInTx(
                    counterparty = finalCounterparty,
                    txType = pending.type,
                    categoryId = targetCatId,
                    accountId = targetAccId,
                    now = now,
                )
            }
            if (markAsAutoConfirmed && recordAutoTrace) {
                recordTraceInTx(
                    channel = pending.sourceChannel,
                    packageName = pending.sourcePackage,
                    matchedRule = pending.matchedRule,
                    dedupKey = pending.dedupKey,
                    outcome = TraceOutcome.AUTO_ENTRY,
                    amountMinor = finalAmount,
                    counterparty = finalCounterparty,
                    summary = "悬浮卡倒计时自动入账 tx=$txId",
                    now = now,
                )
            }
            listOf(txId)
        }
        return refs.single()
    }

    /**
     * 一键确认所有普通 PENDING 条目，严格跳过 ASK（微信红包/不确定收入）与 REFUND_PENDING（退款）。
     */
    suspend fun batchConfirmPending(
        expectedEpoch: String,
        operationId: String,
        defaultAccountId: String? = null,
        allowNegative: Boolean = true,
    ): BatchConfirmResult {
        val payloadKey = "batchConfirm:$defaultAccountId:$allowNegative"
        var confirmedCount = 0
        var skippedAsk = 0
        var skippedRefund = 0

        val createdTxIds = ledgerRepository.executeCommand(operationId, expectedEpoch, "batchConfirmPending", payloadKey) {
            val pendingList = captureDao.getPendingByStatus(PendingStatus.PENDING)
            skippedAsk = captureDao.getPendingByStatus(PendingStatus.ASK).size
            skippedRefund = captureDao.getPendingByStatus(PendingStatus.REFUND_PENDING).size

            if (pendingList.isEmpty()) return@executeCommand emptyList()

            val settings = settingsDao.getSettings() ?: throw IllegalStateException("账本设置尚未初始化")
            val todayIso = LedgerDate.todayIso(settings.timeZone, clock)
            val activeAccounts = ledgerDao.getAllAccounts().filter { it.archivedAt == null }
            val activeCategories = ledgerDao.getAllCategories().filter { it.archivedAt == null }
            val fallbackAccId = resolveDefaultAccountId(defaultAccountId, activeAccounts)
                ?: throw IllegalStateException("无可用活跃账户，请先创建账户")

            val now = clock.millis()
            val txIds = ArrayList<String>(pendingList.size)

            for (pending in pendingList) {
                val txDate = dateIsoInSettings(pending.occurredAt, settings)
                if (txDate > todayIso) continue

                val targetAcc = activeAccounts.firstOrNull { it.id == pending.suggestedAccountId }
                    ?: activeAccounts.firstOrNull { it.id == fallbackAccId }
                    ?: continue
                if (txDate < targetAcc.openingDate) continue

                val targetCatId = resolveSafeCategoryId(
                    type = pending.type,
                    candidateCategoryId = pending.suggestedCategoryId,
                    activeCategories = activeCategories,
                    isRefund = false,
                )

                val beforeBalance = ledgerDao.computeAccountBalance(targetAcc.id) ?: targetAcc.openingBalanceMinor
                val txId = UUID.randomUUID().toString()
                ledgerDao.upsertTransaction(
                    TransactionEntity(
                        id = txId,
                        operationId = "cap_batch_${pending.id}_$operationId",
                        type = pending.type,
                        date = txDate,
                        occurredAt = pending.occurredAt,
                        amountMinor = pending.amountMinor,
                        accountId = targetAcc.id,
                        categoryId = targetCatId,
                        counterparty = pending.counterparty.take(120),
                        note = pending.note.take(1000),
                        txSource = channelToTxSource(pending.sourceChannel),
                        externalId = "CAP:${pending.dedupKey}",
                        paymentInstrument = pending.paymentInstrument.take(120),
                        flowId = pending.flowId,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )

                if (!allowNegative) {
                    val afterBalance = ledgerDao.computeAccountBalance(targetAcc.id) ?: 0L
                    if (afterBalance < 0L && afterBalance < beforeBalance) {
                        throw IllegalStateException("账户 ${targetAcc.name} 余额不足")
                    }
                }

                captureDao.updatePending(
                    pending.copy(
                        status = PendingStatus.CONFIRMED,
                        suggestedAccountId = targetAcc.id,
                        suggestedCategoryId = targetCatId,
                        linkedTxId = txId,
                    ),
                )
                learnMerchantRuleInTx(
                    counterparty = pending.counterparty,
                    txType = pending.type,
                    categoryId = targetCatId,
                    accountId = targetAcc.id,
                    now = now,
                )
                txIds.add(txId)
                confirmedCount++
            }
            txIds
        }

        return BatchConfirmResult(
            confirmedCount = confirmedCount,
            skippedAskCount = skippedAsk,
            skippedRefundCount = skippedRefund,
            createdTxIds = createdTxIds,
        )
    }

    /**
     * 将 REFUND_PENDING 条目配对至原支出交易：
     * - 写入 REFUND_INCOME 正式收入流水（refundOfTxId = originalExpenseTxId）
     * - 按累计退款额更新原支出的 refundMark 为 REFUNDED_EXPENSE 或 PARTIAL_REFUNDED_EXPENSE，自动释放预算占用
     * - 标记 pending 为 CONFIRMED
     */
    suspend fun pairRefundPending(
        pendingId: Long,
        originalExpenseTxId: String,
        accountId: String? = null,
        note: String? = null,
        expectedEpoch: String,
        operationId: String,
    ): String {
        val payloadKey = "pairRefund:$pendingId:$originalExpenseTxId:$accountId:${note?.trim()}"
        val refs = ledgerRepository.executeCommand(operationId, expectedEpoch, "pairRefundPending", payloadKey) {
            val pending = captureDao.getPendingById(pendingId)
                ?: throw IllegalArgumentException("待配对退款不存在")
            if (pending.status != PendingStatus.REFUND_PENDING) {
                throw IllegalStateException("仅 REFUND_PENDING 状态支持配对退款")
            }

            val original = ledgerDao.getTransactionById(originalExpenseTxId)
                ?: throw IllegalArgumentException("原支出交易不存在")
            if (original.type != TransactionType.EXPENSE) {
                throw IllegalStateException("退款只能配对支出交易")
            }

            val existingRefunds = ledgerDao.getRefundIncomesForExpense(originalExpenseTxId)
            val alreadyRefunded = Money.safeSum(existingRefunds.map { it.amountMinor })
            val totalRefunded = Money.safeAdd(alreadyRefunded, pending.amountMinor)
            if (totalRefunded > original.amountMinor) {
                throw IllegalStateException("累计退款金额超过原支出金额")
            }

            val settings = settingsDao.getSettings() ?: throw IllegalStateException("账本设置尚未初始化")
            val todayIso = LedgerDate.todayIso(settings.timeZone, clock)
            val refundDate = dateIsoInSettings(pending.occurredAt, settings)
            require(refundDate <= todayIso) { "退款日期不能晚于今天（$todayIso）" }

            val targetAccId = accountId ?: pending.suggestedAccountId ?: original.accountId
            val targetAcc = ledgerDao.getAccountById(targetAccId)
                ?: throw IllegalArgumentException("入账账户不存在")
            if (targetAcc.archivedAt != null) throw IllegalStateException("入账账户已归档")
            require(refundDate >= targetAcc.openingDate) { "退款日期不得早于账户开户日（${targetAcc.openingDate}）" }

            val origAcc = ledgerDao.getAccountById(original.accountId)
            if (origAcc?.archivedAt != null) throw IllegalStateException("原支出账户已归档")

            val now = clock.millis()
            val refundTxId = UUID.randomUUID().toString()
            val refundNote = (note?.trim()?.takeIf { it.isNotEmpty() }
                ?: pending.note.ifBlank { "退款：${original.counterparty}" }).take(1000)

            ledgerDao.upsertTransaction(
                TransactionEntity(
                    id = refundTxId,
                    operationId = "cap_refund_${pending.id}_$operationId",
                    type = TransactionType.INCOME,
                    date = refundDate,
                    occurredAt = pending.occurredAt,
                    amountMinor = pending.amountMinor,
                    accountId = targetAccId,
                    categoryId = LedgerRepository.SYSTEM_INCOME_REFUND_ID,
                    counterparty = pending.counterparty.ifBlank { original.counterparty }.take(120),
                    note = refundNote,
                    refundMark = RefundMark.REFUND_INCOME,
                    refundOfTxId = original.id,
                    txSource = channelToTxSource(pending.sourceChannel),
                    externalId = "CAP:${pending.dedupKey}",
                    paymentInstrument = pending.paymentInstrument.take(120),
                    flowId = pending.flowId,
                    createdAt = now,
                    updatedAt = now,
                ),
            )

            val newMark = if (totalRefunded >= original.amountMinor) {
                RefundMark.REFUNDED_EXPENSE
            } else {
                RefundMark.PARTIAL_REFUNDED_EXPENSE
            }
            ledgerDao.upsertTransaction(
                original.copy(
                    refundMark = newMark,
                    refundPending = false,
                    revision = original.revision + 1,
                    updatedAt = now,
                ),
            )

            captureDao.updatePending(
                pending.copy(
                    status = PendingStatus.CONFIRMED,
                    suggestedAccountId = targetAccId,
                    suggestedCategoryId = LedgerRepository.SYSTEM_INCOME_REFUND_ID,
                    linkedTxId = refundTxId,
                ),
            )
            listOf(refundTxId, original.id)
        }
        return refs.first()
    }

    /**
     * 将 REFUND_PENDING 条目不绑定原支出，直接记为普通退款收入（REFUND_INCOME）。
     */
    suspend fun confirmRefundAsStandaloneIncome(
        pendingId: Long,
        accountId: String? = null,
        note: String? = null,
        expectedEpoch: String,
        operationId: String,
    ): String {
        val payloadKey = "confirmRefundStandalone:$pendingId:$accountId:${note?.trim()}"
        val refs = ledgerRepository.executeCommand(operationId, expectedEpoch, "confirmRefundStandalone", payloadKey) {
            val pending = captureDao.getPendingById(pendingId)
                ?: throw IllegalArgumentException("待配对退款不存在")
            if (pending.status != PendingStatus.REFUND_PENDING) {
                throw IllegalStateException("仅 REFUND_PENDING 状态支持记为普通退款收入")
            }

            val settings = settingsDao.getSettings() ?: throw IllegalStateException("账本设置尚未初始化")
            val todayIso = LedgerDate.todayIso(settings.timeZone, clock)
            val refundDate = dateIsoInSettings(pending.occurredAt, settings)
            require(refundDate <= todayIso) { "退款日期不能晚于今天（$todayIso）" }

            val targetAccId = accountId ?: pending.suggestedAccountId
                ?: throw IllegalArgumentException("请选择入账账户")
            val targetAcc = ledgerDao.getAccountById(targetAccId)
                ?: throw IllegalArgumentException("入账账户不存在")
            if (targetAcc.archivedAt != null) throw IllegalStateException("入账账户已归档")
            require(refundDate >= targetAcc.openingDate) { "退款日期不得早于账户开户日（${targetAcc.openingDate}）" }

            val now = clock.millis()
            val txId = UUID.randomUUID().toString()
            val refundNote = (note?.trim()?.takeIf { it.isNotEmpty() } ?: pending.note).take(1000)

            ledgerDao.upsertTransaction(
                TransactionEntity(
                    id = txId,
                    operationId = "cap_refund_standalone_${pending.id}_$operationId",
                    type = TransactionType.INCOME,
                    date = refundDate,
                    occurredAt = pending.occurredAt,
                    amountMinor = pending.amountMinor,
                    accountId = targetAccId,
                    categoryId = LedgerRepository.SYSTEM_INCOME_REFUND_ID,
                    counterparty = pending.counterparty.take(120),
                    note = refundNote,
                    refundMark = RefundMark.REFUND_INCOME,
                    refundOfTxId = null,
                    txSource = channelToTxSource(pending.sourceChannel),
                    externalId = "CAP:${pending.dedupKey}",
                    paymentInstrument = pending.paymentInstrument.take(120),
                    flowId = pending.flowId,
                    createdAt = now,
                    updatedAt = now,
                ),
            )

            captureDao.updatePending(
                pending.copy(
                    status = PendingStatus.CONFIRMED,
                    suggestedAccountId = targetAccId,
                    suggestedCategoryId = LedgerRepository.SYSTEM_INCOME_REFUND_ID,
                    linkedTxId = txId,
                ),
            )
            listOf(txId)
        }
        return refs.single()
    }

    suspend fun discardPending(pendingId: Long): Unit = db.withTransaction {
        val pending = captureDao.getPendingById(pendingId)
            ?: throw IllegalArgumentException("待确认记录不存在")
        if (pending.status == PendingStatus.AUTO) {
            throw IllegalStateException("自动入账记录请使用撤销自动入账")
        }
        if (pending.status != PendingStatus.DISCARDED) {
            captureDao.updatePending(pending.copy(status = PendingStatus.DISCARDED))
        }
    }

    /**
     * 撤销自动入账（AUTO）：删除关联正式流水并标记 pending 为 DISCARDED，恢复账户余额。
     */
    suspend fun undoAutoCaptured(
        pendingId: Long,
        expectedEpoch: String,
        operationId: String,
        allowNegative: Boolean = true,
    ): String = undoPendingEntry(
        pendingId = pendingId,
        allowedStatuses = setOf(PendingStatus.AUTO),
        commandName = "undoAutoCaptured",
        payloadPrefix = "undoAuto",
        expectedEpoch = expectedEpoch,
        operationId = operationId,
        allowNegative = allowNegative,
    )

    /**
     * 统一原子撤销已入账条目（支持 AUTO 与悬浮卡确认的 CONFIRMED）：
     * 删除关联正式流水并清空 linkedTxId；可选择退回待确认队列（PENDING）或标记为已丢弃（DISCARDED）。
     */
    suspend fun undoConfirmedPending(
        pendingId: Long,
        expectedEpoch: String,
        operationId: String,
        allowNegative: Boolean = true,
        returnToPending: Boolean = false,
    ): String = undoPendingEntry(
        pendingId = pendingId,
        allowedStatuses = setOf(PendingStatus.AUTO, PendingStatus.CONFIRMED),
        commandName = "undoConfirmedPending",
        payloadPrefix = "undoConfirmed",
        expectedEpoch = expectedEpoch,
        operationId = operationId,
        allowNegative = allowNegative,
        targetStatus = if (returnToPending) PendingStatus.PENDING else PendingStatus.DISCARDED,
    )

    private suspend fun undoPendingEntry(
        pendingId: Long,
        allowedStatuses: Set<PendingStatus>,
        commandName: String,
        payloadPrefix: String,
        expectedEpoch: String,
        operationId: String,
        allowNegative: Boolean,
        targetStatus: PendingStatus = PendingStatus.DISCARDED,
    ): String {
        val payloadKey = "$payloadPrefix:$pendingId:$allowNegative:${targetStatus.name}"
        val refs = ledgerRepository.executeCommand(operationId, expectedEpoch, commandName, payloadKey) {
            val pending = captureDao.getPendingById(pendingId)
                ?: throw IllegalArgumentException("记录不存在")
            if (pending.status !in allowedStatuses) {
                throw IllegalStateException("当前状态(${pending.status})不支持撤销")
            }
            val txId = pending.linkedTxId ?: throw IllegalStateException("缺少关联正式流水ID")
            val oldTx = ledgerDao.getTransactionById(txId)

            if (oldTx != null) {
                val acc = ledgerDao.getAccountById(oldTx.accountId)
                if (acc?.archivedAt != null) throw IllegalStateException("账户已归档，无法撤销")

                val beforeBalance = ledgerDao.computeAccountBalance(oldTx.accountId) ?: 0L
                val settings = settingsDao.getSettings() ?: throw IllegalStateException("账本未初始化")
                val todayIso = LedgerDate.todayIso(settings.timeZone, clock)
                val now = clock.millis()

                PlanningTransactionHelper.undoSettlementInTx(
                    ledgerDao = ledgerDao,
                    planningDao = planningDao,
                    tx = oldTx,
                    operationId = operationId,
                    todayIso = todayIso,
                    now = now,
                )
                ledgerDao.deleteTransactionById(oldTx.id)

                if (!allowNegative) {
                    val afterBalance = ledgerDao.computeAccountBalance(oldTx.accountId) ?: 0L
                    if (afterBalance < 0L && afterBalance < beforeBalance) {
                        throw IllegalStateException("撤销后将导致账户负余额")
                    }
                }
            }

            captureDao.updatePending(
                pending.copy(
                    status = targetStatus,
                    linkedTxId = null,
                ),
            )
            listOf(txId)
        }
        return refs.single()
    }

    /** 查找近 60 天内可用于配对退款的原支出候选 */
    suspend fun findRefundCandidates(pendingId: Long, limit: Int = 20): List<TransactionEntity> = db.withTransaction {
        val pending = captureDao.getPendingById(pendingId) ?: return@withTransaction emptyList()
        val settings = settingsDao.getSettings() ?: LedgerSettingsEntity()
        val refundDate = dateIsoInSettings(pending.occurredAt, settings)
        val minDate = LedgerDate.addDays(refundDate, -60L)
        val raw = ledgerDao.getRecentExpensesForRefundMatch(
            minDate = minDate,
            maxDate = refundDate,
            minAmountMinor = pending.amountMinor,
        )
        val normRefundMerchant = MerchantNormalizer.normalize(pending.counterparty)
        raw.filter { it.refundMark != RefundMark.REFUNDED_EXPENSE }
            .sortedWith(
                compareBy<TransactionEntity> {
                    if (it.amountMinor == pending.amountMinor) 0 else 1
                }.thenBy {
                    val normOrig = MerchantNormalizer.normalize(it.counterparty)
                    if (normRefundMerchant.isNotEmpty() && normOrig.isNotEmpty() &&
                        (normOrig.contains(normRefundMerchant) || normRefundMerchant.contains(normOrig))
                    ) 0 else 1
                }.thenByDescending { it.occurredAt },
            )
            .take(limit)
    }

    suspend fun deleteMerchantRule(ruleId: Long) = db.withTransaction {
        captureDao.deleteMerchantRuleById(ruleId)
    }

    suspend fun clearCapturedEvents() = db.withTransaction {
        captureDao.deleteAllCapturedEvents()
    }

    suspend fun clearCaptureTraces() = db.withTransaction {
        captureDao.deleteAllCaptureTraces()
    }

    private suspend fun learnMerchantRuleInTx(
        counterparty: String,
        txType: TransactionType,
        categoryId: String,
        accountId: String?,
        now: Long,
    ) {
        Companion.learnMerchantRuleInTx(
            captureDao = captureDao,
            counterparty = counterparty,
            txType = txType,
            categoryId = categoryId,
            accountId = accountId,
            now = now,
        )
    }

    private suspend fun recordRawEventInTx(
        rawEvent: RawEventDraft,
        matchedRule: String,
        queued: Boolean,
        now: Long,
    ) {
        captureDao.insertCapturedEvent(
            CapturedEventEntity(
                channel = rawEvent.channel,
                packageName = rawEvent.packageName,
                title = rawEvent.title.take(200),
                text = rawEvent.text.take(1000),
                extraText = rawEvent.extraText.take(1000),
                eventTime = rawEvent.eventTime,
                receivedAt = now,
                matchedRule = matchedRule,
                queued = queued,
            ),
        )
        captureDao.deleteCapturedEventsOlderThan(now - RAW_EVENT_RETENTION_MILLIS)
        if (captureDao.countCapturedEvents() > MAX_RAW_EVENTS) {
            captureDao.trimCapturedEventsToLimit(MAX_RAW_EVENTS)
        }
    }

    private suspend fun recordTraceInTx(
        channel: CaptureChannel,
        packageName: String,
        matchedRule: String,
        dedupKey: String,
        outcome: TraceOutcome,
        amountMinor: Long,
        counterparty: String,
        summary: String,
        now: Long,
    ) {
        captureDao.insertCaptureTrace(
            CaptureTraceEntity(
                channel = channel,
                packageName = packageName,
                matchedRule = matchedRule,
                dedupKey = dedupKey,
                outcome = outcome,
                amountMinor = amountMinor,
                counterparty = counterparty.take(120),
                snapshotSummary = summary.take(300),
                createdAt = now,
            ),
        )
        if (captureDao.countCaptureTraces() > MAX_CAPTURE_TRACES) {
            captureDao.trimCaptureTracesToLimit(MAX_CAPTURE_TRACES)
        }
    }

    private suspend fun computeBrakeAdviceSafe(
        parsed: ParsedCapture,
        alreadyPosted: Boolean,
    ): CaptureBrakeAdvice? = runCatching {
        db.withTransaction {
            val settings = settingsDao.getSettings() ?: return@withTransaction null
            val todayIso = LedgerDate.todayIso(settings.timeZone, clock)
            val accounts = ledgerDao.getAllAccounts().map { a ->
                AccountSnapshot(a.id, a.name, a.type, a.openingDate, a.openingBalanceMinor, a.archivedAt)
            }
            val categories = ledgerDao.getAllCategories().map { c ->
                CategorySnapshot(c.id, c.name, c.kind, c.archivedAt)
            }
            val sources = ledgerDao.getAllIncomeSources().map { s ->
                IncomeSourceSnapshot(s.id, s.name, s.archivedAt)
            }
            val transactions = ledgerDao.getAllTransactions().map { t ->
                TransactionSnapshot(
                    id = t.id,
                    type = t.type,
                    date = t.date,
                    amountMinor = t.amountMinor,
                    accountId = t.accountId,
                    toAccountId = t.toAccountId,
                    categoryId = t.categoryId,
                    sourceId = t.sourceId,
                    direction = t.direction,
                    refundMark = t.refundMark,
                    refundOfTxId = t.refundOfTxId,
                    budgetExcluded = t.budgetExcluded,
                    aaShares = t.aaShares,
                    occurrenceId = t.occurrenceId,
                    goalId = t.goalId,
                )
            }
            val plans = planningDao.getAllPlans().map { with(PlanningTransactionHelper) { it.toSnapshot() } }
            val occurrences = planningDao.getAllOccurrences().map { with(PlanningTransactionHelper) { it.toSnapshot() } }
            val budgets = planningDao.getAllBudgets().map { b ->
                BudgetSnapshot(
                    id = b.id,
                    period = b.period,
                    scope = b.scope,
                    categoryId = b.categoryId,
                    amountMinor = b.amountMinor,
                    ratioBps = b.ratioBps,
                    effectiveFrom = b.effectiveFrom,
                    effectiveTo = b.effectiveTo,
                )
            }
            val goals = planningDao.getAllGoals().map { g ->
                GoalSnapshot(g.id, g.name, g.targetAmountMinor, g.deadline, g.status)
            }
            val reservations = planningDao.getAllReservations().map { r ->
                ReservationSnapshot(r.id, r.name, r.targetType, r.targetId, r.archivedAt)
            }
            val entries = planningDao.getAllReservationEntries().map { e ->
                ReservationEntrySnapshot(
                    id = e.id,
                    operationId = e.operationId,
                    reservationId = e.reservationId,
                    date = e.date,
                    deltaMinor = e.deltaMinor,
                    reason = e.reason,
                    transactionId = e.transactionId,
                )
            }
            val snapshot = LedgerPlanningSnapshot(
                timeZone = settings.timeZone,
                accountingCycleStartDay = settings.accountingCycleStartDay,
                accounts = accounts,
                categories = categories,
                sources = sources,
                transactions = transactions,
                plans = plans,
                occurrences = occurrences,
                budgets = budgets,
                goals = goals,
                reservations = reservations,
                reservationEntries = entries,
            )
            CaptureBrakeAdvisor.evaluate(
                parsed = parsed,
                alreadyPosted = alreadyPosted,
                snapshot = snapshot,
                budgetMode = settings.budgetMode,
                monthlyBudgetMinor = settings.monthlyBudgetMinor,
                dailyBudgetMinor = settings.dailyBudgetMinor,
                todayIso = todayIso,
            )
        }
    }.getOrNull()

    private suspend fun computeTodayRemainingMinorSafe(): Long? = runCatching {
        db.withTransaction {
            val settings = settingsDao.getSettings() ?: return@withTransaction null
            val today = LedgerDate.today(settings.timeZone, clock)
            val todayIso = LedgerDate.format(today)
            val period = AccountingPeriod.forDate(today, settings.accountingCycleStartDay)
            val txs = ledgerDao.getTransactionsInRange(period.startIso, period.endIso).map { t ->
                TransactionSnapshot(
                    id = t.id,
                    type = t.type,
                    date = t.date,
                    amountMinor = t.amountMinor,
                    accountId = t.accountId,
                    toAccountId = t.toAccountId,
                    categoryId = t.categoryId,
                    sourceId = t.sourceId,
                    direction = t.direction,
                    refundMark = t.refundMark,
                    refundOfTxId = t.refundOfTxId,
                    budgetExcluded = t.budgetExcluded,
                    aaShares = t.aaShares,
                    occurrenceId = t.occurrenceId,
                    goalId = t.goalId,
                )
            }
            val periodSummary = BudgetShare.summarizeExpenses(txs)
            val todaySummary = BudgetShare.summarizeExpenses(txs.filter { it.date == todayIso })
            BudgetPaceEngine.compute(
                mode = settings.budgetMode,
                monthlyBudgetMinor = settings.monthlyBudgetMinor,
                dailyBudgetMinor = settings.dailyBudgetMinor,
                periodSpentMinor = periodSummary.budgetExpenseMinor,
                todaySpentMinor = todaySummary.budgetExpenseMinor,
                today = today,
                period = period,
            )?.todayRemainingMinor
        }
    }.getOrNull()

    private fun resolveDefaultAccountId(
        preferredAccountId: String?,
        activeAccounts: List<AccountEntity>,
    ): String? {
        if (preferredAccountId != null && activeAccounts.any { it.id == preferredAccountId }) {
            return preferredAccountId
        }
        return activeAccounts.firstOrNull()?.id
    }

    private fun canAutoWriteToAccount(
        accountId: String?,
        occurredAt: Long,
        settings: LedgerSettingsEntity,
        activeAccounts: List<AccountEntity>,
    ): Boolean {
        val acc = activeAccounts.firstOrNull { it.id == accountId } ?: return false
        val txDate = dateIsoInSettings(occurredAt, settings)
        val todayIso = LedgerDate.todayIso(settings.timeZone, clock)
        return txDate in acc.openingDate..todayIso
    }

    private fun dateIsoInSettings(occurredAt: Long, settings: LedgerSettingsEntity): String {
        val zone = LedgerDate.requireSupportedTimeZone(settings.timeZone)
        val localDate = Instant.ofEpochMilli(occurredAt).atZone(zone).toLocalDate()
        return LedgerDate.format(localDate)
    }

    private fun resolveSafeCategoryId(
        type: TransactionType,
        candidateCategoryId: String?,
        activeCategories: List<CategoryEntity>,
        isRefund: Boolean,
    ): String {
        if (isRefund && type == TransactionType.INCOME) return LedgerRepository.SYSTEM_INCOME_REFUND_ID
        val expectedKind = if (type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        val matched = activeCategories.firstOrNull { it.id == candidateCategoryId && it.kind == expectedKind }
        if (matched != null) return matched.id
        return if (type == TransactionType.INCOME) {
            LedgerRepository.SYSTEM_INCOME_OTHER_ID
        } else {
            LedgerRepository.SYSTEM_EXPENSE_OTHER_ID
        }
    }

    private suspend fun validateMergedCategoryId(
        txType: TransactionType,
        candidateCategoryId: String?,
        fallbackCategoryId: String?,
    ): String? {
        if (candidateCategoryId == null || candidateCategoryId == fallbackCategoryId) return fallbackCategoryId
        val cat = ledgerDao.getCategoryById(candidateCategoryId) ?: return fallbackCategoryId
        val expectedKind = if (txType == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        return if (cat.archivedAt == null && cat.kind == expectedKind) cat.id else fallbackCategoryId
    }

    private suspend fun validateMergedAccountId(
        txDate: String,
        candidateAccountId: String?,
        fallbackAccountId: String,
    ): String {
        if (candidateAccountId == null || candidateAccountId == fallbackAccountId) return fallbackAccountId
        val acc = ledgerDao.getAccountById(candidateAccountId) ?: return fallbackAccountId
        return if (acc.archivedAt == null && txDate >= acc.openingDate) acc.id else fallbackAccountId
    }

    private fun channelToTxSource(channel: CaptureChannel): TxSource = when (channel) {
        CaptureChannel.NOTIFICATION -> TxSource.CAPTURE_NOTIFICATION
        CaptureChannel.A11Y -> TxSource.CAPTURE_A11Y
        CaptureChannel.SMS -> TxSource.CAPTURE_SMS
    }

    private fun PendingTransactionEntity.toFusionCandidate(): PendingFusionCandidate = PendingFusionCandidate(
        id = id,
        status = status,
        type = type,
        amountMinor = amountMinor,
        occurredAt = occurredAt,
        capturedAt = capturedAt,
        counterparty = counterparty,
        note = note,
        paymentInstrument = paymentInstrument,
        sourceChannel = sourceChannel,
        sourcePackage = sourcePackage,
        matchedRule = matchedRule,
        dedupKey = dedupKey,
        flowId = flowId,
        notificationKey = notificationKey,
        bankEventKey = bankEventKey,
        suggestedCategoryId = suggestedCategoryId,
        suggestedAccountId = suggestedAccountId,
        linkedTxId = linkedTxId,
        isRefund = isRefund,
        userEditedFieldsMask = userEditedFieldsMask,
    )

    private data class RawEventDraft(
        val channel: CaptureChannel,
        val packageName: String,
        val title: String,
        val text: String,
        val extraText: String,
        val eventTime: Long,
    )

    private data class IngestPrep(
        val settings: LedgerSettingsEntity?,
        val epoch: String?,
        val activeAccounts: List<AccountEntity>,
        val activeCategories: List<CategoryEntity>,
        val decision: FusionDecision,
        val existingEntitiesById: Map<Long, PendingTransactionEntity>,
    )
}

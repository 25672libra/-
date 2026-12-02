package app.yuliang.android.data.backup

import androidx.room.withTransaction
import app.yuliang.android.data.db.YuliangDatabase
import app.yuliang.android.data.db.entity.AccountEntity
import app.yuliang.android.data.db.entity.BudgetEntity
import app.yuliang.android.data.db.entity.CategoryEntity
import app.yuliang.android.data.db.entity.CommandReceiptEntity
import app.yuliang.android.data.db.entity.GoalEntity
import app.yuliang.android.data.db.entity.IncomeSourceEntity
import app.yuliang.android.data.db.entity.LedgerSettingsEntity
import app.yuliang.android.data.db.entity.LocalMetaEntity
import app.yuliang.android.data.db.entity.MerchantRuleEntity
import app.yuliang.android.data.db.entity.OccurrenceEntity
import app.yuliang.android.data.db.entity.PlanEntity
import app.yuliang.android.data.db.entity.ReservationEntity
import app.yuliang.android.data.db.entity.ReservationEntryEntity
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.android.data.repository.LedgerRepository
import app.yuliang.core.migration.AccountBackupV3
import app.yuliang.core.migration.BackupCodecAndMigrator
import app.yuliang.core.migration.BackupPreviewSummary
import app.yuliang.core.migration.BudgetBackupV3
import app.yuliang.core.migration.CategoryBackupV3
import app.yuliang.core.migration.GoalBackupV3
import app.yuliang.core.migration.IncomeSourceBackupV3
import app.yuliang.core.migration.MerchantRuleBackupV3
import app.yuliang.core.migration.NativeBackupV3
import app.yuliang.core.migration.NativeRecordsV3
import app.yuliang.core.migration.OccurrenceBackupV3
import app.yuliang.core.migration.ParsedBackupResult
import app.yuliang.core.migration.PlanBackupV3
import app.yuliang.core.migration.ReceiptBackupV3
import app.yuliang.core.migration.ReservationBackupV3
import app.yuliang.core.migration.ReservationEntryBackupV3
import app.yuliang.core.migration.SettingsBackupV3
import app.yuliang.core.migration.TransactionBackupV3
import app.yuliang.core.model.CategoryKind
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.time.Clock
import java.time.Instant
import java.util.UUID

data class BackupPreview(
    val parsed: ParsedBackupResult,
    val expectedEpoch: String,
    val expectedChangeVersion: Long,
) {
    val summary: BackupPreviewSummary get() = parsed.summary
}

data class ExportOutcome(
    val bytesWritten: Int,
    val timestampUpdated: Boolean,
)

/**
 * 原生 SAF 流式备份、恢复与旧版余量 v1/v2 JSON 无损迁移仓库。
 */
class BackupRepository(
    private val db: YuliangDatabase,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val settingsDao = db.settingsDao()
    private val ledgerDao = db.ledgerDao()
    private val planningDao = db.planningDao()
    private val captureDao = db.captureDao()

    private val streamJson = Json { encodeDefaults = true }

    companion object {
        const val MAX_IMPORT_BYTES = 64 * 1024 * 1024
    }

    suspend fun buildBackupSnapshot(): NativeBackupV3 = db.withTransaction {
        val settings = settingsDao.getSettings()
            ?: LedgerSettingsEntity(updatedAt = clock.millis())
        val nowIso = Instant.ofEpochMilli(clock.millis()).toString()
        val backup = NativeBackupV3(
            appId = "yuliang",
            formatVersion = BackupCodecAndMigrator.NATIVE_V3_FORMAT_VERSION,
            schemaVersion = 1,
            currency = settings.currency,
            timeZone = settings.timeZone,
            exportedAt = nowIso,
            records = NativeRecordsV3(
                settings = SettingsBackupV3(
                    id = settings.id,
                    currency = settings.currency,
                    timeZone = settings.timeZone,
                    accountingCycleStartDay = settings.accountingCycleStartDay,
                    budgetMode = settings.budgetMode,
                    monthlyBudgetMinor = settings.monthlyBudgetMinor,
                    dailyBudgetMinor = settings.dailyBudgetMinor,
                    defaultForecastDays = settings.defaultForecastDays,
                    lastExportedAt = settings.lastExportedAt,
                    updatedAt = settings.updatedAt,
                ),
                accounts = ledgerDao.getAllAccounts().map { a ->
                    AccountBackupV3(
                        id = a.id, name = a.name, type = a.type, openingDate = a.openingDate,
                        openingBalanceMinor = a.openingBalanceMinor, cardLast4 = a.cardLast4,
                        institutionName = a.institutionName, sortOrder = a.sortOrder,
                        archivedAt = a.archivedAt, revision = a.revision,
                        createdAt = a.createdAt, updatedAt = a.updatedAt,
                    )
                },
                categories = ledgerDao.getAllCategories().map { c ->
                    CategoryBackupV3(
                        id = c.id, name = c.name, kind = c.kind, iconKey = c.iconKey,
                        sortOrder = c.sortOrder, isSystem = c.isSystem, archivedAt = c.archivedAt,
                        revision = c.revision, createdAt = c.createdAt, updatedAt = c.updatedAt,
                    )
                },
                sources = ledgerDao.getAllIncomeSources().map { s ->
                    IncomeSourceBackupV3(
                        id = s.id, name = s.name, archivedAt = s.archivedAt,
                        revision = s.revision, createdAt = s.createdAt, updatedAt = s.updatedAt,
                    )
                },
                transactions = ledgerDao.getAllTransactions().map { t ->
                    TransactionBackupV3(
                        id = t.id, operationId = t.operationId, type = t.type, date = t.date,
                        occurredAt = t.occurredAt, amountMinor = t.amountMinor,
                        accountId = t.accountId, toAccountId = t.toAccountId,
                        categoryId = t.categoryId, sourceId = t.sourceId,
                        direction = t.direction, reason = t.reason, counterparty = t.counterparty,
                        note = t.note, occurrenceId = t.occurrenceId, goalId = t.goalId,
                        budgetExcluded = t.budgetExcluded, aaShares = t.aaShares,
                        refundMark = t.refundMark, refundOfTxId = t.refundOfTxId,
                        refundPending = t.refundPending, txSource = t.txSource,
                        externalId = t.externalId, paymentInstrument = t.paymentInstrument,
                        flowId = t.flowId, revision = t.revision,
                        createdAt = t.createdAt, updatedAt = t.updatedAt,
                    )
                },
                receipts = settingsDao.getAllReceipts().map { rec ->
                    ReceiptBackupV3(
                        operationId = rec.operationId, commandType = rec.commandType,
                        payloadKey = rec.payloadKey, resultRefsJson = rec.resultRefsJson,
                        committedAt = rec.committedAt,
                    )
                },
                plans = planningDao.getAllPlans().map { p ->
                    PlanBackupV3(
                        id = p.id, name = p.name, kind = p.kind, amountMinor = p.amountMinor,
                        categoryId = p.categoryId, sourceId = p.sourceId, accountId = p.accountId,
                        schedule = p.schedule, intervalMonths = p.intervalMonths,
                        anchorDate = p.anchorDate, endDate = p.endDate, active = p.active,
                        successorOfPlanId = p.successorOfPlanId, changesJson = p.changesJson,
                        retainedIdsJson = p.retainedIdsJson, revision = p.revision,
                        createdAt = p.createdAt, updatedAt = p.updatedAt,
                    )
                },
                occurrences = planningDao.getAllOccurrences().map { o ->
                    OccurrenceBackupV3(
                        id = o.id, planId = o.planId, sequence = o.sequence,
                        scheduledDate = o.scheduledDate, dueDate = o.dueDate,
                        expectedAmountMinor = o.expectedAmountMinor, kind = o.kind,
                        nameSnapshot = o.nameSnapshot, categoryId = o.categoryId,
                        sourceId = o.sourceId, accountId = o.accountId,
                        disposition = o.disposition, overrideFieldsJson = o.overrideFieldsJson,
                        revision = o.revision, createdAt = o.createdAt, updatedAt = o.updatedAt,
                    )
                },
                budgets = planningDao.getAllBudgets().map { b ->
                    BudgetBackupV3(
                        id = b.id, period = b.period, scope = b.scope, categoryId = b.categoryId,
                        amountMinor = b.amountMinor, ratioBps = b.ratioBps,
                        effectiveFrom = b.effectiveFrom, effectiveTo = b.effectiveTo,
                        revision = b.revision, createdAt = b.createdAt, updatedAt = b.updatedAt,
                    )
                },
                goals = planningDao.getAllGoals().map { g ->
                    GoalBackupV3(
                        id = g.id, name = g.name, targetAmountMinor = g.targetAmountMinor,
                        deadline = g.deadline, status = g.status, revision = g.revision,
                        createdAt = g.createdAt, updatedAt = g.updatedAt,
                    )
                },
                reservations = planningDao.getAllReservations().map { res ->
                    ReservationBackupV3(
                        id = res.id, name = res.name, targetType = res.targetType,
                        targetId = res.targetId, archivedAt = res.archivedAt,
                        revision = res.revision, createdAt = res.createdAt, updatedAt = res.updatedAt,
                    )
                },
                reservationEntries = planningDao.getAllReservationEntries().map { e ->
                    ReservationEntryBackupV3(
                        id = e.id, operationId = e.operationId, reservationId = e.reservationId,
                        date = e.date, deltaMinor = e.deltaMinor, reason = e.reason,
                        transactionId = e.transactionId, revision = e.revision,
                        createdAt = e.createdAt, updatedAt = e.updatedAt,
                    )
                },
                merchantRules = captureDao.getAllMerchantRules().map { m ->
                    MerchantRuleBackupV3(
                        matchKey = m.matchKey, txType = m.txType, categoryId = m.categoryId,
                        accountId = m.accountId, hits = m.hits, updatedAt = m.updatedAt,
                    )
                },
            ),
        )
        BackupCodecAndMigrator.validateBackup(backup, requireLegacyReceipts = false, clock = clock)
        backup
    }

    @OptIn(ExperimentalSerializationApi::class)
    suspend fun exportToStream(outputStream: OutputStream): ExportOutcome {
        val snapshot = buildBackupSnapshot()
        val counter = CountingOutputStream(outputStream)
        streamJson.encodeToStream(snapshot, counter)
        counter.flush()

        val timestampUpdated = runCatching {
            db.withTransaction {
                val now = clock.millis()
                val current = settingsDao.getSettings() ?: LedgerSettingsEntity(updatedAt = now)
                settingsDao.upsertSettings(current.copy(lastExportedAt = now, updatedAt = now))
            }
        }.isSuccess
        return ExportOutcome(bytesWritten = counter.count, timestampUpdated = timestampUpdated)
    }

    suspend fun exportToJsonString(): String {
        val baos = ByteArrayOutputStream()
        exportToStream(baos)
        return baos.toString(Charsets.UTF_8.name())
    }

    suspend fun previewFromStream(inputStream: InputStream): BackupPreview {
        val bytes = readBoundedBytes(inputStream, MAX_IMPORT_BYTES)
        return previewFromString(bytes.toString(Charsets.UTF_8))
    }

    suspend fun previewFromString(jsonText: String): BackupPreview {
        val parsed = BackupCodecAndMigrator.parseAndValidate(jsonText, clock)
        val meta = db.withTransaction {
            settingsDao.getLocalMeta() ?: LocalMetaEntity(
                epoch = UUID.randomUUID().toString(),
                changeVersion = 0L,
            ).also { settingsDao.upsertLocalMeta(it) }
        }
        return BackupPreview(
            parsed = parsed,
            expectedEpoch = meta.epoch,
            expectedChangeVersion = meta.changeVersion,
        )
    }

    suspend fun restoreFromPreview(preview: BackupPreview) {
        val backup = preview.parsed.backup
        val r = backup.records
        val now = clock.millis()

        db.withTransaction {
            val meta = settingsDao.getLocalMeta() ?: throw IllegalStateException("账本未初始化")
            if (meta.epoch != preview.expectedEpoch || meta.changeVersion != preview.expectedChangeVersion) {
                throw IllegalStateException("预览后账本已变化，请重新预览备份")
            }

            // 1. 按外键逆序清空 12 张业务表 + merchant_rules
            planningDao.deleteAllReservationEntries()
            planningDao.deleteAllReservations()
            ledgerDao.deleteAllTransactions()
            planningDao.deleteAllOccurrences()
            planningDao.deleteAllPlans()
            planningDao.deleteAllBudgets()
            planningDao.deleteAllGoals()
            ledgerDao.deleteAllIncomeSources()
            ledgerDao.deleteAllCategories()
            ledgerDao.deleteAllAccounts()
            settingsDao.deleteAllReceipts()
            captureDao.deleteAllMerchantRules()

            // 2. 按外键正序批量写入
            settingsDao.upsertSettings(
                LedgerSettingsEntity(
                    id = r.settings.id,
                    currency = r.settings.currency,
                    timeZone = r.settings.timeZone,
                    accountingCycleStartDay = r.settings.accountingCycleStartDay,
                    budgetMode = r.settings.budgetMode,
                    monthlyBudgetMinor = r.settings.monthlyBudgetMinor,
                    dailyBudgetMinor = r.settings.dailyBudgetMinor,
                    defaultForecastDays = r.settings.defaultForecastDays,
                    lastExportedAt = r.settings.lastExportedAt,
                    updatedAt = r.settings.updatedAt,
                ),
            )

            ledgerDao.insertAccounts(
                r.accounts.map { a ->
                    AccountEntity(
                        id = a.id, name = a.name, type = a.type, openingDate = a.openingDate,
                        openingBalanceMinor = a.openingBalanceMinor, cardLast4 = a.cardLast4,
                        institutionName = a.institutionName, sortOrder = a.sortOrder,
                        archivedAt = a.archivedAt, revision = a.revision,
                        createdAt = a.createdAt, updatedAt = a.updatedAt,
                    )
                },
            )

            val categoryEntities = r.categories.map { c ->
                CategoryEntity(
                    id = c.id, name = c.name, kind = c.kind, iconKey = c.iconKey,
                    sortOrder = c.sortOrder, isSystem = c.isSystem, archivedAt = c.archivedAt,
                    revision = c.revision, createdAt = c.createdAt, updatedAt = c.updatedAt,
                )
            }.toMutableList()
            val catIds = categoryEntities.mapTo(HashSet()) { it.id }
            if (LedgerRepository.SYSTEM_EXPENSE_OTHER_ID !in catIds) {
                categoryEntities.add(
                    CategoryEntity(
                        id = LedgerRepository.SYSTEM_EXPENSE_OTHER_ID, name = "其他",
                        kind = CategoryKind.EXPENSE, sortOrder = 999, isSystem = true,
                        createdAt = now, updatedAt = now,
                    ),
                )
            }
            if (LedgerRepository.SYSTEM_INCOME_OTHER_ID !in catIds) {
                categoryEntities.add(
                    CategoryEntity(
                        id = LedgerRepository.SYSTEM_INCOME_OTHER_ID, name = "其他",
                        kind = CategoryKind.INCOME, sortOrder = 998, isSystem = true,
                        createdAt = now, updatedAt = now,
                    ),
                )
            }
            if (LedgerRepository.SYSTEM_INCOME_REFUND_ID !in catIds) {
                categoryEntities.add(
                    CategoryEntity(
                        id = LedgerRepository.SYSTEM_INCOME_REFUND_ID, name = "退款",
                        kind = CategoryKind.INCOME, sortOrder = 999, isSystem = true,
                        createdAt = now, updatedAt = now,
                    ),
                )
            }
            if (LedgerRepository.SYSTEM_EXPENSE_FX_LOSS_ID !in catIds) {
                categoryEntities.add(
                    CategoryEntity(
                        id = LedgerRepository.SYSTEM_EXPENSE_FX_LOSS_ID, name = "汇兑损耗",
                        kind = CategoryKind.EXPENSE, iconKey = "fx", sortOrder = 998, isSystem = true,
                        createdAt = now, updatedAt = now,
                    ),
                )
            }
            if (LedgerRepository.SYSTEM_INCOME_FX_GAIN_ID !in catIds) {
                categoryEntities.add(
                    CategoryEntity(
                        id = LedgerRepository.SYSTEM_INCOME_FX_GAIN_ID, name = "汇兑收益",
                        kind = CategoryKind.INCOME, iconKey = "fx", sortOrder = 997, isSystem = true,
                        createdAt = now, updatedAt = now,
                    ),
                )
            }
            ledgerDao.insertCategories(categoryEntities)

            ledgerDao.insertIncomeSources(
                r.sources.map { s ->
                    IncomeSourceEntity(
                        id = s.id, name = s.name, archivedAt = s.archivedAt,
                        revision = s.revision, createdAt = s.createdAt, updatedAt = s.updatedAt,
                    )
                },
            )

            planningDao.insertGoals(
                r.goals.map { g ->
                    GoalEntity(
                        id = g.id, name = g.name, targetAmountMinor = g.targetAmountMinor,
                        deadline = g.deadline, status = g.status, revision = g.revision,
                        createdAt = g.createdAt, updatedAt = g.updatedAt,
                    )
                },
            )

            insertPlansTopologically(r.plans)

            planningDao.insertOccurrences(
                r.occurrences.map { o ->
                    OccurrenceEntity(
                        id = o.id, planId = o.planId, sequence = o.sequence,
                        scheduledDate = o.scheduledDate, dueDate = o.dueDate,
                        expectedAmountMinor = o.expectedAmountMinor, kind = o.kind,
                        nameSnapshot = o.nameSnapshot, categoryId = o.categoryId,
                        sourceId = o.sourceId, accountId = o.accountId,
                        disposition = o.disposition, overrideFieldsJson = o.overrideFieldsJson,
                        revision = o.revision, createdAt = o.createdAt, updatedAt = o.updatedAt,
                    )
                },
            )

            planningDao.insertBudgets(
                r.budgets.map { b ->
                    BudgetEntity(
                        id = b.id, period = b.period, scope = b.scope, categoryId = b.categoryId,
                        amountMinor = b.amountMinor, ratioBps = b.ratioBps,
                        effectiveFrom = b.effectiveFrom, effectiveTo = b.effectiveTo,
                        revision = b.revision, createdAt = b.createdAt, updatedAt = b.updatedAt,
                    )
                },
            )

            // 先插入无自引用退款原交易，再插入带 refundOfTxId 的流水
            val (baseTxs, refundLinkedTxs) = r.transactions.partition { it.refundOfTxId == null }
            ledgerDao.insertTransactionsAbort(baseTxs.map(::toTransactionEntity))
            if (refundLinkedTxs.isNotEmpty()) {
                ledgerDao.insertTransactionsAbort(refundLinkedTxs.map(::toTransactionEntity))
            }

            planningDao.insertReservations(
                r.reservations.map { res ->
                    ReservationEntity(
                        id = res.id, name = res.name, targetType = res.targetType,
                        targetId = res.targetId, archivedAt = res.archivedAt,
                        revision = res.revision, createdAt = res.createdAt, updatedAt = res.updatedAt,
                    )
                },
            )

            planningDao.insertReservationEntries(
                r.reservationEntries.map { e ->
                    ReservationEntryEntity(
                        id = e.id, operationId = e.operationId, reservationId = e.reservationId,
                        date = e.date, deltaMinor = e.deltaMinor, reason = e.reason,
                        transactionId = e.transactionId, revision = e.revision,
                        createdAt = e.createdAt, updatedAt = e.updatedAt,
                    )
                },
            )

            settingsDao.insertReceipts(
                r.receipts.map { rec ->
                    CommandReceiptEntity(
                        operationId = rec.operationId, commandType = rec.commandType,
                        payloadKey = rec.payloadKey, resultRefsJson = rec.resultRefsJson,
                        committedAt = rec.committedAt,
                    )
                },
            )

            if (r.merchantRules.isNotEmpty()) {
                captureDao.upsertMerchantRules(
                    r.merchantRules.map { m ->
                        MerchantRuleEntity(
                            matchKey = m.matchKey, txType = m.txType, categoryId = m.categoryId,
                            accountId = m.accountId, hits = m.hits, updatedAt = m.updatedAt,
                        )
                    },
                )
            }

            // 3. 刷新 epoch 与 changeVersion（隔离旧草稿）
            settingsDao.upsertLocalMeta(
                LocalMetaEntity(
                    epoch = UUID.randomUUID().toString(),
                    changeVersion = meta.changeVersion + 1L,
                    lastMigratedFromV2At = if (preview.summary.isLegacyUpgrade) now else meta.lastMigratedFromV2At,
                ),
            )
        }
    }

    private suspend fun insertPlansTopologically(plans: List<PlanBackupV3>) {
        if (plans.isEmpty()) return
        val remaining = plans.toMutableList()
        val insertedIds = HashSet<String>(plans.size)
        while (remaining.isNotEmpty()) {
            val batch = remaining.filter { p ->
                p.successorOfPlanId == null || p.successorOfPlanId in insertedIds
            }
            if (batch.isEmpty()) {
                throw IllegalArgumentException("计划后继引用存在循环或孤儿")
            }
            planningDao.insertPlans(
                batch.map { p ->
                    PlanEntity(
                        id = p.id, name = p.name, kind = p.kind, amountMinor = p.amountMinor,
                        categoryId = p.categoryId, sourceId = p.sourceId, accountId = p.accountId,
                        schedule = p.schedule, intervalMonths = p.intervalMonths,
                        anchorDate = p.anchorDate, endDate = p.endDate, active = p.active,
                        successorOfPlanId = p.successorOfPlanId, changesJson = p.changesJson,
                        retainedIdsJson = p.retainedIdsJson, revision = p.revision,
                        createdAt = p.createdAt, updatedAt = p.updatedAt,
                    )
                },
            )
            batch.forEach { insertedIds.add(it.id) }
            remaining.removeAll(batch.toSet())
        }
    }

    private fun toTransactionEntity(t: TransactionBackupV3): TransactionEntity = TransactionEntity(
        id = t.id, operationId = t.operationId, type = t.type, date = t.date,
        occurredAt = t.occurredAt, amountMinor = t.amountMinor,
        accountId = t.accountId, toAccountId = t.toAccountId,
        categoryId = t.categoryId, sourceId = t.sourceId,
        direction = t.direction, reason = t.reason, counterparty = t.counterparty,
        note = t.note, occurrenceId = t.occurrenceId, goalId = t.goalId,
        budgetExcluded = t.budgetExcluded, aaShares = t.aaShares,
        refundMark = t.refundMark, refundOfTxId = t.refundOfTxId,
        refundPending = t.refundPending, txSource = t.txSource,
        externalId = t.externalId, paymentInstrument = t.paymentInstrument,
        flowId = t.flowId, revision = t.revision,
        createdAt = t.createdAt, updatedAt = t.updatedAt,
    )

    private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw IllegalArgumentException("备份文件超过 ${maxBytes / (1024 * 1024)} MiB 上限")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
        var count: Int = 0
            private set

        override fun write(b: Int) {
            delegate.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            count += len
        }

        override fun flush() = delegate.flush()
    }
}

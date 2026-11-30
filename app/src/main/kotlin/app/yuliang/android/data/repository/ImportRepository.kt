package app.yuliang.android.data.repository

import androidx.room.withTransaction
import app.yuliang.android.data.db.YuliangDatabase
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.capture.MerchantNormalizer
import app.yuliang.core.importer.AccountMatchCandidate
import app.yuliang.core.importer.AccountMatchConfidence
import app.yuliang.core.importer.BillImportParser
import app.yuliang.core.importer.BillPlatform
import app.yuliang.core.importer.ParsedBillRow
import app.yuliang.core.importer.PaymentAccountMatcher
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.TransactionType
import app.yuliang.core.model.TxSource
import java.time.Clock
import java.util.UUID
import kotlin.math.abs

data class ImportLinePreview(
    val row: ParsedBillRow,
    val targetAccountId: String,
    val targetAccountName: String,
    val matchConfidence: AccountMatchConfidence,
    val targetCategoryId: String,
    val targetCategoryName: String,
    val isDuplicate: Boolean,
    val isFutureDate: Boolean,
    val needsOpeningDateAdjust: Boolean,
    val blockedByLockedAccountOpeningDate: Boolean,
    val matchedCaptureTxId: String? = null,
) {
    val canImport: Boolean
        get() = !isDuplicate && !isFutureDate && !blockedByLockedAccountOpeningDate

    fun canImport(adjustEmptyAccountOpeningDate: Boolean): Boolean =
        canImport && (adjustEmptyAccountOpeningDate || !needsOpeningDateAdjust)
}

data class ImportPreview(
    val platform: BillPlatform,
    val defaultAccountId: String,
    val lines: List<ImportLinePreview>,
    val skippedNonCashCount: Int,
    val skippedStatusCount: Int,
    val invalidRowCount: Int,
    val refundRowCount: Int,
    val openingDateAdjustments: Map<String, String>,
) {
    val totalParsedCount: Int get() = lines.size
    val duplicateCount: Int get() = lines.count { it.isDuplicate }
    val crossSourceReconciledCount: Int get() = lines.count { it.matchedCaptureTxId != null }
    val importableCount: Int get() = lines.count { it.canImport }
    val blockedOpeningCount: Int get() = lines.count { it.blockedByLockedAccountOpeningDate }
    val futureDateCount: Int get() = lines.count { it.isFutureDate }

    fun effectiveImportableCount(adjustEmptyAccountOpeningDate: Boolean): Int =
        lines.count { it.canImport(adjustEmptyAccountOpeningDate) }

    fun effectiveBlockedOpeningCount(adjustEmptyAccountOpeningDate: Boolean): Int =
        lines.count {
            it.blockedByLockedAccountOpeningDate || (!adjustEmptyAccountOpeningDate && it.needsOpeningDateAdjust)
        }

    fun unadjustedOpeningCount(adjustEmptyAccountOpeningDate: Boolean): Int =
        if (adjustEmptyAccountOpeningDate) 0 else lines.count { it.canImport && it.needsOpeningDateAdjust }
}

data class ImportCommitResult(
    val insertedCount: Int,
    val ignoredDuplicateCount: Int,
    val adjustedAccountCount: Int,
    val reconciledCaptureCount: Int = 0,
)

/**
 * 微信 XLSX / 支付宝 CSV 账单预览与单事务防重导入仓库。
 */
class ImportRepository(
    private val db: YuliangDatabase,
    private val ledgerRepository: LedgerRepository,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val settingsDao = db.settingsDao()
    private val ledgerDao = db.ledgerDao()

    companion object {
        private const val CROSS_SOURCE_TIME_WINDOW_MILLIS = 10L * 60L * 1000L
        private val CAPTURE_SOURCES = setOf(
            TxSource.CAPTURE_NOTIFICATION,
            TxSource.CAPTURE_A11Y,
            TxSource.CAPTURE_SMS,
        )
    }

    suspend fun previewImport(
        bytes: ByteArray,
        defaultAccountId: String,
    ): ImportPreview {
        val snapshotData = db.withTransaction {
            val settings = settingsDao.getSettings()
                ?: throw IllegalStateException("账本尚未初始化")
            val accounts = ledgerDao.getAllAccounts().filter { it.archivedAt == null }
            val categories = ledgerDao.getAllCategories().filter { it.archivedAt == null }
            val defaultAcc = accounts.find { it.id == defaultAccountId }
                ?: throw IllegalArgumentException("请选择有效的默认导入账户")

            val doc = BillImportParser.parse(bytes, settings.timeZone)
            val todayIso = LedgerDate.todayIso(settings.timeZone, clock)

            // 批量查询数据库中已存在的 externalId
            val allExtIds = doc.rows.mapNotNull { it.externalId }.distinct()
            val existingExtIds = HashSet<String>()
            for (chunk in allExtIds.chunked(500)) {
                existingExtIds.addAll(ledgerDao.findExistingExternalIds(chunk))
            }

            // 预查账户当前是否有流水（用于判断是否允许安全前移空账户 openingDate）
            val accountHasTx = HashMap<String, Boolean>(accounts.size)
            for (a in accounts) {
                accountHasTx[a.id] = ledgerDao.countTransactionsForAccount(a.id) > 0
            }

            val accountsById = accounts.associateBy { it.id }
            val matchCandidates = accounts.map { a ->
                AccountMatchCandidate(a.id, a.name, a.type, a.cardLast4, a.institutionName)
            }

            val seenExtInFile = HashSet<String>()
            val claimedCaptureTxIds = HashSet<String>()
            val adjustments = LinkedHashMap<String, String>()
            val lines = ArrayList<ImportLinePreview>(doc.rows.size)

            for (row in doc.rows) {
                val extId = row.externalId
                val directDup = extId != null && (extId in existingExtIds || !seenExtInFile.add(extId))
                val matchedCapture = if (!directDup) {
                    findCrossSourceCaptureMatch(row, claimedCaptureTxIds)
                } else {
                    null
                }
                if (matchedCapture != null) {
                    claimedCaptureTxIds.add(matchedCapture.id)
                }
                val isDup = directDup || matchedCapture != null

                val match = PaymentAccountMatcher.match(row.paymentInstrument, matchCandidates, defaultAcc.id)
                val targetAcc = accountsById.getValue(match.accountId)

                val expectedCatKind = if (row.type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                val targetCat = resolveCategory(row, expectedCatKind, categories)

                val isFuture = row.date > todayIso
                val beforeOpening = row.date < targetAcc.openingDate
                val hasLockedTx = accountHasTx[targetAcc.id] == true
                val canAdjustOpening = beforeOpening && !hasLockedTx && !isDup && !isFuture
                val blockedByLocked = beforeOpening && hasLockedTx

                if (canAdjustOpening) {
                    val prev = adjustments[targetAcc.id]
                    if (prev == null || row.date < prev) {
                        adjustments[targetAcc.id] = row.date
                    }
                }

                lines.add(
                    ImportLinePreview(
                        row = row,
                        targetAccountId = targetAcc.id,
                        targetAccountName = targetAcc.name,
                        matchConfidence = match.confidence,
                        targetCategoryId = targetCat.first,
                        targetCategoryName = targetCat.second,
                        isDuplicate = isDup,
                        isFutureDate = isFuture,
                        needsOpeningDateAdjust = canAdjustOpening,
                        blockedByLockedAccountOpeningDate = blockedByLocked,
                        matchedCaptureTxId = matchedCapture?.id,
                    ),
                )
            }

            ImportPreview(
                platform = doc.platform,
                defaultAccountId = defaultAcc.id,
                lines = lines,
                skippedNonCashCount = doc.skippedNonCashCount,
                skippedStatusCount = doc.skippedStatusCount,
                invalidRowCount = doc.invalidRowCount,
                refundRowCount = doc.refundRowCount,
                openingDateAdjustments = adjustments,
            )
        }
        return snapshotData
    }

    suspend fun commitImport(
        preview: ImportPreview,
        adjustEmptyAccountOpeningDate: Boolean,
        expectedEpoch: String,
        operationId: String,
    ): ImportCommitResult {
        val importable = preview.lines.filter { line ->
            line.canImport(adjustEmptyAccountOpeningDate)
        }
        val reconcilable = preview.lines.filter { line ->
            line.matchedCaptureTxId != null && line.row.externalId != null
        }
        val payloadKey = "imp:${preview.platform}:${preview.defaultAccountId}:$adjustEmptyAccountOpeningDate:${importable.size}:${importable.firstOrNull()?.row?.externalId}:rec:${reconcilable.size}:${reconcilable.firstOrNull()?.matchedCaptureTxId}"

        var inserted = 0
        var ignored = 0
        var adjustedAccounts = 0
        var reconciledCaptures = 0

        ledgerRepository.executeCommand(operationId, expectedEpoch, "importBill", payloadKey) {
            val now = clock.millis()
            if (adjustEmptyAccountOpeningDate && preview.openingDateAdjustments.isNotEmpty()) {
                for ((accountId, newOpeningDate) in preview.openingDateAdjustments) {
                    val acc = ledgerDao.getAccountById(accountId) ?: continue
                    if (acc.archivedAt != null) throw IllegalStateException("导入账户已归档: ${acc.name}")
                    if (newOpeningDate < acc.openingDate) {
                        if (ledgerDao.countTransactionsForAccount(accountId) > 0) {
                            throw IllegalStateException("账户 ${acc.name} 已有流水，开户日已锁定")
                        }
                        ledgerDao.upsertAccount(
                            acc.copy(
                                openingDate = newOpeningDate,
                                revision = acc.revision + 1,
                                updatedAt = now,
                            ),
                        )
                        adjustedAccounts++
                    }
                }
            }

            // 将官方微信/支付宝 external_id 回填绑定到已有 CAPTURE_* 流水，避免二次导入再次重复
            val touchedIds = ArrayList<String>(importable.size + reconcilable.size)
            for (line in reconcilable) {
                val captureTxId = line.matchedCaptureTxId ?: continue
                val officialExtId = line.row.externalId ?: continue
                val existingTx = ledgerDao.getTransactionById(captureTxId) ?: continue
                if (existingTx.txSource !in CAPTURE_SOURCES) continue
                val currentExt = existingTx.externalId
                if (currentExt != null && (currentExt.startsWith("WX:") || currentExt.startsWith("ALI:"))) {
                    continue
                }
                if (ledgerDao.findExistingExternalIds(listOf(officialExtId)).isNotEmpty()) {
                    continue
                }
                ledgerDao.upsertTransaction(
                    existingTx.copy(
                        externalId = officialExtId,
                        counterparty = existingTx.counterparty.ifBlank { line.row.counterparty.take(120) },
                        note = existingTx.note.ifBlank { line.row.note.take(1000) },
                        paymentInstrument = existingTx.paymentInstrument.ifBlank { line.row.paymentInstrument.take(120) },
                        revision = existingTx.revision + 1,
                        updatedAt = now,
                    ),
                )
                touchedIds.add(existingTx.id)
                reconciledCaptures++
            }

            val entities = importable.map { line ->
                val r = line.row
                val txId = UUID.randomUUID().toString()
                TransactionEntity(
                    id = txId,
                    operationId = UUID.randomUUID().toString(),
                    type = r.type,
                    date = r.date,
                    occurredAt = r.occurredAt,
                    amountMinor = r.amountMinor,
                    accountId = line.targetAccountId,
                    categoryId = line.targetCategoryId,
                    counterparty = r.counterparty.take(120),
                    note = r.note.take(1000),
                    refundMark = r.refundMark,
                    txSource = r.txSource,
                    externalId = r.externalId,
                    paymentInstrument = r.paymentInstrument.take(120),
                    createdAt = now,
                    updatedAt = now,
                )
            }

            for (chunk in entities.chunked(500)) {
                val rowIds = ledgerDao.insertTransactionsIgnore(chunk)
                rowIds.forEachIndexed { idx, rowId ->
                    if (rowId != -1L) {
                        inserted++
                        touchedIds.add(chunk[idx].id)
                    } else {
                        ignored++
                    }
                }
            }
            touchedIds
        }

        return ImportCommitResult(
            insertedCount = inserted,
            ignoredDuplicateCount = ignored,
            adjustedAccountCount = adjustedAccounts,
            reconciledCaptureCount = reconciledCaptures,
        )
    }

    private suspend fun findCrossSourceCaptureMatch(
        row: ParsedBillRow,
        claimedCaptureTxIds: Set<String>,
    ): TransactionEntity? {
        val minDate = LedgerDate.addDays(row.date, -1L)
        val maxDate = LedgerDate.addDays(row.date, 1L)
        val candidates = ledgerDao.findCrossSourceCandidates(
            type = row.type,
            amountMinor = row.amountMinor,
            minDate = minDate,
            maxDate = maxDate,
        )
        val rowNormMerchant = MerchantNormalizer.normalize(row.counterparty)
        return candidates
            .filter { tx ->
                if (tx.id in claimedCaptureTxIds) return@filter false
                if (tx.txSource !in CAPTURE_SOURCES) return@filter false
                val ext = tx.externalId
                if (ext != null && (ext.startsWith("WX:") || ext.startsWith("ALI:"))) return@filter false
                if (tx.refundMark == RefundMark.REFUND_INCOME && row.refundMark != RefundMark.REFUND_INCOME) {
                    return@filter false
                }
                val diffMillis = abs(tx.occurredAt - row.occurredAt)
                if (tx.date != row.date) {
                    diffMillis <= CROSS_SOURCE_TIME_WINDOW_MILLIS
                } else {
                    if (diffMillis <= CROSS_SOURCE_TIME_WINDOW_MILLIS) {
                        true
                    } else {
                        val txNormMerchant = MerchantNormalizer.normalize(tx.counterparty)
                        rowNormMerchant.isNotEmpty() && txNormMerchant.isNotEmpty() &&
                            (txNormMerchant.contains(rowNormMerchant) || rowNormMerchant.contains(txNormMerchant))
                    }
                }
            }
            .minByOrNull { abs(it.occurredAt - row.occurredAt) }
    }

    private fun resolveCategory(
        row: ParsedBillRow,
        expectedKind: CategoryKind,
        categories: List<app.yuliang.android.data.db.entity.CategoryEntity>,
    ): Pair<String, String> {
        if (row.refundMark == RefundMark.REFUND_INCOME && expectedKind == CategoryKind.INCOME) {
            return LedgerRepository.SYSTEM_INCOME_REFUND_ID to "退款"
        }
        val matched = categories.firstOrNull {
            it.kind == expectedKind && it.name == row.suggestedCategoryName
        }
        if (matched != null) return matched.id to matched.name

        val fallbackId = if (expectedKind == CategoryKind.INCOME) {
            LedgerRepository.SYSTEM_INCOME_OTHER_ID
        } else {
            LedgerRepository.SYSTEM_EXPENSE_OTHER_ID
        }
        return fallbackId to "其他"
    }
}

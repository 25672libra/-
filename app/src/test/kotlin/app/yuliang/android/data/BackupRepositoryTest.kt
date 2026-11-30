package app.yuliang.android.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.yuliang.android.data.backup.BackupRepository
import app.yuliang.android.data.db.YuliangDatabase
import app.yuliang.android.data.repository.LedgerRepository
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.TransactionType
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupRepositoryTest {

    private lateinit var db: YuliangDatabase
    private lateinit var ledgerRepo: LedgerRepository
    private lateinit var backupRepo: BackupRepository
    private lateinit var epoch: String

    private val fixedClock = Clock.fixed(Instant.parse("2026-11-24T04:00:00Z"), ZoneOffset.UTC)

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = YuliangDatabase.createInMemory(context)
        ledgerRepo = LedgerRepository(db, fixedClock)
        backupRepo = BackupRepository(db, fixedClock)
        epoch = ledgerRepo.ensureInitialized().epoch
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun legacyM2BackupMigratesLosslesslyAndRestoresIdempotently() = runTest {
        val preview = backupRepo.previewFromString(sampleLegacyM2())
        assertTrue(preview.summary.isLegacyUpgrade)
        assertEquals(2, preview.summary.sourceFormatVersion)

        // 第一次恢复
        backupRepo.restoreFromPreview(preview)
        val metaAfterFirst = db.settingsDao().getLocalMeta()!!
        assertNotEquals(epoch, metaAfterFirst.epoch)
        assertNotNull(metaAfterFirst.lastMigratedFromV2At)
        assertEquals(84_900L, db.ledgerDao().computeAccountBalance("acc-bank"))
        assertEquals(1, db.planningDao().getAllPlans().size)
        assertEquals(1, db.planningDao().getAllOccurrences().size)
        assertEquals(1, db.planningDao().getAllGoals().size)
        assertEquals(1, db.planningDao().getAllReservations().size)
        assertEquals(2, db.planningDao().getAllReservationEntries().size)

        // D04: 同一备份连续恢复两次，数据不翻倍
        val previewAgain = backupRepo.previewFromString(sampleLegacyM2())
        backupRepo.restoreFromPreview(previewAgain)
        assertEquals(84_900L, db.ledgerDao().computeAccountBalance("acc-bank"))
        assertEquals(1, db.ledgerDao().getAllTransactions().size)

        // R04: 恢复后使用旧 epoch 写入被拒绝
        var oldEpochFailed = false
        try {
            ledgerRepo.saveAccount(
                LedgerRepository.SaveAccountCommand("acc-new", "现金", AccountType.CASH, "2026-11-20", 0L),
                epoch,
                "op-stale-after-restore",
            )
        } catch (e: IllegalStateException) {
            oldEpochFailed = e.message?.contains("已恢复") == true
        }
        assertTrue(oldEpochFailed)
    }

    @Test
    fun d03_r05_nativeV3StreamExportAndRestoreAndStalePreviewCheck() = runTest {
        ledgerRepo.saveAccount(
            LedgerRepository.SaveAccountCommand("acc-1", "工资卡", AccountType.BANK, "2026-11-01", 50_000L),
            epoch,
            "op-acc",
        )
        ledgerRepo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-1",
                type = TransactionType.EXPENSE,
                date = "2026-11-10",
                amountMinor = 5_000L,
                accountId = "acc-1",
                categoryId = LedgerRepository.SYSTEM_EXPENSE_OTHER_ID,
                note = "测试导出",
            ),
            epoch,
            "op-tx",
        )

        // R05: 预览后若有新写入，确认恢复必须拒绝
        val baos = ByteArrayOutputStream()
        val exportOutcome = backupRepo.exportToStream(baos)
        assertTrue(exportOutcome.bytesWritten > 0)
        assertTrue(exportOutcome.timestampUpdated)

        val preview = backupRepo.previewFromStream(ByteArrayInputStream(baos.toByteArray()))
        ledgerRepo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-2",
                type = TransactionType.EXPENSE,
                date = "2026-11-11",
                amountMinor = 1_000L,
                accountId = "acc-1",
                categoryId = LedgerRepository.SYSTEM_EXPENSE_OTHER_ID,
            ),
            epoch,
            "op-tx-2",
        )

        var staleRejected = false
        try {
            backupRepo.restoreFromPreview(preview)
        } catch (e: IllegalStateException) {
            staleRejected = e.message?.contains("已变化") == true
        }
        assertTrue(staleRejected)
        assertEquals(44_000L, db.ledgerDao().computeAccountBalance("acc-1"))

        // 重新预览后恢复成功，余额回到导出时的 45,000 分
        val freshPreview = backupRepo.previewFromStream(ByteArrayInputStream(baos.toByteArray()))
        backupRepo.restoreFromPreview(freshPreview)
        assertEquals(45_000L, db.ledgerDao().computeAccountBalance("acc-1"))
        assertEquals(1, db.ledgerDao().getAllTransactions().size)
    }

    @Test
    fun fullTwelveTableM2MigrationPreservesAllCountsUuidsBalancesAndBadImportKeepsDbIntact() = runTest {
        val fullJson = sampleFullTwelveTableM2()
        val preview = backupRepo.previewFromString(fullJson)
        assertEquals(2, preview.summary.sourceFormatVersion)
        assertEquals(2, preview.summary.accountCount)
        assertEquals(3, preview.summary.categoryCount)
        assertEquals(1, preview.summary.sourceCount)
        assertEquals(4, preview.summary.transactionCount)
        assertEquals(4, preview.summary.receiptCount)
        assertEquals(1, preview.summary.planCount)
        assertEquals(1, preview.summary.occurrenceCount)
        assertEquals(1, preview.summary.budgetCount)
        assertEquals(1, preview.summary.goalCount)
        assertEquals(1, preview.summary.reservationCount)
        assertEquals(2, preview.summary.reservationEntryCount)

        backupRepo.restoreFromPreview(preview)

        // 逐表校验记录数、UUID 集合与派生余额
        assertEquals(setOf("acc-bank", "acc-wallet"), db.ledgerDao().getAllAccounts().map { it.id }.toSet())
        assertTrue(
            db.ledgerDao().getAllCategories().map { it.id }.containsAll(
                listOf("cat-food", "cat-salary", "cat-sub"),
            ),
        )
        assertEquals(setOf("src-payroll"), db.ledgerDao().getAllIncomeSources().map { it.id }.toSet())
        assertEquals(
            setOf("tx-inc", "tx-exp", "tx-xfer", "tx-adj"),
            db.ledgerDao().getAllTransactions().map { it.id }.toSet(),
        )
        assertEquals(
            setOf("op-inc", "op-exp", "op-xfer", "op-adj"),
            db.settingsDao().getAllReceipts().map { it.operationId }.toSet(),
        )
        assertEquals(setOf("plan-gpt"), db.planningDao().getAllPlans().map { it.id }.toSet())
        assertEquals(setOf("occ-0"), db.planningDao().getAllOccurrences().map { it.id }.toSet())
        assertEquals(setOf("bud-all"), db.planningDao().getAllBudgets().map { it.id }.toSet())
        assertEquals(setOf("goal-tv"), db.planningDao().getAllGoals().map { it.id }.toSet())
        assertEquals(setOf("res-occ-0"), db.planningDao().getAllReservations().map { it.id }.toSet())
        assertEquals(
            setOf("re-alloc", "re-spend"),
            db.planningDao().getAllReservationEntries().map { it.id }.toSet(),
        )

        // 余额验证：acc-bank = 100_000 + 50_000(inc) - 15_100(exp) - 20_000(xfer) - 500(adj) = 114_400
        // acc-wallet = 10_000 + 20_000(xfer) = 30_000
        assertEquals(114_400L, db.ledgerDao().computeAccountBalance("acc-bank"))
        assertEquals(30_000L, db.ledgerDao().computeAccountBalance("acc-wallet"))

        // 坏备份（孤儿账户引用 / 归档非零）预览阶段拒绝，原有 Room 数据纹丝不动
        val badOrphan = fullJson.replace(
            Regex("\"accountId\":\\s*\"acc-bank\",\\s*\"categoryId\":\\s*\"cat-food\""),
            "\"accountId\": \"acc-missing\", \"categoryId\": \"cat-food\"",
        )
        assertNotEquals(fullJson, badOrphan)
        var badFailed = false
        try {
            backupRepo.previewFromString(badOrphan)
        } catch (_: IllegalArgumentException) {
            badFailed = true
        }
        assertTrue(badFailed)
        assertEquals(4, db.ledgerDao().getAllTransactions().size)
        assertEquals(114_400L, db.ledgerDao().computeAccountBalance("acc-bank"))
        assertEquals(30_000L, db.ledgerDao().computeAccountBalance("acc-wallet"))
    }

    private fun sampleFullTwelveTableM2(): String = """
        {
          "appId": "yuliang",
          "formatVersion": 2,
          "schemaVersion": 2,
          "scope": "m2",
          "exportedAt": "2026-11-24T04:00:00Z",
          "currency": "CNY",
          "timeZone": "Asia/Shanghai",
          "records": {
            "accounts": [
              {
                "id": "acc-bank", "revision": 0,
                "createdAt": "2026-11-01T00:00:00Z", "updatedAt": "2026-11-01T00:00:00Z",
                "name": "银行卡", "type": "bank", "openingDate": "2026-11-01", "openingBalanceMinor": 100000
              },
              {
                "id": "acc-wallet", "revision": 0,
                "createdAt": "2026-11-01T00:00:00Z", "updatedAt": "2026-11-01T00:00:00Z",
                "name": "钱包", "type": "wallet", "openingDate": "2026-11-01", "openingBalanceMinor": 10000
              }
            ],
            "categories": [
              { "id": "cat-food", "revision": 0, "createdAt": "2026-11-01T00:00:00Z", "updatedAt": "2026-11-01T00:00:00Z", "name": "餐饮", "kind": "expense" },
              { "id": "cat-sub", "revision": 0, "createdAt": "2026-11-01T00:00:00Z", "updatedAt": "2026-11-01T00:00:00Z", "name": "订阅", "kind": "expense" },
              { "id": "cat-salary", "revision": 0, "createdAt": "2026-11-01T00:00:00Z", "updatedAt": "2026-11-01T00:00:00Z", "name": "工资", "kind": "income" }
            ],
            "sources": [
              { "id": "src-payroll", "revision": 0, "createdAt": "2026-11-01T00:00:00Z", "updatedAt": "2026-11-01T00:00:00Z", "name": "主业发薪" }
            ],
            "transactions": [
              {
                "id": "tx-inc", "revision": 0, "createdAt": "2026-11-05T04:00:00Z", "updatedAt": "2026-11-05T04:00:00Z",
                "operationId": "op-inc", "type": "income", "date": "2026-11-05", "amountMinor": 50000,
                "accountId": "acc-bank", "categoryId": "cat-salary", "sourceId": "src-payroll", "note": "奖金"
              },
              {
                "id": "tx-exp", "revision": 0, "createdAt": "2026-11-15T04:00:00Z", "updatedAt": "2026-11-15T04:00:00Z",
                "operationId": "op-exp", "type": "expense", "date": "2026-11-15", "amountMinor": 15100,
                "accountId": "acc-bank",
                "categoryId": "cat-food", "note": "GPT Plus", "occurrenceId": "occ-0"
              },
              {
                "id": "tx-xfer", "revision": 0, "createdAt": "2026-11-16T04:00:00Z", "updatedAt": "2026-11-16T04:00:00Z",
                "operationId": "op-xfer", "type": "transfer", "date": "2026-11-16", "amountMinor": 20000,
                "accountId": "acc-bank", "toAccountId": "acc-wallet", "note": "备用金"
              },
              {
                "id": "tx-adj", "revision": 0, "createdAt": "2026-11-17T04:00:00Z", "updatedAt": "2026-11-17T04:00:00Z",
                "operationId": "op-adj", "type": "adjustment", "date": "2026-11-17", "amountMinor": 500,
                "accountId": "acc-bank", "direction": "decrease", "reason": "工本费差额", "note": "核对"
              }
            ],
            "receipts": [
              { "operationId": "op-inc", "commandType": "saveTransaction", "payloadKey": "k1", "resultRefs": ["tx-inc"], "committedAt": "2026-11-05T04:00:00Z" },
              { "operationId": "op-exp", "commandType": "settle", "payloadKey": "k2", "resultRefs": ["tx-exp", "occ-0"], "committedAt": "2026-11-15T04:00:00Z" },
              { "operationId": "op-xfer", "commandType": "saveTransaction", "payloadKey": "k3", "resultRefs": ["tx-xfer"], "committedAt": "2026-11-16T04:00:00Z" },
              { "operationId": "op-adj", "commandType": "reconcile", "payloadKey": "k4", "resultRefs": ["tx-adj"], "committedAt": "2026-11-17T04:00:00Z" }
            ],
            "settings": [
              { "id": "settings", "currency": "CNY", "timeZone": "Asia/Shanghai" }
            ],
            "plans": [
              {
                "id": "plan-gpt", "revision": 0, "createdAt": "2026-11-01T00:00:00Z", "updatedAt": "2026-11-01T00:00:00Z",
                "name": "GPT Plus", "kind": "bill", "amountMinor": 15100, "categoryId": "cat-sub", "accountId": "acc-bank",
                "schedule": "monthly", "intervalMonths": 1, "anchorDate": "2026-11-15", "active": true, "changes": [], "retainedIds": []
              }
            ],
            "occurrences": [
              {
                "id": "occ-0", "revision": 0, "createdAt": "2026-11-01T00:00:00Z", "updatedAt": "2026-11-01T00:00:00Z",
                "planId": "plan-gpt", "sequence": 0, "scheduledDate": "2026-11-15", "dueDate": "2026-11-15",
                "expectedAmountMinor": 15100, "kind": "bill", "nameSnapshot": "GPT Plus", "categoryId": "cat-sub",
                "accountId": "acc-bank", "disposition": "open", "overrideFields": []
              }
            ],
            "budgets": [
              {
                "id": "bud-all", "revision": 0, "createdAt": "2026-11-01T00:00:00Z", "updatedAt": "2026-11-01T00:00:00Z",
                "period": "monthly", "scope": "allExpense", "amountMinor": 300000, "effectiveFrom": "2026-11-01"
              }
            ],
            "goals": [
              {
                "id": "goal-tv", "revision": 0, "createdAt": "2026-11-01T00:00:00Z", "updatedAt": "2026-11-01T00:00:00Z",
                "name": "TradingView", "targetAmountMinor": 35000, "status": "active"
              }
            ],
            "reservations": [
              {
                "id": "res-occ-0", "revision": 0, "createdAt": "2026-11-01T00:00:00Z", "updatedAt": "2026-11-15T04:00:00Z",
                "name": "GPT 当期专款", "targetType": "occurrence", "targetId": "occ-0"
              }
            ],
            "reservationEntries": [
              {
                "id": "re-alloc", "revision": 0, "createdAt": "2026-11-01T00:00:00Z", "updatedAt": "2026-11-01T00:00:00Z",
                "operationId": "op-alloc", "reservationId": "res-occ-0", "date": "2026-11-01", "deltaMinor": 10000, "reason": "allocate"
              },
              {
                "id": "re-spend", "revision": 0, "createdAt": "2026-11-15T04:00:00Z", "updatedAt": "2026-11-15T04:00:00Z",
                "operationId": "op-exp", "reservationId": "res-occ-0", "date": "2026-11-15", "deltaMinor": -10000, "reason": "spend", "transactionId": "tx-exp"
              }
            ]
          }
        }
    """.trimIndent()

    private fun sampleLegacyM2(): String = """
        {
          "appId": "yuliang",
          "formatVersion": 2,
          "schemaVersion": 2,
          "scope": "m2",
          "exportedAt": "2026-11-24T04:00:00Z",
          "currency": "CNY",
          "timeZone": "Asia/Shanghai",
          "records": {
            "accounts": [
              {
                "id": "acc-bank",
                "revision": 0,
                "createdAt": "2026-11-01T00:00:00Z",
                "updatedAt": "2026-11-01T00:00:00Z",
                "name": "银行卡",
                "type": "bank",
                "openingDate": "2026-11-01",
                "openingBalanceMinor": 100000
              }
            ],
            "categories": [
              {
                "id": "cat-sub",
                "revision": 0,
                "createdAt": "2026-11-01T00:00:00Z",
                "updatedAt": "2026-11-01T00:00:00Z",
                "name": "订阅",
                "kind": "expense"
              }
            ],
            "sources": [],
            "transactions": [
              {
                "id": "tx-gpt",
                "revision": 0,
                "createdAt": "2026-11-15T04:00:00Z",
                "updatedAt": "2026-11-15T04:00:00Z",
                "operationId": "op-settle-gpt",
                "type": "expense",
                "date": "2026-11-15",
                "amountMinor": 15100,
                "accountId": "acc-bank",
                "categoryId": "cat-sub",
                "note": "GPT Plus",
                "occurrenceId": "occ-0"
              }
            ],
            "receipts": [
              {
                "operationId": "op-settle-gpt",
                "commandType": "settle",
                "payloadKey": "k",
                "resultRefs": ["tx-gpt", "occ-0"],
                "committedAt": "2026-11-15T04:00:00Z"
              }
            ],
            "settings": [
              { "id": "settings", "currency": "CNY", "timeZone": "Asia/Shanghai" }
            ],
            "plans": [
              {
                "id": "plan-gpt",
                "revision": 0,
                "createdAt": "2026-11-01T00:00:00Z",
                "updatedAt": "2026-11-01T00:00:00Z",
                "name": "GPT Plus",
                "kind": "bill",
                "amountMinor": 15100,
                "categoryId": "cat-sub",
                "accountId": "acc-bank",
                "schedule": "monthly",
                "intervalMonths": 1,
                "anchorDate": "2026-11-15",
                "active": true,
                "changes": [],
                "retainedIds": []
              }
            ],
            "occurrences": [
              {
                "id": "occ-0",
                "revision": 0,
                "createdAt": "2026-11-01T00:00:00Z",
                "updatedAt": "2026-11-01T00:00:00Z",
                "planId": "plan-gpt",
                "sequence": 0,
                "scheduledDate": "2026-11-15",
                "dueDate": "2026-11-15",
                "expectedAmountMinor": 15100,
                "kind": "bill",
                "nameSnapshot": "GPT Plus",
                "categoryId": "cat-sub",
                "accountId": "acc-bank",
                "disposition": "open",
                "overrideFields": []
              }
            ],
            "budgets": [],
            "goals": [
              {
                "id": "goal-tv",
                "revision": 0,
                "createdAt": "2026-11-01T00:00:00Z",
                "updatedAt": "2026-11-01T00:00:00Z",
                "name": "TradingView",
                "targetAmountMinor": 35000,
                "status": "active"
              }
            ],
            "reservations": [
              {
                "id": "res-occ-0",
                "revision": 0,
                "createdAt": "2026-11-01T00:00:00Z",
                "updatedAt": "2026-11-15T04:00:00Z",
                "name": "GPT 当期专款",
                "targetType": "occurrence",
                "targetId": "occ-0"
              }
            ],
            "reservationEntries": [
              {
                "id": "re-alloc",
                "revision": 0,
                "createdAt": "2026-11-01T00:00:00Z",
                "updatedAt": "2026-11-01T00:00:00Z",
                "operationId": "op-alloc",
                "reservationId": "res-occ-0",
                "date": "2026-11-01",
                "deltaMinor": 10000,
                "reason": "allocate"
              },
              {
                "id": "re-spend",
                "revision": 0,
                "createdAt": "2026-11-15T04:00:00Z",
                "updatedAt": "2026-11-15T04:00:00Z",
                "operationId": "op-settle-gpt",
                "reservationId": "res-occ-0",
                "date": "2026-11-15",
                "deltaMinor": -10000,
                "reason": "spend",
                "transactionId": "tx-gpt"
              }
            ]
          }
        }
    """.trimIndent()
}

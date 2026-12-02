package app.yuliang.android.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.yuliang.android.data.backup.BackupRepository
import app.yuliang.android.data.db.YuliangDatabase
import app.yuliang.android.data.repository.LedgerRepository
import app.yuliang.core.budget.BudgetShare
import app.yuliang.core.model.AccountSnapshot
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.CategorySnapshot
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import app.yuliang.core.planning.LedgerPlanningSnapshot
import app.yuliang.core.stats.StatisticsEngine
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class ForeignCardTransferTest {

    private lateinit var db: YuliangDatabase
    private lateinit var ledgerRepo: LedgerRepository
    private lateinit var backupRepo: BackupRepository
    private lateinit var epoch: String

    // 固定时钟：Asia/Shanghai 时间为 2026-11-24 12:00:00
    private val fixedClock = Clock.fixed(Instant.parse("2026-11-24T04:00:00Z"), ZoneOffset.UTC)

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = YuliangDatabase.createInMemory(context)
        ledgerRepo = LedgerRepository(db, fixedClock)
        backupRepo = BackupRepository(db, fixedClock)
        epoch = ledgerRepo.ensureInitialized().epoch

        ledgerRepo.saveAccount(
            LedgerRepository.SaveAccountCommand("cny-bank", "招商银行", AccountType.BANK, "2026-11-01", 100_000L),
            epoch,
            "op-init-bank",
        )
        ledgerRepo.saveAccount(
            LedgerRepository.SaveAccountCommand("savo-card", "Savo 境外卡", AccountType.FOREIGN_CARD, "2026-11-01", 0L, cardLast4 = "8899", institutionName = "Savo"),
            epoch,
            "op-init-savo",
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun transferWithFxLoss_updatesBalances_excludesBudget_andAppearsInStats() = runTest {
        // 转出 ¥120.00，实际到账 ¥114.00，汇兑损耗 ¥6.00
        ledgerRepo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "xfer-fx-1",
                type = TransactionType.TRANSFER,
                date = "2026-11-24",
                amountMinor = 12_000L,
                accountId = "cny-bank",
                toAccountId = "savo-card",
                transferReceivedMinor = 11_400L,
                fxLossBudgetExcluded = true,
                note = "CNY->BTC->USD",
            ),
            epoch,
            "op-fx-1",
        )

        assertEquals(88_000L, db.ledgerDao().computeAccountBalance("cny-bank"))
        assertEquals(11_400L, db.ledgerDao().computeAccountBalance("savo-card"))

        val txs = db.ledgerDao().getAllTransactions()
        assertEquals(2, txs.size)
        val mainTransfer = txs.single { it.id == "xfer-fx-1" }
        val fxLossTx = txs.single { it.id != "xfer-fx-1" }

        assertEquals(TransactionType.TRANSFER, mainTransfer.type)
        assertEquals(11_400L, mainTransfer.amountMinor)
        assertTrue(mainTransfer.flowId.startsWith(LedgerRepository.FX_TRANSFER_FLOW_PREFIX))

        assertEquals(TransactionType.EXPENSE, fxLossTx.type)
        assertEquals(600L, fxLossTx.amountMinor)
        assertEquals("cny-bank", fxLossTx.accountId)
        assertEquals(LedgerRepository.SYSTEM_EXPENSE_FX_LOSS_ID, fxLossTx.categoryId)
        assertTrue(fxLossTx.budgetExcluded)
        assertEquals(mainTransfer.flowId, fxLossTx.flowId)

        val txSnapshots = txs.map {
            TransactionSnapshot(
                id = it.id,
                type = it.type,
                date = it.date,
                amountMinor = it.amountMinor,
                accountId = it.accountId,
                toAccountId = it.toAccountId,
                categoryId = it.categoryId,
                budgetExcluded = it.budgetExcluded,
            )
        }
        val budgetSummary = BudgetShare.summarizeExpenses(txSnapshots)
        assertEquals(600L, budgetSummary.personalExpenseMinor)
        assertEquals(0L, budgetSummary.budgetExpenseMinor)

        val planningSnap = LedgerPlanningSnapshot(
            timeZone = "Asia/Shanghai",
            accountingCycleStartDay = 1,
            accounts = db.ledgerDao().getAllAccounts().map {
                AccountSnapshot(it.id, it.name, it.type, it.openingDate, it.openingBalanceMinor, it.archivedAt)
            },
            categories = db.ledgerDao().getAllCategories().map {
                CategorySnapshot(it.id, it.name, it.kind, it.archivedAt)
            },
            sources = emptyList(),
            transactions = txSnapshots,
            plans = emptyList(),
            occurrences = emptyList(),
            budgets = emptyList(),
            goals = emptyList(),
            reservations = emptyList(),
            reservationEntries = emptyList(),
        )
        val report = StatisticsEngine.compute(planningSnap, "2026-11", todayIso = "2026-11-24")
        assertEquals(600L, report.expenseMinor)
        val fxStat = report.expenseCategories.firstOrNull { it.id == LedgerRepository.SYSTEM_EXPENSE_FX_LOSS_ID }
        assertNotNull(fxStat)
        assertEquals(600L, fxStat!!.amountMinor)
        assertEquals(1.0, fxStat.ratio, 1e-6)
    }

    @Test
    fun transferWithFxGain_creditsTargetAccountAndRecordsGainIncome() = runTest {
        // 转出 ¥120.00，实收 ¥125.00，汇兑收益 ¥5.00
        ledgerRepo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "xfer-fx-gain",
                type = TransactionType.TRANSFER,
                date = "2026-11-24",
                amountMinor = 12_000L,
                accountId = "cny-bank",
                toAccountId = "savo-card",
                transferReceivedMinor = 12_500L,
            ),
            epoch,
            "op-fx-gain",
        )

        assertEquals(88_000L, db.ledgerDao().computeAccountBalance("cny-bank"))
        assertEquals(12_500L, db.ledgerDao().computeAccountBalance("savo-card"))

        val txs = db.ledgerDao().getAllTransactions()
        assertEquals(2, txs.size)
        val gainTx = txs.single { it.id != "xfer-fx-gain" }
        assertEquals(TransactionType.INCOME, gainTx.type)
        assertEquals("savo-card", gainTx.accountId)
        assertEquals(500L, gainTx.amountMinor)
        assertEquals(LedgerRepository.SYSTEM_INCOME_FX_GAIN_ID, gainTx.categoryId)
        assertFalse(gainTx.budgetExcluded)
    }

    @Test
    fun editAndDeleteFxTransfer_keepsCompanionSynchronizedAndRemovesBoth() = runTest {
        ledgerRepo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "xfer-edit",
                type = TransactionType.TRANSFER,
                date = "2026-11-24",
                amountMinor = 12_000L,
                accountId = "cny-bank",
                toAccountId = "savo-card",
                transferReceivedMinor = 11_400L,
            ),
            epoch,
            "op-edit-1",
        )

        // 修改为 120 -> 116，损耗变为 ¥4.00
        val mainAfterCreate = db.ledgerDao().getTransactionById("xfer-edit")!!
        ledgerRepo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "xfer-edit",
                type = TransactionType.TRANSFER,
                date = "2026-11-24",
                amountMinor = 12_000L,
                accountId = "cny-bank",
                toAccountId = "savo-card",
                transferReceivedMinor = 11_600L,
                expectedRevision = mainAfterCreate.revision,
            ),
            epoch,
            "op-edit-2",
        )
        assertEquals(88_000L, db.ledgerDao().computeAccountBalance("cny-bank"))
        assertEquals(11_600L, db.ledgerDao().computeAccountBalance("savo-card"))
        val txsAfterEdit1 = db.ledgerDao().getAllTransactions()
        assertEquals(2, txsAfterEdit1.size)
        assertEquals(400L, txsAfterEdit1.single { it.id != "xfer-edit" }.amountMinor)

        // 预览删除影响：应精确恢复 cny-bank +120.00，savo-card -116.00
        val impacts = ledgerRepo.previewDeletionImpact("xfer-edit").associateBy { it.accountId }
        assertEquals(88_000L, impacts.getValue("cny-bank").beforeMinor)
        assertEquals(100_000L, impacts.getValue("cny-bank").afterMinor)
        assertEquals(11_600L, impacts.getValue("savo-card").beforeMinor)
        assertEquals(0L, impacts.getValue("savo-card").afterMinor)

        // 先测改成等额 120 -> 120，应清除伴生损耗流水并清空 flowId
        val mainAfterEdit1 = db.ledgerDao().getTransactionById("xfer-edit")!!
        ledgerRepo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "xfer-edit",
                type = TransactionType.TRANSFER,
                date = "2026-11-24",
                amountMinor = 12_000L,
                accountId = "cny-bank",
                toAccountId = "savo-card",
                transferReceivedMinor = 12_000L,
                expectedRevision = mainAfterEdit1.revision,
            ),
            epoch,
            "op-edit-3",
        )
        assertEquals(1, db.ledgerDao().getAllTransactions().size)
        assertEquals("", db.ledgerDao().getTransactionById("xfer-edit")!!.flowId)
        assertEquals(88_000L, db.ledgerDao().computeAccountBalance("cny-bank"))
        assertEquals(12_000L, db.ledgerDao().computeAccountBalance("savo-card"))

        // 改回含损耗 120 -> 114，然后执行整组删除
        val mainAfterEdit2 = db.ledgerDao().getTransactionById("xfer-edit")!!
        ledgerRepo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "xfer-edit",
                type = TransactionType.TRANSFER,
                date = "2026-11-24",
                amountMinor = 12_000L,
                accountId = "cny-bank",
                toAccountId = "savo-card",
                transferReceivedMinor = 11_400L,
                expectedRevision = mainAfterEdit2.revision,
            ),
            epoch,
            "op-edit-4",
        )
        val mainBeforeDel = db.ledgerDao().getTransactionById("xfer-edit")!!
        val meta = db.settingsDao().getLocalMeta()!!
        ledgerRepo.deleteTransaction(
            txId = "xfer-edit",
            expectedRevision = mainBeforeDel.revision,
            expectedChangeVersion = meta.changeVersion,
            allowNegative = false,
            expectedEpoch = epoch,
            operationId = "op-del-fx",
        )

        assertTrue(db.ledgerDao().getAllTransactions().isEmpty())
        assertNull(db.ledgerDao().getTransactionById("xfer-edit"))
        assertEquals(100_000L, db.ledgerDao().computeAccountBalance("cny-bank"))
        assertEquals(0L, db.ledgerDao().computeAccountBalance("savo-card"))
    }

    @Test
    fun backupRoundTrip_preservesForeignCardAndFxTransfer() = runTest {
        ledgerRepo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "xfer-bkp",
                type = TransactionType.TRANSFER,
                date = "2026-11-24",
                amountMinor = 12_000L,
                accountId = "cny-bank",
                toAccountId = "savo-card",
                transferReceivedMinor = 11_400L,
            ),
            epoch,
            "op-bkp-1",
        )

        val baos = ByteArrayOutputStream()
        backupRepo.exportToStream(baos)
        val preview = backupRepo.previewFromStream(ByteArrayInputStream(baos.toByteArray()))
        backupRepo.restoreFromPreview(preview)

        val restoredSavo = db.ledgerDao().getAccountById("savo-card")
        assertNotNull(restoredSavo)
        assertEquals(AccountType.FOREIGN_CARD, restoredSavo!!.type)
        assertEquals(88_000L, db.ledgerDao().computeAccountBalance("cny-bank"))
        assertEquals(11_400L, db.ledgerDao().computeAccountBalance("savo-card"))
        assertEquals(2, db.ledgerDao().getAllTransactions().size)
    }
}

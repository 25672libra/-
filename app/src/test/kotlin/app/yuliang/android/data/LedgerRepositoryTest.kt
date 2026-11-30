package app.yuliang.android.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.test.core.app.ApplicationProvider
import app.yuliang.android.data.db.YuliangDatabase
import app.yuliang.android.data.db.entity.OccurrenceEntity
import app.yuliang.android.data.db.entity.PlanEntity
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.android.data.repository.LedgerRepository
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.AdjustmentDirection
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.OccurrenceDisposition
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.PlanSchedule
import app.yuliang.core.model.TransactionType
import app.yuliang.core.model.TxSource
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LedgerRepositoryTest {

    private lateinit var db: YuliangDatabase
    private lateinit var repo: LedgerRepository
    private lateinit var epoch: String

    // 固定时钟：Asia/Shanghai 时间为 2026-11-24 12:00:00
    private val fixedClock = Clock.fixed(Instant.parse("2026-11-24T04:00:00Z"), ZoneOffset.UTC)

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = YuliangDatabase.createInMemory(context)
        repo = LedgerRepository(db, fixedClock)
        epoch = repo.ensureInitialized().epoch
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun l03_l04_l05_accountBalancesTransferConservationAndReconcile() = runTest {
        repo.saveAccount(
            LedgerRepository.SaveAccountCommand("bank", "银行卡", AccountType.BANK, "2026-11-01", 100_000L),
            epoch,
            "op-acc-1",
        )
        repo.saveAccount(
            LedgerRepository.SaveAccountCommand("wallet", "钱包", AccountType.WALLET, "2026-11-01", 10_000L),
            epoch,
            "op-acc-2",
        )
        repo.saveCategory(
            LedgerRepository.SaveCategoryCommand("food", "餐饮", CategoryKind.EXPENSE),
            epoch,
            "op-cat-food",
        )
        repo.saveCategory(
            LedgerRepository.SaveCategoryCommand("salary", "工资", CategoryKind.INCOME),
            epoch,
            "op-cat-sal",
        )

        repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-1",
                type = TransactionType.INCOME,
                date = "2026-11-02",
                amountMinor = 150_000L,
                accountId = "bank",
                categoryId = "salary",
            ),
            epoch,
            "op-tx-1",
        )
        repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-2",
                type = TransactionType.EXPENSE,
                date = "2026-11-02",
                amountMinor = 1_800L,
                accountId = "bank",
                categoryId = "food",
                aaShares = 2,
            ),
            epoch,
            "op-tx-2",
        )
        repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-3",
                type = TransactionType.TRANSFER,
                date = "2026-11-03",
                amountMinor = 20_000L,
                accountId = "bank",
                toAccountId = "wallet",
            ),
            epoch,
            "op-tx-3",
        )

        assertEquals(228_200L, db.ledgerDao().computeAccountBalance("bank"))
        assertEquals(30_000L, db.ledgerDao().computeAccountBalance("wallet"))

        // 核对余额：实际只有 227,200 分（差额 -1,000 分）
        val recIds = repo.reconcileAccount(
            accountId = "bank",
            actualBalanceMinor = 227_200L,
            expectedBalanceMinor = 228_200L,
            reason = "银行卡手续费差异",
            expectedEpoch = epoch,
            operationId = "op-rec-1",
        )
        val recTx = db.ledgerDao().getTransactionById(recIds.single())!!
        assertEquals(TransactionType.ADJUSTMENT, recTx.type)
        assertEquals(AdjustmentDirection.DECREASE, recTx.direction)
        assertEquals(1_000L, recTx.amountMinor)
        assertEquals(227_200L, db.ledgerDao().computeAccountBalance("bank"))

        // 删除转账：两账户余额同步回退
        val tx3 = db.ledgerDao().getTransactionById("tx-3")!!
        val changeVer = db.settingsDao().getLocalMeta()!!.changeVersion
        repo.deleteTransaction("tx-3", tx3.revision, changeVer, allowNegative = false, epoch, "op-del-3")
        assertEquals(247_200L, db.ledgerDao().computeAccountBalance("bank"))
        assertEquals(10_000L, db.ledgerDao().computeAccountBalance("wallet"))
    }

    @Test
    fun l06_l07_r01_r02_r03_dateLocksArchivingNegativeAndStaleChecks() = runTest {
        repo.saveAccount(
            LedgerRepository.SaveAccountCommand("bank", "银行卡", AccountType.BANK, "2026-11-10", 5_000L),
            epoch,
            "op-acc-1",
        )
        // L06: 未来日期与早于开户日期均拒绝
        assertFailure("不能晚于今天") {
            repo.saveTransaction(
                LedgerRepository.SaveTransactionCommand(
                    id = "tx-future",
                    type = TransactionType.EXPENSE,
                    date = "2026-11-25",
                    amountMinor = 100L,
                    accountId = "bank",
                    categoryId = LedgerRepository.SYSTEM_EXPENSE_OTHER_ID,
                ),
                epoch,
                "op-future",
            )
        }
        assertFailure("不得早于账户开户日") {
            repo.saveTransaction(
                LedgerRepository.SaveTransactionCommand(
                    id = "tx-early",
                    type = TransactionType.EXPENSE,
                    date = "2026-11-09",
                    amountMinor = 100L,
                    accountId = "bank",
                    categoryId = LedgerRepository.SYSTEM_EXPENSE_OTHER_ID,
                ),
                epoch,
                "op-early",
            )
        }

        // L07: 超额支出未确认负余额时拒绝，确认后允许并保留真实负值
        assertFailure("余额不足") {
            repo.saveTransaction(
                LedgerRepository.SaveTransactionCommand(
                    id = "tx-neg",
                    type = TransactionType.EXPENSE,
                    date = "2026-11-12",
                    amountMinor = 8_000L,
                    accountId = "bank",
                    categoryId = LedgerRepository.SYSTEM_EXPENSE_OTHER_ID,
                    allowNegative = false,
                ),
                epoch,
                "op-neg-deny",
            )
        }
        repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-neg",
                type = TransactionType.EXPENSE,
                date = "2026-11-12",
                amountMinor = 8_000L,
                accountId = "bank",
                categoryId = LedgerRepository.SYSTEM_EXPENSE_OTHER_ID,
                allowNegative = true,
            ),
            epoch,
            "op-neg-allow",
        )
        assertEquals(-3_000L, db.ledgerDao().computeAccountBalance("bank"))

        // R01: 有流水后锁定开户初值
        val bankAcc = db.ledgerDao().getAccountById("bank")!!
        assertFailure("开户初值已锁定") {
            repo.saveAccount(
                LedgerRepository.SaveAccountCommand(
                    id = "bank",
                    name = "银行卡",
                    type = AccountType.BANK,
                    openingDate = "2026-11-10",
                    openingBalanceMinor = 0L,
                    expectedRevision = bankAcc.revision,
                ),
                epoch,
                "op-lock-1",
            )
        }

        // L06: 非零余额禁止归档
        assertFailure("余额必须为零") {
            repo.saveAccount(
                LedgerRepository.SaveAccountCommand(
                    id = "bank",
                    name = "银行卡",
                    type = AccountType.BANK,
                    openingDate = "2026-11-10",
                    openingBalanceMinor = 5_000L,
                    archive = true,
                    expectedRevision = bankAcc.revision,
                ),
                epoch,
                "op-arch-fail",
            )
        }

        // R03: 核对余额期间若实际余额变化则拒绝旧预期
        assertFailure("余额已变化") {
            repo.reconcileAccount("bank", 0L, 5_000L, "过期核对", epoch, "op-rec-stale")
        }

        // 核对归零后成功归档，归档后禁止删除其历史流水（R02）
        repo.reconcileAccount("bank", 0L, -3_000L, "补齐核对归零", epoch, "op-rec-zero")
        val bankAfterRec = db.ledgerDao().getAccountById("bank")!!
        repo.saveAccount(
            LedgerRepository.SaveAccountCommand(
                id = "bank",
                name = "银行卡",
                type = AccountType.BANK,
                openingDate = "2026-11-10",
                openingBalanceMinor = 5_000L,
                archive = true,
                expectedRevision = bankAfterRec.revision,
            ),
            epoch,
            "op-arch-ok",
        )
        val negTx = db.ledgerDao().getTransactionById("tx-neg")!!
        assertFailure("已归档") {
            repo.deleteTransaction("tx-neg", negTx.revision, null, true, epoch, "op-del-archived")
        }
    }

    @Test
    fun d01_d14_d16_r04_idempotencyRollbackAndEpochCheck() = runTest {
        repo.saveAccount(
            LedgerRepository.SaveAccountCommand("cash", "现金", AccountType.CASH, "2026-11-01", 10_000L),
            epoch,
            "op-acc",
        )

        // D14: 同 operationId 同参数重试只扣一次
        val cmd = LedgerRepository.SaveTransactionCommand(
            id = "tx-once",
            type = TransactionType.EXPENSE,
            date = "2026-11-10",
            amountMinor = 2_000L,
            accountId = "cash",
            categoryId = LedgerRepository.SYSTEM_EXPENSE_OTHER_ID,
        )
        val r1 = repo.saveTransaction(cmd, epoch, "op-same-1")
        val r2 = repo.saveTransaction(cmd, epoch, "op-same-1")
        assertEquals(r1, r2)
        assertEquals(8_000L, db.ledgerDao().computeAccountBalance("cash"))

        // 同 operationId 改参数拒绝
        assertFailure("参数不能变化") {
            repo.saveTransaction(cmd.copy(amountMinor = 3_000L), epoch, "op-same-1")
        }

        // D16: 删除流水后，重试旧创建 operationId 不复活流水
        val tx = db.ledgerDao().getTransactionById("tx-once")!!
        repo.deleteTransaction("tx-once", tx.revision, null, false, epoch, "op-del-once")
        assertNull(db.ledgerDao().getTransactionById("tx-once"))
        val r3 = repo.saveTransaction(cmd, epoch, "op-same-1")
        assertEquals(listOf("tx-once"), r3)
        assertNull(db.ledgerDao().getTransactionById("tx-once"))
        assertEquals(10_000L, db.ledgerDao().computeAccountBalance("cash"))

        // D01: 命令中途抛异常完整回滚，不写回执也不递增 changeVersion
        val verBefore = db.settingsDao().getLocalMeta()!!.changeVersion
        assertFailure("模拟事务异常") {
            repo.executeCommand("op-abort", epoch, "testAbort", "k") {
                db.ledgerDao().upsertAccount(
                    db.ledgerDao().getAccountById("cash")!!.copy(name = "被回滚改名"),
                )
                throw IllegalStateException("模拟事务异常")
            }
        }
        assertEquals("现金", db.ledgerDao().getAccountById("cash")!!.name)
        assertNull(db.settingsDao().getReceipt("op-abort"))
        assertEquals(verBefore, db.settingsDao().getLocalMeta()!!.changeVersion)

        // R04: 过期 epoch 拒绝写入
        assertFailure("账本已恢复") {
            repo.saveTransaction(cmd.copy(id = "tx-stale-epoch"), "wrong-epoch", "op-stale-epoch")
        }
    }

    @Test
    fun externalIdUniqueIndexAndForeignKeysAreEnforced() = runTest {
        repo.saveAccount(
            LedgerRepository.SaveAccountCommand("cash", "现金", AccountType.CASH, "2026-11-01", 10_000L),
            epoch,
            "op-acc",
        )
        val now = fixedClock.millis()
        val first = TransactionEntity(
            id = "wx-1",
            operationId = "op-wx-1",
            type = TransactionType.EXPENSE,
            date = "2026-11-10",
            occurredAt = now,
            amountMinor = 500L,
            accountId = "cash",
            categoryId = LedgerRepository.SYSTEM_EXPENSE_OTHER_ID,
            txSource = TxSource.IMPORT_WECHAT,
            externalId = "WX:10001",
            createdAt = now,
            updatedAt = now,
        )
        val duplicate = first.copy(id = "wx-2", operationId = "op-wx-2")
        val inserted = db.ledgerDao().insertTransactionsIgnore(listOf(first, duplicate))
        assertTrue(inserted[0] > 0L)
        assertEquals(-1L, inserted[1])

        // 验证外键约束激活：向不存在的账户插入流水应触发 SQLiteConstraintException
        var fkFailed = false
        try {
            db.ledgerDao().insertTransactionsAbort(
                listOf(
                    first.copy(
                        id = "fk-bad",
                        operationId = "op-fk-bad",
                        accountId = "non-existent",
                        externalId = null,
                    ),
                ),
            )
        } catch (_: SQLiteConstraintException) {
            fkFailed = true
        }
        assertTrue("Expected SQLite foreign key violation", fkFailed)
        assertNotNull(db.ledgerDao().getTransactionById("wx-1"))
    }

    @Test
    fun editingTransferSyncsBothEndsAndArchivedAccountForbidsNewAndEdit() = runTest {
        repo.saveAccount(
            LedgerRepository.SaveAccountCommand("acc-a", "账户A", AccountType.BANK, "2026-11-01", 100_000L),
            epoch,
            "op-acc-a",
        )
        repo.saveAccount(
            LedgerRepository.SaveAccountCommand("acc-b", "账户B", AccountType.WALLET, "2026-11-01", 10_000L),
            epoch,
            "op-acc-b",
        )
        repo.saveAccount(
            LedgerRepository.SaveAccountCommand("acc-c", "账户C", AccountType.SAVINGS, "2026-11-01", 20_000L),
            epoch,
            "op-acc-c",
        )

        repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-xfer",
                type = TransactionType.TRANSFER,
                date = "2026-11-05",
                amountMinor = 20_000L,
                accountId = "acc-a",
                toAccountId = "acc-b",
            ),
            epoch,
            "op-xfer-create",
        )
        assertEquals(80_000L, db.ledgerDao().computeAccountBalance("acc-a"))
        assertEquals(30_000L, db.ledgerDao().computeAccountBalance("acc-b"))

        // 修改转账金额与转入账户：三方余额同步变化且总余额严格守恒 (130_000)
        val created = db.ledgerDao().getTransactionById("tx-xfer")!!
        repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-xfer",
                type = TransactionType.TRANSFER,
                date = "2026-11-05",
                amountMinor = 35_000L,
                accountId = "acc-a",
                toAccountId = "acc-c",
                expectedRevision = created.revision,
            ),
            epoch,
            "op-xfer-edit",
        )
        assertEquals(65_000L, db.ledgerDao().computeAccountBalance("acc-a"))
        assertEquals(10_000L, db.ledgerDao().computeAccountBalance("acc-b"))
        assertEquals(55_000L, db.ledgerDao().computeAccountBalance("acc-c"))

        // 构造一个余额归零后归档的账户，验证禁止在其上新建与修改历史流水
        repo.saveAccount(
            LedgerRepository.SaveAccountCommand("acc-zero", "临时卡", AccountType.CASH, "2026-11-01", 1_000L),
            epoch,
            "op-acc-z",
        )
        repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-z1",
                type = TransactionType.EXPENSE,
                date = "2026-11-06",
                amountMinor = 1_000L,
                accountId = "acc-zero",
                categoryId = LedgerRepository.SYSTEM_EXPENSE_OTHER_ID,
            ),
            epoch,
            "op-z1",
        )
        val zeroAcc = db.ledgerDao().getAccountById("acc-zero")!!
        repo.saveAccount(
            LedgerRepository.SaveAccountCommand(
                id = "acc-zero",
                name = "临时卡",
                type = AccountType.CASH,
                openingDate = "2026-11-01",
                openingBalanceMinor = 1_000L,
                archive = true,
                expectedRevision = zeroAcc.revision,
            ),
            epoch,
            "op-arch-zero",
        )

        assertFailure("已归档") {
            repo.saveTransaction(
                LedgerRepository.SaveTransactionCommand(
                    id = "tx-z2",
                    type = TransactionType.EXPENSE,
                    date = "2026-11-07",
                    amountMinor = 100L,
                    accountId = "acc-zero",
                    categoryId = LedgerRepository.SYSTEM_EXPENSE_OTHER_ID,
                ),
                epoch,
                "op-z2-fail",
            )
        }
        val oldZ1 = db.ledgerDao().getTransactionById("tx-z1")!!
        assertFailure("已归档") {
            repo.saveTransaction(
                LedgerRepository.SaveTransactionCommand(
                    id = "tx-z1",
                    type = TransactionType.EXPENSE,
                    date = "2026-11-06",
                    amountMinor = 500L,
                    accountId = "acc-zero",
                    categoryId = LedgerRepository.SYSTEM_EXPENSE_OTHER_ID,
                    expectedRevision = oldZ1.revision,
                ),
                epoch,
                "op-z1-edit-fail",
            )
        }
    }

    @Test
    fun uniqueConstraintsAndForeignKeyRestrictAreEnforced() = runTest {
        repo.saveAccount(
            LedgerRepository.SaveAccountCommand("acc-u", "主卡", AccountType.BANK, "2026-11-01", 50_000L),
            epoch,
            "op-acc-u",
        )
        val now = fixedClock.millis()
        db.planningDao().insertPlans(
            listOf(
                PlanEntity(
                    id = "plan-u",
                    name = "测试计划",
                    kind = PlanKind.BILL,
                    amountMinor = 1_000L,
                    categoryId = LedgerRepository.SYSTEM_EXPENSE_OTHER_ID,
                    accountId = "acc-u",
                    schedule = PlanSchedule.MONTHLY,
                    intervalMonths = 1,
                    anchorDate = "2026-11-01",
                    createdAt = now,
                    updatedAt = now,
                ),
            ),
        )
        db.planningDao().insertOccurrences(
            listOf(
                OccurrenceEntity(
                    id = "occ-u",
                    planId = "plan-u",
                    sequence = 0,
                    scheduledDate = "2026-11-01",
                    dueDate = "2026-11-01",
                    expectedAmountMinor = 1_000L,
                    kind = PlanKind.BILL,
                    nameSnapshot = "测试计划",
                    categoryId = LedgerRepository.SYSTEM_EXPENSE_OTHER_ID,
                    accountId = "acc-u",
                    disposition = OccurrenceDisposition.OPEN,
                    createdAt = now,
                    updatedAt = now,
                ),
            ),
        )

        val baseTx = TransactionEntity(
            id = "tx-u1",
            operationId = "op-unique-1",
            type = TransactionType.EXPENSE,
            date = "2026-11-05",
            occurredAt = now,
            amountMinor = 1_000L,
            accountId = "acc-u",
            categoryId = LedgerRepository.SYSTEM_EXPENSE_OTHER_ID,
            occurrenceId = "occ-u",
            createdAt = now,
            updatedAt = now,
        )
        db.ledgerDao().insertTransactionsAbort(listOf(baseTx))

        // 1. operation_id 唯一约束
        var dupOpFailed = false
        try {
            db.ledgerDao().insertTransactionsAbort(
                listOf(baseTx.copy(id = "tx-u2", occurrenceId = null)),
            )
        } catch (_: SQLiteConstraintException) {
            dupOpFailed = true
        }
        assertTrue("Expected unique constraint on operation_id", dupOpFailed)

        // 2. occurrence_id 唯一约束
        var dupOccFailed = false
        try {
            db.ledgerDao().insertTransactionsAbort(
                listOf(baseTx.copy(id = "tx-u3", operationId = "op-unique-3")),
            )
        } catch (_: SQLiteConstraintException) {
            dupOccFailed = true
        }
        assertTrue("Expected unique constraint on occurrence_id", dupOccFailed)

        // 3. ForeignKey.RESTRICT：存在引用流水时禁止直接删除父账户
        var fkRestrictFailed = false
        try {
            db.ledgerDao().deleteAllAccounts()
        } catch (_: SQLiteConstraintException) {
            fkRestrictFailed = true
        }
        assertTrue("Expected ForeignKey.RESTRICT violation on accounts delete", fkRestrictFailed)
    }

    private suspend fun assertFailure(expectedSnippet: String, block: suspend () -> Unit) {
        var thrown: Throwable? = null
        try {
            block()
        } catch (t: Throwable) {
            thrown = t
        }
        assertNotNull("Expected exception containing '$expectedSnippet'", thrown)
        assertTrue(
            "Expected message containing '$expectedSnippet', got '${thrown?.message}'",
            thrown?.message?.contains(expectedSnippet) == true,
        )
    }
}

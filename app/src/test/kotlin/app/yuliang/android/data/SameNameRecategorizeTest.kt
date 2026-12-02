package app.yuliang.android.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.yuliang.android.data.db.YuliangDatabase
import app.yuliang.android.data.repository.LedgerRepository
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.TransactionType
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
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
class SameNameRecategorizeTest {

    private lateinit var db: YuliangDatabase
    private lateinit var repo: LedgerRepository
    private lateinit var epoch: String
    private val fixedClock = Clock.fixed(Instant.parse("2026-11-24T04:00:00Z"), ZoneOffset.UTC)

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = YuliangDatabase.createInMemory(context)
        repo = LedgerRepository(db, fixedClock)
        epoch = repo.ensureInitialized().epoch

        repo.saveAccount(
            LedgerRepository.SaveAccountCommand("bank", "银行卡", AccountType.BANK, "2026-11-01", 200_000L),
            epoch,
            "op-acc",
        )
        repo.saveCategory(
            LedgerRepository.SaveCategoryCommand("cat-other", "其他支出", CategoryKind.EXPENSE),
            epoch,
            "op-cat-other",
        )
        repo.saveCategory(
            LedgerRepository.SaveCategoryCommand("cat-coffee", "咖啡饮品", CategoryKind.EXPENSE),
            epoch,
            "op-cat-coffee",
        )
        repo.saveCategory(
            LedgerRepository.SaveCategoryCommand("cat-inc", "其他收入", CategoryKind.INCOME),
            epoch,
            "op-cat-inc",
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun batchRecategorizeUpdatesSameNameCounterpartyAndPreservesBalances() = runTest {
        repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-1",
                type = TransactionType.EXPENSE,
                date = "2026-11-10",
                amountMinor = 3_200L,
                accountId = "bank",
                categoryId = "cat-other",
                counterparty = "瑞幸咖啡",
            ),
            epoch,
            "op-tx-1",
        )
        repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-2",
                type = TransactionType.EXPENSE,
                date = "2026-11-15",
                amountMinor = 2_800L,
                accountId = "bank",
                categoryId = "cat-other",
                counterparty = "瑞幸咖啡",
            ),
            epoch,
            "op-tx-2",
        )
        repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-inc",
                type = TransactionType.INCOME,
                date = "2026-11-16",
                amountMinor = 1_000L,
                accountId = "bank",
                categoryId = "cat-inc",
                counterparty = "瑞幸咖啡",
            ),
            epoch,
            "op-tx-inc",
        )

        val balanceBefore = db.ledgerDao().computeAccountBalance("bank")
        val affected = repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-1",
                type = TransactionType.EXPENSE,
                date = "2026-11-10",
                amountMinor = 3_200L,
                accountId = "bank",
                categoryId = "cat-coffee",
                counterparty = "瑞幸咖啡",
                expectedRevision = 0,
                applyCategoryToSameName = true,
            ),
            epoch,
            "op-batch-1",
        )

        assertEquals(listOf("tx-1", "tx-2"), affected)
        assertEquals("cat-coffee", db.ledgerDao().getTransactionById("tx-1")?.categoryId)
        val updated2 = db.ledgerDao().getTransactionById("tx-2")!!
        assertEquals("cat-coffee", updated2.categoryId)
        assertEquals(1, updated2.revision)
        // 同名不同方向（收入）不被误改
        assertEquals("cat-inc", db.ledgerDao().getTransactionById("tx-inc")?.categoryId)
        // 余额丝毫不受影响
        assertEquals(balanceBefore, db.ledgerDao().computeAccountBalance("bank"))
    }

    @Test
    fun withoutBatchFlagOnlyTargetTransactionIsUpdated() = runTest {
        repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-a",
                type = TransactionType.EXPENSE,
                date = "2026-11-10",
                amountMinor = 1_500L,
                accountId = "bank",
                categoryId = "cat-other",
                note = "公司食堂",
            ),
            epoch,
            "op-tx-a",
        )
        repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-b",
                type = TransactionType.EXPENSE,
                date = "2026-11-12",
                amountMinor = 1_600L,
                accountId = "bank",
                categoryId = "cat-other",
                note = "公司食堂",
            ),
            epoch,
            "op-tx-b",
        )

        val single = repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-a",
                type = TransactionType.EXPENSE,
                date = "2026-11-10",
                amountMinor = 1_500L,
                accountId = "bank",
                categoryId = "cat-coffee",
                note = "公司食堂",
                expectedRevision = 0,
                applyCategoryToSameName = false,
            ),
            epoch,
            "op-single",
        )

        assertEquals(listOf("tx-a"), single)
        assertEquals("cat-coffee", db.ledgerDao().getTransactionById("tx-a")?.categoryId)
        assertEquals("cat-other", db.ledgerDao().getTransactionById("tx-b")?.categoryId)
    }

    @Test
    fun batchSelectionUpdatesOnlySelectedIdsAndIgnoresUnrelatedOrCrossDirectionIds() = runTest {
        repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-z1",
                type = TransactionType.EXPENSE,
                date = "2026-11-10",
                amountMinor = 1_500L,
                accountId = "bank",
                categoryId = "cat-other",
                counterparty = "张三",
            ),
            epoch,
            "op-z1",
        )
        repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-z2",
                type = TransactionType.EXPENSE,
                date = "2026-11-12",
                amountMinor = 1_800L,
                accountId = "bank",
                categoryId = "cat-other",
                counterparty = "张三",
            ),
            epoch,
            "op-z2",
        )
        repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-z3",
                type = TransactionType.EXPENSE,
                date = "2026-11-14",
                amountMinor = 100_000L,
                accountId = "bank",
                categoryId = "cat-other",
                counterparty = "张三",
                note = "房租转账",
            ),
            epoch,
            "op-z3",
        )
        repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-other-merchant",
                type = TransactionType.EXPENSE,
                date = "2026-11-15",
                amountMinor = 2_000L,
                accountId = "bank",
                categoryId = "cat-other",
                counterparty = "李四",
            ),
            epoch,
            "op-lisi",
        )

        // 用户仅勾选 tx-z2，剔除 tx-z3；即便恶意/误传入 tx-other-merchant，仓库也必须过滤掉
        val affected = repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-z1",
                type = TransactionType.EXPENSE,
                date = "2026-11-10",
                amountMinor = 1_500L,
                accountId = "bank",
                categoryId = "cat-coffee",
                counterparty = "张三",
                expectedRevision = 0,
                applyCategoryToSameName = true,
                sameNameBatchTxIds = listOf("tx-z2", "tx-other-merchant"),
            ),
            epoch,
            "op-batch-subset",
        )

        assertEquals(listOf("tx-z1", "tx-z2"), affected)
        assertEquals("cat-coffee", db.ledgerDao().getTransactionById("tx-z1")?.categoryId)
        assertEquals("cat-coffee", db.ledgerDao().getTransactionById("tx-z2")?.categoryId)
        // 被用户取消勾选的 tx-z3 与非同名 tx-other-merchant 保持原分类不变
        assertEquals("cat-other", db.ledgerDao().getTransactionById("tx-z3")?.categoryId)
        assertEquals("cat-other", db.ledgerDao().getTransactionById("tx-other-merchant")?.categoryId)
    }
}

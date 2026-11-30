package app.yuliang.android.data

import android.content.Context
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import app.yuliang.android.data.db.YuliangDatabase
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.android.data.repository.LedgerRepository
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.TransactionType
import app.yuliang.core.model.TxSource
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.seconds

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LargeLedgerBenchmarkTest {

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
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun benchmark50kTransactionsAnd20AccountsMeetsLatencyThresholds() = runTest(timeout = 60.seconds) {
        val accountCount = 20
        val totalTxCount = 50_000

        for (i in 0 until accountCount) {
            repo.saveAccount(
                LedgerRepository.SaveAccountCommand(
                    id = "acc-$i",
                    name = "压测账户$i",
                    type = AccountType.BANK,
                    openingDate = "2020-01-01",
                    openingBalanceMinor = 50_000_000L,
                ),
                epoch,
                "op-bench-acc-$i",
            )
        }
        repo.saveCategory(
            LedgerRepository.SaveCategoryCommand("cat-exp", "餐饮", CategoryKind.EXPENSE),
            epoch,
            "op-bench-cat-exp",
        )
        repo.saveCategory(
            LedgerRepository.SaveCategoryCommand("cat-inc", "工资", CategoryKind.INCOME),
            epoch,
            "op-bench-cat-inc",
        )

        val baseEpochMs = Instant.parse("2020-01-01T00:00:00Z").toEpochMilli()
        val dates = (0..2510).map { offset -> LedgerDate.addDays("2020-01-01", offset.toLong()) }

        val batch = ArrayList<TransactionEntity>(1_000)
        for (i in 0 until totalTxCount) {
            val date = dates[i % dates.size]
            val accIdx = i % accountCount
            val type = when {
                i % 10 == 0 -> TransactionType.TRANSFER
                i % 7 == 0 -> TransactionType.INCOME
                else -> TransactionType.EXPENSE
            }
            val occurredAt = baseEpochMs + i * 1_000L
            batch.add(
                TransactionEntity(
                    id = "bench-tx-$i",
                    operationId = "op-bench-tx-$i",
                    type = type,
                    date = date,
                    occurredAt = occurredAt,
                    amountMinor = 1_000L + (i % 500),
                    accountId = "acc-$accIdx",
                    toAccountId = if (type == TransactionType.TRANSFER) "acc-${(accIdx + 1) % accountCount}" else null,
                    categoryId = when (type) {
                        TransactionType.EXPENSE -> "cat-exp"
                        TransactionType.INCOME -> "cat-inc"
                        else -> null
                    },
                    note = "压测流水 #$i",
                    txSource = TxSource.MANUAL,
                    createdAt = occurredAt,
                    updatedAt = occurredAt,
                ),
            )
            if (batch.size == 1_000) {
                db.withTransaction {
                    db.ledgerDao().insertTransactionsAbort(batch)
                }
                batch.clear()
            }
        }
        if (batch.isNotEmpty()) {
            db.withTransaction {
                db.ledgerDao().insertTransactionsAbort(batch)
            }
            batch.clear()
        }

        val countCursor = db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM transactions")
        countCursor.use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(totalTxCount, c.getInt(0))
        }

        val pagePlan = explainQuery(
            "EXPLAIN QUERY PLAN SELECT * FROM transactions ORDER BY date DESC, occurred_at DESC LIMIT 40 OFFSET 0",
        )
        val balancePlan = explainQuery(
            "EXPLAIN QUERY PLAN SELECT a.opening_balance_minor + COALESCE((SELECT SUM(t.amount_minor) FROM transactions t WHERE t.account_id = 'acc-0'), 0) + COALESCE((SELECT SUM(t.amount_minor) FROM transactions t WHERE t.to_account_id = 'acc-0' AND t.type = 'TRANSFER'), 0) FROM accounts a WHERE a.id = 'acc-0' LIMIT 1",
        )
        println("[BENCHMARK] page_query_plan=$pagePlan")
        println("[BENCHMARK] balance_query_plan=$balancePlan")

        // 预热 1 次
        repo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "bench-warmup",
                type = TransactionType.EXPENSE,
                date = "2026-11-24",
                amountMinor = 1_200L,
                accountId = "acc-0",
                categoryId = "cat-exp",
                note = "预热单笔",
            ),
            epoch,
            "op-bench-warmup",
        )
        db.ledgerDao().getTransactionsPage(limit = 40, offset = 0)

        // 10 轮单笔保存计时
        val saveLatenciesMs = DoubleArray(10)
        for (round in 0 until 10) {
            val startNs = System.nanoTime()
            repo.saveTransaction(
                LedgerRepository.SaveTransactionCommand(
                    id = "bench-new-$round",
                    type = TransactionType.EXPENSE,
                    date = "2026-11-24",
                    amountMinor = 2_500L + round,
                    accountId = "acc-${round % accountCount}",
                    categoryId = "cat-exp",
                    note = "压测新增 $round",
                ),
                epoch,
                "op-bench-new-$round",
            )
            saveLatenciesMs[round] = (System.nanoTime() - startNs) / 1_000_000.0
        }

        // 10 轮首屏分页查询计时
        val pageLatenciesMs = DoubleArray(10)
        for (round in 0 until 10) {
            val startNs = System.nanoTime()
            val page = db.ledgerDao().getTransactionsPage(limit = 40, offset = 0)
            pageLatenciesMs[round] = (System.nanoTime() - startNs) / 1_000_000.0
            assertEquals(40, page.size)
            for (idx in 0 until page.lastIndex) {
                val cur = page[idx]
                val next = page[idx + 1]
                assertTrue(
                    cur.date > next.date || (cur.date == next.date && cur.occurredAt >= next.occurredAt),
                )
            }
        }

        val sortedSave = saveLatenciesMs.sorted()
        val sortedPage = pageLatenciesMs.sorted()
        val saveMedian = (sortedSave[4] + sortedSave[5]) / 2.0
        val pageMedian = (sortedPage[4] + sortedPage[5]) / 2.0
        val saveMax = sortedSave.last()
        val pageMax = sortedPage.last()

        println(
            "[BENCHMARK] accounts=$accountCount base_txs=$totalTxCount save_median_ms=${"%.2f".format(saveMedian)} save_max_ms=${"%.2f".format(saveMax)} page_median_ms=${"%.2f".format(pageMedian)} page_max_ms=${"%.2f".format(pageMax)}",
        )
        assertTrue("Save median ${saveMedian}ms exceeded 100ms threshold", saveMedian < 100.0)
        assertTrue("First-page median ${pageMedian}ms exceeded 200ms threshold", pageMedian < 200.0)
    }

    private fun explainQuery(sql: String): String {
        val rows = ArrayList<String>()
        db.openHelper.writableDatabase.query(sql).use { cursor ->
            while (cursor.moveToNext()) {
                val detailIdx = cursor.columnCount - 1
                rows.add(cursor.getString(detailIdx))
            }
        }
        return rows.joinToString(" | ")
    }
}

package app.yuliang.android.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.yuliang.android.data.db.YuliangDatabase
import app.yuliang.android.data.repository.ImportRepository
import app.yuliang.android.data.repository.LedgerRepository
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.CategoryKind
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.Charset
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImportRepositoryTest {

    private lateinit var db: YuliangDatabase
    private lateinit var ledgerRepo: LedgerRepository
    private lateinit var importRepo: ImportRepository
    private lateinit var epoch: String

    private val fixedClock = Clock.fixed(Instant.parse("2026-11-24T04:00:00Z"), ZoneOffset.UTC)

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = YuliangDatabase.createInMemory(context)
        ledgerRepo = LedgerRepository(db, fixedClock)
        importRepo = ImportRepository(db, ledgerRepo, fixedClock)
        epoch = ledgerRepo.ensureInitialized().epoch

        ledgerRepo.saveAccount(
            LedgerRepository.SaveAccountCommand(
                id = "acc-cmb",
                name = "招行卡",
                type = AccountType.BANK,
                openingDate = "2026-11-20",
                openingBalanceMinor = 100_000L,
                cardLast4 = "4321",
                institutionName = "招商银行",
            ),
            epoch,
            "op-acc-cmb",
        )
        ledgerRepo.saveAccount(
            LedgerRepository.SaveAccountCommand(
                id = "acc-wx",
                name = "微信零钱",
                type = AccountType.WALLET,
                openingDate = "2026-11-20",
                openingBalanceMinor = 20_000L,
            ),
            epoch,
            "op-acc-wx",
        )
        ledgerRepo.saveCategory(
            LedgerRepository.SaveCategoryCommand("cat-food", "餐饮", CategoryKind.EXPENSE),
            epoch,
            "op-cat-food",
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun routesRowsByPaymentInstrumentAdjustsEmptyAccountAndDeduplicatesReimports() = runTest {
        // 包含早于开户日 (2026-11-18 < 2026-11-20) 的记录，以及分别命中招行 4321、未知渠道回落默认、餐饮分类
        val alipayCsv = """
            交易时间,交易分类,交易对方,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,备注
            2026-11-18 12:00:00,餐饮美食,瑞幸咖啡,拿铁,支出,19.90,招商银行储蓄卡(4321),交易成功,202611180001	,
            2026-11-21 18:00:00,日用百货,便利店,水,支出,5.00,未知渠道,交易成功,202611210002	,
        """.trimIndent().toByteArray(Charset.forName("GBK"))

        val preview = importRepo.previewImport(alipayCsv, defaultAccountId = "acc-wx")
        assertEquals(2, preview.importableCount)
        assertEquals("acc-cmb", preview.lines[0].targetAccountId)
        assertEquals("cat-food", preview.lines[0].targetCategoryId)
        assertEquals("acc-wx", preview.lines[1].targetAccountId)
        assertEquals("2026-11-18", preview.openingDateAdjustments["acc-cmb"])

        val res1 = importRepo.commitImport(
            preview = preview,
            adjustEmptyAccountOpeningDate = true,
            expectedEpoch = epoch,
            operationId = "op-imp-1",
        )
        assertEquals(2, res1.insertedCount)
        assertEquals(1, res1.adjustedAccountCount)
        assertEquals("2026-11-18", db.ledgerDao().getAccountById("acc-cmb")!!.openingDate)
        assertEquals(98_010L, db.ledgerDao().computeAccountBalance("acc-cmb"))
        assertEquals(19_500L, db.ledgerDao().computeAccountBalance("acc-wx"))

        // 重复导入同一文件：预览识别 2 条重复，提交新增 0 条且余额不变
        val preview2 = importRepo.previewImport(alipayCsv, defaultAccountId = "acc-wx")
        assertEquals(2, preview2.duplicateCount)
        assertEquals(0, preview2.importableCount)

        val res2 = importRepo.commitImport(
            preview = preview2,
            adjustEmptyAccountOpeningDate = true,
            expectedEpoch = epoch,
            operationId = "op-imp-2",
        )
        assertEquals(0, res2.insertedCount)
        assertEquals(98_010L, db.ledgerDao().computeAccountBalance("acc-cmb"))
        assertEquals(19_500L, db.ledgerDao().computeAccountBalance("acc-wx"))
    }

    @Test
    fun wechatAndAlipayNamespacesDoNotCollideOnSameTradeNo() = runTest {
        val wxCsv = """
            微信支付账单明细
            交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,备注
            2026-11-21 10:00:00,商户消费,麦当劳,汉堡,支出,¥25.00,零钱,支付成功,SAME_ID_999,/
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val aliCsv = """
            交易时间,交易分类,交易对方,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,备注
            2026-11-21 11:00:00,餐饮美食,星巴克,咖啡,支出,30.00,账户余额,交易成功,SAME_ID_999,
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val p1 = importRepo.previewImport(wxCsv, "acc-wx")
        val p2 = importRepo.previewImport(aliCsv, "acc-wx")
        importRepo.commitImport(p1, false, epoch, "op-wx")
        importRepo.commitImport(p2, false, epoch, "op-ali")

        assertEquals(2, db.ledgerDao().getAllTransactions().size)
        assertEquals(14_500L, db.ledgerDao().computeAccountBalance("acc-wx"))
    }

    @Test
    fun disablingAdjustEmptyAccountOpeningDateUpdatesEffectiveImportableAndMatchesCommit() = runTest {
        // acc-cmb 开户日 2026-11-20 且尚无流水；2026-11-18 记录需前移开户日，2026-11-21 记录无需前移
        val alipayCsv = """
            交易时间,交易分类,交易对方,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,备注
            2026-11-18 12:00:00,餐饮美食,瑞幸咖啡,拿铁,支出,19.90,招商银行储蓄卡(4321),交易成功,202611180009	,
            2026-11-21 18:00:00,日用百货,便利店,水,支出,5.00,未知渠道,交易成功,202611210010	,
        """.trimIndent().toByteArray(Charset.forName("GBK"))

        val preview = importRepo.previewImport(alipayCsv, defaultAccountId = "acc-wx")
        assertEquals(2, preview.effectiveImportableCount(adjustEmptyAccountOpeningDate = true))
        assertEquals(0, preview.effectiveBlockedOpeningCount(adjustEmptyAccountOpeningDate = true))
        assertEquals(1, preview.effectiveImportableCount(adjustEmptyAccountOpeningDate = false))
        assertEquals(1, preview.effectiveBlockedOpeningCount(adjustEmptyAccountOpeningDate = false))
        assertEquals(1, preview.unadjustedOpeningCount(adjustEmptyAccountOpeningDate = false))

        val res = importRepo.commitImport(
            preview = preview,
            adjustEmptyAccountOpeningDate = false,
            expectedEpoch = epoch,
            operationId = "op-imp-no-adjust",
        )
        assertEquals(1, res.insertedCount)
        assertEquals(0, res.adjustedAccountCount)
        assertEquals("2026-11-20", db.ledgerDao().getAccountById("acc-cmb")!!.openingDate)
        assertEquals(19_500L, db.ledgerDao().computeAccountBalance("acc-wx"))
    }
}

package app.yuliang.android.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.yuliang.android.data.db.YuliangDatabase
import app.yuliang.android.data.db.entity.CaptureTraceEntity
import app.yuliang.android.data.db.entity.CapturedEventEntity
import app.yuliang.android.data.db.entity.MerchantRuleEntity
import app.yuliang.android.data.prefs.CapturePreferences
import app.yuliang.android.data.prefs.CaptureSettings
import app.yuliang.android.data.repository.CaptureIngestAction
import app.yuliang.android.data.repository.CaptureIngestConfig
import app.yuliang.android.data.repository.CaptureRepository
import app.yuliang.android.data.repository.ImportRepository
import app.yuliang.android.data.repository.LedgerRepository
import app.yuliang.core.budget.BudgetShare
import app.yuliang.core.capture.AccessibilityNodeSnapshot
import app.yuliang.core.capture.AccessibilityScreenSnapshot
import app.yuliang.core.capture.NotificationInput
import app.yuliang.core.capture.SmsInput
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.BudgetMode
import app.yuliang.core.model.CaptureChannel
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.PendingStatus
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.TraceOutcome
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import app.yuliang.core.model.TxSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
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
import java.io.ByteArrayOutputStream
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CaptureRepositoryTest {

    private class MutableClock(private var current: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = current
        fun advanceMillis(delta: Long) {
            current = current.plusMillis(delta)
        }
    }

    private lateinit var db: YuliangDatabase
    private lateinit var clock: MutableClock
    private lateinit var ledgerRepo: LedgerRepository
    private lateinit var captureRepo: CaptureRepository
    private lateinit var importRepo: ImportRepository
    private lateinit var epoch: String

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = YuliangDatabase.createInMemory(context)
        // 2026-11-24 12:00:00 Asia/Shanghai (UTC 04:00)
        clock = MutableClock(Instant.parse("2026-11-24T04:00:00Z"))
        ledgerRepo = LedgerRepository(db, clock)
        captureRepo = CaptureRepository(db, ledgerRepo, clock)
        importRepo = ImportRepository(db, ledgerRepo, clock)
        epoch = ledgerRepo.ensureInitialized().epoch

        ledgerRepo.configureLedger(
            LedgerRepository.LedgerConfigCommand(
                timeZone = "Asia/Shanghai",
                accountingCycleStartDay = 1,
                budgetMode = BudgetMode.MONTHLY,
                monthlyBudgetMinor = 300_000L,
                dailyBudgetMinor = 0L,
            ),
            epoch,
            "op-cfg",
        )
        ledgerRepo.saveAccount(
            LedgerRepository.SaveAccountCommand(
                id = "acc-cmb",
                name = "招行卡",
                type = AccountType.BANK,
                openingDate = "2026-11-01",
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
                openingDate = "2026-11-01",
                openingBalanceMinor = 50_000L,
            ),
            epoch,
            "op-acc-wx",
        )
        ledgerRepo.saveCategory(
            LedgerRepository.SaveCategoryCommand("cat-food", "餐饮", CategoryKind.EXPENSE),
            epoch,
            "op-cat-food",
        )
        ledgerRepo.saveCategory(
            LedgerRepository.SaveCategoryCommand("cat-shop", "购物", CategoryKind.EXPENSE),
            epoch,
            "op-cat-shop",
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun fusion180sFieldLocksConfirmAndMerchantRuleLearning() = runTest {
        val t0 = clock.millis()
        val r1 = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向瑞幸咖啡付款¥22.00",
                postedAtMillis = t0,
                notificationKey = "wx-101",
            ),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        assertEquals(CaptureIngestAction.CREATED_PENDING, r1.action)
        assertEquals(PendingStatus.PENDING, r1.status)
        assertEquals(1, captureRepo.observeUnresolvedCount().first())

        // 用户手动锁定分类为“购物”
        captureRepo.updatePendingDraft(
            pendingId = r1.pendingId!!,
            suggestedCategoryId = "cat-shop",
        )

        // 90 秒后招商银行尾号 4321 通知到达 -> 融合为 1 条、补全招行账户，但保留用户锁定的分类 cat-shop
        clock.advanceMillis(90_000L)
        val r2 = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "cmb.pb",
                title = "招商银行动账提醒",
                text = "您尾号4321储蓄卡快捷支付支出22.00元",
                postedAtMillis = clock.millis(),
                notificationKey = "cmb-101",
            ),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        assertEquals(CaptureIngestAction.MERGED, r2.action)
        assertEquals(r1.pendingId, r2.pendingId)
        assertEquals(1, captureRepo.observeActivePending().first().size)

        val mergedPending = db.captureDao().getPendingById(r1.pendingId!!)!!
        assertEquals("瑞幸咖啡", mergedPending.counterparty)
        assertEquals("acc-cmb", mergedPending.suggestedAccountId)
        assertEquals("cat-shop", mergedPending.suggestedCategoryId)

        // 确认入账 -> 写入正式流水 + 学习商户规则
        val txId = captureRepo.confirmPending(
            pendingId = mergedPending.id,
            expectedEpoch = epoch,
            operationId = "op-confirm-1",
        )
        val tx = db.ledgerDao().getTransactionById(txId)!!
        assertEquals(2_200L, tx.amountMinor)
        assertEquals("acc-cmb", tx.accountId)
        assertEquals("cat-shop", tx.categoryId)
        assertEquals(TxSource.CAPTURE_NOTIFICATION, tx.txSource)
        assertEquals(97_800L, db.ledgerDao().computeAccountBalance("acc-cmb"))

        val rule = db.captureDao().findMerchantRule("瑞幸咖啡", TransactionType.EXPENSE)!!
        assertEquals("cat-shop", rule.categoryId)
        assertEquals(1, rule.hits)

        // 再来一笔同商户通知，自动命中学习规则 cat-shop，再次确认 hits 递增为 2
        clock.advanceMillis(300_000L)
        val r3 = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向瑞幸咖啡（朝阳门店）付款¥18.00，付款方式：零钱",
                postedAtMillis = clock.millis(),
                notificationKey = "wx-102",
            ),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        val pending2 = db.captureDao().getPendingById(r3.pendingId!!)!!
        assertEquals("cat-shop", pending2.suggestedCategoryId)
        captureRepo.confirmPending(pending2.id, expectedEpoch = epoch, operationId = "op-confirm-2")
        assertEquals(2, db.captureDao().findMerchantRule("瑞幸咖啡", TransactionType.EXPENSE)!!.hits)
    }

    @Test
    fun batchConfirmSkipsAskAndRefundPending() = runTest {
        val t0 = clock.millis()
        // 1. 普通 PENDING
        val p1 = captureRepo.ingestNotification(
            NotificationInput("com.tencent.mm", "微信支付", "微信支付凭证：向便利店付款¥10.00，付款方式：零钱", "", t0, "k1"),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        // 2. 微信红包 -> ASK
        val pAsk = captureRepo.ingestNotification(
            NotificationInput("com.tencent.mm", "微信支付", "领取了王五的微信红包，8.88元已存入零钱", "", t0 + 10_000L, "k2"),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        // 3. 支付宝退款 -> REFUND_PENDING
        val pRefund = captureRepo.ingestNotification(
            NotificationInput("com.eg.android.AlipayGphone", "退款成功", "收到一笔退款¥50.00", "", t0 + 20_000L, "k3"),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )

        assertEquals(PendingStatus.ASK, pAsk.status)
        assertEquals(PendingStatus.REFUND_PENDING, pRefund.status)

        val batch = captureRepo.batchConfirmPending(expectedEpoch = epoch, operationId = "op-batch-1")
        assertEquals(1, batch.confirmedCount)
        assertEquals(1, batch.skippedAskCount)
        assertEquals(1, batch.skippedRefundCount)
        assertEquals(1, batch.createdTxIds.size)

        assertEquals(PendingStatus.CONFIRMED, db.captureDao().getPendingById(p1.pendingId!!)!!.status)
        assertEquals(PendingStatus.ASK, db.captureDao().getPendingById(pAsk.pendingId!!)!!.status)
        assertEquals(PendingStatus.REFUND_PENDING, db.captureDao().getPendingById(pRefund.pendingId!!)!!.status)
        assertEquals(49_000L, db.ledgerDao().computeAccountBalance("acc-wx"))
    }

    @Test
    fun pairRefundReleasesBudgetShareAndMarksPartialThenFullRefund() = runTest {
        // 先记一笔 100.00 元的购物支出
        ledgerRepo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = "tx-orig-exp",
                type = TransactionType.EXPENSE,
                date = "2026-11-24",
                occurredAt = clock.millis() - 3_600_000L,
                amountMinor = 10_000L,
                accountId = "acc-wx",
                categoryId = "cat-shop",
                counterparty = "淘宝商家",
            ),
            epoch,
            "op-orig-exp",
        )
        assertEquals(40_000L, db.ledgerDao().computeAccountBalance("acc-wx"))

        // 1. 先退 30.00 元 -> 部分退款
        val rPart = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "退款到账：淘宝商家已退款¥30.00至零钱",
                postedAtMillis = clock.millis(),
                notificationKey = "ref-1",
            ),
            CaptureIngestConfig(autoPostEnabled = true, defaultAccountId = "acc-wx"),
        )
        assertEquals(PendingStatus.REFUND_PENDING, rPart.status)
        val candidates = captureRepo.findRefundCandidates(rPart.pendingId!!)
        assertTrue(candidates.any { it.id == "tx-orig-exp" })

        val refTx1Id = captureRepo.pairRefundPending(
            pendingId = rPart.pendingId!!,
            originalExpenseTxId = "tx-orig-exp",
            expectedEpoch = epoch,
            operationId = "op-pair-1",
        )
        val origAfterPartial = db.ledgerDao().getTransactionById("tx-orig-exp")!!
        assertEquals(RefundMark.PARTIAL_REFUNDED_EXPENSE, origAfterPartial.refundMark)
        assertEquals(RefundMark.REFUND_INCOME, db.ledgerDao().getTransactionById(refTx1Id)!!.refundMark)
        assertEquals(43_000L, db.ledgerDao().computeAccountBalance("acc-wx"))
        assertEquals(7_000L, summarizeCurrentBudgetExpense())

        // 2. 再退剩余 70.00 元 -> 全额退款，预算占用释放至 0
        clock.advanceMillis(60_000L)
        val rFull = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "退款到账：淘宝商家已退款¥70.00至零钱",
                postedAtMillis = clock.millis(),
                notificationKey = "ref-2",
            ),
            CaptureIngestConfig(autoPostEnabled = true, defaultAccountId = "acc-wx"),
        )
        captureRepo.pairRefundPending(
            pendingId = rFull.pendingId!!,
            originalExpenseTxId = "tx-orig-exp",
            expectedEpoch = epoch,
            operationId = "op-pair-2",
        )
        assertEquals(RefundMark.REFUNDED_EXPENSE, db.ledgerDao().getTransactionById("tx-orig-exp")!!.refundMark)
        assertEquals(50_000L, db.ledgerDao().computeAccountBalance("acc-wx"))
        assertEquals(0L, summarizeCurrentBudgetExpense())
    }

    @Test
    fun autoPostAndUndoAutoCapturedRestoresBalanceAndDeletesTransaction() = runTest {
        val autoRes = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向星巴克付款¥36.00，付款方式：招商银行储蓄卡(4321)",
                postedAtMillis = clock.millis(),
                notificationKey = "auto-1",
            ),
            CaptureIngestConfig(autoPostEnabled = true, defaultAccountId = "acc-wx"),
        )
        assertEquals(CaptureIngestAction.AUTO_POSTED, autoRes.action)
        assertNotNull(autoRes.linkedTxId)
        assertEquals(96_400L, db.ledgerDao().computeAccountBalance("acc-cmb"))

        captureRepo.undoAutoCaptured(
            pendingId = autoRes.pendingId!!,
            expectedEpoch = epoch,
            operationId = "op-undo-auto",
        )
        assertNull(db.ledgerDao().getTransactionById(autoRes.linkedTxId!!))
        assertEquals(PendingStatus.DISCARDED, db.captureDao().getPendingById(autoRes.pendingId!!)!!.status)
        assertEquals(100_000L, db.ledgerDao().computeAccountBalance("acc-cmb"))
    }

    @Test
    fun crossSourceReconciliationMatchesWechatXlsxAndAlipayCsvWithoutDoubleCounting() = runTest {
        // 自动捕获一笔 2026-11-20 12:00:00 瑞幸咖啡 ¥19.90 支出（Asia/Shanghai 12:00 = 2026-11-20T04:00:00Z）
        val wxTxInstant = Instant.parse("2026-11-20T04:00:00Z")
        clock = MutableClock(wxTxInstant)
        ledgerRepo = LedgerRepository(db, clock)
        captureRepo = CaptureRepository(db, ledgerRepo, clock)
        importRepo = ImportRepository(db, ledgerRepo, clock)

        val autoRes = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向瑞幸咖啡付款¥19.90，付款方式：招商银行储蓄卡(4321)",
                postedAtMillis = wxTxInstant.toEpochMilli(),
                notificationKey = "cap-wx-xlsx",
            ),
            CaptureIngestConfig(autoPostEnabled = true, defaultAccountId = "acc-wx"),
        )
        assertEquals(CaptureIngestAction.AUTO_POSTED, autoRes.action)
        val capTxId = autoRes.linkedTxId!!
        assertEquals(98_010L, db.ledgerDao().computeAccountBalance("acc-cmb"))

        // 构造包含同一笔消费的微信官方 XLSX 账单（46346.5 = 2026-11-20 12:00:00）
        val xlsxBytes = buildMinimalXlsx(
            sharedStrings = listOf(
                "微信支付账单明细",
                "交易时间", "交易类型", "交易对方", "商品", "收/支", "金额(元)", "支付方式", "当前状态", "交易单号", "备注",
                "商户消费", "瑞幸咖啡", "拿铁", "支出", "¥19.90", "招商银行储蓄卡(4321)", "支付成功", "wx_official_9001", "/",
            ),
            rows = listOf(
                listOf("s:0"),
                listOf("s:1", "s:2", "s:3", "s:4", "s:5", "s:6", "s:7", "s:8", "s:9", "s:10"),
                listOf("n:46346.5", "s:11", "s:12", "s:13", "s:14", "s:15", "s:16", "s:17", "s:18", "s:19"),
            ),
        )

        val preview = importRepo.previewImport(xlsxBytes, defaultAccountId = "acc-wx")
        assertEquals(1, preview.totalParsedCount)
        assertEquals(1, preview.duplicateCount)
        assertEquals(1, preview.crossSourceReconciledCount)
        assertEquals(0, preview.importableCount)
        assertEquals(capTxId, preview.lines.single().matchedCaptureTxId)

        val commitRes = importRepo.commitImport(
            preview = preview,
            adjustEmptyAccountOpeningDate = false,
            expectedEpoch = epoch,
            operationId = "op-reconcile-xlsx",
        )
        assertEquals(0, commitRes.insertedCount)
        assertEquals(1, commitRes.reconciledCaptureCount)
        assertEquals("WX:wx_official_9001", db.ledgerDao().getTransactionById(capTxId)!!.externalId)
        assertEquals(98_010L, db.ledgerDao().computeAccountBalance("acc-cmb"))

        // 再次导入同一个 XLSX：直接命中 WX:wx_official_9001 去重，既不新增也不重复回填
        val preview2 = importRepo.previewImport(xlsxBytes, defaultAccountId = "acc-wx")
        assertEquals(1, preview2.duplicateCount)
        assertEquals(0, preview2.crossSourceReconciledCount)
        val commitRes2 = importRepo.commitImport(preview2, false, epoch, "op-reconcile-xlsx-2")
        assertEquals(0, commitRes2.insertedCount)
        assertEquals(0, commitRes2.reconciledCaptureCount)
        assertEquals(1, db.ledgerDao().getAllTransactions().size)
    }

    @Test
    fun daoRetentionCapsForRawEventsTracesAndMerchantRulesLru() = runTest {
        val now = clock.millis()
        val oldTime = now - CaptureRepository.RAW_EVENT_RETENTION_MILLIS - 1_000L
        db.captureDao().insertCapturedEvent(
            CapturedEventEntity(
                channel = CaptureChannel.NOTIFICATION,
                packageName = "com.tencent.mm",
                text = "expired",
                eventTime = oldTime,
                receivedAt = oldTime,
            ),
        )
        // 触发一次支持包的噪声事件以执行 7 天过期清理
        captureRepo.ingestNotification(
            NotificationInput("com.tencent.mm", "微信支付", "验证码123456", "", now, "otp"),
            CaptureIngestConfig(recordRawEvents = true),
        )
        val remainingEvents = db.captureDao().getRecentCapturedEvents()
        assertEquals(1, remainingEvents.size)
        assertEquals("验证码123456", remainingEvents.single().text)

        // 插入 1005 条 trace 裁剪至 1000 条
        for (i in 1..1005) {
            db.captureDao().insertCaptureTrace(
                CaptureTraceEntity(
                    channel = CaptureChannel.NOTIFICATION,
                    packageName = "com.tencent.mm",
                    dedupKey = "k$i",
                    outcome = TraceOutcome.PENDING,
                    createdAt = now + i,
                ),
            )
        }
        db.captureDao().trimCaptureTracesToLimit(CaptureRepository.MAX_CAPTURE_TRACES)
        assertEquals(1000, db.captureDao().countCaptureTraces())

        // 插入 505 条 merchant_rules 按 LRU 裁剪至 500 条（最老的 5 条被淘汰）
        val rules = (1..505).map { idx ->
            MerchantRuleEntity(
                matchKey = "m_$idx",
                txType = TransactionType.EXPENSE,
                categoryId = "cat-food",
                hits = 1,
                updatedAt = now + idx,
            )
        }
        db.captureDao().upsertMerchantRules(rules)
        db.captureDao().trimMerchantRulesLru(CaptureRepository.MAX_MERCHANT_RULES)
        assertEquals(500, db.captureDao().countMerchantRules())
        assertNull(db.captureDao().findMerchantRule("m_1", TransactionType.EXPENSE))
        assertNotNull(db.captureDao().findMerchantRule("m_505", TransactionType.EXPENSE))
    }

    @Test
    fun reusedNotificationSlotBlocks3sRepostAllows60sAnd120sConsecutivePaymentsAndMergesCrossPackage() = runTest {
        val sharedSlotKey = "0|com.tencent.mm|wx_pay_slot"
        val t0 = clock.millis()

        // 第 1 笔 ¥0.01
        val r1 = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向便利店付款¥0.01",
                postedAtMillis = t0,
                notificationKey = sharedSlotKey,
            ),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        assertEquals(CaptureIngestAction.CREATED_PENDING, r1.action)

        // 3 秒后同槽位重推 -> 防重跳过
        clock.advanceMillis(3_000L)
        val rRepost = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向便利店付款¥0.01",
                postedAtMillis = clock.millis(),
                notificationKey = sharedSlotKey,
            ),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        assertEquals(CaptureIngestAction.SKIPPED_DUPLICATE, rRepost.action)
        assertEquals(1, captureRepo.observeActivePending().first().size)

        // 60 秒后复用同槽位连付第 2 笔 ¥0.01 -> 独立入队
        clock.advanceMillis(57_000L)
        val r2 = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向便利店付款¥0.01",
                postedAtMillis = clock.millis(),
                notificationKey = sharedSlotKey,
            ),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        assertEquals(CaptureIngestAction.CREATED_PENDING, r2.action)
        assertEquals(2, captureRepo.observeActivePending().first().size)

        // 120 秒后复用同槽位连付第 3 笔 ¥0.01 -> 独立入队
        clock.advanceMillis(60_000L)
        val r3 = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向便利店付款¥0.01",
                postedAtMillis = clock.millis(),
                notificationKey = sharedSlotKey,
            ),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        assertEquals(CaptureIngestAction.CREATED_PENDING, r3.action)
        assertEquals(3, captureRepo.observeActivePending().first().size)

        // 随后招行 App 推送在 180s 内到达 -> 正常跨包名融合进已有记录，不新增第 4 条
        clock.advanceMillis(10_000L)
        val rBank = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "cmb.pb",
                title = "招商银行动账提醒",
                text = "您尾号4321储蓄卡快捷支付支出0.01元",
                postedAtMillis = clock.millis(),
                notificationKey = "cmb-slot-1",
            ),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        assertEquals(CaptureIngestAction.MERGED, rBank.action)
        assertEquals(3, captureRepo.observeActivePending().first().size)
    }

    @Test
    fun accessibilitySmsAndNotificationTriChannelFusionAndPrivacyEventGuard() = runTest {
        val t0 = clock.millis()

        // 0. 隐私保护验证：无障碍普通聊天页与验证码短信绝不能写入 captured_events
        val ignoredA11y = captureRepo.ingestAccessibility(
            AccessibilityScreenSnapshot(
                packageName = "com.tencent.mm",
                capturedAtMillis = t0,
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "张三"),
                    AccessibilityNodeSnapshot(text = "今天晚饭AA转你50元"),
                ),
            ),
            CaptureIngestConfig(recordRawEvents = true),
        )
        assertEquals(CaptureIngestAction.IGNORED, ignoredA11y.action)

        val ignoredOtpSms = captureRepo.ingestSms(
            SmsInput(
                sender = "95555",
                body = "【招商银行】您的验证码是123456，请勿告知他人，支付金额50.00元。",
                receivedAtMillis = t0,
            ),
            CaptureIngestConfig(recordRawEvents = true),
        )
        assertEquals(CaptureIngestAction.IGNORED, ignoredOtpSms.action)
        assertEquals(0, db.captureDao().countCapturedEvents())

        // 1. 微信无障碍支付成功页首捕（¥42.00 瑞幸咖啡）
        val a11yRes = captureRepo.ingestAccessibility(
            AccessibilityScreenSnapshot(
                packageName = "com.tencent.mm",
                windowClassName = "WalletPaidOrderUI",
                capturedAtMillis = t0,
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "支付成功", visibleToUser = false),
                    AccessibilityNodeSnapshot(contentDescription = "瑞幸咖啡", visibleToUser = false),
                    AccessibilityNodeSnapshot(text = "¥42.00", visibleToUser = false),
                ),
            ),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        assertEquals(CaptureIngestAction.CREATED_PENDING, a11yRes.action)
        assertEquals(1, captureRepo.observeActivePending().first().size)

        // 2. 12 秒后无障碍同页重绘 -> 跳过
        clock.advanceMillis(12_000L)
        val a11yRepaint = captureRepo.ingestAccessibility(
            AccessibilityScreenSnapshot(
                packageName = "com.tencent.mm",
                windowClassName = "WalletPaidOrderUI",
                capturedAtMillis = clock.millis(),
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "支付成功"),
                    AccessibilityNodeSnapshot(text = "瑞幸咖啡"),
                    AccessibilityNodeSnapshot(text = "¥42.00"),
                ),
            ),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        assertEquals(CaptureIngestAction.SKIPPED_DUPLICATE, a11yRepaint.action)

        // 3. 30 秒后微信通知到达 + 60 秒后招行短信到达 -> 三通道归并成 1 条且自动补全招行卡账户 acc-cmb
        clock.advanceMillis(18_000L)
        val wxNotifRes = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向瑞幸咖啡付款¥42.00，付款方式：招商银行储蓄卡(4321)",
                postedAtMillis = clock.millis(),
                notificationKey = "wx-tri-1",
            ),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        assertEquals(CaptureIngestAction.MERGED, wxNotifRes.action)
        assertEquals(a11yRes.pendingId, wxNotifRes.pendingId)

        clock.advanceMillis(30_000L)
        val smsRes = captureRepo.ingestSms(
            SmsInput(
                sender = "95555",
                body = "【招商银行】您尾号4321储蓄卡快捷支付支出人民币42.00元（财付通-瑞幸咖啡），当前余额99000.00元。",
                receivedAtMillis = clock.millis(),
            ),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        assertEquals(CaptureIngestAction.MERGED, smsRes.action)
        assertEquals(a11yRes.pendingId, smsRes.pendingId)
        assertEquals(1, captureRepo.observeActivePending().first().size)

        val merged = captureRepo.getPendingById(a11yRes.pendingId!!)!!
        assertEquals("acc-cmb", merged.suggestedAccountId)
        assertEquals("cat-food", merged.suggestedCategoryId)
        assertTrue(merged.bankEventKey.isNotBlank())

        val txId = captureRepo.confirmPending(
            pendingId = merged.id,
            expectedEpoch = epoch,
            operationId = "op-tri-confirm",
        )
        val savedTx = db.ledgerDao().getTransactionById(txId)!!
        assertEquals(TxSource.CAPTURE_A11Y, savedTx.txSource)
        assertEquals("acc-cmb", savedTx.accountId)
        assertEquals(95_800L, db.ledgerDao().computeAccountBalance("acc-cmb"))

        // 4. 微信好友私聊发起转账与自己收款（收款进 ASK，一键确认自动跳过）
        clock.advanceMillis(300_000L)
        val transferOutRes = captureRepo.ingestAccessibility(
            AccessibilityScreenSnapshot(
                packageName = "com.tencent.mm",
                windowClassName = "RemittanceResultNewUI",
                capturedAtMillis = clock.millis(),
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "待朋友收款"),
                    AccessibilityNodeSnapshot(text = "向小明转账"),
                    AccessibilityNodeSnapshot(text = "¥15.00"),
                ),
            ),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        assertEquals(PendingStatus.PENDING, transferOutRes.status)

        clock.advanceMillis(20_000L)
        val transferInRes = captureRepo.ingestAccessibility(
            AccessibilityScreenSnapshot(
                packageName = "com.tencent.mm",
                windowClassName = "RemittanceDetailUI",
                capturedAtMillis = clock.millis(),
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "已收钱"),
                    AccessibilityNodeSnapshot(text = "收到小红的转账"),
                    AccessibilityNodeSnapshot(text = "¥66.00"),
                    AccessibilityNodeSnapshot(text = "已存入零钱"),
                ),
            ),
            CaptureIngestConfig(autoPostEnabled = true, defaultAccountId = "acc-wx"),
        )
        assertEquals(PendingStatus.ASK, transferInRes.status)

        val batch = captureRepo.batchConfirmPending(expectedEpoch = epoch, operationId = "op-tri-batch")
        assertEquals(1, batch.confirmedCount)
        assertEquals(1, batch.skippedAskCount)
        assertEquals(PendingStatus.ASK, captureRepo.getPendingById(transferInRes.pendingId!!)!!.status)
        assertEquals(48_500L, db.ledgerDao().computeAccountBalance("acc-wx"))
    }

    @Test
    fun concurrentMultiChannelIngestSerializesWithoutDuplicateAndUndoConfirmedDiscardsPending() = runTest {
        val t0 = clock.millis()
        val (a11yRes, notifRes) = coroutineScope {
            val d1 = async(Dispatchers.Default) {
                captureRepo.ingestAccessibility(
                    AccessibilityScreenSnapshot(
                        packageName = "com.tencent.mm",
                        windowClassName = "WalletPaidOrderUI",
                        capturedAtMillis = t0,
                        nodes = listOf(
                            AccessibilityNodeSnapshot(text = "支付成功"),
                            AccessibilityNodeSnapshot(text = "星巴克"),
                            AccessibilityNodeSnapshot(text = "¥38.00"),
                        ),
                    ),
                    CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
                )
            }
            val d2 = async(Dispatchers.Default) {
                captureRepo.ingestNotification(
                    NotificationInput(
                        packageName = "com.tencent.mm",
                        title = "微信支付",
                        text = "微信支付凭证：向星巴克付款¥38.00，付款方式：招商银行储蓄卡(4321)",
                        postedAtMillis = t0,
                        notificationKey = "wx-conc-1",
                    ),
                    CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
                )
            }
            d1.await() to d2.await()
        }

        // 并发双通道到达后，经 ingestMutex 串行化：必然一次 CREATED_PENDING + 一次 MERGED，总待确认数严格为 1
        assertEquals(1, captureRepo.observeActivePending().first().size)
        val actions = setOf(a11yRes.action, notifRes.action)
        assertEquals(setOf(CaptureIngestAction.CREATED_PENDING, CaptureIngestAction.MERGED), actions)

        val pendingId = a11yRes.pendingId!!
        assertEquals(notifRes.pendingId, pendingId)

        // 确认入账后再使用 undoConfirmedPending 撤销（模拟悬浮卡倒计时自动确认后撤销）
        val txId = captureRepo.confirmPending(
            pendingId = pendingId,
            expectedEpoch = epoch,
            operationId = "op-conc-confirm",
        )
        assertEquals(96_200L, db.ledgerDao().computeAccountBalance("acc-cmb"))

        captureRepo.undoConfirmedPending(
            pendingId = pendingId,
            expectedEpoch = epoch,
            operationId = "op-conc-undo",
        )
        assertNull(db.ledgerDao().getTransactionById(txId))
        assertEquals(100_000L, db.ledgerDao().computeAccountBalance("acc-cmb"))
        val afterUndo = captureRepo.getPendingById(pendingId)!!
        assertEquals(PendingStatus.DISCARDED, afterUndo.status)
        assertNull(afterUndo.linkedTxId)
    }

    @Test
    fun floatingCountdownAutoConfirmMarksAutoWithoutPollutingMerchantRuleAndAllows180sFusionAndUndo() = runTest {
        val t0 = clock.millis()
        val created = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向星巴克付款¥32.00",
                postedAtMillis = t0,
                notificationKey = "wx-auto-countdown-1",
            ),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        assertEquals(CaptureIngestAction.CREATED_PENDING, created.action)
        val pendingId = created.pendingId!!

        // 模拟悬浮确认卡倒计时自动确认：标记 AUTO、不写入 merchant_rules、记录 AUTO_ENTRY 溯源
        val txId = captureRepo.confirmPending(
            pendingId = pendingId,
            expectedEpoch = epoch,
            operationId = "op-float-auto-1",
            learnMerchantRule = false,
            markAsAutoConfirmed = true,
            recordAutoTrace = true,
        )

        val afterConfirm = captureRepo.getPendingById(pendingId)!!
        assertEquals(PendingStatus.AUTO, afterConfirm.status)
        assertEquals(txId, afterConfirm.linkedTxId)
        assertTrue(captureRepo.observeActivePending().first().none { it.id == pendingId })
        assertTrue(captureRepo.observeRecentAutoPending().first().any { it.id == pendingId })
        assertNull(db.captureDao().findMerchantRule("星巴克", TransactionType.EXPENSE))

        val traces = captureRepo.observeRecentCaptureTraces().first()
        assertTrue(
            traces.any {
                it.outcome == TraceOutcome.AUTO_ENTRY &&
                    it.snapshotSummary.contains("悬浮卡倒计时自动入账")
            },
        )
        assertEquals(46_800L, db.ledgerDao().computeAccountBalance("acc-wx"))

        // 60 秒后招行尾号 4321 通知到达 -> 仍可融合补全并将正式流水账户回填为 acc-cmb
        clock.advanceMillis(60_000L)
        val bankMerged = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "cmb.pb",
                title = "招商银行动账提醒",
                text = "您尾号4321储蓄卡快捷支付支出32.00元",
                postedAtMillis = clock.millis(),
                notificationKey = "cmb-auto-countdown-1",
            ),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        assertEquals(CaptureIngestAction.MERGED, bankMerged.action)
        assertEquals(pendingId, bankMerged.pendingId)
        assertEquals("acc-cmb", db.ledgerDao().getTransactionById(txId)!!.accountId)
        assertEquals(50_000L, db.ledgerDao().computeAccountBalance("acc-wx"))
        assertEquals(96_800L, db.ledgerDao().computeAccountBalance("acc-cmb"))

        // 在「近期自动入账」支持一键撤销并恢复账户余额
        captureRepo.undoAutoCaptured(
            pendingId = pendingId,
            expectedEpoch = epoch,
            operationId = "op-undo-float-auto-1",
        )
        assertNull(db.ledgerDao().getTransactionById(txId))
        assertEquals(100_000L, db.ledgerDao().computeAccountBalance("acc-cmb"))
        assertEquals(PendingStatus.DISCARDED, captureRepo.getPendingById(pendingId)!!.status)
    }

    @Test
    fun editingCapturedTransactionInLedgerLearnsMerchantRuleAndLocksPendingFieldsAgainstLateFusion() = runTest {
        val t0 = clock.millis()
        val autoRes = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向瑞幸咖啡付款¥25.00，付款方式：零钱",
                postedAtMillis = t0,
                notificationKey = "wx-edit-learn-1",
            ),
            CaptureIngestConfig(autoPostEnabled = true, defaultAccountId = "acc-wx"),
        )
        assertEquals(CaptureIngestAction.AUTO_POSTED, autoRes.action)
        val txId = autoRes.linkedTxId!!
        val originalTx = db.ledgerDao().getTransactionById(txId)!!

        // 用户在「账本」中将已入账流水的分类改为“购物”、账户改为“招行卡”
        ledgerRepo.saveTransaction(
            LedgerRepository.SaveTransactionCommand(
                id = originalTx.id,
                type = originalTx.type,
                date = originalTx.date,
                occurredAt = originalTx.occurredAt,
                amountMinor = originalTx.amountMinor,
                accountId = "acc-cmb",
                categoryId = "cat-shop",
                counterparty = originalTx.counterparty,
                note = originalTx.note,
                expectedRevision = originalTx.revision,
            ),
            epoch,
            "op-ledger-edit-1",
        )

        val learnedRule = db.captureDao().findMerchantRule("瑞幸咖啡", TransactionType.EXPENSE)
        assertNotNull(learnedRule)
        assertEquals("cat-shop", learnedRule!!.categoryId)
        assertEquals("acc-cmb", learnedRule.accountId)

        // 60 秒后后到的跨通道通知合并时，不能覆盖用户在账本中已修改锁定的分类与账户
        clock.advanceMillis(60_000L)
        val lateMerge = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "com.eg.android.AlipayGphone",
                title = "支付成功",
                text = "向瑞幸咖啡付款25.00元，付款方式：余额",
                postedAtMillis = clock.millis(),
                notificationKey = "ali-late-1",
            ),
            CaptureIngestConfig(autoPostEnabled = true, defaultAccountId = "acc-wx"),
        )
        assertEquals(CaptureIngestAction.MERGED, lateMerge.action)
        val txAfterMerge = db.ledgerDao().getTransactionById(txId)!!
        assertEquals("cat-shop", txAfterMerge.categoryId)
        assertEquals("acc-cmb", txAfterMerge.accountId)

        // 超过 180 秒窗口后再来一笔同商户通知 -> 自动命中账本编辑学到的商户规则
        clock.advanceMillis(300_000L)
        val nextCapture = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向瑞幸咖啡（望京店）付款¥19.00",
                postedAtMillis = clock.millis(),
                notificationKey = "wx-edit-learn-2",
            ),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        val nextPending = captureRepo.getPendingById(nextCapture.pendingId!!)!!
        assertEquals("cat-shop", nextPending.suggestedCategoryId)
        assertEquals("acc-cmb", nextPending.suggestedAccountId)
    }

    @Test
    fun capturePreferencesDefaultsFloatingAutoConfirmToZero() = runTest {
        assertEquals(0, CaptureSettings().floatingCardAutoConfirmSeconds)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = CapturePreferences(context)
        assertFalse(prefs.currentSettings().floatingCardEnabled)
        assertEquals(0, prefs.currentSettings().floatingCardAutoConfirmSeconds)
    }

    @Test
    fun undoConfirmedPendingWithReturnToPendingRequeuesItemAndAllowsReconfirm() = runTest {
        val t0 = clock.millis()
        val created = captureRepo.ingestNotification(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向星巴克付款¥28.00",
                postedAtMillis = t0,
                notificationKey = "wx-requeue-1",
            ),
            CaptureIngestConfig(autoPostEnabled = false, defaultAccountId = "acc-wx"),
        )
        assertEquals(CaptureIngestAction.CREATED_PENDING, created.action)
        val pendingId = created.pendingId!!

        // 1. 先点确认入账
        val firstTxId = captureRepo.confirmPending(
            pendingId = pendingId,
            expectedEpoch = epoch,
            operationId = "op-first-confirm-requeue",
        )
        assertNotNull(db.ledgerDao().getTransactionById(firstTxId))
        assertEquals(47_200L, db.ledgerDao().computeAccountBalance("acc-wx"))
        assertTrue(captureRepo.observeActivePending().first().none { it.id == pendingId })

        // 2. 悬浮卡点击撤销（returnToPending = true）-> 删流水、恢复余额并退回待确认队列
        captureRepo.undoConfirmedPending(
            pendingId = pendingId,
            expectedEpoch = epoch,
            operationId = "op-undo-requeue",
            returnToPending = true,
        )
        assertNull(db.ledgerDao().getTransactionById(firstTxId))
        assertEquals(50_000L, db.ledgerDao().computeAccountBalance("acc-wx"))

        val requeued = captureRepo.getPendingById(pendingId)!!
        assertEquals(PendingStatus.PENDING, requeued.status)
        assertNull(requeued.linkedTxId)
        assertEquals(1, captureRepo.observeUnresolvedCount().first())
        assertTrue(captureRepo.observeActivePending().first().any { it.id == pendingId })

        // 3. 在待确认队列中修改分类为 cat-shop 并再次确认入账 -> 重新入账且正常学习规则
        val secondTxId = captureRepo.confirmPending(
            pendingId = pendingId,
            categoryId = "cat-shop",
            expectedEpoch = epoch,
            operationId = "op-reconfirm-after-undo",
        )
        val secondTx = db.ledgerDao().getTransactionById(secondTxId)!!
        assertEquals("cat-shop", secondTx.categoryId)
        assertEquals(47_200L, db.ledgerDao().computeAccountBalance("acc-wx"))
        assertEquals(0, captureRepo.observeUnresolvedCount().first())
        assertEquals("cat-shop", db.captureDao().findMerchantRule("星巴克", TransactionType.EXPENSE)!!.categoryId)
    }

    private suspend fun summarizeCurrentBudgetExpense(): Long {
        val snaps = db.ledgerDao().getAllTransactions().map { t ->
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
        return BudgetShare.summarizeExpenses(snaps).budgetExpenseMinor
    }

    private fun buildMinimalXlsx(sharedStrings: List<String>, rows: List<List<String>>): ByteArray {
        val sharedXml = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append("""<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="${sharedStrings.size}" uniqueCount="${sharedStrings.size}">""")
            sharedStrings.forEach { text ->
                append("<si><t>${escapeXml(text)}</t></si>")
            }
            append("</sst>")
        }
        val sheetXml = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
            rows.forEachIndexed { rIdx, cols ->
                val rowNum = rIdx + 1
                append("""<row r="$rowNum">""")
                cols.forEachIndexed { cIdx, spec ->
                    val colLetter = ('A' + cIdx).toString()
                    val ref = "$colLetter$rowNum"
                    if (spec.startsWith("s:")) {
                        append("""<c r="$ref" t="s"><v>${spec.removePrefix("s:")}</v></c>""")
                    } else if (spec.startsWith("n:")) {
                        append("""<c r="$ref"><v>${spec.removePrefix("n:")}</v></c>""")
                    }
                }
                append("</row>")
            }
            append("</sheetData></worksheet>")
        }
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            zip.putNextEntry(ZipEntry("xl/sharedStrings.xml"))
            zip.write(sharedXml.toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            zip.write(sheetXml.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return baos.toByteArray()
    }

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}

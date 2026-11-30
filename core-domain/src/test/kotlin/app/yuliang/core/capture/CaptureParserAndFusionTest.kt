package app.yuliang.core.capture

import app.yuliang.core.importer.AccountMatchCandidate
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.CaptureChannel
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.PendingStatus
import app.yuliang.core.model.TraceOutcome
import app.yuliang.core.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureParserAndFusionTest {

    private val baseTime = 1_795_520_000_000L

    private val accounts = listOf(
        AccountMatchCandidate("acc-cmb", "招商银行储蓄卡", AccountType.BANK, cardLast4 = "4321", institutionName = "招商银行"),
        AccountMatchCandidate("acc-wx", "微信零钱", AccountType.WALLET),
        AccountMatchCandidate("acc-ali", "支付宝", AccountType.WALLET),
    )

    private val categories = listOf(
        CategoryCandidate("cat-food", "餐饮", CategoryKind.EXPENSE),
        CategoryCandidate("cat-shop", "购物", CategoryKind.EXPENSE),
        CategoryCandidate("cat-trans", "交通", CategoryKind.EXPENSE),
        CategoryCandidate("cat-other-exp", "其他", CategoryKind.EXPENSE),
        CategoryCandidate("cat-salary", "工资", CategoryKind.INCOME),
        CategoryCandidate("cat-other-inc", "其他", CategoryKind.INCOME),
        CategoryCandidate("cat-refund", "退款", CategoryKind.INCOME),
    )

    @Test
    fun parsesWechatPaymentReceiptsLqtIncomeRefundAndRedPacketAsk() {
        // 微信支付凭证
        val expense = NotificationCaptureParser.parse(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向瑞幸咖啡付款¥19.90，付款方式：零钱",
                postedAtMillis = baseTime,
                notificationKey = "wx-1",
            ),
        )
        assertNotNull(expense)
        assertEquals(TransactionType.EXPENSE, expense!!.type)
        assertEquals(1_990L, expense.amountMinor)
        assertEquals("瑞幸咖啡", expense.counterparty)
        assertEquals("wechat.expense", expense.matchedRule)
        assertFalse(expense.isRefund)
        assertFalse(expense.needsAsk)

        // 零钱通消费 & 收益 & 内部转入拦截
        val lqtExp = NotificationCaptureParser.parse(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "零钱通付款成功：向全家便利店支付12.50元",
                postedAtMillis = baseTime,
            ),
        )
        assertNotNull(lqtExp)
        assertEquals(TransactionType.EXPENSE, lqtExp!!.type)
        assertEquals(1_250L, lqtExp.amountMinor)
        assertEquals("零钱通", lqtExp.paymentInstrument)
        assertEquals("wechat.lqt.expense", lqtExp.matchedRule)

        val lqtInc = NotificationCaptureParser.parse(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "零钱通",
                text = "零钱通昨日收益已到账：0.86元",
                postedAtMillis = baseTime,
            ),
        )
        assertNotNull(lqtInc)
        assertEquals(TransactionType.INCOME, lqtInc!!.type)
        assertEquals(86L, lqtInc.amountMinor)
        assertEquals("wechat.lqt.income", lqtInc.matchedRule)

        assertNull(
            NotificationCaptureParser.parse(
                NotificationInput(
                    packageName = "com.tencent.mm",
                    title = "微信支付",
                    text = "零钱转入零钱通1000.00元成功",
                    postedAtMillis = baseTime,
                ),
            ),
        )

        // 微信收款助手
        val wxIncome = NotificationCaptureParser.parse(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信收款助手",
                text = "二维码收款到账¥88.00，已存入零钱",
                postedAtMillis = baseTime,
            ),
        )
        assertNotNull(wxIncome)
        assertEquals(TransactionType.INCOME, wxIncome!!.type)
        assertEquals(8_800L, wxIncome.amountMinor)
        assertFalse(wxIncome.needsAsk)

        // 微信退款
        val wxRefund = NotificationCaptureParser.parse(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "退款通知：商户淘宝店铺已退款¥66.60至零钱",
                postedAtMillis = baseTime,
            ),
        )
        assertNotNull(wxRefund)
        assertEquals(TransactionType.INCOME, wxRefund!!.type)
        assertEquals(6_660L, wxRefund.amountMinor)
        assertTrue(wxRefund.isRefund)

        // 微信红包 -> ASK
        val redPacket = NotificationCaptureParser.parse(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "领取了张三的微信红包，8.88元已存入零钱",
                postedAtMillis = baseTime,
            ),
        )
        assertNotNull(redPacket)
        assertEquals(TransactionType.INCOME, redPacket!!.type)
        assertEquals(888L, redPacket.amountMinor)
        assertTrue(redPacket.needsAsk)
        assertEquals("张三", redPacket.counterparty)

        // 普通好友聊天消息严禁误报
        assertNull(
            NotificationCaptureParser.parse(
                NotificationInput(
                    packageName = "com.tencent.mm",
                    title = "张三",
                    text = "今天花了100元吃饭，太贵了",
                    postedAtMillis = baseTime,
                ),
            ),
        )
    }

    @Test
    fun parsesAlipayUnionPayAndFiveEcommercePlatforms() {
        val aliPay = NotificationCaptureParser.parse(
            NotificationInput(
                packageName = "com.eg.android.AlipayGphone",
                title = "支付成功",
                text = "向星巴克付款32.00元，付款方式：招商银行储蓄卡(4321)",
                postedAtMillis = baseTime,
            ),
        )
        assertNotNull(aliPay)
        assertEquals(TransactionType.EXPENSE, aliPay!!.type)
        assertEquals(3_200L, aliPay.amountMinor)
        assertEquals("星巴克", aliPay.counterparty)

        val aliRefund = NotificationCaptureParser.parse(
            NotificationInput(
                packageName = "com.eg.android.AlipayGphone",
                title = "退款成功",
                text = "收到一笔退款¥45.00，已退回余额宝",
                postedAtMillis = baseTime,
            ),
        )
        assertNotNull(aliRefund)
        assertTrue(aliRefund!!.isRefund)
        assertEquals(4_500L, aliRefund.amountMinor)

        val unionPay = NotificationCaptureParser.parse(
            NotificationInput(
                packageName = "com.unionpay",
                title = "云闪付消费提醒",
                text = "您在永辉超市消费¥128.40，卡尾号4321",
                postedAtMillis = baseTime,
            ),
        )
        assertNotNull(unionPay)
        assertEquals(TransactionType.EXPENSE, unionPay!!.type)
        assertEquals(12_840L, unionPay.amountMinor)
        assertEquals("4321", unionPay.cardLast4)

        val ecommerceSamples = listOf(
            Triple("com.taobao.taobao", "淘宝订单支付成功，实付¥199.00，商家：优衣库官方旗舰店", 19_900L),
            Triple("com.jingdong.app.mall", "京东付款成功，实付¥299.00", 29_900L),
            Triple("com.sankuai.meituan", "美团外卖支付成功，实付28.50元，商家：老乡鸡", 2_850L),
            Triple("com.xunmeng.pinduoduo", "拼多多下单并支付成功，实付19.80元", 1_980L),
            Triple("com.ss.android.ugc.aweme", "抖音商城支付成功，实付¥59.00", 5_900L),
        )
        for ((pkg, text, expectedMinor) in ecommerceSamples) {
            val parsed = NotificationCaptureParser.parse(
                NotificationInput(packageName = pkg, title = "订单通知", text = text, postedAtMillis = baseTime),
            )
            assertNotNull("Expected ecommerce parse for $pkg", parsed)
            assertEquals(TransactionType.EXPENSE, parsed!!.type)
            assertEquals(expectedMinor, parsed.amountMinor)
            assertEquals(CaptureSourceGroup.ECOMMERCE, parsed.sourceGroup)
        }
    }

    @Test
    fun parsesAllFifteenMajorBanksAndIgnoresTrailingBalanceAmount() {
        val bankSamples = listOf(
            "com.icbc" to "工商银行",
            "com.android.bankabc" to "农业银行",
            "com.chinamworld.bocmbci" to "中国银行",
            "com.chinamworld.main" to "建设银行",
            "com.bankcomm.Bankcomm" to "交通银行",
            "cmb.pb" to "招商银行",
            "com.yitong.mbank.psbc" to "邮储银行",
            "com.pingan.pocketbank" to "平安银行",
            "cn.com.spdb.mobilebank.per" to "浦发银行",
            "com.ecitic.bank.mobile" to "中信银行",
            "com.cebbank.mobile.cemb" to "光大银行",
            "cn.com.cmbc.newmbank" to "民生银行",
            "com.cib.cibmb" to "兴业银行",
            "com.cgbchina.xpt" to "广发银行",
            "com.hxb.mobile.client" to "华夏银行",
        )
        assertEquals(15, bankSamples.size)

        for ((pkg, bankName) in bankSamples) {
            val parsed = NotificationCaptureParser.parse(
                NotificationInput(
                    packageName = pkg,
                    title = "${bankName}动账提醒",
                    text = "您尾号4321卡11月24日12:00快捷支付支出人民币38.50元（财付通-瑞幸咖啡），当前余额12800.00元。",
                    postedAtMillis = baseTime,
                ),
            )
            assertNotNull("Expected bank parse for $pkg ($bankName)", parsed)
            assertEquals(TransactionType.EXPENSE, parsed!!.type)
            assertEquals("Must extract 38.50 instead of balance 12800.00 for $pkg", 3_850L, parsed.amountMinor)
            assertEquals("4321", parsed.cardLast4)
            assertTrue(parsed.paymentInstrument.contains(bankName))
            assertTrue(parsed.paymentInstrument.contains("4321"))
            assertEquals(CaptureSourceGroup.BANK_APP, parsed.sourceGroup)
        }
    }

    @Test
    fun filtersNoiseMarketingOtpLogisticsBalanceQueryAndUnpaidOrFailed() {
        val noiseInputs = listOf(
            NotificationInput("com.eg.android.AlipayGphone", "支付宝验证码", "您的验证码是884210，5分钟内有效，支付金额50.00元请勿泄露", "", baseTime),
            NotificationInput("com.taobao.taobao", "双11福利", "限时秒杀优惠券立减50元，满200减30快来领取", "", baseTime),
            NotificationInput("com.jingdong.app.mall", "物流通知", "您的快递已发货，骑手正在派送中，订单金额99.00元", "", baseTime),
            NotificationInput("cmb.pb", "招商银行", "账户余额查询：您尾号4321储蓄卡当前余额15600.00元", "", baseTime),
            NotificationInput("com.tencent.mm", "微信支付", "您有一笔待支付订单，金额88.00元，请尽快付款", "", baseTime),
            NotificationInput("com.eg.android.AlipayGphone", "支付宝", "扣款失败：尾号4321余额不足，扣款35.00元未完成", "", baseTime),
            NotificationInput("com.sankuai.meituan", "美团", "订单已取消，32.00元未支付", "", baseTime),
            NotificationInput("com.unknown.app", "未知App", "支付成功50.00元", "", baseTime),
        )
        for (input in noiseInputs) {
            assertNull("Should ignore noise: ${input.text}", NotificationCaptureParser.parse(input))
        }
    }

    @Test
    fun fusionEngineMergesWechatAndBankWithin180sAndRespectsFieldEditLocks() {
        val wechatParsed = NotificationCaptureParser.parse(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向瑞幸咖啡付款¥19.90",
                postedAtMillis = baseTime,
                notificationKey = "wx-key-1",
            ),
        )!!
        val wechatClass = MerchantRuleMatcher.classify(
            type = wechatParsed.type,
            counterparty = wechatParsed.counterparty,
            note = wechatParsed.note,
            paymentInstrument = wechatParsed.paymentInstrument,
            isRefund = false,
            learnedRules = emptyList(),
            categories = categories,
            accounts = accounts,
            defaultAccountId = "acc-wx",
            systemExpenseOtherId = "cat-other-exp",
            systemIncomeOtherId = "cat-other-inc",
            systemIncomeRefundId = "cat-refund",
        )
        val firstCandidate = PendingFusionCandidate(
            id = 10L,
            status = PendingStatus.PENDING,
            type = wechatParsed.type,
            amountMinor = wechatParsed.amountMinor,
            occurredAt = wechatParsed.occurredAt,
            capturedAt = baseTime,
            counterparty = wechatParsed.counterparty,
            note = wechatParsed.note,
            paymentInstrument = wechatParsed.paymentInstrument,
            sourceChannel = CaptureChannel.NOTIFICATION,
            sourcePackage = wechatParsed.sourcePackage,
            matchedRule = wechatParsed.matchedRule,
            dedupKey = wechatParsed.dedupKey,
            flowId = wechatParsed.matchedRule,
            notificationKey = wechatParsed.notificationKey,
            bankEventKey = "",
            suggestedCategoryId = wechatClass.categoryId,
            suggestedAccountId = wechatClass.accountId,
            linkedTxId = null,
            isRefund = false,
            userEditedFieldsMask = CaptureFieldLock.NONE,
        )

        // 120秒后招商银行动账到达：有尾号4321但商户名为泛化“财付通-消费”
        val bankParsed = NotificationCaptureParser.parse(
            NotificationInput(
                packageName = "cmb.pb",
                title = "招商银行动账提醒",
                text = "您尾号4321储蓄卡快捷支付支出19.90元",
                postedAtMillis = baseTime + 120_000L,
                notificationKey = "cmb-key-1",
            ),
        )!!
        val bankClass = MerchantRuleMatcher.classify(
            type = bankParsed.type,
            counterparty = bankParsed.counterparty,
            note = bankParsed.note,
            paymentInstrument = bankParsed.paymentInstrument,
            isRefund = false,
            learnedRules = emptyList(),
            categories = categories,
            accounts = accounts,
            defaultAccountId = "acc-wx",
            systemExpenseOtherId = "cat-other-exp",
            systemIncomeOtherId = "cat-other-inc",
            systemIncomeRefundId = "cat-refund",
        )

        val merged = CaptureFusionEngine.evaluate(
            incoming = bankParsed,
            incomingCapturedAt = baseTime + 120_000L,
            incomingClassification = bankClass,
            candidates = listOf(firstCandidate),
            autoPostEnabled = false,
            accounts = accounts,
            categories = categories,
            learnedRules = emptyList(),
            defaultAccountId = "acc-wx",
            systemExpenseOtherId = "cat-other-exp",
            systemIncomeOtherId = "cat-other-inc",
            systemIncomeRefundId = "cat-refund",
        )
        assertTrue(merged is FusionDecision.MergeIntoExisting)
        val m = merged as FusionDecision.MergeIntoExisting
        assertEquals(TraceOutcome.MERGED_CROSS_CHANNEL, m.outcome)
        assertEquals("瑞幸咖啡", m.mergedCounterparty)
        assertEquals("招商银行(4321)", m.mergedPaymentInstrument)
        assertEquals("acc-cmb", m.mergedAccountId)
        assertEquals("cat-food", m.mergedCategoryId)

        // 若用户已手动锁定分类与账户，后到银行通知不得覆盖用户改动
        val lockedCandidate = firstCandidate.copy(
            suggestedCategoryId = "cat-shop",
            suggestedAccountId = "acc-ali",
            counterparty = "自定义商户名",
            note = "用户手写备注",
            userEditedFieldsMask = CaptureFieldLock.CATEGORY or
                CaptureFieldLock.ACCOUNT or
                CaptureFieldLock.COUNTERPARTY or
                CaptureFieldLock.NOTE,
        )
        val lockedMerged = CaptureFusionEngine.evaluate(
            incoming = bankParsed,
            incomingCapturedAt = baseTime + 120_000L,
            incomingClassification = bankClass,
            candidates = listOf(lockedCandidate),
            autoPostEnabled = false,
            accounts = accounts,
            categories = categories,
            learnedRules = emptyList(),
            defaultAccountId = "acc-wx",
            systemExpenseOtherId = "cat-other-exp",
            systemIncomeOtherId = "cat-other-inc",
            systemIncomeRefundId = "cat-refund",
        ) as FusionDecision.MergeIntoExisting
        assertEquals("cat-shop", lockedMerged.mergedCategoryId)
        assertEquals("acc-ali", lockedMerged.mergedAccountId)
        assertEquals("自定义商户名", lockedMerged.mergedCounterparty)
        assertEquals("用户手写备注", lockedMerged.mergedNote)

        // 超过 180 秒窗口不再合并，新建一条
        val outsideWindow = CaptureFusionEngine.evaluate(
            incoming = bankParsed,
            incomingCapturedAt = baseTime + 181_000L,
            incomingClassification = bankClass,
            candidates = listOf(firstCandidate),
            autoPostEnabled = true,
            accounts = accounts,
            categories = categories,
            learnedRules = emptyList(),
            defaultAccountId = "acc-wx",
            systemExpenseOtherId = "cat-other-exp",
            systemIncomeOtherId = "cat-other-inc",
            systemIncomeRefundId = "cat-refund",
        )
        assertTrue(outsideWindow is FusionDecision.CreateNew)
        assertEquals(PendingStatus.AUTO, (outsideWindow as FusionDecision.CreateNew).initialStatus)
    }

    @Test
    fun redPacketForcesAskAndRefundForcesRefundPendingEvenWhenAutoPostEnabled() {
        val redPacket = NotificationCaptureParser.parse(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "领取了李四的微信红包，6.66元已存入零钱",
                postedAtMillis = baseTime,
            ),
        )!!
        assertEquals(PendingStatus.ASK, CaptureFusionEngine.resolveInitialStatus(redPacket, autoPostEnabled = true))

        val refund = NotificationCaptureParser.parse(
            NotificationInput(
                packageName = "com.eg.android.AlipayGphone",
                title = "退款成功",
                text = "收到一笔退款¥50.00",
                postedAtMillis = baseTime,
            ),
        )!!
        assertEquals(PendingStatus.REFUND_PENDING, CaptureFusionEngine.resolveInitialStatus(refund, autoPostEnabled = true))
    }

    @Test
    fun merchantNormalizerStripsAffixesAndMerchantRuleMatcherPrefersLearnedRules() {
        assertEquals("瑞幸咖啡", MerchantNormalizer.normalize("财付通-瑞幸咖啡（中关村店）"))
        assertEquals("星巴克", MerchantNormalizer.normalize("微信支付-星巴克有限公司"))
        assertEquals("", MerchantNormalizer.normalize("微信支付"))

        val rules = listOf(
            MerchantRuleRecord(
                matchKey = "星巴克",
                txType = TransactionType.EXPENSE,
                categoryId = "cat-shop",
                accountId = "acc-ali",
                hits = 3,
            ),
        )
        val hit = MerchantRuleMatcher.classify(
            type = TransactionType.EXPENSE,
            counterparty = "支付宝-星巴克(旗舰店)",
            note = "拿铁",
            paymentInstrument = "支付宝",
            isRefund = false,
            learnedRules = rules,
            categories = categories,
            accounts = accounts,
            defaultAccountId = "acc-wx",
            systemExpenseOtherId = "cat-other-exp",
            systemIncomeOtherId = "cat-other-inc",
            systemIncomeRefundId = "cat-refund",
        )
        assertTrue(hit.matchedMerchantRule)
        assertEquals("cat-shop", hit.categoryId)
        assertEquals("acc-ali", hit.accountId)

        // 未命中学习规则时回落 CategoryClassifier + PaymentAccountMatcher
        val fallback = MerchantRuleMatcher.classify(
            type = TransactionType.EXPENSE,
            counterparty = "滴滴出行",
            note = "快车",
            paymentInstrument = "招商银行储蓄卡(4321)",
            isRefund = false,
            learnedRules = rules,
            categories = categories,
            accounts = accounts,
            defaultAccountId = "acc-wx",
            systemExpenseOtherId = "cat-other-exp",
            systemIncomeOtherId = "cat-other-inc",
            systemIncomeRefundId = "cat-refund",
        )
        assertFalse(fallback.matchedMerchantRule)
        assertEquals("cat-trans", fallback.categoryId)
        assertEquals("acc-cmb", fallback.accountId)
    }

    @Test
    fun reusedNotificationSlotAllowsConsecutiveSameAmountPaymentsButBlocksImmediateRepost() {
        val sharedSlotKey = "0|com.tencent.mm|1000|null|1000"
        val p1 = NotificationCaptureParser.parse(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向便利店付款¥0.01，付款方式：零钱",
                postedAtMillis = baseTime,
                notificationKey = sharedSlotKey,
            ),
        )!!
        val c1 = MerchantRuleMatcher.classify(
            type = p1.type, counterparty = p1.counterparty, note = p1.note,
            paymentInstrument = p1.paymentInstrument, isRefund = false,
            learnedRules = emptyList(), categories = categories, accounts = accounts,
            defaultAccountId = "acc-wx", systemExpenseOtherId = "cat-other-exp",
            systemIncomeOtherId = "cat-other-inc", systemIncomeRefundId = "cat-refund",
        )
        val existingCandidate = PendingFusionCandidate(
            id = 1L,
            status = PendingStatus.PENDING,
            type = p1.type,
            amountMinor = p1.amountMinor,
            occurredAt = p1.occurredAt,
            capturedAt = baseTime,
            counterparty = p1.counterparty,
            note = p1.note,
            paymentInstrument = p1.paymentInstrument,
            sourceChannel = CaptureChannel.NOTIFICATION,
            sourcePackage = p1.sourcePackage,
            matchedRule = p1.matchedRule,
            dedupKey = p1.dedupKey,
            flowId = p1.matchedRule,
            notificationKey = p1.notificationKey,
            bankEventKey = "",
            suggestedCategoryId = c1.categoryId,
            suggestedAccountId = c1.accountId,
            linkedTxId = null,
            isRefund = false,
            userEditedFieldsMask = CaptureFieldLock.NONE,
        )

        // 1. 相隔 3 秒系统重推同槽位同金额 -> 判定重复跳过
        val repost3s = NotificationCaptureParser.parse(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向便利店付款¥0.01，付款方式：零钱",
                postedAtMillis = baseTime + 3_000L,
                notificationKey = sharedSlotKey,
            ),
        )!!
        val dupDecision = CaptureFusionEngine.evaluate(
            incoming = repost3s,
            incomingCapturedAt = baseTime + 3_000L,
            incomingClassification = c1,
            candidates = listOf(existingCandidate),
            autoPostEnabled = false,
            accounts = accounts,
            categories = categories,
            learnedRules = emptyList(),
            defaultAccountId = "acc-wx",
            systemExpenseOtherId = "cat-other-exp",
            systemIncomeOtherId = "cat-other-inc",
            systemIncomeRefundId = "cat-refund",
        )
        assertTrue(dupDecision is FusionDecision.SkipDuplicate)

        // 2. 相隔 60 秒与 120 秒复用同一 notificationKey 连续支付 ¥0.01 -> 生成不同 dedupKey 且均允许新建独立记录
        val consecutive60s = NotificationCaptureParser.parse(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向便利店付款¥0.01，付款方式：零钱",
                postedAtMillis = baseTime + 60_000L,
                notificationKey = sharedSlotKey,
            ),
        )!!
        assertTrue(consecutive60s.dedupKey != p1.dedupKey)
        val decision60s = CaptureFusionEngine.evaluate(
            incoming = consecutive60s,
            incomingCapturedAt = baseTime + 60_000L,
            incomingClassification = c1,
            candidates = listOf(existingCandidate),
            autoPostEnabled = false,
            accounts = accounts,
            categories = categories,
            learnedRules = emptyList(),
            defaultAccountId = "acc-wx",
            systemExpenseOtherId = "cat-other-exp",
            systemIncomeOtherId = "cat-other-inc",
            systemIncomeRefundId = "cat-refund",
        )
        assertTrue(decision60s is FusionDecision.CreateNew)

        val consecutive120s = NotificationCaptureParser.parse(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向便利店付款¥0.01，付款方式：零钱",
                postedAtMillis = baseTime + 120_000L,
                notificationKey = sharedSlotKey,
            ),
        )!!
        assertTrue(consecutive120s.dedupKey != consecutive60s.dedupKey)
        val decision120s = CaptureFusionEngine.evaluate(
            incoming = consecutive120s,
            incomingCapturedAt = baseTime + 120_000L,
            incomingClassification = c1,
            candidates = listOf(existingCandidate),
            autoPostEnabled = false,
            accounts = accounts,
            categories = categories,
            learnedRules = emptyList(),
            defaultAccountId = "acc-wx",
            systemExpenseOtherId = "cat-other-exp",
            systemIncomeOtherId = "cat-other-inc",
            systemIncomeRefundId = "cat-refund",
        )
        assertTrue(decision120s is FusionDecision.CreateNew)
    }

    @Test
    fun accessibilityParserHandlesHiddenNodesWechatTransfersAlipayUnionPayAndBlocksUnfinishedOrHistory() {
        // 1. 微信 8.0.52+ 隐藏节点（visibleToUser = false + contentDescription）+ 拆分货币符号节点 + 优惠/余额干扰
        val wxHiddenSuccess = AccessibilityCaptureParser.parse(
            AccessibilityScreenSnapshot(
                packageName = "com.tencent.mm",
                windowClassName = "com.tencent.mm.plugin.wallet_core.ui.WalletPaidOrderUI",
                capturedAtMillis = baseTime,
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "支付成功", visibleToUser = false),
                    AccessibilityNodeSnapshot(contentDescription = "瑞幸咖啡", visibleToUser = false),
                    AccessibilityNodeSnapshot(text = "¥", visibleToUser = false),
                    AccessibilityNodeSnapshot(text = "18.50", visibleToUser = false),
                    AccessibilityNodeSnapshot(text = "已优惠¥3.50", visibleToUser = true),
                    AccessibilityNodeSnapshot(text = "付款方式", visibleToUser = false),
                    AccessibilityNodeSnapshot(text = "招商银行储蓄卡(4321)", visibleToUser = false),
                ),
            ),
        )
        assertNotNull(wxHiddenSuccess)
        assertEquals(CaptureChannel.A11Y, wxHiddenSuccess!!.sourceChannel)
        assertEquals(TransactionType.EXPENSE, wxHiddenSuccess.type)
        assertEquals(1_850L, wxHiddenSuccess.amountMinor)
        assertEquals("瑞幸咖啡", wxHiddenSuccess.counterparty)
        assertEquals("4321", wxHiddenSuccess.cardLast4)
        assertEquals("a11y.wechat.pay.success", wxHiddenSuccess.matchedRule)

        // 2. 微信好友私聊发起转账 -> EXPENSE，不进 ASK
        val wxTransferOut = AccessibilityCaptureParser.parse(
            AccessibilityScreenSnapshot(
                packageName = "com.tencent.mm",
                windowClassName = "com.tencent.mm.plugin.remittance.ui.RemittanceResultNewUI",
                capturedAtMillis = baseTime,
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "待朋友收款"),
                    AccessibilityNodeSnapshot(text = "向小明转账"),
                    AccessibilityNodeSnapshot(text = "¥200.00"),
                    AccessibilityNodeSnapshot(text = "付款方式"),
                    AccessibilityNodeSnapshot(text = "零钱"),
                ),
            ),
        )
        assertNotNull(wxTransferOut)
        assertEquals(TransactionType.EXPENSE, wxTransferOut!!.type)
        assertEquals(20_000L, wxTransferOut.amountMinor)
        assertEquals("小明", wxTransferOut.counterparty)
        assertEquals("a11y.wechat.transfer.out", wxTransferOut.matchedRule)
        assertFalse(wxTransferOut.needsAsk)

        // 3. 微信好友私聊自己实时收款 -> INCOME + needsAsk = true
        val wxTransferIn = AccessibilityCaptureParser.parse(
            AccessibilityScreenSnapshot(
                packageName = "com.tencent.mm",
                windowClassName = "com.tencent.mm.plugin.remittance.ui.RemittanceDetailUI",
                capturedAtMillis = baseTime,
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "已收钱"),
                    AccessibilityNodeSnapshot(text = "收到小红的转账"),
                    AccessibilityNodeSnapshot(text = "¥88.00"),
                    AccessibilityNodeSnapshot(text = "已存入零钱"),
                ),
            ),
        )
        assertNotNull(wxTransferIn)
        assertEquals(TransactionType.INCOME, wxTransferIn!!.type)
        assertEquals(8_800L, wxTransferIn.amountMinor)
        assertEquals("小红", wxTransferIn.counterparty)
        assertTrue(wxTransferIn.needsAsk)
        assertEquals("a11y.wechat.transfer.in", wxTransferIn.matchedRule)

        // 4. 拦截“对方已收钱”历史查看页、微信聊天窗口(LauncherUI)历史转账气泡、收银台输密页、历史账单详情页
        val blockedScreens = listOf(
            AccessibilityScreenSnapshot(
                packageName = "com.tencent.mm",
                windowClassName = "com.tencent.mm.ui.LauncherUI",
                capturedAtMillis = baseTime,
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "小红"),
                    AccessibilityNodeSnapshot(text = "已收钱"),
                    AccessibilityNodeSnapshot(text = "¥200.00"),
                ),
            ),
            AccessibilityScreenSnapshot(
                packageName = "com.tencent.mm",
                capturedAtMillis = baseTime,
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "小红"),
                    AccessibilityNodeSnapshot(text = "待朋友收款"),
                    AccessibilityNodeSnapshot(text = "¥200.00"),
                    AccessibilityNodeSnapshot(contentDescription = "按住 说话"),
                    AccessibilityNodeSnapshot(contentDescription = "更多功能按钮"),
                ),
            ),
            AccessibilityScreenSnapshot(
                packageName = "com.tencent.mm",
                capturedAtMillis = baseTime,
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "对方已收钱"),
                    AccessibilityNodeSnapshot(text = "¥200.00"),
                ),
            ),
            AccessibilityScreenSnapshot(
                packageName = "com.tencent.mm",
                capturedAtMillis = baseTime,
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "请输入支付密码"),
                    AccessibilityNodeSnapshot(text = "瑞幸咖啡"),
                    AccessibilityNodeSnapshot(text = "¥18.50"),
                ),
            ),
            AccessibilityScreenSnapshot(
                packageName = "com.eg.android.AlipayGphone",
                capturedAtMillis = baseTime,
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "确认付款"),
                    AccessibilityNodeSnapshot(text = "星巴克"),
                    AccessibilityNodeSnapshot(text = "¥35.00"),
                ),
            ),
            AccessibilityScreenSnapshot(
                packageName = "com.tencent.mm",
                capturedAtMillis = baseTime,
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "账单详情"),
                    AccessibilityNodeSnapshot(text = "支付成功"),
                    AccessibilityNodeSnapshot(text = "¥18.50"),
                    AccessibilityNodeSnapshot(text = "交易单号"),
                ),
            ),
        )
        for (screen in blockedScreens) {
            assertNull("Should ignore screen: ${screen.nodes}", AccessibilityCaptureParser.parse(screen))
        }

        // 5. 支付宝与云闪付支付成功页
        val alipaySuccess = AccessibilityCaptureParser.parse(
            AccessibilityScreenSnapshot(
                packageName = "com.eg.android.AlipayGphone",
                capturedAtMillis = baseTime,
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "支付成功"),
                    AccessibilityNodeSnapshot(text = "收款方：全家便利店"),
                    AccessibilityNodeSnapshot(text = "¥14.80"),
                    AccessibilityNodeSnapshot(text = "付款方式：花呗"),
                ),
            ),
        )
        assertNotNull(alipaySuccess)
        assertEquals(1_480L, alipaySuccess!!.amountMinor)
        assertEquals("全家便利店", alipaySuccess.counterparty)
        assertEquals("花呗", alipaySuccess.paymentInstrument)

        val unionPaySuccess = AccessibilityCaptureParser.parse(
            AccessibilityScreenSnapshot(
                packageName = "com.unionpay",
                capturedAtMillis = baseTime,
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "交易成功"),
                    AccessibilityNodeSnapshot(text = "永辉超市"),
                    AccessibilityNodeSnapshot(text = "¥96.20"),
                    AccessibilityNodeSnapshot(text = "付款方式：招商银行(4321)"),
                ),
            ),
        )
        assertNotNull(unionPaySuccess)
        assertEquals(9_620L, unionPaySuccess!!.amountMinor)
        assertEquals("4321", unionPaySuccess.cardLast4)
    }

    @Test
    fun smsParserCoversAllFifteenBanksAndFiltersOtpMarketingAndNonBankSms() {
        val bankSmsSamples = listOf(
            "95588" to "工商银行",
            "95599" to "农业银行",
            "95566" to "中国银行",
            "95533" to "建设银行",
            "95559" to "交通银行",
            "95555" to "招商银行",
            "95580" to "邮储银行",
            "95511" to "平安银行",
            "95528" to "浦发银行",
            "95558" to "中信银行",
            "95595" to "光大银行",
            "95568" to "民生银行",
            "95561" to "兴业银行",
            "95508" to "广发银行",
            "95577" to "华夏银行",
        )
        assertEquals(15, bankSmsSamples.size)

        for ((number, bankName) in bankSmsSamples) {
            val parsed = SmsCaptureParser.parse(
                SmsInput(
                    sender = "10690$number",
                    body = "【$bankName】您尾号4321卡11月27日19:00快捷支付支出人民币29.90元（财付通-瑞幸咖啡），可用余额15000.00元。",
                    receivedAtMillis = baseTime,
                ),
            )
            assertNotNull("Expected SMS parse for $number ($bankName)", parsed)
            assertEquals(CaptureChannel.SMS, parsed!!.sourceChannel)
            assertEquals(TransactionType.EXPENSE, parsed.type)
            assertEquals(2_990L, parsed.amountMinor)
            assertEquals("4321", parsed.cardLast4)
            assertTrue(parsed.paymentInstrument.contains(bankName))
            assertTrue(parsed.bankEventKey.isNotBlank())
        }

        // 仅凭短信签名（无 955xx 发件号）也应正确识别收入与退款
        val salarySms = SmsCaptureParser.parse(
            SmsInput(
                sender = "106575000123",
                body = "【招商银行】您尾号4321储蓄卡入账人民币12000.00元（工资代发），当前余额27000.00元。",
                receivedAtMillis = baseTime,
            ),
        )
        assertNotNull(salarySms)
        assertEquals(TransactionType.INCOME, salarySms!!.type)
        assertEquals(1_200_000L, salarySms.amountMinor)
        assertFalse(salarySms.isRefund)

        val refundSms = SmsCaptureParser.parse(
            SmsInput(
                sender = "95555",
                body = "【招商银行】您尾号4321信用卡退款人民币66.00元（退货交易），可用额度30000.00元。",
                receivedAtMillis = baseTime,
            ),
        )
        assertNotNull(refundSms)
        assertEquals(TransactionType.INCOME, refundSms!!.type)
        assertEquals(6_600L, refundSms.amountMinor)
        assertTrue(refundSms.isRefund)

        // 验证码/营销/普通好友短信拦截
        val blockedSms = listOf(
            SmsInput("95555", "【招商银行】您的动态验证码为884210，请勿告知他人，支付金额50.00元。", baseTime),
            SmsInput("95588", "【工商银行】限时专享优惠券立减20元，账单分期享8折。", baseTime),
            SmsInput("95533", "【建设银行】您尾号4321账户余额查询，当前余额15600.00元。", baseTime),
            SmsInput("13800138000", "今天消费支出100.00元，记得记账", baseTime),
        )
        for (sms in blockedSms) {
            assertNull("Should ignore SMS: ${sms.body}", SmsCaptureParser.parse(sms))
        }
    }

    @Test
    fun fusionEngineCombinesA11yNotificationAndSmsWithin180sAndDebouncesA11yRepaints() {
        val a11yParsed = AccessibilityCaptureParser.parse(
            AccessibilityScreenSnapshot(
                packageName = "com.tencent.mm",
                windowClassName = "WalletPaidOrderUI",
                capturedAtMillis = baseTime,
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "支付成功"),
                    AccessibilityNodeSnapshot(text = "瑞幸咖啡"),
                    AccessibilityNodeSnapshot(text = "¥23.00"),
                ),
            ),
        )!!
        val a11yClass = MerchantRuleMatcher.classify(
            type = a11yParsed.type,
            counterparty = a11yParsed.counterparty,
            note = a11yParsed.note,
            paymentInstrument = a11yParsed.paymentInstrument,
            isRefund = false,
            learnedRules = emptyList(),
            categories = categories,
            accounts = accounts,
            defaultAccountId = "acc-wx",
            systemExpenseOtherId = "cat-other-exp",
            systemIncomeOtherId = "cat-other-inc",
            systemIncomeRefundId = "cat-refund",
        )
        val candidateFromA11y = PendingFusionCandidate(
            id = 20L,
            status = PendingStatus.PENDING,
            type = a11yParsed.type,
            amountMinor = a11yParsed.amountMinor,
            occurredAt = a11yParsed.occurredAt,
            capturedAt = baseTime,
            counterparty = a11yParsed.counterparty,
            note = a11yParsed.note,
            paymentInstrument = a11yParsed.paymentInstrument,
            sourceChannel = CaptureChannel.A11Y,
            sourcePackage = a11yParsed.sourcePackage,
            matchedRule = a11yParsed.matchedRule,
            dedupKey = a11yParsed.dedupKey,
            flowId = a11yParsed.matchedRule,
            notificationKey = "",
            bankEventKey = "",
            suggestedCategoryId = a11yClass.categoryId,
            suggestedAccountId = a11yClass.accountId,
            linkedTxId = null,
            isRefund = false,
            userEditedFieldsMask = CaptureFieldLock.NONE,
        )

        // 1. 同页面 12 秒内再次重绘（已跨 10s dedupKey 桶但在 15s 防重绘窗内且无增量） -> 判定重复跳过
        val repaint12s = AccessibilityCaptureParser.parse(
            AccessibilityScreenSnapshot(
                packageName = "com.tencent.mm",
                windowClassName = "WalletPaidOrderUI",
                capturedAtMillis = baseTime + 12_000L,
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "支付成功"),
                    AccessibilityNodeSnapshot(text = "瑞幸咖啡"),
                    AccessibilityNodeSnapshot(text = "¥23.00"),
                ),
            ),
        )!!
        val repaintDecision = CaptureFusionEngine.evaluate(
            incoming = repaint12s,
            incomingCapturedAt = baseTime + 12_000L,
            incomingClassification = a11yClass,
            candidates = listOf(candidateFromA11y),
            autoPostEnabled = false,
            accounts = accounts,
            categories = categories,
            learnedRules = emptyList(),
            defaultAccountId = "acc-wx",
            systemExpenseOtherId = "cat-other-exp",
            systemIncomeOtherId = "cat-other-inc",
            systemIncomeRefundId = "cat-refund",
        )
        assertTrue(repaintDecision is FusionDecision.SkipDuplicate)

        // 2. 60 秒后同一微信无障碍通道发生第二笔同额独立消费 -> 允许新建
        val secondOrder60s = AccessibilityCaptureParser.parse(
            AccessibilityScreenSnapshot(
                packageName = "com.tencent.mm",
                windowClassName = "WalletPaidOrderUI",
                capturedAtMillis = baseTime + 60_000L,
                nodes = listOf(
                    AccessibilityNodeSnapshot(text = "支付成功"),
                    AccessibilityNodeSnapshot(text = "瑞幸咖啡"),
                    AccessibilityNodeSnapshot(text = "¥23.00"),
                ),
            ),
        )!!
        val secondDecision = CaptureFusionEngine.evaluate(
            incoming = secondOrder60s,
            incomingCapturedAt = baseTime + 60_000L,
            incomingClassification = a11yClass,
            candidates = listOf(candidateFromA11y),
            autoPostEnabled = false,
            accounts = accounts,
            categories = categories,
            learnedRules = emptyList(),
            defaultAccountId = "acc-wx",
            systemExpenseOtherId = "cat-other-exp",
            systemIncomeOtherId = "cat-other-inc",
            systemIncomeRefundId = "cat-refund",
        )
        assertTrue(secondDecision is FusionDecision.CreateNew)

        // 3. 同包名不同通道（微信 Notification）在 5 秒后到达 -> 允许跨通道融合而非判同通道重复
        val wxNotif5s = NotificationCaptureParser.parse(
            NotificationInput(
                packageName = "com.tencent.mm",
                title = "微信支付",
                text = "微信支付凭证：向瑞幸咖啡付款¥23.00，付款方式：零钱",
                postedAtMillis = baseTime + 5_000L,
                notificationKey = "wx-notif-5s",
            ),
        )!!
        val wxNotifDecision = CaptureFusionEngine.evaluate(
            incoming = wxNotif5s,
            incomingCapturedAt = baseTime + 5_000L,
            incomingClassification = a11yClass,
            candidates = listOf(candidateFromA11y),
            autoPostEnabled = false,
            accounts = accounts,
            categories = categories,
            learnedRules = emptyList(),
            defaultAccountId = "acc-wx",
            systemExpenseOtherId = "cat-other-exp",
            systemIncomeOtherId = "cat-other-inc",
            systemIncomeRefundId = "cat-refund",
        )
        assertTrue(wxNotifDecision is FusionDecision.MergeIntoExisting)

        // 4. 招行动账短信在 40 秒后到达 -> 融合补全招行尾号4321并命中 acc-cmb
        val bankSms = SmsCaptureParser.parse(
            SmsInput(
                sender = "95555",
                body = "【招商银行】您尾号4321储蓄卡快捷支付支出人民币23.00元（财付通消费）",
                receivedAtMillis = baseTime + 40_000L,
            ),
        )!!
        val bankSmsClass = MerchantRuleMatcher.classify(
            type = bankSms.type,
            counterparty = bankSms.counterparty,
            note = bankSms.note,
            paymentInstrument = bankSms.paymentInstrument,
            isRefund = false,
            learnedRules = emptyList(),
            categories = categories,
            accounts = accounts,
            defaultAccountId = "acc-wx",
            systemExpenseOtherId = "cat-other-exp",
            systemIncomeOtherId = "cat-other-inc",
            systemIncomeRefundId = "cat-refund",
        )
        val mergedWithSms = CaptureFusionEngine.evaluate(
            incoming = bankSms,
            incomingCapturedAt = baseTime + 40_000L,
            incomingClassification = bankSmsClass,
            candidates = listOf(candidateFromA11y),
            autoPostEnabled = false,
            accounts = accounts,
            categories = categories,
            learnedRules = emptyList(),
            defaultAccountId = "acc-wx",
            systemExpenseOtherId = "cat-other-exp",
            systemIncomeOtherId = "cat-other-inc",
            systemIncomeRefundId = "cat-refund",
        ) as FusionDecision.MergeIntoExisting
        assertEquals("瑞幸咖啡", mergedWithSms.mergedCounterparty)
        assertEquals("招商银行(4321)", mergedWithSms.mergedPaymentInstrument)
        assertEquals("acc-cmb", mergedWithSms.mergedAccountId)
        assertEquals(bankSms.bankEventKey, mergedWithSms.mergedBankEventKey)
    }
}

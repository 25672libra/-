package app.yuliang.core.capture

import app.yuliang.core.importer.AccountMatchCandidate
import app.yuliang.core.importer.AccountMatchConfidence
import app.yuliang.core.importer.PaymentAccountMatcher
import app.yuliang.core.model.CaptureChannel
import app.yuliang.core.model.PendingStatus
import app.yuliang.core.model.TraceOutcome
import app.yuliang.core.model.TransactionType
import kotlin.math.abs

data class PendingFusionCandidate(
    val id: Long,
    val status: PendingStatus,
    val type: TransactionType,
    val amountMinor: Long,
    val occurredAt: Long,
    val capturedAt: Long,
    val counterparty: String,
    val note: String,
    val paymentInstrument: String,
    val sourceChannel: CaptureChannel,
    val sourcePackage: String,
    val matchedRule: String,
    val dedupKey: String,
    val flowId: String,
    val notificationKey: String,
    val bankEventKey: String,
    val suggestedCategoryId: String?,
    val suggestedAccountId: String?,
    val linkedTxId: String?,
    val isRefund: Boolean,
    val userEditedFieldsMask: Int,
)

sealed interface FusionDecision {
    data class CreateNew(
        val initialStatus: PendingStatus,
        val counterparty: String,
        val note: String,
        val paymentInstrument: String,
        val suggestedCategoryId: String?,
        val suggestedAccountId: String?,
        val isRefund: Boolean,
    ) : FusionDecision

    data class MergeIntoExisting(
        val targetId: Long,
        val targetStatus: PendingStatus,
        val linkedTxId: String?,
        val outcome: TraceOutcome,
        val mergedCounterparty: String,
        val mergedNote: String,
        val mergedPaymentInstrument: String,
        val mergedCategoryId: String?,
        val mergedAccountId: String?,
        val mergedBankEventKey: String,
        val mergedNotificationKey: String,
        val mergedFlowId: String,
        val hasMeaningfulEnrichment: Boolean,
    ) : FusionDecision

    data class SkipDuplicate(
        val targetId: Long,
        val outcome: TraceOutcome,
        val reason: String,
    ) : FusionDecision
}

/**
 * 180 秒固定首捕窗口跨通道去重融合引擎与字段编辑锁：
 * - 同一笔消费先后到达微信/支付宝通知与银行 App 动账推送时，按 (type, amountMinor, 180s 窗口) 归并；
 * - 相互补全更完整的商户名与卡尾号，不生成重复待确认项或重复正式流水；
 * - 严格尊重 userEditedFieldsMask，用户已手动修改过的分类/账户/商户/备注永不被后到通知覆盖；
 * - 微信红包/不确定收入强制进入 ASK，退款强制进入 REFUND_PENDING。
 */
object CaptureFusionEngine {

    const val FUSION_WINDOW_MILLIS: Long = 180_000L
    const val SAME_NOTIFICATION_REPOST_WINDOW_MILLIS: Long = 8_000L
    const val SAME_A11Y_OR_SMS_DEBOUNCE_WINDOW_MILLIS: Long = 15_000L

    private val GENERIC_COUNTERPARTIES = setOf(
        "", "微信支付", "微信收款", "微信退款", "微信红包", "微信好友转账", "微信好友收款",
        "支付宝", "支付宝付款", "支付宝收款", "支付宝退款", "支付宝红包", "支付宝转账",
        "云闪付", "云闪付商户", "银行",
        "工商银行", "农业银行", "中国银行", "建设银行", "交通银行",
        "招商银行", "邮储银行", "平安银行", "浦发银行", "中信银行",
        "光大银行", "民生银行", "兴业银行", "广发银行", "华夏银行",
    )

    private val GENERIC_INSTRUMENTS = setOf(
        "", "微信支付", "支付宝", "云闪付", "淘宝", "京东", "美团", "美团外卖", "拼多多", "抖音",
    )

    private val TAIL4_REGEX = Regex("\\d{4}")

    fun evaluate(
        incoming: ParsedCapture,
        incomingCapturedAt: Long,
        incomingClassification: CaptureClassificationResult,
        candidates: List<PendingFusionCandidate>,
        autoPostEnabled: Boolean,
        accounts: List<AccountMatchCandidate>,
        categories: List<CategoryCandidate>,
        learnedRules: List<MerchantRuleRecord>,
        defaultAccountId: String?,
        systemExpenseOtherId: String,
        systemIncomeOtherId: String,
        systemIncomeRefundId: String,
    ): FusionDecision {
        // 1. 精确 dedupKey 或短窗内同包名同 notificationKey 系统重推直接判重
        val exactDup = candidates.firstOrNull { c ->
            c.dedupKey == incoming.dedupKey ||
                (incoming.notificationKey.isNotBlank() &&
                    c.sourcePackage == incoming.sourcePackage &&
                    c.notificationKey == incoming.notificationKey &&
                    c.type == incoming.type &&
                    c.amountMinor == incoming.amountMinor &&
                    abs(incoming.occurredAt - c.occurredAt) <= SAME_NOTIFICATION_REPOST_WINDOW_MILLIS)
        }
        if (exactDup != null) {
            return FusionDecision.SkipDuplicate(
                targetId = exactDup.id,
                outcome = TraceOutcome.SKIPPED_DUPLICATE,
                reason = "相同通知去重键命中",
            )
        }

        // 2. 在 180 秒固定首捕窗口内寻找跨通道/跨包名候选（同包名同通道仅允许短窗防重推/防重绘，避免连付同额误吞）
        val windowCandidates = candidates
            .filter { c ->
                val sameSourceChannel = c.sourcePackage == incoming.sourcePackage &&
                    c.sourceChannel == incoming.sourceChannel
                val sameChannelWindow = when (incoming.sourceChannel) {
                    CaptureChannel.NOTIFICATION -> SAME_NOTIFICATION_REPOST_WINDOW_MILLIS
                    CaptureChannel.A11Y, CaptureChannel.SMS -> SAME_A11Y_OR_SMS_DEBOUNCE_WINDOW_MILLIS
                }
                val withinWindow = if (sameSourceChannel) {
                    abs(incoming.occurredAt - c.occurredAt) <= sameChannelWindow
                } else {
                    abs(incomingCapturedAt - c.capturedAt) <= FUSION_WINDOW_MILLIS
                }
                c.type == incoming.type &&
                    c.amountMinor == incoming.amountMinor &&
                    c.isRefund == incoming.isRefund &&
                    withinWindow
            }
            .sortedWith(
                compareBy<PendingFusionCandidate> {
                    if (incoming.bankEventKey.isNotBlank() && it.bankEventKey == incoming.bankEventKey) 0 else 1
                }.thenBy {
                    if (it.sourceChannel != incoming.sourceChannel || it.sourcePackage != incoming.sourcePackage) 0 else 1
                }.thenBy { abs(incomingCapturedAt - it.capturedAt) },
            )

        val matched = windowCandidates.firstOrNull()
        if (matched == null) {
            val status = resolveInitialStatus(incoming, autoPostEnabled)
            return FusionDecision.CreateNew(
                initialStatus = status,
                counterparty = incoming.counterparty,
                note = incoming.note,
                paymentInstrument = incoming.paymentInstrument,
                suggestedCategoryId = incomingClassification.categoryId,
                suggestedAccountId = incomingClassification.accountId,
                isRefund = incoming.isRefund,
            )
        }

        // 已确认或已丢弃的条目不得在 180s 窗口内复活或重复建单
        if (matched.status == PendingStatus.DISCARDED || matched.status == PendingStatus.CONFIRMED) {
            return FusionDecision.SkipDuplicate(
                targetId = matched.id,
                outcome = TraceOutcome.SKIPPED_DUPLICATE,
                reason = "180s窗口命中已终结记录(${matched.status})",
            )
        }

        // 3. 融合补全（严格尊重字段编辑锁）
        val mask = matched.userEditedFieldsMask

        val counterpartyLocked = CaptureFieldLock.isLocked(mask, CaptureFieldLock.COUNTERPARTY)
        val mergedCounterparty = if (counterpartyLocked) {
            matched.counterparty
        } else {
            chooseBetterCounterparty(matched.counterparty, incoming.counterparty)
        }
        val counterpartyImproved = !counterpartyLocked && mergedCounterparty != matched.counterparty

        val mergedInstrument = chooseBetterInstrument(matched.paymentInstrument, incoming.paymentInstrument)
        val instrumentImproved = mergedInstrument != matched.paymentInstrument

        val noteLocked = CaptureFieldLock.isLocked(mask, CaptureFieldLock.NOTE)
        val mergedNote = when {
            noteLocked -> matched.note
            matched.note.isBlank() && incoming.note.isNotBlank() -> incoming.note
            else -> matched.note
        }
        val noteImproved = !noteLocked && mergedNote != matched.note

        val categoryLocked = CaptureFieldLock.isLocked(mask, CaptureFieldLock.CATEGORY)
        val accountLocked = CaptureFieldLock.isLocked(mask, CaptureFieldLock.ACCOUNT)

        val reclassified = if (!categoryLocked || !accountLocked) {
            MerchantRuleMatcher.classify(
                type = matched.type,
                counterparty = mergedCounterparty,
                note = mergedNote,
                paymentInstrument = mergedInstrument,
                isRefund = matched.isRefund,
                learnedRules = learnedRules,
                categories = categories,
                accounts = accounts,
                defaultAccountId = defaultAccountId,
                systemExpenseOtherId = systemExpenseOtherId,
                systemIncomeOtherId = systemIncomeOtherId,
                systemIncomeRefundId = systemIncomeRefundId,
            )
        } else {
            null
        }

        val mergedCategoryId = if (categoryLocked) {
            matched.suggestedCategoryId
        } else {
            chooseBetterCategory(
                currentCategoryId = matched.suggestedCategoryId,
                reclassifiedCategoryId = reclassified?.categoryId,
                counterpartyImproved = counterpartyImproved,
                type = matched.type,
                systemExpenseOtherId = systemExpenseOtherId,
                systemIncomeOtherId = systemIncomeOtherId,
            )
        }

        val mergedAccountId = if (accountLocked) {
            matched.suggestedAccountId
        } else {
            chooseBetterAccount(
                currentAccountId = matched.suggestedAccountId,
                currentInstrument = matched.paymentInstrument,
                mergedInstrument = mergedInstrument,
                reclassifiedAccountId = reclassified?.accountId,
                accounts = accounts,
                defaultAccountId = defaultAccountId,
            )
        }

        val mergedBankKey = matched.bankEventKey.ifBlank { incoming.bankEventKey }
        val mergedNotificationKey = matched.notificationKey.ifBlank { incoming.notificationKey }
        val mergedFlowId = matched.flowId.ifBlank { incoming.matchedRule }

        val meaningfulEnrichment = counterpartyImproved ||
            instrumentImproved ||
            noteImproved ||
            mergedCategoryId != matched.suggestedCategoryId ||
            mergedAccountId != matched.suggestedAccountId ||
            (matched.bankEventKey.isBlank() && mergedBankKey.isNotBlank())

        if (matched.sourcePackage == incoming.sourcePackage &&
            matched.sourceChannel == incoming.sourceChannel &&
            !meaningfulEnrichment
        ) {
            return FusionDecision.SkipDuplicate(
                targetId = matched.id,
                outcome = TraceOutcome.SKIPPED_DUPLICATE,
                reason = "同通道无增量信息重复事件",
            )
        }

        val outcome = when {
            matched.matchedRule.startsWith("ecommerce.") || incoming.sourceGroup == CaptureSourceGroup.ECOMMERCE ->
                TraceOutcome.MERGED_CROSS_APP
            else -> TraceOutcome.MERGED_CROSS_CHANNEL
        }

        return FusionDecision.MergeIntoExisting(
            targetId = matched.id,
            targetStatus = matched.status,
            linkedTxId = matched.linkedTxId,
            outcome = outcome,
            mergedCounterparty = mergedCounterparty,
            mergedNote = mergedNote,
            mergedPaymentInstrument = mergedInstrument,
            mergedCategoryId = mergedCategoryId,
            mergedAccountId = mergedAccountId,
            mergedBankEventKey = mergedBankKey,
            mergedNotificationKey = mergedNotificationKey,
            mergedFlowId = mergedFlowId,
            hasMeaningfulEnrichment = meaningfulEnrichment,
        )
    }

    fun resolveInitialStatus(incoming: ParsedCapture, autoPostEnabled: Boolean): PendingStatus = when {
        incoming.isRefund -> PendingStatus.REFUND_PENDING
        incoming.needsAsk -> PendingStatus.ASK
        autoPostEnabled -> PendingStatus.AUTO
        else -> PendingStatus.PENDING
    }

    private fun chooseBetterCounterparty(current: String, incoming: String): String {
        val currentScore = scoreCounterparty(current)
        val incomingScore = scoreCounterparty(incoming)
        return when {
            incomingScore > currentScore -> incoming.trim()
            incomingScore == currentScore && incoming.trim().length > current.trim().length && currentScore >= 2 ->
                incoming.trim()
            else -> current.trim()
        }
    }

    private fun scoreCounterparty(raw: String): Int {
        val s = raw.trim()
        if (s.isEmpty() || s in GENERIC_COUNTERPARTIES) return 0
        val normalized = MerchantNormalizer.normalize(s)
        if (normalized.isEmpty()) return 1
        val hasChannelPrefix = s.contains("财付通-") || s.contains("微信支付-") || s.contains("支付宝-")
        return if (hasChannelPrefix) 2 else 3
    }

    private fun chooseBetterInstrument(current: String, incoming: String): String {
        val currentScore = scoreInstrument(current)
        val incomingScore = scoreInstrument(incoming)
        return when {
            incomingScore > currentScore -> incoming.trim()
            incomingScore == currentScore && incoming.trim().length > current.trim().length && currentScore >= 2 ->
                incoming.trim()
            else -> current.trim()
        }
    }

    private fun scoreInstrument(raw: String): Int {
        val s = raw.trim()
        if (s.isEmpty()) return 0
        val hasTail4 = TAIL4_REGEX.containsMatchIn(s)
        val hasSpecificName = s !in GENERIC_INSTRUMENTS
        return when {
            hasTail4 && hasSpecificName -> 4
            hasTail4 -> 3
            hasSpecificName -> 2
            else -> 1
        }
    }

    private fun chooseBetterCategory(
        currentCategoryId: String?,
        reclassifiedCategoryId: String?,
        counterpartyImproved: Boolean,
        type: TransactionType,
        systemExpenseOtherId: String,
        systemIncomeOtherId: String,
    ): String? {
        if (reclassifiedCategoryId == null) return currentCategoryId
        if (currentCategoryId == null) return reclassifiedCategoryId
        val otherId = if (type == TransactionType.INCOME) systemIncomeOtherId else systemExpenseOtherId
        if (currentCategoryId == otherId && reclassifiedCategoryId != otherId) return reclassifiedCategoryId
        if (counterpartyImproved && reclassifiedCategoryId != otherId) return reclassifiedCategoryId
        return currentCategoryId
    }

    private fun chooseBetterAccount(
        currentAccountId: String?,
        currentInstrument: String,
        mergedInstrument: String,
        reclassifiedAccountId: String?,
        accounts: List<AccountMatchCandidate>,
        defaultAccountId: String?,
    ): String? {
        if (currentAccountId == null) return reclassifiedAccountId
        if (reclassifiedAccountId == null || reclassifiedAccountId == currentAccountId) return currentAccountId
        val fallbackId = defaultAccountId ?: accounts.firstOrNull()?.id ?: return currentAccountId
        val oldConfidence = PaymentAccountMatcher.match(currentInstrument, accounts, fallbackId).confidence
        val newConfidence = PaymentAccountMatcher.match(mergedInstrument, accounts, fallbackId).confidence
        return if (newConfidence.ordinal < oldConfidence.ordinal) {
            reclassifiedAccountId
        } else {
            currentAccountId
        }
    }
}

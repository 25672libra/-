package app.yuliang.core.capture

import app.yuliang.core.model.CaptureChannel
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.TransactionType

data class NotificationInput(
    val packageName: String,
    val title: String,
    val text: String,
    val extraText: String = "",
    val postedAtMillis: Long,
    val notificationKey: String = "",
    val channel: CaptureChannel = CaptureChannel.NOTIFICATION,
)

data class AccessibilityNodeSnapshot(
    val text: String = "",
    val contentDescription: String = "",
    val viewIdResourceName: String = "",
    val className: String = "",
    val visibleToUser: Boolean = true,
)

data class AccessibilityScreenSnapshot(
    val packageName: String,
    val windowClassName: String = "",
    val capturedAtMillis: Long,
    val nodes: List<AccessibilityNodeSnapshot>,
)

data class SmsInput(
    val sender: String,
    val body: String,
    val receivedAtMillis: Long,
)

enum class CaptureSourceGroup {
    PAYMENT_APP,
    ECOMMERCE,
    BANK_APP,
    OTHER,
}

data class ParsedCapture(
    val type: TransactionType,
    val amountMinor: Long,
    val occurredAt: Long,
    val counterparty: String,
    val note: String,
    val paymentInstrument: String,
    val matchedRule: String,
    val sourceGroup: CaptureSourceGroup,
    val sourcePackage: String,
    val sourceChannel: CaptureChannel = CaptureChannel.NOTIFICATION,
    val isRefund: Boolean = false,
    val needsAsk: Boolean = false,
    val bankCode: String? = null,
    val cardLast4: String? = null,
    val bankEventKey: String = "",
    val notificationKey: String = "",
    val dedupKey: String,
)

/**
 * 字段编辑锁位掩码：用于保护用户手动改过的待确认字段，防止后续补充通知覆盖。
 */
object CaptureFieldLock {
    const val NONE: Int = 0
    const val CATEGORY: Int = 1 shl 0
    const val ACCOUNT: Int = 1 shl 1
    const val COUNTERPARTY: Int = 1 shl 2
    const val NOTE: Int = 1 shl 3
    const val AMOUNT: Int = 1 shl 4
    const val TYPE: Int = 1 shl 5

    fun isLocked(mask: Int, flag: Int): Boolean = (mask and flag) != 0

    fun lock(mask: Int, flag: Int): Int = mask or flag
}

data class MerchantRuleRecord(
    val matchKey: String,
    val txType: TransactionType,
    val categoryId: String,
    val accountId: String? = null,
    val hits: Int = 1,
    val updatedAt: Long = 0L,
)

data class CategoryCandidate(
    val id: String,
    val name: String,
    val kind: CategoryKind,
)

data class CaptureClassificationResult(
    val categoryId: String?,
    val accountId: String?,
    val matchedMerchantRule: Boolean,
    val normalizedMerchantKey: String,
)

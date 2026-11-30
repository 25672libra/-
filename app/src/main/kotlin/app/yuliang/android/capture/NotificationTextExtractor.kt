package app.yuliang.android.capture

import android.app.Notification
import android.service.notification.StatusBarNotification
import app.yuliang.core.capture.NotificationCaptureParser
import app.yuliang.core.capture.NotificationInput
import app.yuliang.core.model.CaptureChannel

/**
 * 通知文本提取器：
 * - 过滤自身、常驻与前台服务通知；
 * - 提取 title / text / bigText / subText / textLines；
 * - 支持穿透折叠分组摘要通知（FLAG_GROUP_SUMMARY），读取同组子通知或拆解 textLines。
 */
object NotificationTextExtractor {

    fun extractInputs(
        sbn: StatusBarNotification,
        selfPackageName: String,
        activeNotificationsProvider: () -> Array<StatusBarNotification>? = { null },
    ): List<NotificationInput> {
        val pkg = sbn.packageName.orEmpty()
        if (pkg.isBlank() || pkg == selfPackageName) return emptyList()
        if (!NotificationCaptureParser.isSupportedPackage(pkg)) return emptyList()

        val notification = sbn.notification ?: return emptyList()
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return emptyList()
        if ((notification.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0) return emptyList()

        val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        if (isGroupSummary) {
            val activeChildren = runCatching { activeNotificationsProvider() }
                .getOrNull()
                ?.filter { child ->
                    child.packageName == pkg &&
                        child.key != sbn.key &&
                        !child.groupKey.isNullOrBlank() &&
                        child.groupKey == sbn.groupKey &&
                        (child.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 &&
                        (child.notification.flags and Notification.FLAG_ONGOING_EVENT) == 0
                }
                .orEmpty()

            if (activeChildren.isNotEmpty()) {
                return activeChildren.mapNotNull(::extractSingle)
            }

            // 若 ROM 未暴露同组独立子通知，尝试拆解摘要里的 EXTRA_TEXT_LINES
            val lines = notification.extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            if (!lines.isNullOrEmpty()) {
                val baseTitle = notification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                return lines.mapIndexedNotNull { index, line ->
                    val lineText = line?.toString()?.trim().orEmpty()
                    if (lineText.isEmpty()) {
                        null
                    } else {
                        NotificationInput(
                            packageName = pkg,
                            title = baseTitle,
                            text = lineText,
                            extraText = "",
                            postedAtMillis = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis(),
                            notificationKey = "${sbn.key}#line$index",
                            channel = CaptureChannel.NOTIFICATION,
                        )
                    }
                }
            }
            return emptyList()
        }

        return listOfNotNull(extractSingle(sbn))
    }

    private fun extractSingle(sbn: StatusBarNotification): NotificationInput? {
        val extras = sbn.notification?.extras ?: return null
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
            ?.joinToString("\n")
            .orEmpty()

        val primaryText = when {
            bigText.isNotEmpty() && bigText.length >= text.length -> bigText
            text.isNotEmpty() -> text
            else -> textLines
        }
        val extra = listOf(
            if (primaryText != text && text.isNotEmpty()) text else "",
            if (primaryText != textLines && textLines.isNotEmpty()) textLines else "",
            subText,
        ).filter { it.isNotEmpty() }.distinct().joinToString("\n")

        if (title.isEmpty() && primaryText.isEmpty() && extra.isEmpty()) return null

        return NotificationInput(
            packageName = sbn.packageName,
            title = title,
            text = primaryText,
            extraText = extra,
            postedAtMillis = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis(),
            notificationKey = sbn.key.orEmpty(),
            channel = CaptureChannel.NOTIFICATION,
        )
    }
}

package app.yuliang.android.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import app.yuliang.android.YuliangApp
import app.yuliang.android.data.repository.CaptureIngestConfig
import app.yuliang.core.capture.SmsInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 银行动账短信实时广播接收器（仅监听新到 SMS_RECEIVED，绝不读取历史收件箱）：
 * - 需总开关 captureEnabled 与短信开关 smsCaptureEnabled 同时开启才解析；
 * - 按发件人拼接长短信分段正文，交由 CaptureRepository 融合入库并触发反馈。
 */
class BankSmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val app = context.applicationContext as? YuliangApp ?: return
        val messages = runCatching { Telephony.Sms.Intents.getMessagesFromIntent(intent) }.getOrNull()
        if (messages.isNullOrEmpty()) return

        val groupedBodies = LinkedHashMap<String, StringBuilder>()
        var receivedAtMillis = System.currentTimeMillis()
        for (msg in messages) {
            val sender = msg.displayOriginatingAddress ?: msg.originatingAddress ?: ""
            val part = msg.displayMessageBody ?: msg.messageBody ?: ""
            if (part.isBlank()) continue
            if (msg.timestampMillis > 0L) {
                receivedAtMillis = msg.timestampMillis
            }
            groupedBodies.getOrPut(sender) { StringBuilder() }.append(part)
        }
        if (groupedBodies.isEmpty()) return

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val prefs = runCatching { app.capturePreferences.currentSettings() }.getOrNull() ?: return@launch
                if (!prefs.captureEnabled || !prefs.smsCaptureEnabled) return@launch

                val config = CaptureIngestConfig(
                    autoPostEnabled = prefs.autoPostEnabled,
                    recordRawEvents = prefs.recordRawEvents,
                    recordTraces = prefs.recordTraces,
                    defaultAccountId = prefs.defaultCaptureAccountId,
                )

                for ((sender, bodyBuilder) in groupedBodies) {
                    val input = SmsInput(
                        sender = sender,
                        body = bodyBuilder.toString(),
                        receivedAtMillis = receivedAtMillis,
                    )
                    val result = runCatching {
                        app.captureRepository.ingestSms(input, config)
                    }.getOrNull() ?: continue

                    CaptureFeedbackDispatcher.dispatch(app, result, prefs)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}

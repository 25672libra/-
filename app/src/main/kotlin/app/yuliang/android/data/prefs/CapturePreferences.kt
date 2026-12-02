package app.yuliang.android.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

data class CaptureSettings(
    val captureEnabled: Boolean = false,
    val autoPostEnabled: Boolean = false,
    val recordRawEvents: Boolean = true,
    val recordTraces: Boolean = true,
    val localBannerEnabled: Boolean = true,
    val defaultCaptureAccountId: String? = null,
    val accessibilityCaptureEnabled: Boolean = false,
    val smsCaptureEnabled: Boolean = false,
    val floatingCardEnabled: Boolean = false,
    val floatingCardAutoConfirmSeconds: Int = 0,
)

private val Context.yuliangCaptureDataStore: DataStore<Preferences> by preferencesDataStore(name = "yuliang_capture_prefs")

/**
 * 自动记账偏好存储：
 * 合规红线要求 captureEnabled、autoPostEnabled 及扩展采集通道默认严格为 false。
 */
class CapturePreferences(private val context: Context) {

    private object Keys {
        val captureEnabled = booleanPreferencesKey("capture_enabled")
        val autoPostEnabled = booleanPreferencesKey("auto_post_enabled")
        val recordRawEvents = booleanPreferencesKey("record_raw_events")
        val recordTraces = booleanPreferencesKey("record_traces")
        val localBannerEnabled = booleanPreferencesKey("local_banner_enabled")
        val defaultCaptureAccountId = stringPreferencesKey("default_capture_account_id")
        val accessibilityCaptureEnabled = booleanPreferencesKey("accessibility_capture_enabled")
        val smsCaptureEnabled = booleanPreferencesKey("sms_capture_enabled")
        val floatingCardEnabled = booleanPreferencesKey("floating_card_enabled")
        val floatingCardAutoConfirmSeconds = intPreferencesKey("floating_card_auto_confirm_seconds")
    }

    val settings: Flow<CaptureSettings> = context.yuliangCaptureDataStore.data.map { prefs ->
        CaptureSettings(
            captureEnabled = prefs[Keys.captureEnabled] ?: false,
            autoPostEnabled = prefs[Keys.autoPostEnabled] ?: false,
            recordRawEvents = prefs[Keys.recordRawEvents] ?: true,
            recordTraces = prefs[Keys.recordTraces] ?: true,
            localBannerEnabled = prefs[Keys.localBannerEnabled] ?: true,
            defaultCaptureAccountId = prefs[Keys.defaultCaptureAccountId]?.takeIf { it.isNotBlank() },
            accessibilityCaptureEnabled = prefs[Keys.accessibilityCaptureEnabled] ?: false,
            smsCaptureEnabled = prefs[Keys.smsCaptureEnabled] ?: false,
            floatingCardEnabled = prefs[Keys.floatingCardEnabled] ?: false,
            floatingCardAutoConfirmSeconds = (prefs[Keys.floatingCardAutoConfirmSeconds] ?: 0).coerceIn(0, 30),
        )
    }

    suspend fun currentSettings(): CaptureSettings = settings.first()

    suspend fun setCaptureEnabled(enabled: Boolean) {
        context.yuliangCaptureDataStore.edit { it[Keys.captureEnabled] = enabled }
    }

    suspend fun setAutoPostEnabled(enabled: Boolean) {
        context.yuliangCaptureDataStore.edit { it[Keys.autoPostEnabled] = enabled }
    }

    suspend fun setRecordRawEvents(enabled: Boolean) {
        context.yuliangCaptureDataStore.edit { it[Keys.recordRawEvents] = enabled }
    }

    suspend fun setRecordTraces(enabled: Boolean) {
        context.yuliangCaptureDataStore.edit { it[Keys.recordTraces] = enabled }
    }

    suspend fun setLocalBannerEnabled(enabled: Boolean) {
        context.yuliangCaptureDataStore.edit { it[Keys.localBannerEnabled] = enabled }
    }

    suspend fun setAccessibilityCaptureEnabled(enabled: Boolean) {
        context.yuliangCaptureDataStore.edit { it[Keys.accessibilityCaptureEnabled] = enabled }
    }

    suspend fun setSmsCaptureEnabled(enabled: Boolean) {
        context.yuliangCaptureDataStore.edit { it[Keys.smsCaptureEnabled] = enabled }
    }

    suspend fun setFloatingCardEnabled(enabled: Boolean) {
        context.yuliangCaptureDataStore.edit { it[Keys.floatingCardEnabled] = enabled }
    }

    suspend fun setFloatingCardAutoConfirmSeconds(seconds: Int) {
        context.yuliangCaptureDataStore.edit { it[Keys.floatingCardAutoConfirmSeconds] = seconds.coerceIn(0, 30) }
    }

    suspend fun setDefaultCaptureAccountId(accountId: String?) {
        context.yuliangCaptureDataStore.edit { prefs ->
            if (accountId.isNullOrBlank()) {
                prefs.remove(Keys.defaultCaptureAccountId)
            } else {
                prefs[Keys.defaultCaptureAccountId] = accountId
            }
        }
    }
}

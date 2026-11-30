package app.yuliang.android.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.yuliang.core.planning.BillReminderEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

data class ReminderSettings(
    val billReminderEnabled: Boolean = true,
    val leadDays: Int = 3,
    val reminderHour: Int = 9,
    val lastCheckedDate: String? = null,
    val remindedKeys: Set<String> = emptySet(),
)

private val Context.yuliangReminderDataStore: DataStore<Preferences> by preferencesDataStore(name = "yuliang_reminder_prefs")

/**
 * 固定账单 / 订阅到期提醒独立偏好存储（与自动记账偏好解耦）：
 * - 记录提醒总开关、提前提醒天数、每日最早提醒小时及已提醒幂等键集合。
 */
class ReminderPreferences(private val context: Context) {

    private object Keys {
        val billReminderEnabled = booleanPreferencesKey("bill_reminder_enabled")
        val leadDays = intPreferencesKey("lead_days")
        val reminderHour = intPreferencesKey("reminder_hour")
        val lastCheckedDate = stringPreferencesKey("last_checked_date")
        val remindedKeys = stringSetPreferencesKey("reminded_keys")
    }

    val settings: Flow<ReminderSettings> = context.yuliangReminderDataStore.data.map { prefs ->
        ReminderSettings(
            billReminderEnabled = prefs[Keys.billReminderEnabled] ?: true,
            leadDays = (prefs[Keys.leadDays] ?: 3).coerceIn(0, BillReminderEngine.MAX_LEAD_DAYS),
            reminderHour = (prefs[Keys.reminderHour] ?: 9).coerceIn(0, 23),
            lastCheckedDate = prefs[Keys.lastCheckedDate]?.takeIf { it.isNotBlank() },
            remindedKeys = prefs[Keys.remindedKeys]?.toSet() ?: emptySet(),
        )
    }

    suspend fun currentSettings(): ReminderSettings = settings.first()

    suspend fun setBillReminderEnabled(enabled: Boolean) {
        context.yuliangReminderDataStore.edit { it[Keys.billReminderEnabled] = enabled }
    }

    suspend fun setLeadDays(days: Int) {
        context.yuliangReminderDataStore.edit {
            it[Keys.leadDays] = days.coerceIn(0, BillReminderEngine.MAX_LEAD_DAYS)
        }
    }

    suspend fun setReminderHour(hour: Int) {
        context.yuliangReminderDataStore.edit {
            it[Keys.reminderHour] = hour.coerceIn(0, 23)
        }
    }

    suspend fun recordReminded(todayIso: String, newKeys: Set<String>) {
        context.yuliangReminderDataStore.edit { prefs ->
            val existing = prefs[Keys.remindedKeys].orEmpty()
            val merged = LinkedHashSet<String>(existing.size + newKeys.size).apply {
                addAll(existing)
                addAll(newKeys)
            }
            val pruned = BillReminderEngine.pruneRemindedKeys(merged, todayIso)
            prefs[Keys.lastCheckedDate] = todayIso
            prefs[Keys.remindedKeys] = HashSet(pruned)
        }
    }
}

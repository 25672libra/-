package app.yuliang.android.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

enum class ThemeSkin {
    DEFAULT,
    CIRNO,
}

data class UiAppearanceSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val themeSkin: ThemeSkin = ThemeSkin.DEFAULT,
    val cirnoEggUnlocked: Boolean = false,
    val cirnoCompanionEnabled: Boolean = false,
    val animationsEnabled: Boolean = true,
)

private val Context.yuliangUiDataStore: DataStore<Preferences> by preferencesDataStore(name = "yuliang_ui_prefs")

class ThemePreferences(private val context: Context) {
    private val themeModeKey = stringPreferencesKey("theme_mode")
    private val themeSkinKey = stringPreferencesKey("theme_skin")
    private val cirnoEggUnlockedKey = booleanPreferencesKey("cirno_egg_unlocked")
    private val cirnoCompanionEnabledKey = booleanPreferencesKey("cirno_companion_enabled")
    private val animationsEnabledKey = booleanPreferencesKey("animations_enabled")

    val appearance: Flow<UiAppearanceSettings> = context.yuliangUiDataStore.data.map { prefs ->
        val rawMode = prefs[themeModeKey]
        val rawSkin = prefs[themeSkinKey]
        val unlocked = prefs[cirnoEggUnlockedKey] ?: false
        UiAppearanceSettings(
            themeMode = ThemeMode.entries.firstOrNull { it.name == rawMode } ?: ThemeMode.SYSTEM,
            themeSkin = if (unlocked) {
                ThemeSkin.entries.firstOrNull { it.name == rawSkin } ?: ThemeSkin.DEFAULT
            } else {
                ThemeSkin.DEFAULT
            },
            cirnoEggUnlocked = unlocked,
            cirnoCompanionEnabled = unlocked && (prefs[cirnoCompanionEnabledKey] ?: false),
            animationsEnabled = prefs[animationsEnabledKey] ?: true,
        )
    }

    val themeMode: Flow<ThemeMode> = appearance.map { it.themeMode }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.yuliangUiDataStore.edit { prefs ->
            prefs[themeModeKey] = mode.name
        }
    }

    suspend fun unlockCirnoEggAndEnable() {
        context.yuliangUiDataStore.edit { prefs ->
            prefs[cirnoEggUnlockedKey] = true
            prefs[themeSkinKey] = ThemeSkin.CIRNO.name
            prefs[cirnoCompanionEnabledKey] = true
        }
    }

    suspend fun setThemeSkin(skin: ThemeSkin) {
        context.yuliangUiDataStore.edit { prefs ->
            prefs[themeSkinKey] = skin.name
        }
    }

    suspend fun setCirnoCompanionEnabled(enabled: Boolean) {
        context.yuliangUiDataStore.edit { prefs ->
            prefs[cirnoCompanionEnabledKey] = enabled
        }
    }

    suspend fun setAnimationsEnabled(enabled: Boolean) {
        context.yuliangUiDataStore.edit { prefs ->
            prefs[animationsEnabledKey] = enabled
        }
    }
}

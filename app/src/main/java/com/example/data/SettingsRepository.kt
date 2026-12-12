package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AppThemeMode
import com.example.model.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.splitAudioDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "splitaudio_preferences"
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val AUTO_ENABLE_ON_CALL = booleanPreferencesKey("auto_enable_on_call")
        val RESTORE_AUDIO_ON_CALL_END = booleanPreferencesKey("restore_audio_on_call_end")
        val BT_DISCONNECT_PRIVACY_GUARD = booleanPreferencesKey("bt_disconnect_privacy_guard")
        val CONFIRM_BEFORE_END_CALL = booleanPreferencesKey("confirm_before_end_call")
        val SHOW_FLOATING_BAR_ON_CALL = booleanPreferencesKey("show_floating_bar_on_call")
        val THEME_MODE = stringPreferencesKey("theme_mode")
    }

    val preferencesFlow: Flow<UserPreferences> = context.splitAudioDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            val themeName = prefs[Keys.THEME_MODE] ?: AppThemeMode.OLED_DARK.name
            val themeMode = runCatching { AppThemeMode.valueOf(themeName) }
                .getOrDefault(AppThemeMode.OLED_DARK)

            UserPreferences(
                autoEnableOnCall = prefs[Keys.AUTO_ENABLE_ON_CALL] ?: true,
                restoreAudioOnCallEnd = prefs[Keys.RESTORE_AUDIO_ON_CALL_END] ?: true,
                btDisconnectPrivacyGuard = prefs[Keys.BT_DISCONNECT_PRIVACY_GUARD] ?: true,
                confirmBeforeEndCall = prefs[Keys.CONFIRM_BEFORE_END_CALL] ?: true,
                showFloatingBarOnCall = prefs[Keys.SHOW_FLOATING_BAR_ON_CALL] ?: true,
                themeMode = themeMode
            )
        }

    suspend fun setAutoEnableOnCall(enabled: Boolean) {
        context.splitAudioDataStore.edit { it[Keys.AUTO_ENABLE_ON_CALL] = enabled }
    }

    suspend fun setRestoreAudioOnCallEnd(enabled: Boolean) {
        context.splitAudioDataStore.edit { it[Keys.RESTORE_AUDIO_ON_CALL_END] = enabled }
    }

    suspend fun setBtDisconnectPrivacyGuard(enabled: Boolean) {
        context.splitAudioDataStore.edit { it[Keys.BT_DISCONNECT_PRIVACY_GUARD] = enabled }
    }

    suspend fun setConfirmBeforeEndCall(enabled: Boolean) {
        context.splitAudioDataStore.edit { it[Keys.CONFIRM_BEFORE_END_CALL] = enabled }
    }

    suspend fun setShowFloatingBarOnCall(enabled: Boolean) {
        context.splitAudioDataStore.edit { it[Keys.SHOW_FLOATING_BAR_ON_CALL] = enabled }
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.splitAudioDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }
}

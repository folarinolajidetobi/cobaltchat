package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.BubbleStyle
import com.example.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.cobaltDataStore: DataStore<Preferences> by preferencesDataStore(name = "cobalt_prefs")

data class LocalAppPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val bubbleStyle: BubbleStyle = BubbleStyle.COBALT,
    val biometricLockEnabled: Boolean = false,
    val notificationsEnabled: Boolean = true,
    val customStunUrl: String = "stun:stun.l.google.com:19302"
)

class UserPreferencesStore(context: Context) {
    private val appContext = context.applicationContext
    private val dataStore = appContext.cobaltDataStore

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val BUBBLE_STYLE = stringPreferencesKey("bubble_style")
        val BIOMETRIC_LOCK = booleanPreferencesKey("biometric_lock")
        val NOTIFICATIONS = booleanPreferencesKey("notifications_enabled")
        val STUN_URL = stringPreferencesKey("custom_stun_url")
        fun botSecret(botId: String) = stringPreferencesKey("bot_secret_$botId")
    }

    val preferences: Flow<LocalAppPreferences> = dataStore.data.map { prefs ->
        LocalAppPreferences(
            themeMode = ThemeMode.fromRaw(prefs[Keys.THEME_MODE]),
            bubbleStyle = BubbleStyle.fromRaw(prefs[Keys.BUBBLE_STYLE]),
            biometricLockEnabled = prefs[Keys.BIOMETRIC_LOCK] ?: false,
            notificationsEnabled = prefs[Keys.NOTIFICATIONS] ?: true,
            customStunUrl = prefs[Keys.STUN_URL]?.takeIf { it.isNotBlank() }
                ?: "stun:stun.l.google.com:19302"
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { it[Keys.THEME_MODE] = mode.raw }
    }

    suspend fun setBubbleStyle(style: BubbleStyle) {
        dataStore.edit { it[Keys.BUBBLE_STYLE] = style.raw }
    }

    suspend fun setBiometricLockEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.BIOMETRIC_LOCK] = enabled }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.NOTIFICATIONS] = enabled }
    }

    suspend fun setCustomStunUrl(url: String) {
        dataStore.edit { it[Keys.STUN_URL] = url.trim() }
    }

    suspend fun saveBotSigningSecret(botId: String, secret: String) {
        dataStore.edit { prefs ->
            if (secret.isBlank()) {
                prefs.remove(Keys.botSecret(botId))
            } else {
                prefs[Keys.botSecret(botId)] = secret
            }
        }
    }

    suspend fun getBotSigningSecret(botId: String): String? {
        return dataStore.data.first()[Keys.botSecret(botId)]
    }
}

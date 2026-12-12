package com.sharyar.pulseshare.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.sharyar.pulseshare.BuildConfig
import com.sharyar.pulseshare.domain.model.NetworkMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "pulseshare_settings")

enum class ThemePreference { SYSTEM, LIGHT, DARK }

data class AppSettings(
    val onboardingCompleted: Boolean = false,
    val username: String = "",
    val displayName: String = "",
    val bio: String = "",
    val signalingBaseUrl: String = BuildConfig.DEFAULT_SIGNALING_URL,
    val customStunUrl: String = BuildConfig.DEFAULT_STUN_URL,
    val customTurnUrl: String = "",
    val customTurnUsername: String = "",
    val customTurnCredential: String = "",
    val selectedNetworkMode: NetworkMode = NetworkMode.AUTO,
    val preferLanOverWan: Boolean = true,
    val allowTurnRelayFallback: Boolean = true,
    val themePreference: ThemePreference = ThemePreference.DARK,
    val readReceiptsEnabled: Boolean = true,
    val typingIndicatorsEnabled: Boolean = true,
    val blockScreenshotsInSensitiveViews: Boolean = false,
    val googleAccountEmail: String = "",
    val googleAccessToken: String = "",
    val autoBackupEnabled: Boolean = false,
    val backupWifiOnly: Boolean = true,
    val backupIncludeMedia: Boolean = true,
    val backupExcludeLargeFiles: Boolean = true,
    val lastBackupAtMs: Long = 0L,
    val appLockEnabled: Boolean = false,
    val appLockPin: String = "",
    val appLockBiometricEnabled: Boolean = true,
    val avatarUri: String = ""
)

class SettingsDataStore(private val context: Context) {

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { p ->
        val rawSigUrl = p[KEY_SIGNALING_URL] ?: BuildConfig.DEFAULT_SIGNALING_URL
        val cleanSigUrl = if (rawSigUrl.contains("10.0.2.2")) "" else rawSigUrl
        AppSettings(
            onboardingCompleted = p[KEY_ONBOARDING] ?: false,
            username = p[KEY_USERNAME] ?: "",
            displayName = p[KEY_DISPLAY_NAME] ?: "",
            bio = p[KEY_BIO] ?: "",
            signalingBaseUrl = cleanSigUrl,
            customStunUrl = p[KEY_STUN_URL] ?: BuildConfig.DEFAULT_STUN_URL,
            customTurnUrl = p[KEY_TURN_URL] ?: "",
            customTurnUsername = p[KEY_TURN_USER] ?: "",
            customTurnCredential = p[KEY_TURN_CRED] ?: "",
            selectedNetworkMode = runCatching {
                NetworkMode.valueOf(p[KEY_NET_MODE] ?: NetworkMode.AUTO.name)
            }.getOrDefault(NetworkMode.AUTO),
            preferLanOverWan = p[KEY_PREFER_LAN] ?: true,
            allowTurnRelayFallback = p[KEY_ALLOW_TURN] ?: true,
            themePreference = runCatching {
                ThemePreference.valueOf(p[KEY_THEME] ?: ThemePreference.DARK.name)
            }.getOrDefault(ThemePreference.DARK),
            readReceiptsEnabled = p[KEY_READ_RECEIPTS] ?: true,
            typingIndicatorsEnabled = p[KEY_TYPING] ?: true,
            blockScreenshotsInSensitiveViews = p[KEY_FLAG_SECURE] ?: false,
            googleAccountEmail = p[KEY_GOOGLE_EMAIL] ?: "",
            googleAccessToken = p[KEY_GOOGLE_TOKEN] ?: "",
            autoBackupEnabled = p[KEY_AUTO_BACKUP] ?: false,
            backupWifiOnly = p[KEY_BACKUP_WIFI_ONLY] ?: true,
            backupIncludeMedia = p[KEY_BACKUP_MEDIA] ?: true,
            backupExcludeLargeFiles = p[KEY_BACKUP_EXCL_LARGE] ?: true,
            lastBackupAtMs = p[KEY_LAST_BACKUP] ?: 0L,
            appLockEnabled = p[KEY_APP_LOCK_ENABLED] ?: false,
            appLockPin = p[KEY_APP_LOCK_PIN] ?: "",
            appLockBiometricEnabled = p[KEY_APP_LOCK_BIOMETRIC] ?: true,
            avatarUri = p[KEY_AVATAR_URI] ?: ""
        )
    }

    suspend fun current(): AppSettings = settingsFlow.first()

    suspend fun setIdentityProfile(username: String, displayName: String, bio: String = "") {
        context.dataStore.edit { p ->
            p[KEY_USERNAME] = username
            p[KEY_DISPLAY_NAME] = displayName
            p[KEY_BIO] = bio
            p[KEY_ONBOARDING] = true
        }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.dataStore.edit { it[KEY_ONBOARDING] = completed }
    }

    suspend fun setSignalingUrl(url: String) {
        context.dataStore.edit { it[KEY_SIGNALING_URL] = url.trim().trimEnd('/') }
    }

    suspend fun setStunUrl(url: String) {
        context.dataStore.edit { it[KEY_STUN_URL] = url.trim() }
    }

    suspend fun setTurnConfig(url: String, username: String, credential: String) {
        context.dataStore.edit {
            it[KEY_TURN_URL] = url.trim()
            it[KEY_TURN_USER] = username.trim()
            it[KEY_TURN_CRED] = credential.trim()
        }
    }

    suspend fun setNetworkMode(mode: NetworkMode) {
        context.dataStore.edit { it[KEY_NET_MODE] = mode.name }
    }

    suspend fun setNetworkPreferences(preferLan: Boolean, allowTurn: Boolean) {
        context.dataStore.edit {
            it[KEY_PREFER_LAN] = preferLan
            it[KEY_ALLOW_TURN] = allowTurn
        }
    }

    suspend fun setTheme(theme: ThemePreference) {
        context.dataStore.edit { it[KEY_THEME] = theme.name }
    }

    suspend fun setPrivacySettings(readReceipts: Boolean, typing: Boolean, flagSecure: Boolean) {
        context.dataStore.edit {
            it[KEY_READ_RECEIPTS] = readReceipts
            it[KEY_TYPING] = typing
            it[KEY_FLAG_SECURE] = flagSecure
        }
    }

    suspend fun setGoogleConnection(email: String, accessToken: String) {
        context.dataStore.edit {
            it[KEY_GOOGLE_EMAIL] = email
            it[KEY_GOOGLE_TOKEN] = accessToken
        }
    }

    suspend fun setBackupOptions(
        autoBackup: Boolean,
        wifiOnly: Boolean,
        includeMedia: Boolean,
        excludeLarge: Boolean
    ) {
        context.dataStore.edit {
            it[KEY_AUTO_BACKUP] = autoBackup
            it[KEY_BACKUP_WIFI_ONLY] = wifiOnly
            it[KEY_BACKUP_MEDIA] = includeMedia
            it[KEY_BACKUP_EXCL_LARGE] = excludeLarge
        }
    }

    suspend fun setAppLock(enabled: Boolean, pin: String = "", biometric: Boolean = true) {
        context.dataStore.edit {
            it[KEY_APP_LOCK_ENABLED] = enabled
            if (pin.isNotBlank()) it[KEY_APP_LOCK_PIN] = pin
            it[KEY_APP_LOCK_BIOMETRIC] = biometric
        }
    }

    suspend fun setLastBackupTime(timestampMs: Long) {
        context.dataStore.edit { it[KEY_LAST_BACKUP] = timestampMs }
    }

    suspend fun setAvatarUri(uri: String) {
        context.dataStore.edit { it[KEY_AVATAR_URI] = uri }
    }

    companion object {
        private val KEY_ONBOARDING = booleanPreferencesKey("onboarding_completed")
        private val KEY_USERNAME = stringPreferencesKey("username")
        private val KEY_DISPLAY_NAME = stringPreferencesKey("display_name")
        private val KEY_BIO = stringPreferencesKey("bio")
        private val KEY_SIGNALING_URL = stringPreferencesKey("signaling_url")
        private val KEY_STUN_URL = stringPreferencesKey("stun_url")
        private val KEY_TURN_URL = stringPreferencesKey("turn_url")
        private val KEY_TURN_USER = stringPreferencesKey("turn_user")
        private val KEY_TURN_CRED = stringPreferencesKey("turn_cred")
        private val KEY_NET_MODE = stringPreferencesKey("selected_network_mode")
        private val KEY_PREFER_LAN = booleanPreferencesKey("prefer_lan")
        private val KEY_ALLOW_TURN = booleanPreferencesKey("allow_turn")
        private val KEY_THEME = stringPreferencesKey("theme_pref")
        private val KEY_READ_RECEIPTS = booleanPreferencesKey("read_receipts")
        private val KEY_TYPING = booleanPreferencesKey("typing_indicators")
        private val KEY_FLAG_SECURE = booleanPreferencesKey("flag_secure")
        private val KEY_GOOGLE_EMAIL = stringPreferencesKey("google_email")
        private val KEY_GOOGLE_TOKEN = stringPreferencesKey("google_access_token")
        private val KEY_AUTO_BACKUP = booleanPreferencesKey("auto_backup")
        private val KEY_BACKUP_WIFI_ONLY = booleanPreferencesKey("backup_wifi_only")
        private val KEY_BACKUP_MEDIA = booleanPreferencesKey("backup_media")
        private val KEY_BACKUP_EXCL_LARGE = booleanPreferencesKey("backup_excl_large")
        private val KEY_LAST_BACKUP = longPreferencesKey("last_backup_ms")
        private val KEY_APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
        private val KEY_APP_LOCK_PIN = stringPreferencesKey("app_lock_pin")
        private val KEY_APP_LOCK_BIOMETRIC = booleanPreferencesKey("app_lock_biometric")
        private val KEY_AVATAR_URI = stringPreferencesKey("profile_avatar_uri")
    }
}

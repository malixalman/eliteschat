package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.elitesPrefsDataStore by preferencesDataStore(name = "elites_vault_prefs")

data class VaultPreferences(
    val defaultAutoDeleteSeconds: Long = 30L,
    val biometricLockEnabled: Boolean = false,
    val darkThemeEnabled: Boolean = true,
    val notifyStealthMode: Boolean = true,
    val notifySoundEnabled: Boolean = true,
    val notifyVibrationEnabled: Boolean = true,
    val notifySelfDestructAlerts: Boolean = false,
    val notifyMeshRelays: Boolean = true
)

class PreferencesStore(private val context: Context) {
    private object Keys {
        val DEFAULT_AUTO_DELETE_SEC = longPreferencesKey("default_auto_delete_sec")
        val BIOMETRIC_LOCK = booleanPreferencesKey("biometric_lock_enabled")
        val DARK_THEME = booleanPreferencesKey("dark_theme_enabled")
        val NOTIFY_STEALTH = booleanPreferencesKey("notify_stealth_mode")
        val NOTIFY_SOUND = booleanPreferencesKey("notify_sound_enabled")
        val NOTIFY_VIBRATION = booleanPreferencesKey("notify_vibration_enabled")
        val NOTIFY_SELF_DESTRUCT = booleanPreferencesKey("notify_self_destruct_alerts")
        val NOTIFY_MESH_RELAYS = booleanPreferencesKey("notify_mesh_relays")
    }

    val preferences: Flow<VaultPreferences> = context.elitesPrefsDataStore.data.map { prefs ->
        VaultPreferences(
            defaultAutoDeleteSeconds = prefs[Keys.DEFAULT_AUTO_DELETE_SEC] ?: 30L,
            biometricLockEnabled = prefs[Keys.BIOMETRIC_LOCK] ?: false,
            darkThemeEnabled = prefs[Keys.DARK_THEME] ?: true,
            notifyStealthMode = prefs[Keys.NOTIFY_STEALTH] ?: true,
            notifySoundEnabled = prefs[Keys.NOTIFY_SOUND] ?: true,
            notifyVibrationEnabled = prefs[Keys.NOTIFY_VIBRATION] ?: true,
            notifySelfDestructAlerts = prefs[Keys.NOTIFY_SELF_DESTRUCT] ?: false,
            notifyMeshRelays = prefs[Keys.NOTIFY_MESH_RELAYS] ?: true
        )
    }

    suspend fun setDefaultAutoDeleteSeconds(seconds: Long) {
        context.elitesPrefsDataStore.edit { it[Keys.DEFAULT_AUTO_DELETE_SEC] = seconds }
    }

    suspend fun setBiometricLockEnabled(enabled: Boolean) {
        context.elitesPrefsDataStore.edit { it[Keys.BIOMETRIC_LOCK] = enabled }
    }

    suspend fun setDarkThemeEnabled(enabled: Boolean) {
        context.elitesPrefsDataStore.edit { it[Keys.DARK_THEME] = enabled }
    }

    suspend fun updateNotificationSettings(
        stealthMode: Boolean,
        soundEnabled: Boolean,
        vibrationEnabled: Boolean,
        selfDestructAlerts: Boolean,
        meshRelays: Boolean
    ) {
        context.elitesPrefsDataStore.edit { prefs ->
            prefs[Keys.NOTIFY_STEALTH] = stealthMode
            prefs[Keys.NOTIFY_SOUND] = soundEnabled
            prefs[Keys.NOTIFY_VIBRATION] = vibrationEnabled
            prefs[Keys.NOTIFY_SELF_DESTRUCT] = selfDestructAlerts
            prefs[Keys.NOTIFY_MESH_RELAYS] = meshRelays
        }
    }
}

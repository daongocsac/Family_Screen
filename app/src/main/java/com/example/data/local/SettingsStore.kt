package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.AppSettings
import com.example.data.model.DEFAULT_SERVER_URL
import com.example.data.model.OverlayPosition
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.settingsDataStore by preferencesDataStore(name = "family_screen_settings")

class SettingsStore(private val context: Context) {

    private object Keys {
        val SERVER_URL = stringPreferencesKey("server_url")
        val DEVICE_ID = stringPreferencesKey("device_id")
        val DEVICE_TOKEN = stringPreferencesKey("device_token")
        val DEVICE_NAME = stringPreferencesKey("device_name")
        val AUTO_START_ON_BOOT = booleanPreferencesKey("auto_start_on_boot")
        val AUTO_HIDE_ON_BOOT_LAUNCH = booleanPreferencesKey("auto_hide_on_boot_launch")
        val OVERLAY_DURATION_SEC = intPreferencesKey("overlay_duration_sec")
        val OVERLAY_POSITION = stringPreferencesKey("overlay_position")
        val ALLOW_FOCUS_IMPORTANT = booleanPreferencesKey("allow_focus_important")
        val LAST_ACKED_SEQ = longPreferencesKey("last_acked_seq")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            serverUrl = prefs[Keys.SERVER_URL]?.takeIf { it.isNotBlank() } ?: DEFAULT_SERVER_URL,
            deviceId = prefs[Keys.DEVICE_ID] ?: "",
            deviceToken = prefs[Keys.DEVICE_TOKEN] ?: "",
            deviceName = prefs[Keys.DEVICE_NAME] ?: "Xiaomi TV Phòng Khách",
            autoStartOnBoot = prefs[Keys.AUTO_START_ON_BOOT] ?: true,
            autoHideOnBootLaunch = prefs[Keys.AUTO_HIDE_ON_BOOT_LAUNCH] ?: true,
            overlayDurationSeconds = (prefs[Keys.OVERLAY_DURATION_SEC] ?: 30).coerceIn(5, 3600),
            overlayPosition = prefs[Keys.OVERLAY_POSITION]
                ?.let { raw -> runCatching { OverlayPosition.valueOf(raw) }.getOrNull() }
                ?: OverlayPosition.CENTER,
            allowFocusForImportant = prefs[Keys.ALLOW_FOCUS_IMPORTANT] ?: false,
            lastAckedSeq = prefs[Keys.LAST_ACKED_SEQ] ?: 0L
        )
    }

    suspend fun getSnapshot(): AppSettings = settingsFlow.first()

    suspend fun ensureDeviceId(): String {
        val current = context.settingsDataStore.data.first()[Keys.DEVICE_ID]
        if (!current.isNullOrBlank()) return current
        val generated = "TV-${UUID.randomUUID().toString().take(8).uppercase()}"
        context.settingsDataStore.edit { it[Keys.DEVICE_ID] = generated }
        return generated
    }

    suspend fun updateServerUrl(url: String) {
        context.settingsDataStore.edit { it[Keys.SERVER_URL] = url.trim() }
    }

    suspend fun updateDeviceName(name: String) {
        context.settingsDataStore.edit { it[Keys.DEVICE_NAME] = name.trim().ifEmpty { "Xiaomi TV" } }
    }

    suspend fun updateDeviceCredentials(deviceId: String, token: String) {
        context.settingsDataStore.edit {
            it[Keys.DEVICE_ID] = deviceId
            it[Keys.DEVICE_TOKEN] = token
        }
    }

    suspend fun updateAutoStartOnBoot(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.AUTO_START_ON_BOOT] = enabled }
    }

    suspend fun updateAutoHideOnBootLaunch(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.AUTO_HIDE_ON_BOOT_LAUNCH] = enabled }
    }

    suspend fun updateOverlayDuration(seconds: Int) {
        context.settingsDataStore.edit { it[Keys.OVERLAY_DURATION_SEC] = seconds.coerceIn(5, 60) }
    }

    suspend fun updateOverlayPosition(position: OverlayPosition) {
        context.settingsDataStore.edit { it[Keys.OVERLAY_POSITION] = position.name }
    }

    suspend fun updateAllowFocusForImportant(allowed: Boolean) {
        context.settingsDataStore.edit { it[Keys.ALLOW_FOCUS_IMPORTANT] = allowed }
    }

    suspend fun updateLastAckedSeq(seq: Long) {
        context.settingsDataStore.edit { prefs ->
            val current = prefs[Keys.LAST_ACKED_SEQ] ?: 0L
            if (seq > current) {
                prefs[Keys.LAST_ACKED_SEQ] = seq
            }
        }
    }
}

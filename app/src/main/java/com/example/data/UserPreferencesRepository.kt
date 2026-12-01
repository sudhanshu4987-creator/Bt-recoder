package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.util.Locale

enum class AppLanguage(val storageKey: String) {
    SYSTEM("system"),
    ENGLISH("en"),
    HINDI("hi");

    companion object {
        fun fromKey(key: String?): AppLanguage =
            entries.firstOrNull { it.storageKey == key } ?: SYSTEM
    }
}

data class TapMarker(
    val id: String,
    val xFraction: Float,
    val yFraction: Float,
)

data class UserPreferences(
    val masterMicEnabled: Boolean = false,
    val resumeMicOnReconnect: Boolean = false,
    val autoEnableOnConnect: Boolean = false,
    val preferredEarbudAddress: String? = null,
    val preferredEarbudName: String? = null,
    val startOnBoot: Boolean = false,
    val appLanguage: AppLanguage = AppLanguage.SYSTEM,
    val onboardingCompleted: Boolean = false,

    // Feature 1: Connect Session Voice Commands (offline Vosk, default OFF)
    val voiceCommandsEnabled: Boolean = false,
    val voiceSessionDurationSec: Int = 60,
    val cmdUnlockEnabled: Boolean = true,
    val cmdDataEnabled: Boolean = true,
    val allowUnlockByVoice: Boolean = false,

    // Feature 2: Unlock Macro Editor
    val unlockScreenshotPath: String? = null,
    val unlockMarkers: List<TapMarker> = emptyList(),
    val unlockTapDelayMs: Int = 300,
    val unlockWakeAndSwipeFirst: Boolean = true,
)

private val Context.btMicDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bt_mic_recorder_prefs",
)

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val MASTER_MIC_ENABLED = booleanPreferencesKey("master_mic_enabled")
        val RESUME_MIC_ON_RECONNECT = booleanPreferencesKey("resume_mic_on_reconnect")
        val AUTO_ENABLE_ON_CONNECT = booleanPreferencesKey("auto_enable_on_connect")
        val PREFERRED_EARBUD_ADDRESS = stringPreferencesKey("preferred_earbud_address")
        val PREFERRED_EARBUD_NAME = stringPreferencesKey("preferred_earbud_name")
        val START_ON_BOOT = booleanPreferencesKey("start_on_boot")
        val APP_LANGUAGE = stringPreferencesKey("app_language")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")

        val VOICE_COMMANDS_ENABLED = booleanPreferencesKey("voice_commands_enabled")
        val VOICE_SESSION_DURATION_SEC = intPreferencesKey("voice_session_duration_sec")
        val CMD_UNLOCK_ENABLED = booleanPreferencesKey("cmd_unlock_enabled")
        val CMD_DATA_ENABLED = booleanPreferencesKey("cmd_data_enabled")
        val ALLOW_UNLOCK_BY_VOICE = booleanPreferencesKey("allow_unlock_by_voice")

        val UNLOCK_SCREENSHOT_PATH = stringPreferencesKey("unlock_screenshot_path")
        val UNLOCK_MARKERS = stringPreferencesKey("unlock_markers_v1")
        val UNLOCK_TAP_DELAY_MS = intPreferencesKey("unlock_tap_delay_ms")
        val UNLOCK_WAKE_AND_SWIPE = booleanPreferencesKey("unlock_wake_and_swipe")
    }

    val preferencesFlow: Flow<UserPreferences> = context.btMicDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            val duration = prefs[Keys.VOICE_SESSION_DURATION_SEC] ?: 60
            val safeDuration = when (duration) {
                30, 60, 120 -> duration
                else -> 60
            }
            val safeDelay = (prefs[Keys.UNLOCK_TAP_DELAY_MS] ?: 300).coerceIn(100, 1500)

            UserPreferences(
                masterMicEnabled = prefs[Keys.MASTER_MIC_ENABLED] ?: false,
                resumeMicOnReconnect = prefs[Keys.RESUME_MIC_ON_RECONNECT] ?: false,
                autoEnableOnConnect = prefs[Keys.AUTO_ENABLE_ON_CONNECT] ?: false,
                preferredEarbudAddress = prefs[Keys.PREFERRED_EARBUD_ADDRESS]?.takeIf { it.isNotBlank() },
                preferredEarbudName = prefs[Keys.PREFERRED_EARBUD_NAME]?.takeIf { it.isNotBlank() },
                startOnBoot = prefs[Keys.START_ON_BOOT] ?: false,
                appLanguage = AppLanguage.fromKey(prefs[Keys.APP_LANGUAGE]),
                onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
                voiceCommandsEnabled = prefs[Keys.VOICE_COMMANDS_ENABLED] ?: false,
                voiceSessionDurationSec = safeDuration,
                cmdUnlockEnabled = prefs[Keys.CMD_UNLOCK_ENABLED] ?: true,
                cmdDataEnabled = prefs[Keys.CMD_DATA_ENABLED] ?: true,
                allowUnlockByVoice = prefs[Keys.ALLOW_UNLOCK_BY_VOICE] ?: false,
                unlockScreenshotPath = prefs[Keys.UNLOCK_SCREENSHOT_PATH]?.takeIf { it.isNotBlank() },
                unlockMarkers = decodeMarkers(prefs[Keys.UNLOCK_MARKERS]),
                unlockTapDelayMs = safeDelay,
                unlockWakeAndSwipeFirst = prefs[Keys.UNLOCK_WAKE_AND_SWIPE] ?: true,
            )
        }

    suspend fun snapshot(): UserPreferences = preferencesFlow.first()

    suspend fun setMasterMicEnabled(enabled: Boolean) {
        context.btMicDataStore.edit { it[Keys.MASTER_MIC_ENABLED] = enabled }
    }

    suspend fun setResumeMicOnReconnect(resume: Boolean) {
        context.btMicDataStore.edit { it[Keys.RESUME_MIC_ON_RECONNECT] = resume }
    }

    suspend fun setAutoEnableOnConnect(enabled: Boolean) {
        context.btMicDataStore.edit { it[Keys.AUTO_ENABLE_ON_CONNECT] = enabled }
    }

    suspend fun setPreferredEarbud(address: String?, name: String?) {
        context.btMicDataStore.edit { prefs ->
            if (address.isNullOrBlank()) {
                prefs.remove(Keys.PREFERRED_EARBUD_ADDRESS)
            } else {
                prefs[Keys.PREFERRED_EARBUD_ADDRESS] = address
            }
            if (name.isNullOrBlank()) {
                prefs.remove(Keys.PREFERRED_EARBUD_NAME)
            } else {
                prefs[Keys.PREFERRED_EARBUD_NAME] = name
            }
        }
    }

    suspend fun setStartOnBoot(enabled: Boolean) {
        context.btMicDataStore.edit { it[Keys.START_ON_BOOT] = enabled }
    }

    suspend fun setAppLanguage(language: AppLanguage) {
        context.btMicDataStore.edit { it[Keys.APP_LANGUAGE] = language.storageKey }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.btMicDataStore.edit { it[Keys.ONBOARDING_COMPLETED] = completed }
    }

    suspend fun setVoiceCommandsEnabled(enabled: Boolean) {
        context.btMicDataStore.edit { it[Keys.VOICE_COMMANDS_ENABLED] = enabled }
    }

    suspend fun setVoiceSessionDurationSec(seconds: Int) {
        val valid = when (seconds) {
            30, 60, 120 -> seconds
            else -> 60
        }
        context.btMicDataStore.edit { it[Keys.VOICE_SESSION_DURATION_SEC] = valid }
    }

    suspend fun setCmdUnlockEnabled(enabled: Boolean) {
        context.btMicDataStore.edit { it[Keys.CMD_UNLOCK_ENABLED] = enabled }
    }

    suspend fun setCmdDataEnabled(enabled: Boolean) {
        context.btMicDataStore.edit { it[Keys.CMD_DATA_ENABLED] = enabled }
    }

    suspend fun setAllowUnlockByVoice(allowed: Boolean) {
        context.btMicDataStore.edit { it[Keys.ALLOW_UNLOCK_BY_VOICE] = allowed }
    }

    suspend fun setUnlockScreenshotPath(path: String?) {
        context.btMicDataStore.edit { prefs ->
            if (path.isNullOrBlank()) {
                prefs.remove(Keys.UNLOCK_SCREENSHOT_PATH)
            } else {
                prefs[Keys.UNLOCK_SCREENSHOT_PATH] = path
            }
        }
    }

    suspend fun setUnlockMarkers(markers: List<TapMarker>) {
        val clamped = markers.take(MAX_UNLOCK_MARKERS).map { m ->
            m.copy(
                xFraction = m.xFraction.coerceIn(0f, 1f),
                yFraction = m.yFraction.coerceIn(0f, 1f),
            )
        }
        context.btMicDataStore.edit { it[Keys.UNLOCK_MARKERS] = encodeMarkers(clamped) }
    }

    suspend fun setUnlockTapDelayMs(delayMs: Int) {
        context.btMicDataStore.edit { it[Keys.UNLOCK_TAP_DELAY_MS] = delayMs.coerceIn(100, 1500) }
    }

    suspend fun setUnlockWakeAndSwipeFirst(enabled: Boolean) {
        context.btMicDataStore.edit { it[Keys.UNLOCK_WAKE_AND_SWIPE] = enabled }
    }

    companion object {
        const val MAX_UNLOCK_MARKERS = 6
        const val DEFAULT_RECOMMENDED_MARKERS = 4

        private fun encodeMarkers(markers: List<TapMarker>): String {
            return markers.joinToString(separator = ";") { marker ->
                val cleanId = marker.id.replace("|", "").replace(";", "")
                String.format(
                    Locale.US,
                    "%s|%.5f|%.5f",
                    cleanId,
                    marker.xFraction.coerceIn(0f, 1f),
                    marker.yFraction.coerceIn(0f, 1f),
                )
            }
        }

        private fun decodeMarkers(raw: String?): List<TapMarker> {
            if (raw.isNullOrBlank()) return emptyList()
            return raw.split(";")
                .mapNotNull { token ->
                    val parts = token.split("|")
                    if (parts.size != 3) return@mapNotNull null
                    val id = parts[0].ifBlank { return@mapNotNull null }
                    val x = parts[1].toFloatOrNull()?.coerceIn(0f, 1f) ?: return@mapNotNull null
                    val y = parts[2].toFloatOrNull()?.coerceIn(0f, 1f) ?: return@mapNotNull null
                    TapMarker(id = id, xFraction = x, yFraction = y)
                }
                .take(MAX_UNLOCK_MARKERS)
        }
    }
}

package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

enum class AppLanguage(val storageKey: String) {
    SYSTEM("system"),
    ENGLISH("en"),
    HINDI("hi");

    companion object {
        fun fromKey(key: String?): AppLanguage =
            entries.firstOrNull { it.storageKey == key } ?: SYSTEM
    }
}

data class UserPreferences(
    val masterMicEnabled: Boolean = false,
    val autoEnableOnConnect: Boolean = false,
    val preferredEarbudAddress: String? = null,
    val preferredEarbudName: String? = null,
    val startOnBoot: Boolean = false,
    val appLanguage: AppLanguage = AppLanguage.SYSTEM,
    val onboardingCompleted: Boolean = false,
)

private val Context.btMicDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bt_mic_recorder_prefs",
)

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val MASTER_MIC_ENABLED = booleanPreferencesKey("master_mic_enabled")
        val AUTO_ENABLE_ON_CONNECT = booleanPreferencesKey("auto_enable_on_connect")
        val PREFERRED_EARBUD_ADDRESS = stringPreferencesKey("preferred_earbud_address")
        val PREFERRED_EARBUD_NAME = stringPreferencesKey("preferred_earbud_name")
        val START_ON_BOOT = booleanPreferencesKey("start_on_boot")
        val APP_LANGUAGE = stringPreferencesKey("app_language")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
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
            UserPreferences(
                masterMicEnabled = prefs[Keys.MASTER_MIC_ENABLED] ?: false,
                autoEnableOnConnect = prefs[Keys.AUTO_ENABLE_ON_CONNECT] ?: false,
                preferredEarbudAddress = prefs[Keys.PREFERRED_EARBUD_ADDRESS]?.takeIf { it.isNotBlank() },
                preferredEarbudName = prefs[Keys.PREFERRED_EARBUD_NAME]?.takeIf { it.isNotBlank() },
                startOnBoot = prefs[Keys.START_ON_BOOT] ?: false,
                appLanguage = AppLanguage.fromKey(prefs[Keys.APP_LANGUAGE]),
                onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
            )
        }

    suspend fun snapshot(): UserPreferences = preferencesFlow.first()

    suspend fun setMasterMicEnabled(enabled: Boolean) {
        context.btMicDataStore.edit { it[Keys.MASTER_MIC_ENABLED] = enabled }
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
}

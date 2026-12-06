package com.nazatric.extractxiso.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

/** Theme choice for the Appearance section. */
enum class ThemeMode(val label: String) {
    System("System"),
    Light("Light"),
    Dark("Dark"),
}

/** Where the app remembers the last destination and format. */
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.System,
    val dynamicColor: Boolean = true,
    val defaultOutputUri: String = "",
    val defaultOutputName: String = "",
    val defaultFormat: OutputKind = OutputKind.Iso,
    val compression: CompressionLevel = CompressionLevel.Balanced,
    val overwrite: OverwritePolicy = OverwritePolicy.Ask,
    val keepScreenOn: Boolean = false,
    val verifyAfterWrite: Boolean = true,
    val scrubUnusedSpace: Boolean = true,
    val skipSystemUpdate: Boolean = false,
    val keepSystemUpdate: Boolean = true,
    val lastSourceUri: String = "",
    val jobsCompleted: Long = 0,
)

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

private object Keys {
    val themeMode = stringPreferencesKey("theme_mode")
    val dynamicColor = booleanPreferencesKey("dynamic_color")
    val defaultOutputUri = stringPreferencesKey("default_output_uri")
    val defaultOutputName = stringPreferencesKey("default_output_name")
    val defaultFormat = intPreferencesKey("default_format")
    val compression = intPreferencesKey("compression")
    val overwrite = stringPreferencesKey("overwrite")
    val keepScreenOn = booleanPreferencesKey("keep_screen_on")
    val verify = booleanPreferencesKey("verify_after_write")
    val scrub = booleanPreferencesKey("scrub_unused_space")
    val skipSystemUpdate = booleanPreferencesKey("skip_system_update")
    val lastSourceUri = stringPreferencesKey("last_source_uri")
    val jobsCompleted = longPreferencesKey("jobs_completed")
}

class SettingsRepository(context: Context) {

    private val store = context.applicationContext.settingsStore

    val settings: Flow<AppSettings> = store.data
        .catch { cause -> if (cause is IOException) emit(emptyPreferences()) else throw cause }
        .map { preferences ->
            AppSettings(
                themeMode = ThemeMode.entries.firstOrNull { it.name == preferences[Keys.themeMode] }
                    ?: ThemeMode.System,
                dynamicColor = preferences[Keys.dynamicColor] ?: true,
                defaultOutputUri = preferences[Keys.defaultOutputUri].orEmpty(),
                defaultOutputName = preferences[Keys.defaultOutputName].orEmpty(),
                defaultFormat = OutputKind.fromCode(preferences[Keys.defaultFormat] ?: OutputKind.Iso.code),
                compression = CompressionLevel.fromCode(
                    preferences[Keys.compression] ?: CompressionLevel.Balanced.code,
                ),
                overwrite = OverwritePolicy.fromName(preferences[Keys.overwrite]),
                keepScreenOn = preferences[Keys.keepScreenOn] ?: false,
                verifyAfterWrite = preferences[Keys.verify] ?: true,
                scrubUnusedSpace = preferences[Keys.scrub] ?: true,
                skipSystemUpdate = preferences[Keys.skipSystemUpdate] ?: false,
                keepSystemUpdate = !(preferences[Keys.skipSystemUpdate] ?: false),
                lastSourceUri = preferences[Keys.lastSourceUri].orEmpty(),
                jobsCompleted = preferences[Keys.jobsCompleted] ?: 0L,
            )
        }

    suspend fun setThemeMode(mode: ThemeMode) = edit { it[Keys.themeMode] = mode.name }

    suspend fun setDynamicColor(enabled: Boolean) = edit { it[Keys.dynamicColor] = enabled }

    suspend fun setDefaultDestination(uri: String, name: String) = edit {
        it[Keys.defaultOutputUri] = uri
        it[Keys.defaultOutputName] = name
    }

    suspend fun setDefaultFormat(kind: OutputKind) = edit { it[Keys.defaultFormat] = kind.code }

    suspend fun setCompression(level: CompressionLevel) = edit { it[Keys.compression] = level.code }

    suspend fun setOverwrite(policy: OverwritePolicy) = edit { it[Keys.overwrite] = policy.name }

    suspend fun setKeepScreenOn(enabled: Boolean) = edit { it[Keys.keepScreenOn] = enabled }

    suspend fun setVerify(enabled: Boolean) = edit { it[Keys.verify] = enabled }

    suspend fun setScrub(enabled: Boolean) = edit { it[Keys.scrub] = enabled }

    suspend fun setSkipSystemUpdate(skip: Boolean) = edit { it[Keys.skipSystemUpdate] = skip }

    suspend fun setLastSource(uri: String) = edit { it[Keys.lastSourceUri] = uri }

    suspend fun recordCompletedJob() = edit {
        it[Keys.jobsCompleted] = (it[Keys.jobsCompleted] ?: 0L) + 1L
    }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        store.edit { preferences -> block(preferences) }
    }
}

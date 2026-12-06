package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.engine.OsflEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.osflDataStore: DataStore<Preferences> by preferencesDataStore(name = "osfl_settings")

enum class NotifyGradeFilter(val wire: String, val label: String) {
    ALL_GRADES("all", "A and A+"),
    A_PLUS_ONLY("A+", "A+ only");

    companion object {
        fun fromWire(value: String?): NotifyGradeFilter =
            if (value == "A+") A_PLUS_ONLY else ALL_GRADES
    }
}

data class UserSettings(
    val selectedTfs: Set<String> = setOf("15m"),
    val sideFilter: String = "all",
    val gradeFilter: String = "all",
    val bookFilter: String = "actionable",
    val minVolumeText: String = "2M",
    val weekdaysOnly: Boolean = true,
    val macroOnly: Boolean = true,
    val backgroundScanEnabled: Boolean = false,
    val scanIntervalMinutes: Int = 1,
    val notifyGradeFilter: NotifyGradeFilter = NotifyGradeFilter.ALL_GRADES,
    val notifySmtOnly: Boolean = false,
    val soundEnabled: Boolean = true,
    val vibrationEnabled: Boolean = true,
    val quietHoursEnabled: Boolean = false,
    val quietStartMinutes: Int = 22 * 60,
    val quietEndMinutes: Int = 7 * 60,
    val mutedUntilEpochMs: Long = 0L,
    val onboardingCompleted: Boolean = false,
)

@Singleton
class SettingsStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private object Keys {
        val SELECTED_TFS = stringSetPreferencesKey("selected_tfs")
        val SIDE_FILTER = stringPreferencesKey("side_filter")
        val GRADE_FILTER = stringPreferencesKey("grade_filter")
        val BOOK_FILTER = stringPreferencesKey("book_filter")
        val MIN_VOLUME_TEXT = stringPreferencesKey("min_volume_text")
        val WEEKDAYS_ONLY = booleanPreferencesKey("weekdays_only")
        val MACRO_ONLY = booleanPreferencesKey("macro_only")
        val BACKGROUND_SCAN_ENABLED = booleanPreferencesKey("background_scan_enabled")
        val SCAN_INTERVAL_MINUTES = intPreferencesKey("scan_interval_minutes")
        val NOTIFY_GRADE_FILTER = stringPreferencesKey("notify_grade_filter")
        val NOTIFY_SMT_ONLY = booleanPreferencesKey("notify_smt_only")
        val SOUND_ENABLED = booleanPreferencesKey("sound_enabled")
        val VIBRATION_ENABLED = booleanPreferencesKey("vibration_enabled")
        val QUIET_HOURS_ENABLED = booleanPreferencesKey("quiet_hours_enabled")
        val QUIET_START_MINUTES = intPreferencesKey("quiet_start_minutes")
        val QUIET_END_MINUTES = intPreferencesKey("quiet_end_minutes")
        val MUTED_UNTIL_EPOCH_MS = longPreferencesKey("muted_until_epoch_ms")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
    }

    val settingsFlow: Flow<UserSettings> = context.osflDataStore.data.map { prefs ->
        val rawTfs = prefs[Keys.SELECTED_TFS]?.filter { OsflEngine.TF_MS.containsKey(it) }?.toSet()
        UserSettings(
            selectedTfs = if (rawTfs.isNullOrEmpty()) setOf("15m") else rawTfs,
            sideFilter = prefs[Keys.SIDE_FILTER] ?: "all",
            gradeFilter = prefs[Keys.GRADE_FILTER] ?: "all",
            bookFilter = prefs[Keys.BOOK_FILTER]?.takeIf { it == "actionable" || it == "recent" } ?: "actionable",
            minVolumeText = prefs[Keys.MIN_VOLUME_TEXT]?.takeIf { it.isNotBlank() } ?: "2M",
            weekdaysOnly = prefs[Keys.WEEKDAYS_ONLY] ?: true,
            macroOnly = prefs[Keys.MACRO_ONLY] ?: true,
            backgroundScanEnabled = prefs[Keys.BACKGROUND_SCAN_ENABLED] ?: false,
            scanIntervalMinutes = prefs[Keys.SCAN_INTERVAL_MINUTES]?.takeIf { it in VALID_INTERVALS } ?: 1,
            notifyGradeFilter = NotifyGradeFilter.fromWire(prefs[Keys.NOTIFY_GRADE_FILTER]),
            notifySmtOnly = prefs[Keys.NOTIFY_SMT_ONLY] ?: false,
            soundEnabled = prefs[Keys.SOUND_ENABLED] ?: true,
            vibrationEnabled = prefs[Keys.VIBRATION_ENABLED] ?: true,
            quietHoursEnabled = prefs[Keys.QUIET_HOURS_ENABLED] ?: false,
            quietStartMinutes = prefs[Keys.QUIET_START_MINUTES] ?: (22 * 60),
            quietEndMinutes = prefs[Keys.QUIET_END_MINUTES] ?: (7 * 60),
            mutedUntilEpochMs = prefs[Keys.MUTED_UNTIL_EPOCH_MS] ?: 0L,
            onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
        )
    }

    suspend fun current(): UserSettings = settingsFlow.first()

    suspend fun toggleTimeframe(tf: String) {
        if (!OsflEngine.TF_MS.containsKey(tf)) return
        context.osflDataStore.edit { prefs ->
            val current = prefs[Keys.SELECTED_TFS]?.filter { OsflEngine.TF_MS.containsKey(it) }?.toMutableSet()
                ?: mutableSetOf("15m")
            if (tf in current) {
                if (current.size > 1) current.remove(tf)
            } else {
                current.add(tf)
            }
            prefs[Keys.SELECTED_TFS] = current
        }
    }

    suspend fun setSideFilter(side: String) = updateString(Keys.SIDE_FILTER, side)
    suspend fun setGradeFilter(grade: String) = updateString(Keys.GRADE_FILTER, grade)
    suspend fun setBookFilter(book: String) = updateString(Keys.BOOK_FILTER, book)
    suspend fun setMinVolumeText(vol: String) = updateString(Keys.MIN_VOLUME_TEXT, vol.ifBlank { "2M" })
    suspend fun setWeekdaysOnly(enabled: Boolean) = updateBool(Keys.WEEKDAYS_ONLY, enabled)
    suspend fun setMacroOnly(enabled: Boolean) = updateBool(Keys.MACRO_ONLY, enabled)
    suspend fun setBackgroundScanEnabled(enabled: Boolean) = updateBool(Keys.BACKGROUND_SCAN_ENABLED, enabled)
    suspend fun setScanIntervalMinutes(minutes: Int) {
        val valid = if (minutes in VALID_INTERVALS) minutes else 1
        context.osflDataStore.edit { it[Keys.SCAN_INTERVAL_MINUTES] = valid }
    }
    suspend fun setNotifyGradeFilter(filter: NotifyGradeFilter) = updateString(Keys.NOTIFY_GRADE_FILTER, filter.wire)
    suspend fun setNotifySmtOnly(enabled: Boolean) = updateBool(Keys.NOTIFY_SMT_ONLY, enabled)
    suspend fun setSoundEnabled(enabled: Boolean) = updateBool(Keys.SOUND_ENABLED, enabled)
    suspend fun setVibrationEnabled(enabled: Boolean) = updateBool(Keys.VIBRATION_ENABLED, enabled)
    suspend fun setQuietHoursEnabled(enabled: Boolean) = updateBool(Keys.QUIET_HOURS_ENABLED, enabled)
    suspend fun setQuietStartMinutes(minutes: Int) {
        context.osflDataStore.edit { it[Keys.QUIET_START_MINUTES] = minutes.coerceIn(0, 1439) }
    }
    suspend fun setQuietEndMinutes(minutes: Int) {
        context.osflDataStore.edit { it[Keys.QUIET_END_MINUTES] = minutes.coerceIn(0, 1439) }
    }
    suspend fun setMutedUntil(epochMs: Long) {
        context.osflDataStore.edit { it[Keys.MUTED_UNTIL_EPOCH_MS] = epochMs }
    }
    suspend fun setOnboardingCompleted(completed: Boolean) = updateBool(Keys.ONBOARDING_COMPLETED, completed)

    private suspend fun updateString(key: Preferences.Key<String>, value: String) {
        context.osflDataStore.edit { it[key] = value }
    }

    private suspend fun updateBool(key: Preferences.Key<Boolean>, value: Boolean) {
        context.osflDataStore.edit { it[key] = value }
    }

    companion object {
        val VALID_INTERVALS = listOf(1, 2, 5, 15)
    }
}

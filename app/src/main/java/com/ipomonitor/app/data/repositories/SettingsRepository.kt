package com.ipomonitor.app.data.repositories

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ipomonitor.app.domain.models.AppSettings
import com.ipomonitor.app.domain.models.DarkModePreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "ipo_monitor_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val GMP_THRESHOLD = doublePreferencesKey("gmp_threshold_percent")
        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        val DARK_MODE = stringPreferencesKey("dark_mode_preference")
        val DAILY_MONITORING_ENABLED = booleanPreferencesKey("daily_monitoring_enabled")
        val MONITORING_HOUR_IST = intPreferencesKey("monitoring_hour_ist")
        val MONITORING_MINUTE_IST = intPreferencesKey("monitoring_minute_ist")
        val NOTIFICATION_HOUR_IST = intPreferencesKey("notification_hour_ist")
        val NOTIFICATION_MINUTE_IST = intPreferencesKey("notification_minute_ist")
        val LAST_DAILY_RUN_AT = longPreferencesKey("last_daily_run_at")
        val LAST_DAILY_RUN_SUMMARY = stringPreferencesKey("last_daily_run_summary")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            gmpThresholdPercent = prefs[Keys.GMP_THRESHOLD] ?: 20.0,
            notificationsEnabled = prefs[Keys.NOTIFICATIONS_ENABLED] ?: true,
            darkMode = prefs[Keys.DARK_MODE]?.let { raw ->
                DarkModePreference.entries.firstOrNull { it.name == raw }
            } ?: DarkModePreference.LIGHT,
            dailyMonitoringEnabled = prefs[Keys.DAILY_MONITORING_ENABLED] ?: true,
            monitoringHourIst = prefs[Keys.MONITORING_HOUR_IST] ?: 12,
            monitoringMinuteIst = prefs[Keys.MONITORING_MINUTE_IST] ?: 15,
            notificationHourIst = prefs[Keys.NOTIFICATION_HOUR_IST] ?: 12,
            notificationMinuteIst = prefs[Keys.NOTIFICATION_MINUTE_IST] ?: 30,
            lastDailyRunAt = prefs[Keys.LAST_DAILY_RUN_AT],
            lastDailyRunSummary = prefs[Keys.LAST_DAILY_RUN_SUMMARY]
        )
    }

    suspend fun getSettings(): AppSettings = settingsFlow.first()

    suspend fun setGmpThresholdPercent(threshold: Double) {
        val clamped = threshold.coerceIn(0.0, 500.0)
        context.settingsDataStore.edit { it[Keys.GMP_THRESHOLD] = clamped }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.NOTIFICATIONS_ENABLED] = enabled }
    }

    suspend fun setDarkMode(mode: DarkModePreference) {
        context.settingsDataStore.edit { it[Keys.DARK_MODE] = mode.name }
    }

    suspend fun setDailyMonitoringEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.DAILY_MONITORING_ENABLED] = enabled }
    }

    suspend fun setMonitoringTimeIst(hour: Int, minute: Int) {
        context.settingsDataStore.edit {
            it[Keys.MONITORING_HOUR_IST] = hour.coerceIn(0, 23)
            it[Keys.MONITORING_MINUTE_IST] = minute.coerceIn(0, 59)
        }
    }

    suspend fun setNotificationTimeIst(hour: Int, minute: Int) {
        context.settingsDataStore.edit {
            it[Keys.NOTIFICATION_HOUR_IST] = hour.coerceIn(0, 23)
            it[Keys.NOTIFICATION_MINUTE_IST] = minute.coerceIn(0, 59)
        }
    }

    suspend fun recordDailyRun(timestampMillis: Long, summary: String) {
        context.settingsDataStore.edit {
            it[Keys.LAST_DAILY_RUN_AT] = timestampMillis
            it[Keys.LAST_DAILY_RUN_SUMMARY] = summary
        }
    }
}

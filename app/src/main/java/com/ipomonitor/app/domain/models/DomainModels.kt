package com.ipomonitor.app.domain.models

enum class IpoStatus(val label: String) {
    OPEN("Open"),
    UPCOMING("Upcoming"),
    CLOSED("Closed"),
    LISTED("Listed")
}

enum class NotificationType(val label: String) {
    GMP_ABOVE_THRESHOLD("GMP Alert"),
    GMP_UNAVAILABLE_3_CYCLES("GMP Unavailable")
}

enum class DarkModePreference(val label: String) {
    SYSTEM("System Default"),
    LIGHT("Light"),
    DARK("Dark")
}

data class AppSettings(
    val gmpThresholdPercent: Double = 20.0,
    val notificationsEnabled: Boolean = true,
    val darkMode: DarkModePreference = DarkModePreference.LIGHT,
    val dailyMonitoringEnabled: Boolean = true,
    val monitoringHourIst: Int = 12,
    val monitoringMinuteIst: Int = 15,
    val notificationHourIst: Int = 12,
    val notificationMinuteIst: Int = 30,
    val lastDailyRunAt: Long? = null,
    val lastDailyRunSummary: String? = null
)

package com.ipomonitor.app

import android.app.Application
import androidx.work.Configuration
import com.ipomonitor.app.workers.WorkScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class IpoMonitorApplication : Application(), Configuration.Provider {
    lateinit var container: AppContainer
        private set

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setMinimumLoggingLevel(android.util.Log.INFO)
            .build()

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.notificationHelper.createNotificationChannels()

        appScope.launch {
            runCatching {
                container.sourceManagerRepository.ensureDefaultSourcesSeeded()
                val settings = container.settingsRepository.getSettings()
                if (settings.dailyMonitoringEnabled) {
                    WorkScheduler.scheduleDailyMonitoring(
                        context = this@IpoMonitorApplication,
                        hourIst = settings.monitoringHourIst,
                        minuteIst = settings.monitoringMinuteIst,
                        notificationHourIst = settings.notificationHourIst,
                        notificationMinuteIst = settings.notificationMinuteIst,
                        replaceExistingPeriodic = false
                    )
                    val queuedDailyRecovery = WorkScheduler.scheduleMissedNoonRecoveryIfNeeded(
                        context = this@IpoMonitorApplication,
                        lastDailyRunAt = settings.lastDailyRunAt,
                        hourIst = settings.monitoringHourIst,
                        minuteIst = settings.monitoringMinuteIst
                    )
                    if (!queuedDailyRecovery) {
                        WorkScheduler.scheduleMissedThresholdNotificationIfNeeded(
                            context = this@IpoMonitorApplication,
                            hourIst = settings.notificationHourIst,
                            minuteIst = settings.notificationMinuteIst
                        )
                    }
                }
            }
        }
    }
}

package com.ipomonitor.app.workers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ipomonitor.app.IpoMonitorApplication
import com.ipomonitor.app.utils.IstTimeUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootRecoveryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != Intent.ACTION_TIME_CHANGED &&
            action != Intent.ACTION_TIMEZONE_CHANGED
        ) {
            return
        }

        val app = context.applicationContext as? IpoMonitorApplication ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val container = app.container
                val settings = container.settingsRepository.getSettings()
                if (settings.dailyMonitoringEnabled) {
                    WorkScheduler.scheduleDailyMonitoring(
                        context = context.applicationContext,
                        hourIst = settings.monitoringHourIst,
                        minuteIst = settings.monitoringMinuteIst,
                        notificationHourIst = settings.notificationHourIst,
                        notificationMinuteIst = settings.notificationMinuteIst,
                        replaceExistingPeriodic = false
                    )
                    val queuedDailyRecovery = WorkScheduler.scheduleMissedNoonRecoveryIfNeeded(
                        context = context.applicationContext,
                        lastDailyRunAt = settings.lastDailyRunAt,
                        hourIst = settings.monitoringHourIst,
                        minuteIst = settings.monitoringMinuteIst
                    )
                    if (!queuedDailyRecovery) {
                        WorkScheduler.scheduleMissedThresholdNotificationIfNeeded(
                            context = context.applicationContext,
                            hourIst = settings.notificationHourIst,
                            minuteIst = settings.notificationMinuteIst
                        )
                    }
                }

                val todayIso = IstTimeUtils.todayIsoIst()
                val activeRetries = container.database.retryStateDao().getActiveRetryStates(todayIso)
                val now = System.currentTimeMillis()
                for (state in activeRetries) {
                    val remainingSec = state.nextRetryAt?.let { ((it - now) / 1000L).coerceAtLeast(300L) }
                        ?: MonitoringOrchestrator.DEFAULT_RETRY_DELAY_SECONDS
                    WorkScheduler.scheduleRetryForIpo(
                        context = context.applicationContext,
                        ipoId = state.ipoId,
                        delaySeconds = remainingSec
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}

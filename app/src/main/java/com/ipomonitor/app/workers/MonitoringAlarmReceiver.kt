package com.ipomonitor.app.workers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ipomonitor.app.IpoMonitorApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MonitoringAlarmReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_DAILY_MONITORING = "com.ipomonitor.app.action.DAILY_MONITORING_ALARM"
        const val ACTION_THRESHOLD_NOTIFICATION = "com.ipomonitor.app.action.THRESHOLD_NOTIFICATION_ALARM"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != ACTION_DAILY_MONITORING && action != ACTION_THRESHOLD_NOTIFICATION) {
            return
        }

        val appContext = context.applicationContext
        val app = appContext as? IpoMonitorApplication ?: return
        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val settings = app.container.settingsRepository.getSettings()
                if (!settings.dailyMonitoringEnabled) return@launch

                when (action) {
                    ACTION_DAILY_MONITORING -> {
                        WorkScheduler.scheduleDailyMonitoringAlarm(
                            appContext,
                            settings.monitoringHourIst,
                            settings.monitoringMinuteIst
                        )
                        WorkScheduler.enqueueDailyMonitoringNow(appContext)
                    }

                    ACTION_THRESHOLD_NOTIFICATION -> {
                        WorkScheduler.scheduleThresholdNotificationAlarm(
                            appContext,
                            settings.notificationHourIst,
                            settings.notificationMinuteIst
                        )
                        WorkScheduler.enqueueThresholdNotificationNow(appContext)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}

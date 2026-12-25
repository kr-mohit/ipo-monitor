package com.ipomonitor.app.workers

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.ipomonitor.app.IpoMonitorApplication
import com.ipomonitor.app.utils.IstTimeUtils

class ThresholdNotificationWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? IpoMonitorApplication ?: return Result.failure()
        val container = app.container
        return try {
            val todayIso = IstTimeUtils.todayIsoIst()
            val settings = container.settingsRepository.getSettings()
            val ranToday = settings.lastDailyRunAt != null &&
                IstTimeUtils.todayIsoIst(settings.lastDailyRunAt) == todayIso
            if (!ranToday && settings.dailyMonitoringEnabled) {
                runCatching {
                    val outcome = container.monitoringOrchestrator.runDailyMonitoringPass()
                    for ((ipoId, delaySec) in outcome.retryTargets) {
                        WorkScheduler.scheduleRetryForIpo(applicationContext, ipoId, delaySec)
                    }
                }.onFailure { err ->
                    Log.w("ThresholdNotificationWorker", "Daily check before alert time failed; checking local data", err)
                }
            }
            container.monitoringOrchestrator.runThresholdNotificationPass()
            Result.success()
        } catch (e: Exception) {
            Log.e("ThresholdNotificationWorker", "Scheduled notification pass failed", e)
            Result.retry()
        }
    }
}

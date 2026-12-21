package com.ipomonitor.app.workers

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.ipomonitor.app.IpoMonitorApplication

class DailyMonitoringWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? IpoMonitorApplication
            ?: return Result.failure()
        val container = app.container

        return try {
            val outcome = container.monitoringOrchestrator.runDailyMonitoringPass()
            for ((ipoId, delaySec) in outcome.retryTargets) {
                WorkScheduler.scheduleRetryForIpo(applicationContext, ipoId, delaySec)
            }
            Result.success()
        } catch (e: Exception) {
            Log.e("DailyMonitoringWorker", "Daily monitoring pass failed", e)
            Result.retry()
        }
    }
}

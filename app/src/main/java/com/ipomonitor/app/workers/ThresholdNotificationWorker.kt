package com.ipomonitor.app.workers

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.ipomonitor.app.IpoMonitorApplication

class ThresholdNotificationWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? IpoMonitorApplication ?: return Result.failure()
        return try {
            app.container.monitoringOrchestrator.runThresholdNotificationPass()
            Result.success()
        } catch (e: Exception) {
            Log.e("ThresholdNotificationWorker", "Scheduled notification pass failed", e)
            Result.retry()
        }
    }
}

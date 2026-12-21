package com.ipomonitor.app.workers

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.ipomonitor.app.IpoMonitorApplication

class IpoRetryWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        const val KEY_IPO_ID = "key_ipo_id"
    }

    override suspend fun doWork(): Result {
        val ipoId = inputData.getString(KEY_IPO_ID) ?: return Result.failure()
        val app = applicationContext as? IpoMonitorApplication ?: return Result.failure()

        return try {
            when (val outcome = app.container.monitoringOrchestrator.runRetryPass(ipoId)) {
                RetryPassOutcome.Completed,
                RetryPassOutcome.StoppedIneligible -> Result.success()

                is RetryPassOutcome.ScheduleNext -> {
                    WorkScheduler.scheduleRetryForIpo(
                        context = applicationContext,
                        ipoId = ipoId,
                        delaySeconds = outcome.delaySeconds
                    )
                    Result.success()
                }
            }
        } catch (e: Exception) {
            Log.e("IpoRetryWorker", "Retry pass failed for IPO $ipoId; scheduling another pass", e)
            WorkScheduler.scheduleRetryForIpo(
                context = applicationContext,
                ipoId = ipoId,
                delaySeconds = MonitoringOrchestrator.DEFAULT_RETRY_DELAY_SECONDS
            )
            Result.success()
        }
    }
}

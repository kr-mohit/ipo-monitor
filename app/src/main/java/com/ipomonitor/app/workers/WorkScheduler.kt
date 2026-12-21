package com.ipomonitor.app.workers

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.ipomonitor.app.utils.IstTimeUtils
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

object WorkScheduler {
    const val PERIODIC_DAILY_WORK_NAME = "ipo_monitor_daily_noon_periodic"
    const val PERIODIC_NOTIFICATION_WORK_NAME = "ipo_monitor_threshold_notification_periodic"
    const val RECOVERY_DAILY_WORK_NAME = "ipo_monitor_daily_recovery"
    const val MANUAL_MONITORING_WORK_NAME = "ipo_monitor_manual_check"
    private const val RETRY_WORK_PREFIX = "ipo_monitor_retry_"

    fun retryWorkName(ipoId: String): String = "$RETRY_WORK_PREFIX$ipoId"

    private fun networkConstraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    fun scheduleDailyMonitoring(
        context: Context,
        hourIst: Int = 12,
        minuteIst: Int = 15,
        notificationHourIst: Int = 12,
        notificationMinuteIst: Int = 30
    ) {
        val delayMillis = computeDelayUntilNextIstTimeMillis(hourIst, minuteIst)
        val periodicRequest = PeriodicWorkRequestBuilder<DailyMonitoringWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_DAILY_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            periodicRequest
        )
        scheduleThresholdNotification(context, notificationHourIst, notificationMinuteIst)
    }

    fun scheduleThresholdNotification(context: Context, hourIst: Int, minuteIst: Int) {
        val delayMillis = computeDelayUntilNextIstTimeMillis(hourIst, minuteIst)
        val request = PeriodicWorkRequestBuilder<ThresholdNotificationWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_NOTIFICATION_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    fun scheduleMissedThresholdNotificationIfNeeded(context: Context, hourIst: Int, minuteIst: Int) {
        val now = ZonedDateTime.now(IstTimeUtils.IST_ZONE)
        val target = now.withHour(hourIst.coerceIn(0, 23))
            .withMinute(minuteIst.coerceIn(0, 59)).withSecond(0).withNano(0)
        if (now.isBefore(target)) return
        val request = OneTimeWorkRequestBuilder<ThresholdNotificationWorker>()
            .setConstraints(networkConstraints())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "ipo_monitor_threshold_notification_recovery",
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun cancelDailyMonitoring(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_DAILY_WORK_NAME)
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_NOTIFICATION_WORK_NAME)
    }

    fun scheduleMissedNoonRecoveryIfNeeded(
        context: Context,
        lastDailyRunAt: Long?,
        hourIst: Int = 12,
        minuteIst: Int = 15
    ) {
        val nowZoned = ZonedDateTime.now(IstTimeUtils.IST_ZONE)
        val todayTarget = nowZoned.withHour(hourIst).withMinute(minuteIst).withSecond(0).withNano(0)
        val ranToday = lastDailyRunAt != null &&
            IstTimeUtils.todayIsoIst(lastDailyRunAt) == IstTimeUtils.todayIsoIst()

        if (!nowZoned.isBefore(todayTarget) && !ranToday) {
            val request = OneTimeWorkRequestBuilder<DailyMonitoringWorker>()
                .setConstraints(networkConstraints())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                RECOVERY_DAILY_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }

    fun triggerImmediateMonitoringRun(context: Context) {
        val request = OneTimeWorkRequestBuilder<DailyMonitoringWorker>()
            .setConstraints(networkConstraints())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            MANUAL_MONITORING_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun scheduleRetryForIpo(
        context: Context,
        ipoId: String,
        delaySeconds: Long = MonitoringOrchestrator.DEFAULT_RETRY_DELAY_SECONDS
    ) {
        val inputData = Data.Builder()
            .putString(IpoRetryWorker.KEY_IPO_ID, ipoId)
            .build()

        val request = OneTimeWorkRequestBuilder<IpoRetryWorker>()
            .setInputData(inputData)
            .setInitialDelay(delaySeconds.coerceAtLeast(300L), TimeUnit.SECONDS)
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 5, TimeUnit.MINUTES)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            retryWorkName(ipoId),
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun computeDelayUntilNextIstTimeMillis(
        hourIst: Int,
        minuteIst: Int,
        nowZoned: ZonedDateTime = ZonedDateTime.now(IstTimeUtils.IST_ZONE)
    ): Long {
        var nextRun = nowZoned
            .withHour(hourIst.coerceIn(0, 23))
            .withMinute(minuteIst.coerceIn(0, 59))
            .withSecond(0)
            .withNano(0)
        if (!nextRun.isAfter(nowZoned)) {
            nextRun = nextRun.plusDays(1)
        }
        return Duration.between(nowZoned, nextRun).toMillis().coerceAtLeast(1000L)
    }
}

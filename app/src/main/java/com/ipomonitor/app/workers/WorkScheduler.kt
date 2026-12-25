package com.ipomonitor.app.workers

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.ipomonitor.app.utils.IstTimeUtils
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

object WorkScheduler {
    const val PERIODIC_DAILY_WORK_NAME = "ipo_monitor_daily_noon_periodic"
    const val PERIODIC_NOTIFICATION_WORK_NAME = "ipo_monitor_threshold_notification_periodic"
    const val RECOVERY_DAILY_WORK_NAME = "ipo_monitor_daily_recovery"
    const val RECOVERY_NOTIFICATION_WORK_NAME = "ipo_monitor_threshold_notification_recovery"
    const val ALARM_DAILY_WORK_NAME = "ipo_monitor_daily_alarm_run"
    const val ALARM_NOTIFICATION_WORK_NAME = "ipo_monitor_threshold_notification_alarm_run"
    const val MANUAL_MONITORING_WORK_NAME = "ipo_monitor_manual_check"
    private const val RETRY_WORK_PREFIX = "ipo_monitor_retry_"
    private const val REQUEST_CODE_DAILY_ALARM = 1001
    private const val REQUEST_CODE_NOTIFICATION_ALARM = 1002

    fun retryWorkName(ipoId: String): String = "$RETRY_WORK_PREFIX$ipoId"

    private fun networkConstraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    fun scheduleDailyMonitoring(
        context: Context,
        hourIst: Int = 12,
        minuteIst: Int = 15,
        notificationHourIst: Int = 12,
        notificationMinuteIst: Int = 30,
        replaceExistingPeriodic: Boolean = false
    ) {
        val delayMillis = computeDelayUntilNextIstTimeMillis(hourIst, minuteIst)
        val periodicRequest = PeriodicWorkRequestBuilder<DailyMonitoringWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .build()

        val policy = if (replaceExistingPeriodic) {
            ExistingPeriodicWorkPolicy.UPDATE
        } else {
            ExistingPeriodicWorkPolicy.KEEP
        }
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_DAILY_WORK_NAME,
            policy,
            periodicRequest
        )
        scheduleDailyMonitoringAlarm(context, hourIst, minuteIst)
        scheduleThresholdNotification(
            context = context,
            hourIst = notificationHourIst,
            minuteIst = notificationMinuteIst,
            replaceExistingPeriodic = replaceExistingPeriodic
        )
    }

    fun scheduleThresholdNotification(
        context: Context,
        hourIst: Int,
        minuteIst: Int,
        replaceExistingPeriodic: Boolean = false
    ) {
        val delayMillis = computeDelayUntilNextIstTimeMillis(hourIst, minuteIst)
        // No network constraint: the worker reads local DB first and only fetches if today's check was missed.
        val request = PeriodicWorkRequestBuilder<ThresholdNotificationWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .build()

        val policy = if (replaceExistingPeriodic) {
            ExistingPeriodicWorkPolicy.UPDATE
        } else {
            ExistingPeriodicWorkPolicy.KEEP
        }
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_NOTIFICATION_WORK_NAME,
            policy,
            request
        )
        scheduleThresholdNotificationAlarm(context, hourIst, minuteIst)
    }

    fun scheduleDailyMonitoringAlarm(context: Context, hourIst: Int, minuteIst: Int) {
        val triggerAtMillis = computeNextIstTriggerMillis(hourIst, minuteIst)
        scheduleAlarm(
            context = context,
            action = MonitoringAlarmReceiver.ACTION_DAILY_MONITORING,
            requestCode = REQUEST_CODE_DAILY_ALARM,
            triggerAtMillis = triggerAtMillis
        )
    }

    fun scheduleThresholdNotificationAlarm(context: Context, hourIst: Int, minuteIst: Int) {
        val triggerAtMillis = computeNextIstTriggerMillis(hourIst, minuteIst)
        scheduleAlarm(
            context = context,
            action = MonitoringAlarmReceiver.ACTION_THRESHOLD_NOTIFICATION,
            requestCode = REQUEST_CODE_NOTIFICATION_ALARM,
            triggerAtMillis = triggerAtMillis
        )
    }

    private fun scheduleAlarm(
        context: Context,
        action: String,
        requestCode: Int,
        triggerAtMillis: Long
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, MonitoringAlarmReceiver::class.java).apply {
            this.action = action
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val canUseExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        try {
            if (canUseExact) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pendingIntent
            )
        }
    }

    private fun cancelAlarm(context: Context, action: String, requestCode: Int) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, MonitoringAlarmReceiver::class.java).apply {
            this.action = action
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pendingIntent != null) {
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }
    }

    fun enqueueDailyMonitoringNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<DailyMonitoringWorker>()
            .setConstraints(networkConstraints())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            ALARM_DAILY_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun enqueueThresholdNotificationNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<ThresholdNotificationWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            ALARM_NOTIFICATION_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun scheduleMissedThresholdNotificationIfNeeded(context: Context, hourIst: Int, minuteIst: Int) {
        val now = ZonedDateTime.now(IstTimeUtils.IST_ZONE)
        val target = now.withHour(hourIst.coerceIn(0, 23))
            .withMinute(minuteIst.coerceIn(0, 59)).withSecond(0).withNano(0)
        if (now.isBefore(target)) return
        val request = OneTimeWorkRequestBuilder<ThresholdNotificationWorker>()
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            RECOVERY_NOTIFICATION_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun cancelDailyMonitoring(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_DAILY_WORK_NAME)
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_NOTIFICATION_WORK_NAME)
        cancelAlarm(context, MonitoringAlarmReceiver.ACTION_DAILY_MONITORING, REQUEST_CODE_DAILY_ALARM)
        cancelAlarm(context, MonitoringAlarmReceiver.ACTION_THRESHOLD_NOTIFICATION, REQUEST_CODE_NOTIFICATION_ALARM)
    }

    fun scheduleMissedNoonRecoveryIfNeeded(
        context: Context,
        lastDailyRunAt: Long?,
        hourIst: Int = 12,
        minuteIst: Int = 15
    ): Boolean {
        val nowZoned = ZonedDateTime.now(IstTimeUtils.IST_ZONE)
        val todayTarget = nowZoned.withHour(hourIst.coerceIn(0, 23))
            .withMinute(minuteIst.coerceIn(0, 59)).withSecond(0).withNano(0)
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
            return true
        }
        return false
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

    fun computeNextIstTriggerMillis(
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
        return nextRun.toInstant().toEpochMilli()
    }

    fun computeDelayUntilNextIstTimeMillis(
        hourIst: Int,
        minuteIst: Int,
        nowZoned: ZonedDateTime = ZonedDateTime.now(IstTimeUtils.IST_ZONE)
    ): Long {
        val triggerMillis = computeNextIstTriggerMillis(hourIst, minuteIst, nowZoned)
        return (triggerMillis - nowZoned.toInstant().toEpochMilli()).coerceAtLeast(1000L)
    }
}

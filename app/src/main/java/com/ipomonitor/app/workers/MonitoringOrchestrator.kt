package com.ipomonitor.app.workers

import com.ipomonitor.app.data.database.dao.IpoDao
import com.ipomonitor.app.data.database.dao.RetryStateDao
import com.ipomonitor.app.data.database.entities.GmpRecordEntity
import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.data.database.entities.RetryStateEntity
import com.ipomonitor.app.data.repositories.IpoRepository
import com.ipomonitor.app.data.repositories.SettingsRepository
import com.ipomonitor.app.domain.models.AppSettings
import com.ipomonitor.app.domain.models.NotificationType
import com.ipomonitor.app.domain.usecases.FallbackCycleResult
import com.ipomonitor.app.domain.usecases.GmpFallbackEngine
import com.ipomonitor.app.notifications.NotificationHelper
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalTime

data class DailyMonitoringOutcome(
    val closingTodayCount: Int,
    val succeededCount: Int,
    val retryTargets: List<Pair<String, Long>> // ipoId to delaySeconds
)

sealed class RetryPassOutcome {
    data object Completed : RetryPassOutcome()
    data object StoppedIneligible : RetryPassOutcome()
    data class ScheduleNext(val delaySeconds: Long) : RetryPassOutcome()
}

class MonitoringOrchestrator(
    private val ipoRepository: IpoRepository,
    private val ipoDao: IpoDao,
    private val retryStateDao: RetryStateDao,
    private val fallbackEngine: GmpFallbackEngine,
    private val settingsRepository: SettingsRepository,
    private val notificationHelper: NotificationHelper
) {
    private val orchestratorMutex = Mutex()

    companion object {
        const val DEFAULT_RETRY_DELAY_SECONDS = 300L // 5 minutes
        const val FAILURE_NOTIFY_CYCLE_THRESHOLD = 3
    }

    suspend fun runDailyMonitoringPass(
        nowMillis: Long = System.currentTimeMillis()
    ): DailyMonitoringOutcome = orchestratorMutex.withLock {
        val todayIso = IstTimeUtils.todayIsoIst(nowMillis)
        retryStateDao.deactivateStaleStates(todayIso)

        val settings = settingsRepository.getSettings()
        ipoRepository.refreshAllListingsAndGmp(resolveClosingTodayViaFallback = false)

        val closingTodayIpos = ipoDao.getIposClosingOn(todayIso)
        var succeeded = 0
        val retryTargets = mutableListOf<Pair<String, Long>>()

        for (ipo in closingTodayIpos) {
            val existingState = retryStateDao.getRetryState(ipo.id, todayIso)
            when (val cycle = fallbackEngine.executeSingleFallbackCycle(ipo)) {
                is FallbackCycleResult.Success -> {
                    succeeded++
                    val freshIpo = ipoDao.getIpoById(ipo.id) ?: ipo
                    handleSuccessfulGmp(freshIpo, cycle.savedRecord, existingState, settings, todayIso, nowMillis)
                }

                is FallbackCycleResult.AllSourcesFailed -> {
                    val delaySec = maxOf(
                        DEFAULT_RETRY_DELAY_SECONDS,
                        cycle.maxRetryAfterSeconds ?: DEFAULT_RETRY_DELAY_SECONDS
                    )
                    handleFailedCycle(ipo, existingState, cycle, settings, todayIso, nowMillis, delaySec)
                    if (cycle.hasRetryableFailure) retryTargets += ipo.id to delaySec
                }
            }
        }

        val summary = "Checked ${closingTodayIpos.size} closing-today IPO(s); $succeeded fetched, ${retryTargets.size} queued for retry."
        settingsRepository.recordDailyRun(nowMillis, summary)

        DailyMonitoringOutcome(
            closingTodayCount = closingTodayIpos.size,
            succeededCount = succeeded,
            retryTargets = retryTargets
        )
    }

    suspend fun runRetryPass(
        ipoId: String,
        nowMillis: Long = System.currentTimeMillis()
    ): RetryPassOutcome = orchestratorMutex.withLock {
        val todayIso = IstTimeUtils.todayIsoIst(nowMillis)
        retryStateDao.deactivateStaleStates(todayIso)

        val ipo = ipoDao.getIpoById(ipoId) ?: return@withLock RetryPassOutcome.StoppedIneligible
        if (ipo.closingDate != todayIso) {
            retryStateDao.getRetryState(ipoId, todayIso)?.let { state ->
                retryStateDao.upsertRetryState(state.copy(monitoringActive = false))
            }
            return@withLock RetryPassOutcome.StoppedIneligible
        }

        val existingState = retryStateDao.getRetryState(ipoId, todayIso)
        if (existingState != null && !existingState.monitoringActive) {
            return@withLock RetryPassOutcome.StoppedIneligible
        }

        val settings = settingsRepository.getSettings()
        when (val cycle = fallbackEngine.executeSingleFallbackCycle(ipo)) {
            is FallbackCycleResult.Success -> {
                val freshIpo = ipoDao.getIpoById(ipoId) ?: ipo
                handleSuccessfulGmp(freshIpo, cycle.savedRecord, existingState, settings, todayIso, nowMillis)
                RetryPassOutcome.Completed
            }

            is FallbackCycleResult.AllSourcesFailed -> {
                val delaySec = maxOf(
                    DEFAULT_RETRY_DELAY_SECONDS,
                    cycle.maxRetryAfterSeconds ?: DEFAULT_RETRY_DELAY_SECONDS
                )
                handleFailedCycle(ipo, existingState, cycle, settings, todayIso, nowMillis, delaySec)
                if (cycle.hasRetryableFailure) RetryPassOutcome.ScheduleNext(delaySec)
                else RetryPassOutcome.Completed
            }
        }
    }

    private suspend fun handleSuccessfulGmp(
        ipo: IpoEntity,
        savedRecord: GmpRecordEntity,
        existingState: RetryStateEntity?,
        settings: AppSettings,
        todayIso: String,
        nowMillis: Long
    ) {
        // Always calculate GMP % live from the current IPO issue price to avoid stale cached percentages.
        val pct = GmpCalculator.calculatePercentage(savedRecord.gmpRupees, ipo.issuePrice)
        val referenceTs = savedRecord.sourceUpdatedAt ?: savedRecord.fetchedAt
        val isFresh = !GmpCalculator.isStale(referenceTs, nowMillis)
        val meetsThreshold = GmpCalculator.isStrictlyAboveThreshold(pct, settings.gmpThresholdPercent)

        val alreadyDelivered = notificationHelper.hasDeliveredNotification(
            ipo.id,
            NotificationType.GMP_ABOVE_THRESHOLD
        )
        var alertSent = alreadyDelivered || (existingState?.aboveThresholdNotificationSent ?: false)
        if (ipo.closingDate == todayIso &&
            savedRecord.snapshotDate == todayIso &&
            !savedRecord.isManualEntry &&
            isFresh &&
            meetsThreshold &&
            !alertSent &&
            isNotificationTimeReached(settings, nowMillis)
        ) {
            val delivered = notificationHelper.sendAboveThresholdAlert(
                ipo = ipo,
                gmp = savedRecord,
                notificationsEnabled = settings.notificationsEnabled
            )
            alertSent = delivered || !settings.notificationsEnabled || !notificationHelper.hasNotificationPermission()
        }

        retryStateDao.upsertRetryState(
            RetryStateEntity(
                id = existingState?.id ?: 0L,
                ipoId = ipo.id,
                monitoringDate = todayIso,
                failedCycles = 0,
                lastAttemptAt = nowMillis,
                nextRetryAt = null,
                failureNotificationSent = existingState?.failureNotificationSent ?: false,
                aboveThresholdNotificationSent = alertSent,
                monitoringActive = false,
                lastFailureReason = null
            )
        )
    }

    suspend fun runThresholdNotificationPass(
        nowMillis: Long = System.currentTimeMillis()
    ): Int = orchestratorMutex.withLock {
        val todayIso = IstTimeUtils.todayIsoIst(nowMillis)
        val settings = settingsRepository.getSettings()
        if (!isNotificationTimeReached(settings, nowMillis)) return@withLock 0

        var sentOrRecorded = 0
        for (ipo in ipoDao.getIposClosingOn(todayIso)) {
            val existingState = retryStateDao.getRetryState(ipo.id, todayIso)
            val alreadyDelivered = notificationHelper.hasDeliveredNotification(
                ipo.id,
                NotificationType.GMP_ABOVE_THRESHOLD
            )
            if (alreadyDelivered || existingState?.aboveThresholdNotificationSent == true) continue

            val gmp = ipoRepository.getAutoGmpForDate(ipo.id, todayIso) ?: continue
            if (gmp.snapshotDate != todayIso || gmp.isManualEntry) continue
            val referenceTs = gmp.sourceUpdatedAt ?: gmp.fetchedAt
            if (GmpCalculator.isStale(referenceTs, nowMillis)) continue

            // Always calculate GMP % live from the latest IPO issue price.
            val pct = GmpCalculator.calculatePercentage(gmp.gmpRupees, ipo.issuePrice)
            if (!GmpCalculator.isStrictlyAboveThreshold(pct, settings.gmpThresholdPercent)) continue

            val delivered = notificationHelper.sendAboveThresholdAlert(ipo, gmp, settings.notificationsEnabled)
            if (delivered || !settings.notificationsEnabled || !notificationHelper.hasNotificationPermission()) {
                retryStateDao.upsertRetryState(
                    RetryStateEntity(
                        id = existingState?.id ?: 0L,
                        ipoId = ipo.id,
                        monitoringDate = todayIso,
                        failedCycles = existingState?.failedCycles ?: 0,
                        lastAttemptAt = existingState?.lastAttemptAt ?: nowMillis,
                        nextRetryAt = existingState?.nextRetryAt,
                        failureNotificationSent = existingState?.failureNotificationSent ?: false,
                        aboveThresholdNotificationSent = true,
                        monitoringActive = existingState?.monitoringActive ?: false,
                        lastFailureReason = existingState?.lastFailureReason
                    )
                )
                sentOrRecorded++
            }
        }
        sentOrRecorded
    }

    private fun isNotificationTimeReached(settings: AppSettings, nowMillis: Long): Boolean {
        val currentTime = Instant.ofEpochMilli(nowMillis).atZone(IstTimeUtils.IST_ZONE).toLocalTime()
        val notificationTime = LocalTime.of(settings.notificationHourIst, settings.notificationMinuteIst)
        return !currentTime.isBefore(notificationTime)
    }

    private suspend fun handleFailedCycle(
        ipo: IpoEntity,
        existingState: RetryStateEntity?,
        failure: FallbackCycleResult.AllSourcesFailed,
        settings: AppSettings,
        todayIso: String,
        nowMillis: Long,
        delaySeconds: Long
    ) {
        val newFailedCycles = (existingState?.failedCycles ?: 0) + 1
        val alreadyDelivered = notificationHelper.hasDeliveredNotification(
            ipo.id,
            NotificationType.GMP_UNAVAILABLE_3_CYCLES
        )
        var failureNotifSent = alreadyDelivered || (existingState?.failureNotificationSent ?: false)

        if (newFailedCycles >= FAILURE_NOTIFY_CYCLE_THRESHOLD && !failureNotifSent) {
            val delivered = notificationHelper.sendGmpUnavailableAlert(
                ipo = ipo,
                failedCycles = newFailedCycles,
                notificationsEnabled = settings.notificationsEnabled
            )
            failureNotifSent = delivered || !settings.notificationsEnabled || !notificationHelper.hasNotificationPermission()
        }

        val failureReason = failure.errors.entries.joinToString("; ") { "${it.key}: ${it.value}" }.take(250)

        retryStateDao.upsertRetryState(
            RetryStateEntity(
                id = existingState?.id ?: 0L,
                ipoId = ipo.id,
                monitoringDate = todayIso,
                failedCycles = newFailedCycles,
                lastAttemptAt = nowMillis,
                nextRetryAt = if (failure.hasRetryableFailure) nowMillis + (delaySeconds * 1000L) else null,
                failureNotificationSent = failureNotifSent,
                aboveThresholdNotificationSent = existingState?.aboveThresholdNotificationSent ?: false,
                monitoringActive = failure.hasRetryableFailure,
                lastFailureReason = failureReason
            )
        )
    }
}

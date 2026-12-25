package com.ipomonitor.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.ipomonitor.app.data.database.AppDatabase
import com.ipomonitor.app.data.database.entities.GmpRecordEntity
import com.ipomonitor.app.data.database.entities.GmpSourceEntity
import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.data.database.entities.NotificationRecordEntity
import com.ipomonitor.app.data.network.NetworkClient
import com.ipomonitor.app.data.repositories.IpoRepository
import com.ipomonitor.app.data.repositories.SettingsRepository
import com.ipomonitor.app.data.repositories.SourceManagerRepository
import com.ipomonitor.app.data.sources.GmpSourceAdapter
import com.ipomonitor.app.data.sources.ParsedGmpItem
import com.ipomonitor.app.data.sources.SingleIpoGmpResult
import com.ipomonitor.app.data.sources.SourceAdapterRegistry
import com.ipomonitor.app.data.sources.SourceFeedResult
import com.ipomonitor.app.domain.models.IpoStatus
import com.ipomonitor.app.domain.models.NotificationType
import com.ipomonitor.app.domain.usecases.FallbackCycleResult
import com.ipomonitor.app.domain.usecases.GmpFallbackEngine
import com.ipomonitor.app.notifications.NotificationHelper
import com.ipomonitor.app.utils.IstTimeUtils
import com.ipomonitor.app.workers.MonitoringOrchestrator
import com.ipomonitor.app.workers.RetryPassOutcome
import com.ipomonitor.app.workers.WorkScheduler
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
class SourceFallbackAndMonitoringTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var notificationHelper: NotificationHelper

    private class FakeAdapter(
        override val id: String,
        override val defaultName: String,
        override val defaultUrl: String,
        override val adapterIdentifier: String,
        var responder: (IpoEntity) -> SingleIpoGmpResult
    ) : GmpSourceAdapter {
        var callCount = 0
        override val supportsDirectGmp: Boolean = true
        override suspend fun fetchFeed(baseUrlOverride: String?): SourceFeedResult =
            SourceFeedResult(isSuccess = true)

        override suspend fun fetchGmpForIpo(
            ipo: IpoEntity,
            knownDirectUrl: String?,
            baseUrlOverride: String?
        ): SingleIpoGmpResult {
            callCount++
            return responder(ipo)
        }
    }

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settingsRepo = SettingsRepository(context)
        notificationHelper = NotificationHelper(context, db.notificationDao())

        val config = Configuration.Builder()
            .setMinimumLoggingLevel(android.util.Log.DEBUG)
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun seedThreeSources() {
        val sources = listOf(
            GmpSourceEntity("investorgain", "InvestorGain", "https://www.investorgain.com/", 1, true, null, null, "OK", "investorgain"),
            GmpSourceEntity("ipowatch", "IPOWatch", "https://ipowatch.in/", 2, true, null, null, "OK", "ipowatch"),
            GmpSourceEntity("ipoview", "IPOView", "https://ipoview.in/", 3, true, null, null, "OK", "ipoview")
        )
        db.gmpSourceDao().insertIgnore(sources)
    }

    private fun makeClosingTodayIpo(issuePrice: Double = 100.0): IpoEntity {
        val todayIso = IstTimeUtils.todayIsoIst()
        return IpoEntity(
            id = "test-ipo",
            ipoName = "Test Industries IPO",
            companyName = "Test Industries",
            issuePrice = issuePrice,
            priceBand = "₹$issuePrice",
            openingDate = todayIso,
            closingDate = todayIso,
            allotmentDate = null,
            listingDate = null,
            lotSize = 100,
            issueSize = "₹200 Cr",
            exchange = "NSE",
            status = IpoStatus.OPEN,
            lastFetchedAt = System.currentTimeMillis()
        )
    }

    private fun buildStack(adapters: Map<String, GmpSourceAdapter>): Pair<GmpFallbackEngine, MonitoringOrchestrator> {
        val registry = SourceAdapterRegistry(NetworkClient(), adapters)
        val sourceRepo = SourceManagerRepository(db.gmpSourceDao(), registry)
        val engine = GmpFallbackEngine(
            sourceManagerRepository = sourceRepo,
            gmpSourceDao = db.gmpSourceDao(),
            gmpDao = db.gmpDao(),
            ipoDao = db.ipoDao(),
            subscriptionDao = db.subscriptionDao(),
            ipoSourceLinkDao = db.ipoSourceLinkDao(),
            adapterRegistry = registry
        )
        val ipoRepo = IpoRepository(
            ipoDao = db.ipoDao(),
            gmpDao = db.gmpDao(),
            subscriptionDao = db.subscriptionDao(),
            gmpSourceDao = db.gmpSourceDao(),
            ipoSourceLinkDao = db.ipoSourceLinkDao(),
            notificationDao = db.notificationDao(),
            sourceManagerRepository = sourceRepo,
            adapterRegistry = registry,
            fallbackEngine = engine
        )
        val orchestrator = MonitoringOrchestrator(
            ipoRepository = ipoRepo,
            ipoDao = db.ipoDao(),
            retryStateDao = db.retryStateDao(),
            fallbackEngine = engine,
            settingsRepository = settingsRepo,
            notificationHelper = notificationHelper
        )
        return engine to orchestrator
    }

    @Test
    fun `first source succeeds and stops without calling lower priority sources`() = runTest {
        seedThreeSources()
        val ipo = makeClosingTodayIpo(100.0)
        db.ipoDao().upsertIpo(ipo)

        val a1 = FakeAdapter("investorgain", "InvestorGain", "https://www.investorgain.com/", "investorgain") {
            SingleIpoGmpResult.Found(
                ParsedGmpItem(it.id, it.ipoName, 25.0, "InvestorGain", "https://www.investorgain.com/gmp/1", System.currentTimeMillis())
            )
        }
        val a2 = FakeAdapter("ipowatch", "IPOWatch", "https://ipowatch.in/", "ipowatch") {
            SingleIpoGmpResult.NotAvailable("Should not be called")
        }
        val a3 = FakeAdapter("ipoview", "IPOView", "https://ipoview.in/", "ipoview") {
            SingleIpoGmpResult.NotAvailable("Should not be called")
        }

        val (engine, _) = buildStack(mapOf("investorgain" to a1, "ipowatch" to a2, "ipoview" to a3))
        val res = engine.executeSingleFallbackCycle(ipo)
        assertTrue(res is FallbackCycleResult.Success)
        assertEquals(1, a1.callCount)
        assertEquals(0, a2.callCount)
        assertEquals(0, a3.callCount)
    }

    @Test
    fun `investorgain failure falls back immediately to ipowatch then third source`() = runTest {
        seedThreeSources()
        val ipo = makeClosingTodayIpo(100.0)
        db.ipoDao().upsertIpo(ipo)

        val a1 = FakeAdapter("investorgain", "InvestorGain", "https://www.investorgain.com/", "investorgain") {
            SingleIpoGmpResult.NotAvailable("Timeout")
        }
        val a2 = FakeAdapter("ipowatch", "IPOWatch", "https://ipowatch.in/", "ipowatch") {
            SingleIpoGmpResult.NotAvailable("Not listed")
        }
        val a3 = FakeAdapter("ipoview", "IPOView", "https://ipoview.in/", "ipoview") {
            SingleIpoGmpResult.Found(
                ParsedGmpItem(it.id, it.ipoName, 28.0, "IPOView", "https://ipoview.in/", System.currentTimeMillis())
            )
        }

        val (engine, _) = buildStack(mapOf("investorgain" to a1, "ipowatch" to a2, "ipoview" to a3))
        val res = engine.executeSingleFallbackCycle(ipo)
        assertTrue(res is FallbackCycleResult.Success)
        assertEquals("IPOView", (res as FallbackCycleResult.Success).source.sourceName)
        assertEquals(1, a1.callCount)
        assertEquals(1, a2.callCount)
        assertEquals(1, a3.callCount)
    }

    @Test
    fun `three complete failed cycles trigger one failure notification and recover when GMP arrives`() = runTest {
        seedThreeSources()
        val ipo = makeClosingTodayIpo(100.0)
        db.ipoDao().upsertIpo(ipo)

        val a1 = FakeAdapter("investorgain", "InvestorGain", "https://www.investorgain.com/", "investorgain") {
            SingleIpoGmpResult.NotAvailable("503", isRateLimited = false)
        }
        val a2 = FakeAdapter("ipowatch", "IPOWatch", "https://ipowatch.in/", "ipowatch") {
            SingleIpoGmpResult.NotAvailable("429", isRateLimited = true, retryAfterSeconds = 420L)
        }
        val a3 = FakeAdapter("ipoview", "IPOView", "https://ipoview.in/", "ipoview") {
            SingleIpoGmpResult.NotAvailable("Empty")
        }

        val (_, orchestrator) = buildStack(mapOf("investorgain" to a1, "ipowatch" to a2, "ipoview" to a3))
        val todayIso = IstTimeUtils.todayIsoIst()

        // Cycle 1 (daily pass)
        val daily = orchestrator.runDailyMonitoringPass()
        assertEquals(1, daily.closingTodayCount)
        assertEquals(0, daily.succeededCount)
        assertEquals(1, daily.retryTargets.size)
        assertEquals(420L, daily.retryTargets.first().second) // respected Retry-After
        assertEquals(0, db.notificationDao().observeAllNotifications().first().size)

        // Cycle 2
        val retry2 = orchestrator.runRetryPass(ipo.id)
        assertTrue(retry2 is RetryPassOutcome.ScheduleNext)
        assertEquals(2, db.retryStateDao().getRetryState(ipo.id, todayIso)?.failedCycles)
        assertEquals(0, db.notificationDao().observeAllNotifications().first().size)

        // Cycle 3 -> sends ONE GMP failure notification, keeps monitoringActive = true
        val retry3 = orchestrator.runRetryPass(ipo.id)
        assertTrue(retry3 is RetryPassOutcome.ScheduleNext)
        val stateAfter3 = db.retryStateDao().getRetryState(ipo.id, todayIso)!!
        assertEquals(3, stateAfter3.failedCycles)
        assertTrue(stateAfter3.failureNotificationSent)
        assertTrue(stateAfter3.monitoringActive)
        val notifsAfter3 = db.notificationDao().observeAllNotifications().first()
        assertEquals(1, notifsAfter3.size)
        assertEquals(NotificationType.GMP_UNAVAILABLE_3_CYCLES, notifsAfter3.first().notificationType)

        // Cycle 4 -> still failing, must NOT duplicate failure notification
        orchestrator.runRetryPass(ipo.id)
        assertEquals(1, db.notificationDao().observeAllNotifications().first().size)
        assertEquals(4, a1.callCount) // restarted from source 1 every cycle
        assertEquals(4, a2.callCount)
        assertEquals(4, a3.callCount)

        // Cycle 5 -> InvestorGain recovers with 24% GMP (> 20%)
        a1.responder = {
            SingleIpoGmpResult.Found(
                ParsedGmpItem(it.id, it.ipoName, 24.0, "InvestorGain", "https://www.investorgain.com/gmp/1", System.currentTimeMillis())
            )
        }
        val retry5 = orchestrator.runRetryPass(ipo.id)
        assertTrue(retry5 is RetryPassOutcome.Completed)
        val recoveredState = db.retryStateDao().getRetryState(ipo.id, todayIso)!!
        assertFalse(recoveredState.monitoringActive)
        assertEquals(0, recoveredState.failedCycles)
        assertTrue(recoveredState.aboveThresholdNotificationSent)

        val notifsAfterRecovery = db.notificationDao().observeAllNotifications().first()
        assertEquals(2, notifsAfterRecovery.size)
        assertEquals(NotificationType.GMP_ABOVE_THRESHOLD, notifsAfterRecovery.first().notificationType)
    }

    @Test
    fun `exactly 20 percent GMP does not trigger above-20 alert`() = runTest {
        seedThreeSources()
        val ipo = makeClosingTodayIpo(100.0)
        db.ipoDao().upsertIpo(ipo)

        val a1 = FakeAdapter("investorgain", "InvestorGain", "https://www.investorgain.com/", "investorgain") {
            SingleIpoGmpResult.Found(
                ParsedGmpItem(it.id, it.ipoName, 20.0, "InvestorGain", "https://www.investorgain.com/gmp/1", System.currentTimeMillis())
            )
        }
        val (_, orchestrator) = buildStack(mapOf("investorgain" to a1))
        val outcome = orchestrator.runDailyMonitoringPass()
        assertEquals(1, outcome.succeededCount)
        assertEquals(0, db.notificationDao().observeAllNotifications().first().size)
    }

    @Test
    fun `workmanager schedules daily noon IST work and 5-minute retry with network constraint`() {
        val beforeNoon = ZonedDateTime.of(2026, 12, 17, 10, 0, 0, 0, IstTimeUtils.IST_ZONE)
        val delayToNoon = WorkScheduler.computeDelayUntilNextIstTimeMillis(12, 0, beforeNoon)
        assertEquals(2L * 3600L * 1000L, delayToNoon)

        val afterNoon = ZonedDateTime.of(2026, 12, 17, 13, 0, 0, 0, IstTimeUtils.IST_ZONE)
        val delayNextDay = WorkScheduler.computeDelayUntilNextIstTimeMillis(12, 0, afterNoon)
        assertEquals(23L * 3600L * 1000L, delayNextDay)

        WorkScheduler.scheduleDailyMonitoring(context, 12, 0)
        val dailyInfos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(WorkScheduler.PERIODIC_DAILY_WORK_NAME)
            .get()
        assertEquals(1, dailyInfos.size)
        assertEquals(WorkInfo.State.ENQUEUED, dailyInfos.first().state)
        assertEquals(NetworkType.CONNECTED, dailyInfos.first().constraints.requiredNetworkType)

        WorkScheduler.scheduleRetryForIpo(context, "test-ipo", 300L)
        val retryInfos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(WorkScheduler.retryWorkName("test-ipo"))
            .get()
        assertEquals(1, retryInfos.size)
        assertEquals(WorkInfo.State.ENQUEUED, retryInfos.first().state)
        assertEquals(NetworkType.CONNECTED, retryInfos.first().constraints.requiredNetworkType)

        // Threshold notification backup work should not require network connectivity.
        val notifInfos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(WorkScheduler.PERIODIC_NOTIFICATION_WORK_NAME)
            .get()
        assertEquals(1, notifInfos.size)
        assertEquals(WorkInfo.State.ENQUEUED, notifInfos.first().state)
        assertEquals(NetworkType.NOT_REQUIRED, notifInfos.first().constraints.requiredNetworkType)
    }

    @Test
    fun `delivered above threshold notification is never sent again on another day`() = runTest {
        seedThreeSources()
        val ipo = makeClosingTodayIpo(100.0)
        db.ipoDao().upsertIpo(ipo)

        val twoDaysAgo = System.currentTimeMillis() - (2L * 24L * 3600L * 1000L)
        db.notificationDao().insertNotification(
            NotificationRecordEntity(
                ipoId = ipo.id,
                ipoName = ipo.ipoName,
                notificationType = NotificationType.GMP_ABOVE_THRESHOLD,
                gmpPercentage = 25.0,
                sourceName = "InvestorGain",
                message = "Already notified earlier",
                createdAt = twoDaysAgo,
                deliveryAttempted = true,
                deliverySucceeded = true
            )
        )

        val todayIso = IstTimeUtils.todayIsoIst()
        val afterAlertMillis = ZonedDateTime.now(IstTimeUtils.IST_ZONE)
            .withHour(14).withMinute(0).withSecond(0).withNano(0)
            .toInstant().toEpochMilli()
        val gmp = GmpRecordEntity(
            ipoId = ipo.id,
            gmpRupees = 30.0,
            gmpPercentage = 30.0,
            sourceName = "InvestorGain",
            sourceUrl = "https://www.investorgain.com/",
            sourceUpdatedAt = afterAlertMillis,
            fetchedAt = afterAlertMillis,
            snapshotDate = todayIso,
            isManualEntry = false
        )
        db.gmpDao().insertGmpRecord(gmp)

        val (_, orchestrator) = buildStack(emptyMap())
        val sent = orchestrator.runThresholdNotificationPass(afterAlertMillis)
        assertEquals(0, sent)
        assertEquals(1, db.notificationDao().observeAllNotifications().first().size)
    }

    @Test
    fun `threshold pass recalculates percentage from live issue price instead of trusting stale cached percentage`() = runTest {
        seedThreeSources()
        // Issue price updated to 150, while cached gmpPercentage is stale at 25% (25/100).
        // Actual GMP % is 25 / 150 = 16.67% (below 20% threshold).
        val ipo = makeClosingTodayIpo(150.0)
        db.ipoDao().upsertIpo(ipo)

        val todayIso = IstTimeUtils.todayIsoIst()
        val afterAlertMillis = ZonedDateTime.now(IstTimeUtils.IST_ZONE)
            .withHour(14).withMinute(0).withSecond(0).withNano(0)
            .toInstant().toEpochMilli()
        db.gmpDao().insertGmpRecord(
            GmpRecordEntity(
                ipoId = ipo.id,
                gmpRupees = 25.0,
                gmpPercentage = 25.0,
                sourceName = "InvestorGain",
                sourceUrl = "https://www.investorgain.com/",
                sourceUpdatedAt = afterAlertMillis,
                fetchedAt = afterAlertMillis,
                snapshotDate = todayIso,
                isManualEntry = false
            )
        )

        val (_, orchestrator) = buildStack(emptyMap())
        val sent = orchestrator.runThresholdNotificationPass(afterAlertMillis)
        assertEquals(0, sent)
        assertEquals(0, db.notificationDao().observeAllNotifications().first().size)
    }

    @Test
    fun `daily monitoring pass with afternoon timestamp sends alert for strictly above threshold`() = runTest {
        seedThreeSources()
        val ipo = makeClosingTodayIpo(100.0)
        db.ipoDao().upsertIpo(ipo)

        val afterAlertMillis = ZonedDateTime.now(IstTimeUtils.IST_ZONE)
            .withHour(14).withMinute(0).withSecond(0).withNano(0)
            .toInstant().toEpochMilli()
        val a1 = FakeAdapter("investorgain", "InvestorGain", "https://www.investorgain.com/", "investorgain") {
            SingleIpoGmpResult.Found(
                ParsedGmpItem(it.id, it.ipoName, 25.0, "InvestorGain", "https://www.investorgain.com/gmp/1", afterAlertMillis)
            )
        }
        val (_, orchestrator) = buildStack(mapOf("investorgain" to a1))
        orchestrator.runDailyMonitoringPass(afterAlertMillis)
        assertEquals(1, db.notificationDao().observeAllNotifications().first().size)

        // Running threshold pass right after must NOT duplicate the notification.
        val secondSent = orchestrator.runThresholdNotificationPass(afterAlertMillis + 60_000L)
        assertEquals(0, secondSent)
        assertEquals(1, db.notificationDao().observeAllNotifications().first().size)
    }
}

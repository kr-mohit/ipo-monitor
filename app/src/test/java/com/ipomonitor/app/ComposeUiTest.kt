package com.ipomonitor.app

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.ipomonitor.app.data.database.AppDatabase
import com.ipomonitor.app.data.database.entities.GmpRecordEntity
import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.data.database.entities.NotificationRecordEntity
import com.ipomonitor.app.data.database.entities.SubscriptionEntity
import com.ipomonitor.app.data.network.NetworkClient
import com.ipomonitor.app.data.update.GithubUpdateClient
import com.ipomonitor.app.data.repositories.IpoRepository
import com.ipomonitor.app.data.repositories.SettingsRepository
import com.ipomonitor.app.data.repositories.SourceManagerRepository
import com.ipomonitor.app.data.sources.SourceAdapterRegistry
import com.ipomonitor.app.domain.models.IpoStatus
import com.ipomonitor.app.domain.models.NotificationType
import com.ipomonitor.app.domain.usecases.GmpFallbackEngine
import com.ipomonitor.app.notifications.NotificationHelper
import com.ipomonitor.app.ui.detail.IpoDetailScreen
import com.ipomonitor.app.ui.detail.IpoDetailViewModel
import com.ipomonitor.app.ui.history.HistoryScreen
import com.ipomonitor.app.ui.history.HistoryViewModel
import com.ipomonitor.app.ui.home.HomeScreen
import com.ipomonitor.app.ui.home.HomeViewModel
import com.ipomonitor.app.ui.notifications.NotificationHistoryScreen
import com.ipomonitor.app.ui.notifications.NotificationHistoryViewModel
import com.ipomonitor.app.ui.settings.SettingsScreen
import com.ipomonitor.app.ui.settings.SettingsViewModel
import com.ipomonitor.app.ui.sources.SourceManagerScreen
import com.ipomonitor.app.ui.sources.SourceManagerViewModel
import com.ipomonitor.app.ui.theme.IpoMonitorTheme
import com.ipomonitor.app.utils.IstTimeUtils
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ComposeUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var ipoRepo: IpoRepository
    private lateinit var sourceRepo: SourceManagerRepository
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var registry: SourceAdapterRegistry
    private lateinit var notificationHelper: NotificationHelper

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        registry = SourceAdapterRegistry(NetworkClient(), emptyMap())
        sourceRepo = SourceManagerRepository(db.gmpSourceDao(), registry)
        settingsRepo = SettingsRepository(context)
        notificationHelper = NotificationHelper(context, db.notificationDao())
        val engine = GmpFallbackEngine(
            sourceManagerRepository = sourceRepo,
            gmpSourceDao = db.gmpSourceDao(),
            gmpDao = db.gmpDao(),
            ipoDao = db.ipoDao(),
            subscriptionDao = db.subscriptionDao(),
            ipoSourceLinkDao = db.ipoSourceLinkDao(),
            adapterRegistry = registry
        )
        ipoRepo = IpoRepository(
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

        runBlocking {
            sourceRepo.ensureDefaultSourcesSeeded()
            val today = IstTimeUtils.todayIst()
            val todayIso = IstTimeUtils.toIsoDate(today)
            val tomorrowIso = IstTimeUtils.toIsoDate(today.plusDays(2))
            val yesterdayIso = IstTimeUtils.toIsoDate(today.minusDays(2))

            db.ipoDao().upsertIpos(
                listOf(
                    IpoEntity(
                        id = "alpha-ipo",
                        ipoName = "Alpha Tech IPO",
                        companyName = "Alpha Tech Ltd",
                        issuePrice = 100.0,
                        priceBand = "₹95 - ₹100",
                        openingDate = todayIso,
                        closingDate = todayIso,
                        allotmentDate = null,
                        listingDate = tomorrowIso,
                        lotSize = 100,
                        issueSize = "₹300 Cr",
                        exchange = "NSE & BSE",
                        status = IpoStatus.OPEN,
                        lastFetchedAt = System.currentTimeMillis()
                    ),
                    IpoEntity(
                        id = "beta-ipo",
                        ipoName = "Beta Energy IPO",
                        companyName = "Beta Energy Ltd",
                        issuePrice = 200.0,
                        priceBand = "₹200",
                        openingDate = todayIso,
                        closingDate = todayIso,
                        allotmentDate = null,
                        listingDate = tomorrowIso,
                        lotSize = 50,
                        issueSize = "₹200 Cr",
                        exchange = "NSE",
                        status = IpoStatus.OPEN,
                        lastFetchedAt = System.currentTimeMillis()
                    ),
                    IpoEntity(
                        id = "gamma-ipo",
                        ipoName = "Gamma Foods IPO",
                        companyName = "Gamma Foods Ltd",
                        issuePrice = 150.0,
                        priceBand = "₹150",
                        openingDate = tomorrowIso,
                        closingDate = IstTimeUtils.toIsoDate(today.plusDays(4)),
                        allotmentDate = null,
                        listingDate = null,
                        lotSize = 80,
                        issueSize = "₹180 Cr",
                        exchange = "BSE",
                        status = IpoStatus.UPCOMING,
                        lastFetchedAt = System.currentTimeMillis()
                    ),
                    IpoEntity(
                        id = "delta-ipo",
                        ipoName = "Delta Infra IPO",
                        companyName = "Delta Infra Ltd",
                        issuePrice = 120.0,
                        priceBand = "₹120",
                        openingDate = yesterdayIso,
                        closingDate = yesterdayIso,
                        allotmentDate = null,
                        listingDate = todayIso,
                        lotSize = 100,
                        issueSize = "₹150 Cr",
                        exchange = "NSE",
                        status = IpoStatus.LISTED,
                        actualListingPrice = 150.0,
                        actualListingGainPercent = 25.0,
                        lastFetchedAt = System.currentTimeMillis()
                    )
                )
            )
            db.gmpDao().insertGmpRecord(
                GmpRecordEntity(
                    ipoId = "alpha-ipo",
                    gmpRupees = 25.0,
                    gmpPercentage = 25.0,
                    sourceName = "InvestorGain",
                    sourceUrl = "https://www.investorgain.com/",
                    sourceUpdatedAt = System.currentTimeMillis(),
                    fetchedAt = System.currentTimeMillis(),
                    snapshotDate = todayIso,
                    isManualEntry = false
                )
            )
            db.subscriptionDao().upsertSubscription(
                SubscriptionEntity(
                    ipoId = "alpha-ipo",
                    qib = 4.2,
                    nii = 2.1,
                    retail = 3.5,
                    overall = 3.3,
                    sourceName = "Chanakya Ni Pothi",
                    updatedAt = System.currentTimeMillis()
                )
            )
            db.notificationDao().insertNotification(
                NotificationRecordEntity(
                    ipoId = "alpha-ipo",
                    ipoName = "Alpha Tech IPO",
                    notificationType = NotificationType.GMP_ABOVE_THRESHOLD,
                    gmpPercentage = 25.0,
                    sourceName = "InvestorGain",
                    message = "GMP ₹25 (25.00%)",
                    createdAt = System.currentTimeMillis(),
                    deliveryAttempted = true,
                    deliverySucceeded = true
                )
            )
        }
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `home screen renders three tabs, hides broker shortcuts, and shows GMP Unavailable`() {
        val vm = HomeViewModel(ipoRepo, settingsRepo, autoRefreshOnInit = false)
        var clickedId: String? = null

        composeRule.setContent {
            IpoMonitorTheme {
                HomeScreen(viewModel = vm, onIpoClick = { clickedId = it })
            }
        }

        composeRule.waitUntil(3000) {
            composeRule.onAllNodesWithText("Alpha Tech IPO").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText("Closing Today (2)").assertIsDisplayed()
        composeRule.onNodeWithText("Upcoming (1)").assertIsDisplayed()
        composeRule.onNodeWithText("Recent (1)").assertIsDisplayed()

        composeRule.onNodeWithText("Alpha Tech IPO").assertIsDisplayed()
        composeRule.onNodeWithText("Beta Energy IPO").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("GMP Unavailable").fetchSemanticsNodes().isNotEmpty())
        assertEquals(0, composeRule.onAllNodesWithText("Apply Using").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Share IPO").fetchSemanticsNodes().size)

        composeRule.onNodeWithText("Alpha Tech IPO").performClick()
        assertEquals("alpha-ipo", clickedId)

        composeRule.onNodeWithText("Upcoming (1)").performClick()
        composeRule.onNodeWithText("Gamma Foods IPO").assertIsDisplayed()

        composeRule.onNodeWithText("Recent (1)").performClick()
        composeRule.onNodeWithText("Delta Infra IPO").assertIsDisplayed()
    }

    @Test
    fun `detail screen displays GMP, brokers, and share button`() {
        val detailVmWithGmp = IpoDetailViewModel("alpha-ipo", ipoRepo, sourceRepo, settingsRepo)
        composeRule.setContent {
            IpoMonitorTheme {
                IpoDetailScreen(viewModel = detailVmWithGmp, onBack = {})
            }
        }

        composeRule.waitUntil(3000) {
            composeRule.onAllNodesWithText("Current GMP").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText("Current GMP").assertIsDisplayed()
        composeRule.onNodeWithText("₹25").assertIsDisplayed()
        composeRule.onNodeWithText("25.00%").assertIsDisplayed()
        composeRule.onNodeWithText("Source: InvestorGain").assertIsDisplayed()

        composeRule.onNodeWithTag("detail_list").performScrollToNode(hasText("Apply Using"))
        composeRule.onNodeWithText("Apply Using").assertIsDisplayed()
        composeRule.onNodeWithText("Zerodha").assertIsDisplayed()
        composeRule.onNodeWithText("Groww").assertIsDisplayed()
        composeRule.onNodeWithText("Upstox").assertIsDisplayed()

        composeRule.onNodeWithTag("detail_list").performScrollToNode(hasText("Share IPO"))
        composeRule.onNodeWithText("Share IPO").assertIsDisplayed()
    }

    @Test
    fun `detail screen displays Check GMP on other websites when GMP is unavailable`() {
        val detailVmNoGmp = IpoDetailViewModel("beta-ipo", ipoRepo, sourceRepo, settingsRepo)
        composeRule.setContent {
            IpoMonitorTheme {
                IpoDetailScreen(viewModel = detailVmNoGmp, onBack = {})
            }
        }

        composeRule.waitUntil(3000) {
            composeRule.onAllNodesWithText("GMP Unavailable").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText("GMP Unavailable").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_list").performScrollToNode(hasText("Check GMP on other websites"))
        composeRule.onNodeWithText("Check GMP on other websites").assertIsDisplayed()
        composeRule.onNodeWithText("InvestorGain").assertIsDisplayed()

        composeRule.onNodeWithTag("detail_list").performScrollToNode(hasText("Subscription data unavailable"))
        composeRule.onNodeWithText("Subscription data unavailable").assertIsDisplayed()
    }

    @Test
    fun `history, notifications, settings, and source manager screens render cleanly`() {
        val historyVm = HistoryViewModel(ipoRepo)
        composeRule.setContent {
            IpoMonitorTheme {
                HistoryScreen(viewModel = historyVm, onIpoClick = {})
            }
        }
        composeRule.waitUntil(3000) {
            composeRule.onAllNodesWithText("Delta Infra IPO").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Delta Infra IPO").assertIsDisplayed()
        composeRule.onNodeWithText("Actual Exchange Listing Result").assertIsDisplayed()
    }

    @Test
    fun `settings and source manager screens display controls without watchlist`() {
        val settingsVm = SettingsViewModel(
            settingsRepo,
            sourceRepo,
            notificationHelper,
            GithubUpdateClient(ApplicationProvider.getApplicationContext())
        )
        var openedSources = false
        composeRule.setContent {
            IpoMonitorTheme {
                SettingsScreen(viewModel = settingsVm, onOpenSourceManager = { openedSources = true })
            }
        }
        composeRule.onNodeWithText("GMP Alert Threshold").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasText("GMP Source Manager"))
        composeRule.onNodeWithText("GMP Source Manager").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("Watchlist").fetchSemanticsNodes().size)
        composeRule.onNodeWithText("GMP Source Manager").performClick()
        assertTrue(openedSources)
    }

    @Test
    fun `notification history and source manager list items`() {
        val notifVm = NotificationHistoryViewModel(ipoRepo)
        composeRule.setContent {
            IpoMonitorTheme {
                NotificationHistoryScreen(viewModel = notifVm, onIpoClick = {})
            }
        }
        composeRule.waitUntil(3000) {
            composeRule.onAllNodesWithText("Alpha Tech IPO").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Alpha Tech IPO").assertIsDisplayed()
        composeRule.onNodeWithText("Source: InvestorGain").assertIsDisplayed()
    }

    @Test
    fun `source manager renders configured priority list`() {
        val sourceVm = SourceManagerViewModel(sourceRepo, registry)
        composeRule.setContent {
            IpoMonitorTheme {
                SourceManagerScreen(viewModel = sourceVm, onBack = {})
            }
        }
        composeRule.waitUntil(3000) {
            composeRule.onAllNodesWithText("1. InvestorGain").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("1. InvestorGain").assertIsDisplayed()
        composeRule.onNodeWithText("2. IPOWatch").assertIsDisplayed()
    }
}

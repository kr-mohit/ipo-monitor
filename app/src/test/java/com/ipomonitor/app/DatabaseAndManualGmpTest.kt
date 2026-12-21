package com.ipomonitor.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.ipomonitor.app.data.database.AppDatabase
import com.ipomonitor.app.data.database.entities.GmpRecordEntity
import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.data.network.NetworkClient
import com.ipomonitor.app.data.repositories.IpoRepository
import com.ipomonitor.app.data.repositories.SourceManagerRepository
import com.ipomonitor.app.data.sources.SourceAdapterRegistry
import com.ipomonitor.app.domain.models.IpoStatus
import com.ipomonitor.app.domain.usecases.GmpFallbackEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DatabaseAndManualGmpTest {

    private lateinit var db: AppDatabase
    private lateinit var sourceRepo: SourceManagerRepository
    private lateinit var ipoRepo: IpoRepository

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val networkClient = NetworkClient()
        val registry = SourceAdapterRegistry(networkClient)
        sourceRepo = SourceManagerRepository(db.gmpSourceDao(), registry)
        val fallbackEngine = GmpFallbackEngine(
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
            fallbackEngine = fallbackEngine
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `historical snapshots across multiple days are preserved without overwriting`() = runTest {
        val ipo = IpoEntity(
            id = "carlsberg-india",
            ipoName = "Carlsberg India IPO",
            companyName = "Carlsberg India",
            issuePrice = 425.0,
            priceBand = "₹404 - ₹425",
            openingDate = "2026-12-17",
            closingDate = "2026-12-21",
            allotmentDate = "2026-12-22",
            listingDate = "2026-12-24",
            lotSize = 35,
            issueSize = "₹3672.80 Cr",
            exchange = "NSE & BSE",
            status = IpoStatus.OPEN,
            lastFetchedAt = 1000L
        )
        db.ipoDao().upsertIpo(ipo)

        db.gmpDao().insertGmpRecord(
            GmpRecordEntity(
                ipoId = ipo.id,
                gmpRupees = 80.0,
                gmpPercentage = 18.82,
                sourceName = "InvestorGain",
                sourceUrl = "https://www.investorgain.com/gmp/carlsberg-india-ipo/2343/",
                sourceUpdatedAt = 1000L,
                fetchedAt = 1000L,
                snapshotDate = "2026-12-15",
                isManualEntry = false
            )
        )
        db.gmpDao().insertGmpRecord(
            GmpRecordEntity(
                ipoId = ipo.id,
                gmpRupees = 100.0,
                gmpPercentage = 23.53,
                sourceName = "InvestorGain",
                sourceUrl = "https://www.investorgain.com/gmp/carlsberg-india-ipo/2343/",
                sourceUpdatedAt = 2000L,
                fetchedAt = 2000L,
                snapshotDate = "2026-12-17",
                isManualEntry = false
            )
        )

        val history = db.gmpDao().observeGmpHistory(ipo.id).first()
        assertEquals(2, history.size)
        assertEquals(80.0, history[0].gmpRupees, 0.01)
        assertEquals(100.0, history[1].gmpRupees, 0.01)
    }

    @Test
    fun `manual GMP entry is labeled manually entered and separated from website records`() = runTest {
        val ipo = IpoEntity(
            id = "abc-ipo",
            ipoName = "ABC IPO",
            companyName = "ABC Ltd",
            issuePrice = 200.0,
            priceBand = "₹200",
            openingDate = "2026-12-16",
            closingDate = "2026-12-17",
            allotmentDate = null,
            listingDate = "2026-12-22",
            lotSize = 50,
            issueSize = null,
            exchange = "NSE",
            status = IpoStatus.OPEN,
            lastFetchedAt = 1000L
        )
        db.ipoDao().upsertIpo(ipo)
        db.gmpDao().insertGmpRecord(
            GmpRecordEntity(
                ipoId = ipo.id,
                gmpRupees = 30.0,
                gmpPercentage = 15.0,
                sourceName = "IPOWatch",
                sourceUrl = "https://ipowatch.in/",
                sourceUpdatedAt = 1000L,
                fetchedAt = 1000L,
                snapshotDate = "2026-12-16",
                isManualEntry = false
            )
        )

        val saved = ipoRepo.saveManualGmp(ipo.id, 55.0, "Desk quote").getOrThrow()
        assertTrue(saved.isManualEntry)
        assertEquals("Manually entered", saved.sourceName)
        assertEquals(27.5, saved.gmpPercentage!!, 0.01)

        val updated = ipoRepo.updateManualGmp(saved.id, 60.0, "Revised").getOrThrow()
        assertEquals(30.0, updated.gmpPercentage!!, 0.01)
        assertEquals("Manually entered", updated.sourceName)

        ipoRepo.deleteManualGmp(saved.id)
        val remaining = db.gmpDao().observeGmpHistory(ipo.id).first()
        assertEquals(1, remaining.size)
        assertFalse(remaining.first().isManualEntry)
        assertEquals("IPOWatch", remaining.first().sourceName)
    }

    @Test
    fun `source manager seeds 11 sources in priority order and supports reordering`() = runTest {
        val sources = sourceRepo.getAllSources()
        assertEquals(11, sources.size)
        assertEquals("InvestorGain", sources[0].sourceName)
        assertEquals("IPOWatch", sources[1].sourceName)
        assertEquals("IPOGuide", sources[2].sourceName)
        assertEquals("Chanakya Ni Pothi", sources[3].sourceName)
        assertEquals("IPO Ji", sources[4].sourceName)
        assertEquals("IPO Index", sources[5].sourceName)

        sourceRepo.movePriority("ipowatch", -1)
        val reordered = sourceRepo.getAllSources()
        assertEquals("IPOWatch", reordered[0].sourceName)
        assertEquals(1, reordered[0].priority)
        assertEquals("InvestorGain", reordered[1].sourceName)
        assertEquals(2, reordered[1].priority)

        sourceRepo.setSourceEnabled("ipowatch", false)
        val enabled = sourceRepo.getEnabledSources()
        assertFalse(enabled.any { it.id == "ipowatch" })
        assertNotNull(db.gmpSourceDao().getSourceById("ipowatch"))
    }
}

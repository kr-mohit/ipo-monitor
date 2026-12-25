package com.ipomonitor.app

import com.ipomonitor.app.data.database.entities.GmpRecordEntity
import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.domain.models.IpoStatus
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils
import com.ipomonitor.app.utils.ShareHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GmpCalculatorTest {

    @Test
    fun `calculatePercentage computes exact formula and handles invalid inputs`() {
        assertEquals(24.5, GmpCalculator.calculatePercentage(85.75, 350.0)!!, 0.01)
        assertEquals(20.0, GmpCalculator.calculatePercentage(20.0, 100.0)!!, 0.001)
        assertNull(GmpCalculator.calculatePercentage(null, 350.0))
        assertNull(GmpCalculator.calculatePercentage(85.0, null))
        assertNull(GmpCalculator.calculatePercentage(85.0, 0.0))
        assertNull(GmpCalculator.calculatePercentage(85.0, -10.0))
        assertNull(GmpCalculator.calculatePercentage(Double.NaN, 100.0))
    }

    @Test
    fun `strictly above threshold rejects exact equality and missing values`() {
        assertTrue(GmpCalculator.isStrictlyAboveThreshold(20.01, 20.0))
        assertFalse(GmpCalculator.isStrictlyAboveThreshold(20.0, 20.0))
        assertFalse(GmpCalculator.isStrictlyAboveThreshold(19.99, 20.0))
        assertFalse(GmpCalculator.isStrictlyAboveThreshold(null, 20.0))
    }

    @Test
    fun `stale check flags records older than 6 hours`() {
        val now = 1_700_000_000_000L
        val fiveHoursAgo = now - (5L * 3600L * 1000L)
        val sixHoursExact = now - (6L * 3600L * 1000L)
        val sixHoursOneSecondAgo = now - (6L * 3600L * 1000L + 1000L)

        assertFalse(GmpCalculator.isStale(fiveHoursAgo, now))
        assertFalse(GmpCalculator.isStale(sixHoursExact, now))
        assertTrue(GmpCalculator.isStale(sixHoursOneSecondAgo, now))
        assertTrue(GmpCalculator.isStale(null, now))
    }

    @Test
    fun `validates rupee GMP and rejects invalid values`() {
        assertTrue(GmpCalculator.isValidGmpRupees(85.0, 350.0))
        assertTrue(GmpCalculator.isValidGmpRupees(0.0, 350.0))
        assertTrue(GmpCalculator.isValidGmpRupees(-20.0, 350.0))
        assertFalse(GmpCalculator.isValidGmpRupees(null, 350.0))
        assertFalse(GmpCalculator.isValidGmpRupees(Double.NaN, 350.0))
        assertFalse(GmpCalculator.isValidGmpRupees(Double.POSITIVE_INFINITY, 350.0))
        assertFalse(GmpCalculator.isValidGmpRupees(-400.0, 350.0))
    }

    @Test
    fun `normalizes and matches IPO names across sources`() {
        assertEquals("carlsberg-india", GmpCalculator.normalizeIpoId("Carlsberg India IPO"))
        assertTrue(GmpCalculator.ipoNamesMatch("Carlsberg India Limited", "Carlsberg India IPO"))
        assertTrue(GmpCalculator.ipoNamesMatch("Maharaja Polyfab BSE SME", "Maharaja Polyfab"))
        assertFalse(GmpCalculator.ipoNamesMatch("Carlsberg India", "Appl Containers"))
    }

    @Test
    fun `cleans trailing status and apply labels from source company names`() {
        assertEquals("ABC Industries", GmpCalculator.cleanIpoName("ABC Industries Closing Today Apply IPO"))
        assertEquals("NexGen Systems", GmpCalculator.cleanIpoName("NexGen Systems Open Today Apply IPO"))
        assertEquals("Acme Technologies", GmpCalculator.cleanIpoName("Acme Technologies Pvt. Ltd. IPO"))
    }

    @Test
    fun `flexible date parser handles Indian IPO formats`() {
        val ref = LocalDate.of(2026, 12, 17)
        assertEquals("2026-12-17", IstTimeUtils.parseFlexibleDateToIso("17-Dec", ref))
        assertEquals("2026-12-21", IstTimeUtils.parseFlexibleDateToIso("21 Dec 2026", ref))
        assertEquals("2027-01-04", IstTimeUtils.parseFlexibleDateToIso("4-Jan", ref))
        assertNull(IstTimeUtils.parseFlexibleDateToIso("TBA", ref))
    }

    @Test
    fun `share text uses concise alert format with detail link`() {
        val ipo = IpoEntity(
            id = "abc-ipo",
            ipoName = "ABC IPO",
            companyName = "ABC Ltd",
            issuePrice = 100.0,
            priceBand = "₹95 - ₹100",
            openingDate = "2026-12-22",
            closingDate = "2026-12-24",
            allotmentDate = "2026-12-25",
            listingDate = "2026-12-29",
            lotSize = 100,
            issueSize = "₹500 Cr",
            exchange = "NSE & BSE",
            status = IpoStatus.OPEN,
            lastFetchedAt = 1_700_000_000_000L
        )
        val gmp = GmpRecordEntity(
            ipoId = ipo.id,
            gmpRupees = 24.0,
            gmpPercentage = 24.0,
            sourceName = "InvestorGain",
            sourceUrl = "https://www.investorgain.com/",
            sourceUpdatedAt = 1_700_000_000_000L,
            fetchedAt = 1_700_000_000_000L,
            snapshotDate = "2026-12-24",
            isManualEntry = false
        )

        val expected = listOf(
            "IPO Alert!",
            "ABC IPO",
            "GMP: 24%",
            "Closing date: 24 December 2026",
            "View Details -> https://kr-mohit.github.io/ipo-monitor/?ipo=abc-ipo"
        ).joinToString("\n")
        assertEquals(expected, ShareHelper.buildShareText(ipo, gmp))

        val unavailableText = ShareHelper.buildShareText(ipo, null)
        assertTrue(unavailableText.contains("IPO Alert!\nABC IPO\nGMP: Unavailable\nClosing date: 24 December 2026"))
        assertTrue(unavailableText.contains("View Details -> https://kr-mohit.github.io/ipo-monitor/?ipo=abc-ipo"))
    }
}

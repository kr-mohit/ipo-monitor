package com.ipomonitor.app.data.sources

import com.ipomonitor.app.data.database.entities.GmpSourceEntity
import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.domain.models.IpoStatus

data class ParsedIpoItem(
    val id: String,
    val ipoName: String,
    val companyName: String,
    val issuePrice: Double? = null,
    val priceBand: String? = null,
    val openingDate: String? = null,
    val closingDate: String? = null,
    val allotmentDate: String? = null,
    val listingDate: String? = null,
    val lotSize: Int? = null,
    val issueSize: String? = null,
    val exchange: String? = null,
    val status: IpoStatus = IpoStatus.UPCOMING,
    val actualListingPrice: Double? = null,
    val actualListingGainPercent: Double? = null,
    val directSourceUrl: String? = null
)

data class ParsedGmpItem(
    val ipoId: String,
    val ipoName: String,
    val gmpRupees: Double,
    val sourceName: String,
    val sourceUrl: String,
    val sourceUpdatedAt: Long? = null,
    val issuePriceHint: Double? = null,
    val snapshotDate: String? = null
)

data class ParsedSubscriptionItem(
    val ipoId: String,
    val ipoName: String,
    val qib: Double? = null,
    val nii: Double? = null,
    val retail: Double? = null,
    val overall: Double? = null,
    val sourceName: String,
    val updatedAt: Long
)

data class SourceFeedResult(
    val ipos: List<ParsedIpoItem> = emptyList(),
    val gmps: List<ParsedGmpItem> = emptyList(),
    val subscriptions: List<ParsedSubscriptionItem> = emptyList(),
    val statusMessage: String = "OK",
    val isSuccess: Boolean = true,
    val isPermanentError: Boolean = false,
    val retryAfterSeconds: Long? = null
)

sealed class SingleIpoGmpResult {
    data class Found(
        val gmp: ParsedGmpItem,
        val historicalSnapshots: List<ParsedGmpItem> = emptyList(),
        val subscription: ParsedSubscriptionItem? = null,
        val directUrl: String? = null
    ) : SingleIpoGmpResult()

    data class NotAvailable(
        val reason: String,
        val isRateLimited: Boolean = false,
        val retryAfterSeconds: Long? = null,
        val isPermanentError: Boolean = false
    ) : SingleIpoGmpResult()
}

interface GmpSourceAdapter {
    val id: String
    val defaultName: String
    val defaultUrl: String
    val adapterIdentifier: String
    val supportsDirectGmp: Boolean

    suspend fun fetchFeed(baseUrlOverride: String? = null): SourceFeedResult

    suspend fun fetchGmpForIpo(
        ipo: IpoEntity,
        knownDirectUrl: String? = null,
        baseUrlOverride: String? = null
    ): SingleIpoGmpResult
}

object SourceCatalog {
    val defaultSources: List<GmpSourceEntity> = listOf(
        GmpSourceEntity(
            id = "investorgain",
            sourceName = "InvestorGain",
            sourceUrl = "https://www.investorgain.com/report/ipo-gmp-live/331/",
            priority = 1,
            isEnabled = true,
            lastSuccessfulFetch = null,
            lastError = null,
            lastStatus = "Verified",
            adapterIdentifier = "investorgain"
        ),
        GmpSourceEntity(
            id = "ipowatch",
            sourceName = "IPOWatch",
            sourceUrl = "https://ipowatch.in/ipo-grey-market-premium-latest-ipo-gmp/",
            priority = 2,
            isEnabled = true,
            lastSuccessfulFetch = null,
            lastError = null,
            lastStatus = "Verified",
            adapterIdentifier = "ipowatch"
        ),
        GmpSourceEntity(
            id = "ipoguide",
            sourceName = "IPOGuide",
            sourceUrl = "https://ipoguide.in/gmp.php?filter=all",
            priority = 3,
            isEnabled = true,
            lastSuccessfulFetch = null,
            lastError = null,
            lastStatus = "IPO and GMP feed",
            adapterIdentifier = "ipoguide"
        ),
        GmpSourceEntity(
            id = "chanakya",
            sourceName = "Chanakya Ni Pothi",
            sourceUrl = "https://chanakyanipothi.com/ipo-gmp/",
            priority = 4,
            isEnabled = true,
            lastSuccessfulFetch = null,
            lastError = null,
            lastStatus = "Subscription Verified",
            adapterIdentifier = "chanakya"
        ),
        GmpSourceEntity(
            id = "ipoji",
            sourceName = "IPO Ji",
            sourceUrl = "https://www.ipoji.com/ipo",
            priority = 5,
            isEnabled = true,
            lastSuccessfulFetch = null,
            lastError = null,
            lastStatus = "GMP Discontinued (SEBI)",
            adapterIdentifier = "ipoji"
        ),
        GmpSourceEntity(
            id = "ipoindex",
            sourceName = "IPO Index",
            sourceUrl = "https://ipoindex.in/",
            priority = 6,
            isEnabled = true,
            lastSuccessfulFetch = null,
            lastError = null,
            lastStatus = "No GMP Table",
            adapterIdentifier = "ipoindex"
        ),
        GmpSourceEntity(
            id = "finowings",
            sourceName = "Finowings",
            sourceUrl = "https://www.finowings.com/IPO/",
            priority = 7,
            isEnabled = true,
            lastSuccessfulFetch = null,
            lastError = null,
            lastStatus = "IPO Listings Only",
            adapterIdentifier = "finowings"
        ),
        GmpSourceEntity(
            id = "niftytrader",
            sourceName = "NiftyTrader",
            sourceUrl = "https://www.niftytrader.in/ipo",
            priority = 8,
            isEnabled = true,
            lastSuccessfulFetch = null,
            lastError = null,
            lastStatus = "Verified (FnoScan)",
            adapterIdentifier = "niftytrader"
        ),
        GmpSourceEntity(
            id = "gmpwala",
            sourceName = "GMPwala",
            sourceUrl = "https://gmpwala.com/",
            priority = 9,
            isEnabled = true,
            lastSuccessfulFetch = null,
            lastError = null,
            lastStatus = "Domain Unreachable",
            adapterIdentifier = "gmpwala"
        ),
        GmpSourceEntity(
            id = "ipoview",
            sourceName = "IPOView",
            sourceUrl = "https://ipoview.in/",
            priority = 10,
            isEnabled = true,
            lastSuccessfulFetch = null,
            lastError = null,
            lastStatus = "Verified",
            adapterIdentifier = "ipoview"
        ),
        GmpSourceEntity(
            id = "ipotree",
            sourceName = "ipoTree",
            sourceUrl = "https://ipotree.com/",
            priority = 11,
            isEnabled = true,
            lastSuccessfulFetch = null,
            lastError = null,
            lastStatus = "TLS Unreachable",
            adapterIdentifier = "ipotree"
        )
    )
}

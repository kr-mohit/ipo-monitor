package com.ipomonitor.app.data.sources

import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.data.network.HttpFetchResult
import com.ipomonitor.app.data.network.NetworkClient
import com.ipomonitor.app.domain.models.IpoStatus
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils
import org.jsoup.Jsoup
import java.time.Instant

class IpoGuideAdapter(
    networkClient: NetworkClient
) : BaseHtmlSourceAdapter(networkClient) {
    override val id: String = "ipoguide"
    override val defaultName: String = "IPOGuide"
    override val defaultUrl: String = "https://www.ipoguide.in/gmp.php?filter=all"
    override val adapterIdentifier: String = "ipoguide"
    override val supportsDirectGmp: Boolean = true

    override suspend fun fetchFeed(baseUrlOverride: String?): SourceFeedResult {
        val fetch = networkClient.fetchHtml(baseUrlOverride ?: defaultUrl)
        if (fetch !is HttpFetchResult.Success) return feedFailureFromHttp(fetch)

        val doc = Jsoup.parse(fetch.body, fetch.finalUrl)
        val table = doc.select("table").firstOrNull { candidate ->
            val headers = candidate.select("thead th, thead td").ifEmpty {
                candidate.selectFirst("tr")?.select("th,td").orEmpty()
            }.joinToString(" ") { it.text().lowercase() }
            ("ipo" in headers || "company" in headers) && "gmp" in headers
        } ?: return SourceFeedResult(
            isSuccess = false,
            statusMessage = "IPOGuide GMP table was not found"
        )

        val headerCells = table.select("thead tr").firstOrNull()?.select("th,td")
            ?: table.selectFirst("tr")?.select("th,td")
            ?: emptyList()
        val headers = headerCells.map { it.text().lowercase() }
        val companyIndex = headers.indexOfFirst { "ipo" in it || "company" in it }
        val priceIndex = headers.indexOfFirst { "price band" in it || it == "price" }
        val gmpIndex = headers.indexOfFirst { "gmp" in it }
        if (companyIndex < 0 || gmpIndex < 0) {
            return SourceFeedResult(isSuccess = false, statusMessage = "IPOGuide GMP table columns changed")
        }

        val ipos = mutableListOf<ParsedIpoItem>()
        val gmps = mutableListOf<ParsedGmpItem>()
        val rows = table.select("tbody tr").ifEmpty { table.select("tr").drop(1) }
        for (row in rows) {
            val cells = row.select("td")
            if (companyIndex >= cells.size || gmpIndex >= cells.size) continue
            val companyCell = cells[companyIndex]
            val rawName = companyCell.selectFirst("a")?.text()?.trim()
                ?.takeIf { it.isNotBlank() } ?: companyCell.text().trim()
            val companyName = GmpCalculator.cleanIpoName(
                rawName.replace(Regex("(?i)\\s+(OPEN|UPCOMING|CLOSED|LISTED)$"), "")
            )
            if (companyName.isBlank()) continue

            val ipoId = GmpCalculator.normalizeIpoId(companyName)
            val priceBand = cells.getOrNull(priceIndex)
                ?.text()
                ?.trim()
                ?.takeIf { it.isNotBlank() && it != "-" && it != "—" }
            val issuePrice = parseUpperIssuePrice(priceBand)
            val rawStatus = Regex("(?i)closing today|open|upcoming|draft|closed|listed")
                .find(rawName)?.value
            val status = when (rawStatus?.lowercase()) {
                "open", "closing today" -> IpoStatus.OPEN
                "closed" -> IpoStatus.CLOSED
                "listed" -> IpoStatus.LISTED
                else -> IpoStatus.UPCOMING
            }
            val directUrl = companyCell.selectFirst("a[href]")?.absUrl("href")
                ?.takeIf { it.startsWith("https://", ignoreCase = true) }
            val gmpText = cells[gmpIndex].text().trim()
            val updateText = Regex("(?i)\\d{1,2}[- ]?[a-z]{3}(?:[- ]?\\d{4})?\\s+\\d{1,2}:\\d{2}(?:\\s*(?:AM|PM))?")
                .find(gmpText)?.value?.replace(",", "")
            val updatedAt = IstTimeUtils.parseSourceTimestampMillis(updateText)
            val snapshotDate = updatedAt?.let {
                Instant.ofEpochMilli(it).atZone(IstTimeUtils.IST_ZONE).toLocalDate().toString()
            }

            ipos += ParsedIpoItem(
                id = ipoId,
                ipoName = "$companyName IPO",
                companyName = companyName,
                issuePrice = issuePrice,
                priceBand = priceBand,
                status = status,
                directSourceUrl = directUrl
            )

            val gmp = parseRupeeGmp(gmpText)
            if (gmp != null && GmpCalculator.isValidGmpRupees(gmp, issuePrice)) {
                gmps += ParsedGmpItem(
                    ipoId = ipoId,
                    ipoName = "$companyName IPO",
                    gmpRupees = gmp,
                    sourceName = defaultName,
                    sourceUrl = directUrl ?: fetch.finalUrl,
                    sourceUpdatedAt = updatedAt ?: System.currentTimeMillis(),
                    issuePriceHint = issuePrice,
                    snapshotDate = snapshotDate
                )
            }
        }

        return SourceFeedResult(
            ipos = ipos,
            gmps = gmps,
            statusMessage = "Loaded ${ipos.size} IPOs (${gmps.size} with GMP) from IPOGuide"
        )
    }

    override suspend fun fetchGmpForIpo(
        ipo: IpoEntity,
        knownDirectUrl: String?,
        baseUrlOverride: String?
    ): SingleIpoGmpResult {
        val feed = fetchFeed(baseUrlOverride)
        if (!feed.isSuccess) return SingleIpoGmpResult.NotAvailable(feed.statusMessage, isPermanentError = feed.isPermanentError)
        val gmp = feed.gmps.firstOrNull {
            GmpCalculator.ipoNamesMatch(ipo.companyName, it.ipoName) ||
                GmpCalculator.ipoNamesMatch(ipo.ipoName, it.ipoName)
        } ?: return SingleIpoGmpResult.NotAvailable("GMP is not available for ${ipo.ipoName} on IPOGuide")
        val directUrl = feed.ipos.firstOrNull { it.id == gmp.ipoId }?.directSourceUrl
        return SingleIpoGmpResult.Found(
            gmp = gmp.copy(ipoId = ipo.id, ipoName = ipo.ipoName),
            directUrl = directUrl
        )
    }
}

class FinowingsAdapter(
    networkClient: NetworkClient
) : BaseHtmlSourceAdapter(networkClient) {
    override val id: String = "finowings"
    override val defaultName: String = "Finowings"
    override val defaultUrl: String = "https://www.finowings.com/IPO/"
    override val adapterIdentifier: String = "finowings"
    override val supportsDirectGmp: Boolean = false

    override suspend fun fetchFeed(baseUrlOverride: String?): SourceFeedResult {
        val targetUrl = baseUrlOverride ?: defaultUrl
        val fetch = networkClient.fetchHtml(targetUrl)
        if (fetch !is HttpFetchResult.Success) return feedFailureFromHttp(fetch)

        val doc = Jsoup.parse(fetch.body, fetch.finalUrl)
        val ipos = mutableListOf<ParsedIpoItem>()
        for (table in doc.select("table")) {
            val rows = table.select("tr")
            if (rows.size < 2) continue
            val headers = rows.firstOrNull()?.select("th,td")?.map { it.text().lowercase() }.orEmpty()
            if (!headers.any { "company" in it } || !headers.any { "open" in it }) continue
            for (row in rows.drop(1)) {
                val cells = row.select("td")
                if (cells.size < 4) continue
                val cleanName = GmpCalculator.cleanIpoName(cells[0].text())
                if (cleanName.isBlank()) continue
                val openIso = IstTimeUtils.parseFlexibleDateToIso(cells[1].text())
                val closeIso = IstTimeUtils.parseFlexibleDateToIso(cells[2].text())
                val statusText = cells[3].text()
                ipos += ParsedIpoItem(
                    id = GmpCalculator.normalizeIpoId(cleanName),
                    ipoName = "$cleanName IPO",
                    companyName = cleanName,
                    openingDate = openIso,
                    closingDate = closeIso,
                    status = deriveStatus(statusText, openIso, closeIso, null)
                )
            }
        }
        return SourceFeedResult(
            ipos = ipos,
            statusMessage = "Loaded ${ipos.size} IPO rows from Finowings (no GMP table)"
        )
    }

    override suspend fun fetchGmpForIpo(
        ipo: IpoEntity,
        knownDirectUrl: String?,
        baseUrlOverride: String?
    ): SingleIpoGmpResult {
        val (_, failure) = fetchHtmlOrFailure(baseUrlOverride ?: defaultUrl)
        if (failure != null) return failure
        return SingleIpoGmpResult.NotAvailable("Finowings listing page does not publish numeric GMP")
    }
}

class IpoJiAdapter(
    networkClient: NetworkClient
) : BaseHtmlSourceAdapter(networkClient) {
    override val id: String = "ipoji"
    override val defaultName: String = "IPO Ji"
    override val defaultUrl: String = "https://www.ipoji.com/ipo"
    override val adapterIdentifier: String = "ipoji"
    override val supportsDirectGmp: Boolean = false

    override suspend fun fetchFeed(baseUrlOverride: String?): SourceFeedResult {
        val fetch = networkClient.fetchHtml(baseUrlOverride ?: defaultUrl)
        if (fetch !is HttpFetchResult.Success) return feedFailureFromHttp(fetch)
        return SourceFeedResult(statusMessage = "IPO Ji reachable (GMP discontinued per SEBI advisory)")
    }

    override suspend fun fetchGmpForIpo(
        ipo: IpoEntity,
        knownDirectUrl: String?,
        baseUrlOverride: String?
    ): SingleIpoGmpResult {
        val (_, failure) = fetchHtmlOrFailure(baseUrlOverride ?: defaultUrl)
        if (failure != null) return failure
        return SingleIpoGmpResult.NotAvailable("IPO Ji discontinued GMP data following SEBI advisory")
    }
}

class IpoIndexAdapter(
    networkClient: NetworkClient
) : BaseHtmlSourceAdapter(networkClient) {
    override val id: String = "ipoindex"
    override val defaultName: String = "IPO Index"
    override val defaultUrl: String = "https://ipoindex.in/"
    override val adapterIdentifier: String = "ipoindex"
    override val supportsDirectGmp: Boolean = false

    override suspend fun fetchFeed(baseUrlOverride: String?): SourceFeedResult {
        val fetch = networkClient.fetchHtml(baseUrlOverride ?: defaultUrl)
        if (fetch !is HttpFetchResult.Success) return feedFailureFromHttp(fetch)
        return SourceFeedResult(statusMessage = "IPO Index reachable (no structured GMP table on landing page)")
    }

    override suspend fun fetchGmpForIpo(
        ipo: IpoEntity,
        knownDirectUrl: String?,
        baseUrlOverride: String?
    ): SingleIpoGmpResult {
        val (_, failure) = fetchHtmlOrFailure(baseUrlOverride ?: defaultUrl)
        if (failure != null) return failure
        return SingleIpoGmpResult.NotAvailable("No structured GMP table exposed on IPO Index")
    }
}

class UnreachableCandidateAdapter(
    override val id: String,
    override val defaultName: String,
    override val defaultUrl: String,
    override val adapterIdentifier: String,
    networkClient: NetworkClient
) : BaseHtmlSourceAdapter(networkClient) {
    override val supportsDirectGmp: Boolean = false

    override suspend fun fetchFeed(baseUrlOverride: String?): SourceFeedResult {
        val fetch = networkClient.fetchHtml(baseUrlOverride ?: defaultUrl)
        if (fetch !is HttpFetchResult.Success) return feedFailureFromHttp(fetch)
        return SourceFeedResult(statusMessage = "$defaultName responded without structured GMP parser")
    }

    override suspend fun fetchGmpForIpo(
        ipo: IpoEntity,
        knownDirectUrl: String?,
        baseUrlOverride: String?
    ): SingleIpoGmpResult {
        val (_, failure) = fetchHtmlOrFailure(baseUrlOverride ?: defaultUrl)
        if (failure != null) return failure
        return SingleIpoGmpResult.NotAvailable("$defaultName requires a dedicated parser")
    }
}

class SourceAdapterRegistry(
    networkClient: NetworkClient,
    customAdapters: Map<String, GmpSourceAdapter>? = null
) {
    private val adapters: Map<String, GmpSourceAdapter> = customAdapters ?: listOf(
        InvestorGainAdapter(networkClient),
        IpoWatchAdapter(networkClient),
        IpoGuideAdapter(networkClient),
        ChanakyaAdapter(networkClient),
        IpoJiAdapter(networkClient),
        IpoIndexAdapter(networkClient),
        FinowingsAdapter(networkClient),
        NiftyTraderAdapter(networkClient),
        UnreachableCandidateAdapter("gmpwala", "GMPwala", "https://gmpwala.com/", "gmpwala", networkClient),
        IpoViewAdapter(networkClient),
        UnreachableCandidateAdapter("ipotree", "ipoTree", "https://ipotree.com/", "ipotree", networkClient)
    ).associateBy { it.adapterIdentifier }

    fun getAdapter(adapterIdentifier: String): GmpSourceAdapter? = adapters[adapterIdentifier]

    fun allSupportedIdentifiers(): List<String> = adapters.keys.toList()
}

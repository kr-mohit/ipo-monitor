package com.ipomonitor.app.data.sources

import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.data.network.HttpFetchResult
import com.ipomonitor.app.data.network.NetworkClient
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jsoup.Jsoup

class IpoViewAdapter(
    networkClient: NetworkClient
) : BaseHtmlSourceAdapter(networkClient) {

    override val id: String = "ipoview"
    override val defaultName: String = "IPOView"
    override val defaultUrl: String = "https://ipoview.in/"
    override val adapterIdentifier: String = "ipoview"
    override val supportsDirectGmp: Boolean = true

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class IpoViewRowJson(
        val name: String = "",
        val open: String? = null,
        val close: String? = null,
        val price: Double? = null,
        val lot: Int? = null,
        val gmp: Double? = null,
        val allot: String? = null,
        val listing: String? = null,
        val retail: Double? = null,
        val hni: Double? = null,
        val qib: Double? = null,
        val exch: String? = null,
        val status: String? = null
    )

    override suspend fun fetchFeed(baseUrlOverride: String?): SourceFeedResult {
        val targetUrl = baseUrlOverride ?: defaultUrl
        val fetch = networkClient.fetchHtml(targetUrl)
        if (fetch !is HttpFetchResult.Success) {
            return feedFailureFromHttp(fetch)
        }

        val doc = Jsoup.parse(fetch.body, fetch.finalUrl)
        val rows = doc.select("tr.ipo-row[data-d]")
        if (rows.isEmpty()) {
            return SourceFeedResult(
                isSuccess = false,
                statusMessage = "No ipo-row entries found on IPOView"
            )
        }

        val now = System.currentTimeMillis()
        val ipos = mutableListOf<ParsedIpoItem>()
        val gmps = mutableListOf<ParsedGmpItem>()
        val subs = mutableListOf<ParsedSubscriptionItem>()

        for (row in rows) {
            val rawJson = row.attr("data-d").trim()
            if (rawJson.isBlank()) continue
            val item = runCatching { json.decodeFromString<IpoViewRowJson>(rawJson) }.getOrNull() ?: continue
            val cleanName = GmpCalculator.cleanIpoName(item.name)
            if (cleanName.isBlank()) continue
            val ipoId = GmpCalculator.normalizeIpoId(cleanName)
            val openIso = IstTimeUtils.parseFlexibleDateToIso(item.open)
            val closeIso = IstTimeUtils.parseFlexibleDateToIso(item.close)
            val allotIso = IstTimeUtils.parseFlexibleDateToIso(item.allot)
            val listIso = IstTimeUtils.parseFlexibleDateToIso(item.listing)
            val issuePrice = item.price?.takeIf { it > 0.0 }
            val detailHref = row.selectFirst("a[href]")?.absUrl("href")?.takeIf { it.startsWith("https://") }

            ipos += ParsedIpoItem(
                id = ipoId,
                ipoName = "$cleanName IPO",
                companyName = cleanName,
                issuePrice = issuePrice,
                priceBand = issuePrice?.let { GmpCalculator.formatRupees(it) },
                openingDate = openIso,
                closingDate = closeIso,
                allotmentDate = allotIso,
                listingDate = listIso,
                lotSize = item.lot?.takeIf { it > 0 },
                exchange = item.exch?.takeIf { it.isNotBlank() },
                status = deriveStatus(item.status, openIso, closeIso, listIso),
                directSourceUrl = detailHref
            )

            val gmpRupees = item.gmp
            if (gmpRupees != null && GmpCalculator.isValidGmpRupees(gmpRupees, issuePrice)) {
                gmps += ParsedGmpItem(
                    ipoId = ipoId,
                    ipoName = "$cleanName IPO",
                    gmpRupees = gmpRupees,
                    sourceName = defaultName,
                    sourceUrl = detailHref ?: fetch.finalUrl,
                    sourceUpdatedAt = now,
                    issuePriceHint = issuePrice
                )
            }

            val hasSub = (item.qib ?: 0.0) > 0.0 || (item.hni ?: 0.0) > 0.0 || (item.retail ?: 0.0) > 0.0
            if (hasSub) {
                subs += ParsedSubscriptionItem(
                    ipoId = ipoId,
                    ipoName = cleanName,
                    qib = item.qib?.takeIf { it >= 0.0 },
                    nii = item.hni?.takeIf { it >= 0.0 },
                    retail = item.retail?.takeIf { it >= 0.0 },
                    overall = null,
                    sourceName = defaultName,
                    updatedAt = now
                )
            }
        }

        return SourceFeedResult(
            ipos = ipos,
            gmps = gmps,
            subscriptions = subs,
            statusMessage = "Loaded ${ipos.size} IPOs (${gmps.size} with GMP) from IPOView"
        )
    }

    override suspend fun fetchGmpForIpo(
        ipo: IpoEntity,
        knownDirectUrl: String?,
        baseUrlOverride: String?
    ): SingleIpoGmpResult {
        val targetUrl = baseUrlOverride ?: defaultUrl
        val feed = fetchFeed(targetUrl)
        if (!feed.isSuccess) {
            return SingleIpoGmpResult.NotAvailable(
                reason = feed.statusMessage,
                retryAfterSeconds = feed.retryAfterSeconds,
                isPermanentError = feed.isPermanentError
            )
        }

        val gmp = feed.gmps.firstOrNull {
            GmpCalculator.ipoNamesMatch(ipo.companyName, it.ipoName) ||
                GmpCalculator.ipoNamesMatch(ipo.ipoName, it.ipoName)
        } ?: return SingleIpoGmpResult.NotAvailable("GMP unavailable on IPOView for ${ipo.ipoName}")

        val sub = feed.subscriptions.firstOrNull {
            GmpCalculator.ipoNamesMatch(ipo.companyName, it.ipoName)
        }
        return SingleIpoGmpResult.Found(
            gmp = gmp.copy(ipoId = ipo.id, ipoName = ipo.ipoName),
            subscription = sub?.copy(ipoId = ipo.id),
            directUrl = gmp.sourceUrl
        )
    }
}

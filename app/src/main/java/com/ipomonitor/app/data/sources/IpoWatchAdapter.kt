package com.ipomonitor.app.data.sources

import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.data.network.HttpFetchResult
import com.ipomonitor.app.data.network.NetworkClient
import com.ipomonitor.app.domain.models.IpoStatus
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup

class IpoWatchAdapter(
    networkClient: NetworkClient
) : BaseHtmlSourceAdapter(networkClient) {

    override val id: String = "ipowatch"
    override val defaultName: String = "IPOWatch"
    override val defaultUrl: String = "https://ipowatch.in/ipo-grey-market-premium-latest-ipo-gmp/"
    override val adapterIdentifier: String = "ipowatch"
    override val supportsDirectGmp: Boolean = true

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetchFeed(baseUrlOverride: String?): SourceFeedResult {
        val targetUrl = baseUrlOverride ?: defaultUrl
        val fetch = networkClient.fetchHtml(targetUrl)
        if (fetch !is HttpFetchResult.Success) {
            return feedFailureFromHttp(fetch)
        }

        val doc = Jsoup.parse(fetch.body, fetch.finalUrl)
        val tables = doc.select("table")
        if (tables.isEmpty()) {
            return SourceFeedResult(
                isSuccess = false,
                statusMessage = "No IPO tables found on IPOWatch"
            )
        }

        val ipos = mutableListOf<ParsedIpoItem>()

        // Table 0: Active / Upcoming IPO listings
        val mainTable = tables.firstOrNull()
        mainTable?.select("tr")?.drop(1)?.forEach { row ->
            val cells = row.select("td")
            if (cells.size < 5) return@forEach
            val linkEl = cells[0].selectFirst("a")
            val rawName = (linkEl?.text() ?: cells[0].text()).trim()
            if (rawName.isBlank()) return@forEach
            val cleanName = GmpCalculator.cleanIpoName(rawName)
            val ipoId = GmpCalculator.normalizeIpoId(cleanName)
            val priceBand = cells[1].text().trim().takeIf { it.isNotBlank() && it != "-" }
            val issuePrice = parseUpperIssuePrice(priceBand)
            val dateRange = cells[2].text().trim()
            val (openIso, closeIso) = parseDateRange(dateRange)
            val rawStatus = cells.getOrNull(4)?.text().orEmpty()
            val detailsHref = linkEl?.absUrl("href").orEmpty()
            val gmpHref = deriveGmpPageUrl(detailsHref, fetch.finalUrl, ipoId)

            ipos += ParsedIpoItem(
                id = ipoId,
                ipoName = "$cleanName IPO",
                companyName = cleanName,
                issuePrice = issuePrice,
                priceBand = priceBand,
                openingDate = openIso,
                closingDate = closeIso,
                status = deriveStatus(rawStatus, openIso, closeIso, null),
                directSourceUrl = gmpHref
            )
        }

        // Table 1: Listed IPOs with actual listing prices & returns
        tables.getOrNull(1)?.select("tr")?.drop(1)?.forEach { row ->
            val cells = row.select("td")
            if (cells.size < 6) return@forEach
            val rawName = cells[0].text().trim()
            if (rawName.isBlank()) return@forEach
            val cleanName = GmpCalculator.cleanIpoName(rawName)
            val ipoId = GmpCalculator.normalizeIpoId(cleanName)
            val listIso = IstTimeUtils.parseFlexibleDateToIso(cells[1].text())
            val issuePrice = parseFirstNumber(cells[2].text())
            val listPrice = parseFirstNumber(cells[3].text())
            val returnPct = parseFirstNumber(cells[5].text())

            ipos += ParsedIpoItem(
                id = ipoId,
                ipoName = "$cleanName IPO",
                companyName = cleanName,
                issuePrice = issuePrice,
                listingDate = listIso,
                status = IpoStatus.LISTED,
                actualListingPrice = listPrice,
                actualListingGainPercent = returnPct
            )
        }

        return SourceFeedResult(
            ipos = ipos,
            statusMessage = "Loaded ${ipos.size} IPO rows from IPOWatch"
        )
    }

    override suspend fun fetchGmpForIpo(
        ipo: IpoEntity,
        knownDirectUrl: String?,
        baseUrlOverride: String?
    ): SingleIpoGmpResult {
        val gmpUrl = knownDirectUrl ?: findGmpUrlForIpo(ipo, baseUrlOverride ?: defaultUrl)
            ?: return SingleIpoGmpResult.NotAvailable("IPO not found on IPOWatch")

        val (success, failure) = fetchHtmlOrFailure(gmpUrl)
        if (failure != null) return failure
        val html = success!!.body

        val jsonLdGmp = extractGmpFromJsonLd(html)
        val tableHistory = extractDayWiseGmpTable(html, ipo, gmpUrl)
        val gmpRupees = jsonLdGmp ?: tableHistory.lastOrNull()?.gmpRupees
            ?: return SingleIpoGmpResult.NotAvailable("GMP unavailable on IPOWatch for ${ipo.ipoName}")

        if (!GmpCalculator.isValidGmpRupees(gmpRupees, ipo.issuePrice)) {
            return SingleIpoGmpResult.NotAvailable("Invalid GMP value on IPOWatch")
        }

        val sourceTimestamp = tableHistory.lastOrNull()?.sourceUpdatedAt
        return SingleIpoGmpResult.Found(
            gmp = ParsedGmpItem(
                ipoId = ipo.id,
                ipoName = ipo.ipoName,
                gmpRupees = gmpRupees,
                sourceName = defaultName,
                sourceUrl = gmpUrl,
                sourceUpdatedAt = sourceTimestamp,
                issuePriceHint = ipo.issuePrice
            ),
            historicalSnapshots = tableHistory,
            directUrl = gmpUrl
        )
    }

    private suspend fun findGmpUrlForIpo(ipo: IpoEntity, feedUrl: String): String? {
        val feedRes = networkClient.fetchHtml(feedUrl)
        if (feedRes !is HttpFetchResult.Success) return null
        val doc = Jsoup.parse(feedRes.body, feedRes.finalUrl)
        for (row in doc.select("table").firstOrNull()?.select("tr")?.drop(1).orEmpty()) {
            val link = row.selectFirst("td a") ?: continue
            val name = link.text().trim()
            if (GmpCalculator.ipoNamesMatch(ipo.companyName, name) ||
                GmpCalculator.ipoNamesMatch(ipo.ipoName, name)
            ) {
                return deriveGmpPageUrl(link.absUrl("href"), feedRes.finalUrl, ipo.id)
            }
        }
        return null
    }

    internal fun extractGmpFromJsonLd(html: String): Double? {
        val doc = Jsoup.parse(html)
        for (script in doc.select("script[type=application/ld+json]")) {
            val raw = script.data().trim()
            if (!raw.contains("GMP Today", ignoreCase = true)) continue
            val match = Regex("\"name\"\\s*:\\s*\"GMP Today\"\\s*,\\s*\"value\"\\s*:\\s*\"([^\"]+)\"")
                .find(raw) ?: continue
            val valNum = parseRupeeGmp(match.groupValues[1])
            if (valNum != null) return valNum
        }
        return null
    }

    private fun extractDayWiseGmpTable(
        html: String,
        ipo: IpoEntity,
        sourceUrl: String
    ): List<ParsedGmpItem> {
        val doc = Jsoup.parse(html)
        val history = mutableListOf<ParsedGmpItem>()
        for (table in doc.select("table")) {
            val headerRow = table.select("tr").firstOrNull() ?: continue
            val headers = headerRow.select("th,td").map { it.text().lowercase() }
            val dateIdx = headers.indexOfFirst { "date" in it }
            val gmpIdx = headers.indexOfFirst { "gmp" in it }
            if (dateIdx < 0 || gmpIdx < 0) continue

            for (row in table.select("tr").drop(1)) {
                val cells = row.select("td")
                if (cells.size <= maxOf(dateIdx, gmpIdx)) continue
                val dateIso = IstTimeUtils.parseFlexibleDateToIso(cells[dateIdx].text()) ?: continue
                val gmpVal = parseRupeeGmp(cells[gmpIdx].text()) ?: continue
                history += ParsedGmpItem(
                    ipoId = ipo.id,
                    ipoName = ipo.ipoName,
                    gmpRupees = gmpVal,
                    sourceName = defaultName,
                    sourceUrl = sourceUrl,
                    sourceUpdatedAt = IstTimeUtils.parseSourceTimestampMillis(cells[dateIdx].text()),
                    issuePriceHint = ipo.issuePrice,
                    snapshotDate = dateIso
                )
            }
        }
        return history
    }

    private fun deriveGmpPageUrl(detailsUrl: String, feedUrl: String, ipoId: String): String? {
        if (detailsUrl.isBlank()) return null
        return when {
            detailsUrl.contains("-ipo-details") ->
                detailsUrl.replace("-ipo-details", "-ipo-gmp")
            detailsUrl.contains("-ipo-gmp") -> detailsUrl
            else -> {
                val parsed = feedUrl.toHttpUrlOrNull() ?: return null
                parsed.newBuilder().encodedPath("/$ipoId-ipo-gmp/").build().toString()
            }
        }
    }

    private fun parseDateRange(raw: String): Pair<String?, String?> {
        val parts = raw.split(Regex("\\s*(?:-|to)\\s*", RegexOption.IGNORE_CASE))
        val openIso = parts.getOrNull(0)?.let { IstTimeUtils.parseFlexibleDateToIso(it) }
        val closeIso = parts.getOrNull(1)?.let { IstTimeUtils.parseFlexibleDateToIso(it) }
        return openIso to closeIso
    }
}

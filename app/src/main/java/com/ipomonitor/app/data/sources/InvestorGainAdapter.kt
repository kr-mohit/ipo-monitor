package com.ipomonitor.app.data.sources

import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.data.network.HttpFetchResult
import com.ipomonitor.app.data.network.NetworkClient
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup

class InvestorGainAdapter(
    networkClient: NetworkClient
) : BaseHtmlSourceAdapter(networkClient) {

    override val id: String = "investorgain"
    override val defaultName: String = "InvestorGain"
    override val defaultUrl: String = "https://www.investorgain.com/report/ipo-gmp-live/331/"
    override val adapterIdentifier: String = "investorgain"
    override val supportsDirectGmp: Boolean = true

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetchFeed(baseUrlOverride: String?): SourceFeedResult {
        val targetUrl = baseUrlOverride ?: defaultUrl
        val fetch = networkClient.fetchHtml(targetUrl)
        if (fetch !is HttpFetchResult.Success) {
            return feedFailureFromHttp(fetch)
        }

        val parsedRows = parseEmbeddedListingJson(fetch.body, fetch.finalUrl)
        if (parsedRows.isEmpty()) {
            return SourceFeedResult(
                isSuccess = false,
                statusMessage = "No IPO rows found in InvestorGain payload"
            )
        }

        val now = System.currentTimeMillis()
        val ipos = mutableListOf<ParsedIpoItem>()
        val subs = mutableListOf<ParsedSubscriptionItem>()

        for (row in parsedRows) {
            val rawName = row["~ipo_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (rawName.isBlank()) continue
            val cleanName = GmpCalculator.cleanIpoName(rawName)
            val ipoId = GmpCalculator.normalizeIpoId(cleanName)
            val issuePrice = parseUpperIssuePrice(row["Price (₹)"]?.jsonPrimitive?.contentOrNull)
            val openIso = IstTimeUtils.parseFlexibleDateToIso(
                row["~Srt_Open"]?.jsonPrimitive?.contentOrNull
                    ?: row["Open"]?.jsonPrimitive?.contentOrNull
            )
            val closeIso = IstTimeUtils.parseFlexibleDateToIso(
                row["~Srt_Close"]?.jsonPrimitive?.contentOrNull
                    ?: row["Close"]?.jsonPrimitive?.contentOrNull
            )
            val boaIso = IstTimeUtils.parseFlexibleDateToIso(
                row["~Srt_BoA_Dt"]?.jsonPrimitive?.contentOrNull
                    ?: row["BoA Dt"]?.jsonPrimitive?.contentOrNull
            )
            val listIso = IstTimeUtils.parseFlexibleDateToIso(
                row["~Str_Listing"]?.jsonPrimitive?.contentOrNull
                    ?: row["Listing"]?.jsonPrimitive?.contentOrNull
            )
            val lotSize = parseFirstNumber(row["Lot"]?.jsonPrimitive?.contentOrNull)?.toInt()
            val issueSize = row["IPO Size"]?.jsonPrimitive?.contentOrNull
                ?.let { Jsoup.parse(it).text().trim() }
                ?.takeIf { it.isNotBlank() && it != "-" }
            val relUrl = row["~urlrewrite_folder_name"]?.jsonPrimitive?.contentOrNull?.trim()
            val directUrl = relUrl?.let { resolveInvestorGainUrl(fetch.finalUrl, it) }
            val rawStatus = row["~ipo_status1"]?.jsonPrimitive?.contentOrNull
            val category = row["~IPO_Category"]?.jsonPrimitive?.contentOrNull
            val status = deriveStatus(
                rawStatus = when (rawStatus) {
                    "O" -> "open"
                    "U" -> "upcoming"
                    "C" -> "closed"
                    "L" -> "listed"
                    else -> rawStatus
                },
                openDateIso = openIso,
                closeDateIso = closeIso,
                listingDateIso = listIso
            )

            ipos += ParsedIpoItem(
                id = ipoId,
                ipoName = if (category.equals("SME", ignoreCase = true) && !rawName.contains("SME", true)) {
                    "$cleanName SME IPO"
                } else {
                    "$cleanName IPO"
                },
                companyName = cleanName,
                issuePrice = issuePrice,
                priceBand = issuePrice?.let { GmpCalculator.formatRupees(it) },
                openingDate = openIso,
                closingDate = closeIso,
                allotmentDate = boaIso,
                listingDate = listIso,
                lotSize = lotSize,
                issueSize = issueSize,
                status = status,
                directSourceUrl = directUrl
            )

            val subTotal = parseSubscriptionMultiplier(row["Sub"]?.jsonPrimitive?.contentOrNull)
            if (subTotal != null) {
                val updatedRaw = row["Updated-On"]?.jsonPrimitive?.contentOrNull
                    ?.let { Jsoup.parse(it).text().trim() }
                val updatedAt = IstTimeUtils.parseSourceTimestampMillis(updatedRaw) ?: now
                subs += ParsedSubscriptionItem(
                    ipoId = ipoId,
                    ipoName = cleanName,
                    overall = subTotal,
                    sourceName = defaultName,
                    updatedAt = updatedAt
                )
            }
        }

        return SourceFeedResult(
            ipos = ipos,
            subscriptions = subs,
            statusMessage = "Loaded ${ipos.size} IPOs from InvestorGain"
        )
    }

    override suspend fun fetchGmpForIpo(
        ipo: IpoEntity,
        knownDirectUrl: String?,
        baseUrlOverride: String?
    ): SingleIpoGmpResult {
        var directUrl = knownDirectUrl
        var updatedAtMillis: Long? = null
        var issuePriceHint: Double? = ipo.issuePrice

        if (directUrl.isNullOrBlank()) {
            val listingUrl = baseUrlOverride ?: defaultUrl
            val (listingSuccess, failure) = fetchHtmlOrFailure(listingUrl)
            if (failure != null) return failure
            val body = listingSuccess!!.body
            val rows = parseEmbeddedListingJson(body, listingSuccess.finalUrl)
            val matched = rows.firstOrNull { row ->
                val name = row["~ipo_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                GmpCalculator.ipoNamesMatch(ipo.companyName, name) ||
                    GmpCalculator.ipoNamesMatch(ipo.ipoName, name)
            } ?: return SingleIpoGmpResult.NotAvailable("IPO not listed on InvestorGain")

            val rel = matched["~urlrewrite_folder_name"]?.jsonPrimitive?.contentOrNull
            directUrl = rel?.let { resolveInvestorGainUrl(listingSuccess.finalUrl, it) }
            val updatedText = matched["Updated-On"]?.jsonPrimitive?.contentOrNull
                ?.let { Jsoup.parse(it).text().trim() }
            updatedAtMillis = IstTimeUtils.parseSourceTimestampMillis(updatedText)
            issuePriceHint = issuePriceHint
                ?: parseUpperIssuePrice(matched["Price (₹)"]?.jsonPrimitive?.contentOrNull)
        }

        if (directUrl.isNullOrBlank()) {
            return SingleIpoGmpResult.NotAvailable("Direct InvestorGain IPO URL unavailable")
        }

        val (detailSuccess, detailFailure) = fetchHtmlOrFailure(directUrl)
        if (detailFailure != null) return detailFailure
        val detailHtml = detailSuccess!!.body

        val gmpRupees = extractDetailGmpRupees(detailHtml)
            ?: return SingleIpoGmpResult.NotAvailable("GMP not published on InvestorGain for ${ipo.ipoName}")

        if (!GmpCalculator.isValidGmpRupees(gmpRupees, issuePriceHint)) {
            return SingleIpoGmpResult.NotAvailable("Invalid GMP value on InvestorGain")
        }

        val parsedTimestamp = updatedAtMillis ?: extractDetailUpdatedTimestamp(detailHtml)
        val history = extractDetailGmpHistory(
            html = detailHtml,
            ipoId = ipo.id,
            ipoName = ipo.ipoName,
            sourceUrl = directUrl,
            issuePriceHint = issuePriceHint
        )

        return SingleIpoGmpResult.Found(
            gmp = ParsedGmpItem(
                ipoId = ipo.id,
                ipoName = ipo.ipoName,
                gmpRupees = gmpRupees,
                sourceName = defaultName,
                sourceUrl = directUrl,
                sourceUpdatedAt = parsedTimestamp,
                issuePriceHint = issuePriceHint
            ),
            historicalSnapshots = history,
            directUrl = directUrl
        )
    }

    internal fun parseEmbeddedListingJson(html: String, baseUrl: String): List<JsonObject> {
        val marker = "\"~ipo_name\""
        if (!html.contains(marker)) return emptyList()

        val objects = mutableListOf<JsonObject>()
        var searchIdx = 0
        while (true) {
            val idx = html.indexOf(marker, searchIdx)
            if (idx < 0) break
            val objStart = html.lastIndexOf('{', idx)
            if (objStart < 0) {
                searchIdx = idx + marker.length
                continue
            }
            val objEnd = findMatchingBrace(html, objStart)
            if (objEnd > objStart) {
                val rawSlice = html.substring(objStart, objEnd + 1)
                val unescaped = unescapeSvelteOrJsString(rawSlice)
                val parsed = runCatching { json.parseToJsonElement(unescaped).jsonObject }.getOrNull()
                if (parsed != null && parsed.containsKey("~ipo_name")) {
                    objects += parsed
                }
                searchIdx = objEnd + 1
            } else {
                searchIdx = idx + marker.length
            }
        }
        return objects
    }

    private fun findMatchingBrace(text: String, openIndex: Int): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in openIndex until text.length) {
            val c = text[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\') {
                escaped = true
                continue
            }
            if (c == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (c == '{') depth++
                else if (c == '}') {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    private fun unescapeSvelteOrJsString(raw: String): String {
        return if (raw.contains("\\\"~ipo_name\\\"")) {
            raw.replace("\\\"", "\"")
                .replace("\\u003c", "<")
                .replace("\\u003e", ">")
                .replace("\\u0026", "&")
                .replace("\\\\/", "/")
        } else {
            raw
        }
    }

    internal fun extractDetailGmpRupees(html: String): Double? {
        val text = Jsoup.parse(html).text()
        val patterns = listOf(
            Regex("GMP Today is\\s*(?:₹|Rs\\.?|INR)?\\s*([-+]?\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE),
            Regex("Last GMP\\s*[:\\-]?\\s*(?:₹|Rs\\.?|INR)?\\s*([-+]?\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE),
            Regex("Current GMP\\s*[:\\-]?\\s*(?:₹|Rs\\.?|INR)?\\s*([-+]?\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
        )
        for (pattern in patterns) {
            val match = pattern.find(text) ?: continue
            val value = match.groupValues[1].toDoubleOrNull()
            if (value != null && GmpCalculator.isValidGmpRupees(value)) return value
        }
        val rawPattern = Regex("GMP Today is\\s*(?:₹|Rs\\.?|\\\\u20b9)?\\s*([-+]?\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
        return rawPattern.find(html)?.groupValues?.get(1)?.toDoubleOrNull()
            ?.takeIf { GmpCalculator.isValidGmpRupees(it) }
    }

    private fun extractDetailUpdatedTimestamp(html: String): Long? {
        val match = Regex("Last Updated(?:\\s*on)?\\s*[:\\-]?\\s*(\\d{1,2}[- ]?[A-Za-z]{3}(?:[- ]?\\d{4})?\\s+\\d{1,2}:\\d{2}(?:\\s*(?:AM|PM))?)", RegexOption.IGNORE_CASE)
            .find(Jsoup.parse(html).text())
        return match?.groupValues?.get(1)?.let { IstTimeUtils.parseSourceTimestampMillis(it) }
    }

    private fun extractDetailGmpHistory(
        html: String,
        ipoId: String,
        ipoName: String,
        sourceUrl: String,
        issuePriceHint: Double?
    ): List<ParsedGmpItem> {
        val doc = Jsoup.parse(html)
        val results = mutableListOf<ParsedGmpItem>()
        for (table in doc.select("table")) {
            val headers = table.select("tr").firstOrNull()?.select("th,td")?.map { it.text().lowercase() }.orEmpty()
            val dateIdx = headers.indexOfFirst { "date" in it }
            val gmpIdx = headers.indexOfFirst { "gmp" in it }
            if (dateIdx < 0 || gmpIdx < 0) continue

            for (row in table.select("tr").drop(1)) {
                val cells = row.select("td")
                if (cells.size <= maxOf(dateIdx, gmpIdx)) continue
                val dateIso = IstTimeUtils.parseFlexibleDateToIso(cells[dateIdx].text()) ?: continue
                val gmpVal = parseRupeeGmp(cells[gmpIdx].text()) ?: continue
                results += ParsedGmpItem(
                    ipoId = ipoId,
                    ipoName = ipoName,
                    gmpRupees = gmpVal,
                    sourceName = defaultName,
                    sourceUrl = sourceUrl,
                    sourceUpdatedAt = IstTimeUtils.parseSourceTimestampMillis(cells[dateIdx].text()),
                    issuePriceHint = issuePriceHint,
                    snapshotDate = dateIso
                )
            }
        }
        return results
    }

    private fun resolveInvestorGainUrl(baseUrl: String, relativeOrFull: String): String {
        if (relativeOrFull.startsWith("https://")) return relativeOrFull
        val baseUri = okhttp3.HttpUrl.Builder()
            .apply {
                val parsed = baseUrl.toHttpUrl()
                scheme("https")
                host(parsed.host)
                if (parsed.port != 443) port(parsed.port)
            }.build()
        val cleanRel = relativeOrFull.trimStart('/')
        return baseUri.newBuilder().encodedPath("/$cleanRel").build().toString()
    }
}

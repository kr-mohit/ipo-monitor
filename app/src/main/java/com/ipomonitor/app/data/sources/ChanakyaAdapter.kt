package com.ipomonitor.app.data.sources

import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.data.network.HttpFetchResult
import com.ipomonitor.app.data.network.NetworkClient
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils
import org.jsoup.Jsoup

class ChanakyaAdapter(
    networkClient: NetworkClient
) : BaseHtmlSourceAdapter(networkClient) {

    override val id: String = "chanakya"
    override val defaultName: String = "Chanakya Ni Pothi"
    override val defaultUrl: String = "https://chanakyanipothi.com/ipo-gmp/"
    override val adapterIdentifier: String = "chanakya"
    override val supportsDirectGmp: Boolean = false

    override suspend fun fetchFeed(baseUrlOverride: String?): SourceFeedResult {
        val targetUrl = baseUrlOverride ?: defaultUrl
        val fetch = networkClient.fetchHtml(targetUrl)
        if (fetch !is HttpFetchResult.Success) {
            return feedFailureFromHttp(fetch)
        }

        val doc = Jsoup.parse(fetch.body, fetch.finalUrl)
        val now = System.currentTimeMillis()
        val ipos = mutableListOf<ParsedIpoItem>()
        val subs = mutableListOf<ParsedSubscriptionItem>()

        for (table in doc.select("table")) {
            val rows = table.select("tr")
            if (rows.size < 2) continue
            val headers = rows.firstOrNull()?.select("th,td")?.map { it.text().trim().lowercase() }.orEmpty()

            val ipoIdx = headers.indexOfFirst { it == "ipo" || "company" in it }
            if (ipoIdx < 0) continue

            val qibIdx = headers.indexOfFirst { it == "qib" }
            val hniIdx = headers.indexOfFirst { it == "hni" || it == "nii" }
            val retailIdx = headers.indexOfFirst { it == "retail" || it == "ind" }
            val totalIdx = headers.indexOfFirst { it == "total" }
            val sizeIdx = headers.indexOfFirst { "issue size" in it }
            val priceIdx = headers.indexOfFirst { "price" in it }
            val openIdx = headers.indexOfFirst { "opening" in it }
            val closeIdx = headers.indexOfFirst { "closing" in it }
            val listIdx = headers.indexOfFirst { "listing" in it }

            val isSubTable = qibIdx >= 0 && totalIdx >= 0
            val isMetaTable = priceIdx >= 0 || openIdx >= 0 || listIdx >= 0

            for (row in rows.drop(1)) {
                val cells = row.select("td")
                if (cells.size <= ipoIdx) continue
                val rawName = cells[ipoIdx].text().trim()
                if (rawName.isBlank()) continue
                val cleanName = GmpCalculator.cleanIpoName(rawName)
                val ipoId = GmpCalculator.normalizeIpoId(cleanName)

                if (isSubTable) {
                    val qib = cells.getOrNull(qibIdx)?.let { parseSubscriptionMultiplier(it.text()) }
                    val nii = cells.getOrNull(hniIdx)?.let { parseSubscriptionMultiplier(it.text()) }
                    val retail = cells.getOrNull(retailIdx)?.let { parseSubscriptionMultiplier(it.text()) }
                    val total = cells.getOrNull(totalIdx)?.let { parseSubscriptionMultiplier(it.text()) }
                    if (qib != null || nii != null || retail != null || total != null) {
                        subs += ParsedSubscriptionItem(
                            ipoId = ipoId,
                            ipoName = cleanName,
                            qib = qib,
                            nii = nii,
                            retail = retail,
                            overall = total,
                            sourceName = defaultName,
                            updatedAt = now
                        )
                    }
                } else if (isMetaTable) {
                    val priceBand = cells.getOrNull(priceIdx)?.text()?.trim()?.takeIf { it.isNotBlank() }
                    val issuePrice = parseUpperIssuePrice(priceBand)
                    val issueSize = cells.getOrNull(sizeIdx)?.text()?.trim()?.takeIf { it.isNotBlank() }
                    val openIso = cells.getOrNull(openIdx)?.let { IstTimeUtils.parseFlexibleDateToIso(it.text()) }
                    val closeIso = cells.getOrNull(closeIdx)?.let { IstTimeUtils.parseFlexibleDateToIso(it.text()) }
                    val listIso = cells.getOrNull(listIdx)?.let { IstTimeUtils.parseFlexibleDateToIso(it.text()) }
                    val link = cells[ipoIdx].selectFirst("a")?.absUrl("href")?.takeIf { it.startsWith("https://") }

                    ipos += ParsedIpoItem(
                        id = ipoId,
                        ipoName = "$cleanName IPO",
                        companyName = cleanName,
                        issuePrice = issuePrice,
                        priceBand = priceBand,
                        openingDate = openIso,
                        closingDate = closeIso,
                        listingDate = listIso,
                        issueSize = issueSize,
                        status = deriveStatus(null, openIso, closeIso, listIso),
                        directSourceUrl = link
                    )
                }
            }
        }

        return SourceFeedResult(
            ipos = ipos,
            subscriptions = subs,
            statusMessage = "Loaded ${subs.size} subscription rows and ${ipos.size} IPO rows from Chanakya"
        )
    }

    override suspend fun fetchGmpForIpo(
        ipo: IpoEntity,
        knownDirectUrl: String?,
        baseUrlOverride: String?
    ): SingleIpoGmpResult {
        return SingleIpoGmpResult.NotAvailable(
            reason = "Chanakya Ni Pothi currently publishes subscription & issue metrics without reliable numeric GMP"
        )
    }
}

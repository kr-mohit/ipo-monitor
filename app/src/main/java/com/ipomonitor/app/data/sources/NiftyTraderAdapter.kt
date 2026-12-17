package com.ipomonitor.app.data.sources

import com.ipomonitor.app.data.database.entities.IpoEntity
import com.ipomonitor.app.data.network.HttpFetchResult
import com.ipomonitor.app.data.network.NetworkClient
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils
import org.jsoup.Jsoup

class NiftyTraderAdapter(
    networkClient: NetworkClient
) : BaseHtmlSourceAdapter(networkClient) {

    override val id: String = "niftytrader"
    override val defaultName: String = "NiftyTrader"
    override val defaultUrl: String = "https://www.niftytrader.in/ipo"
    override val adapterIdentifier: String = "niftytrader"
    override val supportsDirectGmp: Boolean = true

    override suspend fun fetchFeed(baseUrlOverride: String?): SourceFeedResult {
        val targetUrl = baseUrlOverride ?: defaultUrl
        val fetch = networkClient.fetchHtml(targetUrl)
        if (fetch !is HttpFetchResult.Success) {
            return feedFailureFromHttp(fetch)
        }

        val doc = Jsoup.parse(fetch.body, fetch.finalUrl)
        val table = doc.selectFirst("table") ?: return SourceFeedResult(
            isSuccess = false,
            statusMessage = "No IPO table found on NiftyTrader/FnoScan"
        )

        val now = System.currentTimeMillis()
        val ipos = mutableListOf<ParsedIpoItem>()
        val gmps = mutableListOf<ParsedGmpItem>()
        val subs = mutableListOf<ParsedSubscriptionItem>()

        for (row in table.select("tr").drop(1)) {
            val cells = row.select("td")
            if (cells.size < 9) continue

            val rawCompanyCell = cells[0].text().trim()
            if (rawCompanyCell.isBlank()) continue
            val cleanName = cleanCompanyCell(rawCompanyCell)
            val ipoId = GmpCalculator.normalizeIpoId(cleanName)

            val rawStatus = cells[1].text().trim()
            val priceBand = cells[2].text().trim().takeIf { it.isNotBlank() && it != "-" }
            val issuePrice = parseUpperIssuePrice(priceBand)
            val issueSize = cells[3].text().trim().takeIf { it.isNotBlank() && it != "-" }
            val lotSize = parseLotFromMinInv(cells[4].text())

            val scheduleText = cells[5].text()
            val openIso = extractScheduleDate(scheduleText, "Opens")
            val closeIso = extractScheduleDate(scheduleText, "Closes")
            val allotIso = extractScheduleDate(scheduleText, "Allotment")
            val listIso = extractScheduleDate(scheduleText, "Listing")

            val gmpRupees = parseRupeeGmp(cells[6].text())
            val subOverall = parseSubscriptionMultiplier(cells[8].text())
            val detailHref = cells[9].selectFirst("a")?.absUrl("href")?.takeIf { it.startsWith("https://") }

            ipos += ParsedIpoItem(
                id = ipoId,
                ipoName = "$cleanName IPO",
                companyName = cleanName,
                issuePrice = issuePrice,
                priceBand = priceBand,
                openingDate = openIso,
                closingDate = closeIso,
                allotmentDate = allotIso,
                listingDate = listIso,
                lotSize = lotSize,
                issueSize = issueSize,
                status = deriveStatus(rawStatus, openIso, closeIso, listIso),
                directSourceUrl = detailHref
            )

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

            if (subOverall != null) {
                subs += ParsedSubscriptionItem(
                    ipoId = ipoId,
                    ipoName = cleanName,
                    overall = subOverall,
                    sourceName = defaultName,
                    updatedAt = now
                )
            }
        }

        return SourceFeedResult(
            ipos = ipos,
            gmps = gmps,
            subscriptions = subs,
            statusMessage = "Loaded ${ipos.size} IPOs (${gmps.size} with GMP) from NiftyTrader/FnoScan"
        )
    }

    override suspend fun fetchGmpForIpo(
        ipo: IpoEntity,
        knownDirectUrl: String?,
        baseUrlOverride: String?
    ): SingleIpoGmpResult {
        val targetUrl = baseUrlOverride ?: defaultUrl
        val (success, failure) = fetchHtmlOrFailure(targetUrl)
        if (failure != null) return failure

        val feed = fetchFeed(targetUrl)
        if (!feed.isSuccess) {
            return SingleIpoGmpResult.NotAvailable(feed.statusMessage)
        }
        val gmp = feed.gmps.firstOrNull {
            GmpCalculator.ipoNamesMatch(ipo.companyName, it.ipoName) ||
                GmpCalculator.ipoNamesMatch(ipo.ipoName, it.ipoName)
        } ?: return SingleIpoGmpResult.NotAvailable("GMP unavailable on NiftyTrader for ${ipo.ipoName}")

        val sub = feed.subscriptions.firstOrNull {
            GmpCalculator.ipoNamesMatch(ipo.companyName, it.ipoName)
        }
        return SingleIpoGmpResult.Found(
            gmp = gmp.copy(ipoId = ipo.id, ipoName = ipo.ipoName),
            subscription = sub?.copy(ipoId = ipo.id),
            directUrl = gmp.sourceUrl
        )
    }

    private fun cleanCompanyCell(raw: String): String {
        val withoutInitials = raw.replace(Regex("^[A-Z]{1,3}\\s+"), "")
        return GmpCalculator.cleanIpoName(withoutInitials)
    }

    private fun parseLotFromMinInv(raw: String): Int? {
        val match = Regex("Lot\\s*:\\s*([\\d,]+)\\s*sh", RegexOption.IGNORE_CASE).find(raw)
        return match?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
    }

    private fun extractScheduleDate(schedule: String, label: String): String? {
        val match = Regex("$label\\s+(\\d{1,2}\\s+[A-Za-z]{3}(?:\\s+\\d{4})?)", RegexOption.IGNORE_CASE)
            .find(schedule) ?: return null
        return IstTimeUtils.parseFlexibleDateToIso(match.groupValues[1])
    }
}

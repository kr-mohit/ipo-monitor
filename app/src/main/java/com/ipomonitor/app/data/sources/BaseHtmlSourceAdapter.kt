package com.ipomonitor.app.data.sources

import com.ipomonitor.app.data.network.HttpFetchResult
import com.ipomonitor.app.data.network.NetworkClient
import com.ipomonitor.app.domain.models.IpoStatus
import com.ipomonitor.app.utils.GmpCalculator
import com.ipomonitor.app.utils.IstTimeUtils
import java.time.LocalDate

abstract class BaseHtmlSourceAdapter(
    protected val networkClient: NetworkClient
) : GmpSourceAdapter {

    protected suspend fun fetchHtmlOrFailure(url: String): Pair<HttpFetchResult.Success?, SingleIpoGmpResult.NotAvailable?> {
        return when (val res = networkClient.fetchHtml(url)) {
            is HttpFetchResult.Success -> res to null
            is HttpFetchResult.HttpError -> {
                val isRate = res.statusCode == 429
                val isPerm = res.statusCode in listOf(400, 401, 403, 404, 410)
                null to SingleIpoGmpResult.NotAvailable(
                    reason = res.message,
                    isRateLimited = isRate,
                    retryAfterSeconds = res.retryAfterSeconds,
                    isPermanentError = isPerm
                )
            }
            is HttpFetchResult.NetworkFailure -> {
                null to SingleIpoGmpResult.NotAvailable(reason = res.message)
            }
        }
    }

    protected fun feedFailureFromHttp(error: HttpFetchResult): SourceFeedResult {
        return when (error) {
            is HttpFetchResult.HttpError -> SourceFeedResult(
                isSuccess = false,
                statusMessage = error.message,
                isPermanentError = error.statusCode in listOf(400, 401, 403, 404, 410),
                retryAfterSeconds = error.retryAfterSeconds
            )
            is HttpFetchResult.NetworkFailure -> SourceFeedResult(
                isSuccess = false,
                statusMessage = error.message
            )
            is HttpFetchResult.Success -> SourceFeedResult()
        }
    }

    companion object {
        fun parseFirstNumber(raw: String?): Double? {
            if (raw.isNullOrBlank()) return null
            val cleaned = raw.replace(",", "").trim()
            val match = Regex("[-+]?\\d+(?:\\.\\d+)?").find(cleaned) ?: return null
            return match.value.toDoubleOrNull()?.takeIf { it.isFinite() }
        }

        fun parseUpperIssuePrice(priceText: String?): Double? {
            if (priceText.isNullOrBlank()) return null
            val cleaned = priceText.replace(",", "")
            val matches = Regex("\\d+(?:\\.\\d+)?").findAll(cleaned).mapNotNull {
                it.value.toDoubleOrNull()
            }.toList()
            return matches.lastOrNull()?.takeIf { it > 0.0 }
        }

        fun parseRupeeGmp(raw: String?): Double? {
            if (raw.isNullOrBlank()) return null
            val cleaned = raw.replace(",", "").trim()
            if (cleaned == "-" || cleaned == "—" || cleaned.equals("N/A", ignoreCase = true)) {
                return null
            }
            val match = Regex("(?:₹|Rs\\.?|INR)?\\s*([-+]?\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
                .find(cleaned) ?: return null
            val value = match.groupValues[1].toDoubleOrNull() ?: return null
            return value.takeIf { GmpCalculator.isValidGmpRupees(it) }
        }

        fun parseSubscriptionMultiplier(raw: String?): Double? {
            if (raw.isNullOrBlank()) return null
            val cleaned = raw.replace(",", "").trim()
            if (cleaned == "-" || cleaned == "—" || cleaned.equals("N/A", ignoreCase = true)) {
                return null
            }
            val match = Regex("(\\d+(?:\\.\\d+)?)\\s*x?", RegexOption.IGNORE_CASE).find(cleaned) ?: return null
            return match.groupValues[1].toDoubleOrNull()?.takeIf { it >= 0.0 && it.isFinite() }
        }

        fun deriveStatus(
            rawStatus: String?,
            openDateIso: String?,
            closeDateIso: String?,
            listingDateIso: String?,
            today: LocalDate = IstTimeUtils.todayIst()
        ): IpoStatus {
            val open = IstTimeUtils.parseIsoDate(openDateIso)
            val close = IstTimeUtils.parseIsoDate(closeDateIso)
            val listing = IstTimeUtils.parseIsoDate(listingDateIso)

            if (listing != null && !today.isBefore(listing)) return IpoStatus.LISTED
            if (close != null && today.isAfter(close)) return IpoStatus.CLOSED
            if (open != null && close != null && !today.isBefore(open) && !today.isAfter(close)) {
                return IpoStatus.OPEN
            }
            if (open != null && today.isBefore(open)) return IpoStatus.UPCOMING

            val lowered = rawStatus.orEmpty().lowercase()
            return when {
                "list" in lowered -> IpoStatus.LISTED
                "open" in lowered || "live" in lowered || "current" in lowered -> IpoStatus.OPEN
                "close" in lowered -> IpoStatus.CLOSED
                else -> IpoStatus.UPCOMING
            }
        }
    }
}

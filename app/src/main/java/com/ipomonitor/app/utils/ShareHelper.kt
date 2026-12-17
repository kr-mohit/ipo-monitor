package com.ipomonitor.app.utils

import android.content.Context
import android.content.Intent
import com.ipomonitor.app.data.database.entities.GmpRecordEntity
import com.ipomonitor.app.data.database.entities.IpoEntity

object ShareHelper {
    fun buildShareText(ipo: IpoEntity, latestGmp: GmpRecordEntity?): String {
        val gmpRupeesText = if (latestGmp != null) {
            GmpCalculator.formatRupees(latestGmp.gmpRupees)
        } else {
            "Unavailable"
        }
        val gmpPercentText = if (latestGmp != null) {
            val computedPct = latestGmp.gmpPercentage
                ?: GmpCalculator.calculatePercentage(latestGmp.gmpRupees, ipo.issuePrice)
            GmpCalculator.formatPercentage(computedPct)
        } else {
            "Unavailable"
        }
        val issuePriceText = ipo.issuePrice?.let { GmpCalculator.formatRupees(it) }
            ?: ipo.priceBand
            ?: "TBA"
        val closingDateText = IstTimeUtils.formatDateDisplay(ipo.closingDate)
        val timestampText = if (latestGmp != null) {
            val ts = latestGmp.sourceUpdatedAt ?: latestGmp.fetchedAt
            IstTimeUtils.formatDateTimeDisplay(ts)
        } else {
            "Unavailable"
        }
        val sourceText = when {
            latestGmp == null -> "Unavailable"
            latestGmp.isManualEntry -> "Manually entered"
            else -> latestGmp.sourceName
        }

        return buildString {
            appendLine("IPO UPDATE")
            appendLine()
            appendLine("IPO Name: ${ipo.ipoName}")
            appendLine()
            appendLine("Company: ${ipo.companyName}")
            appendLine()
            appendLine("GMP: $gmpRupeesText")
            appendLine()
            appendLine("GMP Percentage: $gmpPercentText")
            appendLine()
            appendLine("Issue Price: $issuePriceText")
            appendLine()
            appendLine("Closing Date: $closingDateText")
            appendLine()
            appendLine("GMP Last Updated: $timestampText")
            appendLine()
            appendLine("Source: $sourceText")
            appendLine()
            append("GMP is unofficial and is not a guarantee of listing gains.")
        }
    }

    fun shareIpo(context: Context, ipo: IpoEntity, latestGmp: GmpRecordEntity?) {
        val shareText = buildShareText(ipo, latestGmp)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "IPO UPDATE - ${ipo.ipoName}")
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
        val chooser = Intent.createChooser(sendIntent, "Share IPO via").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}

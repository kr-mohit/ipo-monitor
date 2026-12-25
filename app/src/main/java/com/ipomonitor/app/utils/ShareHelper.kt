package com.ipomonitor.app.utils

import android.content.Context
import android.content.Intent
import com.ipomonitor.app.data.database.entities.GmpRecordEntity
import com.ipomonitor.app.data.database.entities.IpoEntity
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

object ShareHelper {
    const val SHARE_LINK_BASE_URL = "https://kr-mohit.github.io/ipo-monitor/"

    fun buildDetailLink(ipoId: String): String {
        val encodedId = URLEncoder.encode(ipoId, StandardCharsets.UTF_8.name())
        return "$SHARE_LINK_BASE_URL?ipo=$encodedId"
    }

    fun formatCompactPercentage(percent: Double?): String {
        if (percent == null || !percent.isFinite()) return "Unavailable"
        return if (percent % 1.0 == 0.0) {
            "${percent.toInt()}%"
        } else {
            String.format(Locale.ENGLISH, "%.2f%%", percent).trimEnd('0').trimEnd('.')
                .let { if (it.endsWith("%")) it else "$it%" }
        }
    }

    fun buildShareText(ipo: IpoEntity, latestGmp: GmpRecordEntity?): String {
        val gmpText = if (latestGmp != null) {
            val computedPct = GmpCalculator.calculatePercentage(latestGmp.gmpRupees, ipo.issuePrice)
                ?: latestGmp.gmpPercentage
            if (computedPct != null) {
                formatCompactPercentage(computedPct)
            } else {
                GmpCalculator.formatRupees(latestGmp.gmpRupees)
            }
        } else {
            "Unavailable"
        }

        val closingDateText = IstTimeUtils.formatFullDateDisplay(ipo.closingDate)
        val detailLink = buildDetailLink(ipo.id)

        return buildString {
            appendLine("IPO Alert!")
            appendLine(ipo.ipoName)
            appendLine("GMP: $gmpText")
            appendLine("Closing date: $closingDateText")
            append("View Details -> $detailLink")
        }
    }

    fun shareIpo(context: Context, ipo: IpoEntity, latestGmp: GmpRecordEntity?) {
        val shareText = buildShareText(ipo, latestGmp)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "IPO Alert! - ${ipo.ipoName}")
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
        val chooser = Intent.createChooser(sendIntent, "Share IPO via").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}

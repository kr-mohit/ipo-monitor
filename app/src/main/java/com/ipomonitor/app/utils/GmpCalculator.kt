package com.ipomonitor.app.utils

import java.util.Locale
import kotlin.math.roundToInt

object GmpCalculator {
    const val STALE_THRESHOLD_MILLIS: Long = 6L * 60L * 60L * 1000L

    fun calculatePercentage(gmpRupees: Double?, issuePrice: Double?): Double? {
        if (gmpRupees == null || issuePrice == null) return null
        if (!gmpRupees.isFinite() || !issuePrice.isFinite() || issuePrice <= 0.0) return null
        val raw = (gmpRupees / issuePrice) * 100.0
        return (raw * 100.0).roundToInt() / 100.0
    }

    fun isValidGmpRupees(gmpRupees: Double?, issuePrice: Double? = null): Boolean {
        if (gmpRupees == null || !gmpRupees.isFinite()) return false
        if (gmpRupees > 100_000.0 || gmpRupees < -100_000.0) return false
        if (issuePrice != null && issuePrice > 0.0 && gmpRupees < -issuePrice) return false
        return true
    }

    fun isStrictlyAboveThreshold(gmpPercentage: Double?, thresholdPercent: Double): Boolean {
        if (gmpPercentage == null || !gmpPercentage.isFinite()) return false
        return gmpPercentage > thresholdPercent
    }

    fun isStale(referenceTimestampMillis: Long?, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (referenceTimestampMillis == null || referenceTimestampMillis <= 0L) return true
        return (nowMillis - referenceTimestampMillis) > STALE_THRESHOLD_MILLIS
    }

    fun formatRupees(amount: Double?): String {
        if (amount == null || !amount.isFinite()) return "Unavailable"
        return if (amount % 1.0 == 0.0) {
            "₹${amount.toInt()}"
        } else {
            String.format(Locale.ENGLISH, "₹%.2f", amount)
        }
    }

    fun formatPercentage(percent: Double?): String {
        if (percent == null || !percent.isFinite()) return "Unavailable"
        return String.format(Locale.ENGLISH, "%.2f%%", percent)
    }

    fun normalizeIpoId(rawName: String): String {
        val cleaned = cleanIpoName(rawName)
            .lowercase(Locale.ENGLISH)
            .replace("&", "and")
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
        return cleaned.ifBlank { "ipo-${rawName.hashCode().toUInt()}" }
    }

    fun cleanIpoName(rawName: String): String {
        return rawName
            .replace(Regex("\\s+"), " ")
            .replace(Regex("\\b(NSE\\s*&\\s*BSE|BSE\\s*SME|NSE\\s*SME|Mainboard|SME|IPO|Open\\s*Today|Closes\\s*Today|Upcoming)\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\b(Limited|Ltd\\.?)\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { rawName.trim() }
    }

    fun ipoNamesMatch(nameA: String, nameB: String): Boolean {
        val normA = normalizeIpoId(nameA)
        val normB = normalizeIpoId(nameB)
        if (normA == normB) return true
        val tokensA = normA.split("-").filter { it.length >= 2 }.toSet()
        val tokensB = normB.split("-").filter { it.length >= 2 }.toSet()
        if (tokensA.isEmpty() || tokensB.isEmpty()) return false
        val intersection = tokensA.intersect(tokensB).size
        val minSize = minOf(tokensA.size, tokensB.size)
        return intersection == minSize && intersection >= 1
    }
}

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
        var cleaned = rawName
            .replace(Regex("<[^>]*>"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        // IPO pages often append status badges and calls to action to the company title.
        // Remove only trailing labels so legitimate words inside a company name are preserved.
        val trailingLabel = Regex(
            "(?i)\\s+(?:apply(?:\\s+now)?|closing\\s+today|closes?\\s+today|open(?:ing)?\\s+today|upcoming|listed|closed|open|" +
                "view\\s+details|check\\s+allotment|allotment|gmp|ipo|mainboard|sme|nse(?:\\s*&\\s*bse)?|bse)\\s*$"
        )
        repeat(8) {
            val withoutLabel = cleaned.replace(trailingLabel, "").trim()
            if (withoutLabel == cleaned) return@repeat
            cleaned = withoutLabel
        }

        cleaned = cleaned
            .replace(Regex("(?i)\\s+(?:private\\s+limited|pvt\\.?\\s+ltd\\.?|limited|ltd\\.?)$"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        return cleaned.ifBlank { rawName.trim() }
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

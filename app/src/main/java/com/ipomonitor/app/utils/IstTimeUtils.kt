package com.ipomonitor.app.utils

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.MonthDay
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale

object IstTimeUtils {
    val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")

    private val isoDateFormatter: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE
    private val displayDateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val fullDateWithYearFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
    private val fullDateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)
    private val displayDateTimeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a", Locale.ENGLISH)
    private val timeOnlyFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("hh:mm a", Locale.ENGLISH)

    private val dayMonthYearFormats = listOf(
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d MMM yyyy").toFormatter(Locale.ENGLISH),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d-MMM-yyyy").toFormatter(Locale.ENGLISH),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("dd MMM yyyy").toFormatter(Locale.ENGLISH),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("dd-MMM-yyyy").toFormatter(Locale.ENGLISH),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("yyyy-MM-dd").toFormatter(Locale.ENGLISH)
    )

    private val dayMonthNoYearFormats = listOf(
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d-MMM").toFormatter(Locale.ENGLISH),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d MMM").toFormatter(Locale.ENGLISH)
    )

    fun todayIst(nowMillis: Long = System.currentTimeMillis()): LocalDate =
        Instant.ofEpochMilli(nowMillis).atZone(IST_ZONE).toLocalDate()

    fun todayIsoIst(nowMillis: Long = System.currentTimeMillis()): String =
        todayIst(nowMillis).format(isoDateFormatter)

    fun startOfTodayIstMillis(nowMillis: Long = System.currentTimeMillis()): Long =
        todayIst(nowMillis).atStartOfDay(IST_ZONE).toInstant().toEpochMilli()

    fun toIsoDate(date: LocalDate): String = date.format(isoDateFormatter)

    fun parseIsoDate(raw: String?): LocalDate? {
        if (raw.isNullOrBlank()) return null
        return runCatching { LocalDate.parse(raw.trim(), isoDateFormatter) }.getOrNull()
    }

    fun parseFlexibleDateToIso(
        raw: String?,
        referenceDate: LocalDate = todayIst()
    ): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim()
            .replace(",", " ")
            .replace(Regex("\\s+"), " ")
        if (cleaned == "-" || cleaned.equals("TBA", ignoreCase = true) || cleaned.equals("N/A", ignoreCase = true)) {
            return null
        }

        for (fmt in dayMonthYearFormats) {
            val parsed = runCatching { LocalDate.parse(cleaned, fmt) }.getOrNull()
            if (parsed != null) return parsed.format(isoDateFormatter)
        }

        for (fmt in dayMonthNoYearFormats) {
            val md = runCatching { MonthDay.parse(cleaned, fmt) }.getOrNull()
            if (md != null) {
                var candidate = md.atYear(referenceDate.year)
                if (referenceDate.monthValue == 12 && md.monthValue <= 2) {
                    candidate = md.atYear(referenceDate.year + 1)
                } else if (referenceDate.monthValue == 1 && md.monthValue >= 11) {
                    candidate = md.atYear(referenceDate.year - 1)
                }
                return candidate.format(isoDateFormatter)
            }
        }
        return null
    }

    /**
     * Parses timestamps like "17-Dec 16:02" or "17 Dec 2026 15:30" in IST.
     */
    fun parseSourceTimestampMillis(
        raw: String?,
        referenceDate: LocalDate = todayIst()
    ): Long? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim().replace(Regex("\\s+"), " ")

        val fullMatch = Regex("(\\d{1,2}[- ]?[A-Za-z]{3}(?:[- ]?\\d{4})?)\\s+(\\d{1,2}:\\d{2})(?:\\s*(AM|PM))?", RegexOption.IGNORE_CASE)
            .find(cleaned)
        if (fullMatch != null) {
            val dateIso = parseFlexibleDateToIso(fullMatch.groupValues[1], referenceDate) ?: return null
            val date = parseIsoDate(dateIso) ?: return null
            val timeStr = fullMatch.groupValues[2]
            val amPm = fullMatch.groupValues[3]
            val time = if (amPm.isNotBlank()) {
                runCatching {
                    LocalTime.parse(
                        "$timeStr ${amPm.uppercase(Locale.ENGLISH)}",
                        DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
                    )
                }.getOrNull()
            } else {
                runCatching { LocalTime.parse(timeStr, DateTimeFormatter.ofPattern("H:mm")) }.getOrNull()
            } ?: return null
            return LocalDateTime.of(date, time).atZone(IST_ZONE).toInstant().toEpochMilli()
        }

        val dateOnlyIso = parseFlexibleDateToIso(cleaned, referenceDate) ?: return null
        val dateOnly = parseIsoDate(dateOnlyIso) ?: return null
        return dateOnly.atTime(9, 0).atZone(IST_ZONE).toInstant().toEpochMilli()
    }

    fun formatDateDisplay(isoDate: String?): String {
        val parsed = parseIsoDate(isoDate) ?: return "TBA"
        return parsed.format(displayDateFormatter)
    }

    fun formatFullDateDisplay(isoDate: String?): String {
        val parsed = parseIsoDate(isoDate) ?: return "TBA"
        return parsed.format(fullDateWithYearFormatter)
    }

    fun formatClosingDateNotification(isoDate: String?): String {
        val parsed = parseIsoDate(isoDate) ?: return "Today"
        return parsed.format(fullDateFormatter)
    }

    fun formatDateTimeDisplay(millis: Long?): String {
        if (millis == null || millis <= 0L) return "Unavailable"
        return Instant.ofEpochMilli(millis).atZone(IST_ZONE).format(displayDateTimeFormatter)
    }

    fun formatTimeDisplay(millis: Long?): String {
        if (millis == null || millis <= 0L) return "Unavailable"
        return Instant.ofEpochMilli(millis).atZone(IST_ZONE).format(timeOnlyFormatter)
    }
}

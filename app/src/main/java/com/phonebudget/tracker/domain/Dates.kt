package com.phonebudget.tracker.domain

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Date / time recognition shared by the single-receipt and statement-list parsers. */
object Dates {
    private val MONTHS = mapOf(
        "jan" to 1, "januari" to 1, "january" to 1,
        "feb" to 2, "februari" to 2, "february" to 2, "pebruari" to 2,
        "mar" to 3, "maret" to 3, "march" to 3,
        "apr" to 4, "april" to 4,
        "mei" to 5, "may" to 5,
        "jun" to 6, "juni" to 6, "june" to 6,
        "jul" to 7, "juli" to 7, "july" to 7,
        "agu" to 8, "agt" to 8, "ags" to 8, "agustus" to 8, "aug" to 8, "august" to 8,
        "sep" to 9, "sept" to 9, "september" to 9,
        "okt" to 10, "oktober" to 10, "oct" to 10, "october" to 10,
        "nov" to 11, "november" to 11, "nopember" to 11,
        "des" to 12, "desember" to 12, "dec" to 12, "december" to 12,
    )
    private val DMY = Regex("(?<!\\d)(\\d{1,2})[/\\-.](\\d{1,2})[/\\-.](\\d{4}|\\d{2})(?!\\d)")
    private val YMD = Regex("(?<!\\d)(\\d{4})[/\\-.](\\d{1,2})[/\\-.](\\d{1,2})(?!\\d)")
    private val D_MON_Y = Regex("(?<!\\d)(\\d{1,2})[\\s\\-/]*([A-Za-z]{3,9})\\.?[\\s\\-/,]*(\\d{4}|\\d{2})(?!\\d)")
    private val MON_D_Y = Regex("(?<![A-Za-z])([A-Za-z]{3,9})\\.?\\s+(\\d{1,2}),?\\s+(\\d{4})(?!\\d)")
    private val D_MON = Regex("(?<!\\d)(\\d{1,2})\\s+([A-Za-z]{3,9})\\.?(?![A-Za-z])(?!\\s*\\d)")
    private val TIME_COLON = Regex("(?<!\\d)([01]?\\d|2[0-3]):([0-5]\\d)(?::([0-5]\\d))?(?!\\d)")
    private val TIME_DOT_TZ = Regex("(?i)(?<!\\d)([01]?\\d|2[0-3])\\.([0-5]\\d)(?:\\.([0-5]\\d))?\\s*(wib|wita|wit|am|pm)")

    /** All full dates (with year) found in a line, with their character ranges. */
    fun dateMatches(line: String): List<Pair<IntRange, LocalDate>> {
        val out = mutableListOf<Pair<IntRange, LocalDate>>()
        fun overlaps(r: IntRange) = out.any { it.first.first <= r.last && r.first <= it.first.last }
        YMD.findAll(line).forEach { m ->
            val (y, mo, d) = m.destructured
            safeDate(y.toInt(), mo.toInt(), d.toInt())?.let { out += m.range to it }
        }
        DMY.findAll(line).forEach { m ->
            if (overlaps(m.range)) return@forEach
            val (d, mo, y) = m.destructured
            var day = d.toInt()
            var month = mo.toInt()
            if (month > 12 && day <= 12) { val t = day; day = month; month = t }
            safeDate(fixYear(y), month, day)?.let { out += m.range to it }
        }
        D_MON_Y.findAll(line).forEach { m ->
            if (overlaps(m.range)) return@forEach
            val (d, mon, y) = m.destructured
            val month = MONTHS[mon.lowercase()] ?: return@forEach
            safeDate(fixYear(y), month, d.toInt())?.let { out += m.range to it }
        }
        MON_D_Y.findAll(line).forEach { m ->
            if (overlaps(m.range)) return@forEach
            val (mon, d, y) = m.destructured
            val month = MONTHS[mon.lowercase()] ?: return@forEach
            safeDate(y.toInt(), month, d.toInt())?.let { out += m.range to it }
        }
        return out.sortedBy { it.first.first }
    }

    /** Like [dateMatches] but also accepts "08 Dec" (no year), inferring the most recent past year. */
    fun findDateLenient(line: String, today: LocalDate): LocalDate? {
        dateMatches(line).firstOrNull()?.let { return it.second }
        val m = D_MON.find(line) ?: return null
        val month = MONTHS[m.groupValues[2].lowercase()] ?: return null
        val d = safeDate(today.year, month, m.groupValues[1].toInt()) ?: return null
        return if (d.isAfter(today.plusDays(1))) d.minusYears(1) else d
    }

    fun spans(line: String): List<IntRange> =
        dateMatches(line).map { it.first } +
            TIME_COLON.findAll(line).map { it.range }.toList() +
            TIME_DOT_TZ.findAll(line).map { it.range }.toList()

    fun findTime(line: String): LocalTime? {
        val m = TIME_COLON.find(line) ?: TIME_DOT_TZ.find(line) ?: return null
        var h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        val sec = m.groupValues[3].toIntOrNull() ?: 0
        val ampm = if (m.groups.size > 4) m.groups[4]?.value?.lowercase() else null
        if (ampm == "pm" && h < 12) h += 12
        if (ampm == "am" && h == 12) h = 0
        return runCatching { LocalTime.of(h, min, sec) }.getOrNull()
    }

    /** First date in the text (time from the same or next line), as epoch millis. */
    fun findDateMillis(lines: List<String>, zone: ZoneId): Long? {
        for (i in lines.indices) {
            val date = dateMatches(lines[i]).firstOrNull()?.second ?: continue
            val time = findTime(lines[i]) ?: lines.getOrNull(i + 1)?.let { findTime(it) } ?: LocalTime.NOON
            return LocalDateTime.of(date, time).atZone(zone).toInstant().toEpochMilli()
        }
        return null
    }

    fun monthName(word: String): Int? = MONTHS[word.lowercase()]

    private fun fixYear(y: String): Int = if (y.length == 2) 2000 + y.toInt() else y.toInt()

    private fun safeDate(y: Int, m: Int, d: Int): LocalDate? {
        if (y !in 2000..2100 || m !in 1..12 || d !in 1..31) return null
        return runCatching { LocalDate.of(y, m, d) }.getOrNull()
    }
}

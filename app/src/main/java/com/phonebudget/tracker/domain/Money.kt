package com.phonebudget.tracker.domain

import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale

/**
 * Amounts are stored as Long "cents" (value x 100) for every currency, so no floating point
 * is ever used for money. Zero-decimal currencies such as IDR simply display without decimals.
 */
object Money {
    val supportedCurrencies = listOf("IDR", "USD", "SGD", "MYR", "THB", "PHP", "VND", "EUR", "GBP", "JPY", "AUD")

    private val symbols = mapOf(
        "IDR" to "Rp", "USD" to "$", "SGD" to "S$", "MYR" to "RM", "THB" to "฿", "PHP" to "₱",
        "VND" to "₫", "EUR" to "€", "GBP" to "£", "JPY" to "¥", "AUD" to "A$",
    )
    private val zeroDecimal = setOf("IDR", "JPY", "VND", "KRW")

    fun symbol(code: String): String = symbols[code] ?: code

    fun decimals(code: String): Int = if (code in zeroDecimal) 0 else 2

    private fun locale(code: String): Locale =
        if (code == "IDR") Locale.forLanguageTag("id-ID") else Locale.US

    /** Plain number, e.g. "45.000" for IDR or "12.50" for USD. */
    fun formatNumber(cents: Long, code: String): String {
        val d = decimals(code)
        val nf = NumberFormat.getNumberInstance(locale(code)).apply {
            minimumFractionDigits = d
            maximumFractionDigits = d
        }
        return nf.format(BigDecimal.valueOf(kotlin.math.abs(cents), 2))
    }

    /** Full money string, e.g. "Rp 45.000", "$12.50", "-Rp 5.000". */
    fun format(cents: Long, code: String): String {
        val sym = symbol(code)
        val sep = if (sym.last().isLetter()) " " else ""
        val sign = if (cents < 0) "-" else ""
        return "$sign$sym$sep${formatNumber(cents, code)}"
    }

    /** Short form for chart labels: "Rp 1,2jt" style is locale-specific, so keep it simple: 1.2M / 450K. */
    fun formatShort(cents: Long, code: String): String {
        val units = cents / 100.0
        val abs = kotlin.math.abs(units)
        val body = when {
            abs >= 1_000_000_000 -> String.format(Locale.US, "%.1fB", units / 1_000_000_000)
            abs >= 1_000_000 -> String.format(Locale.US, "%.1fM", units / 1_000_000)
            abs >= 10_000 -> String.format(Locale.US, "%.0fK", units / 1_000)
            else -> return format(cents, code)
        }
        return "${symbol(code)}${if (symbol(code).last().isLetter()) " " else ""}$body"
    }

    /** Parses user input or OCR tokens like "45.000", "Rp 1.250.000,00", "12.50". */
    fun parseToCents(input: String): Long? {
        val cleaned = input.replace(Regex("(?i)(rp\\.?|idr|usd|sgd|myr|rm|thb|eur|gbp|jpy|aud|php|vnd)"), "")
            .replace(Regex("[^0-9.,]"), "")
        return parseAmountToCents(cleaned)
    }

    /** Value for an editable text field (no symbol, no grouping for easy editing). */
    fun toEditable(cents: Long, code: String): String {
        val d = decimals(code)
        val bd = BigDecimal.valueOf(cents, 2)
        return if (d == 0 || cents % 100 == 0L) bd.setScale(0, java.math.RoundingMode.HALF_UP).toPlainString()
        else bd.toPlainString()
    }
}

private val GROUPED = Regex("^\\d{1,3}([.,]\\d{3})+$")
private val SUPERSCRIPTS = Regex("[⁰¹²³⁴⁵⁶⁷⁸⁹°º]+")
// "25.00000" / "2.5000" = "25.000" / "2.500" followed by superscript cents ("00", or just one "0") that OCR glued on.
private val GLUED_DECIMALS = Regex("(?<![\\d.,])(\\d{1,3}(?:([.,])\\d{3})*[.,]\\d{3})(\\d{1,2})(?![\\d.,])")

/**
 * Cleans OCR money text before parsing: non-breaking spaces, superscript cents ("Rp 25.000⁰⁰"),
 * and superscript cents glued onto the number ("Rp 25.00000" -> "Rp 25.000,00").
 */
fun normalizeMoneyText(s: String): String {
    var t = s.replace(' ', ' ').replace('−', '-').replace('–', '-')
    t = SUPERSCRIPTS.replace(t, "")
    t = GLUED_DECIMALS.replace(t) { m ->
        val number = m.groupValues[1]
        val groupSep = number.first { it == '.' || it == ',' }
        val decimalSep = if (groupSep == '.') ',' else '.'
        number + decimalSep + m.groupValues[3]
    }
    return t
}

/**
 * Decides whether '.' / ',' are thousand separators or a decimal point:
 *  "45.000" -> 45000, "45.000,00" -> 45000, "1,250,000.00" -> 1250000, "12.50" -> 12.5, "12,5" -> 12.5
 * Returns null for malformed tokens such as "1.2.3".
 */
fun parseAmountToCents(token: String): Long? {
    val t = token.trim().trimEnd('-', '.', ',').trimStart('.', ',')
    if (t.isEmpty() || !t.all { it.isDigit() || it == '.' || it == ',' }) return null
    val lastSep = t.indexOfLast { it == '.' || it == ',' }
    if (lastSep == -1) {
        if (t.length > 13) return null
        return t.toLongOrNull()?.times(100)
    }
    val tail = t.substring(lastSep + 1)
    val head = t.substring(0, lastSep)
    val sepChar = t[lastSep]

    val integerPart: String
    val fraction: String
    if (tail.length in 1..2 && !head.contains(sepChar)) {
        // decimal separator; head may contain the other char as grouping
        if (head.isEmpty()) return null
        if (head.any { it == '.' || it == ',' }) {
            if (!GROUPED.matches(head)) return null
            if (head.contains(if (sepChar == '.') '.' else ',')) return null
        }
        integerPart = head.filter { it.isDigit() }
        fraction = tail.padEnd(2, '0')
    } else if (tail.length == 3) {
        if (!GROUPED.matches(t)) return null
        val seps = t.filter { it == '.' || it == ',' }.toSet()
        if (seps.size != 1) return null
        integerPart = t.filter { it.isDigit() }
        fraction = "00"
    } else {
        return null
    }
    if (integerPart.isEmpty() || integerPart.length > 13) return null
    val whole = integerPart.toLongOrNull() ?: return null
    return whole * 100 + fraction.toLong()
}

package com.phonebudget.tracker.domain

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

enum class ReceiptKind { TRANSFER, RECEIPT, OTHER }

data class ParsedReceipt(
    val kind: ReceiptKind,
    val isIncome: Boolean,
    val amountCents: Long?,
    val currency: String?,
    val counterparty: String?,
    val note: String?,
    val dateMillis: Long?,
    /** 0..1, how sure we are about the amount. */
    val confidence: Float,
    /** True when the image very likely is a receipt / transfer proof (used to filter auto-imports). */
    val looksFinancial: Boolean,
)

/**
 * Rule-based parser for OCR text of store receipts and bank / e-wallet transfer screenshots.
 * Tuned for Indonesian bank apps (BCA, Mandiri Livin', BRImo, BNI) with generic English fallbacks.
 * Pure Kotlin so it is unit-testable on the JVM.
 */
object ReceiptParser {

    fun parse(raw: String, zone: ZoneId = ZoneId.systemDefault()): ParsedReceipt {
        val lines = raw.lines()
            .map { it.replace(' ', ' ').replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotEmpty() }
        val lower = lines.map { it.lowercase() }
        val all = lower.joinToString("\n")

        val transferHits = TRANSFER_RE.findAll(all).map { it.value }.toSet().size
        val receiptHits = RECEIPT_RE.findAll(all).map { it.value }.toSet().size
        val kind = when {
            transferHits >= 2 && transferHits >= receiptHits -> ReceiptKind.TRANSFER
            receiptHits >= 2 -> ReceiptKind.RECEIPT
            transferHits >= 1 -> ReceiptKind.TRANSFER
            receiptHits >= 1 -> ReceiptKind.RECEIPT
            else -> ReceiptKind.OTHER
        }
        val isIncome = INCOME_RE.containsMatchIn(all)

        val best = findAmount(lines, lower)
        val amount = best?.takeIf { it.score >= 2 }
        val counterparty = findCounterparty(lines, lower, kind)
        val note = findLabelValue(lines, lower, NOTE_LABELS)?.takeIf { it.any(Char::isLetterOrDigit) }
        val date = findDate(lines, zone)

        val confidence = when {
            amount == null -> 0f
            amount.score >= 10 -> 0.95f
            amount.score >= 7 -> 0.8f
            amount.score >= 4 -> 0.6f
            else -> 0.35f
        }
        val looksFinancial = amount != null &&
            (amount.currency != null || amount.keyword || kind != ReceiptKind.OTHER)

        return ParsedReceipt(
            kind = kind,
            isIncome = isIncome,
            amountCents = amount?.cents,
            currency = amount?.currency,
            counterparty = counterparty,
            note = note,
            dateMillis = date,
            confidence = confidence,
            looksFinancial = looksFinancial,
        )
    }

    // ---------------------------------------------------------------- amount

    private data class Candidate(
        val cents: Long,
        val score: Int,
        val currency: String?,
        val keyword: Boolean,
    )

    private val TOKEN = Regex("\\d[\\d.,]*\\d|\\d")
    private val GROUPED = Regex("^\\d{1,3}([.,]\\d{3})+([.,]\\d{1,2})?$")
    private val CURRENCY_BEFORE =
        Regex("(?i)(rp\\.?|idr|usd|us\\$|s\\$|sgd|rm|myr|thb|฿|php|₱|eur|€|gbp|£|jpy|¥|vnd|₫|aud|a\\$|\\$)\\s*:?\\s*-?\\s*$")
    private val CURRENCY_AFTER = Regex("(?i)^\\s*(idr|rp|usd|sgd|myr|thb|baht|php|eur|gbp|jpy|vnd|aud)(?![a-z])")

    private fun currencyCode(sym: String): String? = when (sym.lowercase().trimEnd('.')) {
        "rp", "idr" -> "IDR"
        "usd", "us$", "$" -> "USD"
        "s$", "sgd" -> "SGD"
        "rm", "myr" -> "MYR"
        "thb", "฿", "baht" -> "THB"
        "php", "₱" -> "PHP"
        "eur", "€" -> "EUR"
        "gbp", "£" -> "GBP"
        "jpy", "¥" -> "JPY"
        "vnd", "₫" -> "VND"
        "aud", "a$" -> "AUD"
        else -> null
    }

    private fun findAmount(lines: List<String>, lower: List<String>): Candidate? {
        val candidates = mutableListOf<Candidate>()
        for (i in lines.indices) {
            val line = lines[i]
            val low = lower[i]
            val prevLow = lower.getOrNull(i - 1)
            val prevIsLabel = prevLow != null && !prevLow.any { it.isDigit() }
            val skip = dateSpans(line) + timeSpans(line)

            val lineTotal = TOTAL_RE.containsMatchIn(low)
            val lineNeg = NEG_RE.containsMatchIn(low)
            val lineId = ID_RE.containsMatchIn(low)
            val prevTotal = prevIsLabel && TOTAL_RE.containsMatchIn(prevLow!!)
            val prevNeg = prevIsLabel && NEG_RE.containsMatchIn(prevLow!!)

            for (m in TOKEN.findAll(line)) {
                if (skip.any { it.first <= m.range.last && m.range.first <= it.last }) continue
                val before = line.substring(0, m.range.first)
                val after = line.substring(m.range.last + 1)
                if (after.trimStart().startsWith("%")) continue
                val curMatch = CURRENCY_BEFORE.find(before) ?: CURRENCY_AFTER.find(after)
                val cur = curMatch?.let { currencyCode(it.groupValues[1]) }
                // part of an alphanumeric code like INV12345 or 12AB
                if (cur == null && before.lastOrNull()?.isLetter() == true) continue
                if (after.firstOrNull()?.isLetter() == true && CURRENCY_AFTER.find(after) == null) continue

                val cents = parseAmountToCents(m.value) ?: continue
                if (cents <= 0) continue
                val digitsOnly = m.value.all { it.isDigit() }
                val keyword = lineTotal || prevTotal

                var s = 0
                if (cur != null) s += 5
                if (!digitsOnly && GROUPED.matches(m.value)) s += 2
                if (keyword) s += 6
                if (lineNeg || prevNeg) s -= 6
                if (lineId && cur == null) s -= 5
                if (digitsOnly && m.value.length >= 7 && cur == null) s -= 6
                if (cents < 100_00 && cur == null) s -= 3
                if (digitsOnly && m.value.length > 1 && m.value.startsWith("0")) s -= 4
                candidates += Candidate(cents, s, cur, keyword)
            }
        }
        return candidates.maxWithOrNull(compareBy<Candidate>({ it.score }, { it.cents }))
    }

    // ---------------------------------------------------------------- counterparty / note

    private val COUNTERPARTY_LABELS = listOf(
        "nama penerima", "penerima", "nama tujuan", "rekening tujuan", "nama merchant", "merchant",
        "transfer ke", "transfer to", "kirim ke", "bayar ke", "dibayar ke", "paid to", "pay to",
        "beneficiary name", "beneficiary", "recipient", "kepada", "tujuan", "toko", "ke", "to",
    )
    private val NOTE_LABELS = listOf(
        "berita transfer", "berita", "keterangan", "catatan", "pesan", "remarks", "remark",
        "notes", "note", "description", "deskripsi", "tujuan transaksi", "memo", "news",
    )
    private val GENERIC_TITLES = setOf(
        "struk", "receipt", "invoice", "nota", "berhasil", "sukses", "success", "successful",
        "transaksi berhasil", "transfer berhasil", "pembayaran berhasil", "payment successful",
        "detail transaksi", "bukti transfer", "bukti pembayaran", "m-transfer", "selamat datang",
        "welcome", "kasir", "copy", "customer copy", "salinan", "transfer", "e-receipt", "receipt detail",
    )

    private fun findLabelValue(lines: List<String>, lower: List<String>, labels: List<String>): String? {
        for (label in labels) {
            val re = Regex("^" + Regex.escape(label) + "(?:\\s*[:：=\\-]\\s*|\\s+|$)")
            for (i in lines.indices) {
                val m = re.find(lower[i]) ?: continue
                val inline = lines[i].substring(minOf(m.range.last + 1, lines[i].length)).trim()
                if (inline == "-" || inline == "–") continue // explicitly empty field
                if (inline.length >= 2) return inline
                val next = lines.getOrNull(i + 1)?.trim() ?: continue
                val nextLow = next.lowercase()
                if (next.length >= 2 && next.any { it.isLetter() } && !isLabelLine(nextLow) &&
                    !ID_RE.containsMatchIn(nextLow) && !NEG_RE.containsMatchIn(nextLow)
                ) {
                    return next
                }
            }
        }
        return null
    }

    private fun isLabelLine(low: String): Boolean =
        (COUNTERPARTY_LABELS + NOTE_LABELS).any { low == it || low.startsWith("$it:") } ||
            TOTAL_RE.containsMatchIn(low) || low.contains("rp")

    private val BANK_NAMES = setOf(
        "bca", "bank bca", "bri", "bank bri", "bni", "bank bni", "mandiri", "bank mandiri", "btn", "cimb",
        "cimb niaga", "permata", "danamon", "ocbc", "jago", "bank jago", "seabank", "bsi", "gopay", "ovo",
        "dana", "shopeepay", "linkaja", "jenius", "blu", "bank",
    )

    private fun findCounterparty(lines: List<String>, lower: List<String>, kind: ReceiptKind): String? {
        var bankFallback: String? = null
        for (label in COUNTERPARTY_LABELS) {
            val re = Regex("^" + Regex.escape(label) + "(?:\\s*[:：\\-]\\s*|\\s+|$)")
            for (i in lines.indices) {
                if (lower[i].startsWith("tujuan transaksi")) continue
                val m = re.find(lower[i]) ?: continue
                val inline = cleanName(lines[i].substring(minOf(m.range.last + 1, lines[i].length)))
                if (inline != null) {
                    if (inline.lowercase() !in BANK_NAMES) return inline
                    if (bankFallback == null) bankFallback = inline
                }
                // value was empty, an account number or a bank: the name is usually on the next line(s)
                for (j in i + 1..minOf(i + 2, lines.lastIndex)) {
                    if (isLabelLine(lower[j])) break
                    val name = cleanName(lines[j]) ?: continue
                    if (name.lowercase() !in BANK_NAMES) return name
                    if (bankFallback == null) bankFallback = name
                }
            }
        }
        if (bankFallback != null) return bankFallback
        if (kind != ReceiptKind.TRANSFER) {
            for (i in 0 until minOf(5, lines.size)) {
                val low = lower[i]
                if (low in GENERIC_TITLES || DATE_LIKE.containsMatchIn(low)) continue
                if (TOTAL_RE.containsMatchIn(low) || TRANSFER_RE.containsMatchIn(low)) continue
                cleanName(lines[i])?.let { return it }
            }
        }
        return null
    }

    private val DATE_LIKE = Regex("\\d{1,4}[/\\-.]\\d{1,2}[/\\-.]\\d{2,4}")

    /** Strips account numbers / separators and returns a tidy name, or null if not name-like. */
    private fun cleanName(raw: String): String? {
        var s = raw.replace(Regex("\\d[\\d\\s\\-*xX]{3,}\\d"), " ") // account numbers, masked numbers
            .replace(Regex("[|•·]"), " ")
            .replace(Regex("\\(.*?\\)"), " ")
            .replace(Regex("\\s+-\\s+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim(' ', '-', ':', ',', '.')
        if (s.length < 2 || s.length > 48) return null
        val letters = s.count { it.isLetter() }
        val digits = s.count { it.isDigit() }
        if (letters < 2 || digits > s.length * 0.3) return null
        val low = s.lowercase()
        if (low in GENERIC_TITLES) return null
        if (Regex("(?i)\\brp\\b|idr").containsMatchIn(s)) return null
        if (s.uppercase() == s) s = titleCase(s)
        return s
    }

    private fun titleCase(s: String): String = s.lowercase().split(" ").joinToString(" ") { w ->
        if (w.length <= 3 && w in setOf("pt", "cv", "tbk", "bca", "bri", "bni", "btn", "atm", "qris", "ovo", "kfc"))
            w.uppercase() else w.replaceFirstChar { it.titlecase() }
    }

    // ---------------------------------------------------------------- date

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
    private val TIME_COLON = Regex("(?<!\\d)([01]?\\d|2[0-3]):([0-5]\\d)(?::([0-5]\\d))?(?!\\d)")
    private val TIME_DOT_TZ = Regex("(?i)(?<!\\d)([01]?\\d|2[0-3])\\.([0-5]\\d)(?:\\.([0-5]\\d))?\\s*(wib|wita|wit|am|pm)")

    private fun dateMatches(line: String): List<Pair<IntRange, LocalDate>> {
        val out = mutableListOf<Pair<IntRange, LocalDate>>()
        YMD.findAll(line).forEach { m ->
            val (y, mo, d) = m.destructured
            safeDate(y.toInt(), mo.toInt(), d.toInt())?.let { out += m.range to it }
        }
        DMY.findAll(line).forEach { m ->
            if (out.any { it.first.first <= m.range.last && m.range.first <= it.first.last }) return@forEach
            val (d, mo, y) = m.destructured
            var day = d.toInt()
            var month = mo.toInt()
            if (month > 12 && day <= 12) { val t = day; day = month; month = t }
            safeDate(fixYear(y), month, day)?.let { out += m.range to it }
        }
        D_MON_Y.findAll(line).forEach { m ->
            val (d, mon, y) = m.destructured
            val month = MONTHS[mon.lowercase()] ?: return@forEach
            safeDate(fixYear(y), month, d.toInt())?.let { out += m.range to it }
        }
        MON_D_Y.findAll(line).forEach { m ->
            val (mon, d, y) = m.destructured
            val month = MONTHS[mon.lowercase()] ?: return@forEach
            safeDate(y.toInt(), month, d.toInt())?.let { out += m.range to it }
        }
        return out
    }

    private fun dateSpans(line: String): List<IntRange> = dateMatches(line).map { it.first }

    private fun timeSpans(line: String): List<IntRange> =
        TIME_COLON.findAll(line).map { it.range }.toList() + TIME_DOT_TZ.findAll(line).map { it.range }.toList()

    private fun fixYear(y: String): Int = if (y.length == 2) 2000 + y.toInt() else y.toInt()

    private fun safeDate(y: Int, m: Int, d: Int): LocalDate? {
        if (y !in 2000..2100 || m !in 1..12 || d !in 1..31) return null
        return runCatching { LocalDate.of(y, m, d) }.getOrNull()
    }

    private fun findTime(line: String): LocalTime? {
        val m = TIME_COLON.find(line) ?: TIME_DOT_TZ.find(line) ?: return null
        var h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        val sec = m.groupValues[3].toIntOrNull() ?: 0
        val ampm = if (m.groups.size > 4) m.groups[4]?.value?.lowercase() else null
        if (ampm == "pm" && h < 12) h += 12
        if (ampm == "am" && h == 12) h = 0
        return runCatching { LocalTime.of(h, min, sec) }.getOrNull()
    }

    private fun findDate(lines: List<String>, zone: ZoneId): Long? {
        for (i in lines.indices) {
            val date = dateMatches(lines[i]).firstOrNull()?.second ?: continue
            val time = findTime(lines[i]) ?: lines.getOrNull(i + 1)?.let { findTime(it) } ?: LocalTime.NOON
            return LocalDateTime.of(date, time).atZone(zone).toInstant().toEpochMilli()
        }
        return null
    }

    // ---------------------------------------------------------------- keyword sets

    private fun kw(words: List<String>) =
        Regex("(?<![\\p{L}\\d])(" + words.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) } + ")(?![\\p{L}])")

    private val TOTAL_RE = kw(
        listOf(
            "grand total", "total bayar", "total pembayaran", "total transfer", "total tagihan", "total",
            "jumlah", "nominal", "amount", "sebesar", "nilai transaksi", "tagihan", "you paid", "paid",
            "total amount", "jumlah transfer", "jumlah bayar",
        )
    )
    private val NEG_RE = kw(
        listOf(
            "subtotal", "sub total", "sub-total", "diskon", "discount", "potongan", "hemat", "pajak", "tax",
            "ppn", "service", "kembali", "kembalian", "change", "tunai", "cash", "saldo", "balance", "biaya",
            "fee", "admin", "poin", "point", "points", "cashback", "qty", "jumlah item", "total item", "items",
            "item", "dpp", "limit", "sisa", "saldo akhir", "available",
        )
    )
    private val ID_RE = kw(
        listOf(
            "rek", "rekening", "no", "nomor", "ref", "referensi", "reference", "id transaksi", "transaction id",
            "akun", "account", "va", "virtual account", "telp", "phone", "hp", "npwp", "kode", "code", "trx",
            "nik", "kartu", "card", "id", "nomor referensi", "no ref",
        )
    )
    private val TRANSFER_RE = kw(
        listOf(
            "transfer", "trf", "berhasil", "sukses", "successful", "penerima", "rekening tujuan", "bank tujuan",
            "beneficiary", "recipient", "bi-fast", "bifast", "bi fast", "rtol", "m-transfer", "livin", "brimo",
            "bni mobile", "mybca", "qris", "virtual account", "referensi", "dari rekening", "sumber dana",
            "rekening sumber", "e-wallet", "top up", "topup", "transfer ke", "kirim uang",
        )
    )
    private val RECEIPT_RE = kw(
        listOf(
            "subtotal", "sub total", "qty", "kasir", "cashier", "struk", "receipt", "terima kasih", "thank you",
            "ppn", "item", "harga", "diskon", "kembali", "kembalian", "tunai", "npwp", "invoice", "total item", "member",
        )
    )
    private val INCOME_RE = kw(
        listOf(
            "dana masuk", "uang masuk", "transfer masuk", "you received", "received from", "diterima dari",
            "incoming transfer", "menerima", "terima uang",
        )
    )
}

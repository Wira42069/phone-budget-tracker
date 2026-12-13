package com.phonebudget.tracker.domain

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs

/** One OCR text line with its pixel bounding box. */
data class OcrLine(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val height get() = bottom - top
    val centerY get() = (top + bottom) / 2
}

data class OcrPage(val width: Int, val height: Int, val lines: List<OcrLine>) {
    val fullText: String get() = StatementParser.buildRows(lines).joinToString("\n") { it.text }
}

/** Normalized (0..1) rectangle on the source image, used to highlight where a transaction came from. */
data class NBox(val l: Float, val t: Float, val r: Float, val b: Float) {
    fun encode() = "%.4f,%.4f,%.4f,%.4f".format(java.util.Locale.US, l, t, r, b)
    fun union(o: NBox) = NBox(minOf(l, o.l), minOf(t, o.t), maxOf(r, o.r), maxOf(b, o.b))

    companion object {
        fun decode(s: String?): NBox? {
            val p = s?.split(',')?.mapNotNull { it.toFloatOrNull() } ?: return null
            return if (p.size == 4) NBox(p[0], p[1], p[2], p[3]) else null
        }
    }
}

object TxTypes {
    const val EXPENSE = "EXPENSE"
    const val FEE = "FEE"
    const val INCOME = "INCOME"
    const val OWN_TRANSFER = "OWN_TRANSFER"
    val all = listOf(EXPENSE, FEE, INCOME, OWN_TRANSFER)

    fun label(type: String) = when (type) {
        FEE -> "Fee"
        INCOME -> "Income"
        OWN_TRANSFER -> "Own transfer"
        else -> "Expense"
    }

    /** Counted as spending (fees optional via settings). */
    fun isSpending(type: String, includeFees: Boolean) = type == EXPENSE || (includeFees && type == FEE)
}

enum class ParseMode { MULTI_LIST, SINGLE_RECEIPT }

data class ParsedTx(
    val amountCents: Long?,
    val currency: String?,
    val type: String,
    val merchant: String,
    val description: String,
    val details: String,
    val dateMillis: Long?,
    val box: NBox?,
    /** Index (in the same result list) of the payment this fee belongs to. */
    val parentIndex: Int?,
    /** Outgoing transfer to a person: these need a "what was this for?" note. */
    val isPersonTransfer: Boolean,
    val confidence: Float,
)

data class ParseOutcome(val mode: ParseMode, val txs: List<ParsedTx>, val autoMode: ParseMode)

/**
 * Layout-aware parser. Rebuilds visual rows from OCR boxes, decides whether the screenshot is a
 * list of many transactions (bank / e-wallet history) or a single receipt / transfer proof, and
 * extracts every transaction with its date, sign, counterparty, details, fee links and box.
 */
object StatementParser {

    data class VisualRow(val segments: List<OcrLine>) {
        val text: String = segments.sortedBy { it.left }.joinToString("  ") { normalizeMoneyText(it.text).trim() }
        val left = segments.minOf { it.left }
        val top = segments.minOf { it.top }
        val right = segments.maxOf { it.right }
        val bottom = segments.maxOf { it.bottom }
        val height get() = bottom - top
    }

    fun buildRows(lines: List<OcrLine>): List<VisualRow> {
        val rows = mutableListOf<MutableList<OcrLine>>()
        for (line in lines.filter { it.text.isNotBlank() }.sortedBy { it.centerY }) {
            val row = rows.lastOrNull()
            if (row != null) {
                val rowCenter = row.map { it.centerY }.average()
                val rowHeight = row.map { it.height }.average()
                val tolerance = minOf(rowHeight, line.height.toDouble()) * 0.55
                val overlapsVertically = line.top < row.maxOf { it.bottom } && line.bottom > row.minOf { it.top }
                val horizontallyClear = row.none { it.left < line.right && line.left < it.right }
                if (abs(line.centerY - rowCenter) <= tolerance || (overlapsVertically && horizontallyClear &&
                        abs(line.centerY - rowCenter) <= rowHeight * 0.75)
                ) {
                    row += line
                    continue
                }
            }
            rows += mutableListOf(line)
        }
        return rows.map { VisualRow(it) }
    }

    fun parse(
        page: OcrPage,
        forceMode: ParseMode? = null,
        zone: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = LocalDate.now(zone),
    ): ParseOutcome {
        val rows = buildRows(page.lines)
        val auto = detectMode(rows, today)
        val mode = forceMode ?: auto
        val txs = if (mode == ParseMode.MULTI_LIST) parseList(rows, page, zone, today) else emptyList()
        return if (mode == ParseMode.MULTI_LIST && txs.isNotEmpty()) {
            ParseOutcome(ParseMode.MULTI_LIST, txs, auto)
        } else {
            ParseOutcome(ParseMode.SINGLE_RECEIPT, listOf(parseSingle(rows, page, zone)), auto)
        }
    }

    // ------------------------------------------------------------------ money in a row

    private data class Money(val cents: Long, val sign: Int, val currency: String?, val range: IntRange)

    private const val SIGN = "[+\\-]"
    private const val NUM = "\\d{1,3}(?:[.,]\\d{3})+(?:[.,]\\d{1,2})?|\\d+(?:[.,]\\d{1,2})?"
    private val CUR = "(rp\\.?|idr|usd|us\\$|s\\$|sgd|rm|myr|thb|฿|eur|€|gbp|£|\\$)"
    private val WITH_CURRENCY = Regex("(?i)(?<![\\p{L}\\d])(?:($SIGN)\\s*)?$CUR\\s*($SIGN)?\\s*($NUM)(?!\\d)")
    private val SIGNED_BARE = Regex("(?<![\\p{L}\\d.,])($SIGN)\\s?(\\d{1,3}(?:[.,]\\d{3})+(?:[.,]\\d{1,2})?)(?!\\d)")
    private val MARKER_AFTER = Regex("(?i)(?<![\\d.,])(\\d{1,3}(?:[.,]\\d{3})+(?:[.,]\\d{1,2})?)\\s*(db|cr|dr|d|k)(?![\\p{L}])")
    private val CURRENCY_AFTER = Regex("(?i)(?<![\\d.,])(\\d{1,3}(?:[.,]\\d{3})+(?:[.,]\\d{1,2})?)\\s*(idr|rp)(?![\\p{L}])")

    private fun findMoney(text: String): Money? {
        WITH_CURRENCY.find(text)?.let { m ->
            val sign = signOf(m.groupValues[1].ifEmpty { m.groupValues[3] })
            val cents = parseAmountToCents(m.groupValues[4]) ?: return@let
            if (cents > 0) return Money(cents, sign, ReceiptParser.currencyCode(m.groupValues[2]), m.range)
        }
        SIGNED_BARE.find(text)?.let { m ->
            val cents = parseAmountToCents(m.groupValues[2]) ?: return@let
            if (cents > 0) return Money(cents, signOf(m.groupValues[1]), null, m.range)
        }
        MARKER_AFTER.find(text)?.let { m ->
            val cents = parseAmountToCents(m.groupValues[1]) ?: return@let
            val marker = m.groupValues[2].lowercase()
            val sign = if (marker == "cr" || marker == "k") 1 else -1
            if (cents > 0) return Money(cents, sign, null, m.range)
        }
        CURRENCY_AFTER.find(text)?.let { m ->
            val cents = parseAmountToCents(m.groupValues[1]) ?: return@let
            if (cents > 0) return Money(cents, 0, "IDR", m.range)
        }
        return null
    }

    private fun signOf(s: String) = when (s) {
        "-" -> -1
        "+" -> 1
        else -> 0
    }

    private val BALANCE_RE = ReceiptParser.kw(listOf("saldo", "balance", "saldo akhir", "available balance", "limit", "total saldo"))
    private val SUMMARY_RE = ReceiptParser.kw(
        listOf("subtotal", "sub total", "grand total", "total", "kembali", "kembalian", "tunai", "ppn", "nominal", "jumlah", "total bayar"),
    )

    private fun isDateHeader(row: VisualRow, today: LocalDate): LocalDate? {
        val t = row.text.trim()
        if (t.length > 32 || findMoney(t) != null) return null
        val low = t.lowercase()
        if (low.startsWith("hari ini") || low.startsWith("today")) return today
        if (low.startsWith("kemarin") || low.startsWith("yesterday")) return today.minusDays(1)
        val d = Dates.findDateLenient(t, today) ?: return null
        // Mostly a date: few other letters (allow weekday names like "Senin," / "Mon,")
        val stripped = low.replace(Regex("[\\d/.,:\\-\\s]"), "")
        return if (stripped.length <= 16) d else null
    }

    private fun detectMode(rows: List<VisualRow>, today: LocalDate): ParseMode {
        var anchors = 0
        var signed = 0
        var headers = 0
        var summary = false
        for (r in rows) {
            val low = r.text.lowercase()
            if (isDateHeader(r, today) != null) { headers++; continue }
            if (SUMMARY_RE.containsMatchIn(low)) summary = true
            val m = findMoney(r.text) ?: continue
            if (BALANCE_RE.containsMatchIn(low)) continue
            anchors++
            if (m.sign != 0) signed++
        }
        return if (anchors >= 2 && !summary && (signed >= 2 || headers >= 1 || anchors >= 3)) ParseMode.MULTI_LIST
        else ParseMode.SINGLE_RECEIPT
    }

    // ------------------------------------------------------------------ list mode

    private class Builder(val anchor: VisualRow, val money: Money, val title: String, val date: LocalDate?) {
        val details = mutableListOf<VisualRow>()
        var time: LocalTime? = null
        val bottom get() = (details.lastOrNull() ?: anchor).bottom
    }

    private fun parseList(rows: List<VisualRow>, page: OcrPage, zone: ZoneId, today: LocalDate): List<ParsedTx> {
        val medianH = rows.map { it.height }.sorted().let { if (it.isEmpty()) 20f else it[it.size / 2] }
        val builders = mutableListOf<Builder>()
        var currentDate: LocalDate? = null
        var current: Builder? = null
        for (row in rows) {
            val header = isDateHeader(row, today)
            if (header != null) {
                currentDate = header
                current = null
                continue
            }
            val money = findMoney(row.text)
            if (money != null && !BALANCE_RE.containsMatchIn(row.text.lowercase())) {
                val title = row.text.removeRange(money.range)
                    .replace(Regex("(?<![\\d])\\d{1,2}(?![\\d])\\s*$"), "") // stray superscript cents "00"
                    .replace(Regex("\\s+"), " ").trim(' ', '-', '+', ':')
                val rowDate = Dates.dateMatches(row.text).firstOrNull()?.second
                val b = Builder(row, money, title, rowDate ?: currentDate)
                b.time = Dates.findTime(row.text)
                builders += b
                current = b
                continue
            }
            val cur = current ?: continue
            if (row.top - cur.bottom > medianH * 2.6f) {
                current = null
                continue
            }
            if (cur.time == null) cur.time = Dates.findTime(row.text)
            cur.details += row
        }

        val out = mutableListOf<ParsedTx>()
        builders.forEachIndexed { index, b ->
            val details = b.details.map { it.text.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }
            val allLow = (listOf(b.title) + details).joinToString("\n").lowercase()
            val titleLow = b.title.lowercase()

            val type = when {
                FEE_TITLE.containsMatchIn(titleLow) || details.firstOrNull()?.lowercase()?.let { FEE_TITLE.containsMatchIn(it) } == true -> TxTypes.FEE
                b.money.sign > 0 -> TxTypes.INCOME
                b.money.sign == 0 && INCOME_WORDS.containsMatchIn(allLow) -> TxTypes.INCOME
                OWN_WORDS.containsMatchIn(allLow) && !PAYMENT_WORDS.containsMatchIn(allLow) -> TxTypes.OWN_TRANSFER
                else -> TxTypes.EXPENSE
            }
            val isPersonTransfer = type == TxTypes.EXPENSE && ReceiptParser.TRANSFER_RE.containsMatchIn(allLow) &&
                !PAYMENT_WORDS.containsMatchIn(allLow)

            val counterparty = when (type) {
                TxTypes.FEE -> ""
                TxTypes.OWN_TRANSFER -> b.title.ifBlank { details.firstOrNull().orEmpty() }
                else -> counterpartyFrom(details) ?: ReceiptParser.cleanName(b.title).orEmpty()
            }
            val description = when (type) {
                TxTypes.FEE, TxTypes.OWN_TRANSFER -> details.firstOrNull().orEmpty()
                else -> ""
            }
            val date = b.date
            val millis = date?.let { LocalDateTime.of(it, b.time ?: LocalTime.NOON).atZone(zone).toInstant().toEpochMilli() }
            val box = (listOf(b.anchor) + b.details).map { r ->
                NBox(r.left / page.width, r.top / page.height, r.right / page.width, r.bottom / page.height)
            }.reduce { a, c -> a.union(c) }.let { NBox(0f, maxOf(0f, it.t - 0.006f), 1f, minOf(1f, it.b + 0.006f)) }

            // A fee belongs to the nearest earlier non-fee transaction on the same date.
            val parent = if (type == TxTypes.FEE) {
                (index - 1 downTo 0).firstOrNull { j ->
                    builders[j].date == b.date && out.getOrNull(j)?.type != TxTypes.FEE
                }
            } else null

            out += ParsedTx(
                amountCents = b.money.cents,
                currency = b.money.currency,
                type = type,
                merchant = counterparty,
                description = description,
                details = details.joinToString("\n"),
                dateMillis = millis,
                box = box,
                parentIndex = parent,
                isPersonTransfer = isPersonTransfer,
                confidence = if (b.money.currency != null || b.money.sign != 0) 0.85f else 0.6f,
            )
        }
        return out
    }

    private val FEE_TITLE = Regex("(?i)^(fee|biaya|admin|charge)\\b|\\b(biaya (admin|transfer|transaksi|layanan)|admin fee|transfer fee|service fee)\\b")
    private val INCOME_WORDS = ReceiptParser.kw(
        listOf("masuk", "diterima", "incoming", "received", "refund", "cashback", "gaji", "salary", "bunga", "interest", "transfer masuk", "dana masuk"),
    )
    private val OWN_WORDS = ReceiptParser.kw(
        listOf(
            "e-money", "emoney", "top-up e-money", "top up e-money", "isi saldo", "top up gopay", "topup gopay", "top up ovo",
            "top up dana", "top up shopeepay", "flazz", "brizzi", "tapcash", "e-toll", "rekening sendiri", "own account",
            "pocket", "kantong", "tarik tunai", "atm withdrawal", "cash withdrawal",
        ),
    )
    private val PAYMENT_WORDS = ReceiptParser.kw(listOf("pembayaran", "payment", "pembelian", "purchase", "qr", "qris", "bayar"))
    private val TO_LINE = Regex("(?i)^(ke|to|kepada|tujuan|penerima|dari|from)\\s*:?\\s+(.+)$")
    private val PAY_LINE = Regex("(?i)^(pembayaran|payment to|payment|pembelian|purchase|bayar)\\s+(?:ke\\s+)?(.+)$")
    private val GENERIC_VALUES = setOf("qr", "qris", "bi fast", "bifast", "online", "transfer", "tagihan", "bank")

    private fun counterpartyFrom(details: List<String>): String? {
        for ((i, line) in details.withIndex()) {
            val m = TO_LINE.find(line) ?: continue
            val name = ReceiptParser.cleanName(m.groupValues[2])
            if (name != null && name.lowercase() !in ReceiptParser.BANK_NAMES && name.lowercase() !in GENERIC_VALUES) return name
            // "Ke BCA" then the account holder on the next line
            details.getOrNull(i + 1)?.let { ReceiptParser.cleanName(it) }?.let { return it }
            if (name != null) return name
        }
        for (line in details) {
            val m = PAY_LINE.find(line) ?: continue
            val name = ReceiptParser.cleanName(m.groupValues[2]) ?: continue
            if (name.lowercase() !in GENERIC_VALUES) return name
        }
        return null
    }

    // ------------------------------------------------------------------ single receipt mode

    private fun parseSingle(rows: List<VisualRow>, page: OcrPage, zone: ZoneId): ParsedTx {
        val text = rows.joinToString("\n") { it.text }
        val r = ReceiptParser.parse(text, zone)
        val low = text.lowercase()
        val type = when {
            r.isIncome -> TxTypes.INCOME
            OWN_WORDS.containsMatchIn(low) && !PAYMENT_WORDS.containsMatchIn(low) -> TxTypes.OWN_TRANSFER
            else -> TxTypes.EXPENSE
        }
        return ParsedTx(
            amountCents = r.amountCents,
            currency = r.currency,
            type = type,
            merchant = r.counterparty.orEmpty(),
            description = r.note.orEmpty(),
            details = "",
            dateMillis = r.dateMillis,
            box = null,
            parentIndex = null,
            isPersonTransfer = r.kind == ReceiptKind.TRANSFER && type == TxTypes.EXPENSE,
            confidence = r.confidence,
        )
    }
}

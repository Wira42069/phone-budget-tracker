package com.phonebudget.tracker.domain

import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Default categories seeded on first launch. Keywords are editable per category in the app. */
data class CategorySeed(val name: String, val emoji: String, val color: Long, val keywords: List<String>)

object Categorizer {
    const val BANK_FEES = "Bank Fees"
    private val NON_WORD = Regex("[^\\p{L}\\d ]")

    val seeds = listOf(
        CategorySeed(
            "Food & Dining", "🍔", 0xFFEF6C57,
            listOf(
                "resto", "restaurant", "restoran", "cafe", "kafe", "kopi", "coffee", "starbucks", "mcdonald", "mcd",
                "kfc", "warung", "warteg", "bakso", "makan", "food", "gofood", "grabfood", "shopeefood", "padang",
                "mie", "nasi", "pizza", "burger", "chatime", "janji jiwa", "kenangan", "fore", "solaria", "hokben",
                "richeese", "sate", "ayam", "bakery", "roti", "boba", "dimsum", "sushi", "ramen",
            ),
        ),
        CategorySeed(
            "Groceries", "🛒", 0xFF43A047,
            listOf(
                "indomaret", "alfamart", "alfamidi", "superindo", "hypermart", "transmart", "lotte mart", "lottemart",
                "giant", "hero", "ranch market", "farmers market", "grocery", "supermarket", "sayur", "pasar",
                "family mart", "familymart", "lawson", "circle k", "aeon",
            ),
        ),
        CategorySeed(
            "Transport", "🚗", 0xFF1E88E5,
            listOf(
                "grab", "gojek", "gocar", "goride", "grabcar", "grabbike", "bluebird", "taxi", "taksi", "parkir",
                "parking", "tol", "toll", "e-toll", "pertamina", "shell", "bensin", "bbm", "spbu", "fuel", "krl",
                "mrt", "lrt", "transjakarta", "kai", "commuter", "maxim", "indrive", "garuda", "lion air", "citilink",
                "airasia", "traveloka", "tiket.com",
            ),
        ),
        CategorySeed(
            "Shopping", "🛍️", 0xFF8E24AA,
            listOf(
                "tokopedia", "shopee", "lazada", "blibli", "zalora", "uniqlo", "h&m", "zara", "mall", "ikea",
                "ace hardware", "informa", "miniso", "erafone", "ibox", "tiktok shop",
            ),
        ),
        CategorySeed(
            "Bills & Utilities", "💡", 0xFFFFB300,
            listOf(
                "pln", "listrik", "token listrik", "pdam", "telkom", "indihome", "biznet", "first media", "myrepublic",
                "internet", "wifi", "pulsa", "paket data", "telkomsel", "xl", "axis", "indosat", "im3", "smartfren",
                "tri", "bpjs", "asuransi", "insurance", "cicilan", "kartu kredit",
            ),
        ),
        CategorySeed(
            "Health", "💊", 0xFFE91E63,
            listOf(
                "apotek", "apotik", "pharmacy", "kimia farma", "guardian", "watsons", "century", "klinik", "clinic",
                "dokter", "doctor", "hospital", "rumah sakit", "rs ", "halodoc", "lab", "prodia",
            ),
        ),
        CategorySeed(
            "Entertainment", "🎬", 0xFF5E35B1,
            listOf(
                "cinema", "xxi", "cgv", "cinepolis", "steam", "playstation", "game", "karaoke", "konser", "concert", "tiket",
            ),
        ),
        CategorySeed(
            "Subscriptions", "🔁", 0xFF26A69A,
            listOf("netflix", "spotify", "youtube premium", "youtube", "disney", "vidio", "icloud", "google one", "apple.com", "chatgpt", "openai", "prime video", "langganan"),
        ),
        CategorySeed(BANK_FEES, "🏦", 0xFF90A4AE, listOf("biaya admin", "admin fee", "biaya transfer", "biaya transaksi", "transfer fee")),
        CategorySeed("Housing", "🏠", 0xFF6D4C41, listOf("kos", "kost", "sewa", "rent", "apartemen", "apartment", "ipl")),
        CategorySeed("Family & Friends", "👨‍👩‍👧", 0xFF00897B, emptyList()),
        CategorySeed("Personal Care", "💇", 0xFFF06292, listOf("salon", "barber", "barbershop", "spa", "laundry", "gym", "fitness")),
        CategorySeed("Education", "📚", 0xFF3949AB, listOf("sekolah", "school", "kursus", "course", "udemy", "buku", "gramedia", "spp")),
        CategorySeed("Other", "📦", 0xFF78909C, emptyList()),
        CategorySeed("Income", "💰", 0xFF2E7D32, listOf("gaji", "salary", "payroll")),
    )

    fun normalizeKey(s: String): String = s.lowercase(Locale.ROOT).trim().replace(Regex("\\s+"), " ")

    /** Picks the category whose keywords appear most in the merchant (weighted) and the full OCR text. */
    fun suggest(merchant: String?, fullText: String, categories: List<Pair<Long, List<String>>>): Long? {
        val m = merchant?.lowercase(Locale.ROOT).orEmpty()
        val text = fullText.lowercase(Locale.ROOT)
        var bestId: Long? = null
        var bestScore = 0
        for ((id, keywords) in categories) {
            var score = 0
            for (k in keywords) {
                val kw = k.trim().lowercase(Locale.ROOT)
                if (kw.length < 2) continue
                val re = Regex("(?<![\\p{L}\\d])" + Regex.escape(kw) + "(?![\\p{L}])")
                if (m.isNotEmpty() && re.containsMatchIn(m)) score += 3
                else if (re.containsMatchIn(text)) score += 1
            }
            if (score > bestScore) {
                bestScore = score
                bestId = id
            }
        }
        return bestId
    }

    /** 0..1 similarity of two merchant names (normalized Levenshtein), used for duplicate detection. */
    fun similarity(a: String, b: String): Float {
        val x = normalizeKey(a).replace(NON_WORD, "")
        val y = normalizeKey(b).replace(NON_WORD, "")
        if (x.isEmpty() && y.isEmpty()) return 1f
        if (x.isEmpty() || y.isEmpty()) return 0f
        if (x == y || x.contains(y) || y.contains(x)) return 1f
        val dp = IntArray(y.length + 1) { it }
        for (i in 1..x.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..y.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (x[i - 1] == y[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return 1f - dp[y.length].toFloat() / maxOf(x.length, y.length)
    }

    fun normalizeTag(raw: String): String =
        raw.trim().trimStart('#').lowercase(Locale.ROOT).replace(Regex("\\s+"), "-").replace(",", "")

    fun splitTags(tags: String): List<String> = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    fun joinTags(tags: Collection<String>): String = tags.map(::normalizeTag).filter { it.isNotEmpty() }.distinct().joinToString(",")
}

/** A monthly budget cycle that starts on a configurable day (e.g. payday on the 25th). */
data class BudgetPeriod(val start: LocalDate, val endExclusive: LocalDate) {
    fun startMillis(zone: ZoneId = ZoneId.systemDefault()) = start.atStartOfDay(zone).toInstant().toEpochMilli()
    fun endMillis(zone: ZoneId = ZoneId.systemDefault()) = endExclusive.atStartOfDay(zone).toInstant().toEpochMilli()
    val days: Int get() = (endExclusive.toEpochDay() - start.toEpochDay()).toInt()

    val label: String
        get() = if (start.dayOfMonth == 1) {
            start.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()))
        } else {
            val f = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
            "${start.format(f)} – ${endExclusive.minusDays(1).format(f)}"
        }

    companion object {
        fun forOffset(startDay: Int, offset: Int, today: LocalDate = LocalDate.now()): BudgetPeriod {
            val d = startDay.coerceIn(1, 28)
            val base = if (today.dayOfMonth >= d) today.withDayOfMonth(d) else today.minusMonths(1).withDayOfMonth(d)
            val start = base.plusMonths(offset.toLong())
            return BudgetPeriod(start, start.plusMonths(1))
        }
    }
}

package com.phonebudget.tracker.backup

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.phonebudget.tracker.data.AppDatabase
import com.phonebudget.tracker.data.CategoryEntity
import com.phonebudget.tracker.data.RuleEntity
import com.phonebudget.tracker.data.TransactionEntity
import com.phonebudget.tracker.data.receiptsDir
import com.phonebudget.tracker.domain.Money
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Everything is on-device, so backups are a single ZIP (data.json + receipt images) the user saves anywhere. */
class BackupManager(private val context: Context, private val db: AppDatabase) {

    suspend fun exportCsv(uri: Uri): Int = withContext(Dispatchers.IO) {
        val txs = db.transactions().all()
        val cats = db.categories().all().associateBy { it.id }
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { w ->
            w.write("date,type,amount,currency,merchant,description,category,tags,source\n")
            for (t in txs) {
                val amount = Money.toEditable(t.amountCents, t.currency)
                val row = listOf(
                    fmt.format(Instant.ofEpochMilli(t.timestamp)), t.type, amount, t.currency, t.merchant,
                    t.description, cats[t.categoryId]?.name.orEmpty(), t.tags.replace(",", " "), t.source,
                ).joinToString(",") { csv(it) }
                w.write(row)
                w.write("\n")
            }
        } ?: error("Could not write file")
        txs.size
    }

    private fun csv(v: String): String =
        if (v.any { it == ',' || it == '"' || it == '\n' }) "\"" + v.replace("\"", "\"\"") + "\"" else v

    suspend fun exportZip(uri: Uri): Int = withContext(Dispatchers.IO) {
        val txs = db.transactions().all()
        val json = JSONObject().apply {
            put("version", 1)
            put("exportedAt", System.currentTimeMillis())
            put("categories", JSONArray(db.categories().all().map { it.toJson() }))
            put("rules", JSONArray(db.rules().all().map { it.toJson() }))
            put("transactions", JSONArray(txs.map { it.toJson() }))
        }
        context.contentResolver.openOutputStream(uri)?.use { out ->
            ZipOutputStream(out.buffered()).use { zip ->
                zip.putNextEntry(ZipEntry("data.json"))
                zip.write(json.toString().toByteArray())
                zip.closeEntry()
                val dir = receiptsDir(context)
                for (t in txs) {
                    val f = t.imagePath?.let { File(dir, it) } ?: continue
                    if (!f.exists()) continue
                    zip.putNextEntry(ZipEntry("receipts/${f.name}"))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        } ?: error("Could not write file")
        txs.size
    }

    /** Replaces all data with the backup's contents. Returns number of transactions restored. */
    suspend fun importZip(uri: Uri): Int = withContext(Dispatchers.IO) {
        var json: JSONObject? = null
        val dir = receiptsDir(context)
        context.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input.buffered()).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val name = entry.name
                    if (name == "data.json") {
                        json = JSONObject(zip.readBytes().decodeToString())
                    } else if (name.startsWith("receipts/") && !entry.isDirectory) {
                        val fileName = File(name).name
                        // guard against path traversal
                        if (fileName.isNotBlank() && !fileName.contains("..")) {
                            File(dir, fileName).outputStream().use { zip.copyTo(it) }
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        } ?: error("Could not open file")
        val data = json ?: error("Not a Budget Tracker backup (data.json missing)")
        val cats = data.getJSONArray("categories").objects().map { it.toCategory() }
        val rules = data.optJSONArray("rules")?.objects()?.map { it.toRule() }.orEmpty()
        val txs = data.getJSONArray("transactions").objects().map { it.toTx() }
        db.withTransaction {
            db.transactions().deleteAll()
            db.rules().deleteAll()
            db.categories().deleteAll()
            db.categories().insertAll(cats)
            db.rules().insertAll(rules)
            db.transactions().insertAll(txs)
        }
        txs.size
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

    private fun CategoryEntity.toJson() = JSONObject().apply {
        put("id", id); put("name", name); put("emoji", emoji); put("color", color)
        put("budgetCents", budgetCents); put("keywords", keywords); put("sortOrder", sortOrder)
    }

    private fun JSONObject.toCategory() = CategoryEntity(
        id = getLong("id"), name = getString("name"), emoji = optString("emoji", "📦"), color = optLong("color", 0xFF78909C),
        budgetCents = optLong("budgetCents", 0), keywords = optString("keywords", ""), sortOrder = optInt("sortOrder", 0),
    )

    private fun RuleEntity.toJson() = JSONObject().apply {
        put("id", id); put("pattern", pattern); put("categoryId", categoryId); put("tags", tags); put("updatedAt", updatedAt)
    }

    private fun JSONObject.toRule() = RuleEntity(
        id = getLong("id"), pattern = getString("pattern"), categoryId = getLong("categoryId"),
        tags = optString("tags", ""), updatedAt = optLong("updatedAt", 0),
    )

    private fun TransactionEntity.toJson() = JSONObject().apply {
        put("id", id); put("amountCents", amountCents); put("currency", currency); put("type", type); put("kind", kind)
        put("merchant", merchant); put("description", description); put("categoryId", categoryId ?: JSONObject.NULL)
        put("tags", tags); put("timestamp", timestamp); put("imagePath", imagePath ?: JSONObject.NULL)
        put("imageHash", imageHash ?: JSONObject.NULL); put("ocrText", ocrText); put("source", source)
        put("needsReview", needsReview); put("confidence", confidence.toDouble()); put("createdAt", createdAt); put("updatedAt", updatedAt)
    }

    private fun JSONObject.optStringOrNull(key: String): String? = if (isNull(key) || !has(key)) null else getString(key)

    private fun JSONObject.toTx() = TransactionEntity(
        id = getLong("id"), amountCents = getLong("amountCents"), currency = getString("currency"),
        type = optString("type", "EXPENSE"), kind = optString("kind", "OTHER"), merchant = optString("merchant", ""),
        description = optString("description", ""),
        categoryId = if (isNull("categoryId") || !has("categoryId")) null else getLong("categoryId"),
        tags = optString("tags", ""), timestamp = getLong("timestamp"), imagePath = optStringOrNull("imagePath"),
        imageHash = optStringOrNull("imageHash"), ocrText = optString("ocrText", ""), source = optString("source", "MANUAL"),
        needsReview = optBoolean("needsReview", false), confidence = optDouble("confidence", 0.0).toFloat(),
        createdAt = optLong("createdAt", 0), updatedAt = optLong("updatedAt", 0),
    )
}

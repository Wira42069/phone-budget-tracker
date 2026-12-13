package com.phonebudget.tracker.backup

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.phonebudget.tracker.data.AppDatabase
import com.phonebudget.tracker.data.CategoryEntity
import com.phonebudget.tracker.data.RuleEntity
import com.phonebudget.tracker.data.SourceImageEntity
import com.phonebudget.tracker.data.TransactionEntity
import com.phonebudget.tracker.domain.Money
import com.phonebudget.tracker.domain.TxTypes
import com.phonebudget.tracker.security.BackupCrypto
import com.phonebudget.tracker.security.EncryptedImageStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Backups are a ZIP (data.json + photos) encrypted with a passphrase the user picks
 * (PBKDF2 210k iterations -> AES-256-GCM). Without the passphrase the file is useless.
 */
class BackupManager(
    private val context: Context,
    private val dbProvider: () -> AppDatabase,
    private val images: EncryptedImageStore,
) {
    private val db get() = dbProvider()

    /** Plain CSV for spreadsheets. The UI warns that this file is NOT encrypted. */
    suspend fun exportCsv(uri: Uri): Int = withContext(Dispatchers.IO) {
        val txs = db.transactions().all()
        val cats = db.categories().all().associateBy { it.id }
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { w ->
            w.write("date,type,amount,currency,merchant,description,category,tags,details\n")
            for (t in txs) {
                val row = listOf(
                    fmt.format(Instant.ofEpochMilli(t.timestamp)), TxTypes.label(t.type), Money.toEditable(t.amountCents, t.currency),
                    t.currency, t.merchant, t.description, cats[t.categoryId]?.name.orEmpty(), t.tags.replace(",", " "),
                    t.details.replace("\n", " | "),
                ).joinToString(",") { csv(it) }
                w.write(row)
                w.write("\n")
            }
        } ?: error("Could not write file")
        txs.size
    }

    private fun csv(v: String): String {
        // Neutralize spreadsheet formula injection from OCR'd text.
        val safe = if (v.isNotEmpty() && v[0] in "=+-@" && v.toDoubleOrNull() == null) "'$v" else v
        return if (safe.any { it == ',' || it == '"' || it == '\n' }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }

    suspend fun exportEncrypted(uri: Uri, passphrase: CharArray): Int = withContext(Dispatchers.IO) {
        val txs = db.transactions().all()
        val imgs = db.images().all()
        val json = JSONObject().apply {
            put("version", 2)
            put("exportedAt", System.currentTimeMillis())
            put("categories", JSONArray(db.categories().all().map { it.toJson() }))
            put("rules", JSONArray(db.rules().all().map { it.toJson() }))
            put("images", JSONArray(imgs.map { it.toJson() }))
            put("transactions", JSONArray(txs.map { it.toJson() }))
        }
        val zipBytes = ByteArrayOutputStream().use { bos ->
            ZipOutputStream(bos).use { zip ->
                zip.putNextEntry(ZipEntry("data.json"))
                zip.write(json.toString().toByteArray())
                zip.closeEntry()
                for (img in imgs) {
                    if (!images.exists(img.fileName)) continue
                    zip.putNextEntry(ZipEntry("images/${img.id}"))
                    zip.write(images.read(img.fileName))
                    zip.closeEntry()
                }
            }
            bos.toByteArray()
        }
        val sealed = BackupCrypto.encrypt(zipBytes, passphrase)
        context.contentResolver.openOutputStream(uri)?.use { it.write(sealed) } ?: error("Could not write file")
        txs.size
    }

    /** Replaces all data with the backup's contents. Wrong passphrase -> exception, nothing changes. */
    suspend fun importEncrypted(uri: Uri, passphrase: CharArray): Int = withContext(Dispatchers.IO) {
        val sealed = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Could not open file")
        val zipBytes = try {
            BackupCrypto.decrypt(sealed, passphrase)
        } catch (e: javax.crypto.AEADBadTagException) {
            error("Wrong passphrase, or the file is damaged")
        }
        var json: JSONObject? = null
        val photoBytes = mutableMapOf<Long, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val name = entry.name
                if (name == "data.json") json = JSONObject(zip.readBytes().decodeToString())
                else if (name.startsWith("images/")) name.removePrefix("images/").toLongOrNull()?.let { photoBytes[it] = zip.readBytes() }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        val data = json ?: error("Not a Budget Tracker backup")
        val cats = data.getJSONArray("categories").objects().map { it.toCategory() }
        val rules = data.optJSONArray("rules")?.objects()?.map { it.toRule() }.orEmpty()
        val oldImages = db.images().all()
        val imgs = data.optJSONArray("images")?.objects()?.mapNotNull { o ->
            val img = o.toImage()
            val bytes = photoBytes[img.id] ?: return@mapNotNull null
            img.copy(fileName = images.save(bytes))
        }.orEmpty()
        val txs = data.getJSONArray("transactions").objects().map { it.toTx() }
            .map { t -> if (t.sourceImageId != null && imgs.none { it.id == t.sourceImageId }) t.copy(sourceImageId = null) else t }
        db.withTransaction {
            db.transactions().deleteAll()
            db.images().deleteAll()
            db.rules().deleteAll()
            db.categories().deleteAll()
            db.categories().insertAll(cats)
            db.rules().insertAll(rules)
            db.images().insertAll(imgs)
            db.transactions().insertAll(txs)
        }
        oldImages.forEach { images.delete(it.fileName) }
        txs.size
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
    private fun JSONObject.str(key: String): String? = if (!has(key) || isNull(key)) null else getString(key)
    private fun JSONObject.lng(key: String): Long? = if (!has(key) || isNull(key)) null else getLong(key)

    private fun CategoryEntity.toJson() = JSONObject().apply {
        put("id", id); put("name", name); put("emoji", emoji); put("color", color)
        put("budgetCents", budgetCents); put("keywords", keywords); put("sortOrder", sortOrder)
    }

    private fun JSONObject.toCategory() = CategoryEntity(
        id = getLong("id"), name = getString("name"), emoji = optString("emoji", "📦"), color = optLong("color", 0xFF78909C),
        budgetCents = optLong("budgetCents", 0), keywords = optString("keywords", ""), sortOrder = optInt("sortOrder", 0),
    )

    private fun RuleEntity.toJson() = JSONObject().apply {
        put("id", id); put("pattern", pattern); put("categoryId", categoryId ?: JSONObject.NULL); put("type", type ?: JSONObject.NULL)
        put("description", description); put("tags", tags); put("updatedAt", updatedAt)
    }

    private fun JSONObject.toRule() = RuleEntity(
        id = getLong("id"), pattern = getString("pattern"), categoryId = lng("categoryId"), type = str("type"),
        description = optString("description", ""), tags = optString("tags", ""), updatedAt = optLong("updatedAt", 0),
    )

    private fun SourceImageEntity.toJson() = JSONObject().apply {
        put("id", id); put("sha256", sha256); put("width", width); put("height", height)
        put("ocrText", ocrText); put("parseMode", parseMode); put("importedAt", importedAt)
    }

    private fun JSONObject.toImage() = SourceImageEntity(
        id = getLong("id"), fileName = "", sha256 = optString("sha256", ""), width = optInt("width", 0), height = optInt("height", 0),
        ocrText = optString("ocrText", ""), parseMode = optString("parseMode", "SINGLE_RECEIPT"), importedAt = optLong("importedAt", 0),
    )

    private fun TransactionEntity.toJson() = JSONObject().apply {
        put("id", id); put("sourceImageId", sourceImageId ?: JSONObject.NULL); put("parentId", parentId ?: JSONObject.NULL)
        put("amountCents", amountCents); put("currency", currency); put("type", type); put("merchant", merchant)
        put("description", description); put("details", details); put("categoryId", categoryId ?: JSONObject.NULL)
        put("tags", tags); put("timestamp", timestamp); put("box", box ?: JSONObject.NULL); put("source", source)
        put("needsReview", needsReview); put("confidence", confidence.toDouble()); put("createdAt", createdAt); put("updatedAt", updatedAt)
    }

    private fun JSONObject.toTx() = TransactionEntity(
        id = getLong("id"), sourceImageId = lng("sourceImageId"), parentId = lng("parentId"), amountCents = getLong("amountCents"),
        currency = getString("currency"), type = optString("type", TxTypes.EXPENSE), merchant = optString("merchant", ""),
        description = optString("description", ""), details = optString("details", ""), categoryId = lng("categoryId"),
        tags = optString("tags", ""), timestamp = getLong("timestamp"), box = str("box"), source = optString("source", "MANUAL"),
        needsReview = optBoolean("needsReview", false), confidence = optDouble("confidence", 0.0).toFloat(),
        createdAt = optLong("createdAt", 0), updatedAt = optLong("updatedAt", 0),
    )
}

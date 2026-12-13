package com.phonebudget.tracker.ingest

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.withTransaction
import com.phonebudget.tracker.data.AppDatabase
import com.phonebudget.tracker.data.CategoryEntity
import com.phonebudget.tracker.data.RuleEntity
import com.phonebudget.tracker.data.SourceImageEntity
import com.phonebudget.tracker.data.TransactionEntity
import com.phonebudget.tracker.domain.ParseMode
import com.phonebudget.tracker.security.EncryptedImageStore
import java.io.File

/**
 * v1 stored data in a plain SQLite file and plain JPEGs. On first launch of v2 this copies everything
 * into the encrypted vault and then wipes the plaintext copies.
 */
object LegacyMigrator {
    suspend fun migrateIfNeeded(context: Context, db: AppDatabase, images: EncryptedImageStore) {
        val oldDb = context.getDatabasePath("budget.db")
        val oldReceipts = File(context.filesDir, "receipts")
        if (!oldDb.exists()) {
            wipe(oldReceipts)
            return
        }
        try {
            SQLiteDatabase.openDatabase(oldDb.path, null, SQLiteDatabase.OPEN_READONLY).use { old ->
                val cats = mutableListOf<CategoryEntity>()
                old.rawQuery("SELECT id, name, emoji, color, budgetCents, keywords, sortOrder FROM categories", null).use { c ->
                    while (c.moveToNext()) {
                        cats += CategoryEntity(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4), c.getString(5), c.getInt(6))
                    }
                }
                val rules = mutableListOf<RuleEntity>()
                old.rawQuery("SELECT id, pattern, categoryId, tags, updatedAt FROM rules", null).use { c ->
                    while (c.moveToNext()) {
                        rules += RuleEntity(id = c.getLong(0), pattern = c.getString(1), categoryId = c.getLong(2), tags = c.getString(3), updatedAt = c.getLong(4))
                    }
                }
                data class OldTx(val tx: TransactionEntity, val imagePath: String?, val hash: String?, val ocr: String)
                val txs = mutableListOf<OldTx>()
                old.rawQuery(
                    "SELECT id, amountCents, currency, type, merchant, description, categoryId, tags, timestamp, imagePath, " +
                        "imageHash, ocrText, source, needsReview, confidence, createdAt, updatedAt FROM transactions",
                    null,
                ).use { c ->
                    while (c.moveToNext()) {
                        val tx = TransactionEntity(
                            id = c.getLong(0), amountCents = c.getLong(1), currency = c.getString(2), type = c.getString(3),
                            merchant = c.getString(4), description = c.getString(5),
                            categoryId = if (c.isNull(6)) null else c.getLong(6), tags = c.getString(7), timestamp = c.getLong(8),
                            source = c.getString(12), needsReview = c.getInt(13) != 0, confidence = c.getFloat(14),
                            createdAt = c.getLong(15), updatedAt = c.getLong(16),
                        )
                        txs += OldTx(tx, if (c.isNull(9)) null else c.getString(9), if (c.isNull(10)) null else c.getString(10), c.getString(11))
                    }
                }
                db.withTransaction {
                    db.categories().deleteAll()
                    db.categories().insertAll(cats)
                    db.rules().insertAll(rules)
                    for (o in txs) {
                        var imageId: Long? = null
                        val file = o.imagePath?.let { File(oldReceipts, File(it).name) }
                        if (file != null && file.exists()) {
                            val name = images.save(file.readBytes())
                            imageId = db.images().insert(
                                SourceImageEntity(
                                    fileName = name, sha256 = o.hash.orEmpty(), width = 0, height = 0,
                                    ocrText = o.ocr, parseMode = ParseMode.SINGLE_RECEIPT.name,
                                )
                            )
                        }
                        db.transactions().insert(o.tx.copy(sourceImageId = imageId))
                    }
                }
            }
            context.deleteDatabase("budget.db")
            wipe(oldReceipts)
        } catch (_: Exception) {
            // Leave the old data in place; the next launch retries.
        }
    }

    private fun wipe(dir: File) {
        if (!dir.exists()) return
        dir.listFiles()?.forEach { f ->
            runCatching { f.writeBytes(ByteArray(f.length().toInt().coerceAtMost(8 * 1024 * 1024))) }
            f.delete()
        }
        dir.delete()
    }
}

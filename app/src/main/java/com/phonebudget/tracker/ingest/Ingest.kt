package com.phonebudget.tracker.ingest

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.phonebudget.tracker.BudgetApp
import com.phonebudget.tracker.MainActivity
import com.phonebudget.tracker.R
import com.phonebudget.tracker.data.AppDatabase
import com.phonebudget.tracker.data.Prefs
import com.phonebudget.tracker.data.TransactionEntity
import com.phonebudget.tracker.data.TxSource
import com.phonebudget.tracker.data.TxType
import com.phonebudget.tracker.data.receiptsDir
import com.phonebudget.tracker.domain.Categorizer
import com.phonebudget.tracker.domain.ReceiptKind
import com.phonebudget.tracker.domain.ReceiptParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** On-device OCR with ML Kit (bundled Latin model, fully offline). */
class OcrEngine(private val context: Context) {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    suspend fun recognize(file: File): String {
        val image = InputImage.fromFilePath(context, Uri.fromFile(file))
        val result = recognizer.process(image).await()

        // Bank apps show "Label ........ Value" on one row, but ML Kit often returns the label and
        // value as separate blocks. Rebuild visual rows from bounding boxes so they stay together.
        data class L(val text: String, val box: Rect)
        val lines = result.textBlocks.flatMap { b -> b.lines.mapNotNull { l -> l.boundingBox?.let { L(l.text, it) } } }
            .sortedBy { it.box.top }
        val rows = mutableListOf<MutableList<L>>()
        for (line in lines) {
            val row = rows.lastOrNull()
            if (row != null) {
                val rowCenter = row.map { it.box.exactCenterY() }.average()
                val rowHeight = row.map { it.box.height() }.average()
                val tolerance = minOf(rowHeight, line.box.height().toDouble()) * 0.5
                if (kotlin.math.abs(line.box.exactCenterY() - rowCenter) <= tolerance) {
                    row += line
                    continue
                }
            }
            rows += mutableListOf(line)
        }
        return rows.joinToString("\n") { r -> r.sortedBy { it.box.left }.joinToString("  ") { it.text } }
    }
}

sealed class ImportResult {
    data class Imported(val id: Long, val needsReview: Boolean) : ImportResult()
    data class Duplicate(val id: Long) : ImportResult()
    data object NotReceipt : ImportResult()
    data class Failed(val message: String) : ImportResult()
}

/** Copies an image into app storage, OCRs it, parses it, auto-categorizes it and stores a transaction. */
class ImportManager(
    private val context: Context,
    private val db: AppDatabase,
    private val prefs: Prefs,
    private val ocr: OcrEngine,
) {
    suspend fun importUri(
        uri: Uri,
        source: String,
        requireFinancial: Boolean,
        fallbackTime: Long? = null,
    ): ImportResult = withContext(Dispatchers.IO) {
        try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@withContext ImportResult.Failed("Could not open image")
            val hash = sha256(bytes)
            db.transactions().findByHash(hash)?.let { return@withContext ImportResult.Duplicate(it.id) }

            val name = "$hash.jpg"
            val file = File(receiptsDir(context), name)
            file.writeBytes(bytes)

            val text = runCatching { ocr.recognize(file) }.getOrDefault("")
            val parsed = ReceiptParser.parse(text)
            if (requireFinancial && !parsed.looksFinancial) {
                file.delete()
                return@withContext ImportResult.NotReceipt
            }

            val settings = prefs.current()
            val categories = db.categories().all()
            val rules = db.rules().all()
            val merchant = parsed.counterparty.orEmpty()
            val key = Categorizer.normalizeKey(merchant)
            val rule = if (key.isEmpty()) null else
                rules.firstOrNull { it.pattern == key } ?: rules.firstOrNull { it.pattern.length >= 4 && key.contains(it.pattern) }
            val categoryId = rule?.categoryId?.takeIf { id -> categories.any { it.id == id } }
                ?: Categorizer.suggest(
                    merchant, text,
                    categories.map { c -> c.id to c.keywords.split(',').map { it.trim() }.filter { it.isNotEmpty() } },
                )

            val description = parsed.note.orEmpty()
            val needsReview = parsed.amountCents == null || categoryId == null ||
                (parsed.kind == ReceiptKind.TRANSFER && description.isBlank() && rule == null)

            val tx = TransactionEntity(
                amountCents = parsed.amountCents ?: 0,
                currency = parsed.currency ?: settings.currency,
                type = if (parsed.isIncome) TxType.INCOME else TxType.EXPENSE,
                kind = parsed.kind.name,
                merchant = merchant,
                description = description,
                categoryId = categoryId,
                tags = rule?.tags.orEmpty(),
                timestamp = parsed.dateMillis ?: fallbackTime ?: System.currentTimeMillis(),
                imagePath = name,
                imageHash = hash,
                ocrText = text,
                source = source,
                needsReview = needsReview,
                confidence = parsed.confidence,
            )
            val id = db.transactions().insert(tx)
            ImportResult.Imported(id, needsReview)
        } catch (e: Exception) {
            ImportResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

data class ScanResult(val imported: Int, val needsReview: Int, val skipped: Int, val error: String? = null)

/**
 * Watches the WhatsApp "Sent" images folder through the Storage Access Framework.
 * WhatsApp puts a .nomedia file there, so MediaStore can't see these images; SAF can.
 */
class FolderScanner(
    private val context: Context,
    private val prefs: Prefs,
    private val importer: ImportManager,
) {
    private val mutex = Mutex()

    suspend fun scan(): ScanResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            val settings = prefs.current()
            val tree = settings.folderUri?.let(Uri::parse) ?: return@withContext ScanResult(0, 0, 0, "No folder selected")
            try {
                val treeDocId = DocumentsContract.getTreeDocumentId(tree)
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeDocId)
                data class Doc(val id: String, val modified: Long)
                val docs = mutableListOf<Doc>()
                context.contentResolver.query(
                    children,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                    ),
                    null, null, null,
                )?.use { c ->
                    while (c.moveToNext()) {
                        val mime = c.getString(1).orEmpty()
                        val modified = c.getLong(2)
                        if (mime.startsWith("image/") && modified > settings.lastScanWatermark) {
                            docs += Doc(c.getString(0), modified)
                        }
                    }
                } ?: return@withContext ScanResult(0, 0, 0, "Folder not readable. Pick it again in Settings.")

                var imported = 0
                var review = 0
                var skipped = 0
                var watermark = settings.lastScanWatermark
                for (doc in docs.sortedBy { it.modified }.take(60)) {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, doc.id)
                    when (val r = importer.importUri(uri, TxSource.FOLDER, requireFinancial = true, fallbackTime = doc.modified)) {
                        is ImportResult.Imported -> { imported++; if (r.needsReview) review++ }
                        else -> skipped++
                    }
                    watermark = maxOf(watermark, doc.modified)
                    prefs.setWatermark(watermark)
                }
                ScanResult(imported, review, skipped)
            } catch (e: SecurityException) {
                ScanResult(0, 0, 0, "Permission to the folder was lost. Pick it again in Settings.")
            } catch (e: Exception) {
                ScanResult(0, 0, 0, e.message ?: "Scan failed")
            }
        }
    }

    companion object {
        /** Where WhatsApp keeps images you sent (Android 11+). Used as the picker's starting point. */
        fun whatsAppSentInitialUri(): Uri = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            "primary:Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent",
        )
    }
}

class ScanWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as BudgetApp).container
        val result = container.scanner.scan()
        if (result.imported > 0) Notifications.newImports(applicationContext, result.imported, result.needsReview)
        return Result.success()
    }
}

object ScanScheduler {
    private const val WORK = "whatsapp-folder-scan"

    fun apply(context: Context, enabled: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (enabled) {
            wm.enqueueUniquePeriodicWork(
                WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<ScanWorker>(15, TimeUnit.MINUTES).build(),
            )
        } else {
            wm.cancelUniqueWork(WORK)
        }
    }
}

object Notifications {
    private const val CHANNEL = "imports"
    const val EXTRA_OPEN = "open"
    const val OPEN_INBOX = "inbox"

    fun createChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "New receipts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Receipts imported from WhatsApp that need tagging"
            }
        )
    }

    fun newImports(context: Context, count: Int, needsReview: Int) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(EXTRA_OPEN, OPEN_INBOX)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(context, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val title = if (count == 1) "1 new receipt from WhatsApp" else "$count new receipts from WhatsApp"
        val text = if (needsReview > 0) "$needsReview need a category or description. Tap to tag." else "Auto-categorized. Tap to check."
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_receipt)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(42, n)
        } catch (_: SecurityException) {
        }
    }
}

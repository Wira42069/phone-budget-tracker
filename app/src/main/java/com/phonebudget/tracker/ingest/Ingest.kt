package com.phonebudget.tracker.ingest

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.exifinterface.media.ExifInterface
import androidx.room.withTransaction
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.phonebudget.tracker.data.AppDatabase
import com.phonebudget.tracker.data.CategoryEntity
import com.phonebudget.tracker.data.Prefs
import com.phonebudget.tracker.data.RuleEntity
import com.phonebudget.tracker.data.SourceImageEntity
import com.phonebudget.tracker.data.TransactionEntity
import com.phonebudget.tracker.domain.Categorizer
import com.phonebudget.tracker.domain.Money
import com.phonebudget.tracker.domain.NBox
import com.phonebudget.tracker.domain.OcrLine
import com.phonebudget.tracker.domain.OcrPage
import com.phonebudget.tracker.domain.ParseMode
import com.phonebudget.tracker.domain.ParsedTx
import com.phonebudget.tracker.domain.StatementParser
import com.phonebudget.tracker.domain.TxTypes
import com.phonebudget.tracker.security.EncryptedImageStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.security.MessageDigest

/** On-device OCR with ML Kit (bundled Latin model). Works from memory: no plaintext image is written to disk. */
class OcrEngine {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    suspend fun recognize(bytes: ByteArray): OcrPage {
        val bitmap = decode(bytes) ?: error("Not an image")
        val rotation = runCatching {
            ExifInterface(ByteArrayInputStream(bytes)).rotationDegrees
        }.getOrDefault(0)
        try {
            val result = recognizer.process(InputImage.fromBitmap(bitmap, rotation)).await()
            val lines = result.textBlocks.flatMap { b ->
                b.lines.mapNotNull { l ->
                    l.boundingBox?.let { r -> OcrLine(l.text, r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat()) }
                }
            }
            val rotated = rotation == 90 || rotation == 270
            val w = if (rotated) bitmap.height else bitmap.width
            val h = if (rotated) bitmap.width else bitmap.height
            return OcrPage(w, h, lines)
        } finally {
            bitmap.recycle()
        }
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 4096) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}

/** One editable row on the Batch Review screen. */
data class DraftTx(
    val key: Int,
    val include: Boolean,
    val amountText: String,
    val currency: String,
    val type: String,
    val merchant: String,
    val description: String,
    val details: String,
    val categoryId: Long?,
    val tags: String,
    val timestamp: Long,
    val box: NBox?,
    val parentKey: Int?,
    val possibleDuplicate: Boolean,
    val isPersonTransfer: Boolean,
    val ruleMatched: Boolean,
    val confidence: Float,
) {
    val amountCents: Long? get() = Money.parseToCents(amountText)?.takeIf { it > 0 }
}

/** An imported screenshot waiting for review. The photo is already encrypted on disk. */
class ImportSession(
    val id: Long,
    val imageName: String,
    val sha256: String,
    val width: Int,
    val height: Int,
    val page: OcrPage,
    val source: String,
    val duplicateOf: SourceImageEntity?,
    mode: ParseMode,
    val autoMode: ParseMode,
    drafts: List<DraftTx>,
) {
    var mode = mutableStateOf(mode)
    val drafts = mutableStateListOf<DraftTx>().apply { addAll(drafts) }
    var nextKey = (drafts.maxOfOrNull { it.key } ?: 0) + 1
}

sealed class PrepareResult {
    data class Ready(val session: ImportSession) : PrepareResult()
    data class Failed(val message: String) : PrepareResult()
}

class ImportManager(
    private val context: Context,
    private val dbProvider: () -> AppDatabase,
    private val prefs: Prefs,
    private val ocr: OcrEngine,
    private val images: EncryptedImageStore,
) {
    private val db get() = dbProvider()

    /** Screenshots waiting on the Batch Review screen (first = shown now). */
    val pending = MutableStateFlow<List<ImportSession>>(emptyList())

    suspend fun prepareUri(uri: Uri, source: String): PrepareResult = withContext(Dispatchers.IO) {
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Exception) {
            null
        } ?: return@withContext PrepareResult.Failed("Couldn't open that image")
        prepareBytes(bytes, source)
    }

    suspend fun prepareBytes(bytes: ByteArray, source: String): PrepareResult = withContext(Dispatchers.IO) {
        try {
            val hash = sha256(bytes)
            val duplicateOf = db.images().findByHash(hash)
            val page = ocr.recognize(bytes)
            val name = images.save(bytes)
            val outcome = StatementParser.parse(page)
            val drafts = toDrafts(outcome.txs, 0)
            val session = ImportSession(
                id = System.nanoTime(), imageName = name, sha256 = hash, width = page.width, height = page.height,
                page = page, source = source, duplicateOf = duplicateOf, mode = outcome.mode, autoMode = outcome.autoMode,
                drafts = drafts,
            )
            pending.value = pending.value + session
            PrepareResult.Ready(session)
        } catch (e: Exception) {
            PrepareResult.Failed(e.message ?: "Couldn't read that image")
        }
    }

    /** Re-reads the screenshot as a list or as a single receipt (user override). */
    suspend fun reparse(session: ImportSession, mode: ParseMode) = withContext(Dispatchers.Default) {
        val outcome = StatementParser.parse(session.page, forceMode = mode)
        val drafts = toDrafts(outcome.txs, session.nextKey)
        withContext(Dispatchers.Main) {
            session.mode.value = outcome.mode
            session.drafts.clear()
            session.drafts.addAll(drafts)
            session.nextKey += drafts.size + 1
        }
    }

    fun blankDraft(session: ImportSession, currency: String): DraftTx = DraftTx(
        key = session.nextKey++, include = true, amountText = "", currency = currency, type = TxTypes.EXPENSE,
        merchant = "", description = "", details = "", categoryId = null, tags = "",
        timestamp = session.drafts.lastOrNull()?.timestamp ?: System.currentTimeMillis(), box = null, parentKey = null,
        possibleDuplicate = false, isPersonTransfer = false, ruleMatched = false, confidence = 1f,
    )

    private suspend fun toDrafts(txs: List<ParsedTx>, firstKey: Int): List<DraftTx> {
        val settings = prefs.current()
        val categories = db.categories().all()
        val rules = db.rules().all()
        val feeCat = categories.firstOrNull { it.name == Categorizer.BANK_FEES }?.id
        val incomeCat = categories.firstOrNull { it.name.equals("Income", ignoreCase = true) }?.id
        val now = System.currentTimeMillis()

        return txs.mapIndexed { i, p ->
            val rule = findRule(rules, p.merchant)
            val type = if (rule?.type != null && p.type == TxTypes.EXPENSE) rule.type else p.type
            val categoryId = when (type) {
                TxTypes.FEE -> feeCat
                TxTypes.OWN_TRANSFER -> null
                TxTypes.INCOME -> rule?.categoryId ?: incomeCat
                else -> rule?.categoryId?.takeIf { id -> categories.any { it.id == id } } ?: suggest(p, categories)
            }
            val ts = p.dateMillis ?: now
            val currency = p.currency ?: settings.currency
            val dup = p.amountCents != null && isPossibleDuplicate(p.amountCents, type, p.merchant, ts, p.dateMillis != null)
            DraftTx(
                key = firstKey + i,
                include = !dup,
                amountText = p.amountCents?.let { Money.toEditable(it, currency) }.orEmpty(),
                currency = currency,
                type = type,
                merchant = p.merchant,
                description = p.description.ifBlank { rule?.description.orEmpty() },
                details = p.details,
                categoryId = categoryId,
                tags = rule?.tags.orEmpty(),
                timestamp = ts,
                box = p.box,
                parentKey = p.parentIndex?.let { firstKey + it },
                possibleDuplicate = dup,
                isPersonTransfer = p.isPersonTransfer,
                ruleMatched = rule != null,
                confidence = p.confidence,
            )
        }
    }

    private fun findRule(rules: List<RuleEntity>, merchant: String): RuleEntity? {
        val key = Categorizer.normalizeKey(merchant)
        if (key.isEmpty()) return null
        return rules.firstOrNull { it.pattern == key } ?: rules.firstOrNull { it.pattern.length >= 4 && key.contains(it.pattern) }
    }

    private fun suggest(p: ParsedTx, categories: List<CategoryEntity>): Long? = Categorizer.suggest(
        p.merchant, p.details + "\n" + p.merchant,
        categories.map { c -> c.id to c.keywords.split(',').map { it.trim() }.filter { it.isNotEmpty() } },
    )

    /** Same amount + type within a day, and a similar (or empty) counterparty: likely an overlapping screenshot. */
    private suspend fun isPossibleDuplicate(cents: Long, type: String, merchant: String, ts: Long, exactDate: Boolean): Boolean {
        val window = if (exactDate) 36L * 3600_000 else 6L * 3600_000
        return db.transactions().between(ts - window, ts + window).any { t ->
            t.amountCents == cents && t.type == type &&
                (Categorizer.similarity(t.merchant, merchant) >= 0.7f || (t.merchant.isBlank() && merchant.isBlank()))
        }
    }

    /** Saves the checked rows. Rows still missing a category or a transfer description go to the inbox. */
    suspend fun commit(session: ImportSession, rememberRules: Boolean): Int = withContext(Dispatchers.IO) {
        val chosen = session.drafts.filter { it.include && it.amountCents != null }
        if (chosen.isEmpty()) {
            discard(session)
            return@withContext 0
        }
        val now = System.currentTimeMillis()
        db.withTransaction {
            val imageId = db.images().insert(
                SourceImageEntity(
                    fileName = session.imageName, sha256 = session.sha256, width = session.width, height = session.height,
                    ocrText = session.page.fullText, parseMode = session.mode.value.name,
                )
            )
            val ids = mutableMapOf<Int, Long>()
            for (d in chosen) {
                val needsReview = d.type == TxTypes.EXPENSE &&
                    (d.categoryId == null || (d.isPersonTransfer && d.description.isBlank() && !d.ruleMatched))
                val tx = TransactionEntity(
                    sourceImageId = imageId,
                    parentId = d.parentKey?.let { ids[it] },
                    amountCents = d.amountCents!!,
                    currency = d.currency,
                    type = d.type,
                    merchant = d.merchant.trim(),
                    description = d.description.trim(),
                    details = d.details,
                    categoryId = d.categoryId,
                    tags = Categorizer.joinTags(Categorizer.splitTags(d.tags)),
                    timestamp = d.timestamp,
                    box = d.box?.encode(),
                    source = session.source,
                    needsReview = needsReview,
                    confidence = d.confidence,
                    createdAt = now,
                    updatedAt = now,
                )
                ids[d.key] = db.transactions().insert(tx)
                if (rememberRules && tx.type == TxTypes.EXPENSE) {
                    val learned = RuleEntity(
                        pattern = Categorizer.normalizeKey(tx.merchant), categoryId = tx.categoryId, type = tx.type, tags = tx.tags,
                    )
                    if (tx.merchant.isNotBlank() && tx.categoryId != null) db.rules().upsert(learned)
                }
            }
        }
        finish(session)
        chosen.size
    }

    fun discard(session: ImportSession) {
        images.delete(session.imageName)
        finish(session)
    }

    private fun finish(session: ImportSession) {
        pending.value = pending.value.filter { it.id != session.id }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

object Clipboard {
    /** The first image on the clipboard, if any. */
    fun imageUri(context: Context): Uri? {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return null
        val clip = cm.primaryClip ?: return null
        for (i in 0 until clip.itemCount) {
            val uri = clip.getItemAt(i).uri ?: continue
            val type = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            if (type?.startsWith("image/") == true || clip.description.hasMimeType("image/*")) return uri
        }
        return null
    }

    fun clear(context: Context) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip() else cm.setPrimaryClip(ClipData.newPlainText("", ""))
        }
    }
}

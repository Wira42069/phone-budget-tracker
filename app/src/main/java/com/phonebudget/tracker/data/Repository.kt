package com.phonebudget.tracker.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.withTransaction
import com.phonebudget.tracker.domain.Categorizer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

data class AppSettings(
    val currency: String = "IDR",
    val monthlyBudgetCents: Long = 0,
    val cycleStartDay: Int = 1,
    val folderUri: String? = null,
    val autoScan: Boolean = true,
    val lastScanWatermark: Long = 0,
)

class Prefs(private val context: Context) {
    private object Keys {
        val currency = stringPreferencesKey("currency")
        val budget = longPreferencesKey("monthly_budget_cents")
        val cycleDay = intPreferencesKey("cycle_start_day")
        val folder = stringPreferencesKey("folder_uri")
        val autoScan = booleanPreferencesKey("auto_scan")
        val watermark = longPreferencesKey("scan_watermark")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            currency = p[Keys.currency] ?: "IDR",
            monthlyBudgetCents = p[Keys.budget] ?: 0,
            cycleStartDay = p[Keys.cycleDay] ?: 1,
            folderUri = p[Keys.folder],
            autoScan = p[Keys.autoScan] ?: true,
            lastScanWatermark = p[Keys.watermark] ?: 0,
        )
    }

    suspend fun current(): AppSettings = settings.first()

    suspend fun setCurrency(code: String) = context.dataStore.edit { it[Keys.currency] = code }
    suspend fun setMonthlyBudget(cents: Long) = context.dataStore.edit { it[Keys.budget] = cents }
    suspend fun setCycleStartDay(day: Int) = context.dataStore.edit { it[Keys.cycleDay] = day.coerceIn(1, 28) }
    suspend fun setAutoScan(on: Boolean) = context.dataStore.edit { it[Keys.autoScan] = on }
    suspend fun setWatermark(millis: Long) = context.dataStore.edit { it[Keys.watermark] = millis }
    suspend fun setFolder(uri: String?, watermark: Long) = context.dataStore.edit {
        if (uri == null) it.remove(Keys.folder) else it[Keys.folder] = uri
        it[Keys.watermark] = watermark
    }
}

fun receiptsDir(context: Context): File = File(context.filesDir, "receipts").apply { mkdirs() }

fun receiptFile(context: Context, name: String?): File? = name?.let { File(receiptsDir(context), it) }

class BudgetRepository(private val context: Context, private val db: AppDatabase) {
    private val txDao = db.transactions()
    private val catDao = db.categories()
    private val ruleDao = db.rules()

    val transactions: Flow<List<TransactionEntity>> = txDao.observeAll()
    val needsReview: Flow<List<TransactionEntity>> = txDao.observeNeedsReview()
    val needsReviewCount: Flow<Int> = txDao.observeNeedsReviewCount()
    val categories: Flow<List<CategoryEntity>> = catDao.observeAll()
    val rules: Flow<List<RuleEntity>> = ruleDao.observeAll()

    suspend fun get(id: Long): TransactionEntity? = txDao.get(id)

    suspend fun ensureSeeded() {
        if (catDao.count() > 0) return
        catDao.insertAll(
            Categorizer.seeds.mapIndexed { i, s ->
                CategoryEntity(name = s.name, emoji = s.emoji, color = s.color, keywords = s.keywords.joinToString(", "), sortOrder = i)
            }
        )
    }

    /** Saves a reviewed transaction and optionally learns "merchant -> category" for next time. */
    suspend fun save(tx: TransactionEntity, rememberRule: Boolean): Long {
        val now = System.currentTimeMillis()
        val reviewed = tx.copy(updatedAt = now, needsReview = false)
        val id = db.withTransaction {
            val id = if (tx.id == 0L) txDao.insert(reviewed.copy(createdAt = now)) else {
                txDao.update(reviewed); tx.id
            }
            if (rememberRule && tx.merchant.isNotBlank() && tx.categoryId != null) {
                ruleDao.upsert(
                    RuleEntity(
                        pattern = Categorizer.normalizeKey(tx.merchant),
                        categoryId = tx.categoryId,
                        tags = tx.tags,
                    )
                )
            }
            id
        }
        return id
    }

    suspend fun delete(tx: TransactionEntity) {
        txDao.delete(tx)
        receiptFile(context, tx.imagePath)?.delete()
    }

    suspend fun saveCategory(c: CategoryEntity) {
        if (c.id == 0L) catDao.insert(c.copy(sortOrder = catDao.count())) else catDao.update(c)
    }

    suspend fun deleteCategory(c: CategoryEntity) = db.withTransaction {
        txDao.clearCategory(c.id)
        ruleDao.deleteForCategory(c.id)
        catDao.delete(c)
    }

    suspend fun deleteRule(r: RuleEntity) = ruleDao.delete(r)
}

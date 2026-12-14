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
import com.phonebudget.tracker.domain.TxTypes
import com.phonebudget.tracker.security.EncryptedImageStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

data class AppSettings(
    val currency: String = "IDR",
    val monthlyBudgetCents: Long = 0,
    val cycleStartDay: Int = 1,
    val includeFeesInBudget: Boolean = true,
    /** 0 = lock immediately, 60 / 300 seconds, -1 = lock off. */
    val lockTimeoutSeconds: Int = 60,
    val blockScreenshots: Boolean = true,
    val autoClearClipboard: Boolean = true,
)

/** Non-sensitive settings only (no amounts or descriptions besides the budget figure). */
class Prefs(private val context: Context) {
    private object Keys {
        val currency = stringPreferencesKey("currency")
        val budget = longPreferencesKey("monthly_budget_cents")
        val cycleDay = intPreferencesKey("cycle_start_day")
        val includeFees = booleanPreferencesKey("include_fees")
        val lockTimeout = intPreferencesKey("lock_timeout_s")
        val blockScreenshots = booleanPreferencesKey("flag_secure")
        val clearClipboard = booleanPreferencesKey("auto_clear_clipboard")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            currency = p[Keys.currency] ?: "IDR",
            monthlyBudgetCents = p[Keys.budget] ?: 0,
            cycleStartDay = p[Keys.cycleDay] ?: 1,
            includeFeesInBudget = p[Keys.includeFees] ?: true,
            lockTimeoutSeconds = p[Keys.lockTimeout] ?: 60,
            blockScreenshots = p[Keys.blockScreenshots] ?: true,
            autoClearClipboard = p[Keys.clearClipboard] ?: true,
        )
    }

    suspend fun current(): AppSettings = settings.first()

    suspend fun setCurrency(code: String) = context.dataStore.edit { it[Keys.currency] = code }
    suspend fun setMonthlyBudget(cents: Long) = context.dataStore.edit { it[Keys.budget] = cents }
    suspend fun setCycleStartDay(day: Int) = context.dataStore.edit { it[Keys.cycleDay] = day.coerceIn(1, 28) }
    suspend fun setIncludeFees(on: Boolean) = context.dataStore.edit { it[Keys.includeFees] = on }
    suspend fun setLockTimeout(seconds: Int) = context.dataStore.edit { it[Keys.lockTimeout] = seconds }
    suspend fun setBlockScreenshots(on: Boolean) = context.dataStore.edit { it[Keys.blockScreenshots] = on }
    suspend fun setAutoClearClipboard(on: Boolean) = context.dataStore.edit { it[Keys.clearClipboard] = on }
}

class BudgetRepository(private val db: AppDatabase, private val images: EncryptedImageStore) {
    private val txDao get() = db.transactions()
    private val imgDao get() = db.images()
    private val catDao get() = db.categories()
    private val ruleDao get() = db.rules()

    val transactions: Flow<List<TransactionEntity>> get() = txDao.observeAll()
    val needsReview: Flow<List<TransactionEntity>> get() = txDao.observeNeedsReview()
    val needsReviewCount: Flow<Int> get() = txDao.observeNeedsReviewCount()
    val categories: Flow<List<CategoryEntity>> get() = catDao.observeAll()
    val rules: Flow<List<RuleEntity>> get() = ruleDao.observeAll()

    suspend fun get(id: Long): TransactionEntity? = txDao.get(id)
    suspend fun image(id: Long?): SourceImageEntity? = id?.let { imgDao.get(it) }

    suspend fun ensureSeeded() {
        if (catDao.count() == 0) {
            catDao.insertAll(
                Categorizer.seeds.mapIndexed { i, s ->
                    CategoryEntity(name = s.name, emoji = s.emoji, color = s.color, keywords = s.keywords.joinToString(", "), sortOrder = i)
                }
            )
        } else if (catDao.all().none { it.name == Categorizer.BANK_FEES }) {
            val seed = Categorizer.seeds.first { it.name == Categorizer.BANK_FEES }
            catDao.insert(CategoryEntity(name = seed.name, emoji = seed.emoji, color = seed.color, keywords = seed.keywords.joinToString(", "), sortOrder = catDao.count()))
        }
    }

    /** Saves a reviewed transaction and optionally learns "merchant -> category" for next time. */
    suspend fun save(tx: TransactionEntity, rememberRule: Boolean): Long {
        val now = System.currentTimeMillis()
        val reviewed = tx.copy(updatedAt = now, needsReview = false)
        return db.withTransaction {
            val id = if (tx.id == 0L) txDao.insert(reviewed.copy(createdAt = now)) else {
                txDao.update(reviewed); tx.id
            }
            if (rememberRule) learn(reviewed)
            id
        }
    }

    suspend fun learn(tx: TransactionEntity) {
        if (tx.merchant.isBlank() || tx.categoryId == null || tx.type == TxTypes.FEE) return
        ruleDao.upsert(
            RuleEntity(
                pattern = Categorizer.normalizeKey(tx.merchant),
                categoryId = tx.categoryId,
                type = tx.type,
                tags = tx.tags,
            )
        )
    }

    suspend fun delete(tx: TransactionEntity) {
        db.withTransaction {
            txDao.unlinkChildren(tx.id)
            txDao.delete(tx)
        }
        deleteImageIfOrphan(tx.sourceImageId)
    }

    suspend fun deleteMany(txs: List<TransactionEntity>) {
        if (txs.isEmpty()) return
        val ids = txs.map { it.id }
        db.withTransaction {
            ids.chunked(500).forEach { chunk ->
                txDao.unlinkChildrenFor(chunk)
                txDao.deleteByIds(chunk)
            }
        }
        txs.mapNotNull { it.sourceImageId }.distinct().forEach { deleteImageIfOrphan(it) }
    }

    suspend fun updateCategory(ids: List<Long>, categoryId: Long?) {
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        db.withTransaction {
            ids.chunked(500).forEach { chunk ->
                txDao.updateCategoryForIds(chunk, categoryId, now)
            }
        }
    }

    suspend fun updateType(ids: List<Long>, type: String) {
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        val clearCategory = type == TxTypes.OWN_TRANSFER
        db.withTransaction {
            ids.chunked(500).forEach { chunk ->
                txDao.updateTypeForIds(chunk, type, clearCategory, now)
            }
        }
    }

    suspend fun markReviewed(ids: List<Long>) {
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        db.withTransaction {
            ids.chunked(500).forEach { chunk ->
                txDao.markReviewedForIds(chunk, now)
            }
        }
    }

    private suspend fun deleteImageIfOrphan(imageId: Long?) {
        val img = image(imageId) ?: return
        if (txDao.countForImage(img.id) == 0) {
            imgDao.delete(img)
            images.delete(img.fileName)
        }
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

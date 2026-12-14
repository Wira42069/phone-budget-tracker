package com.phonebudget.tracker.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import com.phonebudget.tracker.security.DatabaseKey
import kotlinx.coroutines.flow.Flow
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

object TxSource {
    const val PASTE = "CLIPBOARD_PASTE"
    const val PICKER = "PHOTO_PICKER"
    const val SHARE = "SHARE_INTENT"
    const val MANUAL = "MANUAL"
}

/** One imported screenshot. A screenshot can produce many transactions. */
@Entity(tableName = "source_images", indices = [Index("sha256")])
data class SourceImageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** File name inside filesDir/vault (AES-256-GCM encrypted). */
    val fileName: String,
    val sha256: String,
    val width: Int,
    val height: Int,
    val ocrText: String,
    val parseMode: String,
    val importedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "transactions",
    indices = [Index("timestamp"), Index("needsReview"), Index("sourceImageId"), Index("parentId")],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceImageId: Long? = null,
    /** For FEE rows: the payment this fee belongs to. */
    val parentId: Long? = null,
    /** Amount x 100 (see Money). Always positive; [type] says direction. */
    val amountCents: Long,
    val currency: String,
    /** EXPENSE / FEE / INCOME / OWN_TRANSFER (see TxTypes). */
    val type: String,
    /** Store, merchant or transfer recipient. */
    val merchant: String = "",
    /** "What was this for?" */
    val description: String = "",
    /** Extra lines read from the screenshot (reference numbers, sub-titles, items). */
    val details: String = "",
    val categoryId: Long? = null,
    /** Comma separated, normalized tags without '#'. */
    val tags: String = "",
    val timestamp: Long,
    /** Normalized l,t,r,b rectangle on the source image. */
    val box: String? = null,
    val source: String,
    val needsReview: Boolean,
    val confidence: Float = 0f,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val emoji: String,
    val color: Long,
    /** 0 = no budget for this category. */
    val budgetCents: Long = 0,
    /** Comma separated auto-categorization keywords. */
    val keywords: String = "",
    val sortOrder: Int = 0,
)

/** Learned "this merchant/recipient always means this category" rules. */
@Entity(tableName = "rules", indices = [Index(value = ["pattern"], unique = true)])
data class RuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pattern: String,
    val categoryId: Long?,
    val type: String? = null,
    val description: String = "",
    val tags: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
)

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions ORDER BY timestamp DESC, id DESC")
    fun observeAll(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE needsReview = 1 ORDER BY timestamp DESC")
    fun observeNeedsReview(): Flow<List<TransactionEntity>>

    @Query("SELECT COUNT(*) FROM transactions WHERE needsReview = 1")
    fun observeNeedsReviewCount(): Flow<Int>

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun get(id: Long): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE timestamp BETWEEN :from AND :to")
    suspend fun between(from: Long, to: Long): List<TransactionEntity>

    @Query("SELECT * FROM transactions ORDER BY timestamp DESC")
    suspend fun all(): List<TransactionEntity>

    @Query("SELECT COUNT(*) FROM transactions WHERE sourceImageId = :imageId")
    suspend fun countForImage(imageId: Long): Int

    @Insert
    suspend fun insert(tx: TransactionEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<TransactionEntity>)

    @Update
    suspend fun update(tx: TransactionEntity)

    @Delete
    suspend fun delete(tx: TransactionEntity)

    @Query("DELETE FROM transactions WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("UPDATE transactions SET parentId = NULL WHERE parentId = :id")
    suspend fun unlinkChildren(id: Long)

    @Query("UPDATE transactions SET parentId = NULL WHERE parentId IN (:ids)")
    suspend fun unlinkChildrenFor(ids: List<Long>)

    @Query("UPDATE transactions SET categoryId = :categoryId, updatedAt = :updatedAt WHERE id IN (:ids)")
    suspend fun updateCategoryForIds(ids: List<Long>, categoryId: Long?, updatedAt: Long)

    @Query("UPDATE transactions SET type = :type, categoryId = CASE WHEN :clearCategory THEN NULL ELSE categoryId END, updatedAt = :updatedAt WHERE id IN (:ids)")
    suspend fun updateTypeForIds(ids: List<Long>, type: String, clearCategory: Boolean, updatedAt: Long)

    @Query("UPDATE transactions SET needsReview = 0, updatedAt = :updatedAt WHERE id IN (:ids)")
    suspend fun markReviewedForIds(ids: List<Long>, updatedAt: Long)

    @Query("UPDATE transactions SET categoryId = NULL, needsReview = 1 WHERE categoryId = :categoryId")
    suspend fun clearCategory(categoryId: Long)

    @Query("DELETE FROM transactions")
    suspend fun deleteAll()
}

@Dao
interface SourceImageDao {
    @Query("SELECT * FROM source_images WHERE id = :id")
    suspend fun get(id: Long): SourceImageEntity?

    @Query("SELECT * FROM source_images WHERE sha256 = :hash ORDER BY importedAt LIMIT 1")
    suspend fun findByHash(hash: String): SourceImageEntity?

    @Query("SELECT * FROM source_images")
    suspend fun all(): List<SourceImageEntity>

    @Insert
    suspend fun insert(img: SourceImageEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<SourceImageEntity>)

    @Delete
    suspend fun delete(img: SourceImageEntity)

    @Query("DELETE FROM source_images")
    suspend fun deleteAll()
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY sortOrder, name")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY sortOrder, name")
    suspend fun all(): List<CategoryEntity>

    @Query("SELECT COUNT(*) FROM categories")
    suspend fun count(): Int

    @Insert
    suspend fun insert(c: CategoryEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<CategoryEntity>)

    @Update
    suspend fun update(c: CategoryEntity)

    @Delete
    suspend fun delete(c: CategoryEntity)

    @Query("DELETE FROM categories")
    suspend fun deleteAll()
}

@Dao
interface RuleDao {
    @Query("SELECT * FROM rules ORDER BY pattern")
    fun observeAll(): Flow<List<RuleEntity>>

    @Query("SELECT * FROM rules")
    suspend fun all(): List<RuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: RuleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<RuleEntity>)

    @Delete
    suspend fun delete(rule: RuleEntity)

    @Query("DELETE FROM rules WHERE categoryId = :categoryId")
    suspend fun deleteForCategory(categoryId: Long)

    @Query("DELETE FROM rules")
    suspend fun deleteAll()
}

@Database(
    entities = [SourceImageEntity::class, TransactionEntity::class, CategoryEntity::class, RuleEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun transactions(): TransactionDao
    abstract fun images(): SourceImageDao
    abstract fun categories(): CategoryDao
    abstract fun rules(): RuleDao

    companion object {
        /** Encrypted (SQLCipher, AES-256) database. The passphrase is protected by the Android Keystore. */
        fun build(context: Context): AppDatabase {
            System.loadLibrary("sqlcipher")
            val factory = SupportOpenHelperFactory(DatabaseKey.passphrase(context))
            return Room.databaseBuilder(context, AppDatabase::class.java, "vault.db")
                .openHelperFactory(factory)
                .build()
        }
    }
}

package com.phonebudget.tracker

import android.app.Application
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.request.CachePolicy
import com.phonebudget.tracker.backup.BackupManager
import com.phonebudget.tracker.data.AppDatabase
import com.phonebudget.tracker.data.BudgetRepository
import com.phonebudget.tracker.data.Prefs
import com.phonebudget.tracker.ingest.ImportManager
import com.phonebudget.tracker.ingest.LegacyMigrator
import com.phonebudget.tracker.ingest.OcrEngine
import com.phonebudget.tracker.security.EncryptedImageFetcher
import com.phonebudget.tracker.security.EncryptedImageStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Hand-rolled dependency container: small app, no DI framework needed. */
class AppContainer(context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val images = EncryptedImageStore(context)
    val db: AppDatabase by lazy { AppDatabase.build(context) }
    val prefs = Prefs(context)
    val repo by lazy { BudgetRepository(db, images) }
    val ocr = OcrEngine()
    val importer = ImportManager(context, { db }, prefs, ocr, images)
    val backup = BackupManager(context, { db }, images)

    /** True until the user authenticates; nothing financial is composed while locked. */
    val locked = MutableStateFlow(true)

    /** When the app last went to the background (for the auto-lock timeout). */
    @Volatile var backgroundedAt = 0L

    /** Completes once the encrypted DB is open, migrated and seeded. */
    val ready = CompletableDeferred<Unit>()
}

class BudgetApp : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.appScope.launch(Dispatchers.IO) {
            try {
                LegacyMigrator.migrateIfNeeded(this@BudgetApp, container.db, container.images)
                container.repo.ensureSeeded()
                // Photos from a review that was interrupted (app killed) are never referenced: delete them.
                val known = container.db.images().all().map { it.fileName }.toSet()
                container.images.list().filter { it !in known }.forEach { container.images.delete(it) }
            } finally {
                container.ready.complete(Unit)
            }
        }
    }

    /** Coil decrypts photos in memory; nothing decrypted is ever written to a disk cache. */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components { add(EncryptedImageFetcher.Factory(container.images)) }
        .diskCachePolicy(CachePolicy.DISABLED)
        .networkCachePolicy(CachePolicy.DISABLED)
        .build()
}

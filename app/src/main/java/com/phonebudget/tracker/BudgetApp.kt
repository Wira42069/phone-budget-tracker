package com.phonebudget.tracker

import android.app.Application
import android.content.Context
import com.phonebudget.tracker.backup.BackupManager
import com.phonebudget.tracker.data.AppDatabase
import com.phonebudget.tracker.data.BudgetRepository
import com.phonebudget.tracker.data.Prefs
import com.phonebudget.tracker.ingest.FolderScanner
import com.phonebudget.tracker.ingest.ImportManager
import com.phonebudget.tracker.ingest.Notifications
import com.phonebudget.tracker.ingest.OcrEngine
import com.phonebudget.tracker.ingest.ScanScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Hand-rolled dependency container: small app, no DI framework needed. */
class AppContainer(context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db = AppDatabase.build(context)
    val prefs = Prefs(context)
    val repo = BudgetRepository(context, db)
    val ocr = OcrEngine(context)
    val importer = ImportManager(context, db, prefs, ocr)
    val scanner = FolderScanner(context, prefs, importer)
    val backup = BackupManager(context, db)
}

class BudgetApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        Notifications.createChannel(this)
        container.appScope.launch {
            container.repo.ensureSeeded()
            val s = container.prefs.current()
            ScanScheduler.apply(this@BudgetApp, s.autoScan && s.folderUri != null)
        }
    }
}

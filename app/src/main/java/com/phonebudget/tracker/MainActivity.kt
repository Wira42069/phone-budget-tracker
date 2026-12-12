package com.phonebudget.tracker

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.phonebudget.tracker.data.TxSource
import com.phonebudget.tracker.ingest.ImportResult
import com.phonebudget.tracker.ingest.Notifications
import com.phonebudget.tracker.ui.AppRoot
import com.phonebudget.tracker.ui.theme.BudgetTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    /** One-shot navigation requests (e.g. "open the editor for the receipt just shared"). */
    val navRequests = MutableStateFlow<String?>(null)
    val importing = MutableStateFlow(0)
    private var lastAutoScan = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as BudgetApp).container
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            BudgetTheme {
                AppRoot(
                    container = container,
                    navRequests = navRequests,
                    importing = importing,
                    onImportUris = { uris, source -> importUris(uris, source) },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        // Opportunistic scan of the WhatsApp folder whenever the app is opened (throttled).
        val now = System.currentTimeMillis()
        if (now - lastAutoScan > 60_000) {
            lastAutoScan = now
            val container = (application as BudgetApp).container
            lifecycleScope.launch {
                if (container.prefs.current().folderUri != null) container.scanner.scan()
            }
        }
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                if (uri != null) importUris(listOf(uri), TxSource.SHARE)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                if (!uris.isNullOrEmpty()) importUris(uris, TxSource.SHARE)
            }
        }
        if (intent.getStringExtra(Notifications.EXTRA_OPEN) == Notifications.OPEN_INBOX) {
            navRequests.value = "inbox"
        }
    }

    fun importUris(uris: List<Uri>, source: String) {
        val container = (application as BudgetApp).container
        lifecycleScope.launch {
            importing.value = uris.size
            val results = uris.map { container.importer.importUri(it, source, requireFinancial = false) }
            importing.value = 0
            val ids = results.mapNotNull {
                when (it) {
                    is ImportResult.Imported -> it.id
                    is ImportResult.Duplicate -> it.id
                    else -> null
                }
            }
            val dupes = results.count { it is ImportResult.Duplicate }
            val failed = results.filterIsInstance<ImportResult.Failed>()
            if (dupes > 0) toast(if (dupes == 1) "Already imported — opening it" else "$dupes were already imported")
            if (failed.isNotEmpty()) toast("Couldn't read ${failed.size} image(s): ${failed.first().message}")
            navRequests.value = when {
                ids.size == 1 -> "edit/${ids.first()}"
                ids.size > 1 -> "inbox"
                else -> null
            }
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}

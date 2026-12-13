package com.phonebudget.tracker

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.phonebudget.tracker.data.AppSettings
import com.phonebudget.tracker.data.TxSource
import com.phonebudget.tracker.ingest.Clipboard
import com.phonebudget.tracker.ingest.PrepareResult
import com.phonebudget.tracker.ui.AppRoot
import com.phonebudget.tracker.ui.screens.LockScreen
import com.phonebudget.tracker.ui.theme.BudgetTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {

    private val container get() = (application as BudgetApp).container

    /** One-shot navigation requests (e.g. "open the review screen for the photo just shared"). */
    val navRequests = MutableStateFlow<String?>(null)
    val importing = MutableStateFlow(0)
    val lockMessage = MutableStateFlow<String?>(null)

    val noDeviceLock = MutableStateFlow(false)
    private var settings = AppSettings()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Screenshot / screen-recording / Recent Apps protection is on before anything is drawn.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        // Tapjacking defense: ignore touches while another app draws over us.
        window.decorView.filterTouchesWhenObscured = true
        enableEdgeToEdge()

        lifecycleScope.launch {
            container.prefs.settings.collect { s ->
                settings = s
                if (s.blockScreenshots) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                if (s.lockTimeoutSeconds < 0) container.locked.value = false
            }
        }
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            BudgetTheme {
                val locked by container.locked.collectAsStateWithLifecycle()
                val message by lockMessage.collectAsStateWithLifecycle()
                val noLock by noDeviceLock.collectAsStateWithLifecycle()
                if (locked) {
                    LockScreen(
                        message = message,
                        onUnlock = ::authenticate,
                        onContinueWithoutLock = if (noLock) ({ continueWithoutLock() }) else null,
                    )
                } else {
                    AppRoot(
                        container = container,
                        navRequests = navRequests,
                        importing = importing,
                        onImportUris = { uris, source -> importUris(uris, source) },
                        onPaste = ::pasteFromClipboard,
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch {
            val s = container.prefs.current()
            settings = s
            val timeout = s.lockTimeoutSeconds
            if (timeout < 0) {
                container.locked.value = false
                return@launch
            }
            val away = container.backgroundedAt
            if (away > 0 && System.currentTimeMillis() - away >= timeout * 1000L) container.locked.value = true
            container.backgroundedAt = 0
            if (container.locked.value) authenticate()
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) container.backgroundedAt = System.currentTimeMillis()
    }

    private fun authenticate() {
        if (!container.locked.value) return
        val allowed = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        val can = BiometricManager.from(this).canAuthenticate(allowed)
        if (can != BiometricManager.BIOMETRIC_SUCCESS) {
            // No screen lock on this phone, so there is nothing to verify against.
            noDeviceLock.value = true
            lockMessage.value = "Your phone has no screen lock, so this app can't be locked. Set a PIN or fingerprint in Android settings to protect your data."
            return
        }
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    lockMessage.value = null
                    noDeviceLock.value = false
                    container.locked.value = false
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    lockMessage.value = errString.toString()
                }
            },
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock Budget Tracker")
                .setSubtitle("Your finances are protected")
                .setAllowedAuthenticators(allowed)
                .build()
        )
    }

    /** Used when the phone has no screen lock at all. */
    fun continueWithoutLock() {
        lockMessage.value = null
        container.locked.value = false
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
    }

    fun pasteFromClipboard() {
        val uri = Clipboard.imageUri(this)
        if (uri == null) {
            toast("No photo on the clipboard. Copy a screenshot first, or use Pick photo.")
            return
        }
        importUris(listOf(uri), TxSource.PASTE, clearClipboardAfter = settings.autoClearClipboard)
    }

    fun importUris(uris: List<Uri>, source: String, clearClipboardAfter: Boolean = false) {
        lifecycleScope.launch {
            container.ready.await()
            importing.value = uris.size
            val results = uris.map { container.importer.prepareUri(it, source) }
            importing.value = 0
            if (clearClipboardAfter) Clipboard.clear(this@MainActivity)
            val failed = results.filterIsInstance<PrepareResult.Failed>()
            if (failed.isNotEmpty()) toast("Couldn't read ${failed.size} photo(s): ${failed.first().message}")
            if (results.any { it is PrepareResult.Ready }) navRequests.value = "review"
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}

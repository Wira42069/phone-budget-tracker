@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.phonebudget.tracker.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phonebudget.tracker.AppContainer
import com.phonebudget.tracker.BuildConfig
import com.phonebudget.tracker.data.AppSettings
import com.phonebudget.tracker.data.CategoryEntity
import com.phonebudget.tracker.domain.Money
import com.phonebudget.tracker.ui.components.ColorDot
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
fun SettingsScreen(container: AppContainer, onOpenCategories: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by container.prefs.settings.collectAsStateWithLifecycle(AppSettings())
    val rules by container.repo.rules.collectAsStateWithLifecycle(emptyList())
    val cats by container.repo.categories.collectAsStateWithLifecycle(emptyList())
    var dialog by remember { mutableStateOf<String?>(null) }
    var pendingBackupPass by remember { mutableStateOf<CharArray?>(null) }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_LONG).show()

    val csvExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch { runCatching { container.backup.exportCsv(uri) }.onSuccess { toast("Exported $it transactions") }.onFailure { toast("Export failed: ${it.message}") } }
    }
    val backupExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val pass = pendingBackupPass
        pendingBackupPass = null
        if (uri == null || pass == null) {
            pass?.fill(' ')
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            runCatching { container.backup.exportEncrypted(uri, pass) }
                .onSuccess { toast("Encrypted backup saved ($it transactions)") }
                .onFailure { toast("Backup failed: ${it.message}") }
            pass.fill(' ')
        }
    }
    var restoreUri by remember { mutableStateOf<Uri?>(null) }
    val backupImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            restoreUri = uri
            dialog = "restorePass"
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings", fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { p ->
        Column(
            Modifier
                .padding(p)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Group("Budget") {
                SettingRow("Monthly budget", if (settings.monthlyBudgetCents > 0) Money.format(settings.monthlyBudgetCents, settings.currency) else "Not set") { dialog = "budget" }
                SettingRow("Budget month starts on", "Day ${settings.cycleStartDay}" + if (settings.cycleStartDay > 1) " (e.g. payday)" else "") { dialog = "cycle" }
                SettingRow("Currency", "${settings.currency} (${Money.symbol(settings.currency)})") { dialog = "currency" }
                SettingRow("Categories & category budgets", "${cats.size} categories", onClick = onOpenCategories)
                SettingRow("Remembered recipients", if (rules.isEmpty()) "None yet" else "${rules.size} remembered") { dialog = "rules" }
            }

            Group("Spending") {
                SwitchRow(
                    "Count bank fees as spending",
                    "Transfer and admin fees go into “Bank Fees”",
                    settings.includeFeesInBudget,
                ) { on -> scope.launch { container.prefs.setIncludeFees(on) } }
                Text(
                    "Own transfers (e-wallet top-ups, moving money to savings) are never counted as spending.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                )
            }

            Group("Security & privacy") {
                SettingRow("App lock", lockLabel(settings.lockTimeoutSeconds)) { dialog = "lock" }
                SwitchRow(
                    "Block screenshots of this app",
                    "Also hides the app's content in Recent apps",
                    settings.blockScreenshots,
                ) { on -> scope.launch { container.prefs.setBlockScreenshots(on) } }
                SwitchRow(
                    "Clear clipboard after pasting",
                    "So the copied screenshot doesn't linger for other apps",
                    settings.autoClearClipboard,
                ) { on -> scope.launch { container.prefs.setAutoClearClipboard(on) } }
                Text(
                    "This app has no internet permission: nothing you add can leave the phone unless you export it. " +
                        "Your data and screenshots are stored encrypted (AES-256) with a key kept in the phone's secure hardware, " +
                        "and are excluded from Google cloud backups.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }

            Group("Backup & export") {
                Text(
                    "Everything stays on this phone. Make an encrypted backup now and then so you don't lose your history if you change phones.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
                SettingRow("Encrypted backup", "Transactions, categories and screenshots, protected by a passphrase") { dialog = "backupPass" }
                SettingRow("Restore encrypted backup", "Replaces all current data") { dialog = "restore" }
                SettingRow("Export spreadsheet (CSV)", "Not encrypted: readable by anyone who gets the file") { dialog = "csv" }
            }

            Group("About") {
                SettingRow("Version", BuildConfig.VERSION_NAME) {}
                SettingRow("Get the latest version", "Opens the GitHub Releases page") {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.RELEASES_URL)))
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    when (dialog) {
        "budget" -> AmountDialog(
            title = "Monthly budget",
            initial = settings.monthlyBudgetCents,
            currency = settings.currency,
            onDismiss = { dialog = null },
            onSave = { cents -> scope.launch { container.prefs.setMonthlyBudget(cents) }; dialog = null },
        )
        "cycle" -> {
            var text by remember { mutableStateOf(settings.cycleStartDay.toString()) }
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text("Budget month starts on day") },
                text = {
                    Column {
                        Text("Use your payday so each budget period runs paycheck to paycheck (1–28).", style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(text, { text = it.filter(Char::isDigit).take(2) }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        text.toIntOrNull()?.let { d -> scope.launch { container.prefs.setCycleStartDay(d) } }
                        dialog = null
                    }) { Text("Save") }
                },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
            )
        }
        "currency" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Default currency") },
            text = {
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(Money.supportedCurrencies) { code ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    scope.launch { container.prefs.setCurrency(code) }
                                    dialog = null
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = settings.currency == code, onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text("$code  ${Money.symbol(code)}")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dialog = null }) { Text("Close") } },
        )
        "rules" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Remembered recipients") },
            text = {
                if (rules.isEmpty()) {
                    Text("When you save with “Remember” ticked, the recipient and its category are remembered here.")
                } else {
                    val catById = cats.associateBy { it.id }
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(rules, key = { it.id }) { r ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(r.pattern, style = MaterialTheme.typography.bodyMedium)
                                    Text(catById[r.categoryId]?.let { "${it.emoji} ${it.name}" } ?: "—", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { scope.launch { container.repo.deleteRule(r) } }) { Icon(Icons.Filled.Delete, "Forget") }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dialog = null }) { Text("Done") } },
        )
        "restore" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Restore backup?") },
            text = { Text("All current transactions, categories and screenshots on this phone will be replaced by the backup's contents.") },
            confirmButton = {
                TextButton(onClick = { dialog = null; backupImport.launch(arrayOf("*/*")) }) { Text("Choose backup file") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
        "backupPass" -> PassphraseDialog(
            title = "Backup passphrase",
            body = "The backup is encrypted with this passphrase. You'll need it to restore. It can't be recovered if you forget it.",
            confirmTwice = true,
            onDismiss = { dialog = null },
        ) { pass ->
            dialog = null
            pendingBackupPass = pass
            backupExport.launch("budget-${LocalDate.now()}.pbtbackup")
        }
        "restorePass" -> PassphraseDialog(
            title = "Backup passphrase",
            body = "Enter the passphrase you chose when making this backup.",
            confirmTwice = false,
            onDismiss = { dialog = null; restoreUri = null },
        ) { pass ->
            dialog = null
            val uri = restoreUri
            restoreUri = null
            if (uri != null) {
                scope.launch {
                    runCatching { container.backup.importEncrypted(uri, pass) }
                        .onSuccess { toast("Restored $it transactions") }
                        .onFailure { toast(it.message ?: "Restore failed") }
                    pass.fill(' ')
                }
            }
        }
        "csv" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Export unencrypted?") },
            text = {
                Text(
                    "A CSV file is plain text. Anyone or any app that can open the file can read your transactions. " +
                        "Use the encrypted backup if you only want a safe copy.",
                )
            },
            confirmButton = {
                TextButton(onClick = { dialog = null; csvExport.launch("budget-${LocalDate.now()}.csv") }) { Text("Export anyway") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
        "lock" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Lock the app") },
            text = {
                Column {
                    listOf(0, 60, 300, -1).forEach { secs ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    scope.launch { container.prefs.setLockTimeout(secs) }
                                    dialog = null
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = settings.lockTimeoutSeconds == secs, onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text(lockLabel(secs))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dialog = null }) { Text("Close") } },
        )
    }
}

private fun lockLabel(secs: Int) = when {
    secs < 0 -> "Off (not recommended)"
    secs == 0 -> "Immediately when you leave the app"
    secs < 120 -> "After 1 minute away"
    else -> "After ${secs / 60} minutes away"
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** Passphrase entry. The result is a CharArray so callers can wipe it after use. */
@Composable
private fun PassphraseDialog(title: String, body: String, confirmTwice: Boolean, onDismiss: () -> Unit, onConfirm: (CharArray) -> Unit) {
    var pass by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val tooShort = confirmTwice && pass.length < 8
    val mismatch = confirmTwice && again.isNotEmpty() && again != pass
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(body, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    pass, { pass = it }, label = { Text("Passphrase") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    supportingText = { if (confirmTwice) Text("At least 8 characters. A few random words work well.") },
                )
                if (confirmTwice) {
                    OutlinedTextField(
                        again, { again = it }, label = { Text("Repeat passphrase") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        isError = mismatch,
                        supportingText = { if (mismatch) Text("Doesn't match") },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = pass.isNotEmpty() && !tooShort && (!confirmTwice || again == pass),
                onClick = {
                    val chars = pass.toCharArray()
                    pass = ""
                    again = ""
                    onConfirm(chars)
                },
            ) { Text("Continue") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 8.dp, bottom = 6.dp),
        )
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth()) { content() }
        }
    }
}

@Composable
private fun SettingRow(title: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun AmountDialog(title: String, initial: Long, currency: String, onDismiss: () -> Unit, onSave: (Long) -> Unit) {
    var text by remember { mutableStateOf(if (initial > 0) Money.toEditable(initial, currency) else "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                prefix = { Text(Money.symbol(currency) + " ") },
                placeholder = { Text("0 = no budget") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
        },
        confirmButton = { TextButton(onClick = { onSave(Money.parseToCents(text) ?: 0L) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private val palette = listOf(
    0xFFEF6C57, 0xFF43A047, 0xFF1E88E5, 0xFF8E24AA, 0xFFFFB300, 0xFFE91E63,
    0xFF5E35B1, 0xFF6D4C41, 0xFF00897B, 0xFFF06292, 0xFF3949AB, 0xFF78909C,
)

@Composable
fun CategoriesScreen(container: AppContainer, onBack: () -> Unit) {
    val cats by container.repo.categories.collectAsStateWithLifecycle(emptyList())
    val settings by container.prefs.settings.collectAsStateWithLifecycle(AppSettings())
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<CategoryEntity?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Categories") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = {
                editing = CategoryEntity(name = "", emoji = "🏷️", color = palette[cats.size % palette.size])
            }) { Icon(Icons.Filled.Add, "Add category") }
        },
    ) { p ->
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = p.calculateTopPadding(), bottom = p.calculateBottomPadding() + 96.dp)) {
            item {
                Text(
                    "Tap a category to set its monthly budget or the keywords used to auto-categorize receipts.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            items(cats, key = { it.id }) { c ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { editing = c }
                        .padding(vertical = 12.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ColorDot(Color(c.color), 12.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(c.emoji, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (c.budgetCents > 0) "Budget ${Money.format(c.budgetCents, settings.currency)}/month" else "No budget",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                HorizontalDivider()
            }
        }
    }

    editing?.let { c ->
        var name by remember(c) { mutableStateOf(c.name) }
        var emoji by remember(c) { mutableStateOf(c.emoji) }
        var budget by remember(c) { mutableStateOf(if (c.budgetCents > 0) Money.toEditable(c.budgetCents, settings.currency) else "") }
        var keywords by remember(c) { mutableStateOf(c.keywords) }
        var color by remember(c) { mutableStateOf(c.color) }
        var confirmDelete by remember(c) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (c.id == 0L) "New category" else "Edit category") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(emoji, { emoji = it.take(8) }, label = { Text("Icon") }, singleLine = true, modifier = Modifier.width(80.dp))
                        OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(
                        budget, { budget = it }, label = { Text("Monthly budget (optional)") },
                        prefix = { Text(Money.symbol(settings.currency) + " ") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                    OutlinedTextField(
                        keywords, { keywords = it }, label = { Text("Auto-categorize keywords") },
                        supportingText = { Text("Comma separated, e.g. indomaret, alfamart") },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        palette.take(12).forEach { col ->
                            Surface(
                                shape = androidx.compose.foundation.shape.CircleShape,
                                color = Color(col),
                                border = if (col == color) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface) else null,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(20.dp)
                                    .clickable { color = col },
                            ) {}
                        }
                    }
                    if (c.id != 0L) {
                        TextButton(onClick = { confirmDelete = true }) { Text("Delete category", color = MaterialTheme.colorScheme.error) }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank()) {
                        val updated = c.copy(
                            name = name.trim(), emoji = emoji.ifBlank { "🏷️" }, color = color,
                            budgetCents = Money.parseToCents(budget) ?: 0L, keywords = keywords.trim(),
                        )
                        scope.launch { container.repo.saveCategory(updated) }
                        editing = null
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
        if (confirmDelete) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text("Delete “${c.name}”?") },
                text = { Text("Transactions in this category will move to the “Needs tagging” inbox.") },
                confirmButton = {
                    TextButton(onClick = {
                        scope.launch { container.repo.deleteCategory(c) }
                        confirmDelete = false
                        editing = null
                    }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
            )
        }
    }
}

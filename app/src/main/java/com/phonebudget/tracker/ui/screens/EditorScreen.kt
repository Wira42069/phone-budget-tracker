@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.phonebudget.tracker.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.phonebudget.tracker.AppContainer
import com.phonebudget.tracker.data.AppSettings
import com.phonebudget.tracker.data.TransactionEntity
import com.phonebudget.tracker.data.TxSource
import com.phonebudget.tracker.data.TxType
import com.phonebudget.tracker.data.receiptFile
import com.phonebudget.tracker.domain.Categorizer
import com.phonebudget.tracker.domain.Money
import com.phonebudget.tracker.ui.components.dateTimeFormat
import com.phonebudget.tracker.ui.components.toLocalDateTime
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

@Composable
fun EditorScreen(
    container: AppContainer,
    id: Long,
    onBack: () -> Unit,
    onOpenImage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cats by container.repo.categories.collectAsStateWithLifecycle(emptyList())
    val allTx by container.repo.transactions.collectAsStateWithLifecycle(emptyList())
    val settings by container.prefs.settings.collectAsStateWithLifecycle(AppSettings())

    var loaded by remember { mutableStateOf(false) }
    var original by remember { mutableStateOf<TransactionEntity?>(null) }
    var amountText by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(TxType.EXPENSE) }
    var merchant by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var categoryId by remember { mutableStateOf<Long?>(null) }
    val tags = remember { mutableStateListOf<String>() }
    var tagInput by remember { mutableStateOf("") }
    var timestamp by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var rememberRule by remember { mutableStateOf(true) }
    var showOcr by remember { mutableStateOf(false) }
    var showDate by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var amountError by remember { mutableStateOf(false) }

    LaunchedEffect(id) {
        val tx = if (id != 0L) container.repo.get(id) else null
        val s = container.prefs.current()
        original = tx
        currency = tx?.currency ?: s.currency
        amountText = tx?.takeIf { it.amountCents > 0 }?.let { Money.toEditable(it.amountCents, it.currency) }.orEmpty()
        type = tx?.type ?: TxType.EXPENSE
        merchant = tx?.merchant.orEmpty()
        description = tx?.description.orEmpty()
        categoryId = tx?.categoryId
        tags.clear(); tags.addAll(Categorizer.splitTags(tx?.tags.orEmpty()))
        timestamp = tx?.timestamp ?: System.currentTimeMillis()
        loaded = true
    }

    val tagSuggestions = remember(allTx, tags.toList()) {
        allTx.flatMap { Categorizer.splitTags(it.tags) }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }.filter { it !in tags }.take(8)
    }
    // Suggest descriptions previously used for the same recipient.
    val descriptionSuggestions = remember(allTx, merchant) {
        val key = Categorizer.normalizeKey(merchant)
        if (key.isEmpty()) emptyList() else allTx.asSequence()
            .filter { it.id != id && Categorizer.normalizeKey(it.merchant) == key && it.description.isNotBlank() }
            .map { it.description }.distinct().take(4).toList()
    }

    fun addTag(raw: String) {
        raw.split(',', ' ').map(Categorizer::normalizeTag).filter { it.isNotEmpty() && it !in tags }.forEach { tags += it }
        tagInput = ""
    }

    fun save() {
        if (tagInput.isNotBlank()) addTag(tagInput)
        val cents = Money.parseToCents(amountText)
        if (cents == null || cents <= 0) {
            amountError = true
            return
        }
        val base = original ?: TransactionEntity(
            amountCents = 0, currency = currency, kind = "MANUAL", timestamp = timestamp,
            source = TxSource.MANUAL, needsReview = false,
        )
        val updated = base.copy(
            amountCents = cents,
            currency = currency,
            type = type,
            merchant = merchant.trim(),
            description = description.trim(),
            categoryId = categoryId,
            tags = Categorizer.joinTags(tags),
            timestamp = timestamp,
        )
        scope.launch {
            container.repo.save(updated, rememberRule = rememberRule)
            onBack()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (id == 0L) "Add transaction" else "Review & tag") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (original != null) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete") }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Button(
                    onClick = { save() },
                    enabled = loaded,
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(16.dp)
                        .height(52.dp),
                ) { Text("Save", style = MaterialTheme.typography.titleMedium) }
            }
        },
    ) { p ->
        if (!loaded) {
            Box(Modifier.padding(p).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        val tx = original
        Column(
            Modifier
                .padding(p)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val file = receiptFile(context, tx?.imagePath)
            if (tx?.imagePath != null && file?.exists() == true) {
                AsyncImage(
                    model = file,
                    contentDescription = "Receipt screenshot. Tap to zoom.",
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                        .clip(MaterialTheme.shapes.large)
                        .clickable { onOpenImage(tx.imagePath) },
                )
                Text(
                    "Tap the screenshot to zoom" + if (tx.confidence in 0.01f..0.6f) " · amount auto-read with low confidence, please check" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = type == TxType.EXPENSE,
                    onClick = { type = TxType.EXPENSE },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                ) { Text("Spent") }
                SegmentedButton(
                    selected = type == TxType.INCOME,
                    onClick = { type = TxType.INCOME },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                ) { Text("Received") }
            }

            OutlinedTextField(
                value = amountText,
                onValueChange = { amountText = it; amountError = false },
                label = { Text("Amount") },
                prefix = { Text(Money.symbol(currency) + " ") },
                isError = amountError,
                supportingText = { if (amountError) Text("Enter an amount") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                singleLine = true,
                textStyle = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = merchant,
                onValueChange = { merchant = it },
                label = { Text(if (type == TxType.INCOME) "From" else "Paid to (store or person)") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Column {
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("What was this for?") },
                    placeholder = { Text("e.g. Split dinner, rent for December") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (descriptionSuggestions.isNotEmpty() && description.isBlank()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                        descriptionSuggestions.forEach { s ->
                            FilterChip(selected = false, onClick = { description = s }, label = { Text(s) })
                        }
                    }
                }
            }

            Text("Category", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                cats.forEach { c ->
                    FilterChip(
                        selected = categoryId == c.id,
                        onClick = { categoryId = if (categoryId == c.id) null else c.id },
                        label = { Text("${c.emoji} ${c.name}") },
                    )
                }
            }

            Text("Tags", style = MaterialTheme.typography.titleSmall)
            if (tags.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    tags.toList().forEach { t ->
                        InputChip(
                            selected = true,
                            onClick = { tags.remove(t) },
                            label = { Text("#$t") },
                            trailingIcon = { Icon(Icons.Filled.Close, "Remove", Modifier.size(16.dp)) },
                        )
                    }
                }
            }
            OutlinedTextField(
                value = tagInput,
                onValueChange = {
                    if (it.endsWith(",") || it.endsWith(" ")) addTag(it) else tagInput = it
                },
                label = { Text("Add tag") },
                placeholder = { Text("friends, work, reimbursable…") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { addTag(tagInput) }),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (tagSuggestions.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    tagSuggestions.forEach { s -> FilterChip(selected = false, onClick = { addTag(s) }, label = { Text("#$s") }) }
                }
            }

            OutlinedButton(onClick = { showDate = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.DateRange, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(timestamp.toLocalDateTime().format(dateTimeFormat))
            }

            if (merchant.isNotBlank() && categoryId != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { rememberRule = !rememberRule },
                ) {
                    Checkbox(checked = rememberRule, onCheckedChange = { rememberRule = it })
                    Text(
                        "Always use this category & tags for “${merchant.trim()}”",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            if (!tx?.ocrText.isNullOrBlank()) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { showOcr = !showOcr }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Text read from screenshot", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                            Icon(if (showOcr) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null)
                        }
                        AnimatedVisibility(showOcr) {
                            Text(
                                tx?.ocrText.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showDate) {
        val zone = ZoneId.systemDefault()
        val current = timestamp.toLocalDateTime()
        val state = rememberDatePickerState(
            initialSelectedDateMillis = current.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { showDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { utc ->
                        val date = Instant.ofEpochMilli(utc).atZone(ZoneOffset.UTC).toLocalDate()
                        timestamp = date.atTime(current.toLocalTime()).atZone(zone).toInstant().toEpochMilli()
                    }
                    showDate = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showDate = false }) { Text("Cancel") } },
        ) { DatePicker(state = state) }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete transaction?") },
            text = { Text("The transaction and its saved screenshot will be removed from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    original?.let { tx -> scope.launch { container.repo.delete(tx); onBack() } }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

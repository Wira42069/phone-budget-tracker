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
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phonebudget.tracker.AppContainer
import com.phonebudget.tracker.data.AppSettings
import com.phonebudget.tracker.data.TransactionEntity
import com.phonebudget.tracker.data.TxSource
import com.phonebudget.tracker.data.SourceImageEntity
import com.phonebudget.tracker.domain.Categorizer
import com.phonebudget.tracker.domain.Money
import com.phonebudget.tracker.domain.NBox
import com.phonebudget.tracker.domain.TxTypes
import com.phonebudget.tracker.ui.components.ScreenshotPane
import com.phonebudget.tracker.ui.components.shortDateFormat
import com.phonebudget.tracker.ui.components.toLocalDateTime
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@Composable
fun EditorScreen(
    container: AppContainer,
    id: Long,
    onBack: () -> Unit,
    onOpenImage: (Long) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val cats by container.repo.categories.collectAsStateWithLifecycle(emptyList())
    val allTx by container.repo.transactions.collectAsStateWithLifecycle(emptyList())
    val settings by container.prefs.settings.collectAsStateWithLifecycle(AppSettings())

    var loaded by remember { mutableStateOf(false) }
    var original by remember { mutableStateOf<TransactionEntity?>(null) }
    var amountText by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(TxTypes.EXPENSE) }
    var image by remember { mutableStateOf<SourceImageEntity?>(null) }
    var details by remember { mutableStateOf("") }
    var merchant by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var categoryId by remember { mutableStateOf<Long?>(null) }
    val tags = remember { mutableStateListOf<String>() }
    var tagInput by remember { mutableStateOf("") }
    var timestamp by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var rememberRule by remember { mutableStateOf(true) }
    var showOcr by remember { mutableStateOf(false) }
    var showDate by remember { mutableStateOf(false) }
    var showTime by remember { mutableStateOf(false) }
    var showCurrencyMenu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var amountError by remember { mutableStateOf(false) }

    LaunchedEffect(id) {
        val tx = if (id != 0L) container.repo.get(id) else null
        if (id != 0L && tx == null) {
            onBack()
            return@LaunchedEffect
        }
        val s = container.prefs.current()
        original = tx
        currency = tx?.currency ?: s.currency
        amountText = tx?.takeIf { it.amountCents > 0 }?.let { Money.toEditable(it.amountCents, it.currency) }.orEmpty()
        type = tx?.type ?: TxTypes.EXPENSE
        details = tx?.details.orEmpty()
        image = container.repo.image(tx?.sourceImageId)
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
            amountCents = 0, currency = currency, type = type, timestamp = timestamp,
            source = TxSource.MANUAL, needsReview = false,
        )
        val updated = base.copy(
            amountCents = cents,
            currency = currency,
            type = type,
            merchant = merchant.trim(),
            description = description.trim(),
            details = details.trim(),
            categoryId = if (type == TxTypes.OWN_TRANSFER) null else categoryId,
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
                title = {
                    Text(
                        when {
                            id == 0L -> "Add transaction"
                            original?.needsReview == true -> "Review & tag"
                            else -> "Edit transaction"
                        },
                    )
                },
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
                ) { Text(if (original == null) "Save" else "Save changes", style = MaterialTheme.typography.titleMedium) }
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
            val img = image
            if (img != null && tx != null) {
                ScreenshotPane(
                    imageName = img.fileName,
                    imageWidth = img.width,
                    imageHeight = img.height,
                    box = NBox.decode(tx.box),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .clip(MaterialTheme.shapes.large),
                )
                TextButton(onClick = { onOpenImage(tx.id) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                    Text(
                        "Open full screenshot" + if (tx.confidence in 0.01f..0.6f) " · read with low confidence, please check" else "",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }

            TypeSelector(type) { type = it }
            Text(
                typeHint(type, settings.includeFeesInBudget),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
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
                    modifier = Modifier.weight(1f),
                )
                Box(Modifier.padding(top = 8.dp)) {
                    OutlinedButton(
                        onClick = { showCurrencyMenu = true },
                        modifier = Modifier.height(56.dp),
                        shape = MaterialTheme.shapes.extraSmall,
                    ) {
                        Text(currency, style = MaterialTheme.typography.titleSmall)
                        Icon(Icons.Filled.ArrowDropDown, "Currency")
                    }
                    DropdownMenu(expanded = showCurrencyMenu, onDismissRequest = { showCurrencyMenu = false }) {
                        Money.supportedCurrencies.forEach { code ->
                            DropdownMenuItem(
                                text = { Text("$code (${Money.symbol(code)})") },
                                onClick = {
                                    currency = code
                                    showCurrencyMenu = false
                                },
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = merchant,
                onValueChange = { merchant = it },
                label = { Text(if (type == TxTypes.INCOME) "From" else if (type == TxTypes.OWN_TRANSFER) "To account / wallet" else "Paid to (store or person)") },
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

            if (type != TxTypes.OWN_TRANSFER) {
                Text("Category", style = MaterialTheme.typography.titleSmall)
                CategoryChips(cats, categoryId) { categoryId = it }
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

            val localDt = timestamp.toLocalDateTime()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { showDate = true }, modifier = Modifier.weight(1.3f)) {
                    Icon(Icons.Filled.DateRange, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(localDt.format(shortDateFormat))
                }
                OutlinedButton(onClick = { showTime = true }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.AccessTime, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(localDt.format(DateTimeFormatter.ofPattern("HH:mm")))
                }
            }

            if (merchant.isNotBlank() && categoryId != null && type == TxTypes.EXPENSE) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { rememberRule = !rememberRule },
                ) {
                    Checkbox(checked = rememberRule, onCheckedChange = { rememberRule = it })
                    Text(
                        "Remember for “${merchant.trim()}” (category, type & tags)",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { showOcr = !showOcr }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (details.isBlank()) "Details (reference no., notes)" else "Details",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(if (showOcr) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null)
                    }
                    AnimatedVisibility(showOcr) {
                        OutlinedTextField(
                            value = details,
                            onValueChange = { details = it },
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                        )
                    }
                }
            }

            if (original != null) {
                OutlinedButton(
                    onClick = { confirmDelete = true },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.Delete, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Delete transaction")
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

    if (showTime) {
        val zone = ZoneId.systemDefault()
        val current = timestamp.toLocalDateTime()
        val timeState = rememberTimePickerState(
            initialHour = current.hour,
            initialMinute = current.minute,
            is24Hour = true,
        )
        AlertDialog(
            onDismissRequest = { showTime = false },
            title = { Text("Select time") },
            text = { TimePicker(state = timeState) },
            confirmButton = {
                TextButton(onClick = {
                    val newTime = LocalTime.of(timeState.hour, timeState.minute)
                    timestamp = current.toLocalDate().atTime(newTime).atZone(zone).toInstant().toEpochMilli()
                    showTime = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showTime = false }) { Text("Cancel") } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete transaction?") },
            text = { Text("This transaction will be removed. The screenshot is deleted too once no other transaction uses it.") },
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

/** Expense / Fee / Income / Own transfer. */
@Composable
fun TypeSelector(type: String, onChange: (String) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        TxTypes.all.forEachIndexed { i, t ->
            SegmentedButton(
                selected = type == t,
                onClick = { onChange(t) },
                shape = SegmentedButtonDefaults.itemShape(i, TxTypes.all.size),
                icon = {},
            ) {
                Text(
                    when (t) {
                        TxTypes.OWN_TRANSFER -> "Own"
                        else -> TxTypes.label(t)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                )
            }
        }
    }
}

fun typeHint(type: String, includeFees: Boolean) = when (type) {
    TxTypes.FEE -> if (includeFees) "Bank / admin fee. Counted in your spending (change in Settings)." else "Bank / admin fee. Not counted in your spending (change in Settings)."
    TxTypes.INCOME -> "Money received. Not counted as spending."
    TxTypes.OWN_TRANSFER -> "Moving your own money (e-wallet top-up, savings). Never counted as spending."
    else -> "Counted in your spending."
}

@Composable
fun CategoryChips(cats: List<com.phonebudget.tracker.data.CategoryEntity>, selected: Long?, onChange: (Long?) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
        cats.forEach { c ->
            FilterChip(
                selected = selected == c.id,
                onClick = { onChange(if (selected == c.id) null else c.id) },
                label = { Text("${c.emoji} ${c.name}") },
            )
        }
    }
}

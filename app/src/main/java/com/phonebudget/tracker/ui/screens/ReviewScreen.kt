@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.phonebudget.tracker.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phonebudget.tracker.AppContainer
import com.phonebudget.tracker.data.AppSettings
import com.phonebudget.tracker.data.CategoryEntity
import com.phonebudget.tracker.domain.Money
import com.phonebudget.tracker.domain.ParseMode
import com.phonebudget.tracker.domain.TxTypes
import com.phonebudget.tracker.ingest.DraftTx
import com.phonebudget.tracker.ingest.ImportSession
import com.phonebudget.tracker.ui.components.ScreenshotPane
import com.phonebudget.tracker.ui.components.TypePill
import com.phonebudget.tracker.ui.components.dayFormat
import com.phonebudget.tracker.ui.components.shortDateFormat
import com.phonebudget.tracker.ui.components.toLocalDate
import com.phonebudget.tracker.ui.components.toLocalDateTime
import com.phonebudget.tracker.ui.components.typeEmoji
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Batch Review & Tag: every transaction read from the pasted screenshot, with the screenshot on
 * top (the selected row is highlighted). Nothing is saved until "Save N transactions".
 */
@Composable
fun ReviewScreen(container: AppContainer, onDone: () -> Unit) {
    val pending by container.importer.pending.collectAsStateWithLifecycle()
    val session = pending.firstOrNull()
    LaunchedEffect(session == null) { if (session == null) onDone() }
    session ?: return
    // key() resets all row state when moving on to the next screenshot.
    androidx.compose.runtime.key(session.id) {
        ReviewSession(container, session, index = 1, total = pending.size)
    }
}

@Composable
private fun ReviewSession(container: AppContainer, session: ImportSession, index: Int, total: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cats by container.repo.categories.collectAsStateWithLifecycle(emptyList())
    val settings by container.prefs.settings.collectAsStateWithLifecycle(AppSettings())
    val drafts = session.drafts
    val mode by session.mode
    var selectedKey by remember { mutableStateOf(drafts.firstOrNull()?.key) }
    var expandedKey by remember { mutableStateOf<Int?>(null) }
    var rememberRules by remember { mutableStateOf(true) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var reparsing by remember { mutableStateOf(false) }
    var dateFor by remember { mutableStateOf<Int?>(null) }
    var showErrors by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    BackHandler { confirmDiscard = true }

    fun update(key: Int, f: (DraftTx) -> DraftTx) {
        val i = drafts.indexOfFirst { it.key == key }
        if (i >= 0) drafts[i] = f(drafts[i])
    }

    fun remove(key: Int) {
        drafts.removeAll { it.key == key }
        for (i in drafts.indices) if (drafts[i].parentKey == key) drafts[i] = drafts[i].copy(parentKey = null)
        if (selectedKey == key) selectedKey = drafts.firstOrNull()?.key
    }

    /** Merges a row into the one above it (OCR split one transaction into two). */
    fun mergeUp(key: Int) {
        val i = drafts.indexOfFirst { it.key == key }
        if (i <= 0) return
        val a = drafts[i - 1]
        val b = drafts[i]
        val sum = (a.amountCents ?: 0) + (b.amountCents ?: 0)
        drafts[i - 1] = a.copy(
            amountText = if (sum > 0) Money.toEditable(sum, a.currency) else a.amountText,
            merchant = a.merchant.ifBlank { b.merchant },
            description = a.description.ifBlank { b.description },
            details = listOf(a.details, b.details).filter { it.isNotBlank() }.joinToString("\n"),
            box = when {
                a.box != null && b.box != null -> a.box.union(b.box)
                else -> a.box ?: b.box
            },
            possibleDuplicate = a.possibleDuplicate && b.possibleDuplicate,
        )
        drafts.removeAt(i)
        for (j in drafts.indices) if (drafts[j].parentKey == b.key) drafts[j] = drafts[j].copy(parentKey = a.key)
        selectedKey = a.key
        expandedKey = a.key
    }

    fun reparse(m: ParseMode) {
        if (m == mode || reparsing) return
        reparsing = true
        scope.launch {
            container.importer.reparse(session, m)
            selectedKey = session.drafts.firstOrNull()?.key
            expandedKey = null
            reparsing = false
        }
    }

    val included = drafts.filter { it.include }
    val missingAmount = included.any { it.amountCents == null }
    val currency = included.firstOrNull()?.currency ?: settings.currency
    val spending = included.filter { it.currency == currency && TxTypes.isSpending(it.type, settings.includeFeesInBudget) }
        .sumOf { it.amountCents ?: 0 }

    fun save() {
        if (missingAmount) {
            showErrors = true
            Toast.makeText(context, "Some ticked rows have no amount. Fill them in or untick them.", Toast.LENGTH_LONG).show()
            return
        }
        saving = true
        scope.launch {
            try {
                val n = container.importer.commit(session, rememberRules)
                Toast.makeText(context, if (n == 0) "Nothing saved" else "Saved $n transaction${if (n == 1) "" else "s"}", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                saving = false
                Toast.makeText(context, "Couldn't save: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Review & tag", fontWeight = FontWeight.SemiBold)
                        if (total > 1) Text("Screenshot $index of $total", style = MaterialTheme.typography.labelMedium)
                    }
                },
                navigationIcon = { IconButton(onClick = { confirmDiscard = true }) { Icon(Icons.Filled.Close, "Discard") } },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(
                    Modifier
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { rememberRules = !rememberRules },
                    ) {
                        Checkbox(checked = rememberRules, onCheckedChange = { rememberRules = it })
                        Text("Remember categories for these recipients", style = MaterialTheme.typography.bodySmall)
                    }
                    Button(
                        onClick = { save() },
                        enabled = !saving && !reparsing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                    ) {
                        Text(
                            when {
                                included.isEmpty() -> "Save nothing & close"
                                else -> "Save ${included.size} transaction${if (included.size == 1) "" else "s"}" +
                                    if (spending > 0) " · ${Money.format(spending, currency)}" else ""
                            },
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
    ) { p ->
        BoxWithConstraints(Modifier.padding(p).fillMaxSize()) {
            val paneHeight = maxHeight * 0.36f
            Column(Modifier.fillMaxSize()) {
                ScreenshotPane(
                    imageName = session.imageName,
                    imageWidth = session.width,
                    imageHeight = session.height,
                    box = drafts.firstOrNull { it.key == selectedKey }?.box,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(paneHeight),
                )
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Read as", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            FilterChip(
                                selected = mode == ParseMode.MULTI_LIST,
                                onClick = { reparse(ParseMode.MULTI_LIST) },
                                label = { Text("List of transactions") },
                            )
                            FilterChip(
                                selected = mode == ParseMode.SINGLE_RECEIPT,
                                onClick = { reparse(ParseMode.SINGLE_RECEIPT) },
                                label = { Text("One receipt") },
                            )
                        }
                    }
                    session.duplicateOf?.let { dup ->
                        item {
                            Notice(
                                "You already imported this exact screenshot on " +
                                    dup.importedAt.toLocalDate().format(shortDateFormat) + ". Rows that match saved transactions are unticked.",
                            )
                        }
                    }
                    if (drafts.isEmpty()) {
                        item {
                            Notice(
                                if (reparsing) "Reading…" else "No amounts found in this screenshot. Try “One receipt”, or add the transaction yourself.",
                            )
                        }
                    }
                    itemsIndexed(drafts, key = { _, d -> d.key }) { i, d ->
                        DraftCard(
                            d = d,
                            index = i,
                            cats = cats,
                            selected = d.key == selectedKey,
                            expanded = d.key == expandedKey,
                            showErrors = showErrors,
                            includeFees = settings.includeFeesInBudget,
                            isChild = d.parentKey != null && drafts.any { it.key == d.parentKey },
                            onSelect = {
                                selectedKey = d.key
                                expandedKey = if (expandedKey == d.key) null else d.key
                            },
                            onChange = { f -> update(d.key, f) },
                            onRemove = { remove(d.key) },
                            onMergeUp = if (i > 0) ({ mergeUp(d.key) }) else null,
                            onPickDate = { dateFor = d.key },
                        )
                    }
                    item {
                        OutlinedButton(
                            onClick = {
                                val d = container.importer.blankDraft(session, settings.currency)
                                drafts.add(d)
                                selectedKey = d.key
                                expandedKey = d.key
                                scope.launch { listState.animateScrollToItem(drafts.size + 1) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Add a row the app missed")
                        }
                    }
                }
            }
        }
    }

    dateFor?.let { key ->
        val d = drafts.firstOrNull { it.key == key }
        if (d == null) {
            dateFor = null
        } else {
            DateDialog(d.timestamp, onDismiss = { dateFor = null }) { ts ->
                update(key) { it.copy(timestamp = ts) }
                dateFor = null
            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard this screenshot?") },
            text = { Text("Nothing from it will be saved, and the copy kept for review is deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    container.importer.discard(session)
                }) { Text("Discard", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep reviewing") } },
        )
    }
}

@Composable
private fun Notice(text: String) {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.medium) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
        )
    }
}

@Composable
private fun DraftCard(
    d: DraftTx,
    index: Int,
    cats: List<CategoryEntity>,
    selected: Boolean,
    expanded: Boolean,
    showErrors: Boolean,
    includeFees: Boolean,
    isChild: Boolean,
    onSelect: () -> Unit,
    onChange: ((DraftTx) -> DraftTx) -> Unit,
    onRemove: () -> Unit,
    onMergeUp: (() -> Unit)?,
    onPickDate: () -> Unit,
) {
    val cat = d.categoryId?.let { id -> cats.firstOrNull { it.id == id } }
    var typeMenu by remember { mutableStateOf(false) }
    val amountMissing = d.include && d.amountCents == null
    Surface(
        color = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = MaterialTheme.shapes.large,
        border = when {
            showErrors && amountMissing -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.error)
            selected -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
            else -> null
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (isChild) 20.dp else 0.dp),
    ) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onSelect)
                    .padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = d.include, onCheckedChange = { on -> onChange { it.copy(include = on) } })
                Column(Modifier.weight(1f)) {
                    Text(
                        when {
                            d.merchant.isNotBlank() -> d.merchant
                            d.type == TxTypes.FEE -> "Fee"
                            else -> "Row ${index + 1}"
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box {
                            TypePill(d.type, onClick = { typeMenu = true })
                            DropdownMenu(expanded = typeMenu, onDismissRequest = { typeMenu = false }) {
                                TxTypes.all.forEach { t ->
                                    DropdownMenuItem(
                                        text = { Text("${typeEmoji(t)}  ${TxTypes.label(t)}") },
                                        onClick = {
                                            typeMenu = false
                                            onChange { it.copy(type = t, categoryId = if (t == TxTypes.OWN_TRANSFER) null else it.categoryId) }
                                        },
                                    )
                                }
                            }
                        }
                        Text(
                            d.timestamp.toLocalDate().format(dayFormat) + (cat?.let { " · ${it.emoji} ${it.name}" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (d.possibleDuplicate) {
                        Text(
                            "Looks already saved, unticked",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    } else if (d.type == TxTypes.EXPENSE && cat == null) {
                        Text("Pick a category", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                    } else if (d.isPersonTransfer && d.description.isBlank() && !d.ruleMatched && d.type == TxTypes.EXPENSE) {
                        Text("What was it for?", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    d.amountCents?.let { (if (d.type == TxTypes.INCOME) "+" else "") + Money.format(it, d.currency) } ?: "No amount",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = when {
                        d.amountCents == null -> MaterialTheme.colorScheme.error
                        !d.include -> MaterialTheme.colorScheme.outline
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
            }
            AnimatedVisibility(expanded) {
                Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HorizontalDivider()
                    TypeSelector(d.type) { t -> onChange { it.copy(type = t, categoryId = if (t == TxTypes.OWN_TRANSFER) null else it.categoryId) } }
                    Text(typeHint(d.type, includeFees), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = d.amountText,
                            onValueChange = { v -> onChange { it.copy(amountText = v) } },
                            label = { Text("Amount") },
                            prefix = { Text(Money.symbol(d.currency) + " ") },
                            isError = amountMissing,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = onPickDate, contentPadding = PaddingValues(horizontal = 12.dp)) {
                            Icon(Icons.Filled.DateRange, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(d.timestamp.toLocalDate().format(shortDateFormat), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    OutlinedTextField(
                        value = d.merchant,
                        onValueChange = { v -> onChange { it.copy(merchant = v) } },
                        label = { Text(if (d.type == TxTypes.INCOME) "From" else "Paid to (store or person)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = d.description,
                        onValueChange = { v -> onChange { it.copy(description = v) } },
                        label = { Text("What was this for?") },
                        placeholder = { Text("e.g. Split dinner, rent for December") },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (d.type != TxTypes.OWN_TRANSFER) {
                        CategoryChips(cats, d.categoryId) { id -> onChange { it.copy(categoryId = id) } }
                    }
                    OutlinedTextField(
                        value = d.tags,
                        onValueChange = { v -> onChange { it.copy(tags = v) } },
                        label = { Text("Tags (comma separated)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (d.details.isNotBlank()) {
                        Text(
                            d.details,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (onMergeUp != null) {
                            TextButton(onClick = onMergeUp) {
                                Icon(Icons.Filled.MergeType, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Merge with row above")
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onRemove) {
                            Icon(Icons.Filled.Delete, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.width(6.dp))
                            Text("Remove", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DateDialog(timestamp: Long, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    val zone = ZoneId.systemDefault()
    val current = timestamp.toLocalDateTime()
    val state = rememberDatePickerState(
        initialSelectedDateMillis = current.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                val utc = state.selectedDateMillis
                if (utc == null) onDismiss() else {
                    val date = Instant.ofEpochMilli(utc).atZone(ZoneOffset.UTC).toLocalDate()
                    onPick(date.atTime(current.toLocalTime()).atZone(zone).toInstant().toEpochMilli())
                }
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { DatePicker(state = state) }
}

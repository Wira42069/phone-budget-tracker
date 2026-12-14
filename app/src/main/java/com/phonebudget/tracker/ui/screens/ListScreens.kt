@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
)

package com.phonebudget.tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phonebudget.tracker.AppContainer
import com.phonebudget.tracker.data.CategoryEntity
import com.phonebudget.tracker.data.SourceImageEntity
import com.phonebudget.tracker.data.TransactionEntity
import com.phonebudget.tracker.domain.Categorizer
import com.phonebudget.tracker.domain.Money
import com.phonebudget.tracker.domain.NBox
import com.phonebudget.tracker.domain.TxTypes
import com.phonebudget.tracker.ui.components.AmountText
import com.phonebudget.tracker.ui.components.EmptyState
import com.phonebudget.tracker.ui.components.ScreenshotPane
import com.phonebudget.tracker.ui.components.TransactionRow
import com.phonebudget.tracker.ui.components.TxIcon
import com.phonebudget.tracker.ui.components.dateTimeFormat
import com.phonebudget.tracker.ui.components.dayFormat
import com.phonebudget.tracker.ui.components.title
import com.phonebudget.tracker.ui.components.toLocalDate
import com.phonebudget.tracker.ui.components.toLocalDateTime
import kotlinx.coroutines.launch

@Composable
fun InboxScreen(container: AppContainer, onOpenTx: (Long) -> Unit) {
    val scope = rememberCoroutineScope()
    val items by container.repo.needsReview.collectAsStateWithLifecycle(emptyList())
    val cats by container.repo.categories.collectAsStateWithLifecycle(emptyList())
    val catById = remember(cats) { cats.associateBy { it.id } }

    var selectMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<Long>()) }
    var deleteTargets by remember { mutableStateOf<List<TransactionEntity>>(emptyList()) }
    var showBulkCategory by remember { mutableStateOf(false) }

    LaunchedEffect(items) {
        val valid = items.mapTo(HashSet()) { it.id }
        val pruned = selectedIds.filterTo(HashSet()) { it in valid }
        if (pruned.size != selectedIds.size) selectedIds = pruned
        if (items.isEmpty()) selectMode = false
    }

    fun exitSelection() {
        selectMode = false
        selectedIds = emptySet()
    }

    fun toggleSelect(id: Long) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    val selectedTxs = remember(items, selectedIds) { items.filter { it.id in selectedIds } }

    Scaffold(
        topBar = {
            if (selectMode) {
                TopAppBar(
                    navigationIcon = { IconButton(onClick = ::exitSelection) { Icon(Icons.Filled.Close, "Cancel selection") } },
                    title = { Text("${selectedIds.size} selected", fontWeight = FontWeight.SemiBold) },
                    actions = {
                        IconButton(onClick = {
                            selectedIds = if (selectedIds.size == items.size) emptySet() else items.mapTo(HashSet()) { it.id }
                        }) { Icon(Icons.Filled.SelectAll, "Select all") }
                        if (selectedIds.isNotEmpty()) {
                            IconButton(onClick = { showBulkCategory = true }) { Icon(Icons.Filled.Category, "Set category") }
                            IconButton(onClick = {
                                val ids = selectedIds.toList()
                                exitSelection()
                                scope.launch { container.repo.markReviewed(ids) }
                            }) { Icon(Icons.Filled.DoneAll, "Mark as tagged") }
                            IconButton(onClick = { deleteTargets = selectedTxs }) {
                                Icon(Icons.Filled.Delete, "Delete selected", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                )
            } else {
                TopAppBar(
                    title = { Text("Needs tagging", fontWeight = FontWeight.SemiBold) },
                    actions = {
                        if (items.isNotEmpty()) {
                            IconButton(onClick = { selectMode = true }) { Icon(Icons.Filled.Checklist, "Select transactions") }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                )
            }
        },
    ) { p ->
        if (items.isEmpty()) {
            Box(Modifier.padding(p).fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyState("🎉", "All caught up", "Transfers and payments that are missing a category or a “what was it for” show up here.")
            }
            return@Scaffold
        }
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = p.calculateTopPadding(), bottom = p.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(
                    "Tap one to edit or tag. Long-press to select multiple transactions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(items, key = { it.id }) { tx ->
                val cat = tx.categoryId?.let { catById[it] }
                val isSelected = tx.id in selectedIds
                var menuOpen by remember { mutableStateOf(false) }
                Surface(
                    color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                    else MaterialTheme.colorScheme.surfaceContainerLowest,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .combinedClickable(
                            onClick = { if (selectMode) toggleSelect(tx.id) else onOpenTx(tx.id) },
                            onLongClick = {
                                selectMode = true
                                toggleSelect(tx.id)
                            },
                        ),
                ) {
                    Row(
                        Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = if (selectMode) 12.dp else 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (selectMode) {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = { toggleSelect(tx.id) },
                                modifier = Modifier.size(36.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                        }
                        TxIcon(tx, cat)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                tx.merchant.ifBlank { "Unknown recipient" },
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                tx.timestamp.toLocalDateTime().format(dateTimeFormat),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(6.dp))
                            val missing = buildList {
                                if (tx.categoryId == null) add("category")
                                if (tx.description.isBlank()) add("what it was for")
                            }
                            if (missing.isNotEmpty()) {
                                Text(
                                    "Missing: " + missing.joinToString(", "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                        }
                        AmountText(tx)
                        if (!selectMode) {
                            Box {
                                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(36.dp)) {
                                    Icon(
                                        Icons.Filled.MoreVert,
                                        contentDescription = "Transaction actions",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text("Edit") },
                                        leadingIcon = { Icon(Icons.Filled.Edit, null) },
                                        onClick = {
                                            menuOpen = false
                                            onOpenTx(tx.id)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Mark as tagged") },
                                        leadingIcon = { Icon(Icons.Filled.DoneAll, null) },
                                        onClick = {
                                            menuOpen = false
                                            scope.launch { container.repo.markReviewed(listOf(tx.id)) }
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                        leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                        onClick = {
                                            menuOpen = false
                                            deleteTargets = listOf(tx)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showBulkCategory) {
        BulkCategoryDialog(
            cats = cats,
            count = selectedIds.size,
            onDismiss = { showBulkCategory = false },
            onSelect = { catId ->
                val ids = selectedIds.toList()
                showBulkCategory = false
                exitSelection()
                scope.launch { container.repo.updateCategory(ids, catId) }
            },
        )
    }

    if (deleteTargets.isNotEmpty()) {
        DeleteTransactionsDialog(
            txs = deleteTargets,
            onDismiss = { deleteTargets = emptyList() },
            onConfirm = {
                val list = deleteTargets
                deleteTargets = emptyList()
                if (selectMode) exitSelection()
                scope.launch { container.repo.deleteMany(list) }
            },
        )
    }
}

private val typeFilters = listOf(TxTypes.EXPENSE, TxTypes.FEE, TxTypes.INCOME, TxTypes.OWN_TRANSFER)

@Composable
fun TransactionsScreen(
    container: AppContainer,
    onOpenTx: (Long) -> Unit,
    onAddManual: () -> Unit,
    onPaste: () -> Unit,
    onPick: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val txs by container.repo.transactions.collectAsStateWithLifecycle(emptyList())
    val cats by container.repo.categories.collectAsStateWithLifecycle(emptyList())
    val catById = remember(cats) { cats.associateBy { it.id } }
    var query by rememberSaveable { mutableStateOf("") }
    var categoryFilter by rememberSaveable { mutableStateOf<Long?>(null) }
    var typeFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var untaggedOnly by rememberSaveable { mutableStateOf(false) }

    var selectMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<Long>()) }
    var deleteTargets by remember { mutableStateOf<List<TransactionEntity>>(emptyList()) }
    var showBulkCategory by remember { mutableStateOf(false) }
    var showBulkType by remember { mutableStateOf(false) }

    val filtered = remember(txs, query, categoryFilter, typeFilter, untaggedOnly, catById) {
        val q = query.trim().lowercase().removePrefix("#")
        txs.filter { t ->
            (categoryFilter == null || t.categoryId == categoryFilter) &&
                (typeFilter == null || t.type == typeFilter) &&
                (!untaggedOnly || t.needsReview) &&
                (q.isEmpty() || t.merchant.lowercase().contains(q) || t.description.lowercase().contains(q) ||
                    t.details.lowercase().contains(q) ||
                    Categorizer.splitTags(t.tags).any { it.contains(q) } ||
                    (t.categoryId?.let { catById[it]?.name?.lowercase()?.contains(q) } ?: false))
        }
    }
    val grouped = remember(filtered) { filtered.groupBy { it.timestamp.toLocalDate() } }
    val currency = filtered.firstOrNull()?.currency

    LaunchedEffect(txs) {
        val valid = txs.mapTo(HashSet()) { it.id }
        val pruned = selectedIds.filterTo(HashSet()) { it in valid }
        if (pruned.size != selectedIds.size) selectedIds = pruned
        if (txs.isEmpty()) selectMode = false
    }

    fun exitSelection() {
        selectMode = false
        selectedIds = emptySet()
    }

    fun toggleSelect(id: Long) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    val selectedTxs = remember(txs, selectedIds) { txs.filter { it.id in selectedIds } }

    Scaffold(
        topBar = {
            if (selectMode) {
                TopAppBar(
                    navigationIcon = { IconButton(onClick = ::exitSelection) { Icon(Icons.Filled.Close, "Cancel selection") } },
                    title = { Text("${selectedIds.size} selected", fontWeight = FontWeight.SemiBold) },
                    actions = {
                        IconButton(onClick = {
                            val visibleIds = filtered.mapTo(HashSet()) { it.id }
                            selectedIds = if (visibleIds.isNotEmpty() && visibleIds.all { it in selectedIds }) {
                                selectedIds - visibleIds
                            } else {
                                selectedIds + visibleIds
                            }
                        }) { Icon(Icons.Filled.SelectAll, "Select all") }
                        if (selectedIds.isNotEmpty()) {
                            IconButton(onClick = { showBulkCategory = true }) { Icon(Icons.Filled.Category, "Set category") }
                            IconButton(onClick = { showBulkType = true }) { Icon(Icons.Filled.SwapHoriz, "Change type") }
                            IconButton(onClick = { deleteTargets = selectedTxs }) {
                                Icon(Icons.Filled.Delete, "Delete selected", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                )
            } else {
                TopAppBar(
                    title = { Text("History", fontWeight = FontWeight.SemiBold) },
                    actions = {
                        if (filtered.isNotEmpty()) {
                            IconButton(onClick = { selectMode = true }) { Icon(Icons.Filled.Checklist, "Select transactions") }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                )
            }
        },
        floatingActionButton = {
            if (!selectMode) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SmallFloatingActionButton(onClick = onAddManual) { Icon(Icons.Filled.Create, "Type one in") }
                    SmallFloatingActionButton(onClick = onPick) { Icon(Icons.Filled.AddPhotoAlternate, "Pick a photo") }
                    ExtendedFloatingActionButton(
                        onClick = onPaste,
                        icon = { Icon(Icons.Filled.ContentPaste, null) },
                        text = { Text("Paste") },
                    )
                }
            }
        },
    ) { p ->
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = p.calculateTopPadding(), bottom = p.calculateBottomPadding() + 200.dp),
        ) {
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Search name, note or #tag") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, "Clear") }
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.large,
                )
                Spacer(Modifier.height(8.dp))
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(selected = untaggedOnly, onClick = { untaggedOnly = !untaggedOnly }, label = { Text("🏷️ Needs tagging") })
                    }
                    items(typeFilters) { t ->
                        FilterChip(
                            selected = typeFilter == t,
                            onClick = { typeFilter = if (typeFilter == t) null else t },
                            label = { Text(TxTypes.label(t)) },
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(cats, key = { it.id }) { c ->
                        FilterChip(
                            selected = categoryFilter == c.id,
                            onClick = { categoryFilter = if (categoryFilter == c.id) null else c.id },
                            label = { Text("${c.emoji} ${c.name}") },
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            if (filtered.isEmpty()) {
                item {
                    EmptyState(
                        "🧾",
                        if (txs.isEmpty()) "No transactions yet" else "Nothing matches",
                        if (txs.isEmpty()) "Copy a screenshot of your bank's transaction list and tap Paste." else "Try a different search or filter.",
                    )
                }
            }
            if (filtered.isNotEmpty() && (query.isNotBlank() || categoryFilter != null || typeFilter != null) && currency != null) {
                item {
                    val total = filtered.filter { it.currency == currency }.sumOf { it.amountCents }
                    Text(
                        "${filtered.size} transactions · ${Money.format(total, currency)}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            }
            grouped.forEach { (day, list) ->
                item(key = "h$day") {
                    Text(
                        day.format(dayFormat),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, top = 16.dp, bottom = 4.dp),
                    )
                }
                items(list, key = { it.id }) { tx ->
                    TransactionRow(
                        tx = tx,
                        category = tx.categoryId?.let { catById[it] },
                        onClick = { if (selectMode) toggleSelect(tx.id) else onOpenTx(tx.id) },
                        showDate = false,
                        indent = tx.parentId != null && list.any { it.id == tx.parentId },
                        selected = tx.id in selectedIds,
                        selectionMode = selectMode,
                        onLongClick = {
                            selectMode = true
                            toggleSelect(tx.id)
                        },
                        onDelete = { deleteTargets = listOf(tx) },
                    )
                }
            }
        }
    }

    if (showBulkCategory) {
        BulkCategoryDialog(
            cats = cats,
            count = selectedIds.size,
            onDismiss = { showBulkCategory = false },
            onSelect = { catId ->
                val ids = selectedIds.toList()
                showBulkCategory = false
                exitSelection()
                scope.launch { container.repo.updateCategory(ids, catId) }
            },
        )
    }

    if (showBulkType) {
        BulkTypeDialog(
            count = selectedIds.size,
            onDismiss = { showBulkType = false },
            onSelect = { type ->
                val ids = selectedIds.toList()
                showBulkType = false
                exitSelection()
                scope.launch { container.repo.updateType(ids, type) }
            },
        )
    }

    if (deleteTargets.isNotEmpty()) {
        DeleteTransactionsDialog(
            txs = deleteTargets,
            onDismiss = { deleteTargets = emptyList() },
            onConfirm = {
                val list = deleteTargets
                deleteTargets = emptyList()
                if (selectMode) exitSelection()
                scope.launch { container.repo.deleteMany(list) }
            },
        )
    }
}

@Composable
private fun DeleteTransactionsDialog(
    txs: List<TransactionEntity>,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val single = txs.singleOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (single != null) "Delete transaction?" else "Delete ${txs.size} transactions?") },
        text = {
            Text(
                if (single != null) {
                    "Remove “${single.title()}” (${Money.format(single.amountCents, single.currency)})? The screenshot is deleted too once no other transaction uses it."
                } else {
                    "These ${txs.size} transactions will be permanently removed. Any screenshots with no remaining transactions are deleted too."
                },
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("Delete", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun BulkCategoryDialog(
    cats: List<CategoryEntity>,
    count: Int,
    onDismiss: () -> Unit,
    onSelect: (Long?) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Set category ($count)") },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(null) }
                            .padding(vertical = 12.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("🏷️", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.width(12.dp))
                        Text("No category", style = MaterialTheme.typography.bodyLarge)
                    }
                }
                items(cats, key = { it.id }) { c ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(c.id) }
                            .padding(vertical = 12.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(c.emoji, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.width(12.dp))
                        Text(c.name, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun BulkTypeDialog(
    count: Int,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Change type ($count)") },
        text = {
            Column {
                TxTypes.all.forEach { t ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(t) }
                            .padding(vertical = 12.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(TxTypes.label(t), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Full-screen screenshot with the transaction's row highlighted. */
@Composable
fun ImageViewerScreen(container: AppContainer, txId: Long, onBack: () -> Unit) {
    var image by remember { mutableStateOf<SourceImageEntity?>(null) }
    var box by remember { mutableStateOf<NBox?>(null) }
    var label by remember { mutableStateOf("") }
    LaunchedEffect(txId) {
        val tx = container.repo.get(txId) ?: return@LaunchedEffect
        image = container.repo.image(tx.sourceImageId)
        box = tx.box?.let { NBox.decode(it) }
        label = tx.title() + " · " + Money.format(tx.amountCents, tx.currency)
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        image?.let { img ->
            ScreenshotPane(img.fileName, img.width, img.height, box, Modifier.fillMaxSize(), background = Color.Black)
        }
        Row(Modifier.statusBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
            Text(label, color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

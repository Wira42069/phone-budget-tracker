@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.phonebudget.tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phonebudget.tracker.AppContainer
import com.phonebudget.tracker.data.SourceImageEntity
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

@Composable
fun InboxScreen(container: AppContainer, onOpenTx: (Long) -> Unit) {
    val items by container.repo.needsReview.collectAsStateWithLifecycle(emptyList())
    val cats by container.repo.categories.collectAsStateWithLifecycle(emptyList())
    val catById = remember(cats) { cats.associateBy { it.id } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Needs tagging", fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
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
                    "Tap one to add what it was for. Tick “remember” and the same recipient is filled in automatically next time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(items, key = { it.id }) { tx ->
                val cat = tx.categoryId?.let { catById[it] }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenTx(tx.id) },
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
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
                    }
                }
            }
        }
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
    val txs by container.repo.transactions.collectAsStateWithLifecycle(emptyList())
    val cats by container.repo.categories.collectAsStateWithLifecycle(emptyList())
    val catById = remember(cats) { cats.associateBy { it.id } }
    var query by rememberSaveable { mutableStateOf("") }
    var categoryFilter by rememberSaveable { mutableStateOf<Long?>(null) }
    var typeFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var untaggedOnly by rememberSaveable { mutableStateOf(false) }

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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("History", fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallFloatingActionButton(onClick = onAddManual) { Icon(Icons.Filled.Create, "Type one in") }
                SmallFloatingActionButton(onClick = onPick) { Icon(Icons.Filled.AddPhotoAlternate, "Pick a photo") }
                ExtendedFloatingActionButton(
                    onClick = onPaste,
                    icon = { Icon(Icons.Filled.ContentPaste, null) },
                    text = { Text("Paste") },
                )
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
                        tx, tx.categoryId?.let { catById[it] }, onClick = { onOpenTx(tx.id) }, showDate = false,
                        indent = tx.parentId != null && list.any { it.id == tx.parentId },
                    )
                }
            }
        }
    }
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

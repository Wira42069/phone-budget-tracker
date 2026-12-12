@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.phonebudget.tracker.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phonebudget.tracker.AppContainer
import com.phonebudget.tracker.data.TxSource
import com.phonebudget.tracker.data.TxType
import com.phonebudget.tracker.data.receiptFile
import com.phonebudget.tracker.domain.Categorizer
import com.phonebudget.tracker.domain.Money
import com.phonebudget.tracker.ui.components.AmountText
import com.phonebudget.tracker.ui.components.EmptyState
import com.phonebudget.tracker.ui.components.ReceiptThumb
import com.phonebudget.tracker.ui.components.TransactionRow
import com.phonebudget.tracker.ui.components.ZoomableImage
import com.phonebudget.tracker.ui.components.dateTimeFormat
import com.phonebudget.tracker.ui.components.dayFormat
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
                EmptyState("🎉", "All caught up", "New receipts and transfers that are missing a category or a description show up here.")
            }
            return@Scaffold
        }
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = p.calculateTopPadding(), bottom = p.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(
                    "Tap a transfer to add what it was for. Your answers teach the app to auto-categorize the same recipient next time.",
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
                        ReceiptThumb(tx.imagePath, cat, size = 72.dp)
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
                                if (tx.amountCents == 0L) add("amount")
                                if (tx.categoryId == null) add("category")
                                if (tx.description.isBlank()) add("description")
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

@Composable
fun TransactionsScreen(
    container: AppContainer,
    onOpenTx: (Long) -> Unit,
    onAddManual: () -> Unit,
    onImportUris: (List<Uri>, String) -> Unit,
) {
    val txs by container.repo.transactions.collectAsStateWithLifecycle(emptyList())
    val cats by container.repo.categories.collectAsStateWithLifecycle(emptyList())
    val catById = remember(cats) { cats.associateBy { it.id } }
    var query by rememberSaveable { mutableStateOf("") }
    var categoryFilter by rememberSaveable { mutableStateOf<Long?>(null) }
    var untaggedOnly by rememberSaveable { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        if (uris.isNotEmpty()) onImportUris(uris, TxSource.PICKER)
    }

    val filtered = remember(txs, query, categoryFilter, untaggedOnly, catById) {
        val q = query.trim().lowercase().removePrefix("#")
        txs.filter { t ->
            (categoryFilter == null || t.categoryId == categoryFilter) &&
                (!untaggedOnly || t.needsReview || t.categoryId == null) &&
                (q.isEmpty() || t.merchant.lowercase().contains(q) || t.description.lowercase().contains(q) ||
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
                SmallFloatingActionButton(onClick = onAddManual) { Icon(Icons.Filled.Create, "Add manually") }
                ExtendedFloatingActionButton(
                    onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    icon = { Icon(Icons.Filled.Add, null) },
                    text = { Text("Screenshot") },
                )
            }
        },
    ) { p ->
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = p.calculateTopPadding(), bottom = p.calculateBottomPadding() + 140.dp),
        ) {
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Search merchant, note or #tag") },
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
                        if (txs.isEmpty()) "Share a screenshot from WhatsApp, or tap Screenshot to pick one from your gallery." else "Try a different search or filter.",
                    )
                }
            }
            if (filtered.isNotEmpty() && (query.isNotBlank() || categoryFilter != null) && currency != null) {
                item {
                    val total = filtered.filter { it.type == TxType.EXPENSE && it.currency == currency }.sumOf { it.amountCents }
                    Text(
                        "${filtered.size} transactions · ${Money.format(total, currency)} spent",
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
                    TransactionRow(tx, tx.categoryId?.let { catById[it] }, onClick = { onOpenTx(tx.id) }, showDate = false)
                }
            }
        }
    }
}

@Composable
fun ImageViewerScreen(name: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val file = remember(name) { receiptFile(context, name) }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        ZoomableImage(file, Modifier.fillMaxSize())
        IconButton(onClick = onBack, modifier = Modifier.statusBarsPadding().padding(8.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
        }
    }
}

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.phonebudget.tracker.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.phonebudget.tracker.data.AppSettings
import com.phonebudget.tracker.data.CategoryEntity
import com.phonebudget.tracker.data.TransactionEntity
import com.phonebudget.tracker.domain.BudgetPeriod
import com.phonebudget.tracker.domain.Money
import com.phonebudget.tracker.domain.TxTypes
import com.phonebudget.tracker.ui.components.BudgetBar
import com.phonebudget.tracker.ui.components.ColorDot
import com.phonebudget.tracker.ui.components.DailyBars
import com.phonebudget.tracker.ui.components.DonutChart
import com.phonebudget.tracker.ui.components.EmptyState
import com.phonebudget.tracker.ui.components.SectionCard
import com.phonebudget.tracker.ui.components.TransactionRow
import com.phonebudget.tracker.ui.components.title
import com.phonebudget.tracker.ui.components.toLocalDate
import com.phonebudget.tracker.ui.theme.MoneyColors
import kotlinx.coroutines.launch
import java.time.LocalDate

private data class CategorySpend(val category: CategoryEntity?, val cents: Long)

@Composable
fun DashboardScreen(
    container: AppContainer,
    onOpenTx: (Long) -> Unit,
    onOpenInbox: () -> Unit,
    onOpenSettings: () -> Unit,
    onSeeAll: () -> Unit,
    onPaste: () -> Unit,
    onPick: () -> Unit,
    onAddManual: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val txs by container.repo.transactions.collectAsStateWithLifecycle(emptyList())
    val cats by container.repo.categories.collectAsStateWithLifecycle(emptyList())
    val settings by container.prefs.settings.collectAsStateWithLifecycle(AppSettings())
    val reviewCount by container.repo.needsReviewCount.collectAsStateWithLifecycle(0)
    var offset by rememberSaveable { mutableIntStateOf(0) }
    var deleteTarget by remember { mutableStateOf<TransactionEntity?>(null) }

    val period = remember(settings.cycleStartDay, offset) { BudgetPeriod.forOffset(settings.cycleStartDay, offset) }
    val catById = remember(cats) { cats.associateBy { it.id } }
    val inPeriod = remember(txs, period, settings.currency) {
        val s = period.startMillis()
        val e = period.endMillis()
        txs.filter { it.timestamp in s until e }
    }
    val sameCurrency = inPeriod.filter { it.currency == settings.currency }
    val otherCurrency = inPeriod.size - sameCurrency.size
    // Own transfers (e-wallet top-ups, moving money between your accounts) are never spending.
    val expenses = sameCurrency.filter { TxTypes.isSpending(it.type, settings.includeFeesInBudget) }
    val spent = expenses.sumOf { it.amountCents }
    val income = sameCurrency.filter { it.type == TxTypes.INCOME }.sumOf { it.amountCents }
    val fees = sameCurrency.filter { it.type == TxTypes.FEE }.sumOf { it.amountCents }
    val moved = sameCurrency.filter { it.type == TxTypes.OWN_TRANSFER }.sumOf { it.amountCents }
    val byCategory = remember(expenses, catById) {
        expenses.groupBy { it.categoryId }
            .map { (id, list) -> CategorySpend(id?.let { catById[it] }, list.sumOf { it.amountCents }) }
            .sortedByDescending { it.cents }
    }
    val daily = remember(expenses, period) {
        val arr = LongArray(period.days)
        expenses.forEach {
            val i = (it.timestamp.toLocalDate().toEpochDay() - period.start.toEpochDay()).toInt()
            if (i in arr.indices) arr[i] += it.amountCents
        }
        arr.toList()
    }
    val todayIndex = (LocalDate.now().toEpochDay() - period.start.toEpochDay()).toInt().takeIf { it in 0 until period.days }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Overview", fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { p ->
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = p.calculateTopPadding(), bottom = p.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { offset-- }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous period") }
                    Text(
                        period.label,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    IconButton(onClick = { offset++ }, enabled = offset < 0) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next period")
                    }
                }
            }
            item { SpentCard(spent, income, fees, moved, settings, onOpenSettings) }
            item { AddRow(onPaste, onPick, onAddManual) }
            if (reviewCount > 0) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenInbox),
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("🏷️", style = MaterialTheme.typography.titleLarge)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (reviewCount == 1) "1 transfer needs tagging" else "$reviewCount transfers need tagging",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                                Text(
                                    "Add what it was for and a category",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                            }
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
                        }
                    }
                }
            }
            if (sameCurrency.isEmpty()) {
                item {
                    SectionCard {
                        EmptyState(
                            "📋",
                            "No spending yet this period",
                            "Screenshot your bank app's transaction list or a receipt, copy it, then tap Paste. One screenshot can hold many transactions.",
                        )
                    }
                }
            } else {
                item { CategoryCard(byCategory, spent, settings.currency) }
                item {
                    SectionCard {
                        Text("Daily spending", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(12.dp))
                        DailyBars(daily, todayIndex, Modifier.height(96.dp))
                        Spacer(Modifier.height(6.dp))
                        Row {
                            Text(period.start.dayOfMonth.toString() + " " + period.start.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() },
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.weight(1f))
                            val avg = if (todayIndex != null) spent / (todayIndex + 1) else spent / period.days.coerceAtLeast(1)
                            Text("avg ${Money.format(avg, settings.currency)}/day",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        Text("Recent", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = onSeeAll) { Text("See all") }
                    }
                }
                items(sameCurrency.take(6), key = { it.id }) { tx ->
                    TransactionRow(
                        tx = tx,
                        category = tx.categoryId?.let { catById[it] },
                        onClick = { onOpenTx(tx.id) },
                        onDelete = { deleteTarget = tx },
                    )
                }
            }
            if (otherCurrency > 0) {
                item {
                    Text(
                        "$otherCurrency transaction(s) in other currencies aren't included in these totals.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    deleteTarget?.let { tx ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete transaction?") },
            text = {
                Text("Remove “${tx.title()}” (${Money.format(tx.amountCents, tx.currency)})? The screenshot is deleted too once no other transaction uses it.")
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    scope.launch { container.repo.delete(tx) }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AddRow(onPaste: () -> Unit, onPick: () -> Unit, onAddManual: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onPaste, modifier = Modifier.weight(1.3f)) {
            Icon(Icons.Filled.ContentPaste, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Paste")
        }
        FilledTonalButton(onClick = onPick, modifier = Modifier.weight(1.3f)) {
            Icon(Icons.Filled.AddPhotoAlternate, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Photo")
        }
        OutlinedButton(onClick = onAddManual, modifier = Modifier.weight(1f)) {
            Icon(Icons.Filled.Edit, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Type")
        }
    }
}

@Composable
private fun SpentCard(spent: Long, income: Long, fees: Long, moved: Long, settings: AppSettings, onOpenSettings: () -> Unit) {
    val budget = settings.monthlyBudgetCents
    SectionCard {
        Text("Spent", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            Money.format(spent, settings.currency),
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(12.dp))
        if (budget > 0) {
            val frac = spent.toFloat() / budget
            BudgetBar(frac, MaterialTheme.colorScheme.primary, height = 10.dp)
            Spacer(Modifier.height(8.dp))
            Row {
                val left = budget - spent
                Text(
                    if (left >= 0) "${Money.format(left, settings.currency)} left" else "${Money.format(-left, settings.currency)} over budget",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (left >= 0) MaterialTheme.colorScheme.onSurface else MoneyColors.overBudget(),
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "of ${Money.format(budget, settings.currency)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            TextButton(onClick = onOpenSettings, contentPadding = PaddingValues(0.dp)) { Text("Set a monthly budget →") }
        }
        if (income > 0) {
            Spacer(Modifier.height(4.dp))
            Text(
                "Income +${Money.format(income, settings.currency)}",
                style = MaterialTheme.typography.bodySmall,
                color = MoneyColors.income(),
            )
        }
        val extras = buildList {
            if (fees > 0) add("Bank fees ${Money.format(fees, settings.currency)}" + if (settings.includeFeesInBudget) " (included)" else " (not included)")
            if (moved > 0) add("Moved to own accounts ${Money.format(moved, settings.currency)} (not spending)")
        }
        extras.forEach {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun CategoryCard(items: List<CategorySpend>, total: Long, currency: String) {
    val untagged = MaterialTheme.colorScheme.outline
    SectionCard {
        Text("Where it went", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            DonutChart(
                slices = items.map { it.cents.toFloat() to (it.category?.let { c -> Color(c.color) } ?: untagged) },
                modifier = Modifier.size(132.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(items.size.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("categories", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items.take(5).forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ColorDot(item.category?.let { Color(it.color) } ?: untagged)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            item.category?.name ?: "Untagged",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "${if (total > 0) (item.cents * 100 / total) else 0}%",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        items.forEach { item ->
            val c = item.category
            Column(Modifier.padding(vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(c?.emoji ?: "🏷️")
                    Spacer(Modifier.width(8.dp))
                    Text(c?.name ?: "Untagged", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(Money.format(item.cents, currency), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                }
                if (c != null && c.budgetCents > 0) {
                    Spacer(Modifier.height(4.dp))
                    BudgetBar(item.cents.toFloat() / c.budgetCents, Color(c.color), height = 6.dp)
                    Text(
                        "${Money.format(item.cents, currency)} of ${Money.format(c.budgetCents, currency)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

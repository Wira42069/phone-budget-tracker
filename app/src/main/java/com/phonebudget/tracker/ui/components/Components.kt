package com.phonebudget.tracker.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.phonebudget.tracker.data.CategoryEntity
import com.phonebudget.tracker.data.TransactionEntity
import com.phonebudget.tracker.domain.Money
import com.phonebudget.tracker.domain.NBox
import com.phonebudget.tracker.domain.TxTypes
import com.phonebudget.tracker.security.EncryptedImage
import com.phonebudget.tracker.ui.theme.MoneyColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

val dayFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.getDefault())
val dateTimeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.getDefault())
val shortDateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())

fun Long.toLocalDate() = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate()
fun Long.toLocalDateTime() = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDateTime()

fun typeEmoji(type: String) = when (type) {
    TxTypes.FEE -> "🏦"
    TxTypes.INCOME -> "💰"
    TxTypes.OWN_TRANSFER -> "🔄"
    else -> "🧾"
}

/** Round icon for a transaction: its category emoji, or a type icon. */
@Composable
fun TxIcon(tx: TransactionEntity, category: CategoryEntity?, size: Dp = 44.dp) {
    val bg = category?.let { Color(it.color).copy(alpha = 0.18f) } ?: MaterialTheme.colorScheme.surfaceContainerHigh
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (tx.type == TxTypes.EXPENSE) category?.emoji ?: "🧾" else typeEmoji(tx.type),
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

@Composable
fun TypePill(type: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val (bg, fg) = when (type) {
        TxTypes.FEE -> MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant
        TxTypes.INCOME -> MoneyColors.income().copy(alpha = 0.16f) to MoneyColors.income()
        TxTypes.OWN_TRANSFER -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    }
    Surface(
        color = bg,
        shape = RoundedCornerShape(50),
        modifier = modifier.then(if (onClick != null) Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onClick) else Modifier),
    ) {
        Text(
            TxTypes.label(type) + if (onClick != null) " ▾" else "",
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun CategoryBadge(tx: TransactionEntity, category: CategoryEntity?) {
    when {
        tx.needsReview -> Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = RoundedCornerShape(6.dp)) {
            Text(
                "Needs tagging",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        tx.type != TxTypes.EXPENSE && category == null -> Text(
            TxTypes.label(tx.type),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        category != null -> Text(
            "${category.emoji} ${category.name}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun AmountText(tx: TransactionEntity, modifier: Modifier = Modifier) {
    val color = when (tx.type) {
        TxTypes.INCOME -> MoneyColors.income()
        TxTypes.OWN_TRANSFER, TxTypes.FEE -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurface
    }
    val prefix = when (tx.type) {
        TxTypes.INCOME -> "+"
        TxTypes.OWN_TRANSFER -> "⇄ "
        else -> ""
    }
    Text(
        text = prefix + Money.format(tx.amountCents, tx.currency),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = color,
        modifier = modifier,
    )
}

fun TransactionEntity.title(): String = merchant.ifBlank { description.ifBlank { TxTypes.label(type) } }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TransactionRow(
    tx: TransactionEntity,
    category: CategoryEntity?,
    onClick: () -> Unit,
    showDate: Boolean = true,
    indent: Boolean = false,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val bg = if (selected) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f) else Color.Transparent
    val clickMod = if (onLongClick != null) {
        Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
    } else {
        Modifier.clickable(onClick = onClick)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .then(clickMod)
            .padding(
                start = if (indent && !selectionMode) 28.dp else 8.dp,
                end = if (!selectionMode && onDelete != null) 0.dp else 8.dp,
                top = 10.dp,
                bottom = 10.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectionMode) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onClick() },
                modifier = Modifier.size(36.dp),
            )
            Spacer(Modifier.width(4.dp))
        }
        TxIcon(tx, category, size = if (indent) 34.dp else 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                tx.title(),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = buildList {
                if (tx.merchant.isNotBlank() && tx.description.isNotBlank()) add(tx.description)
                if (showDate) add(tx.timestamp.toLocalDate().format(dayFormat))
            }.joinToString(" · ")
            if (sub.isNotEmpty()) {
                Text(
                    sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(2.dp))
            CategoryBadge(tx, category)
        }
        Spacer(Modifier.width(8.dp))
        AmountText(tx)
        if (!selectionMode && onDelete != null) {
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
                            onClick()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

@Composable
fun EmptyState(emoji: String, title: String, body: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(emoji, style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** Rounded progress bar; turns red when over budget. */
@Composable
fun BudgetBar(fraction: Float, color: Color, modifier: Modifier = Modifier, height: Dp = 8.dp) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val barColor = if (fraction > 1f) MaterialTheme.colorScheme.error else color
    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
    ) {
        val r = CornerRadius(size.height / 2, size.height / 2)
        drawRoundRect(track, cornerRadius = r)
        val w = size.width * fraction.coerceIn(0f, 1f)
        if (w > 0f) drawRoundRect(barColor, size = Size(maxOf(w, size.height), size.height), cornerRadius = r)
    }
}

/** Donut chart with a small gap between slices. */
@Composable
fun DonutChart(slices: List<Pair<Float, Color>>, modifier: Modifier = Modifier, thickness: Dp = 22.dp, center: @Composable () -> Unit) {
    val empty = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = thickness.toPx()
            val d = size.minDimension - stroke
            val topLeft = Offset((size.width - d) / 2, (size.height - d) / 2)
            val total = slices.sumOf { it.first.toDouble() }.toFloat()
            if (total <= 0f) {
                drawArc(empty, 0f, 360f, false, topLeft, Size(d, d), style = Stroke(stroke))
                return@Canvas
            }
            val gap = if (slices.size > 1) 2.2f else 0f
            var start = -90f
            for ((v, c) in slices) {
                val sweep = v / total * 360f
                if (sweep - gap > 0.3f) {
                    drawArc(c, start + gap / 2, sweep - gap, false, topLeft, Size(d, d), style = Stroke(stroke, cap = StrokeCap.Butt))
                }
                start += sweep
            }
        }
        center()
    }
}

@Composable
fun DailyBars(values: List<Long>, highlightIndex: Int?, modifier: Modifier = Modifier) {
    val bar = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    Canvas(modifier.fillMaxWidth()) {
        if (values.isEmpty()) return@Canvas
        val max = (values.maxOrNull() ?: 0L).coerceAtLeast(1L).toFloat()
        val slot = size.width / values.size
        val w = (slot * 0.62f).coerceAtLeast(2f)
        values.forEachIndexed { i, v ->
            val x = i * slot + (slot - w) / 2
            val h = if (v == 0L) 3f else (v / max) * size.height
            val color = when {
                v == 0L -> track
                highlightIndex == null || i == highlightIndex -> bar
                else -> dim
            }
            drawRoundRect(color, Offset(x, size.height - h), Size(w, h), CornerRadius(w / 3, w / 3))
        }
    }
}

/**
 * Shows an encrypted screenshot at full width, scrolled so the highlighted transaction's row is
 * centered, with a translucent highlight box. Pinch to zoom, drag to pan.
 */
@Composable
fun ScreenshotPane(
    imageName: String,
    imageWidth: Int,
    imageHeight: Int,
    box: NBox?,
    modifier: Modifier = Modifier,
    background: Color = MaterialTheme.colorScheme.surfaceContainer,
) {
    val highlight = MaterialTheme.colorScheme.primary
    BoxWithConstraints(modifier.clipToBounds().background(background)) {
        val pw = constraints.maxWidth.toFloat()
        val ph = constraints.maxHeight.toFloat()
        if (imageWidth <= 0 || imageHeight <= 0 || pw <= 0f || ph <= 0f || !ph.isFinite()) {
            AsyncImage(
                model = EncryptedImage(imageName), contentDescription = "Screenshot",
                contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(),
            )
            return@BoxWithConstraints
        }
        val drawH = pw * imageHeight / imageWidth
        val target = if (box == null) {
            if (drawH > ph) 0f else (ph - drawH) / 2
        } else {
            val cy = (box.t + box.b) / 2 * drawH
            (ph / 2 - cy).coerceIn(minOf(0f, ph - drawH), maxOf(0f, (ph - drawH) / 2))
        }
        val ty by animateFloatAsState(target, label = "scroll")
        var scale by remember { mutableFloatStateOf(1f) }
        var pan by remember { mutableStateOf(Offset.Zero) }
        val density = LocalDensity.current
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(imageName) {
                    detectTransformGestures { _, p, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 6f)
                        pan += p
                        if (scale == 1f) pan = Offset(0f, pan.y)
                    }
                }
                .wrapContentSize(Alignment.TopStart, unbounded = true),
        ) {
            Box(
                Modifier
                    .requiredSize(with(density) { pw.toDp() }, with(density) { drawH.toDp() })
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = pan.x
                        translationY = ty + pan.y
                    },
            ) {
                AsyncImage(
                    model = EncryptedImage(imageName),
                    contentDescription = "Screenshot",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize(),
                )
                if (box != null) {
                    Canvas(Modifier.fillMaxSize()) {
                        val tl = Offset(box.l * size.width + 4f, box.t * size.height)
                        val sz = Size((box.r - box.l) * size.width - 8f, (box.b - box.t) * size.height)
                        val r = CornerRadius(12.dp.toPx())
                        drawRoundRect(highlight.copy(alpha = 0.14f), tl, sz, r)
                        drawRoundRect(highlight, tl, sz, r, style = Stroke(2.5.dp.toPx()))
                    }
                }
            }
        }
    }
}

@Composable
fun ColorDot(color: Color, size: Dp = 10.dp) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(color)
    )
}

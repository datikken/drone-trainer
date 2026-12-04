package com.dronetrainer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddCircle
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronetrainer.StatusTone
import kotlinx.coroutines.flow.first
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// ---------------------------------------------------------------------------
// Status tones
// ---------------------------------------------------------------------------

data class StatusColors(
    val container: Color,
    val content: Color,
    val dot: Color
)

@Composable
fun statusColors(tone: StatusTone): StatusColors {
    val scheme = MaterialTheme.colorScheme
    val accents = LocalAccentColors.current
    return when (tone) {
        StatusTone.NEUTRAL -> StatusColors(scheme.surfaceVariant, scheme.onSurfaceVariant, scheme.outline)
        StatusTone.INFO -> StatusColors(scheme.primaryContainer, scheme.onPrimaryContainer, scheme.primary)
        StatusTone.SUCCESS -> StatusColors(scheme.tertiaryContainer, scheme.onTertiaryContainer, scheme.tertiary)
        StatusTone.WARNING -> StatusColors(
            accents.warningContainer,
            accents.onWarningContainer,
            accents.warning
        )
        StatusTone.ERROR -> StatusColors(scheme.errorContainer, scheme.onErrorContainer, scheme.error)
    }
}

/** A compact status read-out: a dot (or spinner) plus one line of text. */
@Composable
fun StatusPill(
    text: String,
    tone: StatusTone,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    maxWidth: androidx.compose.ui.unit.Dp = 280.dp
) {
    val colors = statusColors(tone)
    Surface(
        modifier = modifier.widthIn(max = maxWidth).heightIn(min = 28.dp),
        shape = CircleShape,
        color = colors.container,
        contentColor = colors.content
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    color = colors.dot,
                    strokeWidth = 2.dp
                )
            } else {
                Box(Modifier.size(8.dp).background(colors.dot, CircleShape))
            }
            Spacer(Modifier.width(7.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** A tonal chip used for dataset counters and small facts. */
@Composable
fun StatPill(
    text: String,
    modifier: Modifier = Modifier,
    tone: StatusTone = StatusTone.NEUTRAL,
    icon: ImageVector? = null
) {
    val colors = statusColors(tone)
    Surface(
        modifier = modifier.heightIn(min = 28.dp),
        shape = CircleShape,
        color = colors.container,
        contentColor = colors.content
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Cards & layout helpers
// ---------------------------------------------------------------------------

/** A Material 3 elevated card with an icon + title header and one content slot. */
@Composable
fun SectionCard(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ) {
                    Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                        Icon(icon, contentDescription = null, modifier = Modifier.size(19.dp))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    if (subtitle != null) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                trailing?.invoke()
            }
            content()
        }
    }
}

/** Buttons inside a card wrap onto new lines instead of squeezing/overflowing. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActionFlow(
    modifier: Modifier = Modifier,
    content: @Composable FlowRowScope.() -> Unit
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content
    )
}

// ---------------------------------------------------------------------------
// Data intake
// ---------------------------------------------------------------------------

/**
 * The drop target is the whole window (wired with AWT in Main), so this is a
 * visual affordance plus a browse action. Its height adapts to the window.
 */
@Composable
fun DropZone(
    hovering: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.large
    val borderColor = if (hovering) scheme.primary else scheme.outlineVariant
    val background = if (hovering) {
        scheme.primaryContainer.copy(alpha = 0.65f)
    } else {
        scheme.surfaceVariant.copy(alpha = 0.35f)
    }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (compact) 112.dp else 140.dp)
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
        color = background,
        border = BorderStroke(if (hovering) 2.dp else 1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Outlined.AddCircle,
                contentDescription = null,
                tint = if (hovering) scheme.primary else scheme.onSurfaceVariant,
                modifier = Modifier.size(28.dp)
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (hovering) "Release to add to the dataset" else "Drop images or videos here",
                style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "JPG · PNG · WEBP · GIF · MP4 · MOV · MKV",
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(10.dp))
            FilledTonalButton(
                onClick = onClick,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp)
            ) {
                Text("Browse files…", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Confidence threshold
// ---------------------------------------------------------------------------

@Composable
fun ConfidenceSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Confidence threshold",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            ) {
                Text(
                    text = "%.0f%%".format(value * 100f),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = 0.05f..0.95f,
            steps = 17,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth()
        )
        Row(Modifier.fillMaxWidth()) {
            Text(
                "More boxes",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
            Text(
                "Fewer false positives",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Log pane
// ---------------------------------------------------------------------------

private fun logLineColor(line: String): Color = when {
    line.startsWith(">>>") -> TerminalColors.accent
    line.contains("error", ignoreCase = true) ||
        line.contains("failed", ignoreCase = true) ||
        line.contains("traceback", ignoreCase = true) -> TerminalColors.error
    else -> TerminalColors.foreground
}

/** Console-style output pane. Newest lines are anchored to the bottom. */
@Composable
fun LogPane(
    log: List<String>,
    busy: Boolean,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()

    // Keep the newest line in view. scrollToItem clamps at the end of the
    // content, so a short log stays top-aligned instead of floating at the
    // bottom of a tall pane. Wait until the lazy list has actually composed
    // the new item: calling scrollToItem(log.lastIndex) while the provider
    // still holds log.size - 1 items throws IndexOutOfBounds.
    LaunchedEffect(log.size) {
        if (log.isEmpty()) return@LaunchedEffect
        val target = log.lastIndex
        snapshotFlow { listState.layoutInfo.totalItemsCount }
            .first { it > target }
        listState.scrollToItem(target)
    }

    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = scheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.7f))
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, top = 10.dp, end = 8.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.List,
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text("Session log", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.width(8.dp))
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 2.dp,
                        color = scheme.primary
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = if (log.isEmpty()) "waiting" else "${log.size} lines",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1
                )
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { clipboard.setText(AnnotatedString(log.joinToString("\n"))) },
                    enabled = log.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp)
                ) {
                    Text("Copy", style = MaterialTheme.typography.labelMedium)
                }
                TextButton(
                    onClick = onClear,
                    enabled = log.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp)
                ) {
                    Text("Clear", style = MaterialTheme.typography.labelMedium)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = 6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(TerminalColors.background)
                    .border(
                        1.dp,
                        scheme.outlineVariant.copy(alpha = 0.45f),
                        RoundedCornerShape(10.dp)
                    )
            ) {
                if (log.isEmpty()) {
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "Waiting for output",
                            style = MaterialTheme.typography.labelMedium,
                            color = TerminalColors.dim
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Start a run to stream its console here.",
                            style = MaterialTheme.typography.labelSmall,
                            color = TerminalColors.dim,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    SelectionContainer {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(count = log.size, key = { index -> index }) { index ->
                                val line = log[index]
                                Text(
                                    text = line,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp
                                    ),
                                    color = logLineColor(line)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Empty state & theme toggle
// ---------------------------------------------------------------------------

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.size(40.dp)
        )
        Spacer(Modifier.height(10.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

/** Sun / crescent drawn by hand so the app needs no icon-font dependency. */
@Composable
fun ThemeToggleButton(dark: Boolean, onToggle: () -> Unit) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    val description = if (dark) "Switch to light theme" else "Switch to dark theme"
    IconButton(
        onClick = onToggle,
        modifier = Modifier.semantics { contentDescription = description }
    ) {
        Canvas(Modifier.size(20.dp)) {
            val color = tint
            val center = Offset(size.width / 2f, size.height / 2f)
            if (dark) {
                val r = size.minDimension * 0.40f
                val outer = Path().apply {
                    addOval(Rect(center.x - r, center.y - r, center.x + r, center.y + r))
                }
                val cut = Path().apply {
                    val cx = center.x + r * 0.62f
                    val cy = center.y - r * 0.42f
                    val cr = r * 0.94f
                    addOval(Rect(cx - cr, cy - cr, cx + cr, cy + cr))
                }
                val crescent = Path().apply { op(outer, cut, PathOperation.Difference) }
                drawPath(crescent, color)
            } else {
                val r = size.minDimension * 0.22f
                drawCircle(color, radius = r, center = center)
                repeat(8) { i ->
                    val angle = i * PI.toFloat() / 4f
                    val from = Offset(
                        center.x + cos(angle) * r * 1.65f,
                        center.y + sin(angle) * r * 1.65f
                    )
                    val to = Offset(
                        center.x + cos(angle) * r * 2.25f,
                        center.y + sin(angle) * r * 2.25f
                    )
                    drawLine(
                        color = color,
                        start = from,
                        end = to,
                        strokeWidth = 1.6.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
        }
    }
}

@Composable
fun InlineWarning(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Outlined.Warning,
            contentDescription = null,
            tint = LocalAccentColors.current.warning,
            modifier = Modifier.size(15.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

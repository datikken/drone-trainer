@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.dronetrainer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dronetrainer.StatusTone
import com.dronetrainer.data.DatasetFilter
import com.dronetrainer.data.DatasetItem
import com.dronetrainer.data.DatasetStats
import com.dronetrainer.data.formatCount
import com.dronetrainer.data.readLabelBox
import com.dronetrainer.data.rememberThumbnail
import kotlin.math.min

/** Callbacks for the dataset manager. */
data class DatasetActions(
    val onBack: () -> Unit = {},
    val onOpenWarehouse: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onAddImages: () -> Unit = {},
    val onImportHuggingFace: () -> Unit = {},
    val onIntegrateDatasets: () -> Unit = {},
    val onResplit: () -> Unit = {},
    val onCleanOrphans: () -> Unit = {},
    val onAnnotate: (DatasetItem) -> Unit = {},
    val onToggleNegative: (DatasetItem) -> Unit = {},
    val onDelete: (DatasetItem) -> Unit = {}
)

/**
 * Dataset manager as a full window surface (not a dialog), so it can use the
 * whole window and reflow from a two-column phone layout to a six-column
 * desktop grid. Filtering / paging state is local; the data is supplied by the
 * caller so this screen stays previewable.
 */
@Composable
fun DatasetScreen(
    items: List<DatasetItem>,
    stats: DatasetStats,
    scanning: Boolean,
    actionMessage: String?,
    actions: DatasetActions,
    modifier: Modifier = Modifier,
    datasetName: String? = null,
    statusText: String = "Idle",
    statusTone: StatusTone = StatusTone.NEUTRAL,
    busy: Boolean = false,
    onViewLog: () -> Unit = {}
) {
    var filter by remember { mutableStateOf(DatasetFilter.ALL) }
    var query by remember { mutableStateOf("") }

    val filtered = remember(items, filter, query) {
        items.filter { item ->
            val matchesFilter = when (filter) {
                DatasetFilter.ALL -> true
                DatasetFilter.POSITIVES -> item.isPositive
                DatasetFilter.NEGATIVES -> item.isNegative
                DatasetFilter.UNLABELED -> item.isUnlabeled
            }
            val text = query.trim()
            val matchesQuery = text.isEmpty() || item.imageFile.name.contains(text, ignoreCase = true)
            matchesFilter && matchesQuery
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val widthClass = windowWidthClass(maxWidth)
        val gridState = rememberLazyGridState()
        val pad = pagePadding(widthClass)
        val minTile = when (widthClass) {
            WindowWidthClass.Compact -> 150.dp
            WindowWidthClass.Medium -> 170.dp
            WindowWidthClass.Expanded -> 200.dp
            WindowWidthClass.Large -> 220.dp
        }

        // A new filter changes the whole list; show its first result rather
        // than keeping the old scroll offset.
        LaunchedEffect(filter, query) { gridState.scrollToItem(0) }

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                DatasetTopBar(
                    stats = stats,
                    scanning = scanning,
                    datasetName = datasetName,
                    onBack = actions.onBack,
                    onRefresh = actions.onRefresh,
                    onOpenWarehouse = actions.onOpenWarehouse
                )
            }
        ) { innerPadding ->
            Column(Modifier.fillMaxSize().padding(innerPadding)) {
                if (busy) {
                    DatasetActivityStrip(
                        statusText = statusText,
                        statusTone = statusTone,
                        pad = pad,
                        onViewLog = onViewLog
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    // All matching images live in one lazy grid: the visible
                    // tiles are composed on demand, and the grid grows from
                    // two columns to eight as the window widens.
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minTile),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = pad,
                            end = pad + 10.dp,
                            top = 12.dp,
                            bottom = 20.dp
                        ),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            DatasetOverviewCard(stats, scanning)
                        }
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            DatasetToolbarCard(
                                filter = filter,
                                query = query,
                                stats = stats,
                                itemsCount = items.size,
                                actionMessage = actionMessage,
                                onFilterChange = { filter = it },
                                onQueryChange = { query = it },
                                actions = actions
                            )
                        }
                        if (filtered.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                EmptyState(
                                    icon = if (query.isNotBlank()) {
                                        Icons.Outlined.Search
                                    } else {
                                        Icons.AutoMirrored.Outlined.List
                                    },
                                    title = when {
                                        scanning -> "Scanning the dataset…"
                                        query.isNotBlank() -> "No filename matches “$query”"
                                        else -> "Nothing in this filter"
                                    },
                                    body = when {
                                        scanning -> "Counting images, labels and boxes."
                                        query.isNotBlank() -> "Clear the search or try a different filter."
                                        filter == DatasetFilter.UNLABELED -> "Every image has a label — the queue is empty."
                                        else -> "Add images with the buttons above to get started."
                                    }
                                )
                            }
                        } else {
                            items(filtered, key = { it.imageFile.absolutePath }) { item ->
                                DatasetItemCard(
                                    item = item,
                                    onEdit = { actions.onAnnotate(item) },
                                    onToggleNegative = { actions.onToggleNegative(item) },
                                    onDelete = { actions.onDelete(item) }
                                )
                            }
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    "End of the list · ${formatCount(filtered.size)} image(s)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)
                                )
                            }
                        }
                    }
                    VerticalScrollbar(
                        adapter = rememberScrollbarAdapter(gridState),
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Top bar
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DatasetTopBar(
    stats: DatasetStats,
    scanning: Boolean,
    datasetName: String?,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenWarehouse: () -> Unit
) {
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back to workbench")
            }
        },
        title = {
            Column {
                Text(
                    datasetName ?: "Dataset",
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${formatCount(stats.totalImages)} images · ${formatCount(stats.trainCount)} train / ${formatCount(stats.valCount)} val",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        actions = {
            if (scanning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp
                )
                Spacer(Modifier.width(10.dp))
            }
            IconButton(onClick = onOpenWarehouse) {
                Icon(Icons.Outlined.Home, contentDescription = "Datasets and weights")
            }
            IconButton(onClick = onRefresh, enabled = !scanning) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Rescan dataset")
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            titleContentColor = MaterialTheme.colorScheme.onBackground,
            navigationIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant
        )
    )
}

@Composable
private fun DatasetActivityStrip(
    statusText: String,
    statusTone: StatusTone,
    pad: androidx.compose.ui.unit.Dp,
    onViewLog: () -> Unit
) {
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = pad, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusPill(text = statusText, tone = statusTone, busy = true, maxWidth = 420.dp)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onViewLog, contentPadding = PaddingValues(horizontal = 10.dp)) {
                Text("View log", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Overview
// ---------------------------------------------------------------------------

@Composable
private fun DatasetOverviewCard(stats: DatasetStats, scanning: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = scheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.AutoMirrored.Outlined.List,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text("Dataset overview", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.width(8.dp))
                Text(
                    "counts from dataset/images + dataset/labels",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (scanning) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatTile("Images", formatCount(stats.totalImages), StatusTone.INFO)
                StatTile("Train", formatCount(stats.trainCount), StatusTone.NEUTRAL)
                StatTile("Val", formatCount(stats.valCount), StatusTone.NEUTRAL)
                StatTile("Drone", formatCount(stats.positiveCount), StatusTone.SUCCESS)
                StatTile("Background", formatCount(stats.negativeCount), StatusTone.NEUTRAL)
                StatTile(
                    "Unlabeled",
                    formatCount(stats.unlabeledCount),
                    if (stats.unlabeledCount > 0) StatusTone.WARNING else StatusTone.NEUTRAL
                )
                StatTile("Boxes", formatCount(stats.totalBoxes), StatusTone.NEUTRAL)
            }
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, tone: StatusTone) {
    val colors = statusColors(tone)
    Surface(
        modifier = Modifier.widthIn(min = 96.dp),
        shape = MaterialTheme.shapes.medium,
        color = colors.container.copy(alpha = 0.75f),
        contentColor = colors.content
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(value, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

// ---------------------------------------------------------------------------
// Toolbar: search, filters, maintenance scripts
// ---------------------------------------------------------------------------

@Composable
private fun DatasetToolbarCard(
    filter: DatasetFilter,
    query: String,
    stats: DatasetStats,
    itemsCount: Int,
    actionMessage: String?,
    onFilterChange: (DatasetFilter) -> Unit,
    onQueryChange: (String) -> Unit,
    actions: DatasetActions
) {
    val scheme = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = scheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val narrow = maxWidth < 620.dp
                val searchField: @Composable (Modifier) -> Unit = { fieldModifier ->
                    OutlinedTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        placeholder = { Text("Search filename…") },
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { onQueryChange("") }) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Clear search")
                                }
                            }
                        },
                        modifier = fieldModifier
                    )
                }

                if (narrow) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        searchField(Modifier.fillMaxWidth())
                        FiltersFlow(filter, stats, itemsCount, onFilterChange, Modifier.fillMaxWidth())
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        searchField(Modifier.width(300.dp))
                        Spacer(Modifier.width(12.dp))
                        FiltersFlow(filter, stats, itemsCount, onFilterChange, Modifier.weight(1f))
                    }
                }
            }

            HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.6f))

            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // On a narrow window the four maintenance scripts move into a
                // menu so the toolbar keeps its height under control.
                val compactActions = maxWidth < 560.dp
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(onClick = actions.onAddImages) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add images…")
                    }
                    if (!compactActions) {
                        OutlinedButton(onClick = actions.onImportHuggingFace) {
                            Text("Import HuggingFace")
                        }
                        OutlinedButton(onClick = actions.onIntegrateDatasets) {
                            Text("Integrate DUT/DVB")
                        }
                        OutlinedButton(onClick = actions.onResplit) {
                            Text("Re-split")
                        }
                        OutlinedButton(
                            onClick = actions.onCleanOrphans,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = scheme.error)
                        ) {
                            Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Clean orphans")
                        }
                    } else {
                        ScriptsMenu(actions)
                    }
                }
            }

            if (actionMessage != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Outlined.Info,
                        contentDescription = null,
                        tint = scheme.primary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        actionMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun ScriptsMenu(actions: DatasetActions) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text("More scripts")
            Spacer(Modifier.width(4.dp))
            Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("Import HuggingFace") },
                onClick = { expanded = false; actions.onImportHuggingFace() }
            )
            DropdownMenuItem(
                text = { Text("Integrate DUT/DVB") },
                onClick = { expanded = false; actions.onIntegrateDatasets() }
            )
            DropdownMenuItem(
                text = { Text("Re-split train/val") },
                onClick = { expanded = false; actions.onResplit() }
            )
            DropdownMenuItem(
                text = { Text("Clean orphan labels", color = MaterialTheme.colorScheme.error) },
                onClick = { expanded = false; actions.onCleanOrphans() }
            )
        }
    }
}

@Composable
private fun FiltersFlow(
    filter: DatasetFilter,
    stats: DatasetStats,
    itemsCount: Int,
    onFilterChange: (DatasetFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        DatasetFilter.entries.forEach { candidate ->
            val selected = filter == candidate
            val label = when (candidate) {
                DatasetFilter.ALL -> "All · ${formatCount(itemsCount)}"
                DatasetFilter.POSITIVES -> "Drone · ${formatCount(stats.positiveCount)}"
                DatasetFilter.NEGATIVES -> "Background · ${formatCount(stats.negativeCount)}"
                DatasetFilter.UNLABELED -> "Unlabeled · ${formatCount(stats.unlabeledCount)}"
            }
            FilterChip(
                selected = selected,
                onClick = { onFilterChange(candidate) },
                label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                leadingIcon = if (selected) {
                    { Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(15.dp)) }
                } else {
                    null
                }
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Grid tile
// ---------------------------------------------------------------------------

@Composable
fun DatasetItemCard(
    item: DatasetItem,
    onEdit: () -> Unit,
    onToggleNegative: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val thumbnail = rememberThumbnail(item.imageFile)
    // Key on the label's timestamp too: re-annotating an image with the same
    // number of boxes must still refresh the drawn box.
    val box = remember(item.imageFile, item.labelFile.lastModified(), item.boxCount) {
        if (item.isPositive) readLabelBox(item.imageFile) else null
    }
    val scheme = MaterialTheme.colorScheme

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = scheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.7f))
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 10f)
                    .background(scheme.surfaceVariant.copy(alpha = 0.55f))
            ) {
                if (thumbnail != null) {
                    Image(
                        bitmap = thumbnail,
                        contentDescription = item.imageFile.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (box != null && box.size >= 4) {
                        AnnotationBoxOverlay(thumbnail, box)
                    }
                } else {
                    Icon(
                        Icons.AutoMirrored.Outlined.List,
                        contentDescription = null,
                        tint = scheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.align(Alignment.Center).size(28.dp)
                    )
                }

                val (statusText, tone) = when {
                    item.isPositive -> "Drone" to StatusTone.SUCCESS
                    item.isNegative -> "Background" to StatusTone.NEUTRAL
                    else -> "Unlabeled" to StatusTone.WARNING
                }
                val chipColors = statusColors(tone)
                Surface(
                    color = chipColors.container.copy(alpha = 0.95f),
                    contentColor = chipColors.content,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                ) {
                    Text(
                        statusText,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                val split = when {
                    item.isTrain -> "train"
                    item.isVal -> "val"
                    else -> null
                }
                if (split != null) {
                    Surface(
                        color = Color(0xCC0B1015),
                        contentColor = Color.White,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                    ) {
                        Text(
                            split,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    item.imageFile.name,
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    when {
                        item.isPositive -> "${item.boxCount} drone box(es)"
                        item.isNegative -> "No drone (negative)"
                        else -> "Waiting for a label"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1
                )

                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (maxWidth >= 208.dp) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            TextButton(
                                onClick = onEdit,
                                contentPadding = PaddingValues(horizontal = 6.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Text("Edit", style = MaterialTheme.typography.labelMedium)
                            }
                            TextButton(
                                onClick = onToggleNegative,
                                contentPadding = PaddingValues(horizontal = 6.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Text("No drone", style = MaterialTheme.typography.labelMedium)
                            }
                            TextButton(
                                onClick = onDelete,
                                contentPadding = PaddingValues(horizontal = 6.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Text(
                                    "Delete",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = scheme.error
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Outlined.Edit, contentDescription = "Edit label", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = onToggleNegative, modifier = Modifier.size(36.dp)) {
                                Icon(
                                    Icons.Outlined.Clear,
                                    contentDescription = "Mark as no drone",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                                Icon(
                                    Icons.Outlined.Delete,
                                    contentDescription = "Delete image and label",
                                    tint = scheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Draws the stored YOLO box, mirroring ContentScale.Fit's letterboxing. */
@Composable
private fun AnnotationBoxOverlay(bitmap: ImageBitmap, box: FloatArray) {
    Canvas(Modifier.fillMaxSize()) {
        val bw = bitmap.width.toFloat()
        val bh = bitmap.height.toFloat()
        if (bw <= 0f || bh <= 0f) return@Canvas
        val scale = min(size.width / bw, size.height / bh)
        val drawnW = bw * scale
        val drawnH = bh * scale
        val originX = (size.width - drawnW) / 2f
        val originY = (size.height - drawnH) / 2f
        val left = originX + (box[0] - box[2] / 2f) * drawnW
        val top = originY + (box[1] - box[3] / 2f) * drawnH
        drawRect(
            color = Color(0xFF00E676),
            topLeft = Offset(left, top),
            size = Size(box[2] * drawnW, box[3] * drawnH),
            style = Stroke(width = 2.dp.toPx())
        )
    }
}

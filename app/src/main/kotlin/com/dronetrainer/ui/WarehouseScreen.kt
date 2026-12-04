@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.dronetrainer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dronetrainer.StatusTone
import com.dronetrainer.data.WarehouseDatasetInfo
import com.dronetrainer.data.WeightArtifact
import com.dronetrainer.data.formatCount
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Callbacks for the warehouse library. */
data class WarehouseActions(
    val onBack: () -> Unit = {},
    val onNewDataset: () -> Unit = {},
    val onOpenDataset: (WarehouseDatasetInfo) -> Unit = {},
    val onActivateDataset: (WarehouseDatasetInfo) -> Unit = {},
    val onRenameDataset: (WarehouseDatasetInfo) -> Unit = {},
    val onDeleteDataset: (WarehouseDatasetInfo) -> Unit = {},
    val onOpenWeightsFolder: (WeightArtifact) -> Unit = {},
    val onDeleteWeights: (WeightArtifact) -> Unit = {},
    val onRefresh: () -> Unit = {}
)

/**
 * The dataset/weights library. Datasets live in `warehouse/datasets` and
 * archived training outputs in `warehouse/weights`; this screen is their CRUD
 * surface (create, open, activate, rename, delete).
 */
@Composable
fun WarehouseScreen(
    datasets: List<WarehouseDatasetInfo>,
    weights: List<WeightArtifact>,
    activeDatasetId: String?,
    busy: Boolean,
    message: String?,
    actions: WarehouseActions,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val widthClass = windowWidthClass(maxWidth)
        val pad = pagePadding(widthClass)
        val gridState = rememberLazyGridState()
        val minTile = when (widthClass) {
            WindowWidthClass.Compact -> 300.dp
            WindowWidthClass.Medium -> 300.dp
            WindowWidthClass.Expanded -> 320.dp
            WindowWidthClass.Large -> 340.dp
        }

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                WarehouseTopBar(
                    datasetCount = datasets.size,
                    weightCount = weights.size,
                    busy = busy,
                    onBack = actions.onBack,
                    onNewDataset = actions.onNewDataset,
                    onRefresh = actions.onRefresh
                )
            }
        ) { innerPadding ->
            Column(Modifier.fillMaxSize().padding(innerPadding)) {
                if (busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
                }
                if (message != null) {
                    MessageStrip(message)
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minTile),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = pad,
                            end = pad + 10.dp,
                            top = 12.dp,
                            bottom = 24.dp
                        ),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            LibrarySectionHeader(
                                title = "Datasets",
                                subtitle = if (datasets.isEmpty()) {
                                    "No datasets yet"
                                } else {
                                    "${datasets.size} dataset(s) · one is mounted for training"
                                },
                                action = {
                                    FilledTonalButton(
                                        onClick = actions.onNewDataset,
                                        contentPadding = PaddingValues(horizontal = 14.dp)
                                    ) {
                                        Icon(Icons.Outlined.Add, null, Modifier.size(17.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("New dataset")
                                    }
                                }
                            )
                        }
                        if (datasets.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                EmptyState(
                                    icon = Icons.AutoMirrored.Outlined.List,
                                    title = "The warehouse is empty",
                                    body = "Create a dataset, add images, then activate it for training."
                                )
                            }
                        } else {
                            items(datasets, key = { it.dataset.id }) { info ->
                                DatasetLibraryCard(
                                    info = info,
                                    active = info.dataset.id == activeDatasetId,
                                    actions = actions
                                )
                            }
                        }

                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Spacer(Modifier.height(4.dp))
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                            )
                            Spacer(Modifier.height(6.dp))
                            LibrarySectionHeader(
                                title = "Weights",
                                subtitle = if (weights.isEmpty()) {
                                    "Nothing archived yet — run a training job"
                                } else {
                                    "${weights.size} archived training artifact(s)"
                                }
                            )
                        }
                        if (weights.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                EmptyState(
                                    icon = Icons.Outlined.Home,
                                    title = "No produced weights yet",
                                    body = "Every successful training run copies its best weights here, " +
                                        "tagged with the dataset it was trained on."
                                )
                            }
                        } else {
                            items(weights, key = { it.file.absolutePath }) { artifact ->
                                WeightCard(artifact, actions)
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
// Chrome
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WarehouseTopBar(
    datasetCount: Int,
    weightCount: Int,
    busy: Boolean,
    onBack: () -> Unit,
    onNewDataset: () -> Unit,
    onRefresh: () -> Unit
) {
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back to workbench")
            }
        },
        title = {
            Column {
                Text("Warehouse", style = MaterialTheme.typography.titleLarge)
                Text(
                    "$datasetCount dataset(s) · $weightCount weights · warehouse/",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        actions = {
            if (busy) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            TextButton(
                onClick = onNewDataset,
                contentPadding = PaddingValues(horizontal = 10.dp)
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(4.dp))
                Text("New")
            }
            IconButton(onClick = onRefresh, enabled = !busy) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Refresh warehouse")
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
private fun MessageStrip(message: String) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun LibrarySectionHeader(
    title: String,
    subtitle: String,
    action: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        action?.invoke()
    }
}

// ---------------------------------------------------------------------------
// Dataset cards
// ---------------------------------------------------------------------------

@Composable
private fun DatasetLibraryCard(
    info: WarehouseDatasetInfo,
    active: Boolean,
    actions: WarehouseActions
) {
    val dataset = info.dataset
    val scheme = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = if (active) {
                scheme.primaryContainer.copy(alpha = 0.35f)
            } else {
                scheme.surface
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        border = BorderStroke(
            1.dp,
            if (active) scheme.primary.copy(alpha = 0.55f) else scheme.outlineVariant.copy(alpha = 0.7f)
        )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    dataset.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (active) {
                    StatusPill("Active", StatusTone.SUCCESS)
                }
            }
            if (dataset.description.isNotBlank()) {
                Text(
                    dataset.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            ActionFlow {
                StatPill("${formatCount(info.images)} images")
                StatPill("${formatCount(info.labels)} labels")
                StatPill("Updated ${formatTimestamp(dataset.updatedAt)}")
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = { actions.onOpenDataset(info) },
                    contentPadding = PaddingValues(horizontal = 14.dp)
                ) {
                    Text("Open images")
                }
                if (!active) {
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = { actions.onActivateDataset(info) },
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Text("Activate")
                    }
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { actions.onRenameDataset(info) }) {
                    Icon(
                        Icons.Outlined.Edit,
                        contentDescription = "Rename ${dataset.name}",
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = { actions.onDeleteDataset(info) },
                    enabled = !active
                ) {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = if (active) {
                            "Activate another dataset before deleting this one"
                        } else {
                            "Delete ${dataset.name}"
                        },
                        tint = if (active) scheme.onSurfaceVariant.copy(alpha = 0.4f) else scheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Text(
                "warehouse/datasets/${dataset.id}/",
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant.copy(alpha = 0.75f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Weight cards
// ---------------------------------------------------------------------------

@Composable
private fun WeightCard(artifact: WeightArtifact, actions: WarehouseActions) {
    val scheme = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = scheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    artifact.model,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                StatPill(
                    text = artifact.datasetName.ifBlank { artifact.datasetId.ifBlank { "unassigned" } },
                    tone = StatusTone.INFO
                )
            }
            Text(
                artifact.file.name,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "${formatBytes(artifact.sizeBytes)} · ${formatTimestamp(artifact.createdAt)}",
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant
            )
            if (artifact.note.isNotBlank()) {
                Text(
                    artifact.note,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant.copy(alpha = 0.8f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = { actions.onOpenWeightsFolder(artifact) },
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Text("Open folder")
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { actions.onDeleteWeights(artifact) },
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = scheme.error)
                ) {
                    Text("Delete")
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Formatting helpers
// ---------------------------------------------------------------------------

internal fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(Locale.US, bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.1f MB".format(Locale.US, bytes / (1L shl 20).toDouble())
    bytes >= 1024 -> "%.0f KB".format(Locale.US, bytes / 1024.0)
    else -> "$bytes B"
}

internal fun formatTimestamp(epochMillis: Long): String =
    SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(epochMillis))

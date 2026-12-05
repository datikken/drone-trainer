@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.dronetrainer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.VerticalScrollbar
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
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dronetrainer.StatusTone
import com.dronetrainer.TrainerUiState
import com.dronetrainer.data.Backend
import com.dronetrainer.data.EXPORT_FORMATS
import com.dronetrainer.data.MODELS
import com.dronetrainer.data.ModelDef
import com.dronetrainer.data.exportFormatLabel
import com.dronetrainer.data.formatCount

/**
 * Callbacks for the workbench. Keeping them in one value makes the screen
 * stateless and therefore renderable in isolation (screenshots, tests).
 */
data class WorkbenchActions(
    val onSelectModel: (ModelDef) -> Unit = {},
    val onTrain: () -> Unit = {},
    val onBrowse: () -> Unit = {},
    val onManageDataset: () -> Unit = {},
    val onOpenWarehouse: () -> Unit = {},
    val onTestImage: () -> Unit = {},
    val onTestVideo: () -> Unit = {},
    val onValidate: () -> Unit = {},
    val onRealtime: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onConfChange: (Float) -> Unit = {},
    val onExportFormat: (String) -> Unit = {},
    val onExport: () -> Unit = {},
    val onClearLog: () -> Unit = {},
    val onToggleTheme: () -> Unit = {}
)

/**
 * The main screen. It is one composition with three layout modes driven by the
 * window size:
 *
 *  - compact  (< 600dp)  single scrolling column, log pinned under it
 *  - medium   (600-979)  same column with roomier cards and a taller log
 *  - expanded (>= 980)   fixed controls pane on the left, log fills the right
 */
@Composable
fun WorkbenchScreen(
    state: TrainerUiState,
    imageTotal: Int,
    labelTotal: Int,
    pendingCount: Int,
    actions: WorkbenchActions,
    modifier: Modifier = Modifier,
    activeDatasetName: String? = null
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val windowWidth = maxWidth
        val windowHeight = maxHeight
        val widthClass = windowWidthClass(windowWidth)
        val heightClass = windowHeightClass(windowHeight)
        val contentPadding = pagePadding(widthClass)

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            topBar = { WorkbenchTopBar(state, widthClass, actions) }
        ) { innerPadding ->
            Column(Modifier.fillMaxSize().padding(innerPadding)) {
                SessionStrip(state, widthClass, actions)
                if (state.busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
                }
                if (windowWidth >= TwoPaneBreakpoint) {
                    TwoPaneWorkbench(
                        state = state,
                        imageTotal = imageTotal,
                        labelTotal = labelTotal,
                        pendingCount = pendingCount,
                        actions = actions,
                        widthClass = widthClass,
                        maxWidth = windowWidth,
                        pagePadding = contentPadding,
                        activeDatasetName = activeDatasetName
                    )
                } else {
                    SinglePaneWorkbench(
                        state = state,
                        imageTotal = imageTotal,
                        labelTotal = labelTotal,
                        pendingCount = pendingCount,
                        actions = actions,
                        widthClass = widthClass,
                        heightClass = heightClass,
                        pagePadding = contentPadding,
                        activeDatasetName = activeDatasetName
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
private fun WorkbenchTopBar(
    state: TrainerUiState,
    widthClass: WindowWidthClass,
    actions: WorkbenchActions
) {
    TopAppBar(
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DroneMark()
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Drone Trainer", style = MaterialTheme.typography.titleLarge)
                    if (widthClass != WindowWidthClass.Compact) {
                        Text(
                            "Fine-tune and test a drone detector",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        },
        actions = {
            IconButton(onClick = actions.onOpenWarehouse) {
                Icon(
                    Icons.Outlined.Home,
                    contentDescription = "Datasets and weights",
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(onClick = actions.onManageDataset) {
                Icon(
                    Icons.AutoMirrored.Outlined.List,
                    contentDescription = "Manage dataset",
                    modifier = Modifier.size(20.dp)
                )
            }
            ThemeToggleButton(state.darkTheme, actions.onToggleTheme)
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            titleContentColor = MaterialTheme.colorScheme.onBackground,
            actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant
        )
    )
}

/** Small quad-copter mark drawn with Canvas — no bitmap asset needed. */
@Composable
private fun DroneMark() {
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = scheme.primaryContainer,
        contentColor = scheme.onPrimaryContainer
    ) {
        Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
            val color = MaterialTheme.colorScheme.primary
            Canvas(Modifier.size(24.dp)) {
                val c = Offset(size.width / 2f, size.height / 2f)
                val armX = size.width * 0.33f
                val armY = size.height * 0.30f
                val rotor = size.minDimension * 0.115f
                val stroke = 1.4.dp.toPx()
                // Frame
                drawLine(
                    color,
                    Offset(c.x - armX, c.y - armY),
                    Offset(c.x + armX, c.y + armY),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color,
                    Offset(c.x + armX, c.y - armY),
                    Offset(c.x - armX, c.y + armY),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
                // Rotors
                listOf(
                    Offset(c.x - armX, c.y - armY),
                    Offset(c.x + armX, c.y - armY),
                    Offset(c.x - armX, c.y + armY),
                    Offset(c.x + armX, c.y + armY)
                ).forEach { p ->
                    drawCircle(color, radius = rotor, center = p, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                }
                // Body
                drawCircle(color, radius = size.minDimension * 0.10f, center = c)
            }
        }
    }
}

/** Status / model / stop strip under the app bar. Wraps on narrow windows. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionStrip(
    state: TrainerUiState,
    widthClass: WindowWidthClass,
    actions: WorkbenchActions
) {
    val horizontal = pagePadding(widthClass)
    Column {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = horizontal, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StatusPill(
                text = state.status,
                tone = state.statusTone,
                busy = state.busy,
                maxWidth = if (widthClass == WindowWidthClass.Compact) 220.dp else 340.dp
            )
            StatPill("${state.selectedModel.label} · ${state.selectedModel.backend.displayName}")
            if (state.busy) {
                OutlinedButton(
                    onClick = actions.onStop,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(30.dp)
                ) {
                    Text("Stop", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    }
}

// ---------------------------------------------------------------------------
// Layout modes
// ---------------------------------------------------------------------------

@Composable
private fun SinglePaneWorkbench(
    state: TrainerUiState,
    imageTotal: Int,
    labelTotal: Int,
    pendingCount: Int,
    actions: WorkbenchActions,
    widthClass: WindowWidthClass,
    heightClass: WindowHeightClass,
    pagePadding: Dp,
    activeDatasetName: String?
) {
    val spacing = paneSpacing(widthClass)
    val logHeight = when (heightClass) {
        WindowHeightClass.Compact -> 150.dp
        WindowHeightClass.Medium -> 230.dp
        WindowHeightClass.Expanded -> 300.dp
    }
    val compact = widthClass == WindowWidthClass.Compact || widthClass == WindowWidthClass.Medium
    val listState = rememberLazyListState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = pagePadding, vertical = 12.dp)
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = SinglePaneMaxWidth)
                .fillMaxWidth()
                .weight(1f)
                .align(Alignment.CenterHorizontally)
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(spacing),
                contentPadding = PaddingValues(bottom = 4.dp, end = 10.dp)
            ) {
                item {
                    TrainingCard(state, compact, actions)
                }
                item {
                    DatasetCard(state, imageTotal, labelTotal, pendingCount, compact, activeDatasetName, actions)
                }
                item {
                    EvaluateCard(state, compact, actions)
                }
                item {
                    ExportCard(state, actions)
                }
            }
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(listState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
            )
        }
        Spacer(Modifier.height(spacing))
        LogPane(
            log = state.log,
            busy = state.busy,
            onClear = actions.onClearLog,
            modifier = Modifier
                .widthIn(max = SinglePaneMaxWidth)
                .fillMaxWidth()
                .height(logHeight)
                .align(Alignment.CenterHorizontally)
        )
    }
}

@Composable
private fun TwoPaneWorkbench(
    state: TrainerUiState,
    imageTotal: Int,
    labelTotal: Int,
    pendingCount: Int,
    actions: WorkbenchActions,
    widthClass: WindowWidthClass,
    maxWidth: Dp,
    pagePadding: Dp,
    activeDatasetName: String?
) {
    val spacing = paneSpacing(widthClass)
    val controlsWidth = (maxWidth * 0.38f).coerceIn(360.dp, 440.dp)
    val compact = widthClass == WindowWidthClass.Compact
    val scrollState = rememberScrollState()

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = pagePadding, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(spacing)
    ) {
        Box(modifier = Modifier.width(controlsWidth).fillMaxHeight()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(spacing)
            ) {
                TrainingCard(state, compact, actions)
                DatasetCard(state, imageTotal, labelTotal, pendingCount, compact, activeDatasetName, actions)
                EvaluateCard(state, compact, actions)
                ExportCard(state, actions)
                Spacer(Modifier.height(4.dp))
            }
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(scrollState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
            )
        }
        LogPane(
            log = state.log,
            busy = state.busy,
            onClear = actions.onClearLog,
            modifier = Modifier.weight(1f).fillMaxHeight()
        )
    }
}

// ---------------------------------------------------------------------------
// Cards
// ---------------------------------------------------------------------------

@Composable
private fun TrainingCard(state: TrainerUiState, compact: Boolean, actions: WorkbenchActions) {
    SectionCard(
        title = "Model & training",
        icon = Icons.Outlined.Build,
        subtitle = "Pick an engine, then fine-tune it on the current dataset"
    ) {
        ModelPicker(
            model = state.selectedModel,
            enabled = !state.busy,
            onSelect = actions.onSelectModel
        )
        val preflightColor = when {
            !state.preflightReady -> MaterialTheme.colorScheme.onSurfaceVariant
            state.preflightPassed -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.error
        }
        Text(
            text = state.preflightMessage,
            style = MaterialTheme.typography.bodySmall,
            color = preflightColor,
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = actions.onTrain,
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) {
            if (state.busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = LocalContentColor.current
                )
                Spacer(Modifier.width(10.dp))
                Text("Training…")
            } else {
                Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(8.dp))
                Text("Re-train ${state.selectedModel.id}")
            }
        }
        Text(
            text = "Regenerates the train/val split, trains on the full dataset, then writes fresh weights.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun DatasetCard(
    state: TrainerUiState,
    imageTotal: Int,
    labelTotal: Int,
    pendingCount: Int,
    compact: Boolean,
    activeDatasetName: String?,
    actions: WorkbenchActions
) {
    SectionCard(
        title = "Dataset",
        icon = Icons.AutoMirrored.Outlined.List,
        subtitle = "Active: ${activeDatasetName ?: "no dataset"} · drop files in, then label each one"
    ) {
        DropZone(
            hovering = state.dropHover,
            compact = compact,
            onClick = actions.onBrowse
        )
        ActionFlow {
            StatPill("${formatCount(imageTotal)} images")
            StatPill("${formatCount(labelTotal)} labels")
            if (pendingCount > 0) {
                StatPill(
                    text = "$pendingCount awaiting label",
                    tone = StatusTone.WARNING,
                    icon = Icons.Outlined.Warning
                )
            }
        }
        ActionFlow {
            OutlinedButton(
                onClick = actions.onManageDataset,
                modifier = Modifier.heightIn(min = 44.dp)
            ) {
                Icon(Icons.AutoMirrored.Outlined.List, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Manage images")
            }
            OutlinedButton(
                onClick = actions.onOpenWarehouse,
                modifier = Modifier.heightIn(min = 44.dp)
            ) {
                Icon(Icons.Outlined.Home, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Warehouse")
            }
        }
    }
}

@Composable
private fun EvaluateCard(state: TrainerUiState, compact: Boolean, actions: WorkbenchActions) {
    SectionCard(
        title = "Evaluate",
        icon = Icons.Outlined.Search,
        subtitle = "Score the current weights, or run them on a camera"
    ) {
        ActionFlow {
            OutlinedButton(
                onClick = actions.onTestImage,
                enabled = !state.busy,
                modifier = Modifier.heightIn(min = 42.dp)
            ) {
                Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(7.dp))
                Text("Test image…")
            }
            OutlinedButton(
                onClick = actions.onTestVideo,
                enabled = !state.busy,
                modifier = Modifier.heightIn(min = 42.dp)
            ) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(7.dp))
                Text("Test video…")
            }
            OutlinedButton(
                onClick = actions.onValidate,
                enabled = !state.busy,
                modifier = Modifier.heightIn(min = 42.dp)
            ) {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(7.dp))
                Text("Validate (mAP)")
            }
            FilledTonalButton(
                onClick = actions.onRealtime,
                enabled = !state.busy,
                modifier = Modifier.heightIn(min = 42.dp)
            ) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(7.dp))
                Text("Realtime (webcam)")
            }
        }
        ConfidenceSlider(
            value = state.conf,
            onValueChange = actions.onConfChange,
            enabled = !state.busy
        )
    }
}

@Composable
private fun ExportCard(state: TrainerUiState, actions: WorkbenchActions) {
    val isUltralytics = state.selectedModel.backend == Backend.ULTRALYTICS
    SectionCard(
        title = "Export",
        icon = Icons.Outlined.Share,
        subtitle = "Package trained weights for deployment"
    ) {
        if (!isUltralytics) {
            InlineWarning("Export is available for Ultralytics models only; Darknet training writes weights to backup/.")
        }
        ActionFlow {
            FormatPicker(
                format = state.exportFormat,
                enabled = isUltralytics && !state.busy,
                onSelect = actions.onExportFormat
            )
            Button(
                onClick = actions.onExport,
                enabled = isUltralytics && !state.busy,
                modifier = Modifier.heightIn(min = 42.dp)
            ) {
                Text("Export")
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Pickers
// ---------------------------------------------------------------------------

@Composable
private fun ModelPicker(model: ModelDef, enabled: Boolean, onSelect: (ModelDef) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
            contentPadding = PaddingValues(start = 14.dp, end = 10.dp, top = 6.dp, bottom = 6.dp)
        ) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
                Text(
                    model.label,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${model.backend.displayName} · ${model.backend.hardwareNote} · ${model.id}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, modifier = Modifier.size(22.dp))
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(min = 260.dp, max = 340.dp)
        ) {
            MODELS.forEach { candidate ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(candidate.label, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "${candidate.backend.displayName} · ${candidate.id}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    leadingIcon = {
                        if (candidate.id == model.id) {
                            Icon(
                                Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            Spacer(Modifier.width(18.dp))
                        }
                    },
                    onClick = {
                        onSelect(candidate)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
private fun FormatPicker(format: String, enabled: Boolean, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.heightIn(min = 42.dp),
            contentPadding = PaddingValues(start = 12.dp, end = 8.dp)
        ) {
            Text(
                text = exportFormatLabel(format),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(min = 240.dp, max = 340.dp)
        ) {
            EXPORT_FORMATS.forEach { (id, label) ->
                DropdownMenuItem(
                    text = { Text(label, style = MaterialTheme.typography.bodyMedium) },
                    onClick = {
                        onSelect(id)
                        expanded = false
                    },
                    leadingIcon = {
                        if (id == format) {
                            Icon(
                                Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            Spacer(Modifier.width(18.dp))
                        }
                    }
                )
            }
        }
    }
}

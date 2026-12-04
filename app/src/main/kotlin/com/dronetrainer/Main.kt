package com.dronetrainer

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.dronetrainer.data.Backend
import com.dronetrainer.data.DatasetItem
import com.dronetrainer.data.DatasetStats
import com.dronetrainer.data.IMAGE_EXTS
import com.dronetrainer.data.ModelDef
import com.dronetrainer.data.PROJECT_ROOT
import com.dronetrainer.data.VIDEO_EXTS
import com.dronetrainer.data.addImage
import com.dronetrainer.data.cleanOrphanLabels
import com.dronetrainer.data.countOrphanLabels
import com.dronetrainer.data.deleteDatasetItem
import com.dronetrainer.data.imageCount
import com.dronetrainer.data.labelCount
import com.dronetrainer.data.loadDatasetItems
import com.dronetrainer.data.readLabelBox
import com.dronetrainer.data.rescanDatasetItem
import com.dronetrainer.data.statsOf
import com.dronetrainer.data.uniqueVideoStem
import com.dronetrainer.data.writeLabelFor
import com.dronetrainer.ui.AnnotationOverlay
import com.dronetrainer.ui.ConfirmOverlay
import com.dronetrainer.ui.DatasetActions
import com.dronetrainer.ui.DatasetScreen
import com.dronetrainer.ui.DecisionOverlay
import com.dronetrainer.ui.DroneTrainerTheme
import com.dronetrainer.ui.WorkbenchActions
import com.dronetrainer.ui.WorkbenchScreen
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetAdapter
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.awt.dnd.DropTargetEvent
import java.io.File
import java.util.prefs.Preferences
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------------------
// Preferences
// ---------------------------------------------------------------------------

private object AppPreferences {
    private val prefs: Preferences = Preferences.userRoot().node("drone-trainer")

    /** The user's last explicit choice, or the system theme on first launch. */
    fun darkThemeOr(systemDark: Boolean): Boolean =
        if (prefs.get("darkTheme", null) != null) prefs.getBoolean("darkTheme", systemDark) else systemDark

    fun setDarkTheme(dark: Boolean) = prefs.putBoolean("darkTheme", dark)

    /** Last window size in dp, or null on first run. */
    fun savedWindowSize(): IntArray? {
        val width = prefs.getInt("windowWidthDp", 0)
        val height = prefs.getInt("windowHeightDp", 0)
        return if (width >= 300 && height >= 300) intArrayOf(width, height) else null
    }

    fun setWindowSize(widthDp: Int, heightDp: Int) {
        if (widthDp > 0 && heightDp > 0) {
            prefs.putInt("windowWidthDp", widthDp)
            prefs.putInt("windowHeightDp", heightDp)
        }
    }
}

// ---------------------------------------------------------------------------
// Entry point
// ---------------------------------------------------------------------------

fun main() = application {
    val density = LocalDensity.current
    val systemDark = isSystemInDarkTheme()
    val state = remember { TrainerUiState(darkTheme = AppPreferences.darkThemeOr(systemDark)) }

    // Reopen at the last size, clamped to this monitor; first run uses a
    // comfortable default. Sizes are dp so HiDPI screens behave.
    val savedSize = remember { AppPreferences.savedWindowSize() }
    val initialSize = remember(density, savedSize) {
        val bounds = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        val availableWidth = with(density) { bounds.width.toDp() }
        val availableHeight = with(density) { bounds.height.toDp() }
        val maxWidth = (availableWidth - 48.dp).coerceAtLeast(440.dp)
        val maxHeight = (availableHeight - 48.dp).coerceAtLeast(520.dp)

        if (savedSize != null) {
            DpSize(
                width = savedSize[0].dp.coerceIn(440.dp, maxWidth),
                height = savedSize[1].dp.coerceIn(520.dp, maxHeight)
            )
        } else {
            DpSize(
                width = (availableWidth - 64.dp).coerceIn(440.dp, 1280.dp),
                height = (availableHeight - 64.dp).coerceIn(520.dp, 840.dp)
            )
        }
    }
    println("DRONE_WINDOW density=${density.density} saved=${savedSize?.joinToString()} initial=$initialSize")
    val windowState = rememberWindowState(
        size = initialSize,
        position = WindowPosition(Alignment.Center)
    )

    Window(
        onCloseRequest = {
            AppPreferences.setWindowSize(
                windowState.size.width.value.toInt(),
                windowState.size.height.value.toInt()
            )
            exitApplication()
        },
        title = "Drone Trainer — fine-tune a drone detector",
        state = windowState,
        onPreviewKeyEvent = { event ->
            if (event.type != KeyEventType.KeyDown) {
                false
            } else {
                when {
                    event.key == Key.Escape -> state.dismissTopmost()
                    event.isCtrlPressed && event.key == Key.D -> state.toggleDataset()
                    event.isCtrlPressed && event.key == Key.T -> {
                        state.darkTheme = !state.darkTheme
                        AppPreferences.setDarkTheme(state.darkTheme)
                        true
                    }
                    else -> false
                }
            }
        }
    ) {
        LaunchedEffect(window) {
            window.minimumSize = with(density) {
                Dimension(440.dp.roundToPx(), 520.dp.roundToPx())
            }
        }

        DroneTrainerTheme(darkTheme = state.darkTheme) {
            App(state, window)
        }
    }
}

// ---------------------------------------------------------------------------
// App: state, processes, drag-and-drop, navigation
// ---------------------------------------------------------------------------

@Composable
fun App(state: TrainerUiState, window: java.awt.Window) {
    val scope = rememberCoroutineScope()

    var runningProc by remember { mutableStateOf<Process?>(null) }
    var statsTick by remember { mutableStateOf(0) }

    // Images/videos copied in but not yet answered with drone / no-drone.
    val pending = remember { mutableStateListOf<File>() }
    var pendingIndex by remember { mutableStateOf(0) }

    // Dataset manager data (scanned off the UI thread only while it is open).
    var datasetItems by remember { mutableStateOf<List<DatasetItem>>(emptyList()) }
    var datasetStats by remember { mutableStateOf(DatasetStats()) }
    var datasetScanning by remember { mutableStateOf(false) }
    var datasetRefreshKey by remember { mutableStateOf(0) }
    var datasetActionMsg by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        statsTick++
    }

    // Targeted updates: after a single label change, re-read just that item
    // and recompute stats from the in-memory list. Scanning all 53k images
    // for every annotation would make the labeling loop crawl.
    fun syncDatasetItem(imageFile: File) {
        val index = datasetItems.indexOfFirst { it.imageFile == imageFile }
        if (index < 0) {
            datasetRefreshKey++
            return
        }
        val updated = datasetItems.toMutableList()
        updated[index] = rescanDatasetItem(updated[index])
        datasetItems = updated
        datasetStats = statsOf(updated)
    }

    fun dropDatasetItem(item: DatasetItem) {
        if (datasetItems.isEmpty()) {
            datasetRefreshKey++
            return
        }
        val updated = datasetItems.filterNot { it.imageFile == item.imageFile }
        datasetItems = updated
        datasetStats = statsOf(updated)
    }

    fun appendLog(line: String) {
        state.appendLog(line)
    }

    fun pickFiles(title: String, extensions: Array<String>, multi: Boolean = true): List<File> {
        val chooser = JFileChooser().apply {
            dialogTitle = title
            isMultiSelectionEnabled = multi
            fileSelectionMode = JFileChooser.FILES_ONLY
            fileFilter = FileNameExtensionFilter("Supported files", *extensions)
        }
        return if (chooser.showOpenDialog(window) == JFileChooser.APPROVE_OPTION) {
            chooser.selectedFiles.toList()
        } else {
            emptyList()
        }
    }

    fun enqueueImages(files: List<File>) {
        val added = files.mapNotNull { addImage(it) }
        if (added.isNotEmpty()) {
            pending.addAll(added)
            refresh()
        }
    }

    fun extractVideo(video: File) {
        val stem = uniqueVideoStem(video)
        state.setStatus("Extracting frames from ${video.name}…", StatusTone.INFO)
        scope.launch(Dispatchers.IO) {
            try {
                val builder = ProcessBuilder(
                    ".venv-ultralytics/bin/python", "scripts/extract_frames.py",
                    video.absolutePath, PROJECT_ROOT.resolve("dataset/images").absolutePath,
                    "--stem", stem
                ).directory(PROJECT_ROOT).redirectErrorStream(true)
                val proc = builder.start()
                val frames = mutableListOf<File>()
                proc.inputStream.bufferedReader().forEachLine { line ->
                    val frame = File(line.trim())
                    if (frame.isFile) frames.add(frame) else appendLog(line)
                }
                val code = proc.waitFor()
                if (frames.isNotEmpty()) {
                    pending.addAll(frames)
                    refresh()
                }
                appendLog(">>> extracted ${frames.size} frame(s) from ${video.name}")
                state.setStatus(
                    if (code == 0) "Frames added" else "Frame extraction failed (exit $code)",
                    if (code == 0) StatusTone.SUCCESS else StatusTone.ERROR
                )
            } catch (e: Exception) {
                appendLog(">>> error extracting ${video.name}: ${e.message}")
                state.setStatus("Frame extraction error", StatusTone.ERROR)
            }
        }
    }

    fun launchProcess(
        command: List<String>,
        statusLabel: String,
        clearLog: Boolean,
        env: Map<String, String> = emptyMap()
    ) {
        if (state.busy) return
        state.busy = true
        state.stopping = false
        state.setStatus(statusLabel, StatusTone.INFO)
        if (clearLog) state.clearLog()
        appendLog(">>> " + command.joinToString(" "))

        scope.launch(Dispatchers.IO) {
            var proc: Process? = null
            try {
                val builder = ProcessBuilder(command)
                    .directory(PROJECT_ROOT)
                    .redirectErrorStream(true)
                builder.environment().putAll(env)
                proc = builder.start()
                runningProc = proc
                proc.inputStream.bufferedReader().forEachLine { line -> appendLog(line) }
                val code = proc.waitFor()
                if (state.stopping) {
                    appendLog(">>> stopped")
                    state.setStatus("Stopped", StatusTone.WARNING)
                } else {
                    appendLog(">>> finished with exit code $code")
                    state.setStatus(
                        if (code == 0) "Done" else "Failed (exit $code)",
                        if (code == 0) StatusTone.SUCCESS else StatusTone.ERROR
                    )
                }
            } catch (e: Exception) {
                appendLog(">>> error: ${e.message}")
                state.setStatus("Error: ${e.message ?: "process failed"}", StatusTone.ERROR)
            } finally {
                if (runningProc === proc) runningProc = null
                state.stopping = false
                state.busy = false
                refresh()
                // Dataset scripts may have changed the files; refresh next open.
                datasetRefreshKey++
            }
        }
    }

    fun runTraining(model: ModelDef) {
        val command = when (model.backend) {
            Backend.DARKNET ->
                listOf("bash", "scripts/train.sh", model.id)
            Backend.ULTRALYTICS ->
                listOf(".venv-ultralytics/bin/python", "scripts/train_ultralytics.py", model.id)
        }
        launchProcess(command, "Training ${model.id}…", clearLog = true)
    }

    fun runTestImage(model: ModelDef) {
        val image = pickFiles("Choose an image to test", arrayOf("jpg", "jpeg", "png", "bmp", "webp"), multi = false)
            .firstOrNull() ?: return

        var outArgs: List<String> = emptyList()
        if (model.backend == Backend.ULTRALYTICS) {
            val saveChooser = JFileChooser().apply {
                dialogTitle = "Save prediction image"
                dialogType = JFileChooser.SAVE_DIALOG
                fileFilter = FileNameExtensionFilter("Images (jpg, png, bmp)", "jpg", "jpeg", "png", "bmp")
                selectedFile = File(image.parentFile, image.nameWithoutExtension + "_pred.jpg")
            }
            if (saveChooser.showSaveDialog(window) != JFileChooser.APPROVE_OPTION) return
            var out = saveChooser.selectedFile ?: return
            if (out.extension.isBlank()) out = File(out.absolutePath + ".jpg")
            outArgs = listOf("--out", out.absolutePath)
        }

        val command = when (model.backend) {
            Backend.DARKNET ->
                listOf("bash", "scripts/test.sh", model.id, image.absolutePath)
            Backend.ULTRALYTICS ->
                listOf(
                    ".venv-ultralytics/bin/python", "scripts/test_ultralytics.py",
                    model.id, "--image", image.absolutePath, "--conf", state.conf.toString()
                ) + outArgs
        }
        launchProcess(command, "Testing ${model.id}…", clearLog = true)
    }

    fun runValidate(model: ModelDef) {
        val command = when (model.backend) {
            Backend.DARKNET ->
                listOf("bash", "scripts/test.sh", model.id, "--map")
            Backend.ULTRALYTICS ->
                listOf(".venv-ultralytics/bin/python", "scripts/test_ultralytics.py", model.id, "--val")
        }
        launchProcess(command, "Validating ${model.id}…", clearLog = true)
    }

    fun runRealtime(model: ModelDef) {
        val command = when (model.backend) {
            Backend.DARKNET ->
                listOf("bash", "scripts/test.sh", model.id, "--stream")
            Backend.ULTRALYTICS ->
                listOf(
                    ".venv-ultralytics/bin/python", "scripts/test_ultralytics.py",
                    model.id, "--stream", "--conf", state.conf.toString()
                )
        }
        val env = if (model.backend == Backend.DARKNET) {
            mapOf("THRESH" to state.conf.toString())
        } else {
            emptyMap()
        }
        launchProcess(
            command,
            "Streaming ${model.id} (conf=${"%.2f".format(state.conf)})…",
            clearLog = true,
            env = env
        )
    }

    fun runExport() {
        launchProcess(
            listOf(
                ".venv-ultralytics/bin/python", "scripts/export_model.py",
                state.selectedModel.id, "--format", state.exportFormat
            ),
            "Exporting ${state.selectedModel.id} → ${state.exportFormat}…",
            clearLog = true
        )
    }

    fun stopProcess() {
        val proc = runningProc ?: return
        state.stopping = true
        appendLog(">>> stopping process …")
        proc.destroy()
    }

    fun handleDroppedFiles(files: List<File>) {
        val images = files.filter { it.extension.lowercase() in IMAGE_EXTS }
        val videos = files.filter { it.extension.lowercase() in VIDEO_EXTS }
        val before = pending.size
        enqueueImages(images)
        videos.forEach { extractVideo(it) }
        val skipped = files.size - images.size - videos.size
        appendLog(
            ">>> dropped ${files.size} file(s): ${pending.size - before} image(s), ${videos.size} video(s)" +
                if (skipped > 0) ", $skipped skipped" else ""
        )
    }

    fun browseAndEnqueue() {
        val files = pickFiles(
            "Add images or videos",
            (IMAGE_EXTS + VIDEO_EXTS).toTypedArray()
        )
        if (files.isEmpty()) return
        val images = files.filter { it.extension.lowercase() in IMAGE_EXTS }
        val videos = files.filter { it.extension.lowercase() in VIDEO_EXTS }
        val before = pending.size
        enqueueImages(images)
        videos.forEach { extractVideo(it) }
        val skipped = files.size - images.size - videos.size
        appendLog(
            ">>> added ${pending.size - before} image(s), ${videos.size} video(s)" +
                if (skipped > 0) ", $skipped skipped" else ""
        )
    }

    val handleDropped by androidx.compose.runtime.rememberUpdatedState<(List<File>) -> Unit> { files ->
        handleDroppedFiles(files)
    }

    // The whole window accepts a drop. AWT's DropTarget is used instead of
    // Compose's experimental onExternalDrag, which is unreliable on Wayland.
    DisposableEffect(window) {
        val listener = object : DropTargetAdapter() {
            override fun dragEnter(e: DropTargetDragEvent) {
                if (e.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                    e.acceptDrag(DnDConstants.ACTION_COPY)
                    state.dropHover = true
                } else {
                    e.rejectDrag()
                }
            }

            override fun dragExit(e: DropTargetEvent) {
                state.dropHover = false
            }

            override fun drop(e: DropTargetDropEvent) {
                state.dropHover = false
                try {
                    if (!e.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                        e.rejectDrop()
                        return
                    }
                    e.acceptDrop(DnDConstants.ACTION_COPY)
                    val data = e.getTransferable().getTransferData(DataFlavor.javaFileListFlavor)
                    val files = (data as? List<*>)?.filterIsInstance<File>() ?: emptyList()
                    e.dropComplete(true)
                    scope.launch(Dispatchers.IO) { handleDropped(files) }
                } catch (ex: Exception) {
                    appendLog(">>> drop error: ${ex.message}")
                    e.dropComplete(false)
                }
            }
        }
        val dropTarget = DropTarget(window, listener)
        onDispose {
            dropTarget.removeDropTargetListener(listener)
            window.dropTarget = null
        }
    }

    // Rescan the dataset only while its screen is open.
    LaunchedEffect(state.screen, datasetRefreshKey) {
        if (state.screen == AppScreen.DATASET) {
            datasetScanning = true
            val (items, stats) = withContext(Dispatchers.IO) { loadDatasetItems() }
            datasetItems = items
            datasetStats = stats
            datasetScanning = false
        }
    }

    // Counters only change when a run or a label write bumps statsTick; listing
    // 53k directory entries on every recomposition would be wasteful.
    val imageTotal = remember(statsTick) { imageCount() }
    val labelTotal = remember(statsTick) { labelCount() }
    val pendingRemaining = (pending.size - pendingIndex).coerceAtLeast(0)
    val currentPending = if (state.screen == AppScreen.WORKBENCH && pendingIndex < pending.size) {
        pending[pendingIndex]
    } else {
        null
    }

    val workbenchActions = WorkbenchActions(
        onSelectModel = { state.selectedModel = it },
        onTrain = { runTraining(state.selectedModel) },
        onBrowse = { browseAndEnqueue() },
        onManageDataset = {
            datasetActionMsg = null
            state.screen = AppScreen.DATASET
        },
        onTestImage = { runTestImage(state.selectedModel) },
        onValidate = { runValidate(state.selectedModel) },
        onRealtime = { runRealtime(state.selectedModel) },
        onStop = { stopProcess() },
        onConfChange = { state.conf = it },
        onExportFormat = { state.exportFormat = it },
        onExport = { runExport() },
        onClearLog = { state.clearLog() },
        onToggleTheme = {
            state.darkTheme = !state.darkTheme
            AppPreferences.setDarkTheme(state.darkTheme)
        }
    )

    fun runDatasetScript(command: List<String>, statusLabel: String, message: String) {
        if (state.busy) {
            datasetActionMsg = "A run is already in progress — stop it first."
            return
        }
        datasetActionMsg = message
        launchProcess(command, statusLabel, clearLog = false)
    }

    val datasetActions = DatasetActions(
        onBack = { state.screen = AppScreen.WORKBENCH },
        onRefresh = {
            datasetActionMsg = null
            datasetRefreshKey++
        },
        onAddImages = {
            val chosen = pickFiles(
                "Add images to the dataset",
                IMAGE_EXTS.toTypedArray()
            )
            if (chosen.isNotEmpty()) {
                enqueueImages(chosen)
                datasetRefreshKey++
                datasetActionMsg = "Queued ${chosen.size} image(s) — answer drone / no-drone on the workbench."
            }
        },
        onImportHuggingFace = {
            runDatasetScript(
                listOf("python3", "scripts/bootstrap_dataset.py"),
                "Importing HuggingFace dataset…",
                "Running bootstrap_dataset.py — progress is in the session log."
            )
        },
        onIntegrateDatasets = {
            runDatasetScript(
                listOf("python3", "scripts/integrate_datasets.py"),
                "Integrating DUT/DVB datasets…",
                "Running integrate_datasets.py — progress is in the session log."
            )
        },
        onResplit = {
            runDatasetScript(
                listOf("python3", "scripts/split_train_valid.py"),
                "Re-splitting train/val…",
                "Running split_train_valid.py — progress is in the session log."
            )
        },
        onCleanOrphans = {
            val orphans = countOrphanLabels()
            if (orphans == 0) {
                datasetActionMsg = "No orphan labels — nothing to clean."
            } else {
                state.confirm = PendingConfirm(
                    title = "Delete $orphans orphan label(s)?",
                    body = "These label files have no matching image and are ignored by " +
                        "training. This permanently deletes them.",
                    confirmLabel = "Delete $orphans label(s)"
                ) {
                    val cleaned = cleanOrphanLabels()
                    datasetRefreshKey++
                    refresh()
                    datasetActionMsg = "Cleaned $cleaned orphan label(s)."
                }
            }
        },
        onAnnotate = { item -> state.annotating = item.imageFile },
        onToggleNegative = { item ->
            val apply: () -> Unit = {
                writeLabelFor(item.imageFile, null)
                syncDatasetItem(item.imageFile)
                refresh()
                datasetActionMsg = "Set to background: ${item.imageFile.name}"
            }
            if (item.isPositive) {
                state.confirm = PendingConfirm(
                    title = "Erase the annotation?",
                    body = "${item.imageFile.name} has ${item.boxCount} drone box(es). " +
                        "Marking it as background deletes that label and turns the image into a negative.",
                    confirmLabel = "Erase and mark background",
                    action = apply
                )
            } else {
                apply()
            }
        },
        onDelete = { item ->
            state.confirm = PendingConfirm(
                title = "Delete this image?",
                body = "${item.imageFile.name} and its label will be permanently removed from the dataset.",
                confirmLabel = "Delete permanently"
            ) {
                deleteDatasetItem(item)
                dropDatasetItem(item)
                refresh()
                datasetActionMsg = "Deleted ${item.imageFile.name}"
            }
        }
    )

    Box(Modifier.fillMaxSize()) {
        when (state.screen) {
            AppScreen.WORKBENCH -> WorkbenchScreen(
                state = state,
                imageTotal = imageTotal,
                labelTotal = labelTotal,
                pendingCount = pendingRemaining,
                actions = workbenchActions
            )

            AppScreen.DATASET -> DatasetScreen(
                items = datasetItems,
                stats = datasetStats,
                scanning = datasetScanning,
                actionMessage = datasetActionMsg,
                actions = datasetActions,
                statusText = state.status,
                statusTone = state.statusTone,
                busy = state.busy,
                onViewLog = { state.screen = AppScreen.WORKBENCH }
            )
        }

        // Modal order (bottom to top): has-drone? -> annotation -> confirm.
        if (state.annotating == null && currentPending != null) {
            val target = currentPending
            DecisionOverlay(
                imageFile = target,
                onNo = {
                    writeLabelFor(target, null)
                    pendingIndex++
                    refresh()
                    syncDatasetItem(target)
                    appendLog(">>> marked no-drone (background): ${target.name}")
                },
                onYes = { state.annotating = target }
            )
        }

        state.annotating?.let { target ->
            AnnotationOverlay(
                imageFile = target,
                initialBox = readLabelBox(target),
                onSave = { box ->
                    writeLabelFor(target, box)
                    state.annotating = null
                    if (pendingIndex < pending.size && pending[pendingIndex] == target) {
                        pendingIndex++
                    }
                    refresh()
                    syncDatasetItem(target)
                    appendLog(">>> labeled drone on ${target.name}")
                },
                onCancel = { state.annotating = null }
            )
        }

        state.confirm?.let { pendingConfirm ->
            ConfirmOverlay(
                confirm = pendingConfirm,
                onDismiss = { state.confirm = null }
            )
        }
    }
}

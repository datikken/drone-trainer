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
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.dronetrainer.data.ACTIVE_DATASET
import com.dronetrainer.data.Backend
import com.dronetrainer.data.DatasetItem
import com.dronetrainer.data.DatasetStats
import com.dronetrainer.data.IMAGE_EXTS
import com.dronetrainer.data.ModelDef
import com.dronetrainer.data.PROJECT_ROOT
import com.dronetrainer.data.VIDEO_EXTS
import com.dronetrainer.data.WAREHOUSE
import com.dronetrainer.data.WarehouseDataset
import com.dronetrainer.data.WarehouseDatasetInfo
import com.dronetrainer.data.WeightArtifact
import com.dronetrainer.data.addImage
import com.dronetrainer.data.formatCount
import com.dronetrainer.data.cleanOrphanLabels
import com.dronetrainer.data.countOrphanLabels
import com.dronetrainer.data.deleteDatasetItem
import com.dronetrainer.data.imageCount
import com.dronetrainer.data.labelCount
import com.dronetrainer.data.loadDatasetItems
import com.dronetrainer.data.readLabelBox
import com.dronetrainer.data.relabelItem
import com.dronetrainer.data.statsOf
import com.dronetrainer.data.withoutItem
import com.dronetrainer.data.uniqueVideoStem
import com.dronetrainer.data.useDataset
import com.dronetrainer.data.writeLabelFor
import com.dronetrainer.ui.AnnotationOverlay
import com.dronetrainer.ui.ConfirmOverlay
import com.dronetrainer.ui.DatasetActions
import com.dronetrainer.ui.DatasetEditorOverlay
import com.dronetrainer.ui.DatasetScreen
import com.dronetrainer.ui.DecisionOverlay
import com.dronetrainer.ui.DetectionProcessOverlay
import com.dronetrainer.ui.TestResultOverlay
import com.dronetrainer.ui.DroneTrainerTheme
import com.dronetrainer.ui.FilePickerMode
import com.dronetrainer.ui.FilePickerOverlay
import com.dronetrainer.ui.FilePickerRequest
import com.dronetrainer.ui.PendingFilePick
import com.dronetrainer.ui.WarehouseActions
import com.dronetrainer.ui.WarehouseScreen
import com.dronetrainer.ui.formatBytes
import com.dronetrainer.ui.formatTimestamp
import com.dronetrainer.ui.WorkbenchActions
import com.dronetrainer.ui.WorkbenchScreen
import java.awt.Desktop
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
    val state = remember {
        TrainerUiState(darkTheme = AppPreferences.darkThemeOr(systemDark)).also { ui ->
            // Create/attach the warehouse before the UI reads dataset counts.
            // On the first run this renames the legacy dataset/ images+labels
            // into warehouse/datasets/<id>/ and leaves symlinks in their place.
            runCatching { WAREHOUSE.bootstrap() }
                .onSuccess { dataset ->
                    useDataset(dataset)
                    ui.appendLog(">>> warehouse: active dataset \"${dataset.name}\" — ${dataset.dir.absolutePath}")
                }
                .onFailure { error ->
                    ui.appendLog(">>> warehouse unavailable: ${error.message}")
                }
        }
    }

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
                    event.isCtrlPressed && event.isShiftPressed && event.key == Key.D -> {
                        if (state.confirm == null && state.annotating == null && state.filePicker == null) {
                            state.screen = AppScreen.WAREHOUSE
                            true
                        } else {
                            false
                        }
                    }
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

    // Warehouse library: datasets, archived weights, and the active mount.
    var activeWarehouseDataset by remember { mutableStateOf(ACTIVE_DATASET) }
    var warehouseInfos by remember { mutableStateOf<List<WarehouseDatasetInfo>>(emptyList()) }
    var warehouseWeights by remember { mutableStateOf<List<WeightArtifact>>(emptyList()) }
    var warehouseBusy by remember { mutableStateOf(false) }
    var warehouseMessage by remember { mutableStateOf<String?>(null) }
    var warehouseRefreshKey by remember { mutableStateOf(0) }
    var datasetEditor by remember { mutableStateOf<DatasetEditor?>(null) }

    fun refresh() {
        statsTick++
    }

    // Targeted updates: after a single label change, re-read just that item
    // and recompute stats from the in-memory list. Scanning all 53k images
    // for every annotation would make the labeling loop crawl.
    fun syncDatasetItem(imageFile: File) {
        val updated = relabelItem(datasetItems, imageFile)
        if (updated == null) {
            // Not loaded (for example, labeling from the workbench): the next
            // open of the manager scans anyway, so just let it re-read later.
            datasetRefreshKey++
            return
        }
        datasetItems = updated
        datasetStats = statsOf(updated)
    }

    fun dropDatasetItem(item: DatasetItem) {
        if (datasetItems.isEmpty()) {
            datasetRefreshKey++
            return
        }
        val updated = withoutItem(datasetItems, item.imageFile)
        datasetItems = updated
        datasetStats = statsOf(updated)
    }

    fun appendLog(line: String) {
        state.appendLog(line)
    }

    fun runPreflight(model: ModelDef, clearLog: Boolean = true, onPassed: (() -> Unit)? = null) {
        if (state.busy) return

        state.busy = true
        state.stopping = false
        state.preflightReady = false
        state.preflightPassed = false
        state.preflightMessage = "Checking ${model.id} and the active dataset…"
        state.setStatus("Running preflight…", StatusTone.INFO)
        if (clearLog) state.clearLog()
        appendLog(">>> validating ${model.id} against the active warehouse dataset")

        scope.launch(Dispatchers.IO) {
            var proc: Process? = null
            var passed = false
            val failures = mutableListOf<String>()
            try {
                val python = File(PROJECT_ROOT, ".venv-ultralytics/bin/python")
                val executable = if (python.isFile) python.absolutePath else "python3"
                val command = listOf(
                    executable,
                    "scripts/verify_training.py",
                    model.id,
                    "--skip-image-decode"
                )
                appendLog(">>> " + command.joinToString(" "))
                val builder = ProcessBuilder(command)
                    .directory(PROJECT_ROOT)
                    .redirectErrorStream(true)
                proc = builder.start()
                runningProc = proc
                proc.inputStream.bufferedReader().forEachLine { line ->
                    appendLog(line)
                    if (line.startsWith("[FAIL]")) failures.add(line.removePrefix("[FAIL]").trim())
                }
                val code = proc.waitFor()
                passed = code == 0
                withContext(Dispatchers.Main) {
                    state.preflightReady = true
                    state.preflightPassed = passed
                    if (passed) {
                        state.preflightMessage = "Preflight passed. This is ready to run."
                        state.setStatus("Preflight passed", StatusTone.SUCCESS)
                    } else {
                        val first = failures.firstOrNull() ?: "training preflight reported failures"
                        state.preflightMessage = "Preflight failed: $first"
                        state.setStatus("Preflight failed", StatusTone.ERROR)
                    }
                }
            } catch (error: Exception) {
                val message = error.message ?: error.javaClass.simpleName
                appendLog(">>> preflight error: $message")
                withContext(Dispatchers.Main) {
                    state.preflightReady = true
                    state.preflightPassed = false
                    state.preflightMessage = "Preflight failed: $message"
                    state.setStatus("Preflight failed", StatusTone.ERROR)
                }
            } finally {
                withContext(Dispatchers.Main) {
                    if (runningProc === proc) runningProc = null
                    state.stopping = false
                    state.busy = false
                    if (passed) onPassed?.invoke()
                }
            }
        }
    }

    /** App-side switch after the warehouse has mounted a dataset. */
    fun switchActiveDataset(dataset: WarehouseDataset, openImages: Boolean) {
        useDataset(dataset)
        activeWarehouseDataset = dataset
        // Drop the previous dataset's scanned page.
        datasetItems = emptyList()
        datasetStats = DatasetStats()
        datasetActionMsg = null
        refresh()
        datasetRefreshKey++
        if (openImages) {
            state.datasetReturnToWarehouse = true
            state.screen = AppScreen.DATASET
        }
    }

    fun activateWarehouseDataset(info: WarehouseDatasetInfo, openImages: Boolean) {
        if (state.busy) {
            warehouseMessage = "Stop the running process before switching datasets."
            return
        }
        if (activeWarehouseDataset?.id == info.dataset.id) {
            if (openImages) {
                state.datasetReturnToWarehouse = true
                state.screen = AppScreen.DATASET
            }
            return
        }
        scope.launch(Dispatchers.IO) {
            runCatching { WAREHOUSE.activate(info.dataset.id) }
                .onSuccess { dataset ->
                    withContext(Dispatchers.Main) {
                        switchActiveDataset(dataset, openImages)
                        warehouseMessage = "Activated \"${dataset.name}\"."
                        warehouseRefreshKey++
                        runPreflight(state.selectedModel, clearLog = false)
                    }
                }
                .onFailure { error ->
                    withContext(Dispatchers.Main) {
                        warehouseMessage = "Could not switch dataset: ${error.message}"
                    }
                }
        }
    }

    /**
     * Opens the in-app file picker. It is a Compose overlay rather than a
     * Swing file dialog, so it follows the window's theme and reflows with it;
     * the selection therefore arrives through [onPicked] instead of being
     * returned from this call.
     */
    fun pickFiles(
        title: String,
        extensions: Array<String>,
        multi: Boolean = true,
        mode: FilePickerMode = FilePickerMode.OPEN,
        initialDirectory: File? = null,
        suggestedName: String = "",
        confirmVerb: String = "Open",
        onPicked: (List<File>) -> Unit
    ) {
        state.filePicker = PendingFilePick(
            request = FilePickerRequest(
                title = title,
                mode = mode,
                multiSelection = multi,
                extensions = extensions.toList(),
                initialDirectory = initialDirectory,
                suggestedName = suggestedName,
                confirmVerb = confirmVerb
            ),
            onPicked = onPicked
        )
    }

    fun enqueueImages(files: List<File>) {
        if (files.isEmpty()) return
        // Copying a folder's worth of full-size photographs takes long enough
        // that it must not run on the UI thread; only the queue update comes back.
        scope.launch(Dispatchers.IO) {
            val added = files.mapNotNull { file -> runCatching { addImage(file) }.getOrNull() }
            withContext(Dispatchers.Main) {
                if (added.isNotEmpty()) {
                    pending.addAll(added)
                    refresh()
                }
                val failed = files.size - added.size
                if (failed > 0) appendLog(">>> $failed file(s) could not be copied into the dataset")
            }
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
        env: Map<String, String> = emptyMap(),
        onLine: ((String) -> Unit)? = null,
        onSuccess: (() -> Unit)? = null,
        onFailure: (() -> Unit)? = null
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
                proc.inputStream.bufferedReader().forEachLine { line ->
                    appendLog(line)
                    onLine?.invoke(line)
                }
                val code = proc.waitFor()
                if (state.stopping) {
                    appendLog(">>> stopped")
                    state.setStatus("Stopped", StatusTone.WARNING)
                    onFailure?.invoke()
                } else {
                    appendLog(">>> finished with exit code $code")
                    state.setStatus(
                        if (code == 0) "Done" else "Failed (exit $code)",
                        if (code == 0) StatusTone.SUCCESS else StatusTone.ERROR
                    )
                    if (code == 0) {
                        runCatching { onSuccess?.invoke() }
                            .onFailure { appendLog(">>> post-run step failed: ${it.message}") }
                    } else {
                        onFailure?.invoke()
                    }
                }
            } catch (e: Exception) {
                appendLog(">>> error: ${e.message}")
                state.setStatus("Error: ${e.message ?: "process failed"}", StatusTone.ERROR)
                onFailure?.invoke()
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
        runPreflight(model, clearLog = true) {
            val command = when (model.backend) {
                Backend.DARKNET ->
                    listOf("bash", "scripts/train.sh", model.id)
                Backend.ULTRALYTICS ->
                    listOf(".venv-ultralytics/bin/python", "scripts/train_ultralytics.py", model.id)
            }
            val datasetAtStart = ACTIVE_DATASET
            launchProcess(command, "Training ${model.id}…", clearLog = true) {
            // Archive the freshly trained weights in the warehouse, tagged with
            // the dataset that was mounted when the run started.
                val weights = when (model.backend) {
                    Backend.DARKNET -> File(PROJECT_ROOT, "backup/${model.id}-drone_final.weights")
                    Backend.ULTRALYTICS -> File(PROJECT_ROOT, "runs/${model.id}/weights/best.pt")
                }
                if (!weights.isFile) {
                    appendLog(">>> weights not found at ${weights.absolutePath}; nothing archived")
                } else {
                    runCatching {
                        WAREHOUSE.archiveWeights(
                            model = model.id,
                            dataset = datasetAtStart,
                            source = weights,
                            note = "Trained in Drone Trainer"
                        )
                    }.onSuccess { artifact ->
                        appendLog(">>> weights archived: ${artifact.file.absolutePath}")
                        warehouseRefreshKey++
                    }.onFailure { error ->
                        appendLog(">>> weights archive failed: ${error.message}")
                    }
                }
            }
        }
    }

    fun startTestImage(model: ModelDef, image: File) {
        val tempOut = File(PROJECT_ROOT, "runs/test_predict_temp.jpg")
        if (tempOut.exists()) tempOut.delete()

        val command = when (model.backend) {
            Backend.DARKNET ->
                listOf("bash", "scripts/test.sh", model.id, image.absolutePath, "--out", tempOut.absolutePath)
            Backend.ULTRALYTICS ->
                listOf(
                    ".venv-ultralytics/bin/python", "scripts/test_ultralytics.py",
                    model.id, "--image", image.absolutePath, "--conf", state.conf.toString(),
                    "--out", tempOut.absolutePath
                )
        }

        val parsedDetections = mutableListOf<DetectionBox>()
        val startTime = System.currentTimeMillis()
        state.testingProcess = TestingProcess(image, model, startTime)

        launchProcess(
            command = command,
            statusLabel = "Testing ${model.id}…",
            clearLog = true,
            onLine = { line ->
                parseDetectionLine(line)?.let(parsedDetections::add)
            },
            onSuccess = {
                val duration = System.currentTimeMillis() - startTime
                val candidateOut = when {
                    tempOut.isFile && tempOut.length() > 0L -> tempOut
                    File(PROJECT_ROOT, "runs/darknet-predict/predictions.jpg").isFile -> File(PROJECT_ROOT, "runs/darknet-predict/predictions.jpg")
                    File(PROJECT_ROOT, "runs/${model.id}-predict/${image.name}").isFile -> File(PROJECT_ROOT, "runs/${model.id}-predict/${image.name}")
                    else -> null
                }

                if (candidateOut != null) {
                    runCatching {
                        WAREHOUSE.saveProcessedImage(candidateOut, model.id, image.name)
                    }.onSuccess { warehouseFile ->
                        state.testResult = TestResult(
                            inputImage = image,
                            outputFile = warehouseFile,
                            model = model,
                            confidence = state.conf,
                            detections = parsedDetections.toList(),
                            durationMs = duration,
                            savedInWarehouse = true
                        )
                        appendLog(">>> stored processed image in warehouse: ${warehouseFile.absolutePath}")
                        warehouseRefreshKey++
                    }.onFailure { err ->
                        appendLog(">>> failed to save processed image to warehouse: ${err.message}")
                        state.setStatus("Processed image could not be stored", StatusTone.ERROR)
                    }
                } else {
                    appendLog(">>> output prediction image was not produced by detector")
                    state.setStatus("Detection output image was not produced", StatusTone.ERROR)
                }
                state.testingProcess = null
            },
            onFailure = { state.testingProcess = null }
        )
    }

    fun runTestImage(model: ModelDef) {
        runPreflight(model, clearLog = true) {
            pickFiles(
                title = "Choose an image to test",
                extensions = arrayOf("jpg", "jpeg", "png", "bmp", "webp"),
                multi = false,
                confirmVerb = "Test"
            ) { picked ->
                val image = picked.firstOrNull() ?: return@pickFiles
                startTestImage(model, image)
            }
        }
    }

    fun runTestVideo(model: ModelDef) {
        runPreflight(model, clearLog = true) {
            pickFiles(
                title = "Choose a video to test",
                extensions = VIDEO_EXTS.sorted().toTypedArray(),
                multi = false,
                confirmVerb = "Test"
            ) { picked ->
                val video = picked.firstOrNull() ?: return@pickFiles
                val tempOut = File(PROJECT_ROOT, "runs/test_predict_temp.mp4")
                tempOut.delete()

                val command = when (model.backend) {
                    Backend.DARKNET ->
                        listOf(
                            "bash", "scripts/test.sh", model.id,
                            "--video", video.absolutePath,
                            "--out", tempOut.absolutePath
                        )
                    Backend.ULTRALYTICS ->
                        listOf(
                            ".venv-ultralytics/bin/python", "scripts/test_ultralytics.py",
                            model.id, "--video", video.absolutePath,
                            "--conf", state.conf.toString(),
                            "--out", tempOut.absolutePath
                        )
                }

                launchProcess(
                    command = command,
                    statusLabel = "Testing ${model.id} on video…",
                    clearLog = true,
                    onSuccess = {
                        if (tempOut.isFile && tempOut.length() > 0L) {
                            runCatching {
                                WAREHOUSE.saveProcessedImage(tempOut, model.id, video.name)
                            }.onSuccess { warehouseFile ->
                                appendLog(">>> annotated video stored in warehouse: ${warehouseFile.absolutePath}")
                                warehouseRefreshKey++
                            }.onFailure { error ->
                                appendLog(">>> failed to store processed video: ${error.message}")
                                state.setStatus("Processed video could not be stored", StatusTone.ERROR)
                            }
                        } else {
                            appendLog(">>> annotated video was not produced")
                            state.setStatus("Detection output video was not produced", StatusTone.ERROR)
                        }
                    }
                )
            }
        }
    }

    fun runValidate(model: ModelDef) {
        runPreflight(model, clearLog = true) {
            val command = when (model.backend) {
                Backend.DARKNET ->
                    listOf("bash", "scripts/test.sh", model.id, "--map")
                Backend.ULTRALYTICS ->
                    listOf(".venv-ultralytics/bin/python", "scripts/test_ultralytics.py", model.id, "--val")
            }
            launchProcess(command, "Validating ${model.id}…", clearLog = true)
        }
    }

    fun runRealtime(model: ModelDef) {
        runPreflight(model, clearLog = true) {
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
    }

    fun runExport() {
        val model = state.selectedModel
        runPreflight(model, clearLog = true) {
            launchProcess(
                listOf(
                    ".venv-ultralytics/bin/python", "scripts/export_model.py",
                    model.id, "--format", state.exportFormat
                ),
                "Exporting ${model.id} → ${state.exportFormat}…",
                clearLog = true
            )
        }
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
        enqueueImages(images)
        videos.forEach { extractVideo(it) }
        val skipped = files.size - images.size - videos.size
        appendLog(
            ">>> dropped ${files.size} file(s): ${images.size} image(s), ${videos.size} video(s)" +
                if (skipped > 0) ", $skipped skipped" else ""
        )
    }

    fun browseAndEnqueue() {
        pickFiles(
            title = "Add images or videos",
            extensions = (IMAGE_EXTS + VIDEO_EXTS).toTypedArray(),
            confirmVerb = "Add"
        ) { files ->
            if (files.isEmpty()) return@pickFiles
            val images = files.filter { it.extension.lowercase() in IMAGE_EXTS }
            val videos = files.filter { it.extension.lowercase() in VIDEO_EXTS }
            enqueueImages(images)
            videos.forEach { extractVideo(it) }
            val skipped = files.size - images.size - videos.size
            appendLog(
                ">>> added ${images.size} image(s), ${videos.size} video(s)" +
                    if (skipped > 0) ", $skipped skipped" else ""
            )
        }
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

    // Load the warehouse library whenever its screen is shown or an action
    // changes it. Counts are computed off the UI thread.
    LaunchedEffect(state.screen, warehouseRefreshKey) {
        if (state.screen != AppScreen.WAREHOUSE) return@LaunchedEffect
        warehouseBusy = true
        val infos = withContext(Dispatchers.IO) { WAREHOUSE.listDatasetInfos() }
        val artifacts = withContext(Dispatchers.IO) { WAREHOUSE.listWeights() }
        warehouseInfos = infos
        warehouseWeights = artifacts
        activeWarehouseDataset = WAREHOUSE.activeDataset() ?: activeWarehouseDataset
        warehouseBusy = false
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

    LaunchedEffect(Unit) {
        runPreflight(state.selectedModel, clearLog = true)
    }

    val workbenchActions = WorkbenchActions(
        onSelectModel = {
            state.selectedModel = it
            runPreflight(it, clearLog = false)
        },
        onTrain = { runTraining(state.selectedModel) },
        onBrowse = { browseAndEnqueue() },
        onManageDataset = {
            state.datasetReturnToWarehouse = false
            datasetActionMsg = null
            state.screen = AppScreen.DATASET
        },
        onOpenWarehouse = {
            warehouseMessage = null
            state.screen = AppScreen.WAREHOUSE
        },
        onTestImage = { runTestImage(state.selectedModel) },
        onTestVideo = { runTestVideo(state.selectedModel) },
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
        onBack = {
            state.screen = if (state.datasetReturnToWarehouse) AppScreen.WAREHOUSE else AppScreen.WORKBENCH
            state.datasetReturnToWarehouse = false
        },
        onOpenWarehouse = {
            state.datasetReturnToWarehouse = false
            state.screen = AppScreen.WAREHOUSE
        },
        onRefresh = {
            datasetActionMsg = null
            datasetRefreshKey++
        },
        onAddImages = {
            pickFiles(
                title = "Add images to the dataset",
                extensions = IMAGE_EXTS.toTypedArray(),
                confirmVerb = "Add"
            ) { chosen ->
                if (chosen.isNotEmpty()) {
                    enqueueImages(chosen)
                    datasetRefreshKey++
                    datasetActionMsg = "Queued ${chosen.size} image(s) — answer drone / no-drone on the workbench."
                }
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

    val warehouseActions = WarehouseActions(
        onBack = { state.screen = AppScreen.WORKBENCH },
        onNewDataset = { datasetEditor = DatasetEditor(null, "New dataset", "Create") },
        onOpenDataset = { info -> activateWarehouseDataset(info, openImages = true) },
        onActivateDataset = { info -> activateWarehouseDataset(info, openImages = false) },
        onRenameDataset = { info ->
            datasetEditor = DatasetEditor(info.dataset, "Rename dataset", "Save")
        },
        onDeleteDataset = { info ->
            val dataset = info.dataset
            state.confirm = PendingConfirm(
                title = "Delete “${dataset.name}”?",
                body = "${formatCount(info.images)} images and ${formatCount(info.labels)} labels are " +
                    "moved to warehouse/.trash and then deleted. This cannot be undone.",
                confirmLabel = "Delete dataset"
            ) {
                scope.launch(Dispatchers.IO) {
                    try {
                        val trash = WAREHOUSE.deleteDataset(dataset.id)
                        withContext(Dispatchers.Main) {
                            warehouseMessage = "Deleted “${dataset.name}”."
                            warehouseRefreshKey++
                        }
                        WAREHOUSE.purge(trash)
                    } catch (error: Exception) {
                        withContext(Dispatchers.Main) {
                            warehouseMessage = "Delete failed: ${error.message}"
                        }
                    }
                }
            }
        },
        onOpenWeightsFolder = { artifact ->
            scope.launch(Dispatchers.IO) {
                runCatching { Desktop.getDesktop().open(artifact.dir) }
                    .onFailure { error ->
                        withContext(Dispatchers.Main) {
                            warehouseMessage = "Could not open folder: ${error.message}"
                        }
                    }
            }
        },
        onDeleteWeights = { artifact ->
            state.confirm = PendingConfirm(
                title = "Delete these weights?",
                body = "${artifact.file.name} (${formatBytes(artifact.sizeBytes)}, " +
                    "${formatTimestamp(artifact.createdAt)}) will be removed from warehouse/weights.",
                confirmLabel = "Delete weights"
            ) {
                scope.launch(Dispatchers.IO) {
                    runCatching { WAREHOUSE.deleteWeights(artifact) }
                        .onSuccess {
                            withContext(Dispatchers.Main) {
                                warehouseMessage = "Deleted ${artifact.file.name}."
                                warehouseRefreshKey++
                            }
                        }
                        .onFailure { error ->
                            withContext(Dispatchers.Main) {
                                warehouseMessage = "Delete failed: ${error.message}"
                            }
                        }
                }
            }
        },
        onRefresh = {
            warehouseMessage = null
            warehouseRefreshKey++
        }
    )

    Box(Modifier.fillMaxSize()) {
        when (state.screen) {
            AppScreen.WORKBENCH -> WorkbenchScreen(
                state = state,
                imageTotal = imageTotal,
                labelTotal = labelTotal,
                pendingCount = pendingRemaining,
                actions = workbenchActions,
                activeDatasetName = activeWarehouseDataset?.name
            )

            AppScreen.DATASET -> DatasetScreen(
                items = datasetItems,
                stats = datasetStats,
                scanning = datasetScanning,
                actionMessage = datasetActionMsg,
                actions = datasetActions,
                datasetName = activeWarehouseDataset?.name,
                statusText = state.status,
                statusTone = state.statusTone,
                busy = state.busy,
                onViewLog = { state.screen = AppScreen.WORKBENCH }
            )

            AppScreen.WAREHOUSE -> WarehouseScreen(
                datasets = warehouseInfos,
                weights = warehouseWeights,
                activeDatasetId = activeWarehouseDataset?.id,
                busy = warehouseBusy,
                message = warehouseMessage,
                actions = warehouseActions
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

        datasetEditor?.let { editor ->
            DatasetEditorOverlay(
                title = editor.title,
                confirmLabel = editor.confirmLabel,
                initialName = editor.existing?.name ?: "",
                initialDescription = editor.existing?.description ?: "",
                initialClassNames = (
                    editor.existing?.classNames ?: activeWarehouseDataset?.classNames ?: listOf("drone")
                ).joinToString("\n"),
                onCancel = { datasetEditor = null },
                onConfirm = { name, description, classNames ->
                    val existing = editor.existing
                    datasetEditor = null
                    scope.launch(Dispatchers.IO) {
                        runCatching {
                            if (existing == null) {
                                val created = WAREHOUSE.createDataset(name, description, classNames)
                                if (!state.busy) WAREHOUSE.activate(created.id)
                                created to true
                            } else {
                                WAREHOUSE.updateDataset(existing.id, name, description, classNames) to false
                            }
                        }.onSuccess { (dataset, isNew) ->
                            withContext(Dispatchers.Main) {
                                if (isNew) {
                                    if (!state.busy) {
                                        switchActiveDataset(dataset, openImages = false)
                                        warehouseMessage = "Created “${dataset.name}” and made it active."
                                    } else {
                                        warehouseMessage = "Created “${dataset.name}”; stop the run to activate it."
                                    }
                                } else {
                                    if (activeWarehouseDataset?.id == dataset.id) {
                                        activeWarehouseDataset = dataset
                                    }
                                    warehouseMessage = "Saved “${dataset.name}”."
                                }
                                warehouseRefreshKey++
                                runPreflight(state.selectedModel, clearLog = false)
                            }
                        }.onFailure { error ->
                            withContext(Dispatchers.Main) {
                                warehouseMessage = "Save failed: ${error.message}"
                            }
                        }
                    }
                }
            )
        }

        state.testingProcess?.let { process ->
            DetectionProcessOverlay(
                process = process,
                onStop = {
                    stopProcess()
                    state.testingProcess = null
                }
            )
        }

        state.testResult?.let { result ->
            TestResultOverlay(
                result = result,
                onDismiss = { state.testResult = null },
                onOpenFolder = {
                    runCatching {
                        val folder = result.outputFile.parentFile ?: WAREHOUSE.processedDir
                        if (Desktop.isDesktopSupported()) {
                            Desktop.getDesktop().open(folder)
                        }
                    }.onFailure { err ->
                        appendLog(">>> failed to open folder: ${err.message}")
                    }
                },
                onSaveAs = {
                    pickFiles(
                        title = "Save copy of processed image",
                        extensions = arrayOf("jpg", "jpeg", "png", "bmp"),
                        multi = false,
                        mode = FilePickerMode.SAVE,
                        initialDirectory = result.inputImage.parentFile,
                        suggestedName = "${result.inputImage.nameWithoutExtension}_processed.${result.outputFile.extension.ifBlank { "jpg" }}",
                        confirmVerb = "Save"
                    ) { targetFiles ->
                        val target = targetFiles.firstOrNull() ?: return@pickFiles
                        runCatching {
                            result.outputFile.copyTo(target, overwrite = true)
                        }.onSuccess {
                            appendLog(">>> copy saved to ${target.absolutePath}")
                            state.setStatus("Saved copy to ${target.name}", StatusTone.SUCCESS)
                        }.onFailure { err ->
                            appendLog(">>> failed to save copy: ${err.message}")
                            state.setStatus("Save failed: ${err.message}", StatusTone.ERROR)
                        }
                    }
                }
            )
        }

        // The file picker is the topmost modal: picking a file can chain into
        // another picker (test image -> save prediction), so it renders last.
        state.filePicker?.let { picker ->
            FilePickerOverlay(
                request = picker.request,
                onPicked = { files ->
                    state.filePicker = null
                    picker.onPicked(files)
                },
                onCancel = { state.filePicker = null }
            )
        }
    }
}

/** Create/rename dialog payload for the warehouse library. */
private data class DatasetEditor(
    val existing: WarehouseDataset?,
    val title: String,
    val confirmLabel: String
)

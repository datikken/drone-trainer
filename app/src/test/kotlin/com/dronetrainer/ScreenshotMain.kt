package com.dronetrainer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import com.dronetrainer.data.DatasetItem
import com.dronetrainer.data.DatasetStats
import com.dronetrainer.data.IMAGE_EXTS
import com.dronetrainer.data.IMAGES_DIR
import com.dronetrainer.data.LABELS_DIR
import com.dronetrainer.data.MODELS
import com.dronetrainer.data.VIDEO_EXTS
import com.dronetrainer.data.WarehouseDataset
import com.dronetrainer.data.WarehouseDatasetInfo
import com.dronetrainer.data.WeightArtifact
import com.dronetrainer.data.readLabelBox
import com.dronetrainer.ui.AnnotationOverlay
import com.dronetrainer.ui.ConfirmOverlay
import com.dronetrainer.ui.DatasetActions
import com.dronetrainer.ui.DatasetScreen
import com.dronetrainer.ui.DatasetEditorOverlay
import com.dronetrainer.ui.DecisionOverlay
import com.dronetrainer.ui.DroneTrainerTheme
import com.dronetrainer.ui.FilePickerMode
import com.dronetrainer.ui.FilePickerOverlay
import com.dronetrainer.ui.FilePickerRequest
import com.dronetrainer.ui.WarehouseActions
import com.dronetrainer.ui.WarehouseScreen
import com.dronetrainer.ui.WorkbenchActions
import com.dronetrainer.ui.WorkbenchScreen
import java.io.File
import java.io.RandomAccessFile
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.EncodedImageFormat

/**
 * Renders the adaptive screens off-screen at several window sizes so layout
 * regressions can be reviewed without opening a window.
 *
 * Run with: gradle screenshots
 */

private val demoLog = listOf(
    ">>> .venv-ultralytics/bin/python scripts/train_ultralytics.py yolov11n",
    "Ultralytics 8.3.40  Python-3.11.9  torch-2.5.1+cu124  CUDA:0 (NVIDIA GeForce RTX 5050, 8188MiB)",
    "train: Scanning /home/kintoki/Documents/drone-trainer/dataset/train.txt... 42,798 images, 3,664 backgrounds",
    "val: Scanning /home/kintoki/Documents/drone-trainer/dataset/valid.txt... 10,700 images, 916 backgrounds",
    "Starting training for 100 epochs...",
    "      Epoch    GPU_mem   box_loss   cls_loss   dfl_loss  Instances       Size",
    "       1/100      3.42G      1.284      2.107      1.663        318        640",
    "                 Class     Images  Instances      Box(P          R      mAP50  mAP50-95)",
    "                   all      10700      18126      0.712      0.604      0.663      0.371",
    "       2/100      3.42G      1.192      1.874      1.541        402        640",
    "                 Class     Images  Instances      Box(P          R      mAP50  mAP50-95)",
    "                   all      10700      18126      0.789      0.671      0.742      0.443",
    ">>> dataset counters refreshed: 53,498 images / 48,902 labels",
    "       3/100      3.43G      1.104      1.702      1.489        355        640"
)

private fun demoState(busy: Boolean = true): TrainerUiState = TrainerUiState().apply {
    selectedModel = MODELS.first { it.id == "yolov11n" }
    conf = 0.35f
    this.busy = busy
    if (busy) {
        status = "Training yolov11n…"
        statusTone = StatusTone.INFO
    } else {
        status = "Idle"
        statusTone = StatusTone.NEUTRAL
    }
    log.addAll(demoLog)
}

private fun demoItems(): List<DatasetItem> {
    val images = IMAGES_DIR
        .listFiles { f -> f.isFile && f.extension.lowercase() in IMAGE_EXTS }
        ?.sortedBy { it.name }
        ?.take(30)
        ?: emptyList()

    return images.mapIndexed { index, img ->
        val label = File(LABELS_DIR, img.nameWithoutExtension + ".txt")
        val hasLabel = label.exists()
        val boxes = if (hasLabel) label.readLines().count { it.isNotBlank() } else 0
        DatasetItem(
            imageFile = img,
            labelFile = label,
            hasLabelFile = hasLabel,
            boxCount = boxes,
            isTrain = index % 5 != 0,
            isVal = index % 5 == 0
        )
    }
}

private fun demoStats(): DatasetStats = DatasetStats(
    totalImages = 53_498,
    positiveCount = 44_120,
    negativeCount = 4_580,
    unlabeledCount = 4_798,
    totalBoxes = 52_311,
    trainCount = 42_798,
    valCount = 10_700
)

private fun demoWarehouseDatasets(): List<WarehouseDatasetInfo> {
    val now = System.currentTimeMillis()
    fun record(id: String, name: String, description: String, created: Long, updated: Long) =
        WarehouseDataset(id, name, description, created, updated, File("/tmp/warehouse/datasets/$id"))
    return listOf(
        WarehouseDatasetInfo(
            record(
                "drone-dataset",
                "Drone dataset",
                "Mixed public datasets plus user-added images",
                now - 3 * 86_400_000L,
                now - 3_600_000L
            ),
            53_498,
            53_499
        ),
        WarehouseDatasetInfo(
            record(
                "night-flights",
                "Night flights",
                "Thermal and RGB clips from the back garden",
                now - 86_400_000L,
                now - 86_400_000L
            ),
            1_240,
            1_180
        ),
        WarehouseDatasetInfo(
            record(
                "warehouse-test",
                "Warehouse test",
                "Small fixture for the CRUD flow",
                now - 7_200_000L,
                now - 7_200_000L
            ),
            12,
            10
        )
    )
}

private fun demoWeights(): List<WeightArtifact> {
    val now = System.currentTimeMillis()
    fun sparse(name: String, bytes: Long): File = File.createTempFile("demo-$name", ".pt").apply {
        RandomAccessFile(this, "rw").use { it.setLength(bytes) }
        deleteOnExit()
    }
    return listOf(
        WeightArtifact(
            "yolov11n", "drone-dataset", "Drone dataset", now - 3_600_000L,
            sparse("best", 5_400_000L), "Trained in Drone Trainer"
        ),
        WeightArtifact(
            "yolov3-tiny", "drone-dataset", "Drone dataset", now - 86_400_000L,
            sparse("final", 34_700_000L), "Darknet training run"
        ),
        WeightArtifact(
            "yolov8s", "night-flights", "Night flights", now - 172_800_000L,
            sparse("best-night", 22_100_000L), "Trained in Drone Trainer"
        )
    )
}

private val workbenchActions = WorkbenchActions()
private val warehouseActions = WarehouseActions()

@OptIn(ExperimentalComposeUiApi::class)
private class Shooter(private val outDir: File) {

    fun shot(
        name: String,
        width: Int,
        height: Int,
        dark: Boolean = false,
        settleMillis: Long = 0L,
        content: @Composable () -> Unit
    ) {
        val scene = ImageComposeScene(
            width = width,
            height = height,
            density = Density(1f)
        ) {
            DroneTrainerTheme(darkTheme = dark) { content() }
        }
        try {
            // Several frames let onSizeChanged / LaunchedEffect work settle
            // (the annotation box is placed after the first measure; the file
            // picker scans its folder on a background thread).
            var image = scene.render()
            if (settleMillis > 0L) {
                repeat(4) { frame ->
                    Thread.sleep(settleMillis / 4)
                    image = scene.render(frame * 16_000_000L)
                }
            } else {
                repeat(4) { frame -> image = scene.render(frame * 16_000_000L) }
            }
            val data = image.encodeToData(EncodedImageFormat.PNG)
                ?: error("Could not encode $name as PNG")
            val file = File(outDir, "$name.png")
            file.writeBytes(data.bytes)
            println("wrote ${file.name}  ${width}x$height  dark=$dark")
        } finally {
            scene.close()
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    val outDir = File(args.firstOrNull() ?: "build/screenshots").apply { mkdirs() }
    val shooter = Shooter(outDir)
    val items = demoItems()
    val stats = demoStats()
    val datasetActions = DatasetActions()
    val positive = items.firstOrNull { it.isPositive } ?: items.first()
    val unlabeled = items.firstOrNull { it.isUnlabeled } ?: items.first()

    // Workbench: compact / medium / expanded / large-dark
    for ((name, w, h, dark) in listOf(
        Quad("01-workbench-compact", 460, 900, false),
        Quad("02-workbench-medium", 780, 900, false),
        Quad("03-workbench-expanded", 1180, 840, false),
        Quad("04-workbench-large-dark", 1600, 1000, true),
        Quad("05-workbench-short", 700, 560, false)
    )) {
        shooter.shot(name, w, h, dark) {
            WorkbenchScreen(
                state = demoState(busy = true),
                imageTotal = 53_498,
                labelTotal = 48_902,
                pendingCount = 3,
                actions = workbenchActions
            )
        }
    }

    // Workbench idle (dark, medium)
    shooter.shot("06-workbench-idle-dark", 900, 800, true) {
        WorkbenchScreen(
            state = demoState(busy = false),
            imageTotal = 53_498,
            labelTotal = 48_902,
            pendingCount = 0,
            actions = workbenchActions
        )
    }

    // Dataset manager: compact / large dark
    shooter.shot("07-dataset-compact", 520, 900, false) {
        DatasetScreen(
            items = items,
            stats = stats,
            scanning = false,
            actionMessage = "Queued 4 image(s) — answer drone / no-drone on the workbench.",
            actions = datasetActions
        )
    }
    shooter.shot("08-dataset-large-dark", 1500, 1000, true) {
        DatasetScreen(
            items = items,
            stats = stats,
            scanning = false,
            actionMessage = null,
            actions = datasetActions,
            busy = true,
            statusText = "Re-splitting train/val…",
            statusTone = StatusTone.INFO
        )
    }

    // Overlays over the workbench
    shooter.shot("09-decision-compact", 460, 820, false) {
        Box(Modifier.fillMaxSize()) {
            WorkbenchScreen(
                state = demoState(busy = false),
                imageTotal = 53_498,
                labelTotal = 48_902,
                pendingCount = 2,
                actions = workbenchActions
            )
            DecisionOverlay(unlabeled.imageFile, onNo = {}, onYes = {})
        }
    }

    shooter.shot("10-annotation-compact", 520, 780, false) {
        Box(Modifier.fillMaxSize()) {
            WorkbenchScreen(
                state = demoState(busy = false),
                imageTotal = 53_498,
                labelTotal = 48_902,
                pendingCount = 2,
                actions = workbenchActions
            )
            AnnotationOverlay(
                imageFile = positive.imageFile,
                initialBox = readLabelBox(positive.imageFile),
                onSave = {},
                onCancel = {}
            )
        }
    }

    shooter.shot("11-annotation-wide", 1400, 900, true) {
        Box(Modifier.fillMaxSize()) {
            DatasetScreen(
                items = items,
                stats = stats,
                scanning = false,
                actionMessage = null,
                actions = datasetActions
            )
            AnnotationOverlay(
                imageFile = positive.imageFile,
                initialBox = readLabelBox(positive.imageFile),
                onSave = {},
                onCancel = {}
            )
        }
    }

    shooter.shot("12-confirm-compact", 460, 820, false) {
        Box(Modifier.fillMaxSize()) {
            WorkbenchScreen(
                state = demoState(busy = false),
                imageTotal = 53_498,
                labelTotal = 48_902,
                pendingCount = 0,
                actions = workbenchActions
            )
            ConfirmOverlay(
                confirm = PendingConfirm(
                    title = "Delete this image?",
                    body = "mavvid_00318.jpg and its label will be permanently removed from the dataset.",
                    confirmLabel = "Delete permanently",
                    action = {}
                ),
                onDismiss = {}
            )
        }
    }

    val warehouseDatasets = demoWarehouseDatasets()
    val warehouseWeights = demoWeights()

    shooter.shot("14-warehouse-compact", 520, 900, false) {
        WarehouseScreen(
            datasets = warehouseDatasets,
            weights = warehouseWeights,
            activeDatasetId = "drone-dataset",
            busy = false,
            message = "Created “Night flights” and made it active.",
            actions = warehouseActions
        )
    }

    shooter.shot("15-warehouse-large-dark", 1500, 1000, true) {
        WarehouseScreen(
            datasets = warehouseDatasets,
            weights = warehouseWeights,
            activeDatasetId = "night-flights",
            busy = false,
            message = null,
            actions = warehouseActions
        )
    }

    shooter.shot("16-warehouse-editor", 520, 900, false) {
        Box(Modifier.fillMaxSize()) {
            WarehouseScreen(
                datasets = warehouseDatasets,
                weights = warehouseWeights,
                activeDatasetId = "drone-dataset",
                busy = false,
                message = null,
                actions = warehouseActions
            )
            DatasetEditorOverlay(
                title = "New dataset",
                confirmLabel = "Create",
                initialName = "Night flights",
                initialDescription = "Thermal and RGB clips from the back garden",
                onCancel = {},
                onConfirm = { _, _, _ -> }
            )
        }
    }

    // File picker overlay: compact open, expanded dark, and save mode.
    shooter.shot("17-picker-open-compact", 460, 860, false, settleMillis = 1600) {
        Box(Modifier.fillMaxSize()) {
            WorkbenchScreen(
                state = demoState(busy = false),
                imageTotal = 53_498,
                labelTotal = 48_902,
                pendingCount = 0,
                actions = workbenchActions
            )
            FilePickerOverlay(
                request = FilePickerRequest(
                    title = "Add images or videos",
                    extensions = (IMAGE_EXTS + VIDEO_EXTS).toList(),
                    multiSelection = true,
                    initialDirectory = IMAGES_DIR,
                    confirmVerb = "Add"
                ),
                onPicked = {},
                onCancel = {}
            )
        }
    }

    shooter.shot("18-picker-open-expanded-dark", 1280, 900, true, settleMillis = 1600) {
        Box(Modifier.fillMaxSize()) {
            DatasetScreen(
                items = items,
                stats = stats,
                scanning = false,
                actionMessage = null,
                actions = datasetActions
            )
            FilePickerOverlay(
                request = FilePickerRequest(
                    title = "Add images to the dataset",
                    extensions = IMAGE_EXTS.toList(),
                    multiSelection = true,
                    initialDirectory = IMAGES_DIR,
                    confirmVerb = "Add"
                ),
                onPicked = {},
                onCancel = {}
            )
        }
    }

    shooter.shot("19-picker-save", 1180, 860, false, settleMillis = 900) {
        Box(Modifier.fillMaxSize()) {
            WorkbenchScreen(
                state = demoState(busy = false),
                imageTotal = 53_498,
                labelTotal = 48_902,
                pendingCount = 0,
                actions = workbenchActions
            )
            FilePickerOverlay(
                request = FilePickerRequest(
                    title = "Save prediction image",
                    mode = FilePickerMode.SAVE,
                    multiSelection = false,
                    extensions = listOf("jpg", "jpeg", "png", "bmp"),
                    initialDirectory = IMAGES_DIR,
                    suggestedName = "0001_pred.jpg",
                    confirmVerb = "Save"
                ),
                onPicked = {},
                onCancel = {}
            )
        }
    }

    // Regression check for the log auto-scroll race: feed lines faster than
    // frames and make sure the lazy list never asks for a stale index.
    stressLogPane()

    shooter.shot("13-decision-short", 460, 560, false) {
        Box(Modifier.fillMaxSize()) {
            WorkbenchScreen(
                state = demoState(busy = false),
                imageTotal = 53_498,
                labelTotal = 48_902,
                pendingCount = 2,
                actions = workbenchActions
            )
            DecisionOverlay(unlabeled.imageFile, onNo = {}, onYes = {})
        }
    }

    println("Screenshots written to ${outDir.absolutePath}")
}

@OptIn(ExperimentalComposeUiApi::class)
private fun stressLogPane() {
    val log = mutableStateListOf<String>()
    val failures = mutableListOf<Throwable>()
    val handler = CoroutineExceptionHandler { _, throwable ->
        failures += throwable
        println("stress: FAILED ${throwable::class.simpleName}: ${throwable.message}")
    }
    // Emulate the app's flush dispatcher: effects queue, then run between
    // frames instead of re-entering measure from inside render().
    val dispatcher = QueueDispatcher()
    val scene = ImageComposeScene(
        width = 900,
        height = 700,
        density = Density(1f),
        coroutineContext = dispatcher + handler
    ) {
        DroneTrainerTheme(darkTheme = false) {
            Box(Modifier.fillMaxSize()) {
                com.dronetrainer.ui.LogPane(
                    log = log,
                    busy = true,
                    onClear = {},
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
    try {
        for (i in 0 until 400) {
            log.add(
                "[%03d] Epoch 1/100  GPU_mem 3.42G  box_loss 1.234  cls_loss 0.567  dfl_loss 0.891"
                    .format(i)
            )
            scene.render(i * 16_000_000L)
            dispatcher.drain()
            scene.render(i * 16_000_000L + 8_000_000L)
            dispatcher.drain()
            if (failures.isNotEmpty()) break
        }
    } finally {
        scene.close()
    }
    check(failures.isEmpty()) { "LogPane scroll race: ${failures.first()}" }
    println("stress: log pane rendered ${log.size} rapid lines without a crash")
}

private data class Quad(val name: String, val width: Int, val height: Int, val dark: Boolean)

/** Runs queued coroutine continuations on demand, like Compose's UI dispatcher. */
private class QueueDispatcher : CoroutineDispatcher() {
    private val tasks = ArrayDeque<Runnable>()
    override fun dispatch(context: CoroutineContext, block: Runnable) {
        tasks.add(block)
    }
    fun drain() {
        var guard = 0
        while (tasks.isNotEmpty() && guard++ < 10_000) tasks.removeFirst().run()
    }
}

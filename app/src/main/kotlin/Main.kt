@file:Suppress("DEPRECATION", "DEPRECATION_ERROR")

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetAdapter
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.awt.dnd.DropTargetEvent
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import javax.imageio.ImageIO
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------
// Model registry
// ---------------------------------------------------------------------------
enum class Backend { DARKNET, ULTRALYTICS }

data class ModelDef(val id: String, val label: String, val backend: Backend)

val MODELS = listOf(
    ModelDef("yolov3-tiny", "YOLOv3-tiny (Darknet)", Backend.DARKNET),
    ModelDef("yolov8n", "YOLOv8n (Ultralytics)", Backend.ULTRALYTICS),
    ModelDef("yolov8s", "YOLOv8s (Ultralytics)", Backend.ULTRALYTICS),
    ModelDef("yolov11n", "YOLOv11n (Ultralytics)", Backend.ULTRALYTICS),
    ModelDef("yolov11s", "YOLOv11s (Ultralytics)", Backend.ULTRALYTICS),
    ModelDef("yolov12n", "YOLOv12n (Ultralytics)", Backend.ULTRALYTICS),
)

// Export formats (id -> user label) for scripts/export_model.py --format.
val EXPORT_FORMATS = listOf(
    "onnx" to "ONNX (any platform)",
    "ncnn" to "NCNN (embedded/ARM)",
    "torchscript" to "TorchScript",
    "openvino" to "OpenVINO (Intel)",
    "engine" to "TensorRT (NVIDIA GPU)",
    "litert" to "TFLite (mobile/edge)",
    "mnn" to "MNN (mobile/ARM)",
    "paddle" to "PaddlePaddle",
    "coreml" to "CoreML (Apple)",
)

// ---------------------------------------------------------------------------
// Paths / helpers
// ---------------------------------------------------------------------------
val PROJECT_ROOT: File = run {
    val cwd = File(System.getProperty("user.dir"))
    val candidate = if (cwd.name == "app") cwd.parentFile else cwd
    if (File(candidate, "scripts").isDirectory) candidate
    else File("/home/kintoki/Documents/drone-trainer")
}
val IMAGES_DIR = File(PROJECT_ROOT, "dataset/images")
val LABELS_DIR = File(PROJECT_ROOT, "dataset/labels")

val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "bmp", "webp", "gif")
val VIDEO_EXTS = setOf("mp4", "avi", "mov", "mkv", "webm", "m4v", "mts", "m2ts")

fun imageCount() = IMAGES_DIR.listFiles { f -> f.isFile && f.extension.lowercase() in IMAGE_EXTS }?.size ?: 0
fun labelCount() = LABELS_DIR.listFiles { f -> f.isFile && f.extension == "txt" }?.size ?: 0

private val uniqueCounter = AtomicLong(0)

// Always produces a fresh name so a dropped file can never clobber an existing
// image (or leave a stale label attached to a same-named image).
fun uniqueImageName(file: File): String {
    val ext = file.extension.lowercase().ifEmpty { "jpg" }
    val stem = file.nameWithoutExtension.replace(Regex("[^A-Za-z0-9_-]"), "_").take(32)
    val id = System.currentTimeMillis().toString(36) + "_" + uniqueCounter.incrementAndGet().toString(36)
    return "drop_${stem}_${id}.$ext"
}

// Copies an image into the dataset under a unique name. No label is written yet:
// labeling happens interactively (has-drone? -> draw box / no drone).
fun addImage(file: File): File? {
    val ext = file.extension.lowercase()
    if (ext !in IMAGE_EXTS) return null
    val dest = File(IMAGES_DIR, uniqueImageName(file))
    file.copyTo(dest, overwrite = false)
    return dest
}

// Unique prefix used to name the frames extracted from one video.
fun uniqueVideoStem(file: File): String {
    val stem = file.nameWithoutExtension.replace(Regex("[^A-Za-z0-9_-]"), "_").take(32)
    val id = System.currentTimeMillis().toString(36) + "_" + uniqueCounter.incrementAndGet().toString(36)
    return "video_${stem}_${id}"
}

// Writes the YOLO label for an image. `box` = [x_center, y_center, w, h] in
// normalized 0..1 coords, or null/empty for a background (no-drone) sample.
fun writeLabelFor(image: File, box: FloatArray?) {
    val label = File(LABELS_DIR, image.nameWithoutExtension + ".txt")
    if (box == null || box.size < 4) {
        label.writeText("")
    } else {
        label.writeText("0 %.6f %.6f %.6f %.6f\n".format(box[0], box[1], box[2], box[3]))
    }
}

// ---------------------------------------------------------------------------
// UI
// ---------------------------------------------------------------------------
fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "Drone Trainer — fine-tune a drone detector",
        state = rememberWindowState(width = 900.dp, height = 640.dp)
    ) {
        // `this` is FrameWindowScope; pass the AWT window down for drop-target wiring.
        MaterialTheme { App(window) }
    }
}

@Composable
fun App(window: java.awt.Window) {
    var selectedModel by remember { mutableStateOf(MODELS.first { it.id == "yolov11n" }) }
    var dropHover by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Idle") }
    var busy by remember { mutableStateOf(false) }
    var runningProc by remember { mutableStateOf<Process?>(null) }
    var stopping by remember { mutableStateOf(false) }
    var conf by remember { mutableStateOf(0.25f) }
    var exportFormat by remember { mutableStateOf("onnx") }
    val log = remember { mutableStateListOf<String>() }
    val scope = rememberCoroutineScope()
    var statsTick by remember { mutableStateOf(0) }   // bump to refresh counts

    // Pending-labeling queue: files that were copied in and await a has-drone? answer.
    val pending = remember { mutableStateListOf<File>() }
    var pendingIndex by remember { mutableStateOf(0) }
    var annotating by remember { mutableStateOf<File?>(null) }

    fun refresh() { statsTick++ }

    fun appendLog(line: String) {
        log.add(line)
        if (log.size > 2000) log.removeAt(0)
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
        status = "Extracting frames from ${video.name} ..."
        scope.launch(Dispatchers.IO) {
            try {
                val pb = ProcessBuilder(
                    ".venv-ultralytics/bin/python", "scripts/extract_frames.py",
                    video.absolutePath, IMAGES_DIR.absolutePath, "--stem", stem
                ).directory(PROJECT_ROOT).redirectErrorStream(true)
                val proc = pb.start()
                val frames = mutableListOf<File>()
                proc.inputStream.bufferedReader().forEachLine { line ->
                    val f = File(line.trim())
                    if (f.isFile) frames.add(f) else appendLog(line)
                }
                val code = proc.waitFor()
                if (frames.isNotEmpty()) {
                    pending.addAll(frames)
                    refresh()
                }
                appendLog(">>> extracted ${frames.size} frame(s) from ${video.name}")
                status = if (code == 0) "Done" else "Failed (exit $code)"
            } catch (e: Exception) {
                appendLog(">>> error extracting ${video.name}: ${e.message}")
                status = "Error"
            }
        }
    }

    fun launchProcess(command: List<String>, statusLabel: String, clearLog: Boolean, env: Map<String, String> = emptyMap()) {
        if (busy) return
        busy = true
        status = statusLabel
        if (clearLog) log.clear()
        appendLog(">>> " + command.joinToString(" "))

        scope.launch(Dispatchers.IO) {
            var proc: Process? = null
            try {
                val pb = ProcessBuilder(command)
                    .directory(PROJECT_ROOT)
                    .redirectErrorStream(true)
                pb.environment().putAll(env)
                proc = pb.start()
                runningProc = proc
                proc.inputStream.bufferedReader().forEachLine { line ->
                    appendLog(line)
                }
                val code = proc.waitFor()
                if (stopping) {
                    appendLog(">>> stopped")
                    status = "Stopped"
                } else {
                    appendLog(">>> finished with exit code $code")
                    status = if (code == 0) "Done" else "Failed (exit $code)"
                }
            } catch (e: Exception) {
                appendLog(">>> error: ${e.message}")
                status = "Error"
            } finally {
                if (runningProc === proc) runningProc = null
                stopping = false
                busy = false
                refresh()
            }
        }
    }

    fun runTraining(model: ModelDef) {
        val command = when (model.backend) {
            Backend.DARKNET -> listOf("bash", "scripts/train.sh", model.id)
            Backend.ULTRALYTICS -> listOf(
                ".venv-ultralytics/bin/python", "scripts/train_ultralytics.py", model.id
            )
        }
        launchProcess(command, "Training ${model.id} ...", clearLog = true)
    }

    fun runTestImage(model: ModelDef) {
        val chooser = JFileChooser()
        chooser.fileSelectionMode = JFileChooser.FILES_ONLY
        chooser.fileFilter = FileNameExtensionFilter(
            "Images", "jpg", "jpeg", "png", "bmp", "webp"
        )
        if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return
        val image = chooser.selectedFile ?: return

        var outArgs: List<String> = emptyList()
        if (model.backend == Backend.ULTRALYTICS) {
            val saveChooser = JFileChooser()
            saveChooser.dialogType = JFileChooser.SAVE_DIALOG
            saveChooser.fileFilter = FileNameExtensionFilter("Images (jpg, png, bmp)", "jpg", "jpeg", "png", "bmp")
            saveChooser.selectedFile = File(image.parentFile, image.nameWithoutExtension + "_pred.jpg")
            if (saveChooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return
            var out = saveChooser.selectedFile ?: return
            if (out.extension.isBlank()) out = File(out.absolutePath + ".jpg")
            outArgs = listOf("--out", out.absolutePath)
        }

        val command = when (model.backend) {
            Backend.DARKNET -> listOf("bash", "scripts/test.sh", model.id, image.absolutePath)
            Backend.ULTRALYTICS -> listOf(
                ".venv-ultralytics/bin/python", "scripts/test_ultralytics.py",
                model.id, "--image", image.absolutePath, "--conf", conf.toString()
            ) + outArgs
        }
        launchProcess(command, "Testing ${model.id} ...", clearLog = true)
    }

    fun runValidate(model: ModelDef) {
        val command = when (model.backend) {
            Backend.DARKNET -> listOf("bash", "scripts/test.sh", model.id, "--map")
            Backend.ULTRALYTICS -> listOf(
                ".venv-ultralytics/bin/python", "scripts/test_ultralytics.py",
                model.id, "--val"
            )
        }
        launchProcess(command, "Validating ${model.id} ...", clearLog = true)
    }

    fun runRealtime(model: ModelDef) {
        val command = when (model.backend) {
            Backend.DARKNET -> listOf("bash", "scripts/test.sh", model.id, "--stream")
            Backend.ULTRALYTICS -> listOf(
                ".venv-ultralytics/bin/python", "scripts/test_ultralytics.py",
                model.id, "--stream", "--conf", conf.toString()
            )
        }
        val env = if (model.backend == Backend.DARKNET) mapOf("THRESH" to conf.toString()) else emptyMap()
        // note: runs until the user presses 'q' in the camera window (or clicks Stop)
        launchProcess(command, "Streaming ${model.id} (conf=${"%.2f".format(conf)}) ...", clearLog = true, env = env)
    }

    fun runExport() {
        launchProcess(
            listOf(
                ".venv-ultralytics/bin/python", "scripts/export_model.py",
                selectedModel.id, "--format", exportFormat
            ),
            "Exporting ${selectedModel.id} → $exportFormat ...",
            clearLog = true
        )
    }

    fun stopProcess() {
        val p = runningProc ?: return
        stopping = true
        appendLog(">>> stopping process ...")
        p.destroy()
    }

    fun handleDroppedFiles(files: List<File>) {
        val images = files.filter { it.extension.lowercase() in IMAGE_EXTS }
        val videos = files.filter { it.extension.lowercase() in VIDEO_EXTS }
        val before = pending.size
        enqueueImages(images)
        videos.forEach { extractVideo(it) }
        val skipped = files.size - images.size - videos.size
        appendLog(">>> dropped ${files.size} file(s): ${pending.size - before} image(s), ${videos.size} video(s)" +
            if (skipped > 0) ", $skipped skipped" else "")
    }
    val handleDropped by rememberUpdatedState<(List<File>) -> Unit> { files -> handleDroppedFiles(files) }

    // AWT-based drop target: more reliable than Compose's experimental
    // onExternalDrag, which can be flaky (or deliver empty file lists) on
    // Linux/Wayland. It covers the whole window, not just the drop-zone box.
    DisposableEffect(window) {
        val listener = object : DropTargetAdapter() {
            override fun dragEnter(e: DropTargetDragEvent) {
                if (e.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                    e.acceptDrag(DnDConstants.ACTION_COPY)
                    dropHover = true
                } else {
                    e.rejectDrag()
                }
            }
            override fun dragExit(e: DropTargetEvent) {
                dropHover = false
            }
            override fun drop(e: DropTargetDropEvent) {
                dropHover = false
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
        val dt = DropTarget(window, listener)
        onDispose {
            dt.removeDropTargetListener(listener)
            window.dropTarget = null
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Drone Trainer", style = MaterialTheme.typography.h5)

        Spacer(Modifier.height(12.dp))

        // ---- model selector + train ----
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Model: ", style = MaterialTheme.typography.body1)
            var menuOpen by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { menuOpen = true }) {
                    Text(selectedModel.label)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    MODELS.forEach { m ->
                        DropdownMenuItem(onClick = {
                            selectedModel = m
                            menuOpen = false
                        }) { Text(m.label) }
                    }
                }
            }
            Spacer(Modifier.width(16.dp))
            Button(
                onClick = { runTraining(selectedModel) },
                enabled = !busy
            ) {
                Text(if (busy) "Training…" else "Re-train")
            }
            Spacer(Modifier.width(16.dp))
            Text(status, color = if (busy) Color(0xFF1976D2) else Color(0xFF2E7D32))
        }

        Spacer(Modifier.height(16.dp))

        // ---- drop zone ----
        val dropColor = if (dropHover) Color(0xFFE3F2FD) else Color(0xFFFAFAFA)
        Box(
            Modifier
                .fillMaxWidth()
                .height(120.dp)
                .border(2.dp, Color(0xFF90A4AE))
                .background(dropColor),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Drop images/videos here", style = MaterialTheme.typography.body1)
                Text("(or use \"Browse files…\")", style = MaterialTheme.typography.caption)
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = {
                val chooser = JFileChooser()
                chooser.isMultiSelectionEnabled = true
                chooser.fileSelectionMode = JFileChooser.FILES_ONLY
                chooser.fileFilter = FileNameExtensionFilter(
                    "Images / Videos",
                    "jpg", "jpeg", "png", "bmp", "webp", "gif",
                    "mp4", "avi", "mov", "mkv", "webm", "m4v"
                )
                if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                    val files = chooser.selectedFiles.toList()
                    val images = files.filter { it.extension.lowercase() in IMAGE_EXTS }
                    val videos = files.filter { it.extension.lowercase() in VIDEO_EXTS }
                    val before = pending.size
                    enqueueImages(images)
                    videos.forEach { extractVideo(it) }
                    val skipped = files.size - images.size - videos.size
                    appendLog(">>> added ${pending.size - before} image(s), ${videos.size} video(s)" +
                        if (skipped > 0) ", $skipped skipped" else "")
                }
            }) { Text("Browse files…") }

            Spacer(Modifier.width(16.dp))
            Text(
                "dataset: ${imageCount()} images / ${labelCount()} labels" +
                    if (pending.isNotEmpty()) "  ·  ${pending.size - pendingIndex} awaiting label" else "",
                style = MaterialTheme.typography.body2,
                color = Color(0xFF616161)
            )
        }

        Spacer(Modifier.height(12.dp))

        // ---- test controls ----
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Test: ", style = MaterialTheme.typography.body1)
            OutlinedButton(onClick = { runTestImage(selectedModel) }, enabled = !busy) {
                Text("Test image…")
            }
            Spacer(Modifier.width(12.dp))
            OutlinedButton(onClick = { runValidate(selectedModel) }, enabled = !busy) {
                Text("Validate (mAP)")
            }
            Spacer(Modifier.width(12.dp))
            Button(onClick = { runRealtime(selectedModel) }, enabled = !busy) {
                Text("Realtime (webcam)")
            }
            Spacer(Modifier.width(12.dp))
            Button(
                onClick = { stopProcess() },
                enabled = busy,
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = Color(0xFFD32F2F),
                    contentColor = Color.White
                )
            ) {
                Text("Stop")
            }
        }

        Spacer(Modifier.height(8.dp))

        // ---- confidence threshold ----
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Confidence threshold: ", style = MaterialTheme.typography.body2)
            Text(
                "%.2f".format(conf),
                style = MaterialTheme.typography.body2,
                color = Color(0xFF1976D2),
                modifier = Modifier.width(48.dp)
            )
            Spacer(Modifier.width(8.dp))
            Slider(
                value = conf,
                onValueChange = { conf = it },
                valueRange = 0.05f..0.95f,
                steps = 17,
                modifier = Modifier.width(280.dp)
            )
        }

        Spacer(Modifier.height(8.dp))

        // ---- export ----
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Export: ", style = MaterialTheme.typography.body2)
            var exportMenu by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { exportMenu = true }) {
                    Text(EXPORT_FORMATS.first { it.first == exportFormat }.second)
                }
                DropdownMenu(expanded = exportMenu, onDismissRequest = { exportMenu = false }) {
                    EXPORT_FORMATS.forEach { (fmt, label) ->
                        DropdownMenuItem(onClick = {
                            exportFormat = fmt
                            exportMenu = false
                        }) { Text(label) }
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Button(
                onClick = { runExport() },
                enabled = selectedModel.backend == Backend.ULTRALYTICS && !busy
            ) { Text("Export") }
        }

        Spacer(Modifier.height(16.dp))

        // ---- log pane ----
        Text("Log", style = MaterialTheme.typography.subtitle1)
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color(0xFF121212))
                .border(1.dp, Color(0xFF37474F))
                .verticalScroll(rememberScrollState())
                .padding(8.dp)
        ) {
            Text(
                text = if (log.isEmpty()) "(no output yet)" else log.joinToString("\n"),
                style = MaterialTheme.typography.body2,
                color = Color(0xFFB0BEC5),
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
            )
        }
    }

    // ---- interactive labeling (has drone? -> annotate) ----
    val currentPending = if (pendingIndex < pending.size) pending[pendingIndex] else null

    if (annotating != null) {
        val target = annotating!!
        AnnotationDialog(
            imageFile = target,
            onSave = { box ->
                writeLabelFor(target, box)
                annotating = null
                pendingIndex++
                refresh()
                appendLog(">>> labeled drone on ${target.name}")
            },
            onCancel = { annotating = null }
        )
    } else if (currentPending != null) {
        DecisionDialog(
            imageFile = currentPending,
            onNo = {
                writeLabelFor(currentPending, null)
                pendingIndex++
                refresh()
                appendLog(">>> marked no-drone (background): ${currentPending.name}")
            },
            onYes = { annotating = currentPending }
        )
    }
}

// ---------------------------------------------------------------------------
// Labeling dialogs
// ---------------------------------------------------------------------------
@Composable
fun rememberFileBitmap(file: File): ImageBitmap? =
    remember(file) { runCatching { ImageIO.read(file)?.toComposeImageBitmap() }.getOrNull() }

@Composable
fun DecisionDialog(imageFile: File, onNo: () -> Unit, onYes: () -> Unit) {
    val bitmap = rememberFileBitmap(imageFile)
    Dialog(onDismissRequest = {}) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = Color(0xFFFFFFFF),
            modifier = Modifier.widthIn(max = 520.dp)
        ) {
            Column(Modifier.padding(20.dp)) {
                Text("Does this image contain a drone?", style = MaterialTheme.typography.h6)
                Spacer(Modifier.height(6.dp))
                Text(imageFile.name, style = MaterialTheme.typography.caption, color = Color(0xFF616161))
                Spacer(Modifier.height(12.dp))
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .background(Color(0xFFF5F5F5))
                    )
                } else {
                    Text("(could not preview image)", style = MaterialTheme.typography.body2, color = Color(0xFFB71C1C))
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = onNo,
                        colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF757575))
                    ) {
                        Text("No drone")
                    }
                    Button(onClick = onYes) {
                        Text("Yes — annotate")
                    }
                }
            }
        }
    }
}

@Composable
fun AnnotationDialog(imageFile: File, onSave: (FloatArray) -> Unit, onCancel: () -> Unit) {
    val bitmap = rememberFileBitmap(imageFile)
    val density = LocalDensity.current
    val maxWpx = with(density) { 720.dp.toPx() }
    val maxHpx = with(density) { 440.dp.toPx() }

    val scale = if (bitmap != null) min(maxWpx / bitmap.width, maxHpx / bitmap.height) else 1f
    val dispWdp = with(density) { ((bitmap?.width ?: 400) * scale).toDp() }
    val dispHdp = with(density) { ((bitmap?.height ?: 300) * scale).toDp() }

    var boxPx by remember { mutableStateOf(IntSize.Zero) }
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragEnd by remember { mutableStateOf<Offset?>(null) }

    Dialog(onDismissRequest = onCancel) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = Color(0xFFFFFFFF)
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("Drag a box around the drone", style = MaterialTheme.typography.h6)
                Spacer(Modifier.height(4.dp))
                Text(imageFile.name, style = MaterialTheme.typography.caption, color = Color(0xFF616161))
                Spacer(Modifier.height(12.dp))

                if (bitmap != null) {
                    Box(
                        Modifier
                            .width(dispWdp)
                            .height(dispHdp)
                            .background(Color.Black)
                            .onSizeChanged { boxPx = it }
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    val down = awaitFirstDown()
                                    dragStart = down.position
                                    dragEnd = down.position
                                    var released = false
                                    while (!released) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                        if (change != null) {
                                            dragEnd = change.position
                                            change.consume()
                                            if (!change.pressed) released = true
                                        }
                                    }
                                }
                            }
                    ) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize()
                        )
                        val s = dragStart
                        val e = dragEnd
                        if (s != null && e != null) {
                            val left = min(s.x, e.x)
                            val top = min(s.y, e.y)
                            val w = abs(e.x - s.x)
                            val h = abs(e.y - s.y)
                            if (w > 1f && h > 1f) {
                                Box(
                                    Modifier
                                        .offset { IntOffset(left.roundToInt(), top.roundToInt()) }
                                        .width(with(density) { w.toDp() })
                                        .height(with(density) { h.toDp() })
                                        .background(Color(0x33FF5252))
                                        .border(2.dp, Color(0xFFFF5252))
                                )
                            }
                        }
                    }
                } else {
                    Text("(could not load image)", style = MaterialTheme.typography.body2, color = Color(0xFFB71C1C))
                }

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = onCancel) { Text("Cancel") }
                    Button(
                        onClick = {
                            val s = dragStart ?: return@Button
                            val e = dragEnd ?: return@Button
                            if (boxPx.width == 0 || boxPx.height == 0) return@Button
                            val x1 = min(s.x, e.x).coerceIn(0f, boxPx.width.toFloat())
                            val x2 = max(s.x, e.x).coerceIn(0f, boxPx.width.toFloat())
                            val y1 = min(s.y, e.y).coerceIn(0f, boxPx.height.toFloat())
                            val y2 = max(s.y, e.y).coerceIn(0f, boxPx.height.toFloat())
                            val w = x2 - x1
                            val h = y2 - y1
                            if (w < 2f || h < 2f) return@Button
                            val xc = (x1 + x2) / 2f / boxPx.width
                            val yc = (y1 + y2) / 2f / boxPx.height
                            val nw = (w / boxPx.width).coerceIn(0.001f, 1f)
                            val nh = (h / boxPx.height).coerceIn(0.001f, 1f)
                            onSave(floatArrayOf(xc.coerceIn(0f, 1f), yc.coerceIn(0f, 1f), nw, nh))
                        }
                    ) {
                        Text("Save box")
                    }
                }
            }
        }
    }
}

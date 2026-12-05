package com.dronetrainer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.dronetrainer.data.MODELS
import com.dronetrainer.data.ModelDef
import com.dronetrainer.ui.PendingFilePick
import java.io.File

/** Which top-level surface the window is showing. */
enum class AppScreen { WORKBENCH, DATASET, WAREHOUSE }

/** Semantic tone for the status pill, chips and inline messages. */
enum class StatusTone { NEUTRAL, INFO, SUCCESS, WARNING, ERROR }

/** A destructive or irreversible action waiting on the user's confirmation. */
data class PendingConfirm(
    val title: String,
    val body: String,
    val confirmLabel: String,
    val action: () -> Unit
)

/** Single detected object bounding box summary. */
data class DetectionBox(
    val className: String,
    val confidence: Float,
    val box: List<Float> = emptyList()
)

fun parseDetectionLine(line: String): DetectionBox? {
    if (!line.contains("detection:")) return null

    val parts = line.substringAfter("detection:").trim()
    val classId = Regex("class=(\\d+)").find(parts)?.groupValues?.get(1)?.toIntOrNull()
        ?: return null
    val confidence = Regex("conf=([0-9.]+)").find(parts)?.groupValues?.get(1)?.toFloatOrNull()
        ?: return null
    val box = Regex("box=\\[([^]]*)]").find(parts)?.groupValues?.get(1)
        ?.split(',')
        ?.mapNotNull { it.trim().toFloatOrNull() }
        ?.takeIf { it.size == 4 }
        ?: emptyList()

    val className = if (classId == 0) "drone" else "object #$classId"
    return DetectionBox(className, confidence, box)
}

/** Result of running detection on a test image. */
data class TestResult(
    val inputImage: File,
    val outputFile: File,
    val model: ModelDef,
    val confidence: Float,
    val detections: List<DetectionBox> = emptyList(),
    val durationMs: Long = 0L,
    val savedInWarehouse: Boolean = true
)

/** Active state for live image detection in progress. */
data class TestingProcess(
    val inputImage: File,
    val model: ModelDef,
    val startTime: Long = System.currentTimeMillis()
)

/**
 * UI state that outlives recompositions but is not persisted: the selected
 * model, the current run, the log, and the modal stack.
 */
class TrainerUiState(
    initialModelId: String = "yolov11n",
    darkTheme: Boolean = false
) {
    var screen by mutableStateOf(AppScreen.WORKBENCH)

    var selectedModel by mutableStateOf(MODELS.firstOrNull { it.id == initialModelId } ?: MODELS.first())

    var status by mutableStateOf("Idle")
    var statusTone by mutableStateOf(StatusTone.NEUTRAL)
    var busy by mutableStateOf(false)
    var stopping by mutableStateOf(false)

    /** Result of the training-data and model preflight for the active UI selection. */
    var preflightReady by mutableStateOf(false)
    var preflightPassed by mutableStateOf(false)
    var preflightMessage by mutableStateOf("Checking active dataset…")

    var conf by mutableStateOf(0.25f)
    var exportFormat by mutableStateOf("onnx")

    var dropHover by mutableStateOf(false)
    var darkTheme by mutableStateOf(darkTheme)

    /** True when the dataset screen was opened from the warehouse library. */
    var datasetReturnToWarehouse by mutableStateOf(false)

    /** Overlay stack, topmost first: file picker > confirm > annotation > test process > test result */
    var confirm by mutableStateOf<PendingConfirm?>(null)
    var annotating by mutableStateOf<File?>(null)
    var filePicker by mutableStateOf<PendingFilePick?>(null)
    var testingProcess by mutableStateOf<TestingProcess?>(null)
    var testResult by mutableStateOf<TestResult?>(null)

    val log = mutableStateListOf<String>()

    fun setStatus(text: String, tone: StatusTone) {
        status = text
        statusTone = tone
    }

    fun appendLog(line: String) {
        log.add(line)
        // Keep the terminal bounded even on a very chatty run.
        while (log.size > 4000) log.removeAt(0)
    }

    fun clearLog() {
        log.clear()
    }

    /** Ctrl+D: switch between the workbench and the dataset manager. */
    fun toggleDataset(): Boolean {
        if (confirm != null || annotating != null || filePicker != null || testingProcess != null || testResult != null) return false
        datasetReturnToWarehouse = false
        screen = if (screen == AppScreen.DATASET) AppScreen.WORKBENCH else AppScreen.DATASET
        return true
    }

    /**
     * Closes the topmost transient surface. Returns false when there is
     * nothing to dismiss, so the caller can let Escape fall through.
     */
    fun dismissTopmost(): Boolean = when {
        filePicker != null -> {
            filePicker = null
            true
        }
        confirm != null -> {
            confirm = null
            true
        }
        annotating != null -> {
            annotating = null
            true
        }
        testingProcess != null -> {
            testingProcess = null
            true
        }
        testResult != null -> {
            testResult = null
            true
        }
        screen == AppScreen.DATASET -> {
            screen = if (datasetReturnToWarehouse) AppScreen.WAREHOUSE else AppScreen.WORKBENCH
            datasetReturnToWarehouse = false
            true
        }
        screen == AppScreen.WAREHOUSE -> {
            screen = AppScreen.WORKBENCH
            true
        }
        else -> false
    }
}

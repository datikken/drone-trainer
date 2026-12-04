package com.dronetrainer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.dronetrainer.data.MODELS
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

    var conf by mutableStateOf(0.25f)
    var exportFormat by mutableStateOf("onnx")

    var dropHover by mutableStateOf(false)
    var darkTheme by mutableStateOf(darkTheme)

    /** True when the dataset screen was opened from the warehouse library. */
    var datasetReturnToWarehouse by mutableStateOf(false)

    /** Overlay stack, topmost first: file picker > confirm > annotation > has-drone? */
    var confirm by mutableStateOf<PendingConfirm?>(null)
    var annotating by mutableStateOf<File?>(null)
    var filePicker by mutableStateOf<PendingFilePick?>(null)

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
        if (confirm != null || annotating != null || filePicker != null) return false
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

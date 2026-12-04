package com.dronetrainer.data

/** Training engine used behind a model id. */
enum class Backend {
    DARKNET,
    ULTRALYTICS;

    val displayName: String
        get() = when (this) {
            DARKNET -> "Darknet"
            ULTRALYTICS -> "Ultralytics"
        }

    val hardwareNote: String
        get() = when (this) {
            DARKNET -> "native C · CUDA"
            ULTRALYTICS -> "Python · CUDA"
        }
}

data class ModelDef(
    val id: String,
    val label: String,
    val backend: Backend
)

val MODELS = listOf(
    ModelDef("yolov3-tiny", "YOLOv3-tiny", Backend.DARKNET),
    ModelDef("yolov8n", "YOLOv8n", Backend.ULTRALYTICS),
    ModelDef("yolov8s", "YOLOv8s", Backend.ULTRALYTICS),
    ModelDef("yolov11n", "YOLOv11n", Backend.ULTRALYTICS),
    ModelDef("yolov11s", "YOLOv11s", Backend.ULTRALYTICS),
    ModelDef("yolov12n", "YOLOv12n", Backend.ULTRALYTICS),
)

/** Export formats (id -> user label) for scripts/export_model.py --format. */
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

fun exportFormatLabel(id: String): String =
    EXPORT_FORMATS.firstOrNull { it.first == id }?.second ?: id

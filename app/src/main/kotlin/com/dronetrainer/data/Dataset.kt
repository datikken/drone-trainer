package com.dronetrainer.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import javax.imageio.ImageIO
import kotlin.math.max

// ---------------------------------------------------------------------------
// Project paths
// ---------------------------------------------------------------------------

val PROJECT_ROOT: File = run {
    // A directory only counts as the project when it holds both `scripts` and
    // `dataset`. Matching on `scripts` alone made the app adopt whatever repo it
    // happened to be launched from (any project with a scripts/ folder) and then
    // report an empty dataset.
    fun isProject(dir: File): Boolean =
        File(dir, "scripts").isDirectory && File(dir, "dataset").isDirectory

    val known = File("/home/kintoki/Documents/drone-trainer")
    val cwd = File(System.getProperty("user.dir"))
    val candidate = if (cwd.name == "app") cwd.parentFile else cwd
    if (isProject(candidate)) candidate else known
}

/**
 * Active dataset paths. The warehouse mounts the chosen dataset over
 * `dataset/{images,labels,train.txt,valid.txt}` for the Python/Darknet
 * scripts, and these point at the same files for the app itself.
 */
var IMAGES_DIR: File = File(PROJECT_ROOT, "dataset/images")
var LABELS_DIR: File = File(PROJECT_ROOT, "dataset/labels")
var TRAIN_FILE: File = File(PROJECT_ROOT, "dataset/train.txt")
var VALID_FILE: File = File(PROJECT_ROOT, "dataset/valid.txt")
var ACTIVE_DATASET: WarehouseDataset? = null

val WAREHOUSE: Warehouse = Warehouse(File(PROJECT_ROOT, "warehouse"), PROJECT_ROOT)

/** Make [dataset] the active dataset for the app's direct file access. */
fun useDataset(dataset: WarehouseDataset) {
    ACTIVE_DATASET = dataset
    IMAGES_DIR = dataset.imagesDir
    LABELS_DIR = dataset.labelsDir
    TRAIN_FILE = dataset.trainFile
    VALID_FILE = dataset.validFile
}

val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "bmp", "webp", "gif")
val VIDEO_EXTS = setOf("mp4", "avi", "mov", "mkv", "webm", "m4v", "mts", "m2ts")

fun imageCount(): Int =
    IMAGES_DIR.listFiles { f -> f.isFile && f.extension.lowercase() in IMAGE_EXTS }?.size ?: 0

fun labelCount(): Int =
    LABELS_DIR.listFiles { f -> f.isFile && f.extension == "txt" }?.size ?: 0

fun formatCount(value: Int): String = "%,d".format(value)

private val uniqueCounter = AtomicLong(0)

// Always produces a fresh name so a dropped file can never clobber an existing
// image (or leave a stale label attached to a same-named image).
fun uniqueImageName(file: File): String {
    val ext = file.extension.lowercase().ifEmpty { "jpg" }
    val stem = file.nameWithoutExtension.replace(Regex("[^A-Za-z0-9_-]"), "_").take(32)
    val id = System.currentTimeMillis().toString(36) + "_" + uniqueCounter.incrementAndGet().toString(36)
    return "drop_${stem}_${id}.$ext"
}

/** Copies an image into the dataset under a unique name. No label is written yet. */
fun addImage(file: File): File? {
    val ext = file.extension.lowercase()
    if (ext !in IMAGE_EXTS) return null
    val dest = File(IMAGES_DIR, uniqueImageName(file))
    file.copyTo(dest, overwrite = false)
    return dest
}

/** Unique prefix used to name the frames extracted from one video. */
fun uniqueVideoStem(file: File): String {
    val stem = file.nameWithoutExtension.replace(Regex("[^A-Za-z0-9_-]"), "_").take(32)
    val id = System.currentTimeMillis().toString(36) + "_" + uniqueCounter.incrementAndGet().toString(36)
    return "video_${stem}_${id}"
}

/**
 * Writes the YOLO label for an image. [box] = [x_center, y_center, w, h] in
 * normalized 0..1 coords, or null/empty for a background (no-drone) sample.
 */
fun writeLabelFor(image: File, box: FloatArray?) {
    val label = File(LABELS_DIR, image.nameWithoutExtension + ".txt")
    if (box == null || box.size < 4) {
        label.writeText("")
    } else {
        label.writeText("0 %.6f %.6f %.6f %.6f\n".format(box[0], box[1], box[2], box[3]))
    }
}

// ---------------------------------------------------------------------------
// Dataset scanning
// ---------------------------------------------------------------------------

data class DatasetItem(
    val imageFile: File,
    val labelFile: File,
    val hasLabelFile: Boolean,
    val boxCount: Int,
    val isTrain: Boolean,
    val isVal: Boolean
) {
    val isPositive: Boolean get() = hasLabelFile && boxCount > 0
    val isNegative: Boolean get() = hasLabelFile && boxCount == 0
    val isUnlabeled: Boolean get() = !hasLabelFile
}

data class DatasetStats(
    val totalImages: Int = 0,
    val positiveCount: Int = 0,
    val negativeCount: Int = 0,
    val unlabeledCount: Int = 0,
    val totalBoxes: Int = 0,
    val trainCount: Int = 0,
    val valCount: Int = 0
)

enum class DatasetFilter { ALL, POSITIVES, NEGATIVES, UNLABELED }

fun loadDatasetItems(): Pair<List<DatasetItem>, DatasetStats> {
    val trainFile = TRAIN_FILE
    val valFile = VALID_FILE

    fun readPaths(file: File): Set<String> =
        if (!file.exists()) emptySet()
        else file.readLines().mapNotNull { line ->
            val t = line.trim()
            if (t.isEmpty()) null else if (t.startsWith("/")) File(t).name else File(PROJECT_ROOT, t).name
        }.toSet()

    val trainPaths = readPaths(trainFile)
    val valPaths = readPaths(valFile)

    val imageFiles = IMAGES_DIR.listFiles { f -> f.isFile && f.extension.lowercase() in IMAGE_EXTS }
        ?.sortedByDescending { it.lastModified() }
        ?: emptyList()

    var positiveCount = 0
    var negativeCount = 0
    var unlabeledCount = 0
    var totalBoxes = 0
    var trainCount = 0
    var valCount = 0

    val items = imageFiles.map { img ->
        val lbl = File(LABELS_DIR, img.nameWithoutExtension + ".txt")
        val hasLbl = lbl.exists()
        var boxes = 0
        if (hasLbl) {
            boxes = lbl.readLines().count { line -> line.trim().isNotBlank() }
        }
        val isTr = img.name in trainPaths || img.absolutePath in trainPaths
        val isVl = img.name in valPaths || img.absolutePath in valPaths

        when {
            !hasLbl -> unlabeledCount++
            boxes > 0 -> {
                positiveCount++
                totalBoxes += boxes
            }
            else -> negativeCount++
        }

        if (isTr) trainCount++
        if (isVl) valCount++

        DatasetItem(
            imageFile = img,
            labelFile = lbl,
            hasLabelFile = hasLbl,
            boxCount = boxes,
            isTrain = isTr,
            isVal = isVl
        )
    }

    val stats = DatasetStats(
        totalImages = imageFiles.size,
        positiveCount = positiveCount,
        negativeCount = negativeCount,
        unlabeledCount = unlabeledCount,
        totalBoxes = totalBoxes,
        trainCount = trainCount,
        valCount = valCount
    )

    return items to stats
}

/**
 * Re-reads one item's label state without walking the whole dataset. Used
 * after a label write so the manager does not rescan 53k images per edit.
 */
fun rescanDatasetItem(item: DatasetItem): DatasetItem {
    val hasLabel = item.labelFile.exists()
    val boxes = if (hasLabel) item.labelFile.readLines().count { it.isNotBlank() } else 0
    return item.copy(hasLabelFile = hasLabel, boxCount = boxes)
}

/**
 * Returns a copy of [items] with the entry for [imageFile] re-read from disk.
 * Null means the image is not in the list. Only one label file is touched.
 */
fun relabelItem(items: List<DatasetItem>, imageFile: File): List<DatasetItem>? {
    val index = items.indexOfFirst { it.imageFile == imageFile }
    if (index < 0) return null
    val updated = items.toMutableList()
    updated[index] = rescanDatasetItem(updated[index])
    return updated
}

/** Returns [items] without the entry for [imageFile]. */
fun withoutItem(items: List<DatasetItem>, imageFile: File): List<DatasetItem> =
    items.filterNot { it.imageFile == imageFile }

/** Aggregates stats from an already-loaded item list (no file I/O). */
fun statsOf(items: List<DatasetItem>): DatasetStats {
    var positive = 0
    var negative = 0
    var unlabeled = 0
    var boxes = 0
    var train = 0
    var validation = 0
    items.forEach { item ->
        when {
            !item.hasLabelFile -> unlabeled++
            item.boxCount > 0 -> {
                positive++
                boxes += item.boxCount
            }
            else -> negative++
        }
        if (item.isTrain) train++
        if (item.isVal) validation++
    }
    return DatasetStats(
        totalImages = items.size,
        positiveCount = positive,
        negativeCount = negative,
        unlabeledCount = unlabeled,
        totalBoxes = boxes,
        trainCount = train,
        valCount = validation
    )
}

fun deleteDatasetItem(item: DatasetItem) {
    if (item.imageFile.exists()) item.imageFile.delete()
    if (item.labelFile.exists()) item.labelFile.delete()
}

fun cleanOrphanLabels(): Int {
    var removed = 0
    LABELS_DIR.listFiles { f -> f.isFile && f.extension == "txt" }?.forEach { lbl ->
        val stem = lbl.nameWithoutExtension
        val hasImg = IMAGE_EXTS.any { ext -> File(IMAGES_DIR, "$stem.$ext").exists() }
        if (!hasImg) {
            lbl.delete()
            removed++
        }
    }
    return removed
}

fun countOrphanLabels(): Int =
    LABELS_DIR.listFiles { f -> f.isFile && f.extension == "txt" }?.count { lbl ->
        val stem = lbl.nameWithoutExtension
        IMAGE_EXTS.none { ext -> File(IMAGES_DIR, "$stem.$ext").exists() }
    } ?: 0

/** First stored box for an image, in normalized YOLO coordinates. */
fun readLabelBox(imageFile: File): FloatArray? {
    val lbl = File(LABELS_DIR, imageFile.nameWithoutExtension + ".txt")
    if (!lbl.exists()) return null
    val lines = lbl.readLines().map { it.trim() }.filter { it.isNotEmpty() }
    if (lines.isEmpty()) return null
    val parts = lines[0].split(Regex("\\s+"))
    if (parts.size >= 5) {
        val xc = parts[1].toFloatOrNull() ?: return null
        val yc = parts[2].toFloatOrNull() ?: return null
        val w = parts[3].toFloatOrNull() ?: return null
        val h = parts[4].toFloatOrNull() ?: return null
        return floatArrayOf(xc, yc, w, h)
    }
    return null
}

// ---------------------------------------------------------------------------
// Image loading
// ---------------------------------------------------------------------------

@Composable
fun rememberFileBitmap(file: File): ImageBitmap? =
    remember(file, file.lastModified()) {
        runCatching { ImageIO.read(file)?.toComposeImageBitmap() }.getOrNull()
    }

/** A subsampled bitmap for grid tiles, cached per file revision. */
@Composable
fun rememberThumbnail(file: File, maxDim: Int = 420): ImageBitmap? =
    remember(file, file.lastModified(), maxDim) {
        runCatching { loadScaledBitmap(file, maxDim)?.toComposeImageBitmap() }.getOrNull()
    }

/**
 * Decodes an image subsampled down to roughly [maxDim] on its longest side.
 * The dataset is full of 1080p frames; decoding twelve of them at full size
 * for one grid page would cost hundreds of megabytes for thumbnails.
 */
fun loadScaledBitmap(file: File, maxDim: Int): BufferedImage? {
    val input = runCatching { ImageIO.createImageInputStream(file) }.getOrNull()
        ?: return runCatching { ImageIO.read(file) }.getOrNull()
    return input.use { stream ->
        val readers = ImageIO.getImageReaders(stream)
        if (!readers.hasNext()) return@use runCatching { ImageIO.read(file) }.getOrNull()
        val reader = readers.next()
        try {
            reader.setInput(stream, true, true)
            val longest = max(reader.getWidth(0), reader.getHeight(0))
            if (longest <= maxDim) {
                reader.read(0)
            } else {
                val sample = (longest + maxDim - 1) / maxDim
                val param = reader.defaultReadParam
                param.setSourceSubsampling(sample, sample, 0, 0)
                reader.read(0, param)
            }
        } catch (e: Exception) {
            runCatching { ImageIO.read(file) }.getOrNull()
        } finally {
            reader.dispose()
        }
    }
}

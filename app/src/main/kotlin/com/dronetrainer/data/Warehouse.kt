package com.dronetrainer.data

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties

/** One dataset stored under `warehouse/datasets/<id>/`. */
data class WarehouseDataset(
    val id: String,
    val name: String,
    val description: String,
    val createdAt: Long,
    val updatedAt: Long,
    val dir: File,
    val classNames: List<String> = listOf("drone")
) {
    val imagesDir: File get() = File(dir, "images")
    val labelsDir: File get() = File(dir, "labels")
    val trainFile: File get() = File(dir, "train.txt")
    val validFile: File get() = File(dir, "valid.txt")
}

/** A dataset plus the counts needed by the library screen. */
data class WarehouseDatasetInfo(
    val dataset: WarehouseDataset,
    val images: Int,
    val labels: Int
)

/** A copy of trained weights archived under `warehouse/weights/`. */
data class WeightArtifact(
    val model: String,
    val datasetId: String,
    val datasetName: String,
    val createdAt: Long,
    val file: File,
    val note: String
) {
    val sizeBytes: Long get() = file.length()
    val dir: File get() = file.parentFile
}

class WarehouseException(message: String) : Exception(message)

/**
 * The on-disk warehouse:
 *
 * ```
 * warehouse/
 *   datasets/<id>/{meta.properties, images/, labels/, train.txt, valid.txt}
 *   weights/<model>/<timestamp>_<dataset>/{best.pt, meta.properties}
 *   .trash/                       deleted datasets waiting to be purged
 *   state.properties              activeDataset=<id>
 * ```
 *
 * Datasets are the source of truth. [activate] also creates symlinks under
 * `project/dataset/` so the existing Python/Darknet scripts keep working with
 * their hard-coded `dataset/...` paths.
 *
 * The class takes its roots as constructor arguments so tests can run entirely
 * inside a temporary directory.
 */
class Warehouse(
    val root: File,
    private val projectRoot: File
) {
    val datasetsDir: File = File(root, "datasets")
    val weightsDir: File = File(root, "weights")
    val processedDir: File = File(root, "processed")
    private val trashDir: File = File(root, ".trash")
    private val stateFile: File = File(root, "state.properties")
    private val migrationFlag: File = File(root, ".migration-in-progress")
    private val mountDir: File = File(projectRoot, "dataset")
    private val dataYamlFile: File = File(projectRoot, "cfg/data.yaml")
    private val darknetDataFile: File = File(projectRoot, "cfg/obj.data")
    private val darknetNamesFile: File = File(projectRoot, "cfg/obj.names")
    private val darknetConfigFile: File = File(projectRoot, "cfg/yolov3-tiny-drone.cfg")

    // -----------------------------------------------------------------------
    // Layout & bootstrap
    // -----------------------------------------------------------------------

    fun ensureLayout() {
        datasetsDir.mkdirs()
        weightsDir.mkdirs()
        processedDir.mkdirs()
        trashDir.mkdirs()
        mountDir.mkdirs()
    }

    /**
     * Prepares the warehouse, imports the legacy `dataset/` folder on first
     * run, and mounts the active dataset. Safe to call on every startup.
     */
    @Synchronized
    fun bootstrap(): WarehouseDataset {
        ensureLayout()
        migrateLegacyDataset()
        val active = readActiveId()?.let(::findDataset)
            ?: listDatasets().firstOrNull()
            ?: createDataset("Drone dataset", "Default dataset")
        // If a previous migration was interrupted, finish moving the legacy
        // folders into the warehouse before mounting anything.
        recoverMigration(active)
        activate(active.id)
        return findDataset(active.id) ?: active
    }

    /**
     * The first time the warehouse is used, adopt the original `dataset/images`
     * + `dataset/labels` by renaming them into a dataset folder and putting
     * symlinks back in their place. The images are moved, not copied, so this
     * stays instant even for a 14 GB dataset.
     */
    private fun migrateLegacyDataset(): WarehouseDataset? {
        if (datasetsDir.listFiles { f -> f.isDirectory }?.isNotEmpty() == true) return null

        val legacyImages = File(mountDir, "images")
        if (Files.isSymbolicLink(legacyImages.toPath())) return null
        if (!legacyImages.isDirectory) return null
        if (countFiles(legacyImages, IMAGE_EXTS) == 0) return null

        val id = uniqueId("drone-dataset")
        val dir = File(datasetsDir, id)
        dir.mkdirs()
        // Marker for crash recovery: if the app dies between the renames below,
        // the next start finishes the move instead of abandoning the images.
        migrationFlag.writeText(id)
        val now = System.currentTimeMillis()
        writeDatasetMeta(
            dir = dir,
            id = id,
            name = "Drone dataset",
            description = "Imported from the original dataset/ folder",
            createdAt = now,
            updatedAt = now,
            classNames = classNamesFromDataYaml()
        )

        moveIntoPlace(legacyImages, File(dir, "images"))
        moveIntoPlace(File(mountDir, "labels"), File(dir, "labels"), createIfMissing = true)
        copySplit(File(mountDir, "train.txt"), File(dir, "train.txt"))
        copySplit(File(mountDir, "valid.txt"), File(dir, "valid.txt"))
        ensureSplits(dir)

        val dataset = readDataset(dir) ?: return null
        writeActiveId(dataset.id)
        mount(dataset)
        migrationFlag.delete()
        return dataset
    }

    /**
     * Finishes a migration that was interrupted between moving
     * `dataset/images`, `dataset/labels` and the split files.
     */
    private fun recoverMigration(dataset: WarehouseDataset) {
        if (!migrationFlag.isFile) return
        val expected = runCatching { migrationFlag.readText().trim() }.getOrNull()
        if (expected != dataset.id) return

        recoverMove(File(mountDir, "images"), dataset.imagesDir)
        recoverMove(File(mountDir, "labels"), dataset.labelsDir)
        copySplit(File(mountDir, "train.txt"), dataset.trainFile)
        copySplit(File(mountDir, "valid.txt"), dataset.validFile)
        ensureSplits(dataset.dir)
        migrationFlag.delete()
    }

    private fun recoverMove(source: File, target: File) {
        if (Files.isSymbolicLink(source.toPath())) return
        if (!source.exists()) return
        if (source.listFiles()?.isEmpty() != false) return
        if (target.exists() && target.listFiles()?.isNotEmpty() == true) return
        if (target.exists()) target.deleteRecursively()
        moveIntoPlace(source, target)
    }

    // -----------------------------------------------------------------------
    // Dataset CRUD
    // -----------------------------------------------------------------------

    @Synchronized
    fun createDataset(
        name: String,
        description: String = "",
        classNames: List<String>? = null
    ): WarehouseDataset {
        ensureLayout()
        val cleanName = name.trim().ifEmpty { "Untitled dataset" }
        val id = uniqueId(slugify(cleanName))
        val dir = File(datasetsDir, id)
        dir.mkdirs()
        File(dir, "images").mkdirs()
        File(dir, "labels").mkdirs()
        File(dir, "train.txt").writeText("")
        File(dir, "valid.txt").writeText("")
        val now = System.currentTimeMillis()
        writeDatasetMeta(
            dir, id, cleanName, description.trim(), now, now,
            normalizeClassNames(classNames ?: defaultClassNames())
        )
        return readDataset(dir) ?: throw WarehouseException("Could not create dataset")
    }

    @Synchronized
    fun updateDataset(
        id: String,
        name: String,
        description: String,
        classNames: List<String>? = null
    ): WarehouseDataset {
        val dataset = findDataset(id) ?: throw WarehouseException("Dataset not found: $id")
        val cleanName = name.trim().ifEmpty { dataset.name }
        val updatedClassNames = normalizeClassNames(classNames ?: dataset.classNames)
        writeDatasetMeta(
            dir = dataset.dir,
            id = dataset.id,
            name = cleanName,
            description = description.trim(),
            createdAt = dataset.createdAt,
            updatedAt = System.currentTimeMillis(),
            classNames = updatedClassNames
        )
        val updated = readDataset(dataset.dir) ?: dataset
        if (readActiveId() == id) syncDatasetConfiguration(updated)
        return updated
    }

    /**
     * Removes a dataset from the library. The folder is renamed into
     * `warehouse/.trash/` immediately; [purge] can delete it in the background.
     * Returns the trash path.
     */
    @Synchronized
    fun deleteDataset(id: String): File {
        val dataset = findDataset(id) ?: throw WarehouseException("Dataset not found: $id")
        if (readActiveId() == id) {
            throw WarehouseException("Activate another dataset before deleting this one")
        }
        trashDir.mkdirs()
        var target = File(trashDir, "${dataset.id}-${timestamp()}")
        var suffix = 2
        while (target.exists()) {
            target = File(trashDir, "${dataset.id}-${timestamp()}-$suffix")
            suffix++
        }
        try {
            Files.move(dataset.dir.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(dataset.dir.toPath(), target.toPath())
        }
        return target
    }

    /** Deletes a path returned by [deleteDataset]. */
    fun purge(trashPath: File) {
        if (trashPath.parentFile != trashDir) return
        trashPath.deleteRecursively()
    }

    @Synchronized
    fun activate(id: String): WarehouseDataset {
        val dataset = findDataset(id) ?: throw WarehouseException("Dataset not found: $id")
        mount(dataset)
        return dataset
    }

    fun activeDataset(): WarehouseDataset? = readActiveId()?.let(::findDataset)

    fun findDataset(id: String): WarehouseDataset? {
        val dir = File(datasetsDir, id)
        return if (dir.isDirectory) readDataset(dir) else null
    }

    fun listDatasets(): List<WarehouseDataset> =
        datasetsDir.listFiles { f -> f.isDirectory }
            ?.mapNotNull(::readDataset)
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()

    fun listDatasetInfos(): List<WarehouseDatasetInfo> =
        listDatasets().map { dataset ->
            WarehouseDatasetInfo(
                dataset = dataset,
                images = countFiles(dataset.imagesDir, IMAGE_EXTS),
                labels = countFiles(dataset.labelsDir, setOf("txt"))
            )
        }

    /**
     * Points the script-visible `dataset/{images,labels,train.txt,valid.txt}`
     * at this warehouse dataset.
     */
    private fun mount(dataset: WarehouseDataset) {
        ensureSplits(dataset.dir)
        dataset.imagesDir.mkdirs()
        dataset.labelsDir.mkdirs()
        val links = listOf(
            File(mountDir, "images") to dataset.imagesDir,
            File(mountDir, "labels") to dataset.labelsDir,
            File(mountDir, "train.txt") to dataset.trainFile,
            File(mountDir, "valid.txt") to dataset.validFile
        )
        for ((link, target) in links) {
            if (!replaceWithSymlink(link, target)) {
                throw WarehouseException(
                    "Can't mount ${dataset.name}: ${link.absolutePath} is a real " +
                        "${if (link.isDirectory) "directory" else "file"}. Move it away, then retry."
                )
            }
        }
        writeDatasetMeta(
            dir = dataset.dir,
            id = dataset.id,
            name = dataset.name,
            description = dataset.description,
            createdAt = dataset.createdAt,
            updatedAt = dataset.updatedAt,
            classNames = normalizeClassNames(dataset.classNames)
        )
        syncDatasetConfiguration(dataset)
        writeActiveId(dataset.id)
    }

    private fun replaceWithSymlink(link: File, target: File): Boolean {
        val linkPath = link.toPath()
        if (Files.isSymbolicLink(linkPath)) {
            if (runCatching { link.canonicalFile == target.canonicalFile }.getOrDefault(false)) {
                return true
            }
            Files.delete(linkPath)
        } else if (link.exists()) {
            if (link.isDirectory && link.list()?.isEmpty() != false) {
                link.delete()
            } else {
                return false
            }
        }
        link.parentFile?.mkdirs()
        target.parentFile?.mkdirs()
        Files.createSymbolicLink(linkPath, target.absoluteFile.toPath())
        return true
    }

    // -----------------------------------------------------------------------
    // Weights
    // -----------------------------------------------------------------------

    @Synchronized
    fun archiveWeights(
        model: String,
        dataset: WarehouseDataset?,
        source: File,
        note: String = ""
    ): WeightArtifact {
        if (!source.isFile || source.length() == 0L) {
            throw WarehouseException("No weights to archive at ${source.absolutePath}")
        }
        ensureLayout()
        val datasetId = dataset?.id ?: "unassigned"
        val datasetName = dataset?.name ?: ""
        val stamp = timestamp()
        var runDir = File(weightsDir, "$model/${stamp}_$datasetId")
        var suffix = 2
        while (runDir.exists()) {
            runDir = File(weightsDir, "$model/${stamp}_${datasetId}_$suffix")
            suffix++
        }
        runDir.mkdirs()
        val destination = File(runDir, source.name)
        source.copyTo(destination, overwrite = true)

        val createdAt = System.currentTimeMillis()
        val properties = Properties().apply {
            setProperty("model", model)
            setProperty("dataset", datasetId)
            setProperty("datasetName", datasetName)
            setProperty("createdAt", createdAt.toString())
            setProperty("artifact", destination.name)
            setProperty("size", destination.length().toString())
            setProperty("note", note)
            setProperty("source", source.absolutePath)
        }
        FileOutputStream(File(runDir, "meta.properties")).use { properties.store(it, null) }
        return WeightArtifact(model, datasetId, datasetName, createdAt, destination, note)
    }

    fun listWeights(): List<WeightArtifact> {
        val artifacts = mutableListOf<WeightArtifact>()
        weightsDir.listFiles { f -> f.isDirectory }?.forEach { modelDir ->
            modelDir.listFiles { f -> f.isDirectory }?.forEach { runDir ->
                val metaFile = File(runDir, "meta.properties")
                if (!metaFile.isFile) return@forEach
                val properties = Properties()
                runCatching { FileInputStream(metaFile).use { properties.load(it) } }
                    .onFailure { return@forEach }
                val artifactName = properties.getProperty("artifact") ?: return@forEach
                val artifactFile = File(runDir, artifactName)
                if (!artifactFile.isFile) return@forEach
                artifacts += WeightArtifact(
                    model = properties.getProperty("model") ?: modelDir.name,
                    datasetId = properties.getProperty("dataset") ?: "",
                    datasetName = properties.getProperty("datasetName") ?: "",
                    createdAt = properties.getProperty("createdAt")?.toLongOrNull()
                        ?: artifactFile.lastModified(),
                    file = artifactFile,
                    note = properties.getProperty("note") ?: ""
                )
            }
        }
        return artifacts.sortedByDescending { it.createdAt }
    }

    @Synchronized
    fun deleteWeights(artifact: WeightArtifact) {
        val dir = artifact.dir ?: return
        if (dir.parentFile?.parentFile == weightsDir) {
            dir.deleteRecursively()
        }
    }

    // -----------------------------------------------------------------------
    // Processed Images
    // -----------------------------------------------------------------------

    /**
     * Stores a processed/annotated test image into `warehouse/processed/`.
     * Automatically names the file with model ID and timestamp.
     */
    @Synchronized
    fun saveProcessedImage(source: File, modelId: String = "detect", originalName: String = "image.jpg"): File {
        if (!source.isFile || source.length() == 0L) {
            throw WarehouseException("No processed image found at ${source.absolutePath}")
        }
        ensureLayout()
        processedDir.mkdirs()
        val stamp = timestamp()
        val cleanStem = File(originalName).nameWithoutExtension
            .replace(Regex("[^a-zA-Z0-9_.-]"), "_")
            .ifBlank { "test" }
        val ext = source.extension.ifBlank { "jpg" }
        var target = File(processedDir, "${modelId}_${stamp}_$cleanStem.$ext")
        var suffix = 2
        while (target.exists()) {
            target = File(processedDir, "${modelId}_${stamp}_${cleanStem}_$suffix.$ext")
            suffix++
        }
        source.copyTo(target, overwrite = true)
        return target
    }

    /** Lists all processed/annotated test images stored in `warehouse/processed/`. */
    fun listProcessedImages(): List<File> {
        if (!processedDir.isDirectory) return emptyList()
        return processedDir.listFiles { f ->
            f.isFile && f.extension.lowercase() in (IMAGE_EXTS + VIDEO_EXTS)
        }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    /** Deletes a processed image from `warehouse/processed/`. */
    @Synchronized
    fun deleteProcessedImage(file: File) {
        if (file.isFile && file.parentFile?.canonicalPath == processedDir.canonicalPath) {
            file.delete()
        }
    }

    // -----------------------------------------------------------------------
    // Metadata helpers
    // -----------------------------------------------------------------------

    private fun readDataset(dir: File): WarehouseDataset? {
        val metaFile = File(dir, "meta.properties")
        if (!metaFile.isFile) return null
        val properties = Properties()
        runCatching { FileInputStream(metaFile).use { properties.load(it) } }.getOrNull() ?: return null
        val classNames = properties.stringPropertyNames()
            .mapNotNull { key ->
                Regex("^class\\.(\\d+)$").matchEntire(key)
                    ?.groupValues?.get(1)?.toIntOrNull()?.let { index ->
                        index to properties.getProperty(key)
                    }
            }
            .sortedBy { it.first }
            .map { it.second }
            .ifEmpty { classNamesFromDataYaml() }
        return WarehouseDataset(
            id = properties.getProperty("id") ?: dir.name,
            name = properties.getProperty("name") ?: dir.name,
            description = properties.getProperty("description") ?: "",
            createdAt = properties.getProperty("createdAt")?.toLongOrNull() ?: dir.lastModified(),
            updatedAt = properties.getProperty("updatedAt")?.toLongOrNull() ?: dir.lastModified(),
            dir = dir,
            classNames = classNames
        )
    }

    private fun writeDatasetMeta(
        dir: File,
        id: String,
        name: String,
        description: String,
        createdAt: Long,
        updatedAt: Long,
        classNames: List<String>
    ) {
        val properties = Properties().apply {
            setProperty("id", id)
            setProperty("name", name)
            setProperty("description", description)
            setProperty("createdAt", createdAt.toString())
            setProperty("updatedAt", updatedAt.toString())
            setProperty("classCount", classNames.size.toString())
            classNames.forEachIndexed { index, className ->
                setProperty("class.$index", className)
            }
        }
        FileOutputStream(File(dir, "meta.properties")).use { properties.store(it, null) }
    }

    private fun defaultClassNames(): List<String> =
        activeDataset()?.classNames ?: classNamesFromDataYaml()

    private fun normalizeClassNames(classNames: List<String>): List<String> {
        val normalized = classNames.map(String::trim).filter(String::isNotEmpty)
        if (normalized.isEmpty()) throw WarehouseException("At least one class name is required")
        if (normalized.map(String::lowercase).distinct().size != normalized.size) {
            throw WarehouseException("Class names must be unique")
        }
        return normalized
    }

    private fun classNamesFromDataYaml(): List<String> {
        if (!dataYamlFile.isFile) return listOf("drone")
        val lines = runCatching { dataYamlFile.readLines() }.getOrNull() ?: return listOf("drone")
        val classCount = lines.firstNotNullOfOrNull { line ->
            Regex("^\\s*nc:\\s*(\\d+)\\s*$").matchEntire(line)
                ?.groupValues?.get(1)?.toIntOrNull()
        }
        val namesLine = lines.indexOfFirst { it.trimStart().startsWith("names:") }
        if (namesLine < 0) return listOf("drone")
        val inline = lines[namesLine].substringAfter("names:").trim()
        val values = if (inline.startsWith("[") && inline.endsWith("]")) {
            inline.removePrefix("[").removeSuffix("]").split(',')
        } else {
            lines.drop(namesLine + 1)
                .takeWhile { it.isBlank() || it.first().isWhitespace() }
                .mapNotNull { line ->
                    Regex("^\\s*-\\s*(.+?)\\s*$").matchEntire(line)?.groupValues?.get(1)
                }
        }.map { it.trim().removeSurrounding("'").removeSurrounding("\"").trim() }
            .filter(String::isNotEmpty)

        val expanded = if (classCount != null && values.size == 1 && classCount > 1) {
            values.single().split(',').map(String::trim).filter(String::isNotEmpty)
        } else {
            values
        }
        return expanded.ifEmpty { listOf("drone") }
    }

    private fun syncDataYaml(dataset: WarehouseDataset) {
        val classNames = normalizeClassNames(dataset.classNames)
        val content = buildString {
            appendLine("path: ${yamlScalar(dataset.dir.absoluteFile.normalize().path)}")
            appendLine("train: ${yamlScalar(dataset.trainFile.absoluteFile.normalize().path)}")
            appendLine("val: ${yamlScalar(dataset.validFile.absoluteFile.normalize().path)}")
            appendLine("nc: ${classNames.size}")
            appendLine("names:")
            classNames.forEach { appendLine("  - ${yamlScalar(it)}") }
        }
        val configDir = dataYamlFile.parentFile
        configDir.mkdirs()
        val temp = Files.createTempFile(configDir.toPath(), ".data-", ".tmp")
        try {
            temp.toFile().writeText(content)
            try {
                Files.move(
                    temp,
                    dataYamlFile.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, dataYamlFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun syncDatasetConfiguration(dataset: WarehouseDataset) {
        syncDataYaml(dataset)
        syncDarknetConfiguration(dataset)
    }

    private fun syncDarknetConfiguration(dataset: WarehouseDataset) {
        val classNames = normalizeClassNames(dataset.classNames)
        val dataDir = darknetDataFile.parentFile
        dataDir.mkdirs()

        darknetNamesFile.writeText(classNames.joinToString("\n", postfix = "\n"))
        darknetDataFile.writeText(
            buildString {
                appendLine("classes = ${classNames.size}")
                appendLine("train = ${dataset.trainFile.absoluteFile.normalize().path}")
                appendLine("valid = ${dataset.validFile.absoluteFile.normalize().path}")
                appendLine("names = ${darknetNamesFile.absoluteFile.normalize().path}")
                appendLine("backup = ${File(projectRoot, "backup").absoluteFile.normalize().path}/")
            }
        )

        if (!darknetConfigFile.isFile) return
        val lines = darknetConfigFile.readLines().toMutableList()
        var section = ""
        var inYolo = false
        var latestConvolutionalFiltersIndex: Int? = null
        for (index in lines.indices) {
            val header = Regex("^\\s*\\[([^]]+)]\\s*$").matchEntire(lines[index])
            if (header != null) {
                section = header.groupValues[1].trim().lowercase()
                inYolo = section == "yolo"
                if (inYolo) {
                    latestConvolutionalFiltersIndex?.let { filtersIndex ->
                        lines[filtersIndex] = "filters=${(classNames.size + 5) * 3}"
                    }
                    latestConvolutionalFiltersIndex = null
                }
                continue
            }

            val assignment = Regex("^\\s*([^=]+?)\\s*=.*$").matchEntire(lines[index]) ?: continue
            val key = assignment.groupValues[1].trim().lowercase()
            if (inYolo && key == "classes") {
                lines[index] = "classes=${classNames.size}"
            } else if (section == "convolutional" && key == "filters") {
                latestConvolutionalFiltersIndex = index
            }
        }
        darknetConfigFile.writeText(lines.joinToString("\n", postfix = "\n"))
    }

    private fun yamlScalar(value: String): String =
        "'${value.replace("'", "''")}'"

    private fun readActiveId(): String? {
        if (!stateFile.isFile) return null
        val properties = Properties()
        runCatching { FileInputStream(stateFile).use { properties.load(it) } }.getOrNull() ?: return null
        return properties.getProperty("activeDataset")
    }

    private fun writeActiveId(id: String) {
        root.mkdirs()
        val properties = Properties().apply { setProperty("activeDataset", id) }
        FileOutputStream(stateFile).use { properties.store(it, null) }
    }

    private fun ensureSplits(dir: File) {
        val train = File(dir, "train.txt")
        if (!train.exists()) train.writeText("")
        val valid = File(dir, "valid.txt")
        if (!valid.exists()) valid.writeText("")
    }

    private fun moveIntoPlace(source: File, target: File, createIfMissing: Boolean = false) {
        if (!source.exists()) {
            if (createIfMissing) target.mkdirs()
            return
        }
        target.parentFile?.mkdirs()
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath())
        }
    }

    private fun copySplit(source: File, target: File) {
        if (!source.exists()) return
        source.copyTo(target, overwrite = true)
        source.delete()
    }

    private fun countFiles(dir: File, extensions: Set<String>): Int =
        dir.listFiles { f -> f.isFile && f.extension.lowercase() in extensions }?.size ?: 0

    private fun slugify(name: String): String =
        name.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(40)
            .ifBlank { "dataset" }

    private fun uniqueId(base: String): String {
        var id = base
        var suffix = 2
        while (File(datasetsDir, id).exists()) {
            id = "$base-$suffix"
            suffix++
        }
        return id
    }

    private fun timestamp(): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
}

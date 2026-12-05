package com.dronetrainer.data

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WarehouseTest {

    private lateinit var project: File
    private lateinit var warehouse: Warehouse

    @Before
    fun setUp() {
        project = Files.createTempDirectory("drone-warehouse-test").toFile()
        File(project, "dataset").mkdirs()
        warehouse = Warehouse(File(project, "warehouse"), project)
        warehouse.ensureLayout()
    }

    @After
    fun tearDown() {
        project.deleteRecursively()
    }

    private fun writeLegacyDataset() {
        val images = File(project, "dataset/images").apply { mkdirs() }
        File(images, "a.jpg").writeText("a")
        File(images, "b.png").writeText("b")
        val labels = File(project, "dataset/labels").apply { mkdirs() }
        File(labels, "a.txt").writeText("0 0.5 0.5 0.2 0.2")
        File(labels, "b.txt").writeText("")
        File(project, "dataset/train.txt").writeText("a.jpg\n")
        File(project, "dataset/valid.txt").writeText("b.png\n")
    }

    @Test
    fun `bootstrap imports the legacy dataset into the warehouse and mounts it`() {
        writeLegacyDataset()

        val active = warehouse.bootstrap()

        assertEquals("drone-dataset", active.id)
        assertEquals("Drone dataset", active.name)
        val datasetDir = File(warehouse.datasetsDir, "drone-dataset")
        assertEquals(2, File(datasetDir, "images").listFiles()!!.size)
        assertEquals(2, File(datasetDir, "labels").listFiles()!!.size)
        assertEquals("a.jpg\n", File(datasetDir, "train.txt").readText())

        // Script-visible paths are symlinks that resolve into the warehouse.
        val mountedImages = File(project, "dataset/images")
        assertTrue(Files.isSymbolicLink(mountedImages.toPath()))
        assertEquals(File(datasetDir, "images").canonicalFile, mountedImages.canonicalFile)
        val mountedTrain = File(project, "dataset/train.txt")
        assertTrue(Files.isSymbolicLink(mountedTrain.toPath()))
        assertEquals("a.jpg\n", mountedTrain.readText())

        val info = warehouse.listDatasetInfos().single()
        assertEquals(2, info.images)
        assertEquals(2, info.labels)
        assertEquals(active.id, warehouse.activeDataset()?.id)
    }

    @Test
    fun `interrupted migration is completed on the next bootstrap`() {
        writeLegacyDataset()
        val dataset = warehouse.createDataset("Drone dataset") // id "drone-dataset"
        dataset.imagesDir.deleteRecursively()
        dataset.labelsDir.deleteRecursively()
        Files.move(
            File(project, "dataset/images").toPath(),
            dataset.imagesDir.toPath()
        )
        File(project, "warehouse/.migration-in-progress").writeText(dataset.id)

        val active = warehouse.bootstrap()

        assertEquals(dataset.id, active.id)
        assertEquals(2, dataset.imagesDir.listFiles()!!.size)
        assertEquals(2, dataset.labelsDir.listFiles()!!.size)
        assertEquals("a.jpg\n", dataset.trainFile.readText())
        assertTrue(Files.isSymbolicLink(File(project, "dataset/labels").toPath()))
        assertFalse(File(project, "warehouse/.migration-in-progress").exists())
    }

    @Test
    fun `bootstrap creates an empty default dataset when there is nothing to import`() {
        val active = warehouse.bootstrap()

        assertEquals("drone-dataset", active.id)
        assertTrue(active.imagesDir.isDirectory)
        assertTrue(active.labelsDir.isDirectory)
        assertTrue(Files.isSymbolicLink(File(project, "dataset/images").toPath()))
        assertEquals(0, warehouse.listDatasetInfos().single().images)
    }

    @Test
    fun `create update activate and delete datasets`() {
        val created = warehouse.createDataset("My Drone Set", "first")
        assertEquals("my-drone-set", created.id)
        assertEquals(1, warehouse.listDatasets().size)

        val updated = warehouse.updateDataset(created.id, "Renamed set", "second")
        assertEquals("Renamed set", updated.name)
        assertEquals("second", updated.description)
        assertEquals(created.id, updated.id)

        warehouse.activate(created.id)
        assertEquals(created.id, warehouse.activeDataset()?.id)

        // Metadata survives a fresh Warehouse instance.
        val reopened = Warehouse(File(project, "warehouse"), project)
        assertEquals("Renamed set", reopened.findDataset(created.id)?.name)

        val second = warehouse.createDataset("Second")
        val trash = warehouse.deleteDataset(second.id)
        assertTrue(trash.exists())
        assertFalse(File(warehouse.datasetsDir, second.id).exists())
        assertFalse(warehouse.listDatasets().any { it.id == second.id })
        warehouse.purge(trash)
        assertFalse(trash.exists())

        // The active dataset can only be deleted after activating another one.
        assertThrows(WarehouseException::class.java) { warehouse.deleteDataset(created.id) }
    }

    @Test
    fun `activate switches the mounted dataset`() {
        val first = warehouse.createDataset("First")
        val second = warehouse.createDataset("Second")
        File(first.imagesDir, "first.jpg").writeText("first")
        File(second.imagesDir, "second.jpg").writeText("second")

        warehouse.activate(first.id)
        assertEquals(
            first.imagesDir.canonicalFile,
            File(project, "dataset/images").canonicalFile
        )
        assertEquals(1, warehouse.listDatasetInfos().first { it.dataset.id == first.id }.images)

        warehouse.activate(second.id)
        assertEquals(
            second.imagesDir.canonicalFile,
            File(project, "dataset/images").canonicalFile
        )
        assertEquals(second.id, warehouse.activeDataset()?.id)
    }

    @Test
    fun `active warehouse dataset syncs paths and classes to ultralytics config`() {
        val dataYaml = File(project, "cfg/data.yaml").apply {
            parentFile.mkdirs()
            writeText(
                """
                nc: 2
                names:
                  - drone,airplane
                """.trimIndent()
            )
        }
        val first = warehouse.createDataset("Drone and airplane")

        assertEquals(listOf("drone", "airplane"), first.classNames)
        warehouse.activate(first.id)

        var config = dataYaml.readText()
        assertTrue(config.contains("path: '${first.dir.absolutePath}'"))
        assertTrue(config.contains("train: '${first.trainFile.absolutePath}'"))
        assertTrue(config.contains("val: '${first.validFile.absolutePath}'"))
        assertTrue(config.contains("nc: 2"))
        assertTrue(config.contains("  - 'drone'"))
        assertTrue(config.contains("  - 'airplane'"))
        val darknetNames = File(project, "cfg/obj.names")
        val darknetData = File(project, "cfg/obj.data")
        assertEquals("drone\nairplane\n", darknetNames.readText())
        assertTrue(darknetData.readText().contains("classes = 2"))

        warehouse.updateDataset(
            first.id,
            first.name,
            first.description,
            listOf("drone", "airplane", "bird")
        )
        config = dataYaml.readText()
        assertTrue(config.contains("nc: 3"))
        assertTrue(config.contains("  - 'bird'"))
        assertEquals("drone\nairplane\nbird\n", File(project, "cfg/obj.names").readText())
        assertTrue(File(project, "cfg/obj.data").readText().contains("classes = 3"))

        val second = warehouse.createDataset("Drone only", classNames = listOf("drone"))
        warehouse.activate(second.id)
        config = dataYaml.readText()
        assertTrue(config.contains("path: '${second.dir.absolutePath}'"))
        assertTrue(config.contains("nc: 1"))
        assertTrue(config.contains("  - 'drone'"))
        assertFalse(config.contains("  - 'airplane'"))
    }

    @Test
    fun `activation refuses to clobber a real dataset directory`() {
        val dataset = warehouse.createDataset("Guarded")
        val images = File(project, "dataset/images").apply { mkdirs() }
        File(images, "real.jpg").writeText("x")

        assertThrows(WarehouseException::class.java) { warehouse.activate(dataset.id) }
    }

    @Test
    fun `archive list and delete produced weights`() {
        val dataset = warehouse.createDataset("Weights set")
        warehouse.activate(dataset.id)
        val source = File(project, "runs/yolov11n/weights/best.pt").apply {
            parentFile.mkdirs()
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }

        val artifact = warehouse.archiveWeights("yolov11n", dataset, source, "unit test")

        assertTrue(artifact.file.isFile)
        assertEquals(4, artifact.file.length())
        assertEquals("Weights set", artifact.datasetName)
        val listed = warehouse.listWeights().single()
        assertEquals(artifact.file.canonicalFile, listed.file.canonicalFile)
        assertEquals("yolov11n", listed.model)

        warehouse.deleteWeights(listed)
        assertTrue(warehouse.listWeights().isEmpty())
        assertFalse(artifact.dir.exists())
    }

    @Test
    fun `archiving missing weights fails cleanly`() {
        assertNotNull(warehouse.listWeights())
        assertThrows(WarehouseException::class.java) {
            warehouse.archiveWeights("yolov11n", null, File(project, "missing.pt"))
        }
    }

    @Test
    fun `processed video is stored and listed`() {
        val source = File(project, "test.mp4").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

        val stored = warehouse.saveProcessedImage(source, "yolov11n", "drone-flight.mp4")

        assertTrue(stored.isFile)
        assertEquals("mp4", stored.extension)
        assertTrue(warehouse.listProcessedImages().contains(stored))
    }
}

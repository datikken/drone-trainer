package com.dronetrainer.data

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The dataset manager updates one card after a label edit rather than
 * rescanning all 53k files. These tests pin down the data-side helpers that
 * make that possible.
 */
class DatasetUpdateTest {

    private val tempDirs = mutableListOf<File>()

    @After
    fun cleanup() {
        tempDirs.forEach { it.deleteRecursively() }
    }

    private fun tempDir(): File =
        Files.createTempDirectory("drone-dataset-test").toFile().also { tempDirs += it }

    private fun item(
        dir: File,
        name: String,
        labelText: String?,
        isTrain: Boolean = false,
        isVal: Boolean = false
    ): DatasetItem {
        val image = File(dir, "$name.jpg").apply { writeText("") }
        val label = File(dir, "$name.txt")
        if (labelText != null) label.writeText(labelText)
        return DatasetItem(
            imageFile = image,
            labelFile = label,
            hasLabelFile = labelText != null,
            boxCount = labelText?.lines()?.count { it.isNotBlank() } ?: 0,
            isTrain = isTrain,
            isVal = isVal
        )
    }

    @Test
    fun `relabelItem rereads only the edited label`() {
        val dir = tempDir()
        val edited = item(dir, "edited", "0 0.5 0.5 0.2 0.2")
        val untouched = item(dir, "untouched", "")
        val before = listOf(edited, untouched)

        // Turn the edited image into a negative; the other item must not change.
        edited.labelFile.writeText("")
        val after = relabelItem(before, edited.imageFile)

        assertNotNull(after)
        assertEquals(2, after!!.size)
        assertTrue(after[0].isNegative)
        assertEquals(0, after[0].boxCount)
        assertEquals(untouched, after[1])
    }

    @Test
    fun `relabelItem picks up a newly drawn box on an unlabeled image`() {
        val dir = tempDir()
        val unlabeled = item(dir, "fresh", null)
        assertTrue(unlabeled.isUnlabeled)

        File(dir, "fresh.txt").writeText("0 0.4 0.4 0.3 0.3\n")
        val after = relabelItem(listOf(unlabeled), unlabeled.imageFile)!!

        assertTrue(after.single().isPositive)
        assertEquals(1, after.single().boxCount)
    }

    @Test
    fun `useDataset points app paths at the warehouse dataset`() {
        val dir = Files.createTempDirectory("drone-active-dataset").toFile()
        val dataset = WarehouseDataset("active", "Active set", "", 0L, 0L, dir)
        try {
            useDataset(dataset)

            assertEquals(File(dir, "images"), IMAGES_DIR)
            assertEquals(File(dir, "labels"), LABELS_DIR)
            assertEquals(File(dir, "train.txt"), TRAIN_FILE)
            assertEquals(File(dir, "valid.txt"), VALID_FILE)
            assertEquals(dataset, ACTIVE_DATASET)
        } finally {
            // Restore the legacy defaults so test order cannot leak.
            useDataset(WarehouseDataset("default", "Default", "", 0L, 0L, File(PROJECT_ROOT, "dataset")))
            dir.deleteRecursively()
        }
    }

    @Test
    fun `statsOf aggregates every counter from memory`() {
        val dir = tempDir()
        val items = listOf(
            item(dir, "p1", "0 0.5 0.5 0.2 0.2\n0 0.1 0.1 0.1 0.1", isTrain = true),
            item(dir, "p2", "0 0.5 0.5 0.2 0.2", isVal = true),
            item(dir, "n1", "", isTrain = true),
            item(dir, "u1", null, isVal = true)
        )

        val stats = statsOf(items)

        assertEquals(4, stats.totalImages)
        assertEquals(2, stats.positiveCount)
        assertEquals(1, stats.negativeCount)
        assertEquals(1, stats.unlabeledCount)
        assertEquals(3, stats.totalBoxes)
        assertEquals(2, stats.trainCount)
        assertEquals(2, stats.valCount)
    }

    @Test
    fun `statsOf on the edited list reflects the change immediately`() {
        val dir = tempDir()
        val positive = item(dir, "p", "0 0.5 0.5 0.2 0.2")
        val negative = item(dir, "n", "")
        val before = listOf(positive, negative)
        assertEquals(1, statsOf(before).positiveCount)
        assertEquals(1, statsOf(before).totalBoxes)

        // Replace the positive image with a background sample by editing its label.
        positive.labelFile.writeText("")
        val after = relabelItem(before, positive.imageFile)!!
        val stats = statsOf(after)

        assertEquals(0, stats.positiveCount)
        assertEquals(2, stats.negativeCount)
        assertEquals(0, stats.totalBoxes)
    }

    @Test
    fun `withoutItem removes only the deleted image`() {
        val dir = tempDir()
        val deleted = item(dir, "gone", "")
        val kept = item(dir, "kept", "")

        val after = withoutItem(listOf(deleted, kept), deleted.imageFile)

        assertEquals(listOf(kept), after)
    }

    @Test
    fun `relabelItem returns null when the image is not loaded`() {
        val dir = tempDir()
        assertNull(relabelItem(emptyList(), File(dir, "missing.jpg")))
        assertNull(relabelItem(listOf(item(dir, "other", "")), File(dir, "missing.jpg")))
    }
}

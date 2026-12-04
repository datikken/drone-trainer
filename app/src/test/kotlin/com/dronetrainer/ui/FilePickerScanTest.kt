package com.dronetrainer.ui

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The in-app file picker scans directories on a background thread and turns the
 * save field into a path. These tests pin down the pure helpers so filtering,
 * sorting and save-name validation never regress.
 */
class FilePickerScanTest {

    private val tempDirs = mutableListOf<File>()

    @After
    fun cleanup() {
        tempDirs.forEach { it.deleteRecursively() }
    }

    private fun tempDir(): File =
        Files.createTempDirectory("drone-picker-test").toFile().also { tempDirs += it }

    private fun fixture(): File = tempDir().apply {
        File(this, "clips").mkdirs()
        File(this, ".cache").mkdirs()
        File(this, "A.PNG").writeText("png")
        File(this, "b.jpg").writeText("jpeg")
        File(this, "notes.txt").writeText("text")
        File(this, ".hidden.jpg").writeText("hidden")
    }

    @Test
    fun `filters extensions and sorts folders first`() {
        val dir = fixture()

        val entries = scanDirectory(dir, setOf("jpg", "png"), showHidden = false)

        assertEquals(listOf("clips", "A.PNG", "b.jpg"), entries.map { it.file.name })
        val folder = entries.first()
        assertTrue(folder.isDirectory)
        assertEquals(0L, folder.sizeBytes)
        val image = entries.last()
        assertEquals(4L, image.sizeBytes)
        assertTrue(image.modifiedAt > 0L)
    }

    @Test
    fun `hidden entries appear only when requested`() {
        val dir = fixture()

        val visible = scanDirectory(dir, setOf("jpg", "png"), showHidden = false).map { it.file.name }
        val hidden = scanDirectory(dir, setOf("jpg", "png"), showHidden = true).map { it.file.name }

        assertEquals(listOf("clips", "A.PNG", "b.jpg"), visible)
        assertEquals(listOf(".cache", "clips", ".hidden.jpg", "A.PNG", "b.jpg"), hidden)
    }

    @Test
    fun `empty extension set lists every visible file`() {
        val dir = fixture()

        val names = scanDirectory(dir, emptySet(), showHidden = false).map { it.file.name }

        assertEquals(listOf("clips", "A.PNG", "b.jpg", "notes.txt"), names)
    }

    @Test
    fun `unreadable directory throws instead of silently showing nothing`() {
        val missing = File(tempDir(), "does-not-exist")

        assertThrows(IllegalStateException::class.java) {
            scanDirectory(missing, emptySet(), showHidden = false)
        }
    }

    @Test
    fun `save target appends the default extension and rejects path escapes`() {
        val dir = tempDir()

        val named = resolveSaveTarget(dir, "  photo  ", "jpg")
        assertNotNull(named)
        assertEquals("photo.jpg", named!!.name)
        assertEquals(dir.absolutePath, named.parentFile.absolutePath)

        val keepsExtension = resolveSaveTarget(dir, "clip.mp4", "jpg")
        assertEquals("clip.mp4", keepsExtension!!.name)

        assertNull(resolveSaveTarget(dir, "", "jpg"))
        assertNull(resolveSaveTarget(dir, "   ", "jpg"))
        assertNull(resolveSaveTarget(dir, "../escape.jpg", "jpg"))
        assertNull(resolveSaveTarget(dir, "sub/dir.jpg", "jpg"))

        // A folder that happens to carry the offered extension is not overwritten.
        File(dir, "folder.jpg").mkdirs()
        assertNull(resolveSaveTarget(dir, "folder.jpg", "jpg"))
    }

    @Test
    fun `path segments run from the filesystem root to the directory`() {
        val dir = tempDir().apply { File(this, "nested/deeper").mkdirs() }
        val deepest = File(dir, "nested/deeper").absoluteFile.normalize()

        val segments = pathSegments(deepest)

        assertEquals(deepest, segments.last())
        assertNull(segments.first().parentFile)
        assertTrue(segments.size >= 2)
    }
}

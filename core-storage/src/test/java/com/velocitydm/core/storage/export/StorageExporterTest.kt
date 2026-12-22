package com.velocitydm.core.storage.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class StorageExporterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun sanitizeFileNameStripsTraversalAndIllegalCharacters() {
        assertEquals("evil.txt", StorageExporter.sanitizeFileName("../../evil.txt"))
        assertEquals("payload.apk", StorageExporter.sanitizeFileName("""C:\temp\..\..\payload.apk"""))
        assertEquals("a_b_c_d_e_f_g.mp4", StorageExporter.sanitizeFileName("a:b*c?d\"e<f>g.mp4"))
        assertEquals("download", StorageExporter.sanitizeFileName(".."))
        assertEquals("download", StorageExporter.sanitizeFileName("."))
        assertEquals("download", StorageExporter.sanitizeFileName("   "))
        assertEquals("companion.txt", StorageExporter.sanitizeFileName("folder/", fallback = "companion.txt"))
    }

    @Test
    fun sanitizeFolderNameAndRelativeSubdirBlockTraversal() {
        assertEquals("download", StorageExporter.sanitizeFolderName(".."))
        assertEquals("download", StorageExporter.sanitizeFolderName("."))
        assertEquals("My_Folder", StorageExporter.sanitizeFolderName("My:Folder"))

        assertEquals("Movies/SciFi", StorageExporter.sanitizeRelativeSubdir("Movies\\..\\SciFi\\."))
        assertNull(StorageExporter.sanitizeRelativeSubdir("../../.."))
        assertNull(StorageExporter.sanitizeRelativeSubdir("   "))
    }

    @Test
    fun exportFileToDirectoryCreatesDirsAndGeneratesUniqueNamesOnCollision() {
        val staging1 = File(tempFolder.root, "stage1.bin").apply { writeText("alpha") }
        val staging2 = File(tempFolder.root, "stage2.bin").apply { writeText("beta") }
        val staging3 = File(tempFolder.root, "stage3.bin").apply { writeText("gamma") }
        val destDir = File(tempFolder.root, "exports/Movies")

        val out1 = StorageExporter.exportFileToDirectory(staging1, destDir, "../report.pdf")
        val out2 = StorageExporter.exportFileToDirectory(staging2, destDir, "report.pdf")
        val out3 = StorageExporter.exportFileToDirectory(staging3, destDir, "report.pdf")

        assertEquals(destDir.canonicalFile, out1.parentFile?.canonicalFile)
        assertEquals("report.pdf", out1.name)
        assertEquals("report (1).pdf", out2.name)
        assertEquals("report (2).pdf", out3.name)
        assertEquals("alpha", out1.readText())
        assertEquals("beta", out2.readText())
        assertEquals("gamma", out3.readText())
    }

    @Test
    fun exportFileToDirectoryHandlesExtensionlessFiles() {
        val s1 = File(tempFolder.root, "s1").apply { writeText("one") }
        val s2 = File(tempFolder.root, "s2").apply { writeText("two") }
        val destDir = tempFolder.newFolder("noext")

        val f1 = StorageExporter.exportFileToDirectory(s1, destDir, "README")
        val f2 = StorageExporter.exportFileToDirectory(s2, destDir, "README")

        assertEquals("README", f1.name)
        assertEquals("README (1)", f2.name)
    }

    @Test
    fun reserveUniqueFileIsThreadSafeUnderConcurrentExports() {
        val destDir = tempFolder.newFolder("concurrent")
        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks = (1..16).map { idx ->
                Callable {
                    val src = File(tempFolder.root, "src_$idx.txt").apply { writeText("payload-$idx") }
                    StorageExporter.exportFileToDirectory(src, destDir, "video.mp4")
                }
            }
            val results = pool.invokeAll(tasks).map { it.get() }
            val uniquePaths = results.map { it.absolutePath }.toSet()
            assertEquals(16, uniquePaths.size)
            assertTrue(results.all { it.exists() && it.readText().startsWith("payload-") })
        } finally {
            pool.shutdownNow()
        }
    }
}
package com.velocitydm.core.storage.export

import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ZipExtractorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun extractsNormalZipAndPreservesZeroByteFiles() {
        val zipFile = File(tempFolder.root, "sample.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            zos.putNextEntry(ZipEntry("hello.txt"))
            zos.write("hello world".toByteArray())
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("empty.txt"))
            zos.closeEntry()
        }

        val destParent = tempFolder.newFolder("out")
        val result = ZipExtractor.extractZipToDirectory(zipFile, destParent)

        assertTrue(result is ZipExtractResult.Success)
        val success = result as ZipExtractResult.Success
        assertEquals(2, success.fileCount)
        assertTrue(success.isDirectory)
        assertEquals(11L, success.extractedTotalBytes)

        val outFolder = File(destParent, "sample")
        assertEquals("hello world", File(outFolder, "hello.txt").readText())
        assertTrue(File(outFolder, "empty.txt").exists())
        assertEquals(0L, File(outFolder, "empty.txt").length())
    }

    @Test
    fun extractsSingleFileAndNestedPaths() {
        val singleZip = File(tempFolder.root, "single.zip")
        ZipOutputStream(FileOutputStream(singleZip)).use { zos ->
            zos.putNextEntry(ZipEntry("nested/dir/readme.md"))
            zos.write("# Velocity".toByteArray())
            zos.closeEntry()
        }

        val destParent = tempFolder.newFolder("out_nested")
        val result = ZipExtractor.extractZipToDirectory(singleZip, destParent)

        assertTrue(result is ZipExtractResult.Success)
        val success = result as ZipExtractResult.Success
        assertEquals(1, success.fileCount)
        assertFalse(success.isDirectory)
        assertEquals("readme.md", success.primaryFileName)
        assertEquals("# Velocity", File(destParent, "single/nested/dir/readme.md").readText())
    }

    @Test
    fun blocksZipSlipTraversalEntriesWithoutExtractingAnything() {
        val maliciousZip = File(tempFolder.root, "evil.zip")
        ZipOutputStream(FileOutputStream(maliciousZip)).use { zos ->
            zos.putNextEntry(ZipEntry("legit.txt"))
            zos.write("ok".toByteArray())
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("../../evil.txt"))
            zos.write("pwned".toByteArray())
            zos.closeEntry()
        }

        val workspace = tempFolder.newFolder("sandbox")
        val destParent = File(workspace, "nested/extract_here").apply { mkdirs() }
        val result = ZipExtractor.extractZipToDirectory(maliciousZip, destParent)

        assertTrue(result is ZipExtractResult.Error)
        assertFalse(File(workspace, "evil.txt").exists())
        assertFalse(File(tempFolder.root, "evil.txt").exists())
        assertFalse(File(destParent, "evil/legit.txt").exists())
    }

    @Test
    fun blocksWindowsBackslashAndAbsoluteZipSlipEntries() {
        assertFalse(ZipExtractor.isSafeZipEntryName("..\\..\\evil.txt"))
        assertFalse(ZipExtractor.isSafeZipEntryName("/etc/passwd"))
        assertFalse(ZipExtractor.isSafeZipEntryName("C:\\Windows\\evil.dll"))
        assertFalse(ZipExtractor.isSafeZipEntryName("foo\u0000bar.txt"))
        assertTrue(ZipExtractor.isSafeZipEntryName("folder/sub/file.txt"))
    }

    @Test
    fun handlesPasswordProtectedZipSuccessMissingAndWrongPassword() {
        val sourceFile = File(tempFolder.root, "secret.txt").apply {
            writeText("top secret payload")
        }
        val encryptedZip = File(tempFolder.root, "encrypted.zip")
        val params = ZipParameters().apply {
            isEncryptFiles = true
            encryptionMethod = EncryptionMethod.AES
            aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
        }
        ZipFile(encryptedZip, "correct-pass".toCharArray()).addFile(sourceFile, params)

        val destParent = tempFolder.newFolder("out_enc")

        val noPassResult = ZipExtractor.extractZipToDirectory(encryptedZip, destParent, password = null)
        assertEquals(ZipExtractResult.NeedsPassword, noPassResult)

        val wrongPassResult = ZipExtractor.extractZipToDirectory(encryptedZip, destParent, password = "wrong-pass")
        assertEquals(ZipExtractResult.NeedsPassword, wrongPassResult)

        val okResult = ZipExtractor.extractZipToDirectory(encryptedZip, destParent, password = "correct-pass")
        assertTrue(okResult is ZipExtractResult.Success)
        val success = okResult as ZipExtractResult.Success
        assertEquals(1, success.fileCount)
        assertEquals("top secret payload", File(destParent, "encrypted/secret.txt").readText())
    }

    @Test
    fun renamesDuplicateFilesInsteadOfOverwritingOnReExtract() {
        val zipFile = File(tempFolder.root, "dup.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            zos.putNextEntry(ZipEntry("notes.txt"))
            zos.write("first".toByteArray())
            zos.closeEntry()
        }

        val destParent = tempFolder.newFolder("out_dup")
        val first = ZipExtractor.extractZipToDirectory(zipFile, destParent)
        assertTrue(first is ZipExtractResult.Success)

        val zipFile2 = File(tempFolder.root, "dup2.zip")
        ZipOutputStream(FileOutputStream(zipFile2)).use { zos ->
            zos.putNextEntry(ZipEntry("notes.txt"))
            zos.write("second".toByteArray())
            zos.closeEntry()
        }

        val second = ZipExtractor.extractZipToDirectory(zipFile2, destParent, displayName = "dup.zip")
        assertTrue(second is ZipExtractResult.Success)

        val outDir = File(destParent, "dup")
        assertEquals("first", File(outDir, "notes.txt").readText())
        assertEquals("second", File(outDir, "notes (1).txt").readText())
    }

    @Test
    fun returnsErrorOnEmptyOrInvalidZipArchive() {
        val emptyZip = File(tempFolder.root, "empty.zip")
        ZipOutputStream(FileOutputStream(emptyZip)).use { zos ->
            zos.putNextEntry(ZipEntry("empty_dir/"))
            zos.closeEntry()
        }
        val destParent = tempFolder.newFolder("out_empty")
        val emptyResult = ZipExtractor.extractZipToDirectory(emptyZip, destParent)
        assertTrue(emptyResult is ZipExtractResult.Error)

        val corruptZip = File(tempFolder.root, "corrupt.zip").apply {
            writeText("not actually a zip")
        }
        val corruptResult = ZipExtractor.extractZipToDirectory(corruptZip, destParent)
        assertTrue(corruptResult is ZipExtractResult.Error)
    }

    @Test
    fun sanitizesArchiveDisplayNameAgainstTraversal() {
        assertEquals("evil", ZipExtractor.sanitizeExtractFolderName("../../evil.zip", "123"))
        assertEquals("extracted_123", ZipExtractor.sanitizeExtractFolderName("..zip", "123"))
        assertEquals("extracted_123", ZipExtractor.sanitizeExtractFolderName("..", "123"))
        assertEquals("my_zip_file", ZipExtractor.sanitizeExtractFolderName("my:zip*file.ZIP", "123"))
    }
}
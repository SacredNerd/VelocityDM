package com.velocitydm.feature.filemanager.data

import com.velocitydm.core.storage.prefs.FileSortMode
import com.velocitydm.feature.filemanager.model.FileCategory
import com.velocitydm.feature.filemanager.model.FileNodeLocation
import com.velocitydm.feature.filemanager.model.TreeNode
import com.velocitydm.feature.filemanager.model.TreeRootKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FileOperationsAndClassifierTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun localFileOps_createRenameDeleteAndSanitize() {
        assertEquals("a_b_c", LocalFileOps.sanitizeSegment(" a/b\\c "))
        assertTrue(runCatching { LocalFileOps.requireValidSegment("..") }.isFailure)
        assertTrue(runCatching { LocalFileOps.requireValidSegment("   ") }.isFailure)

        val root = tempFolder.newFolder("ops")
        val sub = LocalFileOps.createFolder(root, "docs")
        assertTrue(sub.exists() && sub.isDirectory)
        assertTrue(runCatching { LocalFileOps.createFolder(root, "docs") }.isFailure)

        val txt = LocalFileOps.createTextFile(sub, "note.txt", "hello")
        assertEquals("hello", txt.readText())
        assertTrue(runCatching { LocalFileOps.createTextFile(sub, "note.txt", "x") }.isFailure)

        val renamed = LocalFileOps.renameLocal(txt, "renamed.txt")
        assertFalse(txt.exists())
        assertTrue(renamed.exists())
        assertEquals("hello", renamed.readText())
        assertEquals(renamed, LocalFileOps.renameLocal(renamed, "renamed.txt"))

        assertTrue(LocalFileOps.deleteLocal(sub))
        assertFalse(sub.exists())
        assertFalse(LocalFileOps.deleteLocal(sub))
    }

    @Test
    fun localFileOps_copyMoveCollisionAndSelfMovePrevention() {
        val srcDir = tempFolder.newFolder("src")
        val nested = File(srcDir, "nested").apply { mkdirs() }
        val fileA = File(nested, "alpha.txt").apply { writeText("payload") }

        val dstDir = tempFolder.newFolder("dst")
        val existingCollision = File(dstDir, "alpha.txt").apply { writeText("existing") }
        assertTrue(existingCollision.exists())

        // Copy file with collision -> creates "alpha (1).txt"
        val copiedFile = LocalFileOps.transferLocalToDir(fileA, dstDir, isMove = false)
        assertEquals("alpha (1).txt", copiedFile.name)
        assertEquals("payload", copiedFile.readText())
        assertTrue(fileA.exists())

        // Self-move / subfolder-move prevention
        assertTrue(runCatching { LocalFileOps.transferLocalToDir(srcDir, srcDir, isMove = true) }.isFailure)
        assertTrue(runCatching { LocalFileOps.transferLocalToDir(srcDir, nested, isMove = true) }.isFailure)
        assertTrue(runCatching { LocalFileOps.transferLocalToDir(srcDir, nested, isMove = false) }.isFailure)

        // Move into same parent folder rejected
        assertTrue(runCatching { LocalFileOps.transferLocalToDir(fileA, nested, isMove = true) }.isFailure)

        // Move folder to dstDir
        val movedDir = LocalFileOps.transferLocalToDir(srcDir, dstDir, isMove = true)
        assertTrue(movedDir.exists())
        assertFalse(srcDir.exists())
        assertEquals("payload", File(movedDir, "nested/alpha.txt").readText())
    }

    @Test
    fun localFileOps_symlinkCycleDoesNotLoopInfinitely() {
        val dir = tempFolder.newFolder("sym_root")
        val sub = File(dir, "sub").apply { mkdirs() }
        File(sub, "data.bin").writeBytes(ByteArray(128))
        val linkPath = File(sub, "loop").toPath()
        val created = runCatching {
            Files.createSymbolicLink(linkPath, dir.toPath())
            true
        }.getOrDefault(false)
        if (!created) return

        val size = LocalFileOps.folderSizeBytes(dir)
        assertEquals(128L, size)

        val copyDest = tempFolder.newFolder("sym_copy")
        LocalFileOps.copyLocalRecursive(dir, File(copyDest, "copied"))
        assertTrue(File(copyDest, "copied/sub/data.bin").exists())
    }

    @Test
    fun localFileOps_analyzeLocalDiskMapCalculatesFractions() {
        val dir = tempFolder.newFolder("diskmap")
        File(dir, "big.bin").writeBytes(ByteArray(300))
        val sub = File(dir, "sub").apply { mkdirs() }
        File(sub, "small.txt").writeBytes(ByteArray(100))

        val segments = LocalFileOps.analyzeLocalDiskMap(dir)
        assertEquals(2, segments.size)
        assertEquals("big.bin", segments[0].name)
        assertEquals(0.75f, segments[0].fraction, 0.01f)
        assertEquals("sub", segments[1].name)
        assertTrue(segments[1].isDirectory)
        assertEquals(0.25f, segments[1].fraction, 0.01f)
    }

    @Test
    fun archiveBrowser_rejectsZipSlipTraversal() = runBlocking {
        val zipFile = File(tempFolder.root, "evil_zip.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            zos.putNextEntry(ZipEntry("../../outside.txt"))
            zos.write("pwned".toByteArray())
            zos.closeEntry()
        }

        val destDir = tempFolder.newFolder("zip_out")
        val res = ArchiveBrowserHelper.extractAllToDir(
            archiveFile = zipFile,
            archiveName = "evil_zip.zip",
            destDir = destDir,
            password = null
        )
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull() is SecurityException)
        assertFalse(File(tempFolder.root, "outside.txt").exists())

        val singleRes = ArchiveBrowserHelper.extractEntryToFile(
            archiveFile = zipFile,
            archiveName = "evil_zip.zip",
            entryPath = "../../outside.txt",
            destFile = File(destDir, "out.txt"),
            password = null
        )
        assertTrue(singleRes.isFailure)
    }

    @Test
    fun archiveBrowser_rejectsTarTraversalAndSkipsSymlinks() = runBlocking {
        val evilTar = File(tempFolder.root, "evil.tar")
        val payload = "evil".toByteArray()
        FileOutputStream(evilTar).use { out ->
            out.write(buildTarHeader("../escape.txt", payload.size.toLong(), typeFlag = '0'))
            out.write(payload)
            out.write(ByteArray((512 - payload.size % 512) % 512))
            out.write(ByteArray(1024))
        }

        val destDir = tempFolder.newFolder("tar_evil_out")
        val evilRes = ArchiveBrowserHelper.extractAllToDir(evilTar, "evil.tar", destDir, null)
        assertTrue(evilRes.isFailure)
        assertTrue(evilRes.exceptionOrNull() is SecurityException)
        assertFalse(File(tempFolder.root, "escape.txt").exists())

        // Valid tar with "./" dir, symlink ('2'), and regular file
        val safeTar = File(tempFolder.root, "mixed.tar")
        val okData = "ok".toByteArray()
        FileOutputStream(safeTar).use { out ->
            out.write(buildTarHeader("./", 0L, typeFlag = '5'))
            out.write(buildTarHeader("sym_link", 0L, typeFlag = '2'))
            out.write(buildTarHeader("good/file.txt", okData.size.toLong(), typeFlag = '0'))
            out.write(okData)
            out.write(ByteArray((512 - okData.size % 512) % 512))
            out.write(ByteArray(1024))
        }
        val safeOut = tempFolder.newFolder("tar_safe_out")
        val count = ArchiveBrowserHelper.extractAllToDir(safeTar, "mixed.tar", safeOut, null).getOrThrow()
        assertEquals(1, count)
        assertEquals("ok", File(safeOut, "good/file.txt").readText())
        assertFalse(File(safeOut, "sym_link").exists())
    }

    @Test
    fun archiveBrowser_isSafeRelativeEntryPathAndGzipRoundTrip() = runBlocking {
        assertFalse(ArchiveBrowserHelper.isSafeRelativeEntryPath("../a.txt"))
        assertFalse(ArchiveBrowserHelper.isSafeRelativeEntryPath("a/../../b.txt"))
        assertFalse(ArchiveBrowserHelper.isSafeRelativeEntryPath("..\\..\\b.txt"))
        assertFalse(ArchiveBrowserHelper.isSafeRelativeEntryPath("C:\\windows\\system32"))
        assertFalse(ArchiveBrowserHelper.isSafeRelativeEntryPath("bad\u0000name.txt"))
        assertFalse(ArchiveBrowserHelper.isSafeRelativeEntryPath(""))
        assertTrue(ArchiveBrowserHelper.isSafeRelativeEntryPath("folder/sub/file.txt"))

        val gzFile = File(tempFolder.root, "notes.txt.gz")
        ByteArrayOutputStream().use { baos ->
            GZIPOutputStream(baos).use { gz -> gz.write("gzipped content".toByteArray()) }
            gzFile.writeBytes(baos.toByteArray())
        }
        val entries = ArchiveBrowserHelper.listChildren(gzFile, "notes.txt.gz", "", null).getOrThrow()
        assertEquals(1, entries.size)
        assertEquals("notes.txt", entries[0].name)

        val outDir = tempFolder.newFolder("gz_out")
        val count = ArchiveBrowserHelper.extractAllToDir(gzFile, "notes.txt.gz", outDir, null).getOrThrow()
        assertEquals(1, count)
        assertEquals("gzipped content", File(outDir, "notes.txt").readText())
    }

    @Test
    fun fileTypeClassifier_jvmSafeMimeLookupAndEdgeCases() {
        assertEquals("video/x-matroska", FileTypeClassifier.guessMimeType("clip.MKV"))
        assertEquals("text/vtt", FileTypeClassifier.guessMimeType("subs.vtt"))
        assertEquals("text/x-kotlin", FileTypeClassifier.guessMimeType("Main.kt"))
        assertEquals("application/octet-stream", FileTypeClassifier.guessMimeType("unknown.zz999"))
        assertEquals("application/octet-stream", FileTypeClassifier.guessMimeType("Makefile"))

        assertEquals("", FileTypeClassifier.extensionOf(".gitignore"))
        assertEquals("", FileTypeClassifier.extensionOf("trailing."))
        assertEquals("gz", FileTypeClassifier.extensionOf("dir/sub.tar.gz"))

        assertEquals(FileCategory.TEXT, FileTypeClassifier.classify("Makefile", false))
        assertEquals(FileCategory.IMAGE, FileTypeClassifier.classify("blob", false, mimeHint = "image/png"))
        assertEquals(FileCategory.FOLDER, FileTypeClassifier.classify("any.mp4", true))
        assertTrue(FileTypeClassifier.isZipContainer("comic.cbz"))
        assertFalse(FileTypeClassifier.isZipContainer("backup.tar"))
    }

    @Test
    fun treeHierarchyUtils_sortModesAndFlattenExcludesNoticesFromCounts() {
        val root = TreeNode(
            id = "root",
            parentId = null,
            name = "Root",
            depth = 0,
            isDirectory = true,
            isExpandable = true,
            location = FileNodeLocation.LocalFile("/tmp/root"),
            rootKind = TreeRootKind.INTERNAL_STORAGE
        )
        val dirZ = TreeNode(
            id = "dirZ",
            parentId = "root",
            name = "Zeta",
            depth = 1,
            isDirectory = true,
            isExpandable = true,
            sizeBytes = 10L,
            lastModifiedMillis = 100L,
            location = FileNodeLocation.LocalFile("/tmp/root/Zeta"),
            rootKind = TreeRootKind.INTERNAL_STORAGE
        )
        val fileA = TreeNode(
            id = "fileA",
            parentId = "root",
            name = "alpha.txt",
            depth = 1,
            isDirectory = false,
            isExpandable = false,
            sizeBytes = 500L,
            lastModifiedMillis = 200L,
            location = FileNodeLocation.LocalFile("/tmp/root/alpha.txt"),
            rootKind = TreeRootKind.INTERNAL_STORAGE
        )
        val fileB = TreeNode(
            id = "fileB",
            parentId = "root",
            name = "beta.bin",
            depth = 1,
            isDirectory = false,
            isExpandable = false,
            sizeBytes = 100L,
            lastModifiedMillis = 300L,
            location = FileNodeLocation.LocalFile("/tmp/root/beta.bin"),
            rootKind = TreeRootKind.INTERNAL_STORAGE
        )
        val notice = TreeNode(
            id = "notice",
            parentId = "root",
            name = "Empty",
            depth = 1,
            isDirectory = false,
            isExpandable = false,
            location = FileNodeLocation.EmptyNotice("Empty"),
            rootKind = TreeRootKind.INTERNAL_STORAGE
        )
        assertFalse(notice.isSelectable)
        assertTrue(fileA.isSelectable)

        val bySizeDesc = TreeHierarchyUtils.sortNodes(listOf(fileB, fileA, dirZ), FileSortMode.SIZE, ascending = false)
        assertEquals(listOf("Zeta", "alpha.txt", "beta.bin"), bySizeDesc.map { it.name })

        val byExtAsc = TreeHierarchyUtils.sortNodes(listOf(fileA, fileB), FileSortMode.EXTENSION, ascending = true)
        assertEquals(listOf("beta.bin", "alpha.txt"), byExtAsc.map { it.name })

        val flat = TreeHierarchyUtils.flattenTree(
            roots = listOf(root),
            childrenByParentId = mapOf("root" to listOf(dirZ, fileA, fileB, notice)),
            expandedIds = setOf("root"),
            loadingIds = emptySet(),
            activeFocusId = null
        )
        assertEquals(1, flat[0].childFolderCount)
        assertEquals(2, flat[0].childFileCount) // notice excluded
    }

    private fun buildTarHeader(path: String, size: Long, typeFlag: Char): ByteArray {
        val header = ByteArray(512)
        val nameBytes = path.toByteArray(Charsets.UTF_8)
        System.arraycopy(nameBytes, 0, header, 0, minOf(nameBytes.size, 100))
        "0000644\u0000".toByteArray().copyInto(header, 100)
        "0000000\u0000".toByteArray().copyInto(header, 108)
        "0000000\u0000".toByteArray().copyInto(header, 116)
        String.format("%011o\u0000", size).toByteArray().copyInto(header, 124)
        "00000000000\u0000".toByteArray().copyInto(header, 136)
        "        ".toByteArray().copyInto(header, 148)
        header[156] = typeFlag.code.toByte()
        "ustar\u000000".toByteArray().copyInto(header, 257)
        val checksum = header.sumOf { it.toInt() and 0xFF }
        String.format("%06o\u0000 ", checksum).toByteArray().copyInto(header, 148)
        return header
    }

    @Test
    fun computeHiddenToggleName_prependsAndStripsDotSafely() {
        assertEquals(".movie.mkv", FileOperationsRepository.computeHiddenToggleName("movie.mkv"))
        assertEquals("movie.mkv", FileOperationsRepository.computeHiddenToggleName(".movie.mkv"))
        assertEquals(".Secrets", FileOperationsRepository.computeHiddenToggleName("Secrets"))
        assertEquals("Secrets", FileOperationsRepository.computeHiddenToggleName("..Secrets"))
        assertTrue(runCatching { FileOperationsRepository.computeHiddenToggleName("...") }.isFailure)
    }

    @Test
    fun treeHierarchyUtils_sortNodesKeepsPermissionGatePinnedFirstInAllModes() {
        val gate = TreeNode(
            id = "perm_gate:velocity",
            parentId = null,
            name = "Grant Folder Access (Download/Velocity)",
            depth = 0,
            isDirectory = false,
            isExpandable = false,
            sizeBytes = -1L,
            lastModifiedMillis = 0L,
            location = FileNodeLocation.PermissionGate(TreeRootKind.VELOCITY_DOWNLOADS),
            rootKind = TreeRootKind.VELOCITY_DOWNLOADS
        )
        val folderA = TreeNode(
            id = "dirA",
            parentId = null,
            name = "Apps",
            depth = 0,
            isDirectory = true,
            isExpandable = true,
            sizeBytes = 0L,
            lastModifiedMillis = 1000L,
            location = FileNodeLocation.LocalFile("/tmp/Apps"),
            rootKind = TreeRootKind.VELOCITY_DOWNLOADS
        )
        val fileZ = TreeNode(
            id = "fileZ",
            parentId = null,
            name = "zeta.zip",
            depth = 0,
            isDirectory = false,
            isExpandable = false,
            sizeBytes = 9999L,
            lastModifiedMillis = 5000L,
            location = FileNodeLocation.LocalFile("/tmp/zeta.zip"),
            rootKind = TreeRootKind.VELOCITY_DOWNLOADS
        )

        for (mode in FileSortMode.entries) {
            for (asc in listOf(true, false)) {
                val sorted = TreeHierarchyUtils.sortNodes(listOf(fileZ, folderA, gate), mode, asc)
                assertEquals(
                    "Expected PermissionGate first for mode=$mode asc=$asc",
                    "perm_gate:velocity",
                    sorted.first().id
                )
            }
        }
    }

    @Test
    fun fileTypeClassifier_resolveExternalViewerTypeHandlesSupportedAndRejectsApk() {
        assertEquals(
            com.velocitydm.feature.filemanager.model.ViewerType.VIDEO,
            FileTypeClassifier.resolveExternalViewerType("movie.mkv", "application/octet-stream")
        )
        assertEquals(
            com.velocitydm.feature.filemanager.model.ViewerType.AUDIO,
            FileTypeClassifier.resolveExternalViewerType("track", "audio/flac")
        )
        assertEquals(
            com.velocitydm.feature.filemanager.model.ViewerType.IMAGE,
            FileTypeClassifier.resolveExternalViewerType("photo", "image/webp")
        )
        assertEquals(
            com.velocitydm.feature.filemanager.model.ViewerType.PDF,
            FileTypeClassifier.resolveExternalViewerType("document", "application/pdf")
        )
        assertEquals(
            com.velocitydm.feature.filemanager.model.ViewerType.TEXT,
            FileTypeClassifier.resolveExternalViewerType("config.json", null)
        )
        assertEquals(
            com.velocitydm.feature.filemanager.model.ViewerType.TEXT,
            FileTypeClassifier.resolveExternalViewerType("subs.srt", "application/x-subrip")
        )
        assertEquals(
            com.velocitydm.feature.filemanager.model.ViewerType.SQLITE,
            FileTypeClassifier.resolveExternalViewerType("cache.sqlite", "application/octet-stream")
        )
        assertEquals(
            com.velocitydm.feature.filemanager.model.ViewerType.FONT,
            FileTypeClassifier.resolveExternalViewerType("inter.ttf", "font/ttf")
        )
        assertEquals(
            com.velocitydm.feature.filemanager.model.ViewerType.TEXT,
            FileTypeClassifier.resolveExternalViewerType("README", "application/octet-stream") { true }
        )
        assertEquals(
            null,
            FileTypeClassifier.resolveExternalViewerType("app.apk", "application/vnd.android.package-archive")
        )
        assertEquals(
            null,
            FileTypeClassifier.resolveExternalViewerType("payload.bin", "application/octet-stream") { false }
        )
    }
}

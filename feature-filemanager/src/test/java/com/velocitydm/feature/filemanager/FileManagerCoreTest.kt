package com.velocitydm.feature.filemanager

import com.velocitydm.core.storage.prefs.FileSortMode
import com.velocitydm.feature.filemanager.data.ArchiveBrowserHelper
import com.velocitydm.feature.filemanager.data.ArchivePasswordException
import com.velocitydm.feature.filemanager.data.FileTypeClassifier
import com.velocitydm.feature.filemanager.data.TreeHierarchyUtils
import com.velocitydm.feature.filemanager.model.FileCategory
import com.velocitydm.feature.filemanager.model.FileNodeLocation
import com.velocitydm.feature.filemanager.model.TreeNode
import com.velocitydm.feature.filemanager.model.TreeRootKind
import com.velocitydm.feature.filemanager.model.ViewerType
import com.velocitydm.feature.filemanager.viewer.ViewerPayloadItem
import com.velocitydm.feature.filemanager.viewer.isSameMediaItem
import com.velocitydm.feature.filemanager.viewer.mergeRicherMediaItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream

class FileManagerCoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun fileTypeClassifier_handlesAllMajorFileTypes() {
        assertEquals(FileCategory.IMAGE, FileTypeClassifier.classify("photo.webp", false))
        assertEquals(FileCategory.VIDEO, FileTypeClassifier.classify("movie.mkv", false))
        assertEquals(FileCategory.AUDIO, FileTypeClassifier.classify("track.flac", false))
        assertEquals(FileCategory.PDF, FileTypeClassifier.classify("manual.pdf", false))
        assertEquals(FileCategory.CODE, FileTypeClassifier.classify("Main.kt", false))
        assertEquals(FileCategory.MARKDOWN, FileTypeClassifier.classify("README.md", false))
        assertEquals(FileCategory.HTML, FileTypeClassifier.classify("index.html", false))
        assertEquals(FileCategory.TEXT, FileTypeClassifier.classify("notes.log", false))
        assertEquals(FileCategory.APK, FileTypeClassifier.classify("app.apk", false))
        assertEquals(FileCategory.APK, FileTypeClassifier.classify("bundle.apks", false))
        assertEquals(FileCategory.APK, FileTypeClassifier.classify("game.xapk", false))
        assertEquals(FileCategory.APK, FileTypeClassifier.classify("pkg.apkm", false))
        assertEquals(FileCategory.SQLITE, FileTypeClassifier.classify("data.sqlite3", false))
        assertEquals(FileCategory.FONT, FileTypeClassifier.classify("JetBrainsMono.ttf", false))
        assertEquals(FileCategory.ARCHIVE, FileTypeClassifier.classify("bundle.tar", false))
        assertEquals(FileCategory.TORRENT, FileTypeClassifier.classify("ubuntu.torrent", false))
        assertEquals(FileCategory.BINARY, FileTypeClassifier.classify("firmware.bin", false))

        assertEquals(ViewerType.IMAGE, FileTypeClassifier.defaultViewerFor(FileCategory.IMAGE))
        assertEquals(ViewerType.VIDEO, FileTypeClassifier.defaultViewerFor(FileCategory.VIDEO))
        assertEquals(ViewerType.AUDIO, FileTypeClassifier.defaultViewerFor(FileCategory.AUDIO))
        assertEquals(ViewerType.PDF, FileTypeClassifier.defaultViewerFor(FileCategory.PDF))
        assertEquals(ViewerType.TEXT, FileTypeClassifier.defaultViewerFor(FileCategory.CODE))
        assertEquals(ViewerType.APK, FileTypeClassifier.defaultViewerFor(FileCategory.APK))
        assertEquals(ViewerType.SQLITE, FileTypeClassifier.defaultViewerFor(FileCategory.SQLITE))
        assertEquals(ViewerType.FONT, FileTypeClassifier.defaultViewerFor(FileCategory.FONT))
        assertEquals(ViewerType.HEX, FileTypeClassifier.defaultViewerFor(FileCategory.BINARY))

        assertTrue(FileTypeClassifier.isExpandableArchive("archive.zip"))
        assertFalse(FileTypeClassifier.isExpandableArchive("release.apk"))
        assertFalse(FileTypeClassifier.isExpandableArchive("split.apks"))
        assertFalse(FileTypeClassifier.isExpandableArchive("bundle.xapk"))
        assertTrue(FileTypeClassifier.isExpandableArchive("backup.tgz"))
        assertFalse(FileTypeClassifier.isExpandableArchive("song.mp3"))
    }

    @Test
    fun fileTypeClassifier_detectsTextVsBinary() {
        assertTrue(FileTypeClassifier.looksTextual("Hello VelocityDM\nLine 2\tOK".toByteArray()))
        assertFalse(FileTypeClassifier.looksTextual(byteArrayOf(0x7F, 0x45, 0x4C, 0x46, 0x00, 0x01, 0x02)))
    }

    @Test
    fun archiveBrowser_createsListsAndExtractsEncryptedZip() = runBlocking {
        val srcRoot = tempFolder.newFolder("src")
        val subDir = File(srcRoot, "docs").apply { mkdirs() }
        File(subDir, "secret.txt").writeText("top secret content")
        File(srcRoot, "root.json").writeText("{\"ok\":true}")

        val zipFile = File(tempFolder.root, "encrypted.zip")
        ArchiveBrowserHelper.createZip(
            sources = listOf(subDir, File(srcRoot, "root.json")),
            destZipFile = zipFile,
            password = "pass123"
        ).getOrThrow()

        val rootEntries = ArchiveBrowserHelper.listChildren(
            archiveFile = zipFile,
            archiveName = "encrypted.zip",
            parentDir = "",
            password = "pass123"
        ).getOrThrow()

        assertEquals(2, rootEntries.size)
        assertTrue(rootEntries.any { it.name == "docs" && it.isDirectory })
        assertTrue(rootEntries.any { it.name == "root.json" && !it.isDirectory })

        val docsEntries = ArchiveBrowserHelper.listChildren(
            archiveFile = zipFile,
            archiveName = "encrypted.zip",
            parentDir = "docs",
            password = "pass123"
        ).getOrThrow()
        assertEquals(1, docsEntries.size)
        assertEquals("secret.txt", docsEntries.first().name)

        val badDest = File(tempFolder.root, "bad_out.txt")
        val wrongRes = ArchiveBrowserHelper.extractEntryToFile(
            archiveFile = zipFile,
            archiveName = "encrypted.zip",
            entryPath = "docs/secret.txt",
            destFile = badDest,
            password = "wrong"
        )
        assertTrue(wrongRes.isFailure)
        assertTrue(wrongRes.exceptionOrNull() is ArchivePasswordException)

        val goodDest = File(tempFolder.root, "good_out.txt")
        ArchiveBrowserHelper.extractEntryToFile(
            archiveFile = zipFile,
            archiveName = "encrypted.zip",
            entryPath = "docs/secret.txt",
            destFile = goodDest,
            password = "pass123"
        ).getOrThrow()
        assertEquals("top secret content", goodDest.readText())
    }

    @Test
    fun archiveBrowser_listsAndExtractsTarArchive() = runBlocking {
        val tarFile = File(tempFolder.root, "sample.tar")
        val payload = "hello tar tree!".toByteArray(Charsets.UTF_8)
        FileOutputStream(tarFile).use { out ->
            out.write(buildTarHeader("nested/hello.txt", payload.size.toLong()))
            out.write(payload)
            val pad = (512 - (payload.size % 512)) % 512
            if (pad > 0) out.write(ByteArray(pad))
            out.write(ByteArray(1024))
        }

        val root = ArchiveBrowserHelper.listChildren(
            archiveFile = tarFile,
            archiveName = "sample.tar",
            parentDir = "",
            password = null
        ).getOrThrow()
        assertEquals(1, root.size)
        assertEquals("nested", root.first().name)
        assertTrue(root.first().isDirectory)

        val nested = ArchiveBrowserHelper.listChildren(
            archiveFile = tarFile,
            archiveName = "sample.tar",
            parentDir = "nested",
            password = null
        ).getOrThrow()
        assertEquals(1, nested.size)
        assertEquals("hello.txt", nested.first().name)

        val extracted = File(tempFolder.root, "tar_out.txt")
        ArchiveBrowserHelper.extractEntryToFile(
            archiveFile = tarFile,
            archiveName = "sample.tar",
            entryPath = "nested/hello.txt",
            destFile = extracted,
            password = null
        ).getOrThrow()
        assertEquals("hello tar tree!", extracted.readText())
    }

    @Test
    fun treeHierarchyUtils_flattensTreeWithRailMasksAndSortsFoldersFirst() {
        val root = TreeNode(
            id = "root:downloads",
            parentId = null,
            name = "Downloads",
            depth = 0,
            isDirectory = true,
            isExpandable = true,
            location = FileNodeLocation.VirtualRoot("root:downloads", TreeRootKind.VELOCITY_DOWNLOADS),
            rootKind = TreeRootKind.VELOCITY_DOWNLOADS
        )
        val folderA = TreeNode(
            id = "root:downloads/a",
            parentId = "root:downloads",
            name = "Alpha",
            depth = 1,
            isDirectory = true,
            isExpandable = true,
            location = FileNodeLocation.LocalFile("/tmp/a"),
            rootKind = TreeRootKind.VELOCITY_DOWNLOADS
        )
        val fileB = TreeNode(
            id = "root:downloads/b",
            parentId = "root:downloads",
            name = "zebra.txt",
            depth = 1,
            isDirectory = false,
            isExpandable = false,
            sizeBytes = 500L,
            location = FileNodeLocation.LocalFile("/tmp/zebra.txt"),
            rootKind = TreeRootKind.VELOCITY_DOWNLOADS
        )
        val childC = TreeNode(
            id = "root:downloads/a/c",
            parentId = "root:downloads/a",
            name = "inner.jpg",
            depth = 2,
            isDirectory = false,
            isExpandable = false,
            sizeBytes = 100L,
            location = FileNodeLocation.LocalFile("/tmp/a/inner.jpg"),
            rootKind = TreeRootKind.VELOCITY_DOWNLOADS
        )

        val sorted = TreeHierarchyUtils.sortNodes(listOf(fileB, folderA), FileSortMode.NAME, ascending = true)
        assertEquals(listOf("Alpha", "zebra.txt"), sorted.map { it.name })

        val flat = TreeHierarchyUtils.flattenTree(
            roots = listOf(root),
            childrenByParentId = mapOf(
                root.id to listOf(folderA, fileB),
                folderA.id to listOf(childC)
            ),
            expandedIds = setOf(root.id, folderA.id),
            loadingIds = emptySet(),
            activeFocusId = folderA.id
        )

        assertEquals(4, flat.size)
        assertEquals(listOf("Downloads", "Alpha", "inner.jpg", "zebra.txt"), flat.map { it.name })
        // Root expanded counts: 1 dir, 1 file
        assertEquals(1, flat[0].childFolderCount)
        assertEquals(1, flat[0].childFileCount)
        // Alpha is NOT last sibling under root, so inner.jpg has ancestor rail [true]
        assertFalse(flat[1].isLastSibling)
        assertEquals(listOf(true), flat[2].ancestorHasNextSibling)
        assertTrue(flat[2].isLastSibling)
        assertTrue(flat[2].isInActiveBranch)
    }

    @Test
    fun lyricsParser_parsesSyncedLrcAndFindsActiveLine() {
        val raw = """
            [ti:Sample Song]
            [ar:Velocity]
            [00:05.00]First line
            [00:12.50]Second line
            [00:25.000]Third line
        """.trimIndent()
        val parsed = com.velocitydm.feature.filemanager.viewer.LyricsParser.parse(raw)!!
        assertTrue(parsed.isSynced)
        assertEquals(3, parsed.lines.size)
        assertEquals(-1, com.velocitydm.feature.filemanager.viewer.LyricsParser.activeLineIndex(parsed, 1000))
        assertEquals(0, com.velocitydm.feature.filemanager.viewer.LyricsParser.activeLineIndex(parsed, 6000))
        assertEquals(1, com.velocitydm.feature.filemanager.viewer.LyricsParser.activeLineIndex(parsed, 12500))
        assertEquals(2, com.velocitydm.feature.filemanager.viewer.LyricsParser.activeLineIndex(parsed, 30000))
    }

    @Test
    fun treeNode_selectabilityAndMultiLevelTreeFlatten() {
        val permGate = TreeNode(
            id = "perm",
            parentId = null,
            name = "Permission",
            depth = 0,
            isDirectory = false,
            isExpandable = false,
            location = FileNodeLocation.PermissionGate(TreeRootKind.INTERNAL_STORAGE),
            rootKind = TreeRootKind.INTERNAL_STORAGE
        )
        val vRoot = TreeNode(
            id = "vroot",
            parentId = null,
            name = "Root",
            depth = 0,
            isDirectory = true,
            isExpandable = true,
            location = FileNodeLocation.VirtualRoot("vroot", TreeRootKind.VELOCITY_DOWNLOADS),
            rootKind = TreeRootKind.VELOCITY_DOWNLOADS
        )
        val safNode = TreeNode(
            id = "saf",
            parentId = "vroot",
            name = "doc.pdf",
            depth = 1,
            isDirectory = false,
            isExpandable = false,
            location = FileNodeLocation.SafNode("content://tree", "content://doc", "doc.pdf"),
            rootKind = TreeRootKind.VELOCITY_DOWNLOADS
        )
        assertFalse(permGate.isSelectable)
        assertFalse(vRoot.isSelectable)
        assertTrue(safNode.isSelectable)

        val flat = TreeHierarchyUtils.flattenTree(
            roots = listOf(vRoot, permGate),
            childrenByParentId = mapOf("vroot" to listOf(safNode)),
            expandedIds = emptySet(),
            loadingIds = setOf("vroot"),
            activeFocusId = null
        )
        assertEquals(2, flat.size)
        assertTrue(flat[0].isLoading)
        assertFalse(flat[0].isExpanded)
        assertEquals(0, flat[0].childFolderCount)
        assertEquals(1, flat[0].childFileCount)
    }

    @Test
    fun archiveBrowser_extractsAllFromZipAndSkipsSelfDuringCreateZip() = runBlocking {
        val src = tempFolder.newFolder("zip_src")
        File(src, "a.txt").writeText("alpha")
        val sub = File(src, "sub").apply { mkdirs() }
        File(sub, "b.txt").writeText("beta")

        // Create zip INSIDE src folder: passing src itself is rejected to prevent self-recursion,
        // while passing sibling files inside src succeeds
        val zipInside = File(src, "out.zip")
        val selfRes = ArchiveBrowserHelper.createZip(listOf(src), zipInside)
        assertTrue(selfRes.isFailure)

        ArchiveBrowserHelper.createZip(listOf(File(src, "a.txt"), sub), zipInside).getOrThrow()
        assertTrue(zipInside.exists() && zipInside.length() > 0L)

        val outDir = tempFolder.newFolder("zip_extract_all")
        val count = ArchiveBrowserHelper.extractAllToDir(zipInside, "out.zip", outDir, null).getOrThrow()
        assertTrue(count >= 2)
        assertEquals("alpha", File(outDir, "a.txt").readText())
        assertEquals("beta", File(outDir, "sub/b.txt").readText())
    }

    @Test
    fun archiveBrowser_listsAndExtractsSevenZArchive() = runBlocking {
        assertTrue(FileTypeClassifier.isExpandableArchive("bundle.7z"))
        assertTrue(FileTypeClassifier.isExpandableArchive("bundle.rar"))

        val docsSrcDir = tempFolder.newFolder("docs_src")
        val sevenZFile = File(tempFolder.root, "sample.7z")
        org.apache.commons.compress.archivers.sevenz.SevenZOutputFile(sevenZFile).use { out ->
            val dirEntry = out.createArchiveEntry(docsSrcDir, "docs/")
            out.putArchiveEntry(dirEntry)
            out.closeArchiveEntry()

            val payload = "hello 7z world".toByteArray(Charsets.UTF_8)
            val tmpSrc = File(tempFolder.root, "readme.txt").apply { writeBytes(payload) }
            val fileEntry = out.createArchiveEntry(tmpSrc, "docs/readme.txt")
            out.putArchiveEntry(fileEntry)
            out.write(payload)
            out.closeArchiveEntry()
        }

        val rootEntries = ArchiveBrowserHelper.listChildren(sevenZFile, "sample.7z", "", null).getOrThrow()
        assertEquals(1, rootEntries.size)
        assertEquals("docs", rootEntries.first().name)
        assertTrue(rootEntries.first().isDirectory)

        val docsEntries = ArchiveBrowserHelper.listChildren(sevenZFile, "sample.7z", "docs", null).getOrThrow()
        assertEquals(1, docsEntries.size)
        assertEquals("readme.txt", docsEntries.first().name)

        val outDir = tempFolder.newFolder("sevenz_out")
        val extractedCount = ArchiveBrowserHelper.extractAllToDir(sevenZFile, "sample.7z", outDir, null).getOrThrow()
        assertEquals(1, extractedCount)
        assertEquals("hello 7z world", File(outDir, "docs/readme.txt").readText())
    }

    private fun buildTarHeader(path: String, size: Long): ByteArray {
        val header = ByteArray(512)
        val nameBytes = path.toByteArray(Charsets.UTF_8)
        System.arraycopy(nameBytes, 0, header, 0, minOf(nameBytes.size, 100))
        "0000644\u0000".toByteArray().copyInto(header, 100)
        "0000000\u0000".toByteArray().copyInto(header, 108)
        "0000000\u0000".toByteArray().copyInto(header, 116)
        String.format("%011o\u0000", size).toByteArray().copyInto(header, 124)
        "00000000000\u0000".toByteArray().copyInto(header, 136)
        "        ".toByteArray().copyInto(header, 148)
        header[156] = '0'.code.toByte()
        "ustar\u000000".toByteArray().copyInto(header, 257)
        val checksum = header.sumOf { it.toInt() and 0xFF }
        String.format("%06o\u0000 ", checksum).toByteArray().copyInto(header, 148)
        return header
    }

    @Test
    fun musicTrackIdentity_matchesAcrossLocalPathAndMediaStoreUri() {
        val fileManagerItem = ViewerPayloadItem(
            displayName = "song.m4a",
            mimeType = "audio/mp4",
            localPath = "/storage/emulated/0/Download/Velocity/Music/song.m4a",
            contentUri = "file:///storage/emulated/0/Download/Velocity/Music/song.m4a",
            isTempFile = false,
            isReadOnly = false
        )
        val simpleListMediaStoreItem = ViewerPayloadItem(
            displayName = "song.m4a",
            mimeType = "audio/mp4",
            localPath = null,
            contentUri = "content://media/external/downloads/5675",
            isTempFile = false,
            isReadOnly = true
        )
        val otherTrack = ViewerPayloadItem(
            displayName = "other.m4a",
            mimeType = "audio/mp4",
            localPath = "/storage/emulated/0/Download/Velocity/Music/other.m4a",
            contentUri = "file:///storage/emulated/0/Download/Velocity/Music/other.m4a",
            isTempFile = false,
            isReadOnly = false
        )

        assertTrue(isSameMediaItem(fileManagerItem, simpleListMediaStoreItem))
        assertTrue(isSameMediaItem(simpleListMediaStoreItem, fileManagerItem))
        assertFalse(isSameMediaItem(fileManagerItem, otherTrack))

        val merged = mergeRicherMediaItem(fileManagerItem, simpleListMediaStoreItem)
        assertEquals(fileManagerItem.localPath, merged.localPath)
        assertEquals(simpleListMediaStoreItem.contentUri, merged.contentUri)
        assertFalse(merged.isReadOnly)
    }
}

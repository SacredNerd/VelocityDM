package com.velocitydm.feature.filemanager.data

import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.velocitydm.core.storage.db.DownloadDao
import com.velocitydm.core.storage.export.SafDocumentUtils
import com.velocitydm.core.storage.export.StorageExporter
import com.velocitydm.core.storage.export.TrashEntry
import com.velocitydm.core.storage.export.TrashRepository
import com.velocitydm.core.storage.prefs.SettingsRepository
import com.velocitydm.feature.filemanager.model.ChecksumReport
import com.velocitydm.feature.filemanager.model.DiskMapSegment
import com.velocitydm.feature.filemanager.model.FileNodeLocation
import com.velocitydm.feature.filemanager.model.TreeNode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

internal object LocalFileOps {

    fun sanitizeSegment(raw: String): String = raw
        .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_")
        .trim()

    fun requireValidSegment(raw: String, emptyMessage: String = "Name cannot be empty"): String {
        val safe = sanitizeSegment(raw)
        require(safe.isNotBlank() && safe != "." && safe != "..") { emptyMessage }
        return safe
    }

    fun uniqueLocalFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base ($i)$ext")
            i++
        }
        return candidate
    }

    fun createFolder(parentDir: File, folderName: String): File {
        val safe = requireValidSegment(folderName, "Folder name cannot be empty")
        val dir = File(parentDir, safe)
        require(!dir.exists()) { "Folder already exists" }
        check(dir.mkdirs()) { "Unable to create folder (check storage permissions)" }
        return dir
    }

    fun createTextFile(parentDir: File, fileName: String, initialContent: String = ""): File {
        val safe = requireValidSegment(fileName, "File name cannot be empty")
        if (!parentDir.exists()) parentDir.mkdirs()
        val file = File(parentDir, safe)
        require(!file.exists()) { "File already exists" }
        file.writeBytes(initialContent.toByteArray(Charsets.UTF_8))
        return file
    }

    fun renameLocal(src: File, newName: String): File {
        require(src.exists()) { "Item not found: ${src.name}" }
        val safe = requireValidSegment(newName, "Name cannot be empty")
        val parent = src.parentFile ?: error("Invalid source path")
        val dst = File(parent, safe)
        if (safe == src.name) return src
        if (dst.exists()) {
            val sameFile = runCatching { Files.isSameFile(src.toPath(), dst.toPath()) }.getOrDefault(false)
            require(sameFile) { "An item named \"$safe\" already exists" }
        }
        check(src.renameTo(dst)) { "Rename failed" }
        return dst
    }

    fun deleteLocal(target: File): Boolean {
        if (!target.exists()) return false
        return if (target.isDirectory) target.deleteRecursively() else target.delete()
    }

    fun transferLocalToDir(sourceFile: File, destDir: File, isMove: Boolean): File {
        require(sourceFile.exists()) { "Source not found: ${sourceFile.name}" }
        require(destDir.exists() && destDir.isDirectory) { "Destination folder not found" }
        val srcCanon = sourceFile.canonicalPath
        val dstCanon = destDir.canonicalPath
        if (sourceFile.isDirectory) {
            val prefix = if (srcCanon.endsWith(File.separator)) srcCanon else srcCanon + File.separator
            require(dstCanon != srcCanon && !dstCanon.startsWith(prefix)) {
                "Cannot ${if (isMove) "move" else "copy"} folder \"${sourceFile.name}\" into itself or a subfolder"
            }
        }
        if (isMove) {
            val srcParentCanon = sourceFile.parentFile?.canonicalPath
            require(srcParentCanon != dstCanon) {
                "\"${sourceFile.name}\" is already in the destination folder"
            }
        }

        val target = uniqueLocalFile(destDir, sourceFile.name)
        if (isMove && sourceFile.renameTo(target)) return target
        try {
            copyLocalRecursive(sourceFile, target)
        } catch (t: Throwable) {
            runCatching { if (target.isDirectory) target.deleteRecursively() else target.delete() }
            throw t
        }
        if (isMove) {
            if (sourceFile.isDirectory) sourceFile.deleteRecursively() else sourceFile.delete()
        }
        return target
    }

    fun copyLocalRecursive(src: File, dst: File, visited: MutableSet<String> = HashSet()) {
        if (src.isDirectory) {
            val canon = runCatching { src.canonicalPath }.getOrNull() ?: return
            if (!visited.add(canon)) return
            if (!dst.exists() && !dst.mkdirs()) {
                error("Unable to create directory ${dst.name}")
            }
            src.listFiles()?.forEach { child ->
                copyLocalRecursive(child, File(dst, child.name), visited)
            }
        } else {
            dst.parentFile?.mkdirs()
            FileInputStream(src).use { input ->
                FileOutputStream(dst).use { out -> input.copyTo(out, 64 * 1024) }
            }
        }
    }

    fun folderSizeBytes(dir: File): Long {
        var total = 0L
        val visited = HashSet<String>()
        val stack = ArrayDeque<File>()
        stack.add(dir)
        while (stack.isNotEmpty()) {
            val cur = stack.removeFirst()
            val canon = runCatching { cur.canonicalPath }.getOrNull() ?: continue
            if (!visited.add(canon)) continue
            val files = cur.listFiles() ?: continue
            for (f in files) {
                if (f.isDirectory) stack.add(f) else total += f.length().coerceAtLeast(0L)
            }
        }
        return total
    }

    fun analyzeLocalDiskMap(dir: File): List<DiskMapSegment> {
        require(dir.exists() && dir.isDirectory) { "Not a directory" }
        val children = dir.listFiles().orEmpty()
        val raw = children.map { child ->
            val size = if (child.isDirectory) folderSizeBytes(child) else child.length()
            Triple(child, size.coerceAtLeast(0L), child.isDirectory)
        }.sortedByDescending { it.second }
        val total = raw.sumOf { it.second }.coerceAtLeast(1L)
        return raw.map { (f, size, isDir) ->
            DiskMapSegment(
                name = f.name,
                path = f.absolutePath,
                sizeBytes = size,
                isDirectory = isDir,
                category = FileTypeClassifier.classify(f.name, isDir),
                fraction = (size.toFloat() / total.toFloat()).coerceIn(0f, 1f)
            )
        }
    }
}

data class PreparedViewerTarget(
    val displayName: String,
    val mimeType: String,
    val localFile: File?,
    val contentUri: Uri?,
    val isTempFile: Boolean,
    val isReadOnly: Boolean
)

@Singleton
class FileOperationsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val storageExporter: StorageExporter,
    private val downloadDao: DownloadDao,
    private val trashRepository: TrashRepository,
    private val settingsRepository: SettingsRepository
) {
    private val archivePreviewDir: File
        get() = File(context.cacheDir, "archive_preview").apply {
            if (!exists()) mkdirs()
        }

    fun clearArchivePreviews() {
        runCatching { archivePreviewDir.listFiles()?.forEach { it.deleteRecursively() } }
    }

    suspend fun prepareForViewer(
        node: TreeNode,
        archivePassword: String? = null
    ): Result<PreparedViewerTarget> = withContext(Dispatchers.IO) {
        runCatching {
            val mime = if (node.mimeType.isNotBlank() && node.mimeType != "application/octet-stream") {
                node.mimeType
            } else {
                FileTypeClassifier.guessMimeType(node.name)
            }
            when (val loc = node.location) {
                is FileNodeLocation.LocalFile -> {
                    val file = loc.asFile()
                    require(file.exists() && file.isFile) { "File not found: ${node.name}" }
                    PreparedViewerTarget(
                        displayName = node.name,
                        mimeType = mime,
                        localFile = file,
                        contentUri = Uri.fromFile(file),
                        isTempFile = false,
                        isReadOnly = !file.canWrite()
                    )
                }
                is FileNodeLocation.MediaStoreItem -> {
                    val uri = Uri.parse(loc.contentUri)
                    PreparedViewerTarget(
                        displayName = node.name,
                        mimeType = mime,
                        localFile = null,
                        contentUri = uri,
                        isTempFile = false,
                        isReadOnly = true
                    )
                }
                is FileNodeLocation.SafNode -> {
                    val uri = Uri.parse(loc.documentUri)
                    val doc = DocumentFile.fromSingleUri(context, uri)
                    PreparedViewerTarget(
                        displayName = node.name,
                        mimeType = mime,
                        localFile = null,
                        contentUri = uri,
                        isTempFile = false,
                        isReadOnly = doc?.canWrite() != true
                    )
                }
                is FileNodeLocation.ArchiveEntry -> {
                    val archiveLocal = resolveArchiveFile(loc.archiveLocation, loc.archiveName)
                    val safeName = sanitizeSegment(node.name).ifBlank { "entry" }
                    val tempOut = File(archivePreviewDir, "${UUID.randomUUID()}_$safeName")
                    ArchiveBrowserHelper.extractEntryToFile(
                        archiveFile = archiveLocal,
                        archiveName = loc.archiveName,
                        entryPath = loc.entryPath,
                        destFile = tempOut,
                        password = archivePassword ?: loc.password
                    ).getOrThrow()
                    PreparedViewerTarget(
                        displayName = node.name,
                        mimeType = mime,
                        localFile = tempOut,
                        contentUri = Uri.fromFile(tempOut),
                        isTempFile = true,
                        isReadOnly = true
                    )
                }
                else -> error("Cannot open this entry as a file")
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun resolveArchiveFile(location: FileNodeLocation, archiveName: String): File =
        withContext(Dispatchers.IO) {
            val safeArcName = sanitizeSegment(archiveName).ifBlank { "archive.zip" }
            when (location) {
                is FileNodeLocation.LocalFile -> location.asFile()
                is FileNodeLocation.MediaStoreItem -> {
                    val temp = File(archivePreviewDir, "arc_${location.contentUri.hashCode()}_$safeArcName")
                    if (!temp.exists() || temp.length() == 0L) {
                        val staging = File(archivePreviewDir, "tmp_${UUID.randomUUID()}_$safeArcName")
                        try {
                            ArchiveBrowserHelper.copyContentUriToTemp(
                                context,
                                Uri.parse(location.contentUri),
                                staging
                            )
                            if (temp.exists()) temp.delete()
                            if (!staging.renameTo(temp)) {
                                staging.copyTo(temp, overwrite = true)
                                staging.delete()
                            }
                        } catch (t: Throwable) {
                            runCatching { staging.delete() }
                            throw t
                        }
                    }
                    temp
                }
                is FileNodeLocation.SafNode -> {
                    val temp = File(archivePreviewDir, "arc_${location.documentUri.hashCode()}_$safeArcName")
                    if (!temp.exists() || temp.length() == 0L) {
                        val staging = File(archivePreviewDir, "tmp_${UUID.randomUUID()}_$safeArcName")
                        try {
                            ArchiveBrowserHelper.copyContentUriToTemp(
                                context,
                                Uri.parse(location.documentUri),
                                staging
                            )
                            if (temp.exists()) temp.delete()
                            if (!staging.renameTo(temp)) {
                                staging.copyTo(temp, overwrite = true)
                                staging.delete()
                            }
                        } catch (t: Throwable) {
                            runCatching { staging.delete() }
                            throw t
                        }
                    }
                    temp
                }
                is FileNodeLocation.ArchiveEntry -> {
                    val outer = resolveArchiveFile(location.archiveLocation, location.archiveName)
                    val temp = File(archivePreviewDir, "${UUID.randomUUID()}_$safeArcName")
                    ArchiveBrowserHelper.extractEntryToFile(
                        archiveFile = outer,
                        archiveName = location.archiveName,
                        entryPath = location.entryPath,
                        destFile = temp,
                        password = location.password
                    ).getOrThrow()
                }
                else -> error("Unsupported archive source")
            }
        }

    fun openWithExternal(node: TreeNode, mimeOverride: String? = null): Result<Unit> {
        return when (val loc = node.location) {
            is FileNodeLocation.LocalFile -> storageExporter.openWithExternalChooser(
                context = context,
                uriString = Uri.fromFile(loc.asFile()).toString(),
                fileName = node.name,
                mimeOverride = mimeOverride
            )
            is FileNodeLocation.MediaStoreItem -> storageExporter.openWithExternalChooser(
                context = context,
                uriString = loc.contentUri,
                fileName = node.name,
                mimeOverride = mimeOverride
            )
            is FileNodeLocation.SafNode -> storageExporter.openWithExternalChooser(
                context = context,
                uriString = loc.documentUri,
                fileName = node.name,
                mimeOverride = mimeOverride
            )
            else -> Result.failure(IllegalStateException("Extract before opening externally"))
        }
    }

    suspend fun openArchiveEntryExternally(
        node: TreeNode,
        archivePassword: String? = null
    ): Result<Unit> = runCatching {
        val prepared = prepareForViewer(node, archivePassword).getOrThrow()
        val file = prepared.localFile ?: error("Unable to materialize file")
        val contentUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, prepared.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Open with").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    suspend fun shareNodes(nodes: List<TreeNode>): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val uris = linkedSetOf<Uri>()
            val mimes = mutableSetOf<String>()
            val maxSharedFiles = 50

            fun addLocalFile(file: File) {
                if (uris.size >= maxSharedFiles || !file.exists() || !file.isFile) return
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                uris.add(uri)
                mimes.add(FileTypeClassifier.guessMimeType(file.name))
            }

            fun addSafEntry(treeUri: Uri, docUri: Uri) {
                if (uris.size >= maxSharedFiles) return
                val effective = SafDocumentUtils.effectiveDocumentUri(context, treeUri, docUri)
                val info = SafDocumentUtils.queryDocumentInfo(context, effective)
                if (info?.isDirectory == true) {
                    SafDocumentUtils.queryChildDocuments(context, treeUri, effective).forEach { child ->
                        addSafEntry(treeUri, child.documentUri)
                    }
                } else {
                    uris.add(effective)
                    val mime = info?.mimeType?.takeIf { it.isNotBlank() }
                        ?: FileTypeClassifier.guessMimeType(info?.displayName.orEmpty())
                    mimes.add(mime)
                }
            }

            for (node in nodes) {
                if (uris.size >= maxSharedFiles) break
                when (val loc = node.location) {
                    is FileNodeLocation.LocalFile -> {
                        val f = loc.asFile()
                        if (f.isDirectory) {
                            f.walkTopDown().filter { it.isFile }.forEach { child ->
                                if (uris.size < maxSharedFiles) addLocalFile(child)
                            }
                        } else {
                            addLocalFile(f)
                        }
                    }
                    is FileNodeLocation.MediaStoreItem -> {
                        uris.add(Uri.parse(loc.contentUri))
                        mimes.add(node.mimeType)
                    }
                    is FileNodeLocation.SafNode -> {
                        addSafEntry(Uri.parse(loc.treeUri), Uri.parse(loc.documentUri))
                    }
                    is FileNodeLocation.ArchiveEntry -> {
                        if (!loc.isDirectory) {
                            val prepared = prepareForViewer(node).getOrNull()
                            val f = prepared?.localFile
                            if (f != null) addLocalFile(f)
                        }
                    }
                    else -> Unit
                }
            }

            require(uris.isNotEmpty()) { "No files to share in selection" }

            val intent = if (uris.size == 1) {
                val singleMime = mimes.firstOrNull()?.takeIf { it.isNotBlank() } ?: "*/*"
                Intent(Intent.ACTION_SEND).apply {
                    type = singleMime
                    putExtra(Intent.EXTRA_STREAM, uris.first())
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } else {
                val sharedMime = if (mimes.size == 1) mimes.first() else "*/*"
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = sharedMime
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            val chooser = Intent.createChooser(intent, "Share").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(chooser)
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun createFolder(parentLocation: FileNodeLocation, folderName: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val safe = LocalFileOps.requireValidSegment(folderName, "Folder name cannot be empty")
                val preferredSaf = settingsRepository.settings.first().safTreeUri
                when (parentLocation) {
                    is FileNodeLocation.LocalFile -> {
                        val dir = parentLocation.asFile()
                        val safPair = SafDocumentUtils.resolveDocumentInTrees(context, dir.absolutePath, preferredSaf)
                        if (safPair != null && !dir.canWrite()) {
                            SafDocumentUtils.createDirectory(context, safPair.first, safPair.second, safe)
                                ?: error("Unable to create SAF folder")
                        } else if (!dir.canWrite() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
                            throw SafGrantRequiredException(
                                blockedPaths = listOf(dir.absolutePath),
                                suggestedInitialUri = SafDocumentUtils.suggestInitialUriForPaths(listOf(dir.absolutePath)),
                                message = "Grant folder access to create folders inside \"${dir.name}\""
                            )
                        } else {
                            LocalFileOps.createFolder(dir, safe)
                        }
                    }
                    is FileNodeLocation.SafNode -> {
                        SafDocumentUtils.createDirectory(
                            context = context,
                            treeUri = Uri.parse(parentLocation.treeUri),
                            parentDocUri = Uri.parse(parentLocation.documentUri),
                            displayName = safe
                        ) ?: error("Unable to create SAF folder")
                    }
                    else -> error("Cannot create folder in this location")
                }
                storageExporter.notifyStorageChanged()
                Unit
            }.onFailure { if (it is CancellationException) throw it }
        }

    suspend fun createTextFile(
        parentLocation: FileNodeLocation,
        fileName: String,
        initialContent: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val safe = LocalFileOps.requireValidSegment(fileName, "File name cannot be empty")
            val bytes = initialContent.toByteArray(Charsets.UTF_8)
            val preferredSaf = settingsRepository.settings.first().safTreeUri
            when (parentLocation) {
                is FileNodeLocation.LocalFile -> {
                    val dir = parentLocation.asFile()
                    val safPair = SafDocumentUtils.resolveDocumentInTrees(context, dir.absolutePath, preferredSaf)
                    if (safPair != null && !dir.canWrite()) {
                        val created = SafDocumentUtils.createFile(
                            context = context,
                            treeUri = safPair.first,
                            parentDocUri = safPair.second,
                            mimeType = FileTypeClassifier.guessMimeType(safe),
                            displayName = safe
                        ) ?: error("Unable to create file")
                        context.contentResolver.openOutputStream(created)?.use { it.write(bytes) }
                            ?: run {
                                runCatching { SafDocumentUtils.deleteDocument(context, safPair.first, created) }
                                error("Unable to write file")
                            }
                    } else if (!dir.canWrite() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
                        throw SafGrantRequiredException(
                            blockedPaths = listOf(dir.absolutePath),
                            suggestedInitialUri = SafDocumentUtils.suggestInitialUriForPaths(listOf(dir.absolutePath)),
                            message = "Grant folder access to create files inside \"${dir.name}\""
                        )
                    } else {
                        LocalFileOps.createTextFile(dir, safe, initialContent)
                    }
                }
                is FileNodeLocation.SafNode -> {
                    val treeUri = Uri.parse(parentLocation.treeUri)
                    val created = SafDocumentUtils.createFile(
                        context = context,
                        treeUri = treeUri,
                        parentDocUri = Uri.parse(parentLocation.documentUri),
                        mimeType = FileTypeClassifier.guessMimeType(safe),
                        displayName = safe
                    ) ?: error("Unable to create file")
                    context.contentResolver.openOutputStream(created)?.use { it.write(bytes) }
                        ?: run {
                            runCatching { SafDocumentUtils.deleteDocument(context, treeUri, created) }
                            error("Unable to write file")
                        }
                }
                else -> error("Cannot create file in this location")
            }
            storageExporter.notifyStorageChanged()
            Unit
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun renameNode(node: TreeNode, newName: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val safe = LocalFileOps.requireValidSegment(newName, "Name cannot be empty")
                val preferredSaf = settingsRepository.settings.first().safTreeUri
                when (val loc = node.location) {
                    is FileNodeLocation.LocalFile -> {
                        val oldFile = loc.asFile()
                        val safPair = if (!oldFile.canWrite()) {
                            SafDocumentUtils.resolveDocumentInTrees(context, oldFile.absolutePath, preferredSaf)
                        } else null
                        if (safPair != null) {
                            SafDocumentUtils.renameDocument(context, safPair.first, safPair.second, safe)
                                ?: error("SAF rename failed")
                            runCatching {
                                MediaScannerConnection.scanFile(
                                    context,
                                    arrayOf(oldFile.absolutePath, File(oldFile.parentFile, safe).absolutePath),
                                    null,
                                    null
                                )
                            }
                        } else if (!oldFile.canWrite() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
                            throw SafGrantRequiredException(
                                blockedPaths = listOf(oldFile.absolutePath),
                                suggestedInitialUri = SafDocumentUtils.suggestInitialUriForPaths(listOf(oldFile.absolutePath)),
                                message = "Grant folder access to rename \"${node.name}\""
                            )
                        } else {
                            val renamed = LocalFileOps.renameLocal(oldFile, safe)
                            runCatching {
                                downloadDao.updateFinalUri(
                                    Uri.fromFile(oldFile).toString(),
                                    Uri.fromFile(renamed).toString()
                                )
                            }
                        }
                    }
                    is FileNodeLocation.SafNode -> {
                        SafDocumentUtils.renameDocument(
                            context = context,
                            treeUri = Uri.parse(loc.treeUri),
                            docUri = Uri.parse(loc.documentUri),
                            newName = safe
                        ) ?: error("SAF rename failed")
                    }
                    is FileNodeLocation.MediaStoreItem -> {
                        val msUri = Uri.parse(loc.contentUri)
                        val backingFile = resolveMediaStoreBackingFile(msUri)
                            ?: externalPathFromRelative(loc.relativePath)?.let { File(it) }
                        val safPair = backingFile?.let {
                            SafDocumentUtils.resolveDocumentInTrees(context, it.absolutePath, preferredSaf)
                        }
                        if (safPair != null) {
                            SafDocumentUtils.renameDocument(context, safPair.first, safPair.second, safe)
                                ?: error("SAF rename failed")
                        } else if (backingFile != null && backingFile.exists() && backingFile.canWrite()) {
                            val renamed = LocalFileOps.renameLocal(backingFile, safe)
                            runCatching {
                                MediaScannerConnection.scanFile(
                                    context,
                                    arrayOf(backingFile.absolutePath, renamed.absolutePath),
                                    null,
                                    null
                                )
                            }
                            runCatching {
                                downloadDao.updateFinalUri(
                                    loc.contentUri,
                                    Uri.fromFile(renamed).toString()
                                )
                            }
                        } else {
                            val resolver = context.contentResolver
                            val values = ContentValues().apply {
                                put(MediaStore.MediaColumns.DISPLAY_NAME, safe)
                            }
                            val updated = runCatching { resolver.update(msUri, values, null, null) > 0 }.getOrDefault(false)
                            if (!updated) {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
                                    val blockedPath = backingFile?.absolutePath
                                        ?: getDefaultVelocityDownloadsDir().absolutePath
                                    throw SafGrantRequiredException(
                                        blockedPaths = listOf(blockedPath),
                                        suggestedInitialUri = SafDocumentUtils.suggestInitialUriForPaths(listOf(blockedPath)),
                                        message = "Grant folder access to rename \"${node.name}\""
                                    )
                                }
                                error("MediaStore rename failed")
                            }
                        }
                    }
                    else -> error("Cannot rename this item")
                }
                storageExporter.notifyStorageChanged()
                Unit
            }.onFailure { if (it is CancellationException) throw it }
        }

    suspend fun toggleHidden(node: TreeNode): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
                val currentlyHidden = node.name.startsWith('.')
                val newName = computeHiddenToggleName(node.name)
                renameNode(node, newName).getOrThrow()
                !currentlyHidden
            }.onFailure { if (it is CancellationException) throw it }
        }

    private fun resolveMediaStoreBackingFile(uri: Uri): File? {
        if (uri.scheme != "content" || uri.authority != MediaStore.AUTHORITY) return null
        val path = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.DATA),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val col = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                    if (col >= 0) cursor.getString(col) else null
                } else {
                    null
                }
            }
        }.getOrNull()
        return path?.takeIf { it.isNotBlank() }?.let { File(it) }
    }

    suspend fun deleteNodes(nodes: List<TreeNode>, permanent: Boolean = false): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val preferredSaf = settingsRepository.settings.first().safTreeUri
            var deleted = 0
            val pendingMediaUris = mutableListOf<Uri>()
            val pendingNodes = mutableListOf<TreeNode>()
            val stagedEntries = mutableListOf<TrashEntry>()
            val blockedSafPaths = mutableListOf<String>()
            var fallbackSender: IntentSender? = null

            for (node in nodes) {
                when (val loc = node.location) {
                    is FileNodeLocation.LocalFile -> {
                        val file = loc.asFile()
                        val safPair = SafDocumentUtils.resolveDocumentInTrees(context, file.absolutePath, preferredSaf)
                        if (safPair != null) {
                            deleteOrTrashSafDocument(
                                treeUri = safPair.first,
                                docUri = safPair.second,
                                displayName = node.name,
                                originalPath = file.absolutePath,
                                permanent = permanent
                            )
                            scanDeletedPath(file.absolutePath)
                            deleted++
                        } else {
                            val localOk = if (permanent) {
                                LocalFileOps.deleteLocal(file) && !file.exists()
                            } else {
                                file.canWrite() && trashRepository.moveLocalToTrash(file, notifyStorage = false).isSuccess && !file.exists()
                            }
                            if (localOk) {
                                deleted++
                            } else if (!file.isDirectory) {
                                val mediaUri = findMediaCollectionUri(file.absolutePath, node.name, null)
                                if (mediaUri != null) {
                                    if (!permanent) {
                                        val staged = trashRepository.stageTrashCopy(
                                            uriString = mediaUri.toString(),
                                            displayNameHint = node.name,
                                            originalPathHint = file.absolutePath
                                        ).getOrThrow()
                                        stagedEntries.add(staged)
                                    }
                                    pendingMediaUris.add(mediaUri)
                                    pendingNodes.add(node)
                                } else {
                                    blockedSafPaths.add(file.absolutePath)
                                }
                            } else {
                                blockedSafPaths.add(file.absolutePath)
                            }
                        }
                    }
                    is FileNodeLocation.SafNode -> {
                        val treeUri = Uri.parse(loc.treeUri)
                        val docUri = Uri.parse(loc.documentUri)
                        val localHint = resolveLocalPathForSaf(loc)
                        deleteOrTrashSafDocument(
                            treeUri = treeUri,
                            docUri = docUri,
                            displayName = node.name,
                            originalPath = localHint,
                            permanent = permanent
                        )
                        if (localHint != null) scanDeletedPath(localHint)
                        deleted++
                    }
                    is FileNodeLocation.MediaStoreItem -> {
                        val rawUri = Uri.parse(loc.contentUri)
                        val backingFile = resolveMediaStoreBackingFile(rawUri)
                            ?: externalPathFromRelative(loc.relativePath)?.let { File(it) }
                        val safPair = backingFile?.let {
                            SafDocumentUtils.resolveDocumentInTrees(context, it.absolutePath, preferredSaf)
                        }
                        if (safPair != null) {
                            deleteOrTrashSafDocument(
                                treeUri = safPair.first,
                                docUri = safPair.second,
                                displayName = node.name,
                                originalPath = backingFile.absolutePath,
                                permanent = permanent
                            )
                            runCatching { context.contentResolver.delete(rawUri, null, null) }
                            scanDeletedPath(backingFile.absolutePath)
                            deleted++
                        } else {
                            val directOk = if (permanent) {
                                storageExporter.deleteDownloadedFile(loc.contentUri)
                            } else {
                                trashRepository.moveUriToTrash(loc.contentUri, node.name, notifyStorage = false).isSuccess
                            }
                            if (directOk) {
                                deleted++
                            } else {
                                val mediaCollectionUri = findMediaCollectionUri(
                                    backingFile?.absolutePath,
                                    node.name,
                                    rawUri
                                )
                                if (mediaCollectionUri != null) {
                                    if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && fallbackSender == null) {
                                        runCatching {
                                            context.contentResolver.delete(mediaCollectionUri, null, null)
                                        }.onFailure { err ->
                                            if (err is RecoverableSecurityException) {
                                                fallbackSender = err.userAction.actionIntent.intentSender
                                            }
                                        }
                                    }
                                    if (!permanent) {
                                        val staged = trashRepository.stageTrashCopy(
                                            uriString = mediaCollectionUri.toString(),
                                            displayNameHint = node.name,
                                            originalPathHint = backingFile?.absolutePath
                                        ).getOrThrow()
                                        stagedEntries.add(staged)
                                    }
                                    pendingMediaUris.add(mediaCollectionUri)
                                    pendingNodes.add(node)
                                } else {
                                    blockedSafPaths.add(
                                        backingFile?.absolutePath ?: getDefaultVelocityDownloadsDir().absolutePath
                                    )
                                }
                            }
                        }
                    }
                    else -> Unit
                }
            }
            if (deleted > 0) {
                storageExporter.notifyStorageChanged()
            }
            if (blockedSafPaths.isNotEmpty()) {
                trashRepository.discardStagedTrashEntries(stagedEntries)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
                    throw SafGrantRequiredException(
                        blockedPaths = blockedSafPaths,
                        suggestedInitialUri = SafDocumentUtils.suggestInitialUriForPaths(blockedSafPaths),
                        deletedSoFar = deleted,
                        message = "Grant folder access to delete existing files/folders in Scoped Storage"
                    )
                } else {
                    error("Permission denied deleting ${File(blockedSafPaths.first()).name}")
                }
            }
            if (pendingMediaUris.isNotEmpty()) {
                val sender = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    runCatching {
                        MediaStore.createDeleteRequest(context.contentResolver, pendingMediaUris).intentSender
                    }.getOrNull()
                } else {
                    fallbackSender
                }
                if (sender != null) {
                    throw MediaStoreApprovalException(
                        intentSender = sender,
                        pendingCount = pendingMediaUris.size,
                        permanent = permanent,
                        deletedSoFar = deleted,
                        stagedTrashEntries = stagedEntries
                    )
                } else {
                    trashRepository.discardStagedTrashEntries(stagedEntries)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
                        val hintPaths = pendingNodes.mapNotNull { n ->
                            (n.location as? FileNodeLocation.LocalFile)?.path
                                ?: (n.location as? FileNodeLocation.MediaStoreItem)?.relativePath?.let {
                                    externalPathFromRelative(it)
                                }
                        }.ifEmpty { listOf(getDefaultVelocityDownloadsDir().absolutePath) }
                        throw SafGrantRequiredException(
                            blockedPaths = hintPaths,
                            suggestedInitialUri = SafDocumentUtils.suggestInitialUriForPaths(hintPaths),
                            deletedSoFar = deleted,
                            message = "Grant folder access to delete existing files/folders"
                        )
                    } else if (deleted == 0) {
                        error("Android Scoped Storage blocks modifying existing files outside SAF")
                    }
                }
            }
            deleted
        }.onFailure { if (it is CancellationException) throw it }
    }

    private suspend fun deleteOrTrashSafDocument(
        treeUri: Uri,
        docUri: Uri,
        displayName: String,
        originalPath: String?,
        permanent: Boolean
    ) {
        if (permanent) {
            check(SafDocumentUtils.deleteDocument(context, treeUri, docUri)) {
                "Unable to delete \"$displayName\""
            }
        } else {
            trashRepository.moveSafToTrash(
                treeUri = treeUri,
                docUri = docUri,
                displayNameHint = displayName,
                originalPathHint = originalPath,
                notifyStorage = false
            ).getOrThrow()
        }
    }

    private fun scanDeletedPath(path: String) {
        runCatching {
            MediaScannerConnection.scanFile(context, arrayOf(path), null, null)
        }
    }

    private fun resolveLocalPathForSaf(loc: FileNodeLocation.SafNode): String? {
        val docUri = runCatching { Uri.parse(loc.documentUri) }.getOrNull() ?: return null
        val docId = runCatching {
            if (DocumentsContract.isDocumentUri(context, docUri)) {
                DocumentsContract.getDocumentId(docUri)
            } else {
                DocumentsContract.getTreeDocumentId(Uri.parse(loc.treeUri))
            }
        }.getOrNull() ?: return null
        if (!docId.startsWith("primary:", ignoreCase = true)) return null
        val rel = docId.substringAfter(':').trim('/')
        @Suppress("DEPRECATION")
        val extRoot = Environment.getExternalStorageDirectory()
        return if (rel.isEmpty()) extRoot.absolutePath else File(extRoot, rel).absolutePath
    }

    private fun externalPathFromRelative(relativePath: String?): String? {
        val clean = relativePath?.trim()?.trim('/') ?: return null
        if (clean.isEmpty()) return null
        @Suppress("DEPRECATION")
        return File(Environment.getExternalStorageDirectory(), clean).absolutePath
    }

    suspend fun finalizeStagedTrash(entries: List<TrashEntry>, approved: Boolean) {
        if (approved) {
            trashRepository.commitStagedTrashEntries(entries)
        } else {
            trashRepository.discardStagedTrashEntries(entries)
        }
    }

    private fun findMediaCollectionUri(
        filePath: String?,
        displayName: String,
        fallbackUri: Uri?
    ): Uri? {
        if (fallbackUri != null && fallbackUri.scheme == "content" && fallbackUri.authority == MediaStore.AUTHORITY) {
            val s = fallbackUri.toString()
            if (s.contains("/video/") || s.contains("/audio/") || s.contains("/images/")) {
                return fallbackUri
            }
        }
        val mediaCollections = listOf(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        )
        for (collection in mediaCollections) {
            val found = runCatching {
                val selection = if (!filePath.isNullOrBlank()) {
                    "${MediaStore.MediaColumns.DATA} = ?"
                } else {
                    "${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
                }
                val args = arrayOf(filePath?.takeIf { it.isNotBlank() } ?: displayName)
                context.contentResolver.query(
                    collection,
                    arrayOf(MediaStore.MediaColumns._ID),
                    selection,
                    args,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                        ContentUris.withAppendedId(collection, id)
                    } else null
                }
            }.getOrNull()
            if (found != null) return found
        }
        return null
    }

    suspend fun copyOrMove(
        sources: List<TreeNode>,
        destinationDir: FileNodeLocation,
        isMove: Boolean
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            var transferred = 0
            when (destinationDir) {
                is FileNodeLocation.LocalFile -> {
                    val destFolder = destinationDir.asFile()
                    require(destFolder.exists() && destFolder.isDirectory) { "Destination folder not found" }
                    for (src in sources) {
                        transferToLocalDir(src, destFolder, isMove)
                        if (transferred > 0) {
                storageExporter.notifyStorageChanged()
            }
            transferred++
                    }
                }
                is FileNodeLocation.SafNode -> {
                    val destDoc = DocumentFile.fromTreeUri(context, Uri.parse(destinationDir.documentUri))
                        ?: DocumentFile.fromSingleUri(context, Uri.parse(destinationDir.documentUri))
                        ?: error("Cannot access destination SAF folder")
                    for (src in sources) {
                        transferToSafDir(src, destinationDir, destDoc, isMove)
                        if (transferred > 0) {
                storageExporter.notifyStorageChanged()
            }
            transferred++
                    }
                }
                else -> error("Destination does not support paste")
            }
            if (transferred > 0) {
                storageExporter.notifyStorageChanged()
            }
            transferred
        }.onFailure { if (it is CancellationException) throw it }
    }

    private suspend fun transferToLocalDir(src: TreeNode, destDir: File, isMove: Boolean) {
        when (val loc = src.location) {
            is FileNodeLocation.LocalFile -> {
                val oldFile = loc.asFile()
                val target = LocalFileOps.transferLocalToDir(oldFile, destDir, isMove)
                if (isMove) {
                    downloadDao.updateFinalUri(
                        Uri.fromFile(oldFile).toString(),
                        Uri.fromFile(target).toString()
                    )
                }
            }
            is FileNodeLocation.MediaStoreItem -> {
                val target = uniqueLocalFile(destDir, sanitizeSegment(src.name).ifBlank { "file" })
                try {
                    context.contentResolver.openInputStream(Uri.parse(loc.contentUri))?.use { input ->
                        FileOutputStream(target).use { out -> input.copyTo(out, 64 * 1024) }
                    } ?: error("Unable to read ${src.name}")
                } catch (t: Throwable) {
                    runCatching { target.delete() }
                    throw t
                }
                if (isMove) {
                    downloadDao.updateFinalUri(loc.contentUri, Uri.fromFile(target).toString())
                    deleteNodes(listOf(src))
                }
            }
            is FileNodeLocation.SafNode -> {
                val target = uniqueLocalFile(destDir, sanitizeSegment(src.name).ifBlank { "item" })
                val treeUri = Uri.parse(loc.treeUri)
                val docUri = SafDocumentUtils.effectiveDocumentUri(context, treeUri, Uri.parse(loc.documentUri))
                val info = SafDocumentUtils.queryDocumentInfo(context, docUri)
                try {
                    if (info?.isDirectory == true) {
                        SafDocumentUtils.copyDocumentTreeToLocal(context, treeUri, docUri, target)
                    } else {
                        context.contentResolver.openInputStream(docUri)?.use { input ->
                            FileOutputStream(target).use { out -> input.copyTo(out, 64 * 1024) }
                        } ?: error("Unable to read SAF file ${src.name}")
                    }
                } catch (t: Throwable) {
                    runCatching { if (target.isDirectory) target.deleteRecursively() else target.delete() }
                    throw t
                }
                if (isMove) {
                    downloadDao.updateFinalUri(loc.documentUri, Uri.fromFile(target).toString())
                    deleteNodes(listOf(src)).getOrThrow()
                }
            }
            is FileNodeLocation.ArchiveEntry -> {
                if (loc.isDirectory) error("Cannot copy archive folder directly; extract archive instead")
                val archive = resolveArchiveFile(loc.archiveLocation, loc.archiveName)
                val target = uniqueLocalFile(destDir, sanitizeSegment(src.name).ifBlank { "entry" })
                ArchiveBrowserHelper.extractEntryToFile(
                    archiveFile = archive,
                    archiveName = loc.archiveName,
                    entryPath = loc.entryPath,
                    destFile = target,
                    password = loc.password
                ).getOrThrow()
            }
            else -> error("Unsupported copy source")
        }
    }

    private suspend fun transferToSafDir(
        src: TreeNode,
        destLocation: FileNodeLocation.SafNode,
        destDir: DocumentFile,
        isMove: Boolean
    ) {
        val destTreeUri = Uri.parse(destLocation.treeUri)
        val destParentUri = SafDocumentUtils.effectiveDocumentUri(
            context,
            destTreeUri,
            Uri.parse(destLocation.documentUri)
        )
        val mimeGuesser = { name: String -> FileTypeClassifier.guessMimeType(name) }
        when (val loc = src.location) {
            is FileNodeLocation.LocalFile -> {
                SafDocumentUtils.copyLocalToSaf(context, loc.asFile(), destTreeUri, destParentUri, mimeGuesser)
                if (isMove) deleteNodes(listOf(src)).getOrThrow()
            }
            is FileNodeLocation.MediaStoreItem -> {
                val createdUri = SafDocumentUtils.createFile(
                    context = context,
                    treeUri = destTreeUri,
                    parentDocUri = destParentUri,
                    mimeType = src.mimeType,
                    displayName = src.name
                ) ?: error("Cannot create SAF file ${src.name}")
                try {
                    context.contentResolver.openInputStream(Uri.parse(loc.contentUri))?.use { input ->
                        context.contentResolver.openOutputStream(createdUri)?.use { out ->
                            input.copyTo(out, 64 * 1024)
                        } ?: error("Cannot write SAF file")
                    } ?: error("Cannot read source")
                } catch (t: Throwable) {
                    runCatching { SafDocumentUtils.deleteDocument(context, destTreeUri, createdUri) }
                    throw t
                }
                if (isMove) deleteNodes(listOf(src)).getOrThrow()
            }
            is FileNodeLocation.SafNode -> {
                if (src.isDirectory) {
                    val srcRel = loc.relativePath.trim('/')
                    val dstRel = destLocation.relativePath.trim('/')
                    val sameOrDescendant = loc.documentUri == destLocation.documentUri ||
                        (loc.treeUri == destLocation.treeUri && srcRel.isNotEmpty() &&
                            (dstRel == srcRel || dstRel.startsWith("$srcRel/")))
                    require(!sameOrDescendant) {
                        "Cannot ${if (isMove) "move" else "copy"} folder \"${src.name}\" into itself or a subfolder"
                    }
                }
                SafDocumentUtils.copySafToSaf(
                    context = context,
                    srcTreeUri = Uri.parse(loc.treeUri),
                    srcDocUri = Uri.parse(loc.documentUri),
                    destTreeUri = destTreeUri,
                    destParentDocUri = destParentUri,
                    mimeGuesser = mimeGuesser
                )
                if (isMove) deleteNodes(listOf(src)).getOrThrow()
            }
            is FileNodeLocation.ArchiveEntry -> {
                val prepared = prepareForViewer(src).getOrThrow()
                val local = prepared.localFile ?: error("Cannot read archive entry")
                try {
                    SafDocumentUtils.copyLocalToSaf(
                        context = context,
                        src = local,
                        destTreeUri = destTreeUri,
                        destParentDocUri = destParentUri,
                        mimeGuesser = mimeGuesser,
                        overrideName = src.name
                    )
                } finally {
                    if (prepared.isTempFile) local.delete()
                }
            }
            else -> error("Unsupported copy source")
        }
    }

    suspend fun extractArchive(
        archiveNode: TreeNode,
        password: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val archiveFile = resolveArchiveFile(archiveNode.location, archiveNode.name)
            val folderName = archiveNode.name.substringBeforeLast('.')
                .ifBlank { "extracted_${System.currentTimeMillis()}" }
            val parent = (archiveNode.location as? FileNodeLocation.LocalFile)?.asFile()?.parentFile
            if (parent != null && parent.canWrite()) {
                val destDir = uniqueLocalFile(parent, folderName)
                val count = ArchiveBrowserHelper.extractAllToDir(
                    archiveFile,
                    archiveNode.name,
                    destDir,
                    password
                ).getOrThrow()
                "Extracted $count files to ${destDir.name}"
            } else {
                val tempOut = File(archivePreviewDir, "ext_${UUID.randomUUID()}").apply { mkdirs() }
                try {
                    val count = ArchiveBrowserHelper.extractAllToDir(
                        archiveFile,
                        archiveNode.name,
                        tempOut,
                        password
                    ).getOrThrow()
                    val files = tempOut.walkTopDown().filter { it.isFile }.toList()
                    val safTree = settingsRepository.settings.first().safTreeUri
                    val exportedUri = storageExporter.exportMultipleToDestination(
                        stagingFiles = files,
                        stagingRoot = tempOut,
                        folderName = folderName,
                        safTreeUri = safTree
                    ).getOrThrow()
                    "Extracted $count files ($exportedUri)"
                } finally {
                    tempOut.deleteRecursively()
                }
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun compressNodesToZip(
        nodes: List<TreeNode>,
        zipFileName: String,
        password: String?
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val baseZipName = LocalFileOps.requireValidSegment(zipFileName, "Archive name cannot be empty")
            val cleanZipName = if (baseZipName.endsWith(".zip", ignoreCase = true)) {
                baseZipName
            } else {
                "$baseZipName.zip"
            }
            val firstLocal = nodes.firstNotNullOfOrNull { (it.location as? FileNodeLocation.LocalFile)?.asFile() }
            val destDir = firstLocal?.parentFile?.takeIf { it.canWrite() }
                ?: getDefaultVelocityDownloadsDir().apply { mkdirs() }

            val tempStaging = File(archivePreviewDir, "zip_stage_${UUID.randomUUID()}").apply { mkdirs() }
            try {
                val filesForZip = mutableListOf<File>()
                for (node in nodes) {
                    when (val loc = node.location) {
                        is FileNodeLocation.LocalFile -> filesForZip.add(loc.asFile())
                        else -> {
                            val prepared = prepareForViewer(node).getOrNull()
                            val f = prepared?.localFile
                            if (f != null) {
                                val safeNodeName = sanitizeSegment(node.name).ifBlank { "file" }
                                val named = uniqueLocalFile(tempStaging, safeNodeName)
                                f.copyTo(named, overwrite = true)
                                if (prepared.isTempFile) runCatching { f.delete() }
                                filesForZip.add(named)
                            }
                        }
                    }
                }
                require(filesForZip.isNotEmpty()) { "No files selected to compress" }
                val destZip = uniqueLocalFile(destDir, cleanZipName)
                ArchiveBrowserHelper.createZip(filesForZip, destZip, password).getOrThrow()
                "Created ${destZip.name}"
            } finally {
                tempStaging.deleteRecursively()
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun computeChecksums(node: TreeNode): Result<ChecksumReport> = withContext(Dispatchers.IO) {
        runCatching {
            val md5 = MessageDigest.getInstance("MD5")
            val sha1 = MessageDigest.getInstance("SHA-1")
            val sha256 = MessageDigest.getInstance("SHA-256")

            val prepared = prepareForViewer(node).getOrThrow()
            try {
                openPreparedStream(prepared).use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        md5.update(buf, 0, r)
                        sha1.update(buf, 0, r)
                        sha256.update(buf, 0, r)
                    }
                }
            } finally {
                if (prepared.isTempFile) prepared.localFile?.delete()
            }

            ChecksumReport(
                md5 = md5.digest().toHex(),
                sha1 = sha1.digest().toHex(),
                sha256 = sha256.digest().toHex()
            )
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun analyzeDiskMap(location: FileNodeLocation): Result<List<DiskMapSegment>> =
        withContext(Dispatchers.IO) {
            runCatching {
                when (location) {
                    is FileNodeLocation.LocalFile -> {
                        val file = location.asFile()
                        val preferredSaf = settingsRepository.settings.first().safTreeUri
                        val safPair = SafDocumentUtils.resolveDocumentInTrees(context, file.absolutePath, preferredSaf)
                        if (safPair != null && !file.canRead()) {
                            analyzeSafDiskMap(safPair.first, safPair.second)
                        } else {
                            LocalFileOps.analyzeLocalDiskMap(file)
                        }
                    }
                    is FileNodeLocation.SafNode -> {
                        analyzeSafDiskMap(Uri.parse(location.treeUri), Uri.parse(location.documentUri))
                    }
                    else -> error("Disk Map supports local or SAF folders")
                }
            }
        }

    private fun analyzeSafDiskMap(treeUri: Uri, dirDocUri: Uri): List<DiskMapSegment> {
        val children = SafDocumentUtils.queryChildDocuments(context, treeUri, dirDocUri)
            .filterNot { it.displayName == ".velocity_trash" }
        val entries = children.map { child ->
            val size = if (child.isDirectory) {
                SafDocumentUtils.estimateTreeSizeBytes(context, treeUri, child.documentUri)
            } else {
                child.sizeBytes.coerceAtLeast(0L)
            }
            Triple(child, size, child.isDirectory)
        }.sortedByDescending { it.second }.take(60)
        val total = entries.sumOf { it.second }.coerceAtLeast(1L)
        return entries.map { (child, size, isDir) ->
            DiskMapSegment(
                name = child.displayName,
                path = child.documentUri.toString(),
                sizeBytes = size,
                isDirectory = isDir,
                category = FileTypeClassifier.classify(child.displayName, isDir, child.mimeType),
                fraction = (size.toFloat() / total.toFloat()).coerceIn(0f, 1f)
            )
        }
    }

    fun openPreparedStream(target: PreparedViewerTarget): InputStream {
        target.localFile?.let { return FileInputStream(it) }
        val uri = target.contentUri ?: error("No stream source available")
        return context.contentResolver.openInputStream(uri)
            ?: error("Unable to open stream for ${target.displayName}")
    }

    fun getDefaultVelocityDownloadsDir(): File {
        @Suppress("DEPRECATION")
        return File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "Velocity"
        )
    }

    private fun uniqueLocalFile(dir: File, name: String): File = LocalFileOps.uniqueLocalFile(dir, name)

    private fun sanitizeSegment(raw: String): String = LocalFileOps.sanitizeSegment(raw)

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    companion object {
        internal fun computeHiddenToggleName(currentName: String): String {
            val trimmed = currentName.trim()
            return if (trimmed.startsWith('.')) {
                trimmed.dropWhile { it == '.' }.trim().also {
                    require(it.isNotEmpty() && it != "." && it != "..") {
                        "Unable to unhide \"$currentName\": resulting name would be empty"
                    }
                }
            } else {
                LocalFileOps.requireValidSegment(".$trimmed", "Name cannot be empty")
            }
        }
    }
}

class MediaStoreApprovalException(
    val intentSender: IntentSender,
    val pendingCount: Int,
    val permanent: Boolean,
    val deletedSoFar: Int,
    val stagedTrashEntries: List<TrashEntry>
) : Exception("System confirmation required to delete $pendingCount item(s)")

class SafGrantRequiredException(
    val blockedPaths: List<String>,
    val suggestedInitialUri: Uri,
    val deletedSoFar: Int = 0,
    message: String = "Folder access permission required"
) : Exception(message)

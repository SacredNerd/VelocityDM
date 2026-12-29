package com.velocitydm.core.storage.export

import android.app.DownloadManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.velocitydm.core.storage.db.DownloadDao
import com.velocitydm.core.storage.prefs.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class StorageExporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository
) {
    private val _storageChanges = MutableStateFlow(0L)
    val storageChanges: StateFlow<Long> = _storageChanges.asStateFlow()

    fun notifyStorageChanged() {
        _storageChanges.update { it + 1L }
    }
    fun getStagingDir(): File {
        return File(context.getExternalFilesDir(null) ?: context.filesDir, "staging").apply {
            if (!exists()) mkdirs()
        }
    }

    suspend fun exportToDestination(
        stagingFile: File,
        displayName: String,
        safTreeUri: String?,
        relativeSubdir: String? = null
    ): Result<String> = exportToDestinationInternal(
        stagingFile = stagingFile,
        displayName = displayName,
        safTreeUri = safTreeUri,
        mimeType = guessMimeType(displayName),
        relativeSubdir = relativeSubdir
    )

    suspend fun exportMultipleToDestination(
        stagingFiles: List<File>,
        stagingRoot: File?,
        folderName: String,
        safTreeUri: String?
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val validFiles = stagingFiles.filter { it.exists() && it.isFile }
            require(validFiles.isNotEmpty()) { "No staging files exist to export" }
            val safeFolder = sanitizeFolderName(
                raw = folderName,
                fallback = "torrent_${System.currentTimeMillis()}"
            )

            val autoSort = settingsRepository.settings.first().autoSortByCategory
            val batchCategoryPrefix = if (autoSort) {
                DownloadAutoSorter.classifyBatch(validFiles.map { it.name to it.length() }).folderName
            } else {
                null
            }
            val rootRelativeFolder = if (batchCategoryPrefix != null) {
                "$batchCategoryPrefix/$safeFolder"
            } else {
                safeFolder
            }

            val firstUri = if (!safTreeUri.isNullOrBlank()) {
                val rootTree = DocumentFile.fromTreeUri(context, Uri.parse(safTreeUri))
                    ?: error("Unable to open SAF directory: $safTreeUri")
                val folderDoc = ensureSafSubdirs(rootTree, rootRelativeFolder)
                val folderOrFirstUri = folderDoc.uri.toString()
                for (file in validFiles) {
                    val relDir = computeRelativeSubdir(file, stagingRoot, safeFolder)
                    val targetParent = ensureSafSubdirs(folderDoc, relDir)
                    val safeName = sanitizeFileName(file.name)
                    val mime = guessMimeType(safeName)
                    val target = targetParent.createFile(mime, safeName)
                        ?: error("Unable to create SAF file: $safeName")
                    try {
                        context.contentResolver.openOutputStream(target.uri)?.use { out ->
                            FileInputStream(file).use { input -> input.copyTo(out, bufferSize = 512 * 1024) }
                        } ?: error("Failed to open output stream for ${target.uri}")
                    } catch (e: Exception) {
                        runCatching { target.delete() }
                        throw e
                    }
                }
                validFiles.forEach { runCatching { it.delete() } }
                folderOrFirstUri
            } else {
                var exportedUri: String? = null
                for (file in validFiles) {
                    val relDir = computeRelativeSubdir(file, stagingRoot, safeFolder)
                    val subPath = if (relDir.isNotEmpty()) "$rootRelativeFolder/$relDir" else rootRelativeFolder
                    val safeName = sanitizeFileName(file.name)
                    val uri = exportToDownloadsInSubdir(file, safeName, guessMimeType(safeName), subPath)
                    if (exportedUri == null) exportedUri = uri
                }
                validFiles.forEach { runCatching { it.delete() } }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    DocumentsContract.buildDocumentUri(
                        "com.android.externalstorage.documents",
                        "primary:Download/Velocity/$rootRelativeFolder"
                    ).toString()
                } else {
                    @Suppress("DEPRECATION")
                    val dir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        "Velocity/$rootRelativeFolder"
                    )
                    Uri.fromFile(dir).toString()
                }
            }

            if (stagingRoot != null && stagingRoot.exists() && stagingRoot != getStagingDir()) {
                stagingRoot.deleteRecursively()
            }
            notifyStorageChanged()
            firstUri
        }
    }

    private fun computeRelativeSubdir(file: File, stagingRoot: File?, safeFolder: String): String {
        val parent = file.parentFile ?: return ""
        if (stagingRoot == null) return ""
        val rootCanonical = runCatching { stagingRoot.canonicalFile }.getOrNull() ?: return ""
        val parentCanonical = runCatching { parent.canonicalFile }.getOrNull() ?: return ""
        val rel = runCatching { parentCanonical.relativeTo(rootCanonical).path }.getOrDefault("")
            .replace(File.separatorChar, '/')
            .trim('/')
        val sanitized = sanitizeRelativeSubdir(rel) ?: return ""
        return when {
            sanitized == safeFolder -> ""
            sanitized.startsWith("$safeFolder/") -> sanitized.removePrefix("$safeFolder/")
            else -> sanitized
        }
    }

    private fun findChildDirectoryIgnoreCase(parent: DocumentFile, name: String): DocumentFile? {
        val exact = parent.findFile(name)
        if (exact != null && exact.isDirectory) return exact
        return parent.listFiles().firstOrNull { it.isDirectory && it.name.equals(name, ignoreCase = true) }
    }

    private fun ensureSafSubdirs(base: DocumentFile, relativeDir: String): DocumentFile {
        val sanitized = sanitizeRelativeSubdir(relativeDir) ?: return base
        var current = base
        for (segment in sanitized.split('/')) {
            current = findChildDirectoryIgnoreCase(current, segment)
                ?: current.createDirectory(segment)
                ?: error("Unable to create SAF subfolder: $segment")
        }
        return current
    }

    suspend fun exportCompanionTextFile(
        content: String,
        displayName: String,
        mimeType: String = "text/plain",
        safTreeUri: String?,
        relativeSubdir: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        var tempFile: File? = null
        try {
            tempFile = File.createTempFile("velocity_companion_", ".tmp", context.cacheDir)
            tempFile.writeBytes(content.toByteArray(Charsets.UTF_8))
            val safeName = sanitizeFileName(displayName, fallback = "companion.txt")
            val resolvedMime = guessMimeType(safeName).takeIf { it != "application/octet-stream" }
                ?: if (safeName.endsWith(".txt", ignoreCase = true)) mimeType else "application/octet-stream"
            exportToDestinationInternal(
                stagingFile = tempFile,
                displayName = safeName,
                safTreeUri = safTreeUri,
                mimeType = resolvedMime,
                relativeSubdir = relativeSubdir
            )
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            runCatching {
                if (tempFile != null && tempFile.exists()) {
                    tempFile.delete()
                }
            }
        }
    }

    private suspend fun exportToDestinationInternal(
        stagingFile: File,
        displayName: String,
        safTreeUri: String?,
        mimeType: String,
        relativeSubdir: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(stagingFile.exists()) { "Staging file does not exist: ${stagingFile.absolutePath}" }
            val safeName = sanitizeFileName(displayName)
            val autoSort = settingsRepository.settings.first().autoSortByCategory
            val explicitSubdir = sanitizeRelativeSubdir(relativeSubdir)
            val cleanSubdir = explicitSubdir
                ?: if (autoSort) DownloadAutoSorter.classify(safeName, mimeType).folderName else null

            val resultUri = if (!safTreeUri.isNullOrBlank()) {
                exportViaSaf(stagingFile, safeName, mimeType, Uri.parse(safTreeUri), cleanSubdir)
            } else {
                exportToDownloadsInSubdir(stagingFile, safeName, mimeType, cleanSubdir)
            }

            stagingFile.delete()
            notifyStorageChanged()
            resultUri
        }
    }

    private fun exportViaSaf(
        stagingFile: File,
        displayName: String,
        mimeType: String,
        treeUri: Uri,
        relativeSubdir: String? = null
    ): String {
        val safeName = sanitizeFileName(displayName)
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: error("Unable to open SAF directory: $treeUri")
        val parentDir = if (!relativeSubdir.isNullOrBlank()) {
            ensureSafSubdirs(root, relativeSubdir)
        } else {
            root
        }
        val target = parentDir.createFile(mimeType, safeName)
            ?: error("Unable to create SAF file: $safeName")

        try {
            context.contentResolver.openOutputStream(target.uri)?.use { out ->
                FileInputStream(stagingFile).use { input ->
                    input.copyTo(out, bufferSize = 512 * 1024)
                }
            } ?: error("Failed to open output stream for ${target.uri}")
        } catch (e: Exception) {
            runCatching { target.delete() }
            throw e
        }

        return target.uri.toString()
    }

    private fun exportToDownloads(
        stagingFile: File,
        displayName: String,
        mimeType: String
    ): String = exportToDownloadsInSubdir(stagingFile, displayName, mimeType, subdir = null)

    private fun exportToDownloadsInSubdir(
        stagingFile: File,
        displayName: String,
        mimeType: String,
        subdir: String?
    ): String {
        val safeName = sanitizeFileName(displayName)
        val sanitizedSubdir = sanitizeRelativeSubdir(subdir)
        val resolvedSubdir = resolveExistingVelocitySubdirCase(sanitizedSubdir)
        val relativeFolder = if (resolvedSubdir.isNullOrBlank()) {
            "${Environment.DIRECTORY_DOWNLOADS}/Velocity"
        } else {
            "${Environment.DIRECTORY_DOWNLOADS}/Velocity/$resolvedSubdir"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, relativeFolder)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("MediaStore insert failed for $safeName")

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(stagingFile).use { input ->
                        input.copyTo(out, bufferSize = 512 * 1024)
                    }
                } ?: error("Failed to write to MediaStore URI $uri")

                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            return uri.toString()
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                if (resolvedSubdir.isNullOrBlank()) "Velocity" else "Velocity/$resolvedSubdir"
            )
            val dest = exportFileToDirectory(stagingFile, dir, safeName)
            return Uri.fromFile(dest).toString()
        }
    }

    /**
     * Preserves existing directory casing on disk (e.g., if `MOVIES` already exists in
     * Download/Velocity) for the first segment so FUSE/MediaStore never diverges on case.
     */
    private fun resolveExistingVelocitySubdirCase(subdir: String?): String? {
        if (subdir.isNullOrBlank()) return null
        @Suppress("DEPRECATION")
        val velocityDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "Velocity"
        )
        if (!velocityDir.exists() || !velocityDir.isDirectory) return subdir
        val segments = subdir.split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) return null
        val first = segments.first()
        val matched = velocityDir.listFiles()
            ?.firstOrNull { it.isDirectory && it.name.equals(first, ignoreCase = true) }
            ?.name
            ?: first
        return if (segments.size == 1) matched else "$matched/${segments.drop(1).joinToString("/")}"
    }

    /**
     * Moves existing top-level files in the active downloads root into the 5 category
     * folders (`Movies`, `Music`, `Docs`, `Apps`, `Misc`). Folders are created lazily
     * only when a file belongs to them; existing subfolders are left untouched.
     */
    suspend fun sortExistingRootDownloads(downloadDao: DownloadDao): Int = withContext(Dispatchers.IO) {
        val safTreeUri = settingsRepository.settings.first().safTreeUri
        val moved = if (!safTreeUri.isNullOrBlank()) {
            sortExistingSafRoot(Uri.parse(safTreeUri), downloadDao)
        } else {
            sortExistingDefaultVelocityRoot(downloadDao)
        }
        if (moved > 0) {
            notifyStorageChanged()
        }
        moved
    }

    private fun isUnsortableTempOrHidden(name: String): Boolean {
        val lower = name.lowercase()
        return lower.isBlank() ||
            lower.startsWith(".") ||
            lower.endsWith(".part") ||
            lower.endsWith(".aria2") ||
            lower.endsWith(".tmp") ||
            lower.endsWith(".ytdl")
    }

    private suspend fun sortExistingSafRoot(treeUri: Uri, downloadDao: DownloadDao): Int {
        val rootTree = runCatching { DocumentFile.fromTreeUri(context, treeUri) }.getOrNull() ?: return 0
        if (!rootTree.exists() || !rootTree.isDirectory) return 0

        val children = rootTree.listFiles()
        val topFiles = children.filter { it.isFile && !isUnsortableTempOrHidden(it.name.orEmpty()) }
        if (topFiles.isEmpty()) return 0

        val companionVideoStems = hashSetOf<String>()
        for (doc in topFiles) {
            val n = doc.name.orEmpty()
            if (DownloadAutoSorter.isVideoFile(n, doc.type)) {
                companionVideoStems.add(DownloadAutoSorter.stemOf(n))
            }
        }
        findChildDirectoryIgnoreCase(rootTree, AutoSortCategory.MOVIES.folderName)
            ?.listFiles()
            ?.filter { it.isFile }
            ?.forEach { doc ->
                val n = doc.name.orEmpty()
                if (DownloadAutoSorter.isVideoFile(n, doc.type)) {
                    companionVideoStems.add(DownloadAutoSorter.stemOf(n))
                }
            }

        var moved = 0
        for (doc in topFiles) {
            val name = doc.name ?: continue
            val mime = doc.type?.takeIf { it.isNotBlank() } ?: guessMimeType(name)
            val category = DownloadAutoSorter.classify(name, mime, companionVideoStems)
            val targetDir = findChildDirectoryIgnoreCase(rootTree, category.folderName)
                ?: rootTree.createDirectory(category.folderName)
                ?: continue

            val oldUri = doc.uri.toString()
            val movedUri = runCatching {
                DocumentsContract.moveDocument(
                    context.contentResolver,
                    doc.uri,
                    rootTree.uri,
                    targetDir.uri
                )?.toString()
            }.getOrNull()

            if (!movedUri.isNullOrBlank()) {
                if (movedUri != oldUri) {
                    downloadDao.updateFinalUri(oldUri, movedUri)
                }
                moved++
                continue
            }

            val destDoc = targetDir.createFile(mime, name) ?: continue
            val copiedOk = runCatching {
                context.contentResolver.openInputStream(doc.uri)?.use { input ->
                    context.contentResolver.openOutputStream(destDoc.uri)?.use { out ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                } != null
            }.getOrDefault(false)

            if (copiedOk) {
                doc.delete()
                downloadDao.updateFinalUri(oldUri, destDoc.uri.toString())
                moved++
            } else {
                runCatching { destDoc.delete() }
            }
        }
        return moved
    }

    private suspend fun sortExistingDefaultVelocityRoot(downloadDao: DownloadDao): Int {
        @Suppress("DEPRECATION")
        val velocityDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "Velocity"
        )
        val companionVideoStems = hashSetOf<String>()

        if (velocityDir.exists() && velocityDir.isDirectory && velocityDir.canRead()) {
            velocityDir.listFiles()?.filter { it.isFile }?.forEach { file ->
                if (DownloadAutoSorter.isVideoFile(file.name, guessMimeType(file.name))) {
                    companionVideoStems.add(DownloadAutoSorter.stemOf(file.name))
                }
            }
            velocityDir.listFiles()
                ?.firstOrNull { it.isDirectory && it.name.equals(AutoSortCategory.MOVIES.folderName, ignoreCase = true) }
                ?.listFiles()
                ?.filter { it.isFile }
                ?.forEach { file ->
                    if (DownloadAutoSorter.isVideoFile(file.name, guessMimeType(file.name))) {
                        companionVideoStems.add(DownloadAutoSorter.stemOf(file.name))
                    }
                }
        }

        var moved = 0
        val resolver = context.contentResolver

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val baseRelNoSlash = "${Environment.DIRECTORY_DOWNLOADS}/Velocity"
            val baseRelSlash = "$baseRelNoSlash/"
            val projection = arrayOf(
                MediaStore.Downloads._ID,
                MediaStore.Downloads.DISPLAY_NAME,
                MediaStore.Downloads.MIME_TYPE,
                MediaStore.Downloads.DATA
            )
            // First gather any video stems visible in MediaStore root / Movies folder
            runCatching {
                resolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(
                        MediaStore.Downloads.DISPLAY_NAME,
                        MediaStore.Downloads.MIME_TYPE,
                        MediaStore.Downloads.DATA
                    ),
                    "${MediaStore.Downloads.RELATIVE_PATH} IN (?, ?, ?, ?) AND ${MediaStore.Downloads.IS_PENDING} = 0",
                    arrayOf(
                        baseRelNoSlash,
                        baseRelSlash,
                        "$baseRelSlash${AutoSortCategory.MOVIES.folderName}",
                        "$baseRelSlash${AutoSortCategory.MOVIES.folderName}/"
                    ),
                    null
                )?.use { cursor ->
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.MIME_TYPE)
                    val dataCol = cursor.getColumnIndex(MediaStore.Downloads.DATA)
                    while (cursor.moveToNext()) {
                        val dataPath = if (dataCol >= 0) cursor.getString(dataCol) else null
                        if (!dataPath.isNullOrBlank()) {
                            val diskFile = File(dataPath)
                            if (!diskFile.exists() || !diskFile.isFile) continue
                        }
                        val n = cursor.getString(nameCol) ?: continue
                        val m = cursor.getString(mimeCol)
                        if (DownloadAutoSorter.isVideoFile(n, m)) {
                            companionVideoStems.add(DownloadAutoSorter.stemOf(n))
                        }
                    }
                }
            }

            val existingRootDirs = velocityDir.listFiles()
                ?.filter { it.isDirectory }
                ?.mapTo(hashSetOf()) { it.name.lowercase() }
                .orEmpty()
            val expectedVelocityCanonical = runCatching { velocityDir.canonicalPath }.getOrNull()

            val pendingMediaStoreMoves = mutableListOf<Triple<Uri, String, String?>>()
            runCatching {
                resolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    projection,
                    "${MediaStore.Downloads.RELATIVE_PATH} IN (?, ?) AND ${MediaStore.Downloads.IS_PENDING} = 0",
                    arrayOf(baseRelNoSlash, baseRelSlash),
                    null
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.MIME_TYPE)
                    val dataCol = cursor.getColumnIndex(MediaStore.Downloads.DATA)
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        val name = cursor.getString(nameCol) ?: continue
                        if (isUnsortableTempOrHidden(name)) continue
                        val mime = cursor.getString(mimeCol)
                        val dataPath = if (dataCol >= 0) cursor.getString(dataCol) else null
                        if (!dataPath.isNullOrBlank()) {
                            val diskFile = File(dataPath)
                            // MediaStore.Downloads includes directory rows (mime_type=NULL); skip every directory!
                            if (!diskFile.exists() || !diskFile.isFile) continue
                            if (expectedVelocityCanonical != null) {
                                val parentCanonical = runCatching { diskFile.parentFile?.canonicalPath }.getOrNull()
                                if (!parentCanonical.equals(expectedVelocityCanonical, ignoreCase = true)) {
                                    continue
                                }
                            }
                        } else {
                            if (mime == DocumentsContract.Document.MIME_TYPE_DIR || mime == null) continue
                            if (name.lowercase() in existingRootDirs) continue
                        }
                        val itemUri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
                        if (dataPath.isNullOrBlank()) {
                            val doc = runCatching { DocumentFile.fromSingleUri(context, itemUri) }.getOrNull()
                            if (doc?.isDirectory == true) continue
                        }
                        pendingMediaStoreMoves.add(Triple(itemUri, name, mime))
                    }
                }
            }

            for ((itemUri, name, mime) in pendingMediaStoreMoves) {
                val category = DownloadAutoSorter.classify(name, mime, companionVideoStems)
                val targetFolderName = resolveExistingVelocitySubdirCase(category.folderName) ?: category.folderName
                val targetRelPath = "$baseRelSlash$targetFolderName"
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.RELATIVE_PATH, targetRelPath)
                }
                val updated = runCatching { resolver.update(itemUri, values, null, null) }.getOrDefault(0)
                if (updated > 0) {
                    moved++
                }
            }
        }

        // Fallback for files created outside MediaStore ownership / pre-Q (when directly writable)
        if (velocityDir.exists() && velocityDir.isDirectory && velocityDir.canWrite()) {
            val remainingFiles = velocityDir.listFiles()
                ?.filter { it.isFile && !isUnsortableTempOrHidden(it.name) }
                .orEmpty()
            if (remainingFiles.isNotEmpty()) {
                val completedEntities = downloadDao.getCompleted()
                val scanPaths = mutableListOf<String>()
                for (file in remainingFiles) {
                    val mime = guessMimeType(file.name)
                    val category = DownloadAutoSorter.classify(file.name, mime, companionVideoStems)
                    val existingCaseMatch = velocityDir.listFiles()
                        ?.firstOrNull { it.isDirectory && it.name.equals(category.folderName, ignoreCase = true) }
                    val targetDir = existingCaseMatch ?: File(velocityDir, category.folderName).apply {
                        if (!exists()) mkdirs()
                    }
                    val dest = uniqueFile(targetDir, file.name)
                    val movedOnDisk = moveLocalFile(file, dest)
                    if (movedOnDisk) {
                        moved++
                        scanPaths.add(file.absolutePath)
                        scanPaths.add(dest.absolutePath)

                        val oldFileUri = Uri.fromFile(file).toString()
                        val newFileUri = Uri.fromFile(dest).toString()
                        downloadDao.updateFinalUri(oldFileUri, newFileUri)

                        val matchingEntity = completedEntities.firstOrNull {
                            it.fileName.equals(file.name, ignoreCase = true) && !it.finalUri.isNullOrBlank()
                        }
                        if (matchingEntity != null) {
                            val currentUri = runCatching { Uri.parse(matchingEntity.finalUri) }.getOrNull()
                            val stillValid = currentUri != null && (
                                (currentUri.scheme == "file" && currentUri.path?.let { File(it).exists() } == true) ||
                                    (currentUri.scheme == "content" && runCatching {
                                        resolver.openAssetFileDescriptor(currentUri, "r")?.close()
                                        true
                                    }.getOrDefault(false))
                                )
                            if (!stillValid) {
                                downloadDao.upsert(matchingEntity.copy(finalUri = newFileUri))
                            }
                        }
                    }
                }
                if (scanPaths.isNotEmpty()) {
                    runCatching {
                        MediaScannerConnection.scanFile(context, scanPaths.toTypedArray(), null, null)
                    }
                }
            }
        }

        return moved
    }

    private fun moveLocalFile(source: File, dest: File): Boolean {
        if (source.renameTo(dest)) return true
        return runCatching {
            FileInputStream(source).use { input ->
                dest.outputStream().use { out ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            }
            if (dest.exists() && dest.length() == source.length()) {
                source.delete()
                true
            } else {
                dest.delete()
                false
            }
        }.getOrDefault(false)
    }

    private fun uniqueFile(dir: File, name: String): File = reserveUniqueFile(dir, name)

    fun openDownloadedFile(
        context: Context,
        uriString: String,
        fileName: String
    ): Result<Unit> = openWithExternalChooser(
        context = context,
        uriString = uriString,
        fileName = fileName,
        useChooser = false
    )

    fun openWithExternalChooser(
        context: Context,
        uriString: String,
        fileName: String,
        chooserTitle: String = "Open with",
        mimeOverride: String? = null,
        useChooser: Boolean = true
    ): Result<Unit> = runCatching {
        if (isDirectoryUri(context, uriString, fileName)) {
            return openDownloadedFolder(context, uriString, uriString)
        }
        val parsed = Uri.parse(uriString)
        val launchUri = if (parsed.scheme == "file" || parsed.scheme.isNullOrBlank()) {
            val path = parsed.path ?: uriString
            val file = File(path)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } else {
            parsed
        }
        var resolvedMime = mimeOverride ?: guessMimeType(fileName)
        if (resolvedMime == "application/octet-stream") {
            val docName = runCatching { DocumentFile.fromSingleUri(context, parsed)?.name }.getOrNull()
                ?: parsed.lastPathSegment
            if (!docName.isNullOrBlank()) {
                resolvedMime = guessMimeType(docName)
            }
        }
        if (resolvedMime == "application/octet-stream") {
            val resolverMime = runCatching { context.contentResolver.getType(parsed) }.getOrNull()
            if (!resolverMime.isNullOrBlank() && resolverMime != "application/octet-stream") {
                resolvedMime = resolverMime
            }
        }
        val baseIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(launchUri, resolvedMime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        val targetIntent = if (useChooser) {
            Intent.createChooser(baseIntent, chooserTitle).apply {
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
        } else {
            baseIntent
        }
        context.startActivity(targetIntent)
    }

    private fun isDirectoryUri(context: Context, uriString: String, fileName: String): Boolean {
        val parsed = Uri.parse(uriString)
        if (parsed.scheme == "file") {
            return parsed.path?.let { File(it).isDirectory } == true
        }
        val resolvedMime = runCatching { context.contentResolver.getType(parsed) }.getOrNull()
        if (resolvedMime == DocumentsContract.Document.MIME_TYPE_DIR) {
            return true
        }
        if (resolvedMime != null) {
            return false
        }
        val hasExtension = fileName.substringAfterLast('/', fileName).contains('.')
        if (!hasExtension) {
            val singleDir = runCatching {
                DocumentFile.fromSingleUri(context, parsed)?.isDirectory == true
            }.getOrDefault(false)
            if (singleDir) return true
            if (uriString.contains("primary%3ADownload%2FVelocity%2F")) {
                return true
            }
        }
        return runCatching {
            !DocumentsContract.isDocumentUri(context, parsed) &&
                DocumentFile.fromTreeUri(context, parsed)?.isDirectory == true
        }.getOrDefault(false)
    }

    fun openDownloadedFolder(
        context: Context,
        uriString: String?,
        safTreeUri: String?
    ): Result<Unit> = runCatching {
        val explicitFolderUri = uriString?.takeIf { it.isNotBlank() }?.let { raw ->
            val parsed = Uri.parse(raw)
            when {
                parsed.scheme == "file" -> {
                    val path = parsed.path
                    val extRoot = runCatching { Environment.getExternalStorageDirectory().canonicalPath }.getOrNull()
                    val targetCanon = path?.let { runCatching { File(it).canonicalPath }.getOrNull() }
                    if (extRoot != null && targetCanon != null && targetCanon.startsWith(extRoot)) {
                        val rel = targetCanon.removePrefix(extRoot).trimStart(File.separatorChar)
                        DocumentsContract.buildDocumentUri(
                            "com.android.externalstorage.documents",
                            if (rel.isEmpty()) "primary:" else "primary:$rel"
                        )
                    } else null
                }
                raw.contains("com.android.externalstorage.documents") -> {
                    if (DocumentsContract.isDocumentUri(context, parsed)) {
                        parsed
                    } else {
                        runCatching {
                            DocumentsContract.buildDocumentUriUsingTree(
                                parsed,
                                DocumentsContract.getTreeDocumentId(parsed)
                            )
                        }.getOrNull()
                    }
                }
                else -> null
            }
        }
        val folderUri = when {
            explicitFolderUri != null -> explicitFolderUri
            !safTreeUri.isNullOrBlank() -> {
                val tree = Uri.parse(safTreeUri)
                when {
                    tree.scheme == "file" -> null
                    DocumentsContract.isDocumentUri(context, tree) -> tree
                    else -> runCatching {
                        DocumentsContract.buildDocumentUriUsingTree(
                            tree,
                            DocumentsContract.getTreeDocumentId(tree)
                        )
                    }.getOrDefault(tree)
                }
            }
            else -> DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "primary:Download/Velocity"
            )
        }

        if (folderUri != null) {
            val dirIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(folderUri, DocumentsContract.Document.MIME_TYPE_DIR)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val opened = runCatching { context.startActivity(dirIntent) }.isSuccess
            if (opened) return@runCatching
        }

        val downloadsIntent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(downloadsIntent)
    }

    fun isUriPresentOnDisk(uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return false
        val parsed = runCatching { Uri.parse(uriString) }.getOrNull() ?: return false
        if (parsed.scheme == "file" || parsed.scheme.isNullOrBlank()) {
            val path = parsed.path ?: uriString
            return runCatching { File(path).exists() }.getOrDefault(false)
        }
        if (parsed.scheme != "content") return false
        if (!DocumentsContract.isDocumentUri(context, parsed) && parsed.toString().contains("/tree/")) {
            return runCatching { DocumentFile.fromTreeUri(context, parsed)?.exists() == true }.getOrDefault(false)
        }
        if (parsed.authority == MediaStore.AUTHORITY) {
            val mediaFound = runCatching {
                context.contentResolver.query(
                    parsed,
                    arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use false
                    val dataCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                    val dataPath = if (dataCol >= 0) cursor.getString(dataCol) else null
                    if (!dataPath.isNullOrBlank()) {
                        File(dataPath).exists()
                    } else {
                        true
                    }
                } ?: false
            }.getOrDefault(false)
            if (!mediaFound) return false
        }
        val doc = runCatching { DocumentFile.fromSingleUri(context, parsed) }.getOrNull()
        if (doc != null) {
            return runCatching { doc.exists() }.getOrDefault(false)
        }
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(parsed, "r")?.use { true } ?: false
        }.getOrDefault(false)
    }

    suspend fun doesUriExist(uriString: String?): Boolean = withContext(Dispatchers.IO) {
        isUriPresentOnDisk(uriString)
    }

    suspend fun readSampleBytes(uriString: String?, maxBytes: Int = 2048): ByteArray? = withContext(Dispatchers.IO) {
        if (uriString.isNullOrBlank()) return@withContext null
        val parsed = runCatching { Uri.parse(uriString) }.getOrNull() ?: return@withContext null
        runCatching {
            val input = if (parsed.scheme == "file" || parsed.scheme.isNullOrBlank()) {
                val path = parsed.path ?: uriString
                File(path).takeIf { it.exists() && it.isFile }?.inputStream()
            } else {
                context.contentResolver.openInputStream(parsed)
            }
            input?.use { stream ->
                val buf = ByteArray(maxBytes)
                val read = stream.read(buf)
                if (read <= 0) ByteArray(0) else buf.copyOf(read)
            }
        }.getOrNull()
    }

    suspend fun deleteDownloadedFile(uriString: String?): Boolean = withContext(Dispatchers.IO) {
        if (uriString.isNullOrBlank()) return@withContext false
        runCatching {
            val uri = Uri.parse(uriString)
            if (uri.scheme == "file") {
                uri.path?.let { filePath ->
                    val target = File(filePath)
                    if (target.isDirectory) target.deleteRecursively() else target.delete()
                } ?: false
            } else {
                val safDeleted = runCatching {
                    val target = if (!DocumentsContract.isDocumentUri(context, uri) && uri.toString().contains("/tree/")) {
                        DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
                    } else {
                        uri
                    }
                    DocumentsContract.isDocumentUri(context, target) &&
                        DocumentsContract.deleteDocument(context.contentResolver, target)
                }.getOrDefault(false)
                if (safDeleted) {
                    true
                } else {
                    val doc = DocumentFile.fromSingleUri(context, uri)
                    if (doc != null && doc.delete()) {
                        true
                    } else {
                        context.contentResolver.delete(uri, null, null) > 0
                    }
                }
            }
        }.getOrDefault(false).also { deleted ->
            if (deleted) notifyStorageChanged()
        }
    }

    fun resolveFolderDisplayName(safTreeUri: String?): String {
        if (safTreeUri.isNullOrBlank()) return "Downloads/Velocity"
        return runCatching {
            val uri = Uri.parse(safTreeUri)
            DocumentFile.fromTreeUri(context, uri)?.name?.takeIf { it.isNotBlank() }
                ?: uri.lastPathSegment?.substringAfterLast(':')?.takeIf { it.isNotBlank() }
                ?: "Custom Folder"
        }.getOrDefault("Custom Folder")
    }

    fun guessMimeType(fileName: String): String {
        val clean = fileName.substringAfterLast('/').substringAfterLast('\\')
        val dot = clean.lastIndexOf('.')
        if (dot <= 0 || dot == clean.lastIndex) return "application/octet-stream"
        val ext = clean.substring(dot + 1).lowercase()
        FALLBACK_MIME_TYPES[ext]?.let { return it }
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"
    }

    internal companion object {
        private val fileReservationLock = Any()
        private val ILLEGAL_NAME_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F\u007F]""")
        private val ILLEGAL_SEGMENT_CHARS = Regex("""[:*?"<>|\u0000-\u001F\u007F]""")

        internal fun sanitizeFileName(raw: String, fallback: String = "download"): String {
            val leaf = raw.substringAfterLast('/').substringAfterLast('\\')
            val cleaned = leaf.replace(ILLEGAL_NAME_CHARS, "_").trim()
            if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") {
                return fallback
            }
            return cleaned
        }

        internal fun sanitizeFolderName(raw: String, fallback: String = "download"): String {
            val cleaned = raw.replace(ILLEGAL_NAME_CHARS, "_").trim()
            if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") {
                return fallback
            }
            return cleaned
        }

        internal fun sanitizeRelativeSubdir(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val cleaned = raw.split('/', '\\')
                .map { seg -> seg.replace(ILLEGAL_SEGMENT_CHARS, "_").trim() }
                .filter { it.isNotBlank() && it != "." && it != ".." }
                .joinToString("/")
            return cleaned.takeIf { it.isNotBlank() }
        }

        internal fun reserveUniqueFile(dir: File, name: String): File {
            val safeName = sanitizeFileName(name)
            synchronized(fileReservationLock) {
                if (!dir.exists()) {
                    check(dir.mkdirs() || dir.exists()) { "Unable to create directory: ${dir.absolutePath}" }
                }
                val dot = safeName.lastIndexOf('.')
                val base = if (dot > 0) safeName.substring(0, dot) else safeName
                val ext = if (dot > 0) safeName.substring(dot) else ""

                var candidate = File(dir, safeName)
                if (candidate.createNewFile()) return candidate

                for (index in 1..10_000) {
                    candidate = File(dir, "$base ($index)$ext")
                    if (candidate.createNewFile()) return candidate
                }
                val fallback = File(dir, "${base}_${UUID.randomUUID()}$ext")
                check(fallback.createNewFile()) { "Unable to reserve unique file in ${dir.absolutePath}" }
                return fallback
            }
        }

        internal fun exportFileToDirectory(stagingFile: File, destDir: File, displayName: String): File {
            require(stagingFile.exists() && stagingFile.isFile) {
                "Staging file does not exist: ${stagingFile.absolutePath}"
            }
            val dest = reserveUniqueFile(destDir, displayName)
            try {
                FileInputStream(stagingFile).use { input ->
                    dest.outputStream().use { out -> input.copyTo(out, bufferSize = 64 * 1024) }
                }
                return dest
            } catch (e: Exception) {
                runCatching { dest.delete() }
                throw e
            }
        }
        val FALLBACK_MIME_TYPES = mapOf(
            "mkv" to "video/x-matroska",
            "mp4" to "video/mp4",
            "m4v" to "video/mp4",
            "webm" to "video/webm",
            "avi" to "video/x-msvideo",
            "mov" to "video/quicktime",
            "flv" to "video/x-flv",
            "wmv" to "video/x-ms-wmv",
            "ts" to "video/mp2t",
            "3gp" to "video/3gpp",
            "mp3" to "audio/mpeg",
            "m4a" to "audio/mp4",
            "aac" to "audio/aac",
            "flac" to "audio/flac",
            "opus" to "audio/opus",
            "ogg" to "audio/ogg",
            "wav" to "audio/wav",
            "wma" to "audio/x-ms-wma",
            "zip" to "application/zip",
            "cbz" to "application/zip",
            "jar" to "application/java-archive",
            "rar" to "application/vnd.rar",
            "7z" to "application/x-7z-compressed",
            "tar" to "application/x-tar",
            "gz" to "application/gzip",
            "tgz" to "application/gzip",
            "apk" to "application/vnd.android.package-archive",
            "xapk" to "application/vnd.android.package-archive",
            "pdf" to "application/pdf",
            "epub" to "application/epub+zip",
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "png" to "image/png",
            "gif" to "image/gif",
            "webp" to "image/webp",
            "bmp" to "image/bmp",
            "heic" to "image/heic",
            "heif" to "image/heif",
            "svg" to "image/svg+xml",
            "ico" to "image/x-icon",
            "txt" to "text/plain",
            "log" to "text/plain",
            "md" to "text/markdown",
            "json" to "application/json",
            "xml" to "text/xml",
            "html" to "text/html",
            "htm" to "text/html",
            "css" to "text/css",
            "js" to "application/javascript",
            "kt" to "text/plain",
            "java" to "text/plain",
            "py" to "text/plain",
            "csv" to "text/csv",
            "yaml" to "text/yaml",
            "yml" to "text/yaml",
            "srt" to "application/x-subrip",
            "ass" to "text/plain",
            "vtt" to "text/vtt",
            "db" to "application/x-sqlite3",
            "sqlite" to "application/x-sqlite3",
            "sqlite3" to "application/x-sqlite3",
            "ttf" to "font/ttf",
            "otf" to "font/otf"
        )
    }
}

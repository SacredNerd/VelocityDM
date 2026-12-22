package com.velocitydm.core.storage.export

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.velocitydm.core.storage.prefs.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class TrashEntry(
    val id: String,
    val originalName: String,
    val originalPath: String? = null,
    val originalContentUri: String? = null,
    val sizeBytes: Long = 0L,
    val isDirectory: Boolean = false,
    val deletedAtMillis: Long = System.currentTimeMillis(),
    val trashedFileName: String,
    val trashedDirPath: String? = null
)

/**
 * In-app Recycle Bin with 30-day automatic expiration, shared across File Manager and Downloads.
 */
@Singleton
class TrashRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val storageExporter: StorageExporter,
    private val settingsRepository: SettingsRepository
) {
    private val internalTrashDir: File
        get() = File(context.filesDir, "velocity_trash").apply { mkdirs() }

    private fun sharedExternalTrashDir(): File? {
        if (Environment.getExternalStorageState() != Environment.MEDIA_MOUNTED) return null
        @Suppress("DEPRECATION")
        val rootTrash = File(Environment.getExternalStorageDirectory(), ".velocity_trash")
        if ((rootTrash.exists() || rootTrash.mkdirs()) && rootTrash.isDirectory && rootTrash.canWrite()) {
            ensureNoMedia(rootTrash)
            return rootTrash
        }
        @Suppress("DEPRECATION")
        val velocityTrash = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "Velocity/.velocity_trash"
        )
        if ((velocityTrash.exists() || velocityTrash.mkdirs()) && velocityTrash.isDirectory && velocityTrash.canWrite()) {
            ensureNoMedia(velocityTrash)
            return velocityTrash
        }
        return null
    }

    private fun ensureNoMedia(dir: File) {
        val noMedia = File(dir, ".nomedia")
        if (!noMedia.exists()) {
            runCatching { noMedia.createNewFile() }
        }
    }

    private fun targetTrashDirFor(sourceFile: File): File {
        @Suppress("DEPRECATION")
        val extRoot = runCatching { Environment.getExternalStorageDirectory().canonicalPath }.getOrNull()
        val srcCanon = runCatching { sourceFile.canonicalPath }.getOrNull() ?: sourceFile.absolutePath
        if (extRoot != null && srcCanon.startsWith(extRoot)) {
            sharedExternalTrashDir()?.let { return it }
        }
        return internalTrashDir
    }

    private fun payloadFileFor(entry: TrashEntry): File {
        entry.trashedDirPath?.let { dirPath ->
            val explicit = File(dirPath, entry.trashedFileName)
            if (explicit.exists()) return explicit
        }
        sharedExternalTrashDir()?.let { extDir ->
            val extCandidate = File(extDir, entry.trashedFileName)
            if (extCandidate.exists()) return extCandidate
        }
        return File(internalTrashDir, entry.trashedFileName)
    }

    private val indexFile: File
        get() = File(internalTrashDir, "trash_index.json")

    private val lock = Any()

    suspend fun listEntries(): List<TrashEntry> = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val cleaned = purgeExpiredLocked(
                entries = readIndexLocked(),
                trashDir = internalTrashDir,
                nowMillis = System.currentTimeMillis(),
                extraTrashDirs = listOfNotNull(sharedExternalTrashDir())
            )
            writeIndexLocked(cleaned)
            cleaned.sortedByDescending { it.deletedAtMillis }
        }
    }

    suspend fun moveLocalToTrash(
        file: File,
        notifyStorage: Boolean = true,
        originalContentUriOverride: String? = null
    ): Result<TrashEntry> = withContext(Dispatchers.IO) {
        runCatching {
            require(file.exists()) { "File not found: ${file.name}" }
            val id = UUID.randomUUID().toString()
            val safeName = sanitizeSegment(file.name)
            val trashedName = "${id.take(8)}_$safeName"
            val targetDir = targetTrashDirFor(file)
            val dest = File(targetDir, trashedName)
            val isDir = file.isDirectory
            val totalSize = if (isDir) estimateSizeBytes(file) else file.length()
            moveOrCopyDelete(file, dest)
            val entry = TrashEntry(
                id = id,
                originalName = file.name,
                originalPath = file.absolutePath,
                originalContentUri = originalContentUriOverride,
                sizeBytes = totalSize,
                isDirectory = isDir,
                deletedAtMillis = System.currentTimeMillis(),
                trashedFileName = trashedName,
                trashedDirPath = targetDir.absolutePath
            )
            synchronized(lock) {
                writeIndexLocked(readIndexLocked() + entry)
            }
            if (originalContentUriOverride == null) {
                runCatching { MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), null, null) }
            }
            if (notifyStorage) {
                storageExporter.notifyStorageChanged()
            }
            entry
        }
    }

    suspend fun moveUriToTrash(
        uriString: String?,
        displayNameHint: String? = null,
        notifyStorage: Boolean = true
    ): Result<TrashEntry> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(!uriString.isNullOrBlank()) { "Blank URI" }
                val uri = Uri.parse(uriString)
                if (uri.scheme == "file") {
                    val file = File(requireNotNull(uri.path) { "Missing file path" })
                    return@withContext moveLocalToTrash(file, notifyStorage = notifyStorage)
                }

                // Fast path: MediaStore rows backed by a directly writable file on shared storage move in O(1) via renameTo
                if (uri.scheme == "content" && uri.authority == MediaStore.AUTHORITY) {
                    val localFile = resolveMediaStoreLocalFile(uri)
                    if (localFile != null && localFile.exists() && localFile.canWrite()) {
                        val entry = moveLocalToTrash(
                            file = localFile,
                            notifyStorage = false,
                            originalContentUriOverride = uriString
                        ).getOrThrow()
                        runCatching { context.contentResolver.delete(uri, null, null) }
                        if (notifyStorage) {
                            storageExporter.notifyStorageChanged()
                        }
                        return@withContext Result.success(entry)
                    }
                }

                val doc = DocumentFile.fromSingleUri(context, uri)
                val resolvedName = displayNameHint?.takeIf { it.isNotBlank() }
                    ?: doc?.name?.takeIf { it.isNotBlank() }
                    ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                    ?: "item.bin"
                val id = UUID.randomUUID().toString()
                val trashedName = "${id.take(8)}_${sanitizeSegment(resolvedName)}"
                val targetDir = sharedExternalTrashDir() ?: internalTrashDir
                val dest = File(targetDir, trashedName)
                val isDir = doc?.isDirectory == true

                if (isDir) {
                    val treeDoc = DocumentFile.fromTreeUri(context, uri) ?: doc
                    if (treeDoc != null && treeDoc.isDirectory) {
                        dest.mkdirs()
                        copyDocumentTree(treeDoc, dest)
                    }
                } else {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(dest).use { out -> input.copyTo(out, 256 * 1024) }
                    } ?: error("Unable to read item for Trash")
                }

                val size = if (isDir) estimateSizeBytes(dest) else dest.length()
                val deleted = storageExporter.deleteDownloadedFile(uriString)
                if (!deleted) {
                    dest.deleteRecursively()
                    error("Unable to delete original item")
                }

                val entry = TrashEntry(
                    id = id,
                    originalName = resolvedName,
                    originalContentUri = uriString,
                    sizeBytes = size,
                    isDirectory = isDir,
                    deletedAtMillis = System.currentTimeMillis(),
                    trashedFileName = trashedName,
                    trashedDirPath = targetDir.absolutePath
                )
                synchronized(lock) {
                    writeIndexLocked(readIndexLocked() + entry)
                }
                if (notifyStorage) {
                    storageExporter.notifyStorageChanged()
                }
                entry
            }
        }

    private fun resolveMediaStoreLocalFile(uri: Uri): File? {
        val dataPath = runCatching {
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
        return dataPath?.takeIf { it.isNotBlank() }?.let { File(it) }
    }

    suspend fun restore(entryId: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val entry = synchronized(lock) {
                readIndexLocked().firstOrNull { it.id == entryId }
            } ?: error("Trash item not found")
            val trashedFile = payloadFileFor(entry)
            if (!trashedFile.exists()) {
                synchronized(lock) {
                    writeIndexLocked(readIndexLocked().filterNot { it.id == entryId })
                }
                error("Trashed data missing from storage")
            }

            val restoredLabel: String = when {
                !entry.originalPath.isNullOrBlank() -> {
                    val targetOriginal = File(entry.originalPath)
                    val parent = targetOriginal.parentFile
                    if (parent != null && (parent.exists() || parent.mkdirs()) && parent.canWrite()) {
                        val uniqueTarget = uniqueTargetFile(parent, entry.originalName)
                        moveOrCopyDelete(trashedFile, uniqueTarget)
                        runCatching {
                            MediaScannerConnection.scanFile(
                                context,
                                arrayOf(uniqueTarget.absolutePath),
                                null,
                                null
                            )
                        }
                        uniqueTarget.absolutePath
                    } else {
                        exportRestoredToVelocity(trashedFile, entry)
                    }
                }
                else -> exportRestoredToVelocity(trashedFile, entry)
            }

            synchronized(lock) {
                writeIndexLocked(readIndexLocked().filterNot { it.id == entryId })
            }
            storageExporter.notifyStorageChanged()
            restoredLabel
        }
    }

    suspend fun deletePermanently(entryId: String): Boolean = withContext(Dispatchers.IO) {
        val removed = synchronized(lock) {
            val current = readIndexLocked()
            val target = current.firstOrNull { it.id == entryId } ?: return@synchronized false
            payloadFileFor(target).deleteRecursively()
            writeIndexLocked(current.filterNot { it.id == entryId })
            true
        }
        removed
    }

    suspend fun emptyTrash(): Int = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val current = readIndexLocked()
            current.forEach { payloadFileFor(it).deleteRecursively() }
            writeIndexLocked(emptyList())
            current.size
        }
    }

    private suspend fun exportRestoredToVelocity(trashedFile: File, entry: TrashEntry): String {
        val safUri = settingsRepository.settings.first().safTreeUri
        if (trashedFile.isDirectory) {
            val files = trashedFile.walkTopDown().filter { it.isFile }.toList()
            val res = storageExporter.exportMultipleToDestination(
                stagingFiles = files,
                stagingRoot = trashedFile,
                folderName = entry.originalName,
                safTreeUri = safUri
            )
            trashedFile.deleteRecursively()
            return res.getOrThrow()
        }
        val exported = storageExporter.exportToDestination(
            stagingFile = trashedFile,
            displayName = entry.originalName,
            safTreeUri = safUri
        ).getOrThrow()
        trashedFile.deleteRecursively()
        return exported
    }

    private fun copyDocumentTree(sourceDir: DocumentFile, destDir: File) {
        for (child in sourceDir.listFiles()) {
            val name = sanitizeSegment(child.name ?: "item")
            val target = File(destDir, name)
            if (child.isDirectory) {
                target.mkdirs()
                copyDocumentTree(child, target)
            } else {
                context.contentResolver.openInputStream(child.uri)?.use { input ->
                    FileOutputStream(target).use { out -> input.copyTo(out, 64 * 1024) }
                }
            }
        }
    }

    private fun readIndexLocked(): List<TrashEntry> = decodeIndex(
        if (indexFile.exists()) runCatching { indexFile.readText() }.getOrNull() else null
    )

    private fun writeIndexLocked(entries: List<TrashEntry>) {
        val dir = internalTrashDir
        val tmp = File(dir, "trash_index.json.tmp")
        tmp.writeText(encodeIndex(entries))
        if (!tmp.renameTo(indexFile)) {
            indexFile.writeText(encodeIndex(entries))
            tmp.delete()
        }
    }

    companion object {
        internal const val RETENTION_MS = 30L * 24L * 60L * 60L * 1000L
        private val json = Json { ignoreUnknownKeys = true }

        internal fun encodeIndex(entries: List<TrashEntry>): String = json.encodeToString(entries)

        internal fun decodeIndex(raw: String?): List<TrashEntry> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching { json.decodeFromString<List<TrashEntry>>(raw) }.getOrDefault(emptyList())
        }

        internal fun resolvePayloadFile(
            entry: TrashEntry,
            trashDir: File,
            extraTrashDirs: List<File> = emptyList()
        ): File? {
            entry.trashedDirPath?.let { explicitDir ->
                val f = File(explicitDir, entry.trashedFileName)
                if (f.exists()) return f
            }
            val direct = File(trashDir, entry.trashedFileName)
            if (direct.exists()) return direct
            for (extra in extraTrashDirs) {
                val cand = File(extra, entry.trashedFileName)
                if (cand.exists()) return cand
            }
            return null
        }

        internal fun purgeExpiredLocked(
            entries: List<TrashEntry>,
            trashDir: File,
            nowMillis: Long,
            extraTrashDirs: List<File> = emptyList()
        ): List<TrashEntry> {
            val kept = mutableListOf<TrashEntry>()
            for (entry in entries) {
                val expired = (nowMillis - entry.deletedAtMillis) > RETENTION_MS
                val payload = resolvePayloadFile(entry, trashDir, extraTrashDirs)
                if (expired || payload == null) {
                    payload?.let { runCatching { it.deleteRecursively() } }
                } else {
                    kept += entry
                }
            }
            return kept
        }

        internal fun sanitizeSegment(raw: String): String =
            raw.replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_").trim().ifBlank { "item" }

        internal fun uniqueTargetFile(parentDir: File, name: String): File {
            val direct = File(parentDir, name)
            if (!direct.exists()) return direct
            val dot = name.lastIndexOf('.')
            val base = if (dot > 0) name.substring(0, dot) else name
            val ext = if (dot > 0) name.substring(dot) else ""
            for (i in 1..500) {
                val candidate = File(parentDir, "$base ($i)$ext")
                if (!candidate.exists()) return candidate
            }
            return File(parentDir, "${base}_${System.currentTimeMillis()}$ext")
        }

        internal fun moveOrCopyDelete(src: File, dst: File) {
            dst.parentFile?.mkdirs()
            if (src.renameTo(dst)) return
            if (src.isDirectory) {
                src.copyRecursively(dst, overwrite = true)
                src.deleteRecursively()
            } else {
                src.inputStream().use { input ->
                    FileOutputStream(dst).use { out -> input.copyTo(out, 256 * 1024) }
                }
                src.delete()
            }
        }

        internal fun estimateSizeBytes(file: File, maxEntries: Int = 512): Long {
            if (!file.exists()) return 0L
            if (file.isFile) return file.length()
            var total = 0L
            var seen = 0
            for (child in file.walkTopDown().maxDepth(4)) {
                if (seen >= maxEntries) break
                if (child.isFile) {
                    total += child.length()
                }
                seen++
            }
            return total
        }

        internal fun computeSizeBytes(file: File): Long {
            if (!file.exists()) return 0L
            if (file.isFile) return file.length()
            return file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
    }
}

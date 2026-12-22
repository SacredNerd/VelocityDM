package com.velocitydm.feature.filemanager.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import com.velocitydm.core.storage.db.DownloadEntity
import com.velocitydm.core.storage.model.DownloadStatus
import com.velocitydm.core.storage.prefs.FileSortMode
import com.velocitydm.core.storage.prefs.VelocitySettings
import com.velocitydm.feature.filemanager.model.FileCategory
import com.velocitydm.feature.filemanager.model.FileNodeLocation
import com.velocitydm.feature.filemanager.model.TreeNode
import com.velocitydm.feature.filemanager.model.TreeRootKind
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

@Singleton
class FileTreeRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val fileOperationsRepository: FileOperationsRepository
) {
    fun hasAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun getInternalStorageRootPath(): String = Environment.getExternalStorageDirectory().absolutePath

    fun getDefaultVelocityPath(): String = fileOperationsRepository.getDefaultVelocityDownloadsDir().absolutePath

    fun parentDirOf(currentPath: String?): String? {
        val internalRoot = getInternalStorageRootPath().trimEnd('/')
        val effective = (currentPath ?: getDefaultVelocityPath()).trimEnd('/')
        if (effective == internalRoot || effective.isEmpty()) return null
        val parent = File(effective).parentFile?.absolutePath ?: return null
        return if (parent.length < internalRoot.length) internalRoot else parent
    }

    fun canGoUp(currentPath: String?): Boolean = parentDirOf(currentPath) != null

    fun displayTitleFor(currentPath: String?, settings: VelocitySettings): String {
        if (currentPath == null) {
            return if (!settings.safTreeUri.isNullOrBlank()) "Velocity Downloads (SAF)" else "Download/Velocity"
        }
        val internalRoot = getInternalStorageRootPath().trimEnd('/')
        val clean = currentPath.trimEnd('/')
        return when (clean) {
            internalRoot -> "Internal Storage"
            else -> clean.removePrefix("$internalRoot/").ifEmpty { "Internal Storage" }
        }
    }

    suspend fun loadRootEntries(
        currentDirPath: String?,
        settings: VelocitySettings,
        downloads: List<DownloadEntity>
    ): Result<List<TreeNode>> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = if (currentDirPath == null) {
                loadVelocityDownloadsEntries(settings, downloads)
            } else if (!hasAllFilesAccess()) {
                listOf(
                    TreeNode(
                        id = "perm_gate:$currentDirPath",
                        parentId = null,
                        name = "Grant All Files Access",
                        subtitle = "Required on Android 11+ to browse $currentDirPath",
                        depth = 0,
                        isDirectory = false,
                        isExpandable = false,
                        category = FileCategory.FOLDER,
                        location = FileNodeLocation.PermissionGate(TreeRootKind.INTERNAL_STORAGE),
                        rootKind = TreeRootKind.INTERNAL_STORAGE
                    )
                )
            } else {
                loadLocalDirChildren(
                    parentId = null,
                    parentDepth = -1,
                    dir = File(currentDirPath),
                    rootKind = TreeRootKind.INTERNAL_STORAGE,
                    settings = settings
                )
            }

            val filtered = raw.filter { node ->
                settings.showHiddenFiles || !node.isHidden || node.location is FileNodeLocation.PermissionGate
            }
            sortNodes(filtered, settings.fileSortMode, settings.fileSortAscending)
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun loadChildren(
        parent: TreeNode,
        settings: VelocitySettings,
        archivePasswords: Map<String, String>
    ): Result<List<TreeNode>> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = when (val loc = parent.location) {
                is FileNodeLocation.ArchiveEntry -> {
                    loadArchiveChildren(parent, loc, settings, archivePasswords)
                }
                is FileNodeLocation.LocalFile -> {
                    val file = loc.asFile()
                    if (file.isDirectory) {
                        loadLocalDirChildren(
                            parentId = parent.id,
                            parentDepth = parent.depth,
                            dir = file,
                            rootKind = parent.rootKind,
                            settings = settings
                        )
                    } else if (FileTypeClassifier.isExpandableArchive(file.name)) {
                        loadArchiveChildren(
                            parent,
                            FileNodeLocation.ArchiveEntry(loc, parent.name, "", true),
                            settings,
                            archivePasswords
                        )
                    } else emptyList()
                }
                is FileNodeLocation.SafNode -> {
                    if (parent.isDirectory) {
                        loadSafDirChildren(
                            parentId = parent.id,
                            parentDepth = parent.depth,
                            safNode = loc,
                            rootKind = parent.rootKind,
                            settings = settings
                        )
                    } else if (FileTypeClassifier.isExpandableArchive(parent.name)) {
                        loadArchiveChildren(
                            parent,
                            FileNodeLocation.ArchiveEntry(loc, parent.name, "", true),
                            settings,
                            archivePasswords
                        )
                    } else emptyList()
                }
                is FileNodeLocation.MediaStoreItem -> {
                    if (FileTypeClassifier.isExpandableArchive(parent.name)) {
                        loadArchiveChildren(
                            parent,
                            FileNodeLocation.ArchiveEntry(loc, parent.name, "", true),
                            settings,
                            archivePasswords
                        )
                    } else emptyList()
                }
                else -> emptyList()
            }

            val filtered = raw.filter { settings.showHiddenFiles || !it.isHidden }
            sortNodes(filtered, settings.fileSortMode, settings.fileSortAscending)
        }.onFailure { if (it is CancellationException) throw it }
    }

    private fun loadVelocityDownloadsEntries(
        settings: VelocitySettings,
        downloads: List<DownloadEntity>
    ): List<TreeNode> {
        val result = linkedMapOf<String, TreeNode>()

        // 1. Custom SAF folder if selected in Settings
        val safUri = settings.safTreeUri
        if (!safUri.isNullOrBlank()) {
            val tree = runCatching { DocumentFile.fromTreeUri(context, Uri.parse(safUri)) }.getOrNull()
            if (tree != null && tree.exists()) {
                for (child in loadSafDirChildren(
                    parentId = null,
                    parentDepth = -1,
                    safNode = FileNodeLocation.SafNode(safUri, tree.uri.toString(), ""),
                    rootKind = TreeRootKind.VELOCITY_DOWNLOADS,
                    settings = settings
                )) {
                    result[child.name.lowercase()] = child
                }
            }
        }

        // 2. Physical Download/Velocity directory if directly readable
        val velocityDir = fileOperationsRepository.getDefaultVelocityDownloadsDir()
        if (velocityDir.exists() && velocityDir.isDirectory && velocityDir.canRead()) {
            for (child in loadLocalDirChildren(
                parentId = null,
                parentDepth = -1,
                dir = velocityDir,
                rootKind = TreeRootKind.VELOCITY_DOWNLOADS,
                settings = settings
            )) {
                result.putIfAbsent(child.name.lowercase(), child)
            }
        }

        // 3. MediaStore Downloads in Download/Velocity (works without MANAGE_EXTERNAL_STORAGE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            for (child in queryMediaStoreVelocityDownloads()) {
                result.putIfAbsent(child.name.lowercase(), child)
            }
        }

        // 4. Completed Room DownloadEntity fallback items not yet surfaced (skip if deleted or in a subfolder)
        val completed = downloads.filter { it.status == DownloadStatus.COMPLETED && !it.finalUri.isNullOrBlank() }
        for (entity in completed) {
            val nameKey = entity.fileName.lowercase()
            if (result.containsKey(nameKey)) continue
            val uriStr = entity.finalUri ?: continue
            val parsed = runCatching { Uri.parse(uriStr) }.getOrNull() ?: continue
            if (isLocatedInsideSubfolder(parsed, uriStr, settings, result.keys)) continue
            if (parsed.scheme == "file") {
                val f = parsed.path?.let { File(it) }
                if (f != null && f.exists()) {
                    result[nameKey] = localFileToNode(null, -1, f, TreeRootKind.VELOCITY_DOWNLOADS)
                }
                continue
            }
            val doc = runCatching { DocumentFile.fromSingleUri(context, parsed) }.getOrNull()
            val exists = if (doc != null) {
                doc.exists()
            } else {
                contentUriExists(parsed)
            }
            if (!exists) continue
            val isDir = if (doc != null) {
                doc.isDirectory
            } else {
                uriStr.contains("/tree/") && !uriStr.contains("/document/")
            }
            val cat = FileTypeClassifier.classify(entity.fileName, isDir)
            val isArch = !isDir && FileTypeClassifier.isExpandableArchive(entity.fileName)
            val location: FileNodeLocation = if (isDir && parsed.toString().contains("/tree/")) {
                FileNodeLocation.SafNode(uriStr, uriStr, entity.fileName)
            } else {
                FileNodeLocation.MediaStoreItem(uriStr, entity.fileName, entity.id)
            }
            result[nameKey] = TreeNode(
                id = "vel/entity/${entity.id}",
                parentId = null,
                name = entity.fileName,
                subtitle = null,
                depth = 0,
                isDirectory = isDir,
                isExpandable = isDir || isArch,
                isHidden = entity.fileName.startsWith('.'),
                sizeBytes = maxOf(entity.totalBytes, entity.downloadedBytes),
                lastModifiedMillis = entity.createdAt,
                mimeType = FileTypeClassifier.guessMimeType(entity.fileName),
                category = cat,
                location = location,
                rootKind = TreeRootKind.VELOCITY_DOWNLOADS
            )
        }

        if (result.isEmpty()) {
            return listOf(
                TreeNode(
                    id = "vel/empty",
                    parentId = null,
                    name = "No downloaded files yet",
                    subtitle = "Completed downloads will appear here",
                    depth = 0,
                    isDirectory = false,
                    isExpandable = false,
                    category = FileCategory.TEXT,
                    location = FileNodeLocation.EmptyNotice("No downloaded files yet"),
                    rootKind = TreeRootKind.VELOCITY_DOWNLOADS
                )
            )
        }
        return result.values.toList()
    }

    private fun isLocatedInsideSubfolder(
        parsed: Uri,
        uriStr: String,
        settings: VelocitySettings,
        rootKeys: Set<String>
    ): Boolean {
        val velDir = fileOperationsRepository.getDefaultVelocityDownloadsDir()
        if (parsed.scheme == "file") {
            val f = parsed.path?.let { File(it) } ?: return false
            val velCanonical = runCatching { velDir.canonicalPath }.getOrNull() ?: return false
            val parentCanonical = runCatching { f.parentFile?.canonicalPath }.getOrNull() ?: return false
            return !parentCanonical.equals(velCanonical, ignoreCase = true)
        }

        if (uriStr.contains("primary%3ADownload%2FVelocity%2F")) {
            val tail = uriStr.substringAfter("primary%3ADownload%2FVelocity%2F")
            val firstSegment = Uri.decode(tail).substringBefore('/').lowercase()
            if (firstSegment.isNotBlank() && firstSegment in rootKeys) {
                return true
            }
        }

        if (parsed.scheme == "content" && parsed.authority == "media" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val inSubdir = runCatching {
                context.contentResolver.query(
                    parsed,
                    arrayOf(MediaStore.Downloads.RELATIVE_PATH),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val rel = cursor.getString(0).orEmpty().trimEnd('/')
                        rel.startsWith("Download/Velocity/", ignoreCase = true)
                    } else {
                        false
                    }
                } ?: false
            }.getOrDefault(false)
            if (inSubdir) return true
        }

        val safUri = settings.safTreeUri
        if (!safUri.isNullOrBlank() && uriStr.contains("/tree/")) {
            val isInsideSafSub = runCatching {
                val treeDocId = android.provider.DocumentsContract.getTreeDocumentId(Uri.parse(safUri))
                val docId = android.provider.DocumentsContract.getDocumentId(parsed)
                val rel = docId.removePrefix(treeDocId).trimStart('/')
                rel.contains('/')
            }.getOrDefault(false)
            if (isInsideSafSub) return true
        }

        return false
    }

    private fun queryMediaStoreVelocityDownloads(): List<TreeNode> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        val prefixFilter = "Download/Velocity"
        val nodes = mutableListOf<TreeNode>()
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.SIZE,
            MediaStore.Downloads.DATE_MODIFIED,
            MediaStore.Downloads.MIME_TYPE,
            MediaStore.Downloads.RELATIVE_PATH
        )
        runCatching {
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.Downloads.RELATIVE_PATH} LIKE ?",
                arrayOf("$prefixFilter%"),
                "${MediaStore.Downloads.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.SIZE)
                val modCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DATE_MODIFIED)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.MIME_TYPE)
                val relCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.RELATIVE_PATH)

                val subfolderNames = linkedSetOf<String>()
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: continue
                    val size = cursor.getLong(sizeCol)
                    val mod = cursor.getLong(modCol) * 1000L
                    val mime = cursor.getString(mimeCol) ?: FileTypeClassifier.guessMimeType(name)
                    val rel = cursor.getString(relCol).orEmpty().trimEnd('/')
                    if (!rel.equals(prefixFilter, ignoreCase = true) &&
                        !rel.startsWith("$prefixFilter/", ignoreCase = true)
                    ) {
                        continue
                    }

                    if (rel.length > prefixFilter.length) {
                        val sub = rel.substring(prefixFilter.length + 1).substringBefore('/')
                        if (sub.isNotBlank() && subfolderNames.add(sub)) {
                            val dirOnDisk = File(
                                fileOperationsRepository.getDefaultVelocityDownloadsDir(),
                                sub
                            )
                            if (dirOnDisk.exists() && dirOnDisk.isDirectory) {
                                nodes.add(localFileToNode(null, -1, dirOnDisk, TreeRootKind.VELOCITY_DOWNLOADS))
                            }
                        }
                        continue
                    }

                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        id
                    )
                    if (!contentUriExists(contentUri)) continue
                    val diskRootFile = File(fileOperationsRepository.getDefaultVelocityDownloadsDir(), name)
                    if (diskRootFile.exists() && diskRootFile.isDirectory) continue
                    val isArch = FileTypeClassifier.isExpandableArchive(name)
                    val cat = FileTypeClassifier.classify(name, isDirectory = false, mimeHint = mime)
                    val mediaLoc = FileNodeLocation.MediaStoreItem(
                        contentUri.toString(),
                        if (rel.isEmpty()) name else "$rel/$name"
                    )
                    nodes.add(
                        TreeNode(
                            id = "vel/ms/$id",
                            parentId = null,
                            name = name,
                            depth = 0,
                            isDirectory = false,
                            isExpandable = isArch,
                            isHidden = name.startsWith('.'),
                            sizeBytes = size,
                            lastModifiedMillis = mod,
                            mimeType = mime,
                            category = cat,
                            location = mediaLoc,
                            rootKind = TreeRootKind.VELOCITY_DOWNLOADS
                        )
                    )
                }
            }
        }
        return nodes
    }

    private fun contentUriExists(uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        }.getOrDefault(false)
    }

    private fun loadLocalDirChildren(
        parentId: String?,
        parentDepth: Int,
        dir: File,
        rootKind: TreeRootKind,
        settings: VelocitySettings
    ): List<TreeNode> {
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        val children = dir.listFiles() ?: return emptyList()
        return children
            .filterNot { it.name == ".velocity_trash" }
            .map { file ->
                localFileToNode(parentId, parentDepth, file, rootKind)
            }
            .filter { settings.showHiddenFiles || !it.isHidden }
    }

    private data class FolderStats(
        val totalBytes: Long,
        val directDirs: Int,
        val totalFiles: Int
    )

    private fun computeFolderStats(dir: File): FolderStats {
        var bytes = 0L
        var directDirs = 0
        var filesCount = 0
        var visited = 0
        val visitedCanons = HashSet<String>()
        val maxEntries = 2000

        fun walk(current: File, depth: Int) {
            if (visited >= maxEntries || depth > 4) return
            val canon = runCatching { current.canonicalPath }.getOrNull() ?: return
            if (!visitedCanons.add(canon)) return
            val list = current.listFiles() ?: return
            for (child in list) {
                visited++
                if (visited > maxEntries) break
                if (child.isDirectory) {
                    if (depth == 0) directDirs++
                    walk(child, depth + 1)
                } else {
                    filesCount++
                    bytes += child.length().coerceAtLeast(0L)
                }
            }
        }
        walk(dir, 0)
        return FolderStats(totalBytes = bytes, directDirs = directDirs, totalFiles = filesCount)
    }

    private fun localFileToNode(
        parentId: String?,
        parentDepth: Int,
        file: File,
        rootKind: TreeRootKind
    ): TreeNode {
        val isDir = file.isDirectory
        val isArch = !isDir && FileTypeClassifier.isExpandableArchive(file.name)
        val cat = FileTypeClassifier.classify(file.name, isDir)
        val idPrefix = if (parentId != null) "$parentId/" else ""
        val stats = if (isDir) computeFolderStats(file) else null
        return TreeNode(
            id = "${idPrefix}local:${file.absolutePath}",
            parentId = parentId,
            name = file.name,
            depth = parentDepth + 1,
            isDirectory = isDir,
            isExpandable = isDir || isArch,
            isHidden = file.isHidden || file.name.startsWith('.'),
            sizeBytes = stats?.totalBytes ?: file.length(),
            lastModifiedMillis = file.lastModified(),
            childFolderCount = stats?.directDirs,
            childFileCount = stats?.totalFiles,
            mimeType = if (isDir) "resource/folder" else FileTypeClassifier.guessMimeType(file.name),
            category = cat,
            location = FileNodeLocation.LocalFile(file.absolutePath),
            rootKind = rootKind
        )
    }

    private fun loadSafDirChildren(
        parentId: String?,
        parentDepth: Int,
        safNode: FileNodeLocation.SafNode,
        rootKind: TreeRootKind,
        settings: VelocitySettings
    ): List<TreeNode> {
        val doc = DocumentFile.fromTreeUri(context, Uri.parse(safNode.documentUri))
            ?: DocumentFile.fromSingleUri(context, Uri.parse(safNode.documentUri))
            ?: return emptyList()
        val list = doc.listFiles()
        val idPrefix = if (parentId != null) "$parentId/" else ""
        return list.mapNotNull { child ->
            val name = child.name ?: return@mapNotNull null
            val isDir = child.isDirectory
            val isArch = !isDir && FileTypeClassifier.isExpandableArchive(name)
            val cat = FileTypeClassifier.classify(name, isDir, child.type)
            val rel = if (safNode.relativePath.isEmpty()) name else "${safNode.relativePath}/$name"
            TreeNode(
                id = "${idPrefix}saf:${child.uri}",
                parentId = parentId,
                name = name,
                depth = parentDepth + 1,
                isDirectory = isDir,
                isExpandable = isDir || isArch,
                isHidden = name.startsWith('.'),
                sizeBytes = if (isDir) -1L else child.length(),
                lastModifiedMillis = child.lastModified(),
                mimeType = child.type ?: FileTypeClassifier.guessMimeType(name),
                category = cat,
                location = FileNodeLocation.SafNode(
                    treeUri = safNode.treeUri,
                    documentUri = child.uri.toString(),
                    relativePath = rel
                ),
                rootKind = rootKind
            )
        }.filter { settings.showHiddenFiles || !it.isHidden }
    }

    private suspend fun loadArchiveChildren(
        parent: TreeNode,
        loc: FileNodeLocation.ArchiveEntry,
        settings: VelocitySettings,
        archivePasswords: Map<String, String>
    ): List<TreeNode> {
        val archiveFile = fileOperationsRepository.resolveArchiveFile(loc.archiveLocation, loc.archiveName)
        val pw = loc.password ?: archivePasswords[archiveRootKey(loc.archiveLocation)]
        val children = ArchiveBrowserHelper.listChildren(
            archiveFile = archiveFile,
            archiveName = loc.archiveName,
            parentDir = loc.entryPath,
            password = pw
        ).getOrThrow()

        val nodes = children.map { entry ->
            val cat = FileTypeClassifier.classify(entry.name, entry.isDirectory)
            val isNestedZip = !entry.isDirectory && FileTypeClassifier.isExpandableArchive(entry.name)
            TreeNode(
                id = "${parent.id}!/entry:${entry.fullEntryPath}",
                parentId = parent.id,
                name = entry.name,
                subtitle = if (entry.isEncrypted) "Encrypted entry" else null,
                depth = parent.depth + 1,
                isDirectory = entry.isDirectory,
                isExpandable = entry.isDirectory || isNestedZip,
                isHidden = entry.name.startsWith('.'),
                sizeBytes = if (entry.isDirectory) -1L else entry.sizeBytes,
                lastModifiedMillis = entry.lastModifiedMillis,
                mimeType = if (entry.isDirectory) "resource/folder" else FileTypeClassifier.guessMimeType(entry.name),
                category = cat,
                location = FileNodeLocation.ArchiveEntry(
                    archiveLocation = loc.archiveLocation,
                    archiveName = loc.archiveName,
                    entryPath = entry.fullEntryPath,
                    isDirectory = entry.isDirectory,
                    password = pw
                ),
                rootKind = parent.rootKind
            )
        }
        return sortNodes(
            nodes.filter { settings.showHiddenFiles || !it.isHidden },
            settings.fileSortMode,
            settings.fileSortAscending
        )
    }

    suspend fun searchInTree(
        rootLocation: FileNodeLocation,
        rootKind: TreeRootKind,
        query: String,
        showHidden: Boolean,
        maxResults: Int = 200
    ): List<TreeNode> = withContext(Dispatchers.IO) {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return@withContext emptyList()
        val results = mutableListOf<TreeNode>()

        when (rootLocation) {
            is FileNodeLocation.LocalFile -> {
                val base = rootLocation.asFile()
                if (base.exists() && base.isDirectory) {
                    val visitedDirs = HashSet<String>()
                    val queue = ArrayDeque<File>()
                    runCatching { base.canonicalPath }.getOrNull()?.let { visitedDirs.add(it) }
                    queue.add(base)
                    while (queue.isNotEmpty() && results.size < maxResults) {
                        coroutineContext.ensureActive()
                        val cur = queue.removeFirst()
                        val children = cur.listFiles() ?: continue
                        for (child in children) {
                            coroutineContext.ensureActive()
                            if (!showHidden && (child.isHidden || child.name.startsWith('.'))) continue
                            if (child.name.lowercase().contains(needle)) {
                                val isDir = child.isDirectory
                                results.add(
                                    TreeNode(
                                        id = "search:local:${child.absolutePath}",
                                        parentId = null,
                                        name = child.name,
                                        subtitle = child.parentFile?.absolutePath,
                                        depth = 0,
                                        isDirectory = isDir,
                                        isExpandable = false,
                                        sizeBytes = if (isDir) -1L else child.length(),
                                        lastModifiedMillis = child.lastModified(),
                                        mimeType = if (isDir) "resource/folder" else FileTypeClassifier.guessMimeType(child.name),
                                        category = FileTypeClassifier.classify(child.name, isDir),
                                        location = FileNodeLocation.LocalFile(child.absolutePath),
                                        rootKind = rootKind,
                                        isLastSibling = false
                                    )
                                )
                                if (results.size >= maxResults) break
                            }
                            if (child.isDirectory) {
                                val canon = runCatching { child.canonicalPath }.getOrNull()
                                if (canon != null && visitedDirs.add(canon)) {
                                    queue.add(child)
                                }
                            }
                        }
                    }
                }
            }
            else -> Unit
        }
        results
    }

    fun flattenTree(
        roots: List<TreeNode>,
        childrenByParentId: Map<String, List<TreeNode>>,
        expandedIds: Set<String>,
        loadingIds: Set<String>,
        activeFocusId: String?
    ): List<TreeNode> = TreeHierarchyUtils.flattenTree(
        roots = roots,
        childrenByParentId = childrenByParentId,
        expandedIds = expandedIds,
        loadingIds = loadingIds,
        activeFocusId = activeFocusId
    )

    fun sortNodes(
        nodes: List<TreeNode>,
        sortMode: FileSortMode,
        ascending: Boolean
    ): List<TreeNode> = TreeHierarchyUtils.sortNodes(nodes, sortMode, ascending)

    fun archiveRootKey(location: FileNodeLocation): String = when (location) {
        is FileNodeLocation.LocalFile -> "local:${location.path}"
        is FileNodeLocation.MediaStoreItem -> "ms:${location.contentUri}"
        is FileNodeLocation.SafNode -> "saf:${location.documentUri}"
        else -> location.toString()
    }
}

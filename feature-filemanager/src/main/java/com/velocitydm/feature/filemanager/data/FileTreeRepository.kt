package com.velocitydm.feature.filemanager.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import com.velocitydm.core.storage.db.DownloadEntity
import com.velocitydm.core.storage.export.SafDocumentUtils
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
            return when {
                !settings.safTreeUri.isNullOrBlank() -> "Velocity Downloads (SAF)"
                SafDocumentUtils.resolveDocumentInTrees(
                    context = context,
                    absolutePath = getDefaultVelocityPath(),
                    preferredTreeUri = settings.safTreeUri
                ) != null -> "Download/Velocity (SAF)"
                else -> "Download/Velocity"
            }
        }
        val internalRoot = getInternalStorageRootPath().trimEnd('/')
        val clean = currentPath.trimEnd('/')
        return when (clean) {
            internalRoot -> "Internal Storage"
            else -> clean.removePrefix("$internalRoot/").ifEmpty { "Internal Storage" }
        }
    }

    fun getGrantedSafTrees(settings: VelocitySettings): List<Uri> =
        SafDocumentUtils.getPersistedWritableTrees(context, settings.safTreeUri)

    fun resolveSafNodeForPath(path: String, settings: VelocitySettings): FileNodeLocation.SafNode? {
        val (treeUri, docUri) = SafDocumentUtils.resolveDocumentInTrees(
            context = context,
            absolutePath = path,
            preferredTreeUri = settings.safTreeUri
        ) ?: return null
        val treeRel = SafDocumentUtils.relativeSubpathForTree(treeUri)
        val extRoot = getInternalStorageRootPath().trimEnd('/')
        val cleanPath = path.trimEnd('/')
        val pathRel = if (cleanPath.startsWith("$extRoot/", ignoreCase = true)) {
            cleanPath.substring(extRoot.length + 1)
        } else ""
        val rel = when {
            treeRel.isEmpty() -> pathRel
            pathRel.equals(treeRel, ignoreCase = true) -> ""
            pathRel.startsWith("$treeRel/", ignoreCase = true) -> pathRel.substring(treeRel.length + 1)
            else -> ""
        }
        return FileNodeLocation.SafNode(
            treeUri = treeUri.toString(),
            documentUri = docUri.toString(),
            relativePath = rel
        )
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
                loadScopedInternalStorageEntries(currentDirPath, settings)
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

    private fun loadScopedInternalStorageEntries(
        currentDirPath: String,
        settings: VelocitySettings
    ): List<TreeNode> {
        val safPair = SafDocumentUtils.resolveDocumentInTrees(
            context = context,
            absolutePath = currentDirPath,
            preferredTreeUri = settings.safTreeUri
        )
        if (safPair != null) {
            val safNode = resolveSafNodeForPath(currentDirPath, settings)
                ?: FileNodeLocation.SafNode(
                    treeUri = safPair.first.toString(),
                    documentUri = safPair.second.toString(),
                    relativePath = ""
                )
            val children = loadSafDirChildren(
                parentId = null,
                parentDepth = -1,
                safNode = safNode,
                rootKind = TreeRootKind.INTERNAL_STORAGE,
                settings = settings
            )
            return if (children.isEmpty()) {
                listOf(
                    TreeNode(
                        id = "empty:$currentDirPath",
                        parentId = null,
                        name = "Folder is empty",
                        subtitle = currentDirPath,
                        depth = 0,
                        isDirectory = false,
                        isExpandable = false,
                        category = FileCategory.TEXT,
                        location = FileNodeLocation.EmptyNotice("Folder is empty"),
                        rootKind = TreeRootKind.INTERNAL_STORAGE
                    )
                )
            } else {
                children
            }
        }

        val items = mutableListOf<TreeNode>()
        val isAndroidRPlus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val grantedTrees = SafDocumentUtils.getPersistedWritableTrees(context, settings.safTreeUri)

        items.add(
            TreeNode(
                id = "perm_gate:$currentDirPath",
                parentId = null,
                name = if (isAndroidRPlus) {
                    if (grantedTrees.isEmpty()) "Grant Folder Access" else "Link Another Folder"
                } else {
                    "Grant Storage Permission"
                },
                subtitle = if (isAndroidRPlus) {
                    "Play Store uses Scoped Storage (SAF) instead of All Files Access. Tap to select a folder"
                } else {
                    "Required on Android to browse $currentDirPath"
                },
                depth = 0,
                isDirectory = false,
                isExpandable = false,
                category = FileCategory.FOLDER,
                location = FileNodeLocation.PermissionGate(TreeRootKind.INTERNAL_STORAGE),
                rootKind = TreeRootKind.INTERNAL_STORAGE
            )
        )

        val internalRoot = getInternalStorageRootPath().trimEnd('/')
        val cleanCurrent = currentDirPath.trimEnd('/')
        val currentRel = if (cleanCurrent.equals(internalRoot, ignoreCase = true)) {
            ""
        } else if (cleanCurrent.startsWith("$internalRoot/", ignoreCase = true)) {
            cleanCurrent.substring(internalRoot.length + 1)
        } else {
            ""
        }

        val seenKeys = HashSet<String>()
        for (treeUri in grantedTrees) {
            val treeRel = SafDocumentUtils.relativeSubpathForTree(treeUri)
            val includeInCurrent = when {
                currentRel.isEmpty() -> true
                treeRel.startsWith("$currentRel/", ignoreCase = true) -> true
                else -> false
            }
            if (!includeInCurrent) continue

            val rootId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: continue
            val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
            val label = SafDocumentUtils.describeTreeUri(context, treeUri)
            val subLabel = if (treeRel.isNotBlank()) "Granted SAF • $treeRel" else "Granted SAF folder"
            seenKeys.add(label.lowercase())
            items.add(
                TreeNode(
                    id = "internal/saf:$treeUri",
                    parentId = null,
                    name = label,
                    subtitle = subLabel,
                    depth = 0,
                    isDirectory = true,
                    isExpandable = true,
                    isHidden = label.startsWith('.'),
                    mimeType = "resource/folder",
                    category = FileCategory.FOLDER,
                    location = FileNodeLocation.SafNode(
                        treeUri = treeUri.toString(),
                        documentUri = rootDocUri.toString(),
                        relativePath = ""
                    ),
                    rootKind = TreeRootKind.INTERNAL_STORAGE
                )
            )
        }

        val currentDir = File(currentDirPath)
        if (currentDir.exists() && currentDir.isDirectory && currentDir.canRead()) {
            for (localChild in loadLocalDirChildren(
                parentId = null,
                parentDepth = -1,
                dir = currentDir,
                rootKind = TreeRootKind.INTERNAL_STORAGE,
                settings = settings
            )) {
                if (seenKeys.add(localChild.name.lowercase())) {
                    items.add(localChild)
                }
            }
        }

        return items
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
                val parsedTree = Uri.parse(safUri)
                val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(parsedTree) }.getOrNull()
                val rootDocUri = if (!rootDocId.isNullOrBlank()) {
                    DocumentsContract.buildDocumentUriUsingTree(parsedTree, rootDocId)
                } else {
                    tree.uri
                }
                for (child in loadSafDirChildren(
                    parentId = null,
                    parentDepth = -1,
                    safNode = FileNodeLocation.SafNode(safUri, rootDocUri.toString(), ""),
                    rootKind = TreeRootKind.VELOCITY_DOWNLOADS,
                    settings = settings
                )) {
                    result[child.name.lowercase()] = child
                }
            }
        }

        // 2. Persisted writable SAF grant covering Download/Velocity (even if safTreeUri wasn't overridden in Settings)
        val velocityDir = fileOperationsRepository.getDefaultVelocityDownloadsDir()
        val velocitySafPair = SafDocumentUtils.resolveDocumentInTrees(
            context = context,
            absolutePath = velocityDir.absolutePath,
            preferredTreeUri = safUri
        )
        if (velocitySafPair != null) {
            val (velTreeUri, velDocUri) = velocitySafPair
            for (child in loadSafDirChildren(
                parentId = null,
                parentDepth = -1,
                safNode = FileNodeLocation.SafNode(velTreeUri.toString(), velDocUri.toString(), ""),
                rootKind = TreeRootKind.VELOCITY_DOWNLOADS,
                settings = settings
            )) {
                result.putIfAbsent(child.name.lowercase(), child)
            }
        }

        // 3. Physical Download/Velocity directory if directly readable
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

        // 4. MediaStore Downloads in Download/Velocity (works without MANAGE_EXTERNAL_STORAGE)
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

        val entries = result.values.toMutableList()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !hasAllFilesAccess() && velocitySafPair == null) {
            val hasUnwritableItems = entries.any { node ->
                when (val loc = node.location) {
                    is FileNodeLocation.LocalFile -> !loc.asFile().canWrite()
                    is FileNodeLocation.MediaStoreItem -> true
                    else -> false
                }
            }
            if (hasUnwritableItems) {
                entries.add(
                    0,
                    TreeNode(
                        id = "perm_gate:velocity",
                        parentId = null,
                        name = "Grant Folder Access (Download/Velocity)",
                        subtitle = "Tap & choose \"Use this folder\" to view and delete existing files/folders",
                        depth = 0,
                        isDirectory = false,
                        isExpandable = false,
                        category = FileCategory.FOLDER,
                        location = FileNodeLocation.PermissionGate(TreeRootKind.VELOCITY_DOWNLOADS),
                        rootKind = TreeRootKind.VELOCITY_DOWNLOADS
                    )
                )
            }
        }
        return entries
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
        val seenNames = HashSet<String>()
        val subfolderNames = linkedSetOf<String>()
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.RELATIVE_PATH
        )
        val collections = listOf(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "vid",
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to "aud",
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "img",
            MediaStore.Downloads.EXTERNAL_CONTENT_URI to "dl"
        )
        for ((collectionUri, tag) in collections) {
            runCatching {
                context.contentResolver.query(
                    collectionUri,
                    projection,
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                    arrayOf("$prefixFilter%"),
                    "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                    val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                    val modCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                    val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                    val relCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)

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
                                if (dirOnDisk.exists() && dirOnDisk.isDirectory && seenNames.add(sub.lowercase())) {
                                    nodes.add(localFileToNode(null, -1, dirOnDisk, TreeRootKind.VELOCITY_DOWNLOADS))
                                }
                            }
                            continue
                        }

                        if (!seenNames.add(name.lowercase())) continue
                        val contentUri = ContentUris.withAppendedId(collectionUri, id)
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
                                id = "vel/ms/$tag/$id",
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
        val safPair = SafDocumentUtils.resolveDocumentInTrees(
            context = context,
            absolutePath = dir.absolutePath,
            preferredTreeUri = settings.safTreeUri
        )
        if (safPair != null) {
            return loadSafDirChildren(
                parentId = parentId,
                parentDepth = parentDepth,
                safNode = FileNodeLocation.SafNode(
                    treeUri = safPair.first.toString(),
                    documentUri = safPair.second.toString(),
                    relativePath = dir.name
                ),
                rootKind = rootKind,
                settings = settings
            )
        }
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
        val treeUri = Uri.parse(safNode.treeUri)
        val parentDocUri = Uri.parse(safNode.documentUri)
        val children = SafDocumentUtils.queryChildDocuments(context, treeUri, parentDocUri)
        val idPrefix = if (parentId != null) "$parentId/" else ""
        return children
            .filterNot { it.displayName == ".velocity_trash" }
            .map { child ->
                val name = child.displayName
                val isDir = child.isDirectory
                val isArch = !isDir && FileTypeClassifier.isExpandableArchive(name)
                val cat = FileTypeClassifier.classify(name, isDir, child.mimeType)
                val rel = if (safNode.relativePath.isEmpty()) name else "${safNode.relativePath}/$name"
                TreeNode(
                    id = "${idPrefix}saf:${child.documentUri}",
                    parentId = parentId,
                    name = name,
                    depth = parentDepth + 1,
                    isDirectory = isDir,
                    isExpandable = isDir || isArch,
                    isHidden = name.startsWith('.'),
                    sizeBytes = child.sizeBytes,
                    lastModifiedMillis = child.lastModifiedMillis,
                    mimeType = if (isDir) "resource/folder" else (child.mimeType.ifBlank { FileTypeClassifier.guessMimeType(name) }),
                    category = cat,
                    location = FileNodeLocation.SafNode(
                        treeUri = safNode.treeUri,
                        documentUri = child.documentUri.toString(),
                        relativePath = rel
                    ),
                    rootKind = rootKind
                )
            }
            .filter { settings.showHiddenFiles || !it.isHidden }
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
            is FileNodeLocation.SafNode -> {
                val treeUri = Uri.parse(rootLocation.treeUri)
                val queue = ArrayDeque<Pair<Uri, String>>()
                queue.add(Uri.parse(rootLocation.documentUri) to rootLocation.relativePath)
                var visited = 0
                while (queue.isNotEmpty() && results.size < maxResults && visited < 4000) {
                    coroutineContext.ensureActive()
                    val (curUri, curRel) = queue.removeFirst()
                    for (child in SafDocumentUtils.queryChildDocuments(context, treeUri, curUri)) {
                        coroutineContext.ensureActive()
                        visited++
                        val name = child.displayName
                        if (name == ".velocity_trash") continue
                        if (!showHidden && name.startsWith('.')) continue
                        val rel = if (curRel.isBlank()) name else "$curRel/$name"
                        if (name.lowercase().contains(needle)) {
                            val isDir = child.isDirectory
                            results.add(
                                TreeNode(
                                    id = "search:saf:${child.documentUri}",
                                    parentId = null,
                                    name = name,
                                    subtitle = rel,
                                    depth = 0,
                                    isDirectory = isDir,
                                    isExpandable = false,
                                    isHidden = name.startsWith('.'),
                                    sizeBytes = child.sizeBytes,
                                    lastModifiedMillis = child.lastModifiedMillis,
                                    mimeType = if (isDir) "resource/folder" else (child.mimeType.ifBlank { FileTypeClassifier.guessMimeType(name) }),
                                    category = FileTypeClassifier.classify(name, isDir, child.mimeType),
                                    location = FileNodeLocation.SafNode(
                                        treeUri = rootLocation.treeUri,
                                        documentUri = child.documentUri.toString(),
                                        relativePath = rel
                                    ),
                                    rootKind = rootKind,
                                    isLastSibling = false
                                )
                            )
                            if (results.size >= maxResults) break
                        }
                        if (child.isDirectory) {
                            queue.add(child.documentUri to rel)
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

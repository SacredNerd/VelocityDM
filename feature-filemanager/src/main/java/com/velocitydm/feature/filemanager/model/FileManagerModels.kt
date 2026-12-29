package com.velocitydm.feature.filemanager.model

import java.io.File

enum class TreeRootKind(val title: String) {
    VELOCITY_DOWNLOADS("Velocity Downloads"),
    INTERNAL_STORAGE("Internal Storage")
}

enum class FileCategory {
    FOLDER,
    ARCHIVE,
    IMAGE,
    VIDEO,
    AUDIO,
    PDF,
    TEXT,
    CODE,
    MARKDOWN,
    HTML,
    APK,
    SQLITE,
    FONT,
    TORRENT,
    BINARY
}

enum class ViewerType {
    IMAGE,
    VIDEO,
    AUDIO,
    PDF,
    TEXT,
    HEX,
    APK,
    SQLITE,
    FONT
}

sealed class FileNodeLocation {
    data class VirtualRoot(val rootId: String, val kind: TreeRootKind) : FileNodeLocation()
    data class LocalFile(val path: String) : FileNodeLocation() {
        fun asFile(): File = File(path)
    }
    data class SafNode(
        val treeUri: String,
        val documentUri: String,
        val relativePath: String
    ) : FileNodeLocation()
    data class MediaStoreItem(
        val contentUri: String,
        val relativePath: String,
        val downloadEntityId: String? = null
    ) : FileNodeLocation()
    data class ArchiveEntry(
        val archiveLocation: FileNodeLocation,
        val archiveName: String,
        val entryPath: String,
        val isDirectory: Boolean,
        val password: String? = null
    ) : FileNodeLocation()
    data class PermissionGate(val kind: TreeRootKind) : FileNodeLocation()
    data class EmptyNotice(val message: String) : FileNodeLocation()
}

data class TreeNode(
    val id: String,
    val parentId: String?,
    val name: String,
    val subtitle: String? = null,
    val depth: Int,
    val isDirectory: Boolean,
    val isExpandable: Boolean,
    val isExpanded: Boolean = false,
    val isLoading: Boolean = false,
    val isHidden: Boolean = false,
    val sizeBytes: Long = -1L,
    val lastModifiedMillis: Long = 0L,
    val childFolderCount: Int? = null,
    val childFileCount: Int? = null,
    val mimeType: String = "application/octet-stream",
    val category: FileCategory = FileCategory.BINARY,
    val location: FileNodeLocation,
    val rootKind: TreeRootKind,
    val isLastSibling: Boolean = false,
    val ancestorHasNextSibling: List<Boolean> = emptyList(),
    val isInActiveBranch: Boolean = false,
    val requiresPermission: Boolean = false
) {
    val isSelectable: Boolean
        get() = location !is FileNodeLocation.VirtualRoot &&
            location !is FileNodeLocation.PermissionGate &&
            location !is FileNodeLocation.EmptyNotice
}

data class DiskMapSegment(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val isDirectory: Boolean,
    val category: FileCategory,
    val fraction: Float
)

data class ChecksumReport(
    val md5: String,
    val sha1: String,
    val sha256: String
)

data class PendingTransfer(
    val isMove: Boolean,
    val sources: List<TreeNode>
)

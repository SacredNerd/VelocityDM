package com.velocitydm.feature.filemanager.ui

import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.velocitydm.core.storage.db.DownloadDao
import com.velocitydm.core.storage.db.DownloadEntity
import com.velocitydm.core.storage.export.SafDocumentUtils
import com.velocitydm.core.storage.export.StorageExporter
import com.velocitydm.core.storage.export.TrashEntry
import com.velocitydm.core.storage.export.TrashRepository
import com.velocitydm.core.storage.prefs.FileSortMode
import com.velocitydm.core.storage.prefs.SettingsRepository
import com.velocitydm.core.storage.prefs.VelocitySettings
import com.velocitydm.feature.filemanager.data.ArchivePasswordException
import com.velocitydm.feature.filemanager.data.FileOperationsRepository
import com.velocitydm.feature.filemanager.data.FileTreeRepository
import com.velocitydm.feature.filemanager.data.FileTypeClassifier
import com.velocitydm.feature.filemanager.data.MediaStoreApprovalException
import com.velocitydm.feature.filemanager.data.PinnedFolder
import com.velocitydm.feature.filemanager.data.PinnedFoldersStore
import com.velocitydm.feature.filemanager.data.PreparedViewerTarget
import com.velocitydm.feature.filemanager.data.SafGrantRequiredException
import com.velocitydm.feature.filemanager.model.ChecksumReport
import com.velocitydm.feature.filemanager.model.DiskMapSegment
import com.velocitydm.feature.filemanager.model.FileCategory
import com.velocitydm.feature.filemanager.model.FileNodeLocation
import com.velocitydm.feature.filemanager.model.PendingTransfer
import com.velocitydm.feature.filemanager.model.TreeNode
import com.velocitydm.feature.filemanager.model.TreeRootKind
import com.velocitydm.feature.filemanager.model.ViewerType
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject

data class PaneTreeState(
    val paneIndex: Int,
    val currentDirPath: String? = null,
    val displayTitle: String = "Download/Velocity",
    val canGoUp: Boolean = true,
    val rootNodes: List<TreeNode> = emptyList(),
    val expandedIds: Set<String> = emptySet(),
    val loadingIds: Set<String> = emptySet(),
    val childrenByParentId: Map<String, List<TreeNode>> = emptyMap(),
    val selectedIds: Set<String> = emptySet(),
    val activeFocusId: String? = null,
    val flatNodes: List<TreeNode> = emptyList(),
    val searchQuery: String = "",
    val searchActive: Boolean = false,
    val searchResults: List<TreeNode>? = null
)

sealed class PasswordPromptRequest {
    data class UnlockArchive(
        val paneIndex: Int,
        val node: TreeNode,
        val wrongPassword: Boolean = false,
        val forExtraction: Boolean = false
    ) : PasswordPromptRequest()
}

data class CreateItemRequest(
    val isFolder: Boolean,
    val parentNode: TreeNode
)

data class PropertiesSheetState(
    val node: TreeNode,
    val checksums: ChecksumReport? = null,
    val computingChecksums: Boolean = false,
    val checksumError: String? = null
)

data class DiskMapSheetState(
    val title: String,
    val location: FileNodeLocation,
    val segments: List<DiskMapSegment> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null
)

data class SafGrantPromptState(
    val title: String,
    val message: String,
    val initialUriHint: Uri
)

private sealed interface PendingSafAction {
    data class Delete(val targets: List<TreeNode>, val permanent: Boolean) : PendingSafAction
    data class Rename(val node: TreeNode, val newName: String) : PendingSafAction
    data class CreateItem(val isFolder: Boolean, val parentNode: TreeNode, val name: String) : PendingSafAction
    data class PasteTransfer(val transfer: PendingTransfer, val destination: FileNodeLocation) : PendingSafAction
    data class UnlockNode(val node: TreeNode, val targetDir: String) : PendingSafAction
}

sealed class FileManagerEvent {
    data class ToastMessage(val message: String) : FileManagerEvent()
    data class LaunchViewer(
        val target: PreparedViewerTarget,
        val viewerType: ViewerType,
        val siblingTargets: List<PreparedViewerTarget> = emptyList(),
        val initialIndex: Int = 0
    ) : FileManagerEvent()
    data class InstallApk(
        val uriString: String,
        val fileName: String
    ) : FileManagerEvent()
    data object RequestAllFilesPermission : FileManagerEvent()
    data class RequestSafFolderAccess(val initialUriHint: Uri?) : FileManagerEvent()
    data class RequestMediaStoreApproval(val intentSender: IntentSender) : FileManagerEvent()
}

@HiltViewModel
class FileManagerViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val fileTreeRepository: FileTreeRepository,
    private val fileOperationsRepository: FileOperationsRepository,
    private val settingsRepository: SettingsRepository,
    private val downloadDao: DownloadDao,
    private val storageExporter: StorageExporter,
    private val trashRepository: TrashRepository
) : ViewModel() {

    private val pinnedFoldersStore = PinnedFoldersStore(context)
    private val _pinnedFolders = MutableStateFlow(pinnedFoldersStore.getPinned())
    val pinnedFolders: StateFlow<List<PinnedFolder>> = _pinnedFolders.asStateFlow()

    private val _diskMapSheet = MutableStateFlow<DiskMapSheetState?>(null)
    val diskMapSheet: StateFlow<DiskMapSheetState?> = _diskMapSheet.asStateFlow()

    private val _trashEntries = MutableStateFlow<List<TrashEntry>>(emptyList())
    val trashEntries: StateFlow<List<TrashEntry>> = _trashEntries.asStateFlow()

    private val _showTrashDialog = MutableStateFlow(false)
    val showTrashDialog: StateFlow<Boolean> = _showTrashDialog.asStateFlow()

    val settings: StateFlow<VelocitySettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VelocitySettings())

    private val downloadsFlow: StateFlow<List<DownloadEntity>> = downloadDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activePaneIndex = MutableStateFlow(0)
    val activePaneIndex: StateFlow<Int> = _activePaneIndex.asStateFlow()

    private val _autoDualPaneForTransfer = MutableStateFlow(false)

    val isDualPaneVisible: StateFlow<Boolean> = combine(
        settings,
        _autoDualPaneForTransfer
    ) { s, autoDual -> s.dualPaneEnabled || autoDual }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val _pane0 = MutableStateFlow(
        PaneTreeState(
            paneIndex = 0,
            currentDirPath = null,
            displayTitle = "Download/Velocity",
            canGoUp = fileTreeRepository.canGoUp(null)
        )
    )
    val pane0: StateFlow<PaneTreeState> = _pane0.asStateFlow()

    private val _pane1 = MutableStateFlow(
        PaneTreeState(
            paneIndex = 1,
            currentDirPath = fileTreeRepository.getInternalStorageRootPath(),
            displayTitle = "Internal Storage",
            canGoUp = false
        )
    )
    val pane1: StateFlow<PaneTreeState> = _pane1.asStateFlow()

    private val _pendingTransfer = MutableStateFlow<PendingTransfer?>(null)
    val pendingTransfer: StateFlow<PendingTransfer?> = _pendingTransfer.asStateFlow()

    private val _passwordPrompt = MutableStateFlow<PasswordPromptRequest?>(null)
    val passwordPrompt: StateFlow<PasswordPromptRequest?> = _passwordPrompt.asStateFlow()

    private val _createItemRequest = MutableStateFlow<CreateItemRequest?>(null)
    val createItemRequest: StateFlow<CreateItemRequest?> = _createItemRequest.asStateFlow()

    private val _renameTarget = MutableStateFlow<TreeNode?>(null)
    val renameTarget: StateFlow<TreeNode?> = _renameTarget.asStateFlow()

    private val _compressTargets = MutableStateFlow<List<TreeNode>?>(null)
    val compressTargets: StateFlow<List<TreeNode>?> = _compressTargets.asStateFlow()

    private val _deleteConfirmTargets = MutableStateFlow<List<TreeNode>?>(null)
    val deleteConfirmTargets: StateFlow<List<TreeNode>?> = _deleteConfirmTargets.asStateFlow()

    private val _contextMenuNode = MutableStateFlow<Pair<Int, TreeNode>?>(null)
    val contextMenuNode: StateFlow<Pair<Int, TreeNode>?> = _contextMenuNode.asStateFlow()

    private val _propertiesSheet = MutableStateFlow<PropertiesSheetState?>(null)
    val propertiesSheet: StateFlow<PropertiesSheetState?> = _propertiesSheet.asStateFlow()

    private val _safGrantPrompt = MutableStateFlow<SafGrantPromptState?>(null)
    val safGrantPrompt: StateFlow<SafGrantPromptState?> = _safGrantPrompt.asStateFlow()

    private var pendingSafAction: PendingSafAction? = null
    private var pendingSafBlockedPaths: List<String> = emptyList()

    private val _events = MutableSharedFlow<FileManagerEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<FileManagerEvent> = _events.asSharedFlow()

    private val archivePasswords = mutableMapOf<String, String>()
    private val searchJobs = arrayOfNulls<Job>(2)
    private val paneMutexes = Array(2) { Mutex() }
    private var checksumJob: Job? = null
    private var diskMapJob: Job? = null

    init {
        refreshTrashEntries()
        val structuralDownloadsFlow = downloadsFlow.distinctUntilChanged { old, new ->
            old.size == new.size && old.indices.all { idx ->
                val a = old[idx]
                val b = new[idx]
                a.id == b.id &&
                    a.status == b.status &&
                    a.finalUri == b.finalUri &&
                    a.fileName == b.fileName &&
                    a.customSafTreeUri == b.customSafTreeUri &&
                    a.createdAt == b.createdAt
            }
        }
        viewModelScope.launch {
            combine(
                settings,
                structuralDownloadsFlow,
                storageExporter.storageChanges
            ) { s, dl, _ -> s to dl }.collectLatest { (s, dl) ->
                refreshPane(0, s, dl)
                if (s.dualPaneEnabled || _autoDualPaneForTransfer.value) {
                    refreshPane(1, s, dl)
                }
            }
        }
    }

    fun setActivePane(index: Int) {
        _activePaneIndex.value = index.coerceIn(0, 1)
    }

    fun toggleDualPane() {
        val next = !settings.value.dualPaneEnabled
        viewModelScope.launch {
            settingsRepository.setDualPaneEnabled(next)
            if (next) {
                if (_pane1.value.currentDirPath == null) {
                    _pane1.update {
                        it.copy(
                            currentDirPath = fileTreeRepository.getInternalStorageRootPath(),
                            expandedIds = emptySet(),
                            childrenByParentId = emptyMap(),
                            selectedIds = emptySet(),
                            activeFocusId = null
                        )
                    }
                }
                refreshPane(1, settings.value.copy(dualPaneEnabled = true), downloadsFlow.value)
            }
        }
    }

    fun refreshAll() {
        refreshTrashEntries()
        viewModelScope.launch {
            refreshPane(0, settings.value, downloadsFlow.value)
            if (settings.value.dualPaneEnabled || _autoDualPaneForTransfer.value) {
                refreshPane(1, settings.value, downloadsFlow.value)
            }
        }
    }

    fun selectAll(paneIndex: Int) {
        val stateFlow = paneFlow(paneIndex)
        setActivePane(paneIndex)
        stateFlow.update { st ->
            val visible = st.searchResults ?: st.flatNodes
            val allSelectableIds = visible.filter { it.isSelectable }.map { it.id }.toSet()
            st.copy(selectedIds = allSelectableIds)
        }
    }

    fun openFolderPath(paneIndex: Int, dirPath: String?) {
        searchJobs[paneIndex]?.cancel()
        setActivePane(paneIndex)
        paneFlow(paneIndex).update {
            it.copy(
                currentDirPath = dirPath,
                expandedIds = emptySet(),
                loadingIds = emptySet(),
                childrenByParentId = emptyMap(),
                selectedIds = emptySet(),
                activeFocusId = null,
                searchQuery = "",
                searchActive = false,
                searchResults = null
            )
        }
        viewModelScope.launch {
            refreshPane(paneIndex, settings.value, downloadsFlow.value)
        }
    }

    fun getDefaultVelocityPath(): String = fileTreeRepository.getDefaultVelocityPath()
    fun getInternalStoragePath(): String = fileTreeRepository.getInternalStorageRootPath()

    fun resolveLocalPathForPin(node: TreeNode): String? {
        return when (val loc = node.location) {
            is FileNodeLocation.LocalFile -> loc.path
            is FileNodeLocation.SafNode -> {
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
                val extRoot = getInternalStoragePath().trimEnd('/')
                if (rel.isEmpty()) extRoot else "$extRoot/$rel"
            }
            else -> null
        }
    }

    fun isFolderPinned(node: TreeNode): Boolean {
        val path = resolveLocalPathForPin(node) ?: return false
        return _pinnedFolders.value.any { it.path == path }
    }

    fun togglePinFolder(node: TreeNode) {
        if (!node.isDirectory) return
        val path = resolveLocalPathForPin(node) ?: return
        val pinnedNow = pinnedFoldersStore.togglePin(path, node.name)
        _pinnedFolders.value = pinnedFoldersStore.getPinned()
        _events.tryEmit(
            FileManagerEvent.ToastMessage(if (pinnedNow) "Pinned ${node.name}" else "Unpinned ${node.name}")
        )
    }

    fun navigateUp(paneIndex: Int) {
        val stateFlow = paneFlow(paneIndex)
        val parent = fileTreeRepository.parentDirOf(stateFlow.value.currentDirPath) ?: return
        searchJobs[paneIndex]?.cancel()
        setActivePane(paneIndex)
        stateFlow.update {
            it.copy(
                currentDirPath = parent,
                expandedIds = emptySet(),
                loadingIds = emptySet(),
                childrenByParentId = emptyMap(),
                selectedIds = emptySet(),
                activeFocusId = null,
                searchQuery = "",
                searchActive = false,
                searchResults = null
            )
        }
        viewModelScope.launch {
            refreshPane(paneIndex, settings.value, downloadsFlow.value)
        }
    }

    private suspend fun refreshPane(
        paneIndex: Int,
        s: VelocitySettings,
        downloads: List<DownloadEntity>
    ) = paneMutexes[paneIndex].withLock {
        val stateFlow = paneFlow(paneIndex)
        val currentDirPath = stateFlow.value.currentDirPath
        val roots = fileTreeRepository.loadRootEntries(currentDirPath, s, downloads)
            .getOrElse { emptyList() }
        // Bail out if user navigated to another directory while roots were loading
        if (stateFlow.value.currentDirPath != currentDirPath) return@withLock

        val expanded = stateFlow.value.expandedIds.toSet()
        val updatedChildren = stateFlow.value.childrenByParentId.toMutableMap()

        // Reload expanded directories/archives so edits reflect immediately
        val validExpandableIds = HashSet<String>()
        val queue = ArrayDeque<TreeNode>()
        roots.forEach { node ->
            if (node.isExpandable) validExpandableIds.add(node.id)
            if (expanded.contains(node.id)) queue.add(node)
        }
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            val res = fileTreeRepository.loadChildren(cur, s, archivePasswords)
            if (res.isSuccess) {
                val children = res.getOrThrow()
                updatedChildren[cur.id] = children
                children.forEach { child ->
                    if (child.isExpandable) validExpandableIds.add(child.id)
                    if (expanded.contains(child.id)) queue.add(child)
                }
            } else {
                updatedChildren.remove(cur.id)
            }
        }
        updatedChildren.keys.retainAll(validExpandableIds)

        var activeSearchQuery: String? = null
        stateFlow.update { st ->
            if (st.currentDirPath != currentDirPath) return@update st
            val prunedExpanded = st.expandedIds.intersect(validExpandableIds)
            val flat = fileTreeRepository.flattenTree(
                roots = roots,
                childrenByParentId = updatedChildren,
                expandedIds = prunedExpanded,
                loadingIds = st.loadingIds,
                activeFocusId = st.activeFocusId
            )
            val visibleIds = flat.mapTo(HashSet()) { it.id }
            val prunedSelected = st.selectedIds.intersect(visibleIds)
            val prunedFocus = st.activeFocusId?.takeIf { it in visibleIds }
            val normalizedFlat = if (prunedFocus != st.activeFocusId) {
                fileTreeRepository.flattenTree(
                    roots = roots,
                    childrenByParentId = updatedChildren,
                    expandedIds = prunedExpanded,
                    loadingIds = st.loadingIds,
                    activeFocusId = prunedFocus
                )
            } else {
                flat
            }
            if (st.searchActive && st.searchQuery.isNotBlank()) {
                activeSearchQuery = st.searchQuery
            }
            st.copy(
                displayTitle = fileTreeRepository.displayTitleFor(currentDirPath, s),
                canGoUp = fileTreeRepository.canGoUp(currentDirPath),
                rootNodes = roots,
                expandedIds = prunedExpanded,
                childrenByParentId = updatedChildren,
                selectedIds = prunedSelected,
                activeFocusId = prunedFocus,
                flatNodes = normalizedFlat
            )
        }
        activeSearchQuery?.let { q -> updateSearchQuery(paneIndex, q) }
    }

    fun onNodeClick(paneIndex: Int, node: TreeNode) {
        setActivePane(paneIndex)
        val stateFlow = paneFlow(paneIndex)
        if (stateFlow.value.selectedIds.isNotEmpty() && node.isSelectable) {
            toggleSelection(paneIndex, node)
            return
        }

        when (val loc = node.location) {
            is FileNodeLocation.PermissionGate -> {
                _events.tryEmit(FileManagerEvent.RequestAllFilesPermission)
            }
            is FileNodeLocation.EmptyNotice -> Unit
            else -> {
                if (node.requiresPermission && !fileTreeRepository.hasAllFilesAccess()) {
                    promptAccessForLockedNode(node)
                    return
                }
                if (node.isExpandable) {
                    toggleExpand(paneIndex, node)
                } else {
                    openInApp(paneIndex, node, forcedViewer = null)
                }
            }
        }
    }

    fun onNodeLongPress(paneIndex: Int, node: TreeNode) {
        setActivePane(paneIndex)
        if (!node.isSelectable) return
        toggleSelection(paneIndex, node)
    }

    fun openContextMenu(paneIndex: Int, node: TreeNode) {
        setActivePane(paneIndex)
        if (!node.isSelectable) return
        _contextMenuNode.value = paneIndex to node
    }

    fun dismissContextMenu() {
        _contextMenuNode.value = null
    }

    fun toggleSelection(paneIndex: Int, node: TreeNode) {
        setActivePane(paneIndex)
        if (!node.isSelectable) return
        paneFlow(paneIndex).update { st ->
            val next = if (st.selectedIds.contains(node.id)) {
                st.selectedIds - node.id
            } else {
                st.selectedIds + node.id
            }
            st.copy(selectedIds = next)
        }
    }

    fun clearSelection(paneIndex: Int) {
        paneFlow(paneIndex).update { it.copy(selectedIds = emptySet()) }
    }

    fun collapseAll(paneIndex: Int) {
        paneFlow(paneIndex).update { st ->
            st.copy(
                expandedIds = emptySet(),
                activeFocusId = null,
                flatNodes = fileTreeRepository.flattenTree(
                    roots = st.rootNodes,
                    childrenByParentId = st.childrenByParentId,
                    expandedIds = emptySet(),
                    loadingIds = st.loadingIds,
                    activeFocusId = null
                )
            )
        }
    }

    fun toggleExpand(paneIndex: Int, node: TreeNode) {
        if (node.requiresPermission && !fileTreeRepository.hasAllFilesAccess()) {
            promptAccessForLockedNode(node)
            return
        }
        val stateFlow = paneFlow(paneIndex)
        val currentlyExpanded = stateFlow.value.expandedIds.contains(node.id)
        if (currentlyExpanded) {
            stateFlow.update { st ->
                val nextExpanded = st.expandedIds - node.id
                st.copy(
                    expandedIds = nextExpanded,
                    activeFocusId = node.id,
                    flatNodes = fileTreeRepository.flattenTree(
                        roots = st.rootNodes,
                        childrenByParentId = st.childrenByParentId,
                        expandedIds = nextExpanded,
                        loadingIds = st.loadingIds,
                        activeFocusId = node.id
                    )
                )
            }
            return
        }

        if (stateFlow.value.loadingIds.contains(node.id)) return

        viewModelScope.launch {
            stateFlow.update { st ->
                st.copy(
                    loadingIds = st.loadingIds + node.id,
                    activeFocusId = node.id
                )
            }
            try {
                val result = fileTreeRepository.loadChildren(
                    parent = node,
                    settings = settings.value,
                    archivePasswords = archivePasswords
                )
                result.onSuccess { children ->
                    stateFlow.update { st ->
                        val nextExpanded = st.expandedIds + node.id
                        val nextChildren = st.childrenByParentId + (node.id to children)
                        val nextLoading = st.loadingIds - node.id
                        st.copy(
                            expandedIds = nextExpanded,
                            loadingIds = nextLoading,
                            childrenByParentId = nextChildren,
                            activeFocusId = node.id,
                            flatNodes = fileTreeRepository.flattenTree(
                                roots = st.rootNodes,
                                childrenByParentId = nextChildren,
                                expandedIds = nextExpanded,
                                loadingIds = nextLoading,
                                activeFocusId = node.id
                            )
                        )
                    }
                }.onFailure { err ->
                    if (err is ArchivePasswordException) {
                        _passwordPrompt.value = PasswordPromptRequest.UnlockArchive(
                            paneIndex = paneIndex,
                            node = node,
                            wrongPassword = err.wrongPassword,
                            forExtraction = false
                        )
                    } else {
                        _events.tryEmit(FileManagerEvent.ToastMessage(err.message ?: "Unable to open folder"))
                    }
                }
            } finally {
                stateFlow.update { st -> st.copy(loadingIds = st.loadingIds - node.id) }
            }
        }
    }

    fun openInApp(paneIndex: Int, node: TreeNode, forcedViewer: ViewerType? = null) {
        viewModelScope.launch {
            val viewerType = forcedViewer ?: FileTypeClassifier.defaultViewerFor(node.category)
            val password = (node.location as? FileNodeLocation.ArchiveEntry)?.let {
                it.password ?: archivePasswords[fileTreeRepository.archiveRootKey(it.archiveLocation)]
            }
            val preparedRes = fileOperationsRepository.prepareForViewer(node, password)
            preparedRes.onSuccess { target ->
                val resolvedViewer = if (forcedViewer == null && viewerType == ViewerType.HEX) {
                    val isText = runCatching {
                        fileOperationsRepository.openPreparedStream(target).use { input ->
                            val buf = ByteArray(2048)
                            val n = input.read(buf)
                            if (n <= 0) true else FileTypeClassifier.looksTextual(buf.copyOf(n))
                        }
                    }.getOrDefault(false)
                    if (isText) ViewerType.TEXT else ViewerType.HEX
                } else {
                    viewerType
                }

                if (forcedViewer == null &&
                    resolvedViewer == ViewerType.APK &&
                    FileTypeClassifier.extensionOf(node.name) == "apk"
                ) {
                    val installUri = target.localFile?.let { Uri.fromFile(it).toString() }
                        ?: target.contentUri?.toString()
                    if (!installUri.isNullOrBlank()) {
                        _events.tryEmit(FileManagerEvent.InstallApk(installUri, node.name))
                        return@onSuccess
                    }
                }

                val (siblings, initialIdx) = collectSiblingTargets(paneIndex, node, resolvedViewer)
                _events.tryEmit(
                    FileManagerEvent.LaunchViewer(
                        target = target,
                        viewerType = resolvedViewer,
                        siblingTargets = siblings,
                        initialIndex = initialIdx
                    )
                )
            }.onFailure { err ->
                if (err is ArchivePasswordException) {
                    _passwordPrompt.value = PasswordPromptRequest.UnlockArchive(
                        paneIndex = paneIndex,
                        node = node,
                        wrongPassword = err.wrongPassword
                    )
                } else {
                    _events.tryEmit(FileManagerEvent.ToastMessage("Cannot open ${node.name}: ${err.message}"))
                }
            }
        }
    }

    private suspend fun collectSiblingTargets(
        paneIndex: Int,
        currentNode: TreeNode,
        viewerType: ViewerType
    ): Pair<List<PreparedViewerTarget>, Int> {
        if (viewerType != ViewerType.IMAGE &&
            viewerType != ViewerType.AUDIO &&
            viewerType != ViewerType.VIDEO
        ) {
            return emptyList<PreparedViewerTarget>() to 0
        }
        val expectedCat = when (viewerType) {
            ViewerType.IMAGE -> FileCategory.IMAGE
            ViewerType.AUDIO -> FileCategory.AUDIO
            else -> FileCategory.VIDEO
        }
        val st = paneFlow(paneIndex).value
        val sourceList = if (currentNode.parentId == null) {
            st.rootNodes
        } else {
            st.childrenByParentId[currentNode.parentId].orEmpty()
        }
        val siblings = sourceList
            .filter { it.category == expectedCat }
            .take(200)
        if (siblings.size <= 1) return emptyList<PreparedViewerTarget>() to 0

        val prepared = mutableListOf<PreparedViewerTarget>()
        var idx = 0
        for (sib in siblings) {
            val res = fileOperationsRepository.prepareForViewer(sib).getOrNull() ?: continue
            if (sib.id == currentNode.id) idx = prepared.size
            prepared.add(res)
        }
        return prepared to idx
    }

    fun openWithExternal(node: TreeNode) {
        viewModelScope.launch {
            val res = if (node.location is FileNodeLocation.ArchiveEntry) {
                fileOperationsRepository.openArchiveEntryExternally(node)
            } else {
                fileOperationsRepository.openWithExternal(node)
            }
            res.onFailure {
                _events.tryEmit(FileManagerEvent.ToastMessage("No external app found for ${node.name}"))
            }
        }
    }

    fun shareNodes(nodes: List<TreeNode>) {
        viewModelScope.launch {
            fileOperationsRepository.shareNodes(nodes)
                .onFailure { err ->
                    _events.tryEmit(FileManagerEvent.ToastMessage(err.message ?: "Unable to share"))
                }
        }
    }

    fun setSort(mode: FileSortMode, ascending: Boolean) {
        viewModelScope.launch {
            settingsRepository.setFileSort(mode, ascending)
        }
    }

    fun toggleShowHiddenFiles() {
        viewModelScope.launch {
            settingsRepository.setShowHiddenFiles(!settings.value.showHiddenFiles)
        }
    }

    fun updateSearchQuery(paneIndex: Int, query: String) {
        val safePane = paneIndex.coerceIn(0, 1)
        searchJobs[safePane]?.cancel()
        paneFlow(safePane).update { it.copy(searchQuery = query) }
        if (query.isBlank()) {
            paneFlow(safePane).update { it.copy(searchResults = null) }
            return
        }
        searchJobs[safePane] = viewModelScope.launch {
            val st = paneFlow(safePane).value
            val currentSettings = settings.value
            val searchBasePath = st.currentDirPath ?: fileTreeRepository.getDefaultVelocityPath()
            val rootLoc: FileNodeLocation = if (st.currentDirPath == null && !currentSettings.safTreeUri.isNullOrBlank()) {
                val treeUri = Uri.parse(currentSettings.safTreeUri)
                val rootId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                val docUri = if (!rootId.isNullOrBlank()) {
                    DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
                } else {
                    treeUri
                }
                FileNodeLocation.SafNode(currentSettings.safTreeUri!!, docUri.toString(), "")
            } else {
                fileTreeRepository.resolveSafNodeForPath(searchBasePath, currentSettings)
                    ?: FileNodeLocation.LocalFile(searchBasePath)
            }
            val found = fileTreeRepository.searchInTree(
                rootLocation = rootLoc,
                rootKind = if (st.currentDirPath == null) TreeRootKind.VELOCITY_DOWNLOADS else TreeRootKind.INTERNAL_STORAGE,
                query = query,
                showHidden = currentSettings.showHiddenFiles
            )
            paneFlow(safePane).update { cur ->
                if (cur.searchActive && cur.searchQuery == query) {
                    cur.copy(searchResults = found)
                } else {
                    cur
                }
            }
        }
    }

    fun setSearchActive(paneIndex: Int, active: Boolean) {
        val safePane = paneIndex.coerceIn(0, 1)
        if (!active) searchJobs[safePane]?.cancel()
        paneFlow(safePane).update {
            it.copy(
                searchActive = active,
                searchQuery = if (active) it.searchQuery else "",
                searchResults = if (active) it.searchResults else null
            )
        }
    }

    // --- Clipboard Copy / Move / Paste (Auto Dual-Pane with Internal Storage) ---

    fun stageTransfer(paneIndex: Int, nodes: List<TreeNode>, isMove: Boolean) {
        if (nodes.isEmpty()) return
        _pendingTransfer.value = PendingTransfer(isMove = isMove, sources = nodes)
        clearSelection(paneIndex)

        val wasDual = settings.value.dualPaneEnabled || _autoDualPaneForTransfer.value
        _autoDualPaneForTransfer.value = true

        val targetPane = if (paneIndex == 0) 1 else 0
        if (!wasDual || (paneIndex == 0 && _pane1.value.currentDirPath == null)) {
            _pane1.update {
                it.copy(
                    currentDirPath = fileTreeRepository.getInternalStorageRootPath(),
                    expandedIds = emptySet(),
                    loadingIds = emptySet(),
                    childrenByParentId = emptyMap(),
                    selectedIds = emptySet(),
                    activeFocusId = null,
                    searchQuery = "",
                    searchActive = false,
                    searchResults = null
                )
            }
            _activePaneIndex.value = 1
        } else {
            _activePaneIndex.value = targetPane
        }

        viewModelScope.launch {
            refreshPane(1, settings.value, downloadsFlow.value)
        }

        val verb = if (isMove) "Move" else "Copy"
        _events.tryEmit(FileManagerEvent.ToastMessage("$verb staged (${nodes.size}) — choose folder & tap PASTE"))
    }

    fun clearPendingTransfer() {
        _pendingTransfer.value = null
        _autoDualPaneForTransfer.value = false
    }

    fun pasteIntoFocusedOrOtherPane(targetPaneIndex: Int) {
        val transfer = _pendingTransfer.value ?: return
        val destNode = resolveActiveDirectoryNode(targetPaneIndex)
        if (destNode == null) {
            _events.tryEmit(FileManagerEvent.ToastMessage("Grant Folder Access or open a writable folder first"))
            return
        }
        executePasteTransfer(transfer, destNode.location, destNode.name)
    }

    private fun executePasteTransfer(
        transfer: PendingTransfer,
        destination: FileNodeLocation,
        destLabel: String
    ) {
        viewModelScope.launch {
            fileOperationsRepository.copyOrMove(transfer.sources, destination, transfer.isMove)
                .onSuccess { count ->
                    _pendingTransfer.value = null
                    _autoDualPaneForTransfer.value = false
                    _events.tryEmit(
                        FileManagerEvent.ToastMessage(
                            "${if (transfer.isMove) "Moved" else "Copied"} $count item(s) to $destLabel"
                        )
                    )
                    refreshAll()
                }
                .onFailure { err ->
                    if (err is SafGrantRequiredException) {
                        requestSafGrantForAction(
                            err = err,
                            action = PendingSafAction.PasteTransfer(transfer, destination),
                            title = "FOLDER ACCESS REQUIRED"
                        )
                    } else {
                        _events.tryEmit(FileManagerEvent.ToastMessage("Paste failed: ${err.message}"))
                        refreshAll()
                    }
                }
        }
    }

    fun resolveActiveDirectoryNode(paneIndex: Int): TreeNode? {
        val st = paneFlow(paneIndex).value
        val focused = st.activeFocusId?.let { id -> st.flatNodes.firstOrNull { it.id == id } }
        if (focused != null) {
            val candidate = if (focused.isDirectory) {
                focused
            } else {
                focused.parentId?.let { pid -> st.flatNodes.firstOrNull { it.id == pid } }
            }
            if (candidate != null && (candidate.location is FileNodeLocation.LocalFile || candidate.location is FileNodeLocation.SafNode)) {
                return candidate
            }
        }

        // Fall back to the pane's current directory
        return if (st.currentDirPath == null) {
            val safUri = settings.value.safTreeUri
            if (!safUri.isNullOrBlank()) {
                TreeNode(
                    id = "root:saf",
                    parentId = null,
                    name = "Velocity Downloads",
                    depth = 0,
                    isDirectory = true,
                    isExpandable = true,
                    location = FileNodeLocation.SafNode(safUri, safUri, ""),
                    rootKind = TreeRootKind.VELOCITY_DOWNLOADS
                )
            } else {
                val velSaf = fileTreeRepository.resolveSafNodeForPath(
                    fileOperationsRepository.getDefaultVelocityDownloadsDir().absolutePath,
                    settings.value
                )
                if (velSaf != null) {
                    TreeNode(
                        id = "root:saf:velocity",
                        parentId = null,
                        name = "Download/Velocity",
                        depth = 0,
                        isDirectory = true,
                        isExpandable = true,
                        location = velSaf,
                        rootKind = TreeRootKind.VELOCITY_DOWNLOADS
                    )
                } else {
                    val dir = fileOperationsRepository.getDefaultVelocityDownloadsDir().apply { mkdirs() }
                    TreeNode(
                        id = "root:velocity",
                        parentId = null,
                        name = "Download/Velocity",
                        depth = 0,
                        isDirectory = true,
                        isExpandable = true,
                        location = FileNodeLocation.LocalFile(dir.absolutePath),
                        rootKind = TreeRootKind.VELOCITY_DOWNLOADS
                    )
                }
            }
        } else {
            val safLoc = fileTreeRepository.resolveSafNodeForPath(st.currentDirPath, settings.value)
            if (safLoc != null) {
                val title = fileTreeRepository.displayTitleFor(st.currentDirPath, settings.value)
                TreeNode(
                    id = "root:saf:${st.currentDirPath}",
                    parentId = null,
                    name = title,
                    depth = 0,
                    isDirectory = true,
                    isExpandable = true,
                    location = safLoc,
                    rootKind = TreeRootKind.INTERNAL_STORAGE
                )
            } else if (fileTreeRepository.hasAllFilesAccess()) {
                val title = fileTreeRepository.displayTitleFor(st.currentDirPath, settings.value)
                TreeNode(
                    id = "root:local:${st.currentDirPath}",
                    parentId = null,
                    name = title,
                    depth = 0,
                    isDirectory = true,
                    isExpandable = true,
                    location = FileNodeLocation.LocalFile(st.currentDirPath),
                    rootKind = TreeRootKind.INTERNAL_STORAGE
                )
            } else null
        }
    }

    // --- Create / Rename / Delete / Archive ---

    fun requestCreateFolder(paneIndex: Int, explicitParent: TreeNode? = null) {
        val parent = explicitParent ?: resolveActiveDirectoryNode(paneIndex)
        if (parent == null) {
            _events.tryEmit(FileManagerEvent.ToastMessage("Grant storage permission or focus a folder first"))
            return
        }
        _createItemRequest.value = CreateItemRequest(isFolder = true, parentNode = parent)
    }

    fun requestCreateTextFile(paneIndex: Int, explicitParent: TreeNode? = null) {
        val parent = explicitParent ?: resolveActiveDirectoryNode(paneIndex)
        if (parent == null) {
            _events.tryEmit(FileManagerEvent.ToastMessage("Grant storage permission or focus a folder first"))
            return
        }
        _createItemRequest.value = CreateItemRequest(isFolder = false, parentNode = parent)
    }

    fun dismissCreateItemDialog() {
        _createItemRequest.value = null
    }

    fun submitCreateItem(name: String) {
        val req = _createItemRequest.value ?: return
        executeCreateItem(req.isFolder, req.parentNode, name)
    }

    private fun executeCreateItem(isFolder: Boolean, parentNode: TreeNode, name: String) {
        viewModelScope.launch {
            val res = if (isFolder) {
                fileOperationsRepository.createFolder(parentNode.location, name)
            } else {
                fileOperationsRepository.createTextFile(parentNode.location, name)
            }
            res.onSuccess {
                _createItemRequest.value = null
                _events.tryEmit(FileManagerEvent.ToastMessage("Created $name"))
                refreshAll()
            }.onFailure { err ->
                if (err is SafGrantRequiredException) {
                    _createItemRequest.value = null
                    requestSafGrantForAction(
                        err = err,
                        action = PendingSafAction.CreateItem(isFolder, parentNode, name),
                        title = "FOLDER ACCESS REQUIRED"
                    )
                } else {
                    _events.tryEmit(FileManagerEvent.ToastMessage(err.message ?: "Create failed"))
                }
            }
        }
    }

    fun requestRename(node: TreeNode) {
        _renameTarget.value = node
    }

    fun dismissRename() {
        _renameTarget.value = null
    }

    fun submitRename(newName: String) {
        val target = _renameTarget.value ?: return
        executeRename(target, newName)
    }

    private fun executeRename(target: TreeNode, newName: String) {
        viewModelScope.launch {
            fileOperationsRepository.renameNode(target, newName)
                .onSuccess {
                    _renameTarget.value = null
                    _events.tryEmit(FileManagerEvent.ToastMessage("Renamed to $newName"))
                    refreshAll()
                }
                .onFailure { err ->
                    if (err is SafGrantRequiredException) {
                        _renameTarget.value = null
                        requestSafGrantForAction(
                            err = err,
                            action = PendingSafAction.Rename(target, newName),
                            title = "FOLDER ACCESS REQUIRED"
                        )
                    } else {
                        _events.tryEmit(FileManagerEvent.ToastMessage(err.message ?: "Rename failed"))
                    }
                }
        }
    }

    fun toggleHidden(node: TreeNode) {
        viewModelScope.launch {
            fileOperationsRepository.toggleHidden(node)
                .onSuccess { hiddenNow ->
                    val hint = if (hiddenNow && !settings.value.showHiddenFiles) {
                        "Hidden (enable Show Hidden to view)"
                    } else if (hiddenNow) {
                        "Hidden .${node.name.trimStart('.')}"
                    } else {
                        "Visible ${node.name.trimStart('.')}"
                    }
                    _events.tryEmit(FileManagerEvent.ToastMessage(hint))
                    refreshAll()
                }
                .onFailure { err ->
                    _events.tryEmit(FileManagerEvent.ToastMessage(err.message ?: "Unable to toggle hidden"))
                }
        }
    }

    fun requestDelete(nodes: List<TreeNode>) {
        val deletable = nodes.filter { it.isSelectable }
        if (deletable.isNotEmpty()) {
            _deleteConfirmTargets.value = deletable
        }
    }

    fun dismissDeleteConfirm() {
        _deleteConfirmTargets.value = null
    }

    private var pendingMediaStoreApproval: MediaStoreApprovalException? = null

    fun confirmDelete(permanent: Boolean = false) {
        val targets = _deleteConfirmTargets.value ?: return
        _deleteConfirmTargets.value = null
        executeDelete(targets, permanent)
    }

    private fun executeDelete(targets: List<TreeNode>, permanent: Boolean) {
        viewModelScope.launch {
            fileOperationsRepository.deleteNodes(targets, permanent = permanent)
                .onSuccess { count ->
                    clearSelection(0)
                    clearSelection(1)
                    refreshTrashEntries()
                    val msg = if (permanent) {
                        "Deleted $count item(s) permanently"
                    } else {
                        "Moved $count item(s) to Trash"
                    }
                    _events.tryEmit(FileManagerEvent.ToastMessage(msg))
                    refreshAll()
                }
                .onFailure { err ->
                    when (err) {
                        is MediaStoreApprovalException -> {
                            pendingMediaStoreApproval = err
                            _events.tryEmit(FileManagerEvent.RequestMediaStoreApproval(err.intentSender))
                        }
                        is SafGrantRequiredException -> {
                            requestSafGrantForAction(
                                err = err,
                                action = PendingSafAction.Delete(targets, permanent),
                                title = "FOLDER ACCESS REQUIRED"
                            )
                        }
                        else -> {
                            _events.tryEmit(FileManagerEvent.ToastMessage("Delete failed: ${err.message}"))
                            refreshAll()
                        }
                    }
                }
        }
    }

    private fun promptAccessForLockedNode(node: TreeNode) {
        val localPath = (node.location as? FileNodeLocation.LocalFile)?.path
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && localPath != null) {
            val targetDir = if (node.isDirectory) localPath else (java.io.File(localPath).parent ?: localPath)
            val err = SafGrantRequiredException(
                blockedPaths = listOf(targetDir),
                suggestedInitialUri = SafDocumentUtils.suggestInitialUriForPaths(listOf(targetDir))
            )
            requestSafGrantForAction(
                err = err,
                action = PendingSafAction.UnlockNode(node, targetDir),
                title = "FOLDER ACCESS REQUIRED"
            )
        } else {
            _events.tryEmit(FileManagerEvent.RequestAllFilesPermission)
        }
    }

    private fun requestSafGrantForAction(
        err: SafGrantRequiredException,
        action: PendingSafAction,
        title: String
    ) {
        pendingSafAction = action
        pendingSafBlockedPaths = err.blockedPaths
        val sampleName = err.blockedPaths.firstOrNull()?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        val detail = if (sampleName != null) {
            "Android Scoped Storage blocks modifying \"$sampleName\" directly without folder permission.\n\nTap GRANT ACCESS, then select \"Use this folder\" at the bottom of the picker."
        } else {
            err.message ?: "Tap GRANT ACCESS and choose \"Use this folder\"."
        }
        _safGrantPrompt.value = SafGrantPromptState(
            title = title,
            message = detail,
            initialUriHint = err.suggestedInitialUri
        )
    }

    fun dismissSafGrantPrompt() {
        _safGrantPrompt.value = null
        pendingSafAction = null
        pendingSafBlockedPaths = emptyList()
    }

    fun confirmSafGrantPrompt() {
        val prompt = _safGrantPrompt.value ?: return
        _safGrantPrompt.value = null
        _events.tryEmit(FileManagerEvent.RequestSafFolderAccess(prompt.initialUriHint))
    }

    fun onSafFolderGranted(uri: Uri?) {
        val pending = pendingSafAction
        val blocked = pendingSafBlockedPaths
        pendingSafAction = null
        pendingSafBlockedPaths = emptyList()

        if (uri == null) {
            if (pending != null) {
                _events.tryEmit(FileManagerEvent.ToastMessage("Folder permission not granted"))
            }
            return
        }

        val persisted = SafDocumentUtils.takePersistableTreePermission(context, uri)
        if (!persisted) {
            _events.tryEmit(FileManagerEvent.ToastMessage("Unable to persist folder permission"))
            return
        }

        refreshAll()

        if (pending == null) {
            val folderLabel = SafDocumentUtils.describeTreeUri(context, uri)
            _events.tryEmit(FileManagerEvent.ToastMessage("Folder linked: $folderLabel"))
            return
        }

        val preferredSaf = settings.value.safTreeUri
        val allCovered = blocked.isEmpty() || blocked.all {
            SafDocumentUtils.isPathCoveredByWritableSafTree(context, it, preferredSaf)
        }
        if (!allCovered) {
            val neededName = blocked.firstOrNull()?.substringAfterLast('/') ?: "target folder"
            _events.tryEmit(
                FileManagerEvent.ToastMessage("Selected folder does not cover \"$neededName\" — select \"$neededName\" or a parent folder")
            )
            return
        }

        when (pending) {
            is PendingSafAction.Delete -> executeDelete(pending.targets, pending.permanent)
            is PendingSafAction.Rename -> executeRename(pending.node, pending.newName)
            is PendingSafAction.CreateItem -> executeCreateItem(pending.isFolder, pending.parentNode, pending.name)
            is PendingSafAction.PasteTransfer -> executePasteTransfer(pending.transfer, pending.destination, "target")
            is PendingSafAction.UnlockNode -> {
                val label = SafDocumentUtils.describeTreeUri(context, uri)
                _events.tryEmit(FileManagerEvent.ToastMessage("Access granted: $label"))
            }
        }
    }

    fun onMediaStoreApprovalResult(approved: Boolean) {
        val pending = pendingMediaStoreApproval ?: return
        pendingMediaStoreApproval = null
        viewModelScope.launch {
            fileOperationsRepository.finalizeStagedTrash(
                entries = pending.stagedTrashEntries,
                approved = approved && !pending.permanent
            )
            clearSelection(0)
            clearSelection(1)
            refreshTrashEntries()
            if (approved) {
                val total = pending.deletedSoFar + pending.pendingCount
                val msg = if (pending.permanent) {
                    "Deleted $total item(s) permanently"
                } else {
                    "Moved $total item(s) to Trash"
                }
                _events.tryEmit(FileManagerEvent.ToastMessage(msg))
            } else if (pending.deletedSoFar > 0) {
                _events.tryEmit(FileManagerEvent.ToastMessage("Modified ${pending.deletedSoFar} item(s); remaining cancelled"))
            }
            refreshAll()
        }
    }

    fun extractArchive(node: TreeNode, password: String? = null) {
        viewModelScope.launch {
            val pw = password ?: archivePasswords[fileTreeRepository.archiveRootKey(node.location)]
            fileOperationsRepository.extractArchive(node, pw)
                .onSuccess { msg ->
                    _events.tryEmit(FileManagerEvent.ToastMessage(msg))
                    refreshAll()
                }
                .onFailure { err ->
                    if (err is ArchivePasswordException) {
                        _passwordPrompt.value = PasswordPromptRequest.UnlockArchive(
                            paneIndex = _activePaneIndex.value,
                            node = node,
                            wrongPassword = err.wrongPassword,
                            forExtraction = true
                        )
                    } else {
                        _events.tryEmit(FileManagerEvent.ToastMessage("Extract failed: ${err.message}"))
                    }
                }
        }
    }

    fun requestCompress(nodes: List<TreeNode>) {
        if (nodes.isNotEmpty()) {
            _compressTargets.value = nodes
        }
    }

    fun dismissCompressDialog() {
        _compressTargets.value = null
    }

    fun submitCompress(zipName: String, password: String?) {
        val targets = _compressTargets.value ?: return
        _compressTargets.value = null
        viewModelScope.launch {
            fileOperationsRepository.compressNodesToZip(targets, zipName, password?.takeIf { it.isNotEmpty() })
                .onSuccess { msg ->
                    clearSelection(0)
                    clearSelection(1)
                    _events.tryEmit(FileManagerEvent.ToastMessage(msg))
                    refreshAll()
                }
                .onFailure { err ->
                    _events.tryEmit(FileManagerEvent.ToastMessage("ZIP failed: ${err.message}"))
                }
        }
    }

    fun dismissPasswordPrompt() {
        _passwordPrompt.value = null
    }

    fun submitPasswordPrompt(password: String) {
        val req = _passwordPrompt.value ?: return
        when (req) {
            is PasswordPromptRequest.UnlockArchive -> {
                val key = fileTreeRepository.archiveRootKey(
                    (req.node.location as? FileNodeLocation.ArchiveEntry)?.archiveLocation ?: req.node.location
                )
                archivePasswords[key] = password
                _passwordPrompt.value = null
                if (req.forExtraction) {
                    extractArchive(req.node, password)
                } else if (req.node.isExpandable) {
                    toggleExpand(req.paneIndex, req.node)
                } else {
                    openInApp(req.paneIndex, req.node)
                }
            }
        }
    }

    // --- Properties & Checksums & Disk Map ---

    fun openProperties(node: TreeNode) {
        checksumJob?.cancel()
        _propertiesSheet.value = PropertiesSheetState(node = node, computingChecksums = false)
    }

    fun computePropertiesChecksums() {
        val cur = _propertiesSheet.value ?: return
        if (cur.node.isDirectory || cur.computingChecksums) return
        val targetId = cur.node.id
        _propertiesSheet.value = cur.copy(computingChecksums = true, checksumError = null)
        checksumJob?.cancel()
        checksumJob = viewModelScope.launch {
            fileOperationsRepository.computeChecksums(cur.node)
                .onSuccess { report ->
                    _propertiesSheet.update {
                        if (it?.node?.id == targetId) it.copy(checksums = report, computingChecksums = false) else it
                    }
                }
                .onFailure { err ->
                    _propertiesSheet.update {
                        if (it?.node?.id == targetId) {
                            it.copy(computingChecksums = false, checksumError = err.message ?: "Checksum failed")
                        } else {
                            it
                        }
                    }
                }
        }
    }

    fun dismissProperties() {
        checksumJob?.cancel()
        _propertiesSheet.value = null
    }

    fun openDiskMap(node: TreeNode) {
        if (!node.isDirectory) return
        loadDiskMapForLocation(node.name, node.location)
    }

    fun openCurrentFolderDiskMap(paneIndex: Int) {
        val st = paneFlow(paneIndex).value
        val currentSettings = settings.value
        val loc: FileNodeLocation = if (st.currentDirPath == null) {
            if (!currentSettings.safTreeUri.isNullOrBlank()) {
                val treeUri = Uri.parse(currentSettings.safTreeUri)
                val rootId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                val docUri = if (!rootId.isNullOrBlank()) {
                    DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
                } else treeUri
                FileNodeLocation.SafNode(currentSettings.safTreeUri!!, docUri.toString(), "")
            } else {
                val velPath = fileTreeRepository.getDefaultVelocityPath()
                fileTreeRepository.resolveSafNodeForPath(velPath, currentSettings)
                    ?: FileNodeLocation.LocalFile(velPath)
            }
        } else {
            fileTreeRepository.resolveSafNodeForPath(st.currentDirPath, currentSettings)
                ?: FileNodeLocation.LocalFile(st.currentDirPath)
        }
        loadDiskMapForLocation(st.displayTitle, loc)
    }

    fun drillDownDiskMap(segment: DiskMapSegment) {
        if (!segment.isDirectory) return
        val currentLoc = _diskMapSheet.value?.location
        val nextLoc = if (currentLoc is FileNodeLocation.SafNode) {
            FileNodeLocation.SafNode(
                treeUri = currentLoc.treeUri,
                documentUri = segment.path,
                relativePath = if (currentLoc.relativePath.isBlank()) segment.name else "${currentLoc.relativePath}/${segment.name}"
            )
        } else {
            FileNodeLocation.LocalFile(segment.path)
        }
        loadDiskMapForLocation(segment.name, nextLoc)
    }

    fun dismissDiskMap() {
        diskMapJob?.cancel()
        _diskMapSheet.value = null
    }

    private fun loadDiskMapForLocation(title: String, location: FileNodeLocation) {
        diskMapJob?.cancel()
        _diskMapSheet.value = DiskMapSheetState(title = title, location = location, isLoading = true)
        diskMapJob = viewModelScope.launch {
            fileOperationsRepository.analyzeDiskMap(location)
                .onSuccess { segments ->
                    _diskMapSheet.update {
                        it?.copy(segments = segments, isLoading = false, error = null)
                    }
                }
                .onFailure { err ->
                    _diskMapSheet.update {
                        it?.copy(isLoading = false, error = err.message ?: "Unable to analyze folder")
                    }
                }
        }
    }

    fun refreshTrashEntries() {
        viewModelScope.launch {
            _trashEntries.value = trashRepository.listEntries()
        }
    }

    fun openTrash() {
        _showTrashDialog.value = true
        refreshTrashEntries()
    }

    fun dismissTrash() {
        _showTrashDialog.value = false
    }

    fun restoreTrashEntry(entryId: String) {
        val originalContentUri = _trashEntries.value.firstOrNull { it.id == entryId }?.originalContentUri
        viewModelScope.launch {
            trashRepository.restore(entryId)
                .onSuccess { restoredTarget ->
                    if (!originalContentUri.isNullOrBlank() && restoredTarget.startsWith('/')) {
                        runCatching {
                            downloadDao.updateFinalUri(
                                originalContentUri,
                                android.net.Uri.fromFile(java.io.File(restoredTarget)).toString()
                            )
                        }
                    }
                    refreshTrashEntries()
                    refreshAll()
                    _events.tryEmit(FileManagerEvent.ToastMessage("Restored item"))
                }
                .onFailure { err ->
                    _events.tryEmit(FileManagerEvent.ToastMessage("Restore failed: ${err.message}"))
                }
        }
    }

    fun deleteTrashPermanently(entryId: String) {
        viewModelScope.launch {
            trashRepository.deletePermanently(entryId)
            refreshTrashEntries()
        }
    }

    fun emptyTrash() {
        viewModelScope.launch {
            val cleared = trashRepository.emptyTrash()
            refreshTrashEntries()
            _events.tryEmit(FileManagerEvent.ToastMessage("Emptied $cleared item(s) from Trash"))
        }
    }

    private fun paneFlow(index: Int): MutableStateFlow<PaneTreeState> =
        if (index == 0) _pane0 else _pane1
}

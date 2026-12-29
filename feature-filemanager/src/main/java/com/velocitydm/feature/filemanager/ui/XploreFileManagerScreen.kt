package com.velocitydm.feature.filemanager.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velocitydm.core.storage.export.SafDocumentUtils
import com.velocitydm.core.storage.prefs.FileSortMode
import com.velocitydm.core.ui.components.NeoPopBadge
import com.velocitydm.core.ui.components.NeoPopButton
import com.velocitydm.core.ui.theme.NeoPopTypography
import com.velocitydm.core.ui.theme.ObsidianColors
import com.velocitydm.feature.filemanager.model.FileNodeLocation
import com.velocitydm.feature.filemanager.model.TreeNode
import com.velocitydm.feature.filemanager.viewer.ApkSplitInstaller
import com.velocitydm.feature.filemanager.viewer.FileViewerActivity

@Composable
fun XploreFileManagerScreen(
    modifier: Modifier = Modifier,
    isVisible: Boolean = true,
    viewModel: FileManagerViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isDualPaneVisible by viewModel.isDualPaneVisible.collectAsStateWithLifecycle()
    val activePaneIndex by viewModel.activePaneIndex.collectAsStateWithLifecycle()
    val pane0 by viewModel.pane0.collectAsStateWithLifecycle()
    val pane1 by viewModel.pane1.collectAsStateWithLifecycle()
    val pendingTransfer by viewModel.pendingTransfer.collectAsStateWithLifecycle()
    val passwordPrompt by viewModel.passwordPrompt.collectAsStateWithLifecycle()
    val createItemRequest by viewModel.createItemRequest.collectAsStateWithLifecycle()
    val renameTarget by viewModel.renameTarget.collectAsStateWithLifecycle()
    val compressTargets by viewModel.compressTargets.collectAsStateWithLifecycle()
    val deleteTargets by viewModel.deleteConfirmTargets.collectAsStateWithLifecycle()
    val contextMenuPair by viewModel.contextMenuNode.collectAsStateWithLifecycle()
    val propertiesState by viewModel.propertiesSheet.collectAsStateWithLifecycle()
    val pinnedFolders by viewModel.pinnedFolders.collectAsStateWithLifecycle()
    val diskMapState by viewModel.diskMapSheet.collectAsStateWithLifecycle()
    val safGrantPrompt by viewModel.safGrantPrompt.collectAsStateWithLifecycle()
    val trashEntries by viewModel.trashEntries.collectAsStateWithLifecycle()
    val showTrashDialog by viewModel.showTrashDialog.collectAsStateWithLifecycle()

    val legacyStoragePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshAll()
    }

    val allFilesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshAll()
    }

    val safFolderLauncher = rememberLauncherForActivityResult(
        SafDocumentUtils.OpenDocumentTreeWithHint()
    ) { uri ->
        viewModel.onSafFolderGranted(uri)
    }

    val mediaStoreApprovalLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.onMediaStoreApprovalResult(result.resultCode == Activity.RESULT_OK)
    }

    // Refresh tree when returning from All-Files permission settings or external viewer
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshAll()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var requestedMediaPermsOnce by remember { mutableStateOf(false) }

    LaunchedEffect(isVisible) {
        if (isVisible) {
            if (!requestedMediaPermsOnce) {
                requestedMediaPermsOnce = true
                val hasAllFiles = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    android.os.Environment.isExternalStorageManager()
                if (!hasAllFiles) {
                    val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        arrayOf(
                            Manifest.permission.READ_MEDIA_VIDEO,
                            Manifest.permission.READ_MEDIA_AUDIO,
                            Manifest.permission.READ_MEDIA_IMAGES
                        )
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                    } else {
                        emptyArray()
                    }
                    val missing = perms.filter {
                        androidx.core.content.ContextCompat.checkSelfPermission(
                            context,
                            it
                        ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                    }
                    if (missing.isNotEmpty()) {
                        legacyStoragePermLauncher.launch(missing.toTypedArray())
                    }
                }
            }
            viewModel.refreshAll()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { ev ->
            when (ev) {
                is FileManagerEvent.ToastMessage -> {
                    Toast.makeText(context, ev.message, Toast.LENGTH_SHORT).show()
                }
                is FileManagerEvent.LaunchViewer -> {
                    FileViewerActivity.launch(
                        context = context,
                        target = ev.target,
                        viewerType = ev.viewerType,
                        siblings = ev.siblingTargets,
                        initialIndex = ev.initialIndex
                    )
                }
                is FileManagerEvent.InstallApk -> {
                    ApkSplitInstaller.installSingleApkFromUri(
                        context = context,
                        uriString = ev.uriString,
                        fileName = ev.fileName
                    ).onFailure { err ->
                        Toast.makeText(
                            context,
                            err.localizedMessage ?: "Unable to open installer for ${ev.fileName}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                FileManagerEvent.RequestAllFilesPermission -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val intent = runCatching {
                            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                        }.getOrElse {
                            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                        }
                        runCatching { allFilesLauncher.launch(intent) }.onFailure {
                            allFilesLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                        }
                    } else {
                        legacyStoragePermLauncher.launch(
                            arrayOf(
                                Manifest.permission.READ_EXTERNAL_STORAGE,
                                Manifest.permission.WRITE_EXTERNAL_STORAGE
                            )
                        )
                    }
                }
                is FileManagerEvent.RequestSafFolderAccess -> {
                    safFolderLauncher.launch(ev.initialUriHint)
                }
                is FileManagerEvent.RequestMediaStoreApproval -> {
                    mediaStoreApprovalLauncher.launch(
                        IntentSenderRequest.Builder(ev.intentSender).build()
                    )
                }
            }
        }
    }

    val activePane = if (activePaneIndex == 0) pane0 else pane1
    val selectedNodes = remember(activePane.flatNodes, activePane.selectedIds) {
        activePane.flatNodes.filter { activePane.selectedIds.contains(it.id) }
    }
    var sortMenuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianColors.Background)
    ) {
        // Compact borderless toolbar + wide inline Search bar
        val toolbarShape = RoundedCornerShape(10.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(toolbarShape)
                .background(ObsidianColors.ElevatedCard, toolbarShape)
                .border(1.dp, ObsidianColors.HairlineBorder, toolbarShape)
                .padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            ToolbarIconTile(
                icon = Icons.Default.CreateNewFolder,
                contentDescription = "New Folder",
                active = false,
                accent = ObsidianColors.ElectricMint,
                onClick = { viewModel.requestCreateFolder(activePaneIndex) }
            )

            ToolbarIconTile(
                icon = Icons.Default.ViewAgenda,
                contentDescription = "Dual Pane",
                active = isDualPaneVisible,
                accent = ObsidianColors.ElectricMint,
                onClick = viewModel::toggleDualPane
            )

            ToolbarIconTile(
                icon = if (settings.showHiddenFiles) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                contentDescription = "Show Hidden Files",
                active = settings.showHiddenFiles,
                accent = ObsidianColors.NeoGold,
                onClick = viewModel::toggleShowHiddenFiles
            )

            ToolbarIconTile(
                icon = Icons.Default.PieChart,
                contentDescription = "Disk Map",
                active = false,
                accent = ObsidianColors.ElectricMint,
                onClick = { viewModel.openCurrentFolderDiskMap(activePaneIndex) }
            )

            ToolbarIconTile(
                icon = Icons.Default.DeleteOutline,
                contentDescription = "Trash (${trashEntries.size})",
                active = trashEntries.isNotEmpty(),
                accent = if (trashEntries.isNotEmpty()) ObsidianColors.CoralRed else ObsidianColors.OffWhite,
                onClick = viewModel::openTrash
            )

            Box {
                ToolbarIconTile(
                    icon = Icons.AutoMirrored.Filled.Sort,
                    contentDescription = "Sort (${settings.fileSortMode.name})",
                    active = false,
                    accent = ObsidianColors.OffWhite,
                    onClick = { sortMenuExpanded = true }
                )
                val menuShape = RoundedCornerShape(10.dp)
                DropdownMenu(
                    expanded = sortMenuExpanded,
                    onDismissRequest = { sortMenuExpanded = false },
                    shape = menuShape,
                    containerColor = ObsidianColors.ElevatedCard,
                    modifier = Modifier.border(1.dp, ObsidianColors.HairlineBorder, menuShape)
                ) {
                    FileSortMode.entries.forEach { mode ->
                        val isCur = settings.fileSortMode == mode
                        val nextAsc = if (isCur) !settings.fileSortAscending else true
                        DropdownMenuItem(
                            text = {
                                val arrow = if (isCur) (if (settings.fileSortAscending) " ↑" else " ↓") else ""
                                Text(
                                    text = "${mode.name}$arrow",
                                    style = NeoPopTypography.LabelUppercase.copy(
                                        color = if (isCur) ObsidianColors.ElectricMint else ObsidianColors.OffWhite
                                    )
                                )
                            },
                            onClick = {
                                sortMenuExpanded = false
                                viewModel.setSort(mode, nextAsc)
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(2.dp))

            InlineToolbarSearchField(
                query = activePane.searchQuery,
                onQueryChange = { q ->
                    if (!activePane.searchActive) {
                        viewModel.setSearchActive(activePaneIndex, true)
                    }
                    viewModel.updateSearchQuery(activePaneIndex, q)
                },
                onClear = { viewModel.setSearchActive(activePaneIndex, false) },
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Quick-Jump Pinned / Root Folders Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val activeDir = activePane.currentDirPath
            val quickShape = RoundedCornerShape(8.dp)
            val isVelocityActive = activeDir == null
            Box(
                modifier = Modifier
                    .clip(quickShape)
                    .background(
                        if (isVelocityActive) ObsidianColors.ElectricMint.copy(alpha = 0.16f) else ObsidianColors.ElevatedCard,
                        quickShape
                    )
                    .border(
                        1.dp,
                        if (isVelocityActive) ObsidianColors.ElectricMint else ObsidianColors.HairlineBorder,
                        quickShape
                    )
                    .clickable { viewModel.openFolderPath(activePaneIndex, null) }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = "VELOCITY",
                    style = NeoPopTypography.LabelUppercase.copy(
                        fontSize = 9.5.sp,
                        color = if (isVelocityActive) ObsidianColors.ElectricMint else ObsidianColors.OffWhite
                    )
                )
            }
            val internalPath = viewModel.getInternalStoragePath()
            val isInternalActive = activeDir == internalPath
            Box(
                modifier = Modifier
                    .clip(quickShape)
                    .background(
                        if (isInternalActive) ObsidianColors.CellularCyan.copy(alpha = 0.16f) else ObsidianColors.ElevatedCard,
                        quickShape
                    )
                    .border(
                        1.dp,
                        if (isInternalActive) ObsidianColors.CellularCyan else ObsidianColors.HairlineBorder,
                        quickShape
                    )
                    .clickable { viewModel.openFolderPath(activePaneIndex, internalPath) }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = "INTERNAL",
                    style = NeoPopTypography.LabelUppercase.copy(
                        fontSize = 9.5.sp,
                        color = if (isInternalActive) ObsidianColors.CellularCyan else ObsidianColors.OffWhite
                    )
                )
            }
            pinnedFolders.forEach { pin ->
                val isPinActive = activeDir == pin.path
                Row(
                    modifier = Modifier
                        .clip(quickShape)
                        .background(
                            if (isPinActive) ObsidianColors.NeoGold.copy(alpha = 0.16f) else ObsidianColors.ElevatedCard,
                            quickShape
                        )
                        .border(
                            1.dp,
                            if (isPinActive) ObsidianColors.NeoGold else ObsidianColors.HairlineBorder,
                            quickShape
                        )
                        .clickable { viewModel.openFolderPath(activePaneIndex, pin.path) }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PushPin,
                        contentDescription = null,
                        tint = ObsidianColors.NeoGold,
                        modifier = Modifier.size(11.dp)
                    )
                    Text(
                        text = pin.label.uppercase(),
                        style = NeoPopTypography.LabelUppercase.copy(
                            fontSize = 9.5.sp,
                            color = if (isPinActive) ObsidianColors.NeoGold else ObsidianColors.OffWhite
                        ),
                        maxLines = 1
                    )
                }
            }
        }

        // Tree Pane(s) — Velocity Downloads default, Dual-Pane on Copy/Move or toggle
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val useSideBySide = isDualPaneVisible && maxWidth >= 600.dp
            if (!isDualPaneVisible) {
                FileTreePane(
                    paneState = pane0,
                    isActivePane = true,
                    showPaneLabel = false,
                    onActivatePane = { viewModel.setActivePane(0) },
                    onNavigateUp = { viewModel.navigateUp(0) },
                    onNodeClick = { viewModel.onNodeClick(0, it) },
                    onNodeLongClick = { viewModel.onNodeLongPress(0, it) },
                    onToggleExpand = { viewModel.toggleExpand(0, it) },
                    onOpenMenu = { viewModel.openContextMenu(0, it) },
                    onClearSelection = { viewModel.clearSelection(0) },
                    onCollapseAll = { viewModel.collapseAll(0) },
                    onRefresh = viewModel::refreshAll,
                    modifier = Modifier.fillMaxSize()
                )
            } else if (useSideBySide) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FileTreePane(
                        paneState = pane0,
                        isActivePane = activePaneIndex == 0,
                        showPaneLabel = true,
                        onActivatePane = { viewModel.setActivePane(0) },
                        onNavigateUp = { viewModel.navigateUp(0) },
                        onNodeClick = { viewModel.onNodeClick(0, it) },
                        onNodeLongClick = { viewModel.onNodeLongPress(0, it) },
                        onToggleExpand = { viewModel.toggleExpand(0, it) },
                        onOpenMenu = { viewModel.openContextMenu(0, it) },
                        onClearSelection = { viewModel.clearSelection(0) },
                        onCollapseAll = { viewModel.collapseAll(0) },
                        onRefresh = viewModel::refreshAll,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                    FileTreePane(
                        paneState = pane1,
                        isActivePane = activePaneIndex == 1,
                        showPaneLabel = true,
                        onActivatePane = { viewModel.setActivePane(1) },
                        onNavigateUp = { viewModel.navigateUp(1) },
                        onNodeClick = { viewModel.onNodeClick(1, it) },
                        onNodeLongClick = { viewModel.onNodeLongPress(1, it) },
                        onToggleExpand = { viewModel.toggleExpand(1, it) },
                        onOpenMenu = { viewModel.openContextMenu(1, it) },
                        onClearSelection = { viewModel.clearSelection(1) },
                        onCollapseAll = { viewModel.collapseAll(1) },
                        onRefresh = viewModel::refreshAll,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FileTreePane(
                        paneState = pane0,
                        isActivePane = activePaneIndex == 0,
                        showPaneLabel = true,
                        onActivatePane = { viewModel.setActivePane(0) },
                        onNavigateUp = { viewModel.navigateUp(0) },
                        onNodeClick = { viewModel.onNodeClick(0, it) },
                        onNodeLongClick = { viewModel.onNodeLongPress(0, it) },
                        onToggleExpand = { viewModel.toggleExpand(0, it) },
                        onOpenMenu = { viewModel.openContextMenu(0, it) },
                        onClearSelection = { viewModel.clearSelection(0) },
                        onCollapseAll = { viewModel.collapseAll(0) },
                        onRefresh = viewModel::refreshAll,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                    FileTreePane(
                        paneState = pane1,
                        isActivePane = activePaneIndex == 1,
                        showPaneLabel = true,
                        onActivatePane = { viewModel.setActivePane(1) },
                        onNavigateUp = { viewModel.navigateUp(1) },
                        onNodeClick = { viewModel.onNodeClick(1, it) },
                        onNodeLongClick = { viewModel.onNodeLongPress(1, it) },
                        onToggleExpand = { viewModel.toggleExpand(1, it) },
                        onOpenMenu = { viewModel.openContextMenu(1, it) },
                        onClearSelection = { viewModel.clearSelection(1) },
                        onCollapseAll = { viewModel.collapseAll(1) },
                        onRefresh = viewModel::refreshAll,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
            }
        }

        // Contextual Operation Bar (shown only during active Copy/Move or multi-select)
        val bottomBarShape = RoundedCornerShape(10.dp)
        val activeTransfer = pendingTransfer
        if (activeTransfer != null) {
            Spacer(modifier = Modifier.height(6.dp))
            val verb = if (activeTransfer.isMove) "MOVE" else "COPY"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(bottomBarShape)
                    .background(ObsidianColors.ElevatedCard, bottomBarShape)
                    .border(1.dp, ObsidianColors.ElectricMint, bottomBarShape)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "$verb ${activeTransfer.sources.size} ITEM(S)",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.ElectricMint),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Pick folder & tap PASTE",
                        style = NeoPopTypography.MetricSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                NeoPopButton(
                    onClick = viewModel::clearPendingTransfer,
                    faceColor = ObsidianColors.SubtleSurface,
                    edgeColor = ObsidianColors.HairlineBorder,
                    bottomEdgeColor = ObsidianColors.Background,
                    height = 38.dp,
                    modifier = Modifier.width(96.dp)
                ) {
                    Text(
                        "CANCEL",
                        style = NeoPopTypography.LabelUppercase.copy(
                            fontSize = 10.sp,
                            letterSpacing = 0.5.sp
                        ),
                        maxLines = 1,
                        softWrap = false
                    )
                }
                NeoPopButton(
                    onClick = { viewModel.pasteIntoFocusedOrOtherPane(activePaneIndex) },
                    faceColor = ObsidianColors.ElectricMint,
                    edgeColor = ObsidianColors.ElectricMintDim,
                    bottomEdgeColor = ObsidianColors.ElectricMintDim,
                    height = 38.dp,
                    modifier = Modifier.width(102.dp)
                ) {
                    Icon(
                        Icons.Default.ContentPaste,
                        null,
                        tint = ObsidianColors.Background,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        "PASTE",
                        style = NeoPopTypography.LabelUppercase.copy(
                            color = ObsidianColors.Background,
                            fontSize = 10.sp
                        ),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        } else if (selectedNodes.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(bottomBarShape)
                    .background(ObsidianColors.ElevatedCard, bottomBarShape)
                    .border(1.dp, ObsidianColors.ElectricMint.copy(alpha = 0.6f), bottomBarShape)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                NeoPopBadge(text = "${selectedNodes.size} SEL", accentColor = ObsidianColors.ElectricMint, filled = true)
                BottomActionButton(Icons.Default.SelectAll, "ALL", ObsidianColors.CellularCyan) {
                    viewModel.selectAll(activePaneIndex)
                }
                BottomActionButton(Icons.Default.ContentCopy, "COPY", ObsidianColors.OffWhite) {
                    viewModel.stageTransfer(activePaneIndex, selectedNodes, isMove = false)
                }
                BottomActionButton(Icons.AutoMirrored.Filled.DriveFileMove, "MOVE", ObsidianColors.OffWhite) {
                    viewModel.stageTransfer(activePaneIndex, selectedNodes, isMove = true)
                }
                BottomActionButton(Icons.Default.FolderZip, "ZIP", ObsidianColors.NeoGold) {
                    viewModel.requestCompress(selectedNodes)
                }
                BottomActionButton(Icons.Default.Share, "SHARE", ObsidianColors.ElectricMint) {
                    viewModel.shareNodes(selectedNodes)
                }
                if (selectedNodes.size == 1) {
                    BottomActionButton(Icons.Default.Edit, "RENAME", ObsidianColors.OffWhite) {
                        viewModel.requestRename(selectedNodes.first())
                    }
                    BottomActionButton(Icons.Default.Info, "INFO", ObsidianColors.CellularCyan) {
                        viewModel.openProperties(selectedNodes.first())
                    }
                }
                BottomActionButton(Icons.Default.Delete, "DELETE", ObsidianColors.CoralRed) {
                    viewModel.requestDelete(selectedNodes)
                }
                BottomActionButton(Icons.Default.Close, "CLEAR", ObsidianColors.MutedText) {
                    viewModel.clearSelection(activePaneIndex)
                }
            }
        }
    }

    // --- Dialogs & Compact Context Sheet ---
    contextMenuPair?.let { (paneIdx, node) ->
        val isBrowsableDir = node.isDirectory && (
            node.location is FileNodeLocation.LocalFile ||
                node.location is FileNodeLocation.SafNode
            )
        val canPinDir = isBrowsableDir && viewModel.resolveLocalPathForPin(node) != null
        val supportsHide = node.location is FileNodeLocation.LocalFile ||
            node.location is FileNodeLocation.MediaStoreItem ||
            node.location is FileNodeLocation.SafNode
        NodeContextSheet(
            node = node,
            isPinned = canPinDir && viewModel.isFolderPinned(node),
            onDismiss = viewModel::dismissContextMenu,
            onOpenWithExternal = { viewModel.openWithExternal(node) },
            onCopy = { viewModel.stageTransfer(paneIdx, listOf(node), isMove = false) },
            onMove = { viewModel.stageTransfer(paneIdx, listOf(node), isMove = true) },
            onZip = { viewModel.requestCompress(listOf(node)) },
            onRename = { viewModel.requestRename(node) },
            onToggleHidden = if (supportsHide) ({ viewModel.toggleHidden(node) }) else null,
            onShare = { viewModel.shareNodes(listOf(node)) },
            onProperties = { viewModel.openProperties(node) },
            onTogglePin = if (canPinDir) ({ viewModel.togglePinFolder(node) }) else null,
            onDiskMap = if (isBrowsableDir) ({ viewModel.openDiskMap(node) }) else null,
            onDelete = { viewModel.requestDelete(listOf(node)) }
        )
    }

    passwordPrompt?.let { req ->
        when (req) {
            is PasswordPromptRequest.UnlockArchive -> {
                PasswordUnlockDialog(
                    title = "ARCHIVE PASSWORD",
                    subtitle = "Enter password for \"${req.node.name}\"",
                    wrongPassword = req.wrongPassword,
                    onDismiss = viewModel::dismissPasswordPrompt,
                    onSubmit = viewModel::submitPasswordPrompt
                )
            }
        }
    }

    createItemRequest?.let { req ->
        SingleInputDialog(
            title = if (req.isFolder) "NEW FOLDER" else "NEW TEXT FILE",
            label = if (req.isFolder) "Folder name in ${req.parentNode.name}" else "File name (e.g. notes.txt)",
            initialValue = if (req.isFolder) "" else "notes.txt",
            confirmLabel = "CREATE",
            onDismiss = viewModel::dismissCreateItemDialog,
            onConfirm = viewModel::submitCreateItem
        )
    }

    renameTarget?.let { target ->
        SingleInputDialog(
            title = "RENAME",
            label = "New name",
            initialValue = target.name,
            confirmLabel = "RENAME",
            onDismiss = viewModel::dismissRename,
            onConfirm = viewModel::submitRename
        )
    }

    compressTargets?.let { targets ->
        val defaultName = if (targets.size == 1) {
            val base = targets.first().name.substringBeforeLast('.').ifBlank { targets.first().name }
            "$base.zip"
        } else {
            "archive.zip"
        }
        CompressZipDialog(
            defaultName = defaultName,
            itemCount = targets.size,
            onDismiss = viewModel::dismissCompressDialog,
            onConfirm = viewModel::submitCompress
        )
    }

    deleteTargets?.let { targets ->
        DeleteNodesConfirmDialog(
            targets = targets,
            onDismiss = viewModel::dismissDeleteConfirm,
            onConfirm = { permanent -> viewModel.confirmDelete(permanent) }
        )
    }

    safGrantPrompt?.let { prompt ->
        SafGrantPromptDialog(
            state = prompt,
            onDismiss = viewModel::dismissSafGrantPrompt,
            onGrantAccess = viewModel::confirmSafGrantPrompt
        )
    }

    propertiesState?.let { st ->
        PropertiesDialog(
            state = st,
            onComputeChecksums = viewModel::computePropertiesChecksums,
            onDismiss = viewModel::dismissProperties
        )
    }

    diskMapState?.let { dm ->
        DiskMapDialog(
            state = dm,
            onDrillDown = viewModel::drillDownDiskMap,
            onDismiss = viewModel::dismissDiskMap
        )
    }

    if (showTrashDialog) {
        TrashDialog(
            entries = trashEntries,
            onRestore = viewModel::restoreTrashEntry,
            onDeleteForever = viewModel::deleteTrashPermanently,
            onEmptyTrash = viewModel::emptyTrash,
            onDismiss = viewModel::dismissTrash
        )
    }
}

@Composable
private fun FileTreePane(
    paneState: PaneTreeState,
    isActivePane: Boolean,
    showPaneLabel: Boolean,
    onActivatePane: () -> Unit,
    onNavigateUp: () -> Unit,
    onNodeClick: (TreeNode) -> Unit,
    onNodeLongClick: (TreeNode) -> Unit,
    onToggleExpand: (TreeNode) -> Unit,
    onOpenMenu: (TreeNode) -> Unit,
    onClearSelection: () -> Unit,
    onCollapseAll: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    val paneShape = RoundedCornerShape(12.dp)
    val borderColor = if (showPaneLabel && isActivePane) {
        ObsidianColors.ElectricMint.copy(alpha = 0.7f)
    } else {
        ObsidianColors.HairlineBorder
    }

    val displayedNodes = paneState.searchResults ?: paneState.flatNodes

    Column(
        modifier = modifier
            .clip(paneShape)
            .background(ObsidianColors.Background, paneShape)
            .border(1.dp, borderColor, paneShape)
            .clickable(enabled = showPaneLabel && !isActivePane) { onActivatePane() }
    ) {
        // Pane header with UP arrow + current path
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianColors.ElevatedCard)
                .border(1.dp, ObsidianColors.HairlineBorder)
                .padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(
                onClick = onNavigateUp,
                enabled = paneState.canGoUp,
                modifier = Modifier.size(26.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.ArrowUpward,
                    contentDescription = "Up directory",
                    tint = if (paneState.canGoUp) ObsidianColors.ElectricMint else ObsidianColors.MutedText.copy(alpha = 0.35f),
                    modifier = Modifier.size(16.dp)
                )
            }

            if (showPaneLabel) {
                NeoPopBadge(
                    text = "P${paneState.paneIndex + 1}",
                    accentColor = if (isActivePane) ObsidianColors.ElectricMint else ObsidianColors.MutedText,
                    filled = isActivePane
                )
            }
            Text(
                text = if (paneState.searchResults != null) {
                    "RESULTS (${paneState.searchResults.size})"
                } else {
                    paneState.displayTitle
                },
                style = NeoPopTypography.MetricSmall.copy(
                    color = if (isActivePane) ObsidianColors.PureWhite else ObsidianColors.MutedText
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (paneState.selectedIds.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(ObsidianColors.ElectricMint.copy(alpha = 0.14f))
                        .clickable { onClearSelection() }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        "${paneState.selectedIds.size} SEL",
                        style = NeoPopTypography.LabelUppercase.copy(
                            color = ObsidianColors.ElectricMint,
                            fontSize = 9.sp
                        )
                    )
                }
            }
            IconButton(onClick = onCollapseAll, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Default.UnfoldLess, "Collapse all", tint = ObsidianColors.MutedText, modifier = Modifier.size(15.dp))
            }
            IconButton(onClick = onRefresh, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Default.Refresh, "Refresh", tint = ObsidianColors.ElectricMint, modifier = Modifier.size(15.dp))
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp)
        ) {
            items(displayedNodes, key = { "${paneState.paneIndex}:${it.id}" }) { node ->
                TreeNodeRow(
                    node = node,
                    isSelected = paneState.selectedIds.contains(node.id),
                    isActiveFocus = paneState.activeFocusId == node.id,
                    onClick = { onNodeClick(node) },
                    onLongClick = { onNodeLongClick(node) },
                    onToggleExpand = { onToggleExpand(node) },
                    onOpenMenu = { onOpenMenu(node) }
                )
            }
        }
    }
}

@Composable
private fun ToolbarIconTile(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .size(width = 30.dp, height = 34.dp)
            .clip(RoundedCornerShape(7.dp))
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (active) accent else ObsidianColors.OffWhite.copy(alpha = 0.85f),
            modifier = Modifier.size(18.dp)
        )
        if (active) {
            Spacer(modifier = Modifier.height(2.dp))
            Box(
                modifier = Modifier
                    .size(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accent)
            )
        }
    }
}

@Composable
private fun InlineToolbarSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    val active = query.isNotEmpty()
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = modifier
            .height(34.dp)
            .clip(shape)
            .background(ObsidianColors.Background, shape)
            .border(
                1.dp,
                if (active) ObsidianColors.CellularCyan else ObsidianColors.HairlineBorder,
                shape
            )
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = "Search",
            tint = if (active) ObsidianColors.CellularCyan else ObsidianColors.MutedText,
            modifier = Modifier.size(17.dp)
        )
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart
        ) {
            if (query.isEmpty()) {
                Text(
                    text = "Search...",
                    style = NeoPopTypography.BodyMedium.copy(
                        fontSize = 12.sp,
                        color = ObsidianColors.MutedText
                    ),
                    maxLines = 1
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = NeoPopTypography.BodyMedium.copy(
                    fontSize = 12.5.sp,
                    color = ObsidianColors.PureWhite
                ),
                cursorBrush = SolidColor(ObsidianColors.CellularCyan),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (active) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Clear search",
                tint = ObsidianColors.MutedText,
                modifier = Modifier
                    .size(16.dp)
                    .clickable(onClick = onClear)
            )
        }
    }
}

@Composable
private fun BottomActionButton(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(ObsidianColors.SubtleSurface, shape)
            .border(1.dp, accent.copy(alpha = 0.4f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(icon, null, tint = accent, modifier = Modifier.size(15.dp))
        Text(
            text = label,
            style = NeoPopTypography.LabelUppercase.copy(
                fontSize = 10.sp,
                color = accent
            ),
            maxLines = 1
        )
    }
}

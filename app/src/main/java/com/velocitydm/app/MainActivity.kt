package com.velocitydm.app

import android.Manifest
import android.app.SearchManager
import android.app.TimePickerDialog
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.format.DateUtils
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import com.velocitydm.core.storage.export.SafDocumentUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.AutoDelete
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Downloading
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.velocitydm.core.storage.db.DownloadEntity
import com.velocitydm.core.storage.export.TrashEntry
import com.velocitydm.core.storage.model.DownloadScheduleHelper
import com.velocitydm.core.storage.model.DownloadSourceType
import com.velocitydm.core.storage.model.DownloadStatus
import com.velocitydm.core.storage.prefs.BrowserSearchEngine
import com.velocitydm.core.storage.prefs.DownloadsViewMode
import com.velocitydm.core.storage.prefs.VelocitySettings
import com.velocitydm.core.ui.components.NeoPopBadge
import com.velocitydm.core.ui.components.NeoPopButton
import com.velocitydm.core.ui.components.NeoPopCard
import com.velocitydm.core.ui.components.NeoPopSwitch
import com.velocitydm.core.ui.components.SegmentedSplitProgressBar
import com.velocitydm.core.ui.theme.NeoPopTypography
import com.velocitydm.core.ui.theme.ObsidianColors
import com.velocitydm.core.ui.theme.VelocityIcons
import com.velocitydm.core.ui.theme.VelocityTheme
import com.velocitydm.core.ui.util.Formatters
import com.velocitydm.engine.aria2.TorrentFileInfo
import com.velocitydm.engine.netmerge.NetMergeSnapshot
import com.velocitydm.feature.browser.BrowserMediaPlaybackService
import com.velocitydm.feature.browser.ClearBrowsingDataDialog
import com.velocitydm.feature.browser.SmartBrowserScreen
import com.velocitydm.feature.filemanager.data.FileTypeClassifier
import com.velocitydm.feature.filemanager.model.FileCategory
import com.velocitydm.feature.filemanager.ui.TrashDialog
import com.velocitydm.feature.filemanager.ui.XploreFileManagerScreen
import com.velocitydm.feature.filemanager.ui.getCachedApkIconBitmap
import com.velocitydm.feature.filemanager.ui.loadApkIconBitmap
import com.velocitydm.feature.filemanager.ui.resolveFileCategoryVisual
import com.velocitydm.feature.filemanager.viewer.FileViewerActivity
import com.velocitydm.feature.filemanager.viewer.MusicPlaybackController
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class NavTab(val label: String, val icon: ImageVector) {
    DOWNLOADS("DOWNLOADS", Icons.Default.Download),
    BROWSER("BROWSER", Icons.Default.Language),
    CONTROL("CONTROL", Icons.Default.Settings)
}

internal enum class MainIntentRoute {
    OPEN_BROWSER,
    OPEN_TAB,
    LAUNCH_INTERCEPTOR,
    NONE
}

internal data class MainIntentResolution(
    val route: MainIntentRoute,
    val tab: NavTab? = null,
    val urlOrQuery: String? = null
)

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_OPEN_BROWSER_URL = "extra_open_browser_url"

        fun openUrlInBrowser(context: Context, url: String) {
            val intent = Intent(context, MainActivity::class.java).apply {
                putExtra(EXTRA_OPEN_BROWSER_URL, url)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            context.startActivity(intent)
        }
    }

    private val requestedTabState = mutableStateOf<NavTab?>(null)
    private val requestedBrowserUrlState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestMaxRefreshRate()
        if (savedInstanceState == null) {
            handleTabIntent(intent)
        }
        setContent {
            VelocityTheme {
                VelocityAppShell(
                    requestedTab = requestedTabState.value,
                    onConsumeRequestedTab = { requestedTabState.value = null },
                    requestedBrowserUrl = requestedBrowserUrlState.value,
                    onConsumeRequestedBrowserUrl = { requestedBrowserUrlState.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleTabIntent(intent)
    }

    private fun handleTabIntent(intent: Intent?) {
        if (intent == null) return
        val resolution = resolveMainTabIntent(
            action = intent.action,
            explicitBrowserUrl = intent.getStringExtra(EXTRA_OPEN_BROWSER_URL),
            openTabName = intent.getStringExtra(BrowserMediaPlaybackService.EXTRA_OPEN_TAB),
            dataString = intent.dataString,
            searchQuery = intent.getStringExtra(SearchManager.QUERY)
        )
        when (resolution.route) {
            MainIntentRoute.OPEN_BROWSER -> {
                requestedBrowserUrlState.value = resolution.urlOrQuery
                requestedTabState.value = NavTab.BROWSER
            }
            MainIntentRoute.OPEN_TAB -> {
                requestedTabState.value = resolution.tab
            }
            MainIntentRoute.LAUNCH_INTERCEPTOR -> {
                val url = resolution.urlOrQuery ?: return
                IntentInterceptorActivity.launch(this, url = url)
            }
            MainIntentRoute.NONE -> Unit
        }
    }

    @Suppress("DEPRECATION")
    private fun requestMaxRefreshRate() {
        runCatching {
            val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                windowManager.defaultDisplay
            } ?: return
            val currentMode = activeDisplay.mode
            val bestMode = activeDisplay.supportedModes
                .filter {
                    it.physicalWidth == currentMode.physicalWidth &&
                        it.physicalHeight == currentMode.physicalHeight
                }
                .maxByOrNull { it.refreshRate }
            if (bestMode != null && bestMode.modeId != currentMode.modeId) {
                window.attributes = window.attributes.apply {
                    preferredDisplayModeId = bestMode.modeId
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        preferredRefreshRate = bestMode.refreshRate
                    }
                }
            }
        }
    }
}

@Composable
private fun VelocityAppShell(
    requestedTab: NavTab? = null,
    onConsumeRequestedTab: () -> Unit = {},
    requestedBrowserUrl: String? = null,
    onConsumeRequestedBrowserUrl: () -> Unit = {},
    viewModel: MainViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val netSnapshot by viewModel.netMergeSnapshot.collectAsStateWithLifecycle()
    val ytDlpStatus by viewModel.ytDlpStatus.collectAsStateWithLifecycle()
    val isFilterUpdating by viewModel.isFilterUpdating.collectAsStateWithLifecycle()
    val filterStatusText by viewModel.filterStatusText.collectAsStateWithLifecycle()
    val zipPasswordPrompt by viewModel.zipPasswordPrompt.collectAsStateWithLifecycle()
    val extractingIds by viewModel.extractingIds.collectAsStateWithLifecycle()
    val deletedDownloadIds by viewModel.deletedDownloadIds.collectAsStateWithLifecycle()
    val trashEntries by viewModel.trashEntries.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    var selectedTab by remember { mutableStateOf(NavTab.DOWNLOADS) }
    var settingsReturnTab by remember { mutableStateOf(NavTab.DOWNLOADS) }
    var showAddUrlDialog by remember { mutableStateOf(false) }
    var showBatteryRationaleDialog by remember { mutableStateOf(false) }
    var batteryOptGranted by remember {
        mutableStateOf(BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context))
    }
    var allFilesGranted by remember {
        mutableStateOf(hasAllFilesAccessPermission(context))
    }
    var currentDownloadsPage by remember { mutableIntStateOf(0) }
    val uiScope = rememberCoroutineScope()

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.syncDeletedDownloads()
                batteryOptGranted = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
                allFilesGranted = hasAllFilesAccessPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(selectedTab, currentDownloadsPage) {
        if (selectedTab == NavTab.DOWNLOADS) {
            viewModel.syncDeletedDownloads()
        }
    }

    LaunchedEffect(requestedTab) {
        if (requestedTab != null) {
            selectedTab = requestedTab
            onConsumeRequestedTab()
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        uiScope.launch {
            if (!BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context) &&
                viewModel.shouldPromptBatteryOptimization()
            ) {
                showBatteryRationaleDialog = true
            }
        }
    }
    val storageImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            showAddUrlDialog = false
            viewModel.enqueueFromStorage(uri)
        }
    }

    LaunchedEffect(Unit) {
        val needsNotifPrompt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        } else {
            false
        }
        if (needsNotifPrompt) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (!BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context) &&
            viewModel.shouldPromptBatteryOptimization()
        ) {
            showBatteryRationaleDialog = true
        }
    }

    LaunchedEffect(Unit) {
        viewModel.uiMessages.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    BackHandler(enabled = selectedTab == NavTab.BROWSER || selectedTab == NavTab.CONTROL) {
        selectedTab = if (selectedTab == NavTab.CONTROL) settingsReturnTab else NavTab.DOWNLOADS
    }

    Scaffold(
        containerColor = ObsidianColors.Background
    ) { innerPadding ->
        val browserAlpha by animateFloatAsState(
            targetValue = if (selectedTab == NavTab.BROWSER) 1f else 0f,
            animationSpec = tween(durationMillis = 180),
            label = "browser_alpha"
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(if (selectedTab == NavTab.BROWSER) 1f else 0f)
                    .graphicsLayer { alpha = browserAlpha }
            ) {
                SmartBrowserScreen(
                    mediaSnifferEnabled = settings.mediaSnifferEnabled,
                    adBlockEnabled = settings.adBlockEnabled,
                    onToggleAdBlock = viewModel::setAdBlockEnabled,
                    blockAdultContent = settings.blockAdultContent,
                    onToggleBlockAdultContent = viewModel::setBlockAdultContent,
                    bottomAddressBar = settings.browserBottomAddressBar,
                    searchQueryUrlPrefix = settings.searchEngine.queryUrlPrefix,
                    forceDarkWeb = settings.forceDarkWeb,
                    onToggleForceDarkWeb = viewModel::setForceDarkWeb,
                    isTabActive = selectedTab == NavTab.BROWSER,
                    onExitBrowser = { selectedTab = NavTab.DOWNLOADS },
                    onOpenSettings = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        settingsReturnTab = NavTab.BROWSER
                        selectedTab = NavTab.CONTROL
                    },
                    onBatchDownload = viewModel::enqueueBatchFromBrowser,
                    onResolvePageMedia = viewModel::resolveSocialMediaFormats,
                    externalUrlToOpen = requestedBrowserUrl,
                    onConsumeExternalUrl = onConsumeRequestedBrowserUrl,
                    onCaptureDownload = { capture ->
                        IntentInterceptorActivity.launch(
                            context = context,
                            url = capture.url,
                            fileName = capture.fileName,
                            cookies = capture.cookies,
                            userAgent = capture.userAgent,
                            referer = capture.referer,
                            fromInAppBrowser = true,
                            preselectedFormatId = capture.preselectedFormatId
                        )
                    }
                )
            }

            AnimatedVisibility(
                visible = selectedTab == NavTab.DOWNLOADS,
                enter = fadeIn(tween(180)) + slideInHorizontally(tween(200)) { -it / 14 },
                exit = fadeOut(tween(140)) + slideOutHorizontally(tween(160)) { -it / 14 },
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(1f)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(ObsidianColors.Background)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { focusManager.clearFocus(force = true) }
                ) {
                    DownloadsScreen(
                        downloads = downloads,
                        netSnapshot = netSnapshot,
                        settings = settings,
                        extractingIds = extractingIds,
                        deletedDownloadIds = deletedDownloadIds,
                        initialPage = currentDownloadsPage,
                        onOpenSettings = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            settingsReturnTab = NavTab.DOWNLOADS
                            selectedTab = NavTab.CONTROL
                        },
                        onCurrentPageChanged = { currentDownloadsPage = it },
                        onToggleTurboMerge = viewModel::setTurboMerge,
                        onPause = viewModel::pause,
                        onResume = viewModel::resume,
                        onPauseAll = viewModel::pauseAll,
                        onResumeAll = viewModel::resumeAll,
                        onDelete = { entity, deleteFromStorage, permanent ->
                            viewModel.delete(entity, deleteFromStorage, permanent)
                        },
                        onOpenFile = { viewModel.openDownloadedFile(context, it) },
                        onOpenFileWithExternal = { viewModel.openDownloadedFileWithExternal(context, it) },
                        onRedownload = { viewModel.redownloadDeletedFile(it) },
                        onExtractZip = { viewModel.extractZip(it) },
                        onRefreshLink = { entity, newUrl, newReferer ->
                            viewModel.refreshDownloadLink(entity, newUrl, newReferer)
                        },
                        onLoadTorrentFiles = viewModel::getTorrentFiles,
                        onUpdateTorrentFiles = viewModel::updateTorrentSelectedFiles,
                        onToggleTorrentSequential = viewModel::toggleTorrentSequential
                    )
                }
            }

            AnimatedVisibility(
                visible = selectedTab == NavTab.CONTROL,
                enter = fadeIn(tween(180)) + slideInHorizontally(tween(200)) { it / 14 },
                exit = fadeOut(tween(140)) + slideOutHorizontally(tween(160)) { it / 14 },
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(1f)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(ObsidianColors.Background)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { focusManager.clearFocus(force = true) }
                ) {
                    ControlScreen(
                        snapshot = netSnapshot,
                        settings = settings,
                        ytDlpStatus = ytDlpStatus,
                        isFilterUpdating = isFilterUpdating,
                        filterStatusText = filterStatusText,
                        onBack = { selectedTab = settingsReturnTab },
                        onToggleTurboMerge = viewModel::setTurboMerge,
                        onResetCellular = viewModel::resetCellularUsage,
                        onSelectSafUri = { uri ->
                            if (uri != null) {
                                val persisted = runCatching {
                                    context.contentResolver.takePersistableUriPermission(
                                        uri,
                                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                    )
                                }.isSuccess
                                if (!persisted) {
                                    Toast.makeText(
                                        context,
                                        "Unable to persist folder permission",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    return@ControlScreen
                                }
                            }
                            viewModel.setSafTreeUri(uri?.toString())
                        },
                        onMaxConnectionsChange = viewModel::setMaxConnections,
                        onMaxConcurrentDownloadsChange = viewModel::setMaxConcurrentDownloads,
                        onToggleTorrentSequential = viewModel::setTorrentSequentialDownload,
                        onSpeedLimitKbpsChange = viewModel::setGlobalSpeedLimitKbps,
                        onToggleScheduleEnabled = viewModel::setScheduleEnabled,
                        onScheduleWindowChange = viewModel::setScheduleWindow,
                        onToggleAutoRetry = viewModel::setAutoRetryEnabled,
                        onCellularCapChange = viewModel::setCellularCapMb,
                        onToggleMediaSniffer = viewModel::setMediaSnifferEnabled,
                        onToggleAdBlock = viewModel::setAdBlockEnabled,
                        onToggleBlockAdultContent = viewModel::setBlockAdultContent,
                        onUpdateFilterLists = viewModel::updateFilterLists,
                        onToggleBrowserBottomAddressBar = viewModel::setBrowserBottomAddressBar,
                        onSearchEngineChange = viewModel::setSearchEngine,
                        onToggleForceDarkWeb = viewModel::setForceDarkWeb,
                        onClearBrowsingData = viewModel::clearBrowsingData,
                        onToggleAutoExtractZip = viewModel::setAutoExtractZip,
                        onToggleDeleteZipAfterExtract = viewModel::setDeleteZipAfterExtract,
                        onToggleAutoSortByCategory = viewModel::setAutoSortByCategory,
                        onToggleDeleteFileFromStorageOnRemove = viewModel::setDeleteFileFromStorageOnRemove,
                        onDownloadsViewModeChange = viewModel::setDownloadsViewMode,
                        onUpdateYtDlp = viewModel::updateYtDlp,
                        batteryOptGranted = batteryOptGranted,
                        onRequestBatteryOptimization = {
                            BatteryOptimizationHelper.launchBatteryOptimizationRequest(context)
                        },
                        allFilesGranted = allFilesGranted,
                        onRequestAllFilesAccess = {
                            launchAllFilesAccessSettings(context)
                        },
                        trashEntries = trashEntries,
                        onRefreshTrash = viewModel::refreshTrashEntries,
                        onRestoreTrash = viewModel::restoreTrashEntry,
                        onDeleteTrashForever = viewModel::deleteTrashPermanently,
                        onEmptyTrash = viewModel::emptyTrash
                    )
                }
            }

            // Bottom-right Action Buttons on Downloads screen: Browser (left) + '+' Add URL (right)
            val showFloatingActions = selectedTab == NavTab.DOWNLOADS &&
                !(settings.downloadsViewMode == DownloadsViewMode.FILE_MANAGER && currentDownloadsPage == 1)
            val actionShape = RoundedCornerShape(18.dp)
            androidx.compose.animation.AnimatedVisibility(
                visible = showFloatingActions,
                enter = fadeIn(tween(180)) + scaleIn(spring(dampingRatio = 0.75f, stiffness = 450f)),
                exit = fadeOut(tween(140)) + scaleOut(tween(140)),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 16.dp, bottom = 12.dp)
                    .zIndex(2f)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Browser button (left of '+' button)
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                selectedTab = NavTab.BROWSER
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .offset(y = 3.dp)
                                .clip(actionShape)
                                .background(ObsidianColors.StrongBorder, actionShape)
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .clip(actionShape)
                                .background(ObsidianColors.ElevatedCard, actionShape)
                                .border(1.dp, ObsidianColors.HairlineBorder, actionShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Language,
                                contentDescription = "Open Browser",
                                tint = ObsidianColors.ElectricMint,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    // '+' Add URL button
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                showAddUrlDialog = true
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .offset(y = 3.dp)
                                .clip(actionShape)
                                .background(ObsidianColors.ElectricMintDim, actionShape)
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .clip(actionShape)
                                .background(ObsidianColors.ElectricMint, actionShape)
                                .border(1.dp, ObsidianColors.HairlineBorder, actionShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Add URL",
                                tint = ObsidianColors.Background,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddUrlDialog) {
        AddUrlDialog(
            onDismiss = { showAddUrlDialog = false },
            onImportFromStorage = { storageImportLauncher.launch(arrayOf("*/*")) },
            onSubmit = { url ->
                showAddUrlDialog = false
                IntentInterceptorActivity.launch(context = context, url = url)
            }
        )
    }

    zipPasswordPrompt?.let { promptState ->
        ZipPasswordDialog(
            fileName = promptState.entity.fileName,
            wrongPassword = promptState.wrongPassword,
            onDismiss = viewModel::dismissZipPrompt,
            onSubmit = { password ->
                viewModel.extractZip(promptState.entity, password = password)
            }
        )
    }

    if (showBatteryRationaleDialog) {
        BatteryOptimizationRationaleDialog(
            onDismiss = {
                viewModel.markBatteryOptimizationPrompted()
                showBatteryRationaleDialog = false
            },
            onAllow = {
                viewModel.markBatteryOptimizationPrompted()
                showBatteryRationaleDialog = false
                BatteryOptimizationHelper.launchBatteryOptimizationRequest(context)
            }
        )
    }
}

@Composable
private fun DownloadsScreen(
    downloads: List<DownloadEntity>,
    netSnapshot: NetMergeSnapshot,
    settings: VelocitySettings,
    extractingIds: Set<String>,
    deletedDownloadIds: Set<String>,
    initialPage: Int = 0,
    onOpenSettings: () -> Unit,
    onCurrentPageChanged: (Int) -> Unit,
    onToggleTurboMerge: (Boolean) -> Unit,
    onPause: (DownloadEntity) -> Unit,
    onResume: (DownloadEntity) -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onDelete: (DownloadEntity, Boolean, Boolean) -> Unit,
    onOpenFile: (DownloadEntity) -> Unit,
    onOpenFileWithExternal: (DownloadEntity) -> Unit,
    onRedownload: (DownloadEntity) -> Unit,
    onExtractZip: (DownloadEntity) -> Unit,
    onRefreshLink: (DownloadEntity, String, String?) -> Unit,
    onLoadTorrentFiles: suspend (String) -> List<TorrentFileInfo>,
    onUpdateTorrentFiles: (DownloadEntity, List<Int>) -> Unit,
    onToggleTorrentSequential: (DownloadEntity, Boolean) -> Unit
) {
    val context = LocalContext.current
    val musicController = remember(context) { MusicPlaybackController.getInstance(context) }
    val musicState by musicController.state.collectAsStateWithLifecycle()
    val pagerState = rememberPagerState(initialPage = initialPage.coerceIn(0, 1), pageCount = { 2 })
    val scope = rememberCoroutineScope()
    var refreshTarget by remember { mutableStateOf<DownloadEntity?>(null) }
    var torrentFilesTarget by remember { mutableStateOf<DownloadEntity?>(null) }
    val isFileManagerMode = settings.downloadsViewMode == DownloadsViewMode.FILE_MANAGER
    val filters = listOf("DOWNLOAD", "FILES")

    LaunchedEffect(pagerState.currentPage) {
        onCurrentPageChanged(pagerState.currentPage)
    }

    val activeDownloads = remember(downloads) {
        downloads.filter { it.status == DownloadStatus.ACTIVE || it.status == DownloadStatus.EXTRACTING }
    }
    val activeSpeed = activeDownloads.sumOf { it.speedBytesPerSec }
    val totalSpeed = maxOf(activeSpeed, netSnapshot.totalBytesPerSec)
    val wifiSpeed = if (netSnapshot.effectiveWifiBytesPerSec > 0L || netSnapshot.effectiveCellularBytesPerSec > 0L) {
        netSnapshot.effectiveWifiBytesPerSec
    } else if (netSnapshot.wifiAvailable && activeSpeed > 0L) {
        activeSpeed
    } else {
        0L
    }
    val mobileSpeed = if (netSnapshot.effectiveCellularBytesPerSec > 0L) {
        netSnapshot.effectiveCellularBytesPerSec
    } else if (!netSnapshot.wifiAvailable && netSnapshot.cellularAvailable && activeSpeed > 0L) {
        activeSpeed
    } else {
        0L
    }
    val mobileBlue = Color(0xFF38BDF8)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianColors.Background)
            .padding(horizontal = 16.dp)
    ) {
            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(text = "VELOCITY", style = NeoPopTypography.HeadlineLarge)

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val isTransferring = totalSpeed > 0L || activeDownloads.isNotEmpty()
                    androidx.compose.animation.AnimatedVisibility(
                        visible = isTransferring,
                        enter = fadeIn(tween(150)),
                        exit = fadeOut(tween(150))
                    ) {
                        Column(
                            modifier = Modifier
                                .height(40.dp)
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = Formatters.formatSpeed(totalSpeed),
                                style = NeoPopTypography.MetricSmall.copy(
                                    fontSize = 12.sp,
                                    lineHeight = 14.sp,
                                    color = ObsidianColors.PureWhite
                                ),
                                maxLines = 1,
                                softWrap = false
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(ObsidianColors.ElectricMint, RoundedCornerShape(2.dp))
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = Formatters.formatSpeed(wifiSpeed),
                                        style = NeoPopTypography.MetricSmall.copy(
                                            fontSize = 9.sp,
                                            lineHeight = 11.sp,
                                            color = ObsidianColors.ElectricMint
                                        ),
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(mobileBlue, RoundedCornerShape(2.dp))
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = Formatters.formatSpeed(mobileSpeed),
                                        style = NeoPopTypography.MetricSmall.copy(
                                            fontSize = 9.sp,
                                            lineHeight = 11.sp,
                                            color = mobileBlue
                                        ),
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }

                    val hasPausable = remember(downloads) {
                        downloads.any {
                            it.status == DownloadStatus.ACTIVE ||
                                it.status == DownloadStatus.EXTRACTING ||
                                it.status == DownloadStatus.QUEUED
                        }
                    }
                    val hasResumable = remember(downloads) {
                        downloads.any { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.ERROR }
                    }
                    if (pagerState.currentPage == 0 && hasPausable) {
                        IconButton(
                            onClick = onPauseAll,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Pause,
                                contentDescription = "Pause All",
                                tint = ObsidianColors.NeoGold,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    if (pagerState.currentPage == 0 && hasResumable) {
                        IconButton(
                            onClick = onResumeAll,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = "Resume All",
                                tint = ObsidianColors.ElectricMint,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(ObsidianColors.ElevatedCard, RoundedCornerShape(10.dp))
                            .border(1.dp, ObsidianColors.HairlineBorder, RoundedCornerShape(10.dp))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Settings",
                            tint = ObsidianColors.OffWhite,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

        // Filter Pills
        val pillShape = RoundedCornerShape(8.dp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            filters.forEachIndexed { idx, label ->
                val selected = idx == pagerState.currentPage
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(pillShape)
                        .background(
                            if (selected) ObsidianColors.PureWhite else ObsidianColors.ElevatedCard,
                            pillShape
                        )
                        .border(
                            1.dp,
                            if (selected) ObsidianColors.PureWhite else ObsidianColors.HairlineBorder,
                            pillShape
                        )
                        .clickable {
                            scope.launch { pagerState.animateScrollToPage(idx) }
                        }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = NeoPopTypography.LabelUppercase.copy(
                            color = if (selected) ObsidianColors.Background else ObsidianColors.MutedText
                        )
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (musicState.currentItem != null) {
            MiniMusicPlayerStrip(
                title = musicState.trackTitle.ifBlank { musicState.currentItem?.displayName.orEmpty() },
                artist = musicState.trackArtist,
                isPlaying = musicState.isPlaying,
                hasNext = musicState.items.size > 1,
                onOpenPlayer = { FileViewerActivity.reopenActiveAudio(context) },
                onTogglePlayPause = { musicController.togglePlayPause() },
                onNext = { musicController.next() },
                onClose = { musicController.stopAndRelease() }
            )
            Spacer(modifier = Modifier.height(10.dp))
        }

        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) { page ->
            if (page == 1 && isFileManagerMode) {
                XploreFileManagerScreen(
                    modifier = Modifier.fillMaxSize(),
                    isVisible = pagerState.currentPage == 1
                )
                return@HorizontalPager
            }
            val pageItems = remember(downloads, page) {
                when (page) {
                    0 -> downloads.filter {
                        it.status == DownloadStatus.ACTIVE ||
                            it.status == DownloadStatus.EXTRACTING ||
                            it.status == DownloadStatus.PAUSED ||
                            it.status == DownloadStatus.ERROR ||
                            it.status == DownloadStatus.QUEUED
                    }.sortedBy {
                        when (it.status) {
                            DownloadStatus.ACTIVE, DownloadStatus.EXTRACTING -> 0
                            DownloadStatus.PAUSED -> 1
                            DownloadStatus.ERROR -> 2
                            DownloadStatus.QUEUED -> 3
                            DownloadStatus.COMPLETED -> 4
                        }
                    }
                    else -> downloads.filter { it.status == DownloadStatus.COMPLETED }
                }
            }

            if (pageItems.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (page == 0) "NO DOWNLOADS" else "NO FILES",
                            style = NeoPopTypography.LabelUppercase
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Tap + or share a link from any app",
                            style = NeoPopTypography.BodyMedium
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 84.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(pageItems, key = { it.id }) { item ->
                        val isDeleted = item.status == DownloadStatus.COMPLETED && deletedDownloadIds.contains(item.id)
                        Box(modifier = Modifier.animateItem()) {
                            DownloadItemCard(
                                item = item,
                                isDeleted = isDeleted,
                                isExtracting = extractingIds.contains(item.id),
                                defaultDeleteFromStorage = settings.deleteFileFromStorageOnRemove,
                                onPause = { onPause(item) },
                                onResume = { onResume(item) },
                                onDelete = { deleteFromStorage, permanent -> onDelete(item, deleteFromStorage, permanent) },
                                onOpenFile = { onOpenFile(item) },
                                onOpenFileWithExternal = { onOpenFileWithExternal(item) },
                                onRedownload = { onRedownload(item) },
                                onExtractZip = { onExtractZip(item) },
                                onRefreshLink = { refreshTarget = item },
                                onSelectTorrentFiles = if (
                                    item.sourceType == DownloadSourceType.TORRENT &&
                                    item.status != DownloadStatus.COMPLETED &&
                                    !item.gid.isNullOrBlank()
                                ) {
                                    { torrentFilesTarget = item }
                                } else null,
                                onToggleTorrentSequential = if (
                                    item.sourceType == DownloadSourceType.TORRENT &&
                                    item.status != DownloadStatus.COMPLETED
                                ) {
                                    val currentSeq = item.headersJson
                                        ?.contains("\"__bt_sequential\":\"true\"") == true ||
                                        (item.headersJson?.contains("\"__bt_sequential\"") != true && settings.torrentSequentialDownload)
                                    currentSeq to { onToggleTorrentSequential(item, !currentSeq) }
                                } else null
                            )
                        }
                    }
                }
            }
        }
    }

    refreshTarget?.let { target ->
        RefreshLinkDialog(
            entity = target,
            onDismiss = { refreshTarget = null },
            onSubmit = { newUrl, newReferer ->
                refreshTarget = null
                onRefreshLink(target, newUrl, newReferer)
            }
        )
    }

    torrentFilesTarget?.let { target ->
        TorrentFilesDialog(
            entity = target,
            onLoadFiles = { onLoadTorrentFiles(target.gid.orEmpty()) },
            onDismiss = { torrentFilesTarget = null },
            onApply = { selectedIndices ->
                torrentFilesTarget = null
                onUpdateTorrentFiles(target, selectedIndices)
            }
        )
    }
}

@Composable
private fun MiniMusicPlayerStrip(
    title: String,
    artist: String,
    isPlaying: Boolean,
    hasNext: Boolean,
    onOpenPlayer: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit
) {
    val stripShape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(stripShape)
            .background(ObsidianColors.ElevatedCard, stripShape)
            .border(1.dp, ObsidianColors.ElectricMint.copy(alpha = 0.45f), stripShape)
            .clickable(onClick = onOpenPlayer)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(ObsidianColors.ElectricMint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = "Now Playing",
                tint = ObsidianColors.ElectricMint,
                modifier = Modifier.size(16.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = NeoPopTypography.TitleMedium.copy(fontSize = 12.5.sp, color = ObsidianColors.PureWhite),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (artist.isNotBlank()) {
                Text(
                    text = artist,
                    style = NeoPopTypography.MetricSmall.copy(fontSize = 10.sp, color = ObsidianColors.MutedText),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        IconButton(onClick = onTogglePlayPause, modifier = Modifier.size(30.dp)) {
            Icon(
                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = if (isPlaying) "Pause" else "Play",
                tint = ObsidianColors.ElectricMint,
                modifier = Modifier.size(19.dp)
            )
        }
        if (hasNext) {
            IconButton(onClick = onNext, modifier = Modifier.size(30.dp)) {
                Icon(
                    imageVector = Icons.Default.SkipNext,
                    contentDescription = "Next track",
                    tint = ObsidianColors.OffWhite,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
        IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Stop music",
                tint = ObsidianColors.MutedText,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun DownloadItemCard(
    item: DownloadEntity,
    isDeleted: Boolean,
    isExtracting: Boolean,
    defaultDeleteFromStorage: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDelete: (Boolean, Boolean) -> Unit,
    onOpenFile: () -> Unit,
    onOpenFileWithExternal: () -> Unit,
    onRedownload: () -> Unit,
    onExtractZip: () -> Unit,
    onRefreshLink: () -> Unit,
    onSelectTorrentFiles: (() -> Unit)? = null,
    onToggleTorrentSequential: Pair<Boolean, () -> Unit>? = null,
    modifier: Modifier = Modifier
) {
    val progress = if (item.totalBytes > 0L) {
        (item.downloadedBytes.toFloat() / item.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val statusColor = when (item.status) {
        DownloadStatus.ACTIVE, DownloadStatus.EXTRACTING -> ObsidianColors.ElectricMint
        DownloadStatus.COMPLETED -> ObsidianColors.PureWhite
        DownloadStatus.ERROR -> ObsidianColors.CoralRed
        else -> ObsidianColors.NeoGold
    }
    val isCompleted = item.status == DownloadStatus.COMPLETED
    val swipeEnabled = item.status != DownloadStatus.QUEUED
    val isZip = isCompleted && item.fileName.endsWith(".zip", ignoreCase = true)
    val context = LocalContext.current
    val view = LocalView.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val swipeThresholdPx = with(density) { 108.dp.toPx() }
    val tickStepPx = with(density) { 20.dp.toPx() }
    val maxSwipePx = with(density) { 180.dp.toPx() }
    val dragOffset = remember(item.id) { Animatable(0f) }
    var deleteArmed by remember(item.id) { mutableStateOf(false) }
    var showDeleteConfirmDialog by remember(item.id) { mutableStateOf(false) }
    var menuExpanded by remember(item.id) { mutableStateOf(false) }
    var isExpanded by remember(item.id) { mutableStateOf(false) }

    LaunchedEffect(swipeEnabled) {
        if (!swipeEnabled) {
            deleteArmed = false
            dragOffset.snapTo(0f)
        }
    }

    LaunchedEffect(isCompleted) {
        deleteArmed = false
    }

    LaunchedEffect(deleteArmed) {
        if (deleteArmed) {
            delay(4000L)
            deleteArmed = false
        }
    }

    val vibrator = remember(context) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        }.getOrNull()
    }

    fun triggerSwipeTick() {
        val ok = view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        if (!ok) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && vibrator?.hasVibrator() == true) {
                    vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
                } else {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }
        }
    }

    fun triggerSwipeConfirm() {
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.CONTEXT_CLICK
        }
        val ok = view.performHapticFeedback(constant)
        if (!ok) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && vibrator?.hasVibrator() == true) {
                    vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
                } else {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            }
        }
    }

    val currentOffset = dragOffset.value
    val swipeMagnitude = abs(currentOffset)
    val thresholdReached = swipeMagnitude >= swipeThresholdPx
    val revealFraction = (swipeMagnitude / swipeThresholdPx).coerceIn(0f, 1f)
    val trashIconScale by animateFloatAsState(
        targetValue = if (thresholdReached) 1.28f else (0.75f + 0.25f * revealFraction),
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "swipe_trash_scale"
    )
    val cardShape = RoundedCornerShape(12.dp)
    val cardBorderColor = when {
        thresholdReached || deleteArmed -> ObsidianColors.CoralRed.copy(alpha = 0.75f)
        item.status == DownloadStatus.ERROR -> ObsidianColors.CoralRed.copy(alpha = 0.55f)
        item.status == DownloadStatus.ACTIVE || item.status == DownloadStatus.EXTRACTING ->
            ObsidianColors.ElectricMint.copy(alpha = 0.30f)
        else -> ObsidianColors.HairlineBorder
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .border(1.dp, cardBorderColor, cardShape)
            .then(
                if (swipeEnabled) {
                    Modifier.pointerInput(item.id, isCompleted) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var isSwiping = false
                    var baseOffsetMagnitude = 0f
                    var lastTickBucket = 0
                    var crossedThreshold = false

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break

                        val totalDx = change.position.x - down.position.x
                        val totalDy = change.position.y - down.position.y

                        if (!isSwiping) {
                            if (abs(totalDy) > touchSlop && abs(totalDy) > abs(totalDx)) {
                                // Let LazyColumn handle vertical scrolling
                                return@awaitEachGesture
                            }
                            if (isCompleted && totalDx > touchSlop) {
                                // Let HorizontalPager handle rightward page swipe on completed items
                                return@awaitEachGesture
                            }
                            if (!isCompleted && totalDx < -touchSlop) {
                                // Let HorizontalPager handle leftward page swipe on non-completed items
                                return@awaitEachGesture
                            }
                            val crossedSlopInSwipeDir = if (isCompleted) {
                                totalDx < -touchSlop && abs(totalDx) >= abs(totalDy)
                            } else {
                                totalDx > touchSlop && abs(totalDx) >= abs(totalDy)
                            }
                            if (crossedSlopInSwipeDir) {
                                isSwiping = true
                                baseOffsetMagnitude = abs(dragOffset.value)
                                triggerSwipeTick()
                            }
                        }

                        if (isSwiping) {
                            change.consume()
                            val directionalDelta = if (isCompleted) -totalDx else totalDx
                            val effectiveDrag = baseOffsetMagnitude + (directionalDelta - touchSlop).coerceAtLeast(0f)
                            val dampedMagnitude = if (effectiveDrag <= swipeThresholdPx) {
                                effectiveDrag
                            } else {
                                (swipeThresholdPx + (effectiveDrag - swipeThresholdPx) * 0.38f)
                                    .coerceAtMost(maxSwipePx)
                            }
                            val signedOffset = if (isCompleted) -dampedMagnitude else dampedMagnitude
                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                dragOffset.snapTo(signedOffset)
                            }

                            val bucket = (dampedMagnitude / tickStepPx).toInt()
                            if (bucket != lastTickBucket && dampedMagnitude > 0f) {
                                lastTickBucket = bucket
                                triggerSwipeTick()
                            }

                            val nowCrossed = dampedMagnitude >= swipeThresholdPx
                            if (nowCrossed && !crossedThreshold) {
                                crossedThreshold = true
                                triggerSwipeConfirm()
                            } else if (!nowCrossed && crossedThreshold) {
                                crossedThreshold = false
                                triggerSwipeTick()
                            }
                        }
                    }

                    if (isSwiping) {
                        val reached = abs(dragOffset.value) >= swipeThresholdPx
                        if (reached) {
                            triggerSwipeConfirm()
                            if (!deleteArmed) {
                                deleteArmed = true
                            } else {
                                deleteArmed = false
                                showDeleteConfirmDialog = true
                            }
                        }
                        scope.launch {
                            dragOffset.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMedium
                                )
                            )
                        }
                    }
                }
            }
                } else {
                    Modifier
                }
            )
    ) {
        if (swipeMagnitude > 2f) {
            val revealLabel = when {
                thresholdReached && deleteArmed -> "RELEASE TO DELETE"
                thresholdReached && !deleteArmed -> "RELEASE TO ARM"
                deleteArmed -> if (isCompleted) "SWIPE LEFT AGAIN TO DELETE" else "SWIPE RIGHT AGAIN TO DELETE"
                else -> if (isCompleted) "SWIPE LEFT TO DELETE" else "SWIPE RIGHT TO DELETE"
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(cardShape)
                    .background(ObsidianColors.CoralRed.copy(alpha = 0.08f + 0.18f * revealFraction), cardShape)
                    .padding(horizontal = 18.dp),
                contentAlignment = if (isCompleted) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (isCompleted) {
                        Text(
                            text = revealLabel,
                            style = NeoPopTypography.LabelUppercase.copy(
                                color = ObsidianColors.CoralRed.copy(alpha = 0.55f + 0.45f * revealFraction)
                            )
                        )
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete",
                            tint = ObsidianColors.CoralRed,
                            modifier = Modifier
                                .size(22.dp)
                                .graphicsLayer {
                                    scaleX = trashIconScale
                                    scaleY = trashIconScale
                                }
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete",
                            tint = ObsidianColors.CoralRed,
                            modifier = Modifier
                                .size(22.dp)
                                .graphicsLayer {
                                    scaleX = trashIconScale
                                    scaleY = trashIconScale
                                }
                        )
                        Text(
                            text = revealLabel,
                            style = NeoPopTypography.LabelUppercase.copy(
                                color = ObsidianColors.CoralRed.copy(alpha = 0.55f + 0.45f * revealFraction)
                            )
                        )
                    }
                }
            }
        }

        val typeVisual = remember(item.fileName, item.sourceType, item.finalUri) {
            fileTypeVisual(item.fileName, item.sourceType, item.finalUri)
        }
        val rowBg = when {
            thresholdReached || deleteArmed -> ObsidianColors.CoralRed.copy(alpha = 0.14f)
            item.status == DownloadStatus.ERROR -> ObsidianColors.CoralRed.copy(alpha = 0.08f)
            else -> ObsidianColors.ElevatedCard
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { translationX = currentOffset }
                .clip(cardShape)
                .background(rowBg, cardShape)
                .then(if (isCompleted && !isDeleted) Modifier.clickable { onOpenFile() } else Modifier)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize()
            ) {
                if (isCompleted) {
                    CompletedDownloadCardContent(
                        item = item,
                        typeVisual = typeVisual,
                        isExpanded = isExpanded,
                        isDeleted = isDeleted,
                        isZip = isZip,
                        isExtracting = isExtracting,
                        menuExpanded = menuExpanded,
                        onToggleExpand = { isExpanded = !isExpanded },
                        onOpenFile = onOpenFile,
                        onRedownload = onRedownload,
                        onExtractZip = onExtractZip,
                        onOpenMenu = { menuExpanded = true },
                        onDismissMenu = { menuExpanded = false },
                        onOpenFileWithExternal = onOpenFileWithExternal,
                        onRequestDelete = { showDeleteConfirmDialog = true }
                    )
                } else {
                    ActiveDownloadCardContent(
                        item = item,
                        typeVisual = typeVisual,
                        statusColor = statusColor,
                        progress = progress,
                        isExpanded = isExpanded,
                        menuExpanded = menuExpanded,
                        onToggleExpand = { isExpanded = !isExpanded },
                        onPause = onPause,
                        onResume = onResume,
                        onSelectTorrentFiles = onSelectTorrentFiles,
                        onToggleTorrentSequential = onToggleTorrentSequential,
                        onOpenMenu = { menuExpanded = true },
                        onDismissMenu = { menuExpanded = false },
                        onRefreshLink = onRefreshLink,
                        onRequestDelete = { showDeleteConfirmDialog = true }
                    )
                }

                if (!item.errorMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    val errorShape = RoundedCornerShape(10.dp)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(errorShape)
                            .background(ObsidianColors.CoralRed.copy(alpha = 0.1f), errorShape)
                            .border(1.dp, ObsidianColors.CoralRed.copy(alpha = 0.4f), errorShape)
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = item.errorMessage!!,
                            style = NeoPopTypography.MetricSmall.copy(
                                color = ObsidianColors.CoralRed,
                                fontSize = 11.sp
                            ),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                AnimatedVisibility(
                    visible = deleteArmed,
                    enter = fadeIn(tween(150)) + expandVertically(tween(180)),
                    exit = fadeOut(tween(150)) + shrinkVertically(tween(180))
                ) {
                    val armedShape = RoundedCornerShape(8.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .clip(armedShape)
                            .background(ObsidianColors.CoralRed.copy(alpha = 0.14f), armedShape)
                            .border(1.dp, ObsidianColors.CoralRed, armedShape)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = null,
                            tint = ObsidianColors.CoralRed,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (isCompleted) "SWIPE LEFT AGAIN TO DELETE" else "SWIPE RIGHT AGAIN TO DELETE",
                            style = NeoPopTypography.LabelUppercase.copy(
                                color = ObsidianColors.CoralRed,
                                fontSize = 11.sp
                            )
                        )
                    }
                }
            }
        }
    }

    if (showDeleteConfirmDialog) {
        DeleteConfirmDialog(
            fileName = item.fileName,
            canDeleteFromStorage = isCompleted && !isDeleted && !item.finalUri.isNullOrBlank(),
            defaultDeleteFromStorage = defaultDeleteFromStorage,
            onDismiss = {
                showDeleteConfirmDialog = false
                deleteArmed = false
            },
            onConfirm = { deleteFromStorage, permanent ->
                showDeleteConfirmDialog = false
                deleteArmed = false
                onDelete(deleteFromStorage, permanent)
            }
        )
    }
}

private data class FileTypeVisual(
    val icon: ImageVector,
    val accentColor: Color
)

@Composable
private fun DownloadCardOptionsMenu(
    status: DownloadStatus,
    isCompleted: Boolean,
    isDeleted: Boolean = false,
    canRedownload: Boolean = false,
    menuExpanded: Boolean,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onSelectTorrentFiles: (() -> Unit)?,
    onToggleTorrentSequential: Pair<Boolean, () -> Unit>? = null,
    onRefreshLink: () -> Unit,
    onRedownload: () -> Unit = {},
    onOpenFile: () -> Unit,
    onOpenFileWithExternal: () -> Unit,
    onRequestDelete: () -> Unit
) {
    Box {
        IconButton(onClick = onOpenMenu, modifier = Modifier.size(28.dp)) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = "More options",
                tint = ObsidianColors.OffWhite,
                modifier = Modifier.size(18.dp)
            )
        }
        val menuShape = RoundedCornerShape(10.dp)
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = onDismissMenu,
            shape = menuShape,
            containerColor = ObsidianColors.ElevatedCard,
            modifier = Modifier
                .clip(menuShape)
                .border(1.dp, ObsidianColors.HairlineBorder, menuShape)
        ) {
            if (onSelectTorrentFiles != null) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = "SELECT FILES",
                            style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.ElectricMint)
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Folder,
                            contentDescription = null,
                            tint = ObsidianColors.ElectricMint,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        onDismissMenu()
                        onSelectTorrentFiles()
                    }
                )
            }
            if (onToggleTorrentSequential != null) {
                val (seqEnabled, onToggleSeq) = onToggleTorrentSequential
                DropdownMenuItem(
                    text = {
                        Text(
                            text = if (seqEnabled) "SEQUENTIAL ORDER: ON" else "SEQUENTIAL ORDER: OFF",
                            style = NeoPopTypography.LabelUppercase.copy(
                                color = if (seqEnabled) ObsidianColors.ElectricMint else ObsidianColors.OffWhite
                            )
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            tint = if (seqEnabled) ObsidianColors.ElectricMint else ObsidianColors.MutedText,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        onDismissMenu()
                        onToggleSeq()
                    }
                )
            }
            if (status == DownloadStatus.ERROR || status == DownloadStatus.PAUSED) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = "REFRESH LINK",
                            style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.CellularCyan)
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Link,
                            contentDescription = null,
                            tint = ObsidianColors.CellularCyan,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        onDismissMenu()
                        onRefreshLink()
                    }
                )
            }
            if (isCompleted && isDeleted && canRedownload) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = "RE-DOWNLOAD",
                            style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.ElectricMint)
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = null,
                            tint = ObsidianColors.ElectricMint,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        onDismissMenu()
                        onRedownload()
                    }
                )
            } else if (isCompleted && !isDeleted) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = "OPEN IN APP",
                            style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.ElectricMint)
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Visibility,
                            contentDescription = null,
                            tint = ObsidianColors.ElectricMint,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        onDismissMenu()
                        onOpenFile()
                    }
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            text = "OPEN WITH...",
                            style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.CellularCyan)
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = ObsidianColors.CellularCyan,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        onDismissMenu()
                        onOpenFileWithExternal()
                    }
                )
            }
            DropdownMenuItem(
                text = {
                    Text(
                        text = "DELETE",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.CoralRed)
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = null,
                        tint = ObsidianColors.CoralRed,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = {
                    onDismissMenu()
                    onRequestDelete()
                }
            )
        }
    }
}

@Composable
private fun CompletedDownloadCardContent(
    item: DownloadEntity,
    typeVisual: FileTypeVisual,
    isExpanded: Boolean,
    isDeleted: Boolean,
    isZip: Boolean,
    isExtracting: Boolean,
    menuExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenFile: () -> Unit,
    onRedownload: () -> Unit,
    onExtractZip: () -> Unit,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onOpenFileWithExternal: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val context = LocalContext.current
    val iconBoxShape = RoundedCornerShape(8.dp)
    val looksLikeDir = isLikelyDirectoryUri(item.fileName, item.finalUri)
    val classified = remember(item.fileName, looksLikeDir) {
        FileTypeClassifier.classify(item.fileName, isDirectory = looksLikeDir)
    }
    val extLabel = item.fileName.substringAfterLast('.', "")
        .uppercase()
        .ifEmpty { if (classified == FileCategory.FOLDER) "FOLDER" else "FILE" }
    val sizeText = Formatters.formatBytes(maxOf(item.totalBytes, item.downloadedBytes))
    val thumbUri = remember(item.finalUri, classified, isDeleted) {
        if (!isDeleted && classified == FileCategory.IMAGE && !item.finalUri.isNullOrBlank()) {
            runCatching { Uri.parse(item.finalUri) }.getOrNull()
        } else null
    }
    val apkFile = remember(item.finalUri, classified, isDeleted) {
        if (!isDeleted && classified == FileCategory.APK && !item.finalUri.isNullOrBlank()) {
            val parsed = runCatching { Uri.parse(item.finalUri) }.getOrNull()
            if (parsed?.scheme == "file") parsed.path?.let { java.io.File(it) }?.takeIf { it.exists() } else null
        } else null
    }
    val apkIconBitmap by produceState<Bitmap?>(
        initialValue = apkFile?.let { getCachedApkIconBitmap(it) },
        key1 = apkFile?.absolutePath,
        key2 = apkFile?.lastModified()
    ) {
        value = apkFile?.let { loadApkIconBitmap(context, it) }
    }
    val iconAccent = if (isDeleted) ObsidianColors.MutedText else typeVisual.accentColor

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(iconBoxShape)
                .background(iconAccent.copy(alpha = 0.13f), iconBoxShape)
                .border(1.dp, iconAccent.copy(alpha = 0.4f), iconBoxShape)
                .clickable(onClick = onToggleExpand),
            contentAlignment = Alignment.Center
        ) {
            if (thumbUri != null) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(thumbUri)
                        .crossfade(true)
                        .size(96)
                        .build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize()
                )
            } else if (apkIconBitmap != null) {
                Image(
                    bitmap = apkIconBitmap!!.asImageBitmap(),
                    contentDescription = item.fileName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .matchParentSize()
                        .padding(3.dp)
                        .clip(RoundedCornerShape(6.dp))
                )
            } else {
                Icon(
                    imageVector = typeVisual.icon,
                    contentDescription = null,
                    tint = iconAccent,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .then(if (!isDeleted) Modifier.clickable(onClick = onOpenFile) else Modifier)
        ) {
            Text(
                text = item.fileName,
                style = NeoPopTypography.TitleMedium.copy(
                    color = if (isDeleted) ObsidianColors.MutedText else ObsidianColors.PureWhite
                ),
                maxLines = if (isExpanded) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "$sizeText • $extLabel",
                    style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.MutedText),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (isDeleted) {
                    val deletedTagShape = RoundedCornerShape(4.dp)
                    Text(
                        text = "DELETED",
                        style = NeoPopTypography.LabelUppercase.copy(
                            fontSize = 8.5.sp,
                            color = ObsidianColors.CoralRed
                        ),
                        modifier = Modifier
                            .clip(deletedTagShape)
                            .background(ObsidianColors.CoralRed.copy(alpha = 0.14f), deletedTagShape)
                            .border(1.dp, ObsidianColors.CoralRed.copy(alpha = 0.5f), deletedTagShape)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (isDeleted && item.url.isNotBlank()) {
                IconButton(
                    onClick = onRedownload,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = "Re-download",
                        tint = ObsidianColors.ElectricMint,
                        modifier = Modifier.size(18.dp)
                    )
                }
            } else if (isZip && !isDeleted) {
                IconButton(
                    onClick = onExtractZip,
                    enabled = !isExtracting,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FolderZip,
                        contentDescription = "Extract ZIP",
                        tint = if (isExtracting) ObsidianColors.MutedText else ObsidianColors.ElectricMint,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            DownloadCardOptionsMenu(
                status = item.status,
                isCompleted = true,
                isDeleted = isDeleted,
                canRedownload = item.url.isNotBlank(),
                menuExpanded = menuExpanded,
                onOpenMenu = onOpenMenu,
                onDismissMenu = onDismissMenu,
                onSelectTorrentFiles = null,
                onRefreshLink = {},
                onRedownload = onRedownload,
                onOpenFile = onOpenFile,
                onOpenFileWithExternal = onOpenFileWithExternal,
                onRequestDelete = onRequestDelete
            )
        }
    }
}

@Composable
private fun ActiveDownloadCardContent(
    item: DownloadEntity,
    typeVisual: FileTypeVisual,
    statusColor: Color,
    progress: Float,
    isExpanded: Boolean,
    menuExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onSelectTorrentFiles: (() -> Unit)?,
    onToggleTorrentSequential: Pair<Boolean, () -> Unit>? = null,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onRefreshLink: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val iconBoxShape = RoundedCornerShape(8.dp)
    val statusPillShape = RoundedCornerShape(8.dp)
    val statusPillText = when (item.status) {
        DownloadStatus.ACTIVE -> if (item.connections > 0) "ACTIVE • ${item.connections}" else "ACTIVE"
        else -> item.status.name
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(iconBoxShape)
                .background(typeVisual.accentColor.copy(alpha = 0.14f), iconBoxShape)
                .border(1.dp, typeVisual.accentColor.copy(alpha = 0.45f), iconBoxShape)
                .clickable(onClick = onToggleExpand),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = typeVisual.icon,
                contentDescription = null,
                tint = typeVisual.accentColor,
                modifier = Modifier.size(18.dp)
            )
        }

        Text(
            text = item.fileName,
            style = NeoPopTypography.TitleMedium,
            maxLines = if (isExpanded) Int.MAX_VALUE else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        if (onSelectTorrentFiles != null) {
            Box(
                modifier = Modifier
                    .clip(statusPillShape)
                    .background(ObsidianColors.SubtleSurface, statusPillShape)
                    .border(1.dp, ObsidianColors.ElectricMint.copy(alpha = 0.6f), statusPillShape)
                    .clickable(onClick = onSelectTorrentFiles)
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "FILES",
                    style = NeoPopTypography.LabelUppercase.copy(
                        color = ObsidianColors.ElectricMint,
                        fontSize = 10.sp
                    )
                )
            }
        }

        Box(
            modifier = Modifier
                .clip(statusPillShape)
                .background(statusColor.copy(alpha = 0.14f), statusPillShape)
                .border(1.dp, statusColor.copy(alpha = 0.55f), statusPillShape)
                .padding(horizontal = 7.dp, vertical = 3.dp)
        ) {
            Text(
                text = statusPillText,
                style = NeoPopTypography.LabelUppercase.copy(
                    color = statusColor,
                    fontSize = 10.sp
                )
            )
        }

        DownloadCardOptionsMenu(
            status = item.status,
            isCompleted = false,
            menuExpanded = menuExpanded,
            onOpenMenu = onOpenMenu,
            onDismissMenu = onDismissMenu,
            onSelectTorrentFiles = onSelectTorrentFiles,
            onToggleTorrentSequential = onToggleTorrentSequential,
            onRefreshLink = onRefreshLink,
            onOpenFile = {},
            onOpenFileWithExternal = {},
            onRequestDelete = onRequestDelete
        )
    }

    Spacer(modifier = Modifier.height(6.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            SegmentedSplitProgressBar(
                partsProgress = item.partsProgress,
                totalProgress = progress,
                statusColor = statusColor
            )

            Spacer(modifier = Modifier.height(5.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val sizeLabel = if (item.totalBytes > 0L) {
                    "${Formatters.formatBytes(item.downloadedBytes)} / ${Formatters.formatBytes(item.totalBytes)}"
                } else {
                    Formatters.formatBytes(item.downloadedBytes)
                }
                Text(text = sizeLabel, style = NeoPopTypography.MetricSmall)

                if (item.status == DownloadStatus.ACTIVE) {
                    val eta = Formatters.formatEta(
                        (item.totalBytes - item.downloadedBytes).coerceAtLeast(0L),
                        item.speedBytesPerSec
                    )
                    Text(
                        text = "${Formatters.formatSpeed(item.speedBytesPerSec)} • ETA $eta",
                        style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.ElectricMint)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        val isActive = item.status == DownloadStatus.ACTIVE
        val isError = item.status == DownloadStatus.ERROR
        val isBusyExtracting = item.status == DownloadStatus.EXTRACTING

        val btnFace = when {
            isActive -> ObsidianColors.NeoGold
            isError -> ObsidianColors.CoralRed.copy(alpha = 0.16f)
            isBusyExtracting -> ObsidianColors.SubtleSurface
            else -> ObsidianColors.ElectricMint
        }
        val btnEdge = when {
            isActive -> ObsidianColors.NeoGoldDim
            isError -> ObsidianColors.CoralRed
            isBusyExtracting -> ObsidianColors.HairlineBorder
            else -> ObsidianColors.ElectricMintDim
        }
        val iconTint = when {
            isError -> ObsidianColors.CoralRed
            isBusyExtracting -> ObsidianColors.ElectricMint
            else -> ObsidianColors.Background
        }

        val actionBtnShape = RoundedCornerShape(10.dp)
        Box(
            modifier = Modifier
                .size(width = 42.dp, height = 40.dp)
                .clip(actionBtnShape)
                .then(
                    if (!isBusyExtracting) {
                        Modifier.clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (isActive) onPause() else onResume()
                        }
                    } else Modifier
                )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(37.dp)
                    .offset(y = 3.dp)
                    .clip(actionBtnShape)
                    .background(btnEdge, actionBtnShape)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(37.dp)
                    .clip(actionBtnShape)
                    .background(btnFace, actionBtnShape)
                    .border(1.dp, btnEdge, actionBtnShape),
                contentAlignment = Alignment.Center
            ) {
                if (isBusyExtracting) {
                    CircularProgressIndicator(
                        color = ObsidianColors.ElectricMint,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Icon(
                        imageVector = when {
                            isActive -> Icons.Default.Pause
                            isError -> Icons.Default.Refresh
                            else -> Icons.Default.PlayArrow
                        },
                        contentDescription = when {
                            isActive -> "Pause"
                            isError -> "Retry"
                            else -> "Resume"
                        },
                        tint = iconTint,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

internal enum class FileVisualKind {
    AUDIO,
    VIDEO,
    ARCHIVE,
    APK,
    DOCUMENT,
    IMAGE,
    TORRENT,
    FOLDER,
    GENERIC
}

internal fun resolveMainTabIntent(
    action: String?,
    explicitBrowserUrl: String?,
    openTabName: String?,
    dataString: String?,
    searchQuery: String?
): MainIntentResolution {
    val cleanExplicit = explicitBrowserUrl?.trim()?.takeIf { it.isNotBlank() }
    if (cleanExplicit != null) {
        return MainIntentResolution(
            route = MainIntentRoute.OPEN_BROWSER,
            tab = NavTab.BROWSER,
            urlOrQuery = cleanExplicit
        )
    }
    if (!openTabName.isNullOrBlank()) {
        val targetTab = NavTab.entries.firstOrNull { it.name == openTabName }
        return if (targetTab != null) {
            MainIntentResolution(route = MainIntentRoute.OPEN_TAB, tab = targetTab)
        } else {
            MainIntentResolution(route = MainIntentRoute.NONE)
        }
    }
    return when (action) {
        Intent.ACTION_VIEW -> {
            val url = dataString?.trim().orEmpty()
            when {
                url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true) -> {
                    if (looksLikeDirectFileDownload(url)) {
                        MainIntentResolution(route = MainIntentRoute.LAUNCH_INTERCEPTOR, urlOrQuery = url)
                    } else {
                        MainIntentResolution(
                            route = MainIntentRoute.OPEN_BROWSER,
                            tab = NavTab.BROWSER,
                            urlOrQuery = url
                        )
                    }
                }
                url.startsWith("magnet:", ignoreCase = true) -> {
                    MainIntentResolution(route = MainIntentRoute.LAUNCH_INTERCEPTOR, urlOrQuery = url)
                }
                else -> MainIntentResolution(route = MainIntentRoute.NONE)
            }
        }
        Intent.ACTION_WEB_SEARCH -> {
            val query = searchQuery?.trim()?.takeIf { it.isNotBlank() }
                ?: dataString?.trim()?.takeIf { it.isNotBlank() }
            if (query != null) {
                MainIntentResolution(
                    route = MainIntentRoute.OPEN_BROWSER,
                    tab = NavTab.BROWSER,
                    urlOrQuery = query
                )
            } else {
                MainIntentResolution(route = MainIntentRoute.NONE)
            }
        }
        else -> MainIntentResolution(route = MainIntentRoute.NONE)
    }
}

internal fun looksLikeDirectFileDownload(url: String): Boolean {
    val clean = url.substringBefore('#').substringBefore('?').lowercase()
    return listOf(
        ".zip", ".rar", ".7z", ".tar", ".gz", ".bz2", ".xz", ".apk", ".exe",
        ".msi", ".iso", ".dmg", ".pdf", ".mp4", ".mkv", ".webm", ".avi", ".mov",
        ".mp3", ".m4a", ".flac", ".wav", ".bin", ".torrent"
    ).any { clean.endsWith(it) }
}

internal fun hasPlausibleFileExtension(fileName: String): Boolean {
    val leaf = fileName.substringAfterLast('/').substringAfterLast('\\').trim()
    val dot = leaf.lastIndexOf('.')
    return dot > 0 && dot < leaf.length - 1
}

internal fun isLikelyDirectoryUri(fileName: String, finalUri: String?): Boolean {
    if (finalUri.isNullOrBlank()) return false
    val uriLower = finalUri.lowercase()
    if (uriLower.startsWith("content://media/")) return false
    val hasTree = uriLower.contains("/tree/")
    val hasDocument = uriLower.contains("/document/")
    if (hasTree && !hasDocument) return true
    if (!hasTree && uriLower.contains("com.android.externalstorage.documents/document/primary%3adownload%2fvelocity%2f")) {
        return true
    }
    return !hasPlausibleFileExtension(fileName)
}

internal fun classifyFileVisualKind(
    fileName: String,
    sourceType: DownloadSourceType,
    finalUri: String?
): FileVisualKind {
    val leaf = fileName.substringAfterLast('/').substringAfterLast('\\').trim()
    val ext = if (hasPlausibleFileExtension(leaf)) {
        leaf.substringAfterLast('.', "").lowercase()
    } else {
        ""
    }
    val looksLikeDirectory = isLikelyDirectoryUri(fileName, finalUri)
    return when {
        ext in setOf("mp3", "m4a", "flac", "wav", "ogg", "aac", "opus") -> FileVisualKind.AUDIO
        ext in setOf("mp4", "mkv", "webm", "avi", "mov") -> FileVisualKind.VIDEO
        ext in setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "cbz", "jar") -> FileVisualKind.ARCHIVE
        ext in setOf("apk", "xapk") -> FileVisualKind.APK
        ext in setOf("pdf", "doc", "docx", "txt", "epub") -> FileVisualKind.DOCUMENT
        ext in setOf("jpg", "jpeg", "png", "gif", "webp") -> FileVisualKind.IMAGE
        sourceType == DownloadSourceType.TORRENT || ext == "torrent" -> FileVisualKind.TORRENT
        looksLikeDirectory -> FileVisualKind.FOLDER
        else -> FileVisualKind.GENERIC
    }
}

private fun fileTypeVisual(
    fileName: String,
    sourceType: DownloadSourceType,
    finalUri: String?
): FileTypeVisual {
    val looksLikeDir = isLikelyDirectoryUri(fileName, finalUri)
    val classified = FileTypeClassifier.classify(fileName, isDirectory = looksLikeDir)
    val effectiveCategory = if (!looksLikeDir && sourceType == DownloadSourceType.TORRENT && classified == FileCategory.BINARY) {
        FileCategory.TORRENT
    } else {
        classified
    }
    val nodeVisual = resolveFileCategoryVisual(effectiveCategory)
    return FileTypeVisual(nodeVisual.icon, nodeVisual.accent)
}

@Composable
private fun DeleteConfirmDialog(
    fileName: String,
    canDeleteFromStorage: Boolean,
    defaultDeleteFromStorage: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (deleteFromStorage: Boolean, permanent: Boolean) -> Unit
) {
    val dialogShape = RoundedCornerShape(12.dp)
    val toggleShape = RoundedCornerShape(10.dp)
    var deleteFromStorage by remember(fileName, canDeleteFromStorage, defaultDeleteFromStorage) {
        mutableStateOf(if (canDeleteFromStorage) defaultDeleteFromStorage else false)
    }
    var deletePermanently by remember(fileName) { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(dialogShape)
                .background(ObsidianColors.ElevatedCard, dialogShape)
                .border(1.dp, ObsidianColors.HairlineBorder, dialogShape)
                .padding(20.dp)
        ) {
            Text(
                text = "DELETE DOWNLOAD?",
                style = NeoPopTypography.HeadlineMedium
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Remove \"$fileName\" from downloads?",
                style = NeoPopTypography.BodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            if (canDeleteFromStorage) {
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(toggleShape)
                        .background(ObsidianColors.SubtleSurface, toggleShape)
                        .border(
                            1.dp,
                            if (deleteFromStorage) ObsidianColors.CoralRed.copy(alpha = 0.6f)
                            else ObsidianColors.HairlineBorder,
                            toggleShape
                        )
                        .clickable { deleteFromStorage = !deleteFromStorage }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Also delete file from storage",
                        style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.PureWhite),
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp)
                    )
                    NeoPopSwitch(
                        checked = deleteFromStorage,
                        onCheckedChange = { deleteFromStorage = it }
                    )
                }
                if (deleteFromStorage) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(toggleShape)
                            .background(ObsidianColors.SubtleSurface, toggleShape)
                            .border(
                                1.dp,
                                if (deletePermanently) ObsidianColors.CoralRed.copy(alpha = 0.6f)
                                else ObsidianColors.HairlineBorder,
                                toggleShape
                            )
                            .clickable { deletePermanently = !deletePermanently }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Delete permanently (skip Trash)",
                            style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.OffWhite),
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp)
                        )
                        NeoPopSwitch(
                            checked = deletePermanently,
                            onCheckedChange = { deletePermanently = it }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                NeoPopButton(
                    onClick = onDismiss,
                    faceColor = ObsidianColors.SubtleSurface,
                    edgeColor = ObsidianColors.HairlineBorder,
                    bottomEdgeColor = ObsidianColors.Background,
                    height = 44.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "CANCEL",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.MutedText)
                    )
                }
                NeoPopButton(
                    onClick = {
                        val delStorage = if (canDeleteFromStorage) deleteFromStorage else false
                        onConfirm(delStorage, delStorage && deletePermanently)
                    },
                    faceColor = ObsidianColors.CoralRed,
                    edgeColor = ObsidianColors.CoralRedDim,
                    bottomEdgeColor = ObsidianColors.CoralRedDim,
                    height = 44.dp,
                    modifier = Modifier.weight(1.2f)
                ) {
                    Text(
                        text = "DELETE",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.PureWhite)
                    )
                }
            }
        }
    }
}

@Composable
private fun ControlScreen(
    snapshot: NetMergeSnapshot,
    settings: VelocitySettings,
    ytDlpStatus: String?,
    isFilterUpdating: Boolean,
    filterStatusText: String?,
    onBack: () -> Unit,
    onToggleTurboMerge: (Boolean) -> Unit,
    onResetCellular: () -> Unit,
    onSelectSafUri: (Uri?) -> Unit,
    onMaxConnectionsChange: (Int) -> Unit,
    onMaxConcurrentDownloadsChange: (Int) -> Unit,
    onToggleTorrentSequential: (Boolean) -> Unit,
    onSpeedLimitKbpsChange: (Int) -> Unit,
    onToggleScheduleEnabled: (Boolean) -> Unit,
    onScheduleWindowChange: (Int, Int) -> Unit,
    onToggleAutoRetry: (Boolean) -> Unit,
    onCellularCapChange: (Long) -> Unit,
    onToggleMediaSniffer: (Boolean) -> Unit,
    onToggleAdBlock: (Boolean) -> Unit,
    onToggleBlockAdultContent: (Boolean) -> Unit,
    onUpdateFilterLists: () -> Unit,
    onToggleBrowserBottomAddressBar: (Boolean) -> Unit,
    onSearchEngineChange: (BrowserSearchEngine) -> Unit,
    onToggleForceDarkWeb: (Boolean) -> Unit,
    onClearBrowsingData: (Boolean, Boolean, Boolean) -> Unit,
    onToggleAutoExtractZip: (Boolean) -> Unit,
    onToggleDeleteZipAfterExtract: (Boolean) -> Unit,
    onToggleAutoSortByCategory: (Boolean) -> Unit,
    onToggleDeleteFileFromStorageOnRemove: (Boolean) -> Unit,
    onDownloadsViewModeChange: (DownloadsViewMode) -> Unit,
    onUpdateYtDlp: () -> Unit,
    batteryOptGranted: Boolean = false,
    onRequestBatteryOptimization: () -> Unit = {},
    allFilesGranted: Boolean = false,
    onRequestAllFilesAccess: () -> Unit = {},
    trashEntries: List<TrashEntry> = emptyList(),
    onRefreshTrash: () -> Unit = {},
    onRestoreTrash: (String) -> Unit = {},
    onDeleteTrashForever: (String) -> Unit = {},
    onEmptyTrash: () -> Unit = {}
) {
    val safLauncher = rememberLauncherForActivityResult(
        SafDocumentUtils.OpenDocumentTreeWithHint()
    ) { uri ->
        if (uri != null) onSelectSafUri(uri)
    }
    var showCustomCapDialog by remember { mutableStateOf(false) }
    var showCustomSpeedDialog by remember { mutableStateOf(false) }
    var showClearBrowsingDataDialog by remember { mutableStateOf(false) }
    var showTrashDialog by remember { mutableStateOf(false) }
    val controlContext = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianColors.Background)
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header bar
        Box(modifier = Modifier.fillMaxWidth()) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianColors.ElevatedCard, RoundedCornerShape(10.dp))
                    .border(1.dp, ObsidianColors.HairlineBorder, RoundedCornerShape(10.dp))
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = ObsidianColors.OffWhite,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = "SETTINGS",
                style = NeoPopTypography.HeadlineMedium.copy(fontSize = 18.sp),
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center)
            )
        }

        // Category 1: Network & Speed
        SettingsCategoryHeader(
            icon = Icons.Default.Bolt,
            title = "NETWORK & SPEED",
            accentColor = ObsidianColors.ElectricMint
        )
        NeoPopCard {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SettingsSwitchRow(
                    icon = Icons.Default.Bolt,
                    accentColor = ObsidianColors.ElectricMint,
                    title = "Turbo Merge Engine",
                    subtitle = "Bind parallel TCP sockets across Wi-Fi & 5G/LTE",
                    checked = settings.turboMergeEnabled,
                    onCheckedChange = onToggleTurboMerge
                )

                SettingsHairlineDivider()

                val capText = if (settings.cellularCapMb == 0L) "Unlimited" else "${settings.cellularCapMb} MB"
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsRowHeader(
                        icon = Icons.Default.CellTower,
                        accentColor = ObsidianColors.CellularCyan,
                        title = "Cellular Data Cap",
                        subtitle = "Used ${Formatters.formatBytes(settings.cellularBytesUsed)} • Cap $capText"
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (snapshot.cellularCapReached) {
                                NeoPopBadge(text = "CAP REACHED", accentColor = ObsidianColors.CoralRed)
                            }
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(ObsidianColors.SubtleSurface, RoundedCornerShape(7.dp))
                                    .border(1.dp, ObsidianColors.HairlineBorder, RoundedCornerShape(7.dp))
                                    .clickable(onClick = onResetCellular),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Reset cellular usage",
                                    tint = ObsidianColors.ElectricMint,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    val caps = listOf(0L to "UNLIMITED", 500L to "500M", 1024L to "1G", 2048L to "2G")
                    val isCustom = settings.cellularCapMb !in caps.map { it.first }
                    val chipShape = RoundedCornerShape(7.dp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        caps.forEach { (capMb, label) ->
                            val selected = settings.cellularCapMb == capMb
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(chipShape)
                                    .background(
                                        if (selected) ObsidianColors.CellularCyan else ObsidianColors.SubtleSurface,
                                        chipShape
                                    )
                                    .border(
                                        1.dp,
                                        if (selected) ObsidianColors.PureWhite else ObsidianColors.HairlineBorder,
                                        chipShape
                                    )
                                    .clickable { onCellularCapChange(capMb) }
                                    .padding(vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                if (capMb == 0L) {
                                    Icon(
                                        imageVector = Icons.Default.AllInclusive,
                                        contentDescription = "Unlimited",
                                        tint = if (selected) ObsidianColors.Background else ObsidianColors.OffWhite,
                                        modifier = Modifier.size(14.dp)
                                    )
                                } else {
                                    Text(
                                        text = label,
                                        style = NeoPopTypography.MetricSmall.copy(
                                            fontSize = 10.5.sp,
                                            color = if (selected) ObsidianColors.Background else ObsidianColors.OffWhite
                                        )
                                    )
                                }
                            }
                        }
                        Box(
                            modifier = Modifier
                                .weight(1.1f)
                                .clip(chipShape)
                                .background(
                                    if (isCustom) ObsidianColors.CellularCyan else ObsidianColors.SubtleSurface,
                                    chipShape
                                )
                                .border(
                                    1.dp,
                                    if (isCustom) ObsidianColors.PureWhite else ObsidianColors.HairlineBorder,
                                    chipShape
                                )
                                .clickable { showCustomCapDialog = true }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "CUSTOM",
                                style = NeoPopTypography.MetricSmall.copy(
                                    fontSize = 10.5.sp,
                                    color = if (isCustom) ObsidianColors.Background else ObsidianColors.OffWhite
                                )
                            )
                        }
                    }
                }
            }
        }

        // Category 2: Downloads & Queue
        SettingsCategoryHeader(
            icon = Icons.Default.Downloading,
            title = "DOWNLOADS & QUEUE",
            accentColor = ObsidianColors.CellularCyan
        )
        NeoPopCard {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsRowHeader(
                        icon = Icons.AutoMirrored.Filled.ViewList,
                        accentColor = ObsidianColors.ElectricMint,
                        title = "Downloads View Mode",
                        subtitle = if (settings.downloadsViewMode == DownloadsViewMode.FILE_MANAGER) {
                            "Folder explorer starting in Velocity Downloads"
                        } else {
                            "Flat list of downloads & completed files"
                        }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    val modeChipShape = RoundedCornerShape(7.dp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val modes = listOf(
                            DownloadsViewMode.SIMPLE_LIST to "SIMPLE LIST",
                            DownloadsViewMode.FILE_MANAGER to "FILE MANAGER"
                        )
                        modes.forEach { (mode, label) ->
                            val selected = settings.downloadsViewMode == mode
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(modeChipShape)
                                    .background(
                                        if (selected) ObsidianColors.ElectricMint else ObsidianColors.SubtleSurface,
                                        modeChipShape
                                    )
                                    .border(
                                        1.dp,
                                        if (selected) ObsidianColors.PureWhite else ObsidianColors.HairlineBorder,
                                        modeChipShape
                                    )
                                    .clickable { onDownloadsViewModeChange(mode) }
                                    .padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    style = NeoPopTypography.LabelUppercase.copy(
                                        fontSize = 10.sp,
                                        color = if (selected) ObsidianColors.Background else ObsidianColors.OffWhite
                                    )
                                )
                            }
                        }
                    }
                }

                SettingsHairlineDivider()

                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsRowHeader(
                        icon = Icons.Default.Hub,
                        accentColor = ObsidianColors.ElectricMint,
                        title = "Max Connections",
                        subtitle = "Parallel HTTP segments per download"
                    ) {
                        NeoPopBadge(
                            text = "${settings.maxConnections} THREADS",
                            accentColor = ObsidianColors.ElectricMint
                        )
                    }
                    Slider(
                        value = settings.maxConnections.toFloat(),
                        onValueChange = { onMaxConnectionsChange(it.roundToInt()) },
                        valueRange = 1f..16f,
                        steps = 14,
                        modifier = Modifier.height(32.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = ObsidianColors.ElectricMint,
                            activeTrackColor = ObsidianColors.ElectricMint,
                            inactiveTrackColor = ObsidianColors.SubtleSurface
                        )
                    )
                }

                SettingsHairlineDivider()

                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsRowHeader(
                        icon = Icons.Default.Layers,
                        accentColor = ObsidianColors.CellularCyan,
                        title = "Max Concurrent Downloads",
                        subtitle = "Normal downloads only — torrents run independently"
                    ) {
                        NeoPopBadge(
                            text = "${settings.maxConcurrentDownloads} ACTIVE",
                            accentColor = ObsidianColors.CellularCyan
                        )
                    }
                    Slider(
                        value = settings.maxConcurrentDownloads.toFloat(),
                        onValueChange = { onMaxConcurrentDownloadsChange(it.roundToInt()) },
                        valueRange = 1f..10f,
                        steps = 8,
                        modifier = Modifier.height(32.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = ObsidianColors.CellularCyan,
                            activeTrackColor = ObsidianColors.CellularCyan,
                            inactiveTrackColor = ObsidianColors.SubtleSurface
                        )
                    )
                }

                SettingsHairlineDivider()

                SettingsSwitchRow(
                    icon = Icons.Default.FormatListNumbered,
                    accentColor = ObsidianColors.NeoGold,
                    title = "Sequential Torrent Order",
                    subtitle = "Prioritize first pieces in order for streaming & preview",
                    checked = settings.torrentSequentialDownload,
                    onCheckedChange = onToggleTorrentSequential
                )

                SettingsHairlineDivider()

                // Global Speed Limit presets
                Column(modifier = Modifier.fillMaxWidth()) {
                    val speedText = when {
                        settings.globalSpeedLimitKbps <= 0 -> "Unlimited"
                        settings.globalSpeedLimitKbps >= 1024 -> "${settings.globalSpeedLimitKbps / 1024} MB/s"
                        else -> "${settings.globalSpeedLimitKbps} KB/s"
                    }
                    SettingsRowHeader(
                        icon = Icons.Default.Speed,
                        accentColor = ObsidianColors.ElectricMint,
                        title = "Global Speed Limit",
                        subtitle = "Cap total download speed • Current: $speedText"
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    val speedPresets = listOf(0 to "MAX", 1024 to "1M/s", 2048 to "2M/s", 5120 to "5M/s")
                    val isCustomSpeed = settings.globalSpeedLimitKbps > 0 &&
                        speedPresets.none { it.first == settings.globalSpeedLimitKbps }
                    val speedChipShape = RoundedCornerShape(7.dp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        speedPresets.forEach { (kbps, label) ->
                            val selected = settings.globalSpeedLimitKbps == kbps
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(speedChipShape)
                                    .background(
                                        if (selected) ObsidianColors.ElectricMint else ObsidianColors.SubtleSurface,
                                        speedChipShape
                                    )
                                    .border(
                                        1.dp,
                                        if (selected) ObsidianColors.PureWhite else ObsidianColors.HairlineBorder,
                                        speedChipShape
                                    )
                                    .clickable { onSpeedLimitKbpsChange(kbps) }
                                    .padding(vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    style = NeoPopTypography.MetricSmall.copy(
                                        fontSize = 10.5.sp,
                                        color = if (selected) ObsidianColors.Background else ObsidianColors.OffWhite
                                    )
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .weight(1.1f)
                                .clip(speedChipShape)
                                .background(
                                    if (isCustomSpeed) ObsidianColors.ElectricMint else ObsidianColors.SubtleSurface,
                                    speedChipShape
                                )
                                .border(
                                    1.dp,
                                    if (isCustomSpeed) ObsidianColors.PureWhite else ObsidianColors.HairlineBorder,
                                    speedChipShape
                                )
                                .clickable { showCustomSpeedDialog = true }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "CUSTOM",
                                style = NeoPopTypography.MetricSmall.copy(
                                    fontSize = 10.5.sp,
                                    color = if (isCustomSpeed) ObsidianColors.Background else ObsidianColors.OffWhite
                                )
                            )
                        }
                    }
                }

                SettingsHairlineDivider()

                // Download Schedule Window
                Column(modifier = Modifier.fillMaxWidth()) {
                    val startLabel = DownloadScheduleHelper.formatMinuteOfDay(settings.scheduleStartMinuteOfDay)
                    val endLabel = DownloadScheduleHelper.formatMinuteOfDay(settings.scheduleEndMinuteOfDay)
                    SettingsSwitchRow(
                        icon = Icons.Default.Schedule,
                        accentColor = ObsidianColors.CellularCyan,
                        title = "Download Schedule",
                        subtitle = if (settings.scheduleEnabled) {
                            "Auto-run scheduled queue from $startLabel to $endLabel"
                        } else {
                            "Run queued scheduled downloads only in a time window"
                        },
                        checked = settings.scheduleEnabled,
                        onCheckedChange = onToggleScheduleEnabled
                    )
                    if (settings.scheduleEnabled) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val timeShape = RoundedCornerShape(7.dp)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(timeShape)
                                    .background(ObsidianColors.SubtleSurface, timeShape)
                                    .border(1.dp, ObsidianColors.HairlineBorder, timeShape)
                                    .clickable {
                                        TimePickerDialog(
                                            controlContext,
                                            { _, hour, minute ->
                                                onScheduleWindowChange(hour * 60 + minute, settings.scheduleEndMinuteOfDay)
                                            },
                                            settings.scheduleStartMinuteOfDay / 60,
                                            settings.scheduleStartMinuteOfDay % 60,
                                            true
                                        ).show()
                                    }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "START $startLabel",
                                    style = NeoPopTypography.MetricSmall.copy(
                                        fontSize = 11.sp,
                                        color = ObsidianColors.ElectricMint
                                    )
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(timeShape)
                                    .background(ObsidianColors.SubtleSurface, timeShape)
                                    .border(1.dp, ObsidianColors.HairlineBorder, timeShape)
                                    .clickable {
                                        TimePickerDialog(
                                            controlContext,
                                            { _, hour, minute ->
                                                onScheduleWindowChange(settings.scheduleStartMinuteOfDay, hour * 60 + minute)
                                            },
                                            settings.scheduleEndMinuteOfDay / 60,
                                            settings.scheduleEndMinuteOfDay % 60,
                                            true
                                        ).show()
                                    }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "END $endLabel",
                                    style = NeoPopTypography.MetricSmall.copy(
                                        fontSize = 11.sp,
                                        color = ObsidianColors.CellularCyan
                                    )
                                )
                            }
                        }
                    }
                }

                SettingsHairlineDivider()

                SettingsSwitchRow(
                    icon = Icons.Default.Refresh,
                    accentColor = ObsidianColors.ElectricMint,
                    title = "Auto-Retry on Drop",
                    subtitle = "Automatically retry transient network drops",
                    checked = settings.autoRetryEnabled,
                    onCheckedChange = onToggleAutoRetry
                )

                SettingsHairlineDivider()

                SettingsRowHeader(
                    icon = Icons.Default.BatteryChargingFull,
                    accentColor = if (batteryOptGranted) ObsidianColors.ElectricMint else ObsidianColors.NeoGold,
                    title = "Unrestricted Battery",
                    subtitle = if (batteryOptGranted) {
                        "Allowed — background downloads & media playback stay active"
                    } else {
                        "Restricted — allow Unrestricted battery so background downloads aren't paused"
                    }
                ) {
                    SettingsActionPill(
                        text = if (batteryOptGranted) "ALLOWED" else "ALLOW",
                        accentColor = if (batteryOptGranted) ObsidianColors.ElectricMint else ObsidianColors.NeoGold,
                        textColor = ObsidianColors.Background,
                        filled = !batteryOptGranted,
                        onClick = onRequestBatteryOptimization
                    )
                }
            }
        }

        // Category 3: Storage & Archives
        SettingsCategoryHeader(
            icon = Icons.Default.Storage,
            title = "STORAGE & ARCHIVES",
            accentColor = ObsidianColors.NeoGold
        )
        NeoPopCard {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    SettingsRowHeader(
                        icon = Icons.Default.Storage,
                        accentColor = if (allFilesGranted) ObsidianColors.ElectricMint else ObsidianColors.NeoGold,
                        title = "All Files Access",
                        subtitle = if (allFilesGranted) {
                            "Allowed — full visibility in Download/, Download/Velocity & Internal Storage"
                        } else {
                            "Allow to view & manage all existing files in Download/ and Internal Storage"
                        }
                    ) {
                        SettingsActionPill(
                            text = if (allFilesGranted) "ALLOWED" else "ALLOW",
                            accentColor = if (allFilesGranted) ObsidianColors.ElectricMint else ObsidianColors.NeoGold,
                            textColor = ObsidianColors.Background,
                            filled = !allFilesGranted,
                            onClick = onRequestAllFilesAccess
                        )
                    }

                    SettingsHairlineDivider()
                }

                SettingsRowHeader(
                    icon = Icons.Default.FolderOpen,
                    accentColor = ObsidianColors.OffWhite,
                    title = "Download Folder",
                    subtitle = settings.safTreeUri ?: "Default: Downloads/Velocity"
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (!settings.safTreeUri.isNullOrBlank()) {
                            SettingsActionPill(
                                text = "RESET",
                                accentColor = ObsidianColors.HairlineBorder,
                                textColor = ObsidianColors.OffWhite,
                                filled = true,
                                onClick = { onSelectSafUri(null) }
                            )
                        }
                        SettingsActionPill(
                            text = "CHANGE",
                            accentColor = ObsidianColors.PureWhite,
                            textColor = ObsidianColors.Background,
                            filled = true,
                            onClick = {
                                val hint = settings.safTreeUri?.let {
                                    runCatching { Uri.parse(it) }.getOrNull()
                                } ?: SafDocumentUtils.defaultVelocityInitialUri()
                                safLauncher.launch(hint)
                            }
                        )
                    }
                }

                SettingsHairlineDivider()

                SettingsSwitchRow(
                    icon = Icons.Default.Category,
                    accentColor = ObsidianColors.ElectricMint,
                    title = "Auto-Sort by File Type",
                    subtitle = "Move files to Movies, Music, Docs, Apps & Misc",
                    checked = settings.autoSortByCategory,
                    onCheckedChange = onToggleAutoSortByCategory
                )

                SettingsHairlineDivider()

                SettingsSwitchRow(
                    icon = Icons.Default.FolderZip,
                    accentColor = ObsidianColors.ElectricMint,
                    title = "Auto-Extract ZIP",
                    subtitle = "Unpack .zip archives automatically on completion",
                    checked = settings.autoExtractZip,
                    onCheckedChange = onToggleAutoExtractZip
                )

                SettingsHairlineDivider()

                SettingsSwitchRow(
                    icon = Icons.Default.AutoDelete,
                    accentColor = ObsidianColors.NeoGold,
                    title = "Delete ZIP After Extract",
                    subtitle = "Remove original archive once files are extracted",
                    checked = settings.deleteZipAfterExtract,
                    onCheckedChange = onToggleDeleteZipAfterExtract
                )

                SettingsHairlineDivider()

                SettingsSwitchRow(
                    icon = Icons.Default.DeleteOutline,
                    accentColor = ObsidianColors.CoralRed,
                    title = "Delete File From Storage",
                    subtitle = "Also move local file to Trash when removing from list",
                    checked = settings.deleteFileFromStorageOnRemove,
                    onCheckedChange = onToggleDeleteFileFromStorageOnRemove
                )

                SettingsHairlineDivider()

                SettingsRowHeader(
                    icon = Icons.Default.Delete,
                    accentColor = ObsidianColors.CoralRed,
                    title = "Trash / Recycle Bin",
                    subtitle = "${trashEntries.size} item(s) • Auto-cleans after 30 days"
                ) {
                    SettingsActionPill(
                        text = "OPEN",
                        accentColor = ObsidianColors.OffWhite,
                        textColor = ObsidianColors.Background,
                        filled = true,
                        onClick = {
                            onRefreshTrash()
                            showTrashDialog = true
                        }
                    )
                }
            }
        }

        // Category 4: Browser & Tools
        SettingsCategoryHeader(
            icon = Icons.Default.Language,
            title = "BROWSER & TOOLS",
            accentColor = ObsidianColors.ElectricMint
        )
        NeoPopCard {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SettingsSwitchRow(
                    icon = Icons.Default.Sensors,
                    accentColor = ObsidianColors.ElectricMint,
                    title = "Media Sniffer",
                    subtitle = "Detect playable video & audio streams in Browser",
                    checked = settings.mediaSnifferEnabled,
                    onCheckedChange = onToggleMediaSniffer
                )

                SettingsHairlineDivider()

                SettingsSwitchRow(
                    icon = Icons.Default.VerticalAlignBottom,
                    accentColor = ObsidianColors.CellularCyan,
                    title = "Bottom Address Bar",
                    subtitle = "Place browser URL bar at bottom of screen",
                    checked = settings.browserBottomAddressBar,
                    onCheckedChange = onToggleBrowserBottomAddressBar
                )

                SettingsHairlineDivider()

                SettingsSwitchRow(
                    icon = Icons.Default.DarkMode,
                    accentColor = ObsidianColors.CellularCyan,
                    title = "Force Dark Web Pages",
                    subtitle = "Apply dark theme rendering to websites",
                    checked = settings.forceDarkWeb,
                    onCheckedChange = onToggleForceDarkWeb
                )

                SettingsHairlineDivider()

                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsRowHeader(
                        icon = Icons.Default.Language,
                        accentColor = ObsidianColors.ElectricMint,
                        title = "Search Engine",
                        subtitle = "Active: ${settings.searchEngine.label}"
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    val engineChipShape = RoundedCornerShape(7.dp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        BrowserSearchEngine.entries.forEach { engine ->
                            val selected = settings.searchEngine == engine
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(engineChipShape)
                                    .background(
                                        if (selected) ObsidianColors.ElectricMint else ObsidianColors.SubtleSurface,
                                        engineChipShape
                                    )
                                    .border(
                                        1.dp,
                                        if (selected) ObsidianColors.PureWhite else ObsidianColors.HairlineBorder,
                                        engineChipShape
                                    )
                                    .clickable { onSearchEngineChange(engine) }
                                    .padding(vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = engine.shortLabel,
                                    style = NeoPopTypography.MetricSmall.copy(
                                        fontSize = 10.5.sp,
                                        color = if (selected) ObsidianColors.Background else ObsidianColors.OffWhite
                                    )
                                )
                            }
                        }
                    }
                }

                SettingsHairlineDivider()

                SettingsRowHeader(
                    icon = Icons.Default.DeleteSweep,
                    accentColor = ObsidianColors.CoralRed,
                    title = "Clear Browsing Data",
                    subtitle = "Clear history, cookies, site storage & cache"
                ) {
                    SettingsActionPill(
                        text = "CLEAR",
                        accentColor = ObsidianColors.CoralRed,
                        textColor = ObsidianColors.PureWhite,
                        filled = true,
                        onClick = { showClearBrowsingDataDialog = true }
                    )
                }

                SettingsHairlineDivider()

                SettingsRowHeader(
                    icon = Icons.Default.Language,
                    accentColor = ObsidianColors.ElectricMint,
                    title = "Default Browser",
                    subtitle = "Open web links from other apps in VelocityDM"
                ) {
                    val context = LocalContext.current
                    var isDefaultBrowser by remember {
                        mutableStateOf(
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                context.getSystemService(RoleManager::class.java)
                                    ?.isRoleHeld(RoleManager.ROLE_BROWSER) == true
                            } else {
                                false
                            }
                        )
                    }
                    val roleLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.StartActivityForResult()
                    ) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            isDefaultBrowser = context.getSystemService(RoleManager::class.java)
                                ?.isRoleHeld(RoleManager.ROLE_BROWSER) == true
                        }
                    }
                    SettingsActionPill(
                        text = if (isDefaultBrowser) "DEFAULT" else "SET DEFAULT",
                        accentColor = ObsidianColors.ElectricMint,
                        textColor = if (isDefaultBrowser) ObsidianColors.ElectricMint else ObsidianColors.Background,
                        filled = !isDefaultBrowser,
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                val rm = context.getSystemService(RoleManager::class.java)
                                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_BROWSER) && !rm.isRoleHeld(RoleManager.ROLE_BROWSER)) {
                                    roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_BROWSER))
                                    return@SettingsActionPill
                                }
                            }
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                            }
                        }
                    )
                }

                SettingsHairlineDivider()

                SettingsRowHeader(
                    icon = Icons.Default.SystemUpdateAlt,
                    accentColor = ObsidianColors.NeoGold,
                    title = "Social Media Extractor",
                    subtitle = ytDlpStatus ?: "Update yt-dlp for YouTube, Instagram, X & TikTok"
                ) {
                    SettingsActionPill(
                        text = "UPDATE",
                        accentColor = ObsidianColors.NeoGold,
                        textColor = ObsidianColors.Background,
                        filled = true,
                        onClick = onUpdateYtDlp
                    )
                }
            }
        }

        // Category 5: Ad Blocker & Safety
        SettingsCategoryHeader(
            icon = Icons.Default.Shield,
            title = "AD BLOCKER & SAFETY",
            accentColor = ObsidianColors.ElectricMint
        )
        NeoPopCard {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SettingsSwitchRow(
                    icon = Icons.Default.Shield,
                    accentColor = ObsidianColors.ElectricMint,
                    title = "uBlock Origin Ad Blocker",
                    subtitle = "Block ads, trackers & popups using uBlock + EasyList",
                    checked = settings.adBlockEnabled,
                    onCheckedChange = onToggleAdBlock
                )

                SettingsHairlineDivider()

                val filterSubtitle = when {
                    !filterStatusText.isNullOrBlank() -> filterStatusText
                    settings.filterListsRuleCount > 0 && settings.filterListsLastUpdatedMs > 0L -> {
                        val relTime = DateUtils.getRelativeTimeSpanString(
                            settings.filterListsLastUpdatedMs,
                            System.currentTimeMillis(),
                            DateUtils.MINUTE_IN_MILLIS
                        )
                        "${settings.filterListsRuleCount} rules • Updated $relTime"
                    }
                    settings.filterListsRuleCount > 0 -> {
                        "${settings.filterListsRuleCount} bundled uBlock rules active"
                    }
                    else -> "uBlock filters, EasyList, EasyPrivacy & Adult list"
                }
                SettingsRowHeader(
                    icon = Icons.Default.Sync,
                    accentColor = ObsidianColors.CellularCyan,
                    title = "Update Filter Lists",
                    subtitle = filterSubtitle
                ) {
                    SettingsActionPill(
                        text = if (isFilterUpdating) "UPDATING" else "UPDATE",
                        accentColor = ObsidianColors.CellularCyan,
                        textColor = ObsidianColors.Background,
                        filled = !isFilterUpdating,
                        enabled = !isFilterUpdating,
                        onClick = onUpdateFilterLists
                    )
                }

                SettingsHairlineDivider()

                SettingsSwitchRow(
                    icon = Icons.Default.Block,
                    accentColor = ObsidianColors.CoralRed,
                    title = "Block Adult Content",
                    subtitle = "Filter adult websites in Normal & Private browsing",
                    checked = settings.blockAdultContent,
                    onCheckedChange = onToggleBlockAdultContent
                )
            }
        }
    }

    if (showCustomCapDialog) {
        CustomNumericInputDialog(
            title = "CUSTOM CELLULAR CAP",
            subtitle = "Enter cellular data limit in MB (0 for unlimited)",
            placeholder = "e.g. 1500",
            currentValue = settings.cellularCapMb,
            onDismiss = { showCustomCapDialog = false },
            onApply = { mb ->
                showCustomCapDialog = false
                onCellularCapChange(mb)
            }
        )
    }

    if (showCustomSpeedDialog) {
        CustomNumericInputDialog(
            title = "CUSTOM SPEED LIMIT",
            subtitle = "Enter max download speed in KB/s (0 for unlimited)",
            placeholder = "e.g. 1500",
            currentValue = settings.globalSpeedLimitKbps.toLong(),
            onDismiss = { showCustomSpeedDialog = false },
            onApply = { kbps ->
                showCustomSpeedDialog = false
                onSpeedLimitKbpsChange(kbps.toInt().coerceAtLeast(0))
            }
        )
    }

    if (showClearBrowsingDataDialog) {
        ClearBrowsingDataDialog(
            onDismiss = { showClearBrowsingDataDialog = false },
            onConfirm = { clearHistory, clearCookies, clearCache ->
                showClearBrowsingDataDialog = false
                onClearBrowsingData(clearHistory, clearCookies, clearCache)
            }
        )
    }

    if (showTrashDialog) {
        TrashDialog(
            entries = trashEntries,
            onRestore = onRestoreTrash,
            onDeleteForever = onDeleteTrashForever,
            onEmptyTrash = onEmptyTrash,
            onDismiss = { showTrashDialog = false }
        )
    }
}

@Composable
private fun BatteryOptimizationRationaleDialog(
    onDismiss: () -> Unit,
    onAllow: () -> Unit
) {
    val dialogShape = RoundedCornerShape(12.dp)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(dialogShape)
                .background(ObsidianColors.ElevatedCard, dialogShape)
                .border(1.dp, ObsidianColors.HairlineBorder, dialogShape)
                .padding(20.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.BatteryChargingFull,
                    contentDescription = null,
                    tint = ObsidianColors.NeoGold,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = "ALLOW BACKGROUND RUN",
                    style = NeoPopTypography.HeadlineMedium.copy(fontSize = 16.sp)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Set battery usage to Unrestricted so large downloads, torrents, and background music playback keep running reliably when the screen is off.",
                style = NeoPopTypography.BodyMedium
            )
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                NeoPopButton(
                    onClick = onDismiss,
                    faceColor = ObsidianColors.SubtleSurface,
                    edgeColor = ObsidianColors.HairlineBorder,
                    bottomEdgeColor = ObsidianColors.Background,
                    height = 42.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "NOT NOW",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite)
                    )
                }
                NeoPopButton(
                    onClick = onAllow,
                    faceColor = ObsidianColors.ElectricMint,
                    edgeColor = ObsidianColors.ElectricMintDim,
                    bottomEdgeColor = ObsidianColors.ElectricMintDim,
                    height = 42.dp,
                    modifier = Modifier.weight(1.2f)
                ) {
                    Text(
                        text = "ALLOW",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.Background)
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsCategoryHeader(
    icon: ImageVector,
    title: String,
    accentColor: Color
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 2.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accentColor,
            modifier = Modifier.size(13.dp)
        )
        Text(
            text = title,
            style = NeoPopTypography.LabelUppercase.copy(
                fontSize = 10.5.sp,
                letterSpacing = 1.1.sp,
                color = accentColor
            )
        )
    }
}

@Composable
private fun SettingsHairlineDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(ObsidianColors.HairlineBorder)
    )
}

@Composable
private fun SettingsRowHeader(
    icon: ImageVector,
    accentColor: Color,
    title: String,
    subtitle: String,
    trailing: (@Composable () -> Unit)? = null
) {
    val badgeShape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(badgeShape)
                .background(accentColor.copy(alpha = 0.12f), badgeShape)
                .border(1.dp, accentColor.copy(alpha = 0.28f), badgeShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(17.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = NeoPopTypography.TitleMedium.copy(
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 17.sp,
                    color = ObsidianColors.OffWhite
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = NeoPopTypography.BodyMedium.copy(
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    color = ObsidianColors.MutedText
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (trailing != null) {
            trailing()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    icon: ImageVector,
    accentColor: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    SettingsRowHeader(
        icon = icon,
        accentColor = accentColor,
        title = title,
        subtitle = subtitle
    ) {
        NeoPopSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun SettingsActionPill(
    text: String,
    accentColor: Color,
    textColor: Color,
    filled: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val pillShape = RoundedCornerShape(7.dp)
    Box(
        modifier = Modifier
            .clip(pillShape)
            .background(if (filled) accentColor else ObsidianColors.SubtleSurface, pillShape)
            .border(1.dp, ObsidianColors.HairlineBorder, pillShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = NeoPopTypography.LabelUppercase.copy(
                fontSize = 10.sp,
                color = if (filled) textColor else accentColor
            ),
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun CustomNumericInputDialog(
    title: String,
    subtitle: String,
    placeholder: String,
    currentValue: Long,
    onDismiss: () -> Unit,
    onApply: (Long) -> Unit
) {
    var input by remember {
        mutableStateOf(if (currentValue > 0L) currentValue.toString() else "")
    }
    val parsedVal = input.trim().toLongOrNull()
    val isValid = parsedVal != null && parsedVal >= 0L

    val dialogShape = RoundedCornerShape(12.dp)
    val inputShape = RoundedCornerShape(10.dp)

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(dialogShape)
                .background(ObsidianColors.ElevatedCard, dialogShape)
                .border(1.dp, ObsidianColors.HairlineBorder, dialogShape)
                .padding(20.dp)
        ) {
            Text(
                text = title,
                style = NeoPopTypography.HeadlineMedium
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = NeoPopTypography.BodyMedium
            )
            Spacer(modifier = Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(inputShape)
                    .background(ObsidianColors.Background, inputShape)
                    .border(1.dp, ObsidianColors.HairlineBorder, inputShape)
                    .padding(12.dp)
            ) {
                if (input.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.SubtleText)
                    )
                }
                BasicTextField(
                    value = input,
                    onValueChange = { next ->
                        if (next.all { it.isDigit() }) input = next
                    },
                    textStyle = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.PureWhite),
                    cursorBrush = SolidColor(ObsidianColors.ElectricMint),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                NeoPopButton(
                    onClick = onDismiss,
                    faceColor = ObsidianColors.SubtleSurface,
                    edgeColor = ObsidianColors.HairlineBorder,
                    bottomEdgeColor = ObsidianColors.Background,
                    height = 44.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "CANCEL",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.MutedText)
                    )
                }
                NeoPopButton(
                    onClick = {
                        if (parsedVal != null && parsedVal >= 0L) onApply(parsedVal)
                    },
                    enabled = isValid,
                    faceColor = ObsidianColors.ElectricMint,
                    edgeColor = ObsidianColors.ElectricMintDim,
                    bottomEdgeColor = ObsidianColors.ElectricMintDim,
                    height = 44.dp,
                    modifier = Modifier.weight(1.2f)
                ) {
                    Text(
                        text = "APPLY",
                        style = NeoPopTypography.LabelUppercase.copy(
                            color = if (isValid) ObsidianColors.Background else ObsidianColors.MutedText
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun AddUrlDialog(
    onDismiss: () -> Unit,
    onImportFromStorage: () -> Unit,
    onSubmit: (String) -> Unit
) {
    var input by remember { mutableStateOf("") }
    val dialogShape = RoundedCornerShape(12.dp)
    val inputShape = RoundedCornerShape(10.dp)
    val iconBtnShape = RoundedCornerShape(8.dp)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(dialogShape)
                .background(ObsidianColors.ElevatedCard, dialogShape)
                .border(1.dp, ObsidianColors.HairlineBorder, dialogShape)
                .padding(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "NEW DOWNLOAD",
                    style = NeoPopTypography.HeadlineMedium
                )
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(iconBtnShape)
                        .background(ObsidianColors.SubtleSurface, iconBtnShape)
                        .border(1.dp, ObsidianColors.HairlineBorder, iconBtnShape)
                        .clickable(onClick = onImportFromStorage),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = "Import from storage",
                        tint = ObsidianColors.ElectricMint,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Paste a direct URL, Magnet link, or import a file from storage",
                style = NeoPopTypography.BodyMedium.copy(fontSize = 12.sp)
            )
            Spacer(modifier = Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(inputShape)
                    .background(ObsidianColors.Background, inputShape)
                    .border(1.dp, ObsidianColors.HairlineBorder, inputShape)
                    .padding(12.dp)
            ) {
                if (input.isEmpty()) {
                    Text(
                        text = "https://...",
                        style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.SubtleText)
                    )
                }
                BasicTextField(
                    value = input,
                    onValueChange = { input = it },
                    textStyle = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.PureWhite),
                    cursorBrush = SolidColor(ObsidianColors.ElectricMint),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                NeoPopButton(
                    onClick = onDismiss,
                    faceColor = ObsidianColors.SubtleSurface,
                    edgeColor = ObsidianColors.HairlineBorder,
                    bottomEdgeColor = ObsidianColors.Background,
                    height = 44.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "CANCEL",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.MutedText)
                    )
                }
                NeoPopButton(
                    onClick = {
                        if (input.isNotBlank()) onSubmit(input.trim())
                    },
                    enabled = input.isNotBlank(),
                    faceColor = ObsidianColors.ElectricMint,
                    edgeColor = ObsidianColors.ElectricMintDim,
                    bottomEdgeColor = ObsidianColors.ElectricMintDim,
                    height = 44.dp,
                    modifier = Modifier.weight(1.2f)
                ) {
                    Text(
                        text = "PROBE LINK",
                        style = NeoPopTypography.LabelUppercase.copy(
                            color = if (input.isNotBlank()) ObsidianColors.Background else ObsidianColors.MutedText
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun ZipPasswordDialog(
    fileName: String,
    wrongPassword: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    val dialogShape = RoundedCornerShape(12.dp)
    val inputShape = RoundedCornerShape(10.dp)

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(dialogShape)
                .background(ObsidianColors.ElevatedCard, dialogShape)
                .border(1.dp, ObsidianColors.HairlineBorder, dialogShape)
                .padding(20.dp)
        ) {
            Text(
                text = "ENCRYPTED ARCHIVE",
                style = NeoPopTypography.HeadlineMedium
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Enter password to extract $fileName",
                style = NeoPopTypography.BodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (wrongPassword) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Incorrect password. Please try again.",
                    style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.CoralRed)
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(inputShape)
                    .background(ObsidianColors.Background, inputShape)
                    .border(
                        1.dp,
                        if (wrongPassword) ObsidianColors.CoralRed else ObsidianColors.HairlineBorder,
                        inputShape
                    )
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (password.isEmpty()) {
                        Text(
                            text = "Archive password",
                            style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.SubtleText)
                        )
                    }
                    BasicTextField(
                        value = password,
                        onValueChange = { password = it },
                        textStyle = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.PureWhite),
                        cursorBrush = SolidColor(ObsidianColors.ElectricMint),
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (showPassword) "HIDE" else "SHOW",
                    style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.ElectricMint),
                    modifier = Modifier.clickable { showPassword = !showPassword }
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                NeoPopButton(
                    onClick = onDismiss,
                    faceColor = ObsidianColors.SubtleSurface,
                    edgeColor = ObsidianColors.HairlineBorder,
                    bottomEdgeColor = ObsidianColors.Background,
                    height = 44.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "CANCEL",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.MutedText)
                    )
                }
                NeoPopButton(
                    onClick = {
                        if (password.isNotEmpty()) onSubmit(password)
                    },
                    enabled = password.isNotEmpty(),
                    faceColor = ObsidianColors.ElectricMint,
                    edgeColor = ObsidianColors.ElectricMintDim,
                    bottomEdgeColor = ObsidianColors.ElectricMintDim,
                    height = 44.dp,
                    modifier = Modifier.weight(1.2f)
                ) {
                    Text(
                        text = "EXTRACT",
                        style = NeoPopTypography.LabelUppercase.copy(
                            color = if (password.isNotEmpty()) ObsidianColors.Background else ObsidianColors.MutedText
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun RefreshLinkDialog(
    entity: DownloadEntity,
    onDismiss: () -> Unit,
    onSubmit: (newUrl: String, newReferer: String?) -> Unit
) {
    var newUrl by remember(entity.id) { mutableStateOf(entity.url) }
    var newReferer by remember(entity.id) { mutableStateOf("") }
    val dialogShape = RoundedCornerShape(12.dp)
    val inputShape = RoundedCornerShape(10.dp)

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(dialogShape)
                .background(ObsidianColors.ElevatedCard, dialogShape)
                .border(1.dp, ObsidianColors.HairlineBorder, dialogShape)
                .padding(20.dp)
        ) {
            Text(
                text = "REFRESH DOWNLOAD LINK",
                style = NeoPopTypography.HeadlineMedium
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Replace expired URL for ${entity.fileName} and resume from ${Formatters.formatBytes(entity.downloadedBytes)}.",
                style = NeoPopTypography.BodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(text = "NEW URL", style = NeoPopTypography.LabelUppercase)
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(inputShape)
                    .background(ObsidianColors.Background, inputShape)
                    .border(1.dp, ObsidianColors.HairlineBorder, inputShape)
                    .padding(12.dp)
            ) {
                BasicTextField(
                    value = newUrl,
                    onValueChange = { newUrl = it },
                    textStyle = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.PureWhite),
                    cursorBrush = SolidColor(ObsidianColors.ElectricMint),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(text = "REFERER (OPTIONAL)", style = NeoPopTypography.LabelUppercase)
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(inputShape)
                    .background(ObsidianColors.Background, inputShape)
                    .border(1.dp, ObsidianColors.HairlineBorder, inputShape)
                    .padding(12.dp)
            ) {
                if (newReferer.isEmpty()) {
                    Text(
                        text = "https://source-site.com/",
                        style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.SubtleText)
                    )
                }
                BasicTextField(
                    value = newReferer,
                    onValueChange = { newReferer = it },
                    textStyle = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.OffWhite),
                    cursorBrush = SolidColor(ObsidianColors.ElectricMint),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                NeoPopButton(
                    onClick = onDismiss,
                    faceColor = ObsidianColors.SubtleSurface,
                    edgeColor = ObsidianColors.HairlineBorder,
                    bottomEdgeColor = ObsidianColors.Background,
                    height = 44.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "CANCEL",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.MutedText)
                    )
                }
                NeoPopButton(
                    onClick = {
                        if (newUrl.isNotBlank()) {
                            onSubmit(newUrl.trim(), newReferer.trim().takeIf { it.isNotBlank() })
                        }
                    },
                    enabled = newUrl.isNotBlank(),
                    faceColor = ObsidianColors.ElectricMint,
                    edgeColor = ObsidianColors.ElectricMintDim,
                    bottomEdgeColor = ObsidianColors.ElectricMintDim,
                    height = 44.dp,
                    modifier = Modifier.weight(1.2f)
                ) {
                    Text(
                        text = "RESUME",
                        style = NeoPopTypography.LabelUppercase.copy(
                            color = if (newUrl.isNotBlank()) ObsidianColors.Background else ObsidianColors.MutedText
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun TorrentFilesDialog(
    entity: DownloadEntity,
    onLoadFiles: suspend () -> List<TorrentFileInfo>,
    onDismiss: () -> Unit,
    onApply: (List<Int>) -> Unit
) {
    var loading by remember { mutableStateOf(true) }
    var files by remember { mutableStateOf<List<TorrentFileInfo>>(emptyList()) }
    var selectedIndices by remember { mutableStateOf<Set<Int>>(emptySet()) }

    LaunchedEffect(entity.id, entity.gid) {
        loading = true
        val loaded = onLoadFiles()
        files = loaded
        selectedIndices = loaded.filter { it.selected }.map { it.index }.toSet()
        loading = false
    }

    val dialogShape = RoundedCornerShape(12.dp)
    val itemShape = RoundedCornerShape(8.dp)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(dialogShape)
                .background(ObsidianColors.ElevatedCard, dialogShape)
                .border(1.dp, ObsidianColors.HairlineBorder, dialogShape)
                .padding(18.dp)
        ) {
            Text(
                text = "TORRENT FILES",
                style = NeoPopTypography.HeadlineMedium
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = entity.fileName,
                style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.MutedText),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(12.dp))

            if (loading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = ObsidianColors.ElectricMint,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(24.dp)
                    )
                }
            } else if (files.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(96.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Metadata still resolving — try again in a moment.",
                        style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.MutedText),
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val selectedBytes = files.filter { it.index in selectedIndices }.sumOf { it.length }
                    Text(
                        text = "${selectedIndices.size}/${files.size} • ${Formatters.formatBytes(selectedBytes)}",
                        style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.ElectricMint)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "ALL",
                            style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite),
                            modifier = Modifier
                                .clip(itemShape)
                                .background(ObsidianColors.SubtleSurface, itemShape)
                                .border(1.dp, ObsidianColors.HairlineBorder, itemShape)
                                .clickable { selectedIndices = files.map { it.index }.toSet() }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                        Text(
                            text = "NONE",
                            style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.MutedText),
                            modifier = Modifier
                                .clip(itemShape)
                                .background(ObsidianColors.SubtleSurface, itemShape)
                                .border(1.dp, ObsidianColors.HairlineBorder, itemShape)
                                .clickable { selectedIndices = emptySet() }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (files.size > 4) 220.dp else (files.size * 52).dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(files, key = { it.index }) { tf ->
                        val checked = tf.index in selectedIndices
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(itemShape)
                                .background(ObsidianColors.SubtleSurface, itemShape)
                                .border(
                                    1.dp,
                                    if (checked) ObsidianColors.ElectricMint.copy(alpha = 0.45f)
                                    else ObsidianColors.HairlineBorder,
                                    itemShape
                                )
                                .clickable {
                                    selectedIndices = if (checked) {
                                        selectedIndices - tf.index
                                    } else {
                                        selectedIndices + tf.index
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    selectedIndices = if (isChecked) {
                                        selectedIndices + tf.index
                                    } else {
                                        selectedIndices - tf.index
                                    }
                                },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = ObsidianColors.ElectricMint,
                                    checkmarkColor = ObsidianColors.Background,
                                    uncheckedColor = ObsidianColors.MutedText
                                ),
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tf.path.substringAfterLast("/"),
                                    style = NeoPopTypography.MetricSmall.copy(
                                        color = if (checked) ObsidianColors.PureWhite else ObsidianColors.MutedText
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${Formatters.formatBytes(tf.completedLength)} / ${Formatters.formatBytes(tf.length)}",
                                    style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.SubtleText)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                NeoPopButton(
                    onClick = onDismiss,
                    faceColor = ObsidianColors.SubtleSurface,
                    edgeColor = ObsidianColors.HairlineBorder,
                    bottomEdgeColor = ObsidianColors.Background,
                    height = 44.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "CANCEL",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.MutedText)
                    )
                }
                val canApply = files.isNotEmpty() && selectedIndices.isNotEmpty()
                NeoPopButton(
                    onClick = { onApply(selectedIndices.toList()) },
                    enabled = canApply,
                    faceColor = ObsidianColors.ElectricMint,
                    edgeColor = ObsidianColors.ElectricMintDim,
                    bottomEdgeColor = ObsidianColors.ElectricMintDim,
                    height = 44.dp,
                    modifier = Modifier.weight(1.2f)
                ) {
                    Text(
                        text = "APPLY",
                        style = NeoPopTypography.LabelUppercase.copy(
                            color = if (canApply) ObsidianColors.Background else ObsidianColors.MutedText
                        )
                    )
                }
            }
        }
    }
}

private fun hasAllFilesAccessPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
    }
}

private fun launchAllFilesAccessSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val intent = runCatching {
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        }.getOrElse {
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        }
    } else {
        val appDetails = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        )
        runCatching { context.startActivity(appDetails) }
    }
}

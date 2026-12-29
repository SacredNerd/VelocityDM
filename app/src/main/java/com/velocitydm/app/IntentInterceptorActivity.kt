package com.velocitydm.app

import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.velocitydm.core.storage.db.DownloadDao
import com.velocitydm.core.storage.db.DownloadEntity
import com.velocitydm.core.storage.export.StorageExporter
import com.velocitydm.core.storage.model.DownloadScheduleHelper
import com.velocitydm.core.storage.model.DownloadSourceType
import com.velocitydm.core.storage.model.DownloadStatus
import com.velocitydm.core.storage.prefs.SettingsRepository
import com.velocitydm.core.ui.components.NeoPopBadge
import com.velocitydm.core.ui.components.NeoPopButton
import com.velocitydm.core.ui.components.NeoPopCard
import com.velocitydm.core.ui.components.NeoPopSwipeToDownload
import com.velocitydm.core.ui.components.NeoPopSwitch
import com.velocitydm.core.ui.theme.NeoPopTypography
import com.velocitydm.core.ui.theme.ObsidianColors
import com.velocitydm.core.ui.theme.VelocityTheme
import com.velocitydm.core.ui.util.Formatters
import com.velocitydm.engine.aria2.DownloadCoordinator
import com.velocitydm.engine.aria2.DownloadForegroundService
import com.velocitydm.engine.aria2.DownloadScheduleManager
import com.velocitydm.engine.aria2.HlsStreamDownloader
import com.velocitydm.engine.aria2.TorrentFileInfo
import com.velocitydm.engine.ytdlp.MediaFormatOption
import com.velocitydm.engine.ytdlp.SocialMediaInfo
import com.velocitydm.engine.ytdlp.YtDlpExtractor
import com.velocitydm.feature.filemanager.data.FileTypeClassifier
import com.velocitydm.feature.filemanager.model.FileCategory
import com.velocitydm.feature.filemanager.model.ViewerType
import com.velocitydm.feature.filemanager.viewer.FileViewerActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class IntentInterceptorActivity : ComponentActivity() {

    companion object {
        const val EXTRA_URL = "extra_url"
        const val EXTRA_FILENAME = "extra_filename"
        const val EXTRA_COOKIES = "extra_cookies"
        const val EXTRA_USER_AGENT = "extra_user_agent"
        const val EXTRA_REFERER = "extra_referer"
        const val EXTRA_FROM_IN_APP_BROWSER = "extra_from_in_app_browser"
        const val EXTRA_PRESELECTED_FORMAT_ID = "extra_preselected_format_id"

        fun launch(
            context: Context,
            url: String,
            fileName: String? = null,
            cookies: String? = null,
            userAgent: String? = null,
            referer: String? = null,
            fromInAppBrowser: Boolean = false,
            preselectedFormatId: String? = null
        ) {
            val intent = Intent(context, IntentInterceptorActivity::class.java).apply {
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_FILENAME, fileName)
                putExtra(EXTRA_COOKIES, cookies)
                putExtra(EXTRA_USER_AGENT, userAgent)
                putExtra(EXTRA_REFERER, referer)
                putExtra(EXTRA_FROM_IN_APP_BROWSER, fromInAppBrowser)
                putExtra(EXTRA_PRESELECTED_FORMAT_ID, preselectedFormatId)
            }
            context.startActivity(intent)
        }
    }

    @Inject lateinit var urlProbeHelper: UrlProbeHelper
    @Inject lateinit var ytDlpExtractor: YtDlpExtractor
    @Inject lateinit var hlsStreamDownloader: HlsStreamDownloader
    @Inject lateinit var downloadCoordinator: DownloadCoordinator
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var downloadDao: DownloadDao
    @Inject lateinit var storageExporter: StorageExporter

    private val activeIntentState = mutableStateOf<Intent?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (handleLocalUriAndFinishIfNeeded(intent)) return
        if (extractUrlFromIntent(intent).isNullOrBlank()) {
            notifyMissingSelectionUrlIfNeeded(intent)
            finish()
            return
        }
        activeIntentState.value = intent
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        if (handleLocalUriAndFinishIfNeeded(intent)) return
        activeIntentState.value = intent

        if (extractUrlFromIntent(intent).isNullOrBlank()) {
            notifyMissingSelectionUrlIfNeeded(intent)
            finish()
            return
        }

        setContent {
            VelocityTheme {
                val currentIntent = activeIntentState.value
                val incomingUrl = remember(currentIntent) { extractUrlFromIntent(currentIntent) }
                if (incomingUrl.isNullOrBlank()) {
                    LaunchedEffect(currentIntent) { finish() }
                } else {
                    key(currentIntent, incomingUrl) {
                        val suggestedName = currentIntent?.getStringExtra(EXTRA_FILENAME)
                        val cookies = currentIntent?.getStringExtra(EXTRA_COOKIES)
                        val userAgent = currentIntent?.getStringExtra(EXTRA_USER_AGENT)
                        val referer = currentIntent?.getStringExtra(EXTRA_REFERER)
                        val fromInAppBrowser = currentIntent?.getBooleanExtra(EXTRA_FROM_IN_APP_BROWSER, false) ?: false
                        val preselectedFormatId = currentIntent?.getStringExtra(EXTRA_PRESELECTED_FORMAT_ID)
                        val isActionViewIntent = currentIntent?.action == Intent.ACTION_VIEW

                        CredStyleDownloadSheet(
                            rawUrl = incomingUrl,
                            suggestedName = suggestedName,
                            cookies = cookies,
                            userAgent = userAgent,
                            referer = referer,
                            fromInAppBrowser = fromInAppBrowser,
                            isExternalViewIntent = isActionViewIntent && !fromInAppBrowser,
                            preselectedFormatId = preselectedFormatId,
                            urlProbeHelper = urlProbeHelper,
                            downloadCoordinator = downloadCoordinator,
                            ytDlpExtractor = ytDlpExtractor,
                            settingsRepository = settingsRepository,
                            downloadDao = downloadDao,
                            storageExporter = storageExporter,
                            onStartDownload = { resolvedUrl, fileName, totalBytes, sourceType, socialInfo, selectedFormat, turboMerge, effectiveReferer, customConnections, customSafTreeUri, selectedFileIndices, btSequential, queueOnly, scheduledForLater ->
                                enqueueAndFinish(
                                    resolvedUrl = resolvedUrl,
                                    fileName = fileName,
                                    totalBytes = totalBytes,
                                    sourceType = sourceType,
                                    socialInfo = socialInfo,
                                    selectedFormat = selectedFormat,
                                    turboMerge = turboMerge,
                                    cookies = cookies,
                                    userAgent = userAgent,
                                    referer = effectiveReferer,
                                    customConnections = customConnections,
                                    customSafTreeUri = customSafTreeUri,
                                    selectedFileIndices = selectedFileIndices,
                                    btSequential = btSequential,
                                    queueOnly = queueOnly,
                                    scheduledForLater = scheduledForLater
                                )
                            },
                            onRefreshExisting = { existing, resolvedUrl, totalBytes, sourceType, turboMerge, effectiveReferer, customConnections, customSafTreeUri ->
                                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                                    try {
                                        downloadCoordinator.refreshDownloadLink(
                                            entity = existing,
                                            newUrl = resolvedUrl,
                                            newReferer = effectiveReferer,
                                            newCookies = cookies,
                                            newUserAgent = userAgent,
                                            newTotalBytes = totalBytes,
                                            newTurboMerge = turboMerge,
                                            newConnections = customConnections,
                                            newCustomSafTreeUri = customSafTreeUri,
                                            newSourceType = sourceType
                                        )
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (_: Throwable) {
                                    }
                                }
                                finish()
                            },
                            onDismiss = { finish() }
                        )
                    }
                }
            }
        }
    }

    private fun enqueueAndFinish(
        resolvedUrl: String,
        fileName: String,
        totalBytes: Long,
        sourceType: DownloadSourceType,
        socialInfo: SocialMediaInfo?,
        selectedFormat: MediaFormatOption?,
        turboMerge: Boolean,
        cookies: String?,
        userAgent: String?,
        referer: String?,
        customConnections: Int,
        customSafTreeUri: String?,
        selectedFileIndices: String?,
        btSequential: Boolean,
        queueOnly: Boolean,
        scheduledForLater: Boolean
    ) {
        val safeFileName = sanitizeInterceptorFileName(fileName, "download.bin")
        if (scheduledForLater) {
            CoroutineScope(Dispatchers.IO).launch {
                runCatching {
                    if (!settingsRepository.settings.first().scheduleEnabled) {
                        settingsRepository.setScheduleEnabled(true)
                    }
                    val updated = settingsRepository.settings.first()
                    DownloadScheduleManager.syncAlarm(this@IntentInterceptorActivity, updated)
                    if (DownloadScheduleHelper.isWithinWindow(
                            DownloadScheduleHelper.currentMinuteOfDay(),
                            updated.scheduleStartMinuteOfDay,
                            updated.scheduleEndMinuteOfDay
                        )
                    ) {
                        DownloadForegroundService.start(this@IntentInterceptorActivity)
                    }
                }
            }
        }
        if (socialInfo != null && selectedFormat != null) {
            if (queueOnly || scheduledForLater) {
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        ytDlpExtractor.enqueueQueuedSocial(
                            info = socialInfo,
                            selectedFormat = selectedFormat,
                            customFileName = safeFileName,
                            cookiesHeader = cookies,
                            turboMerge = turboMerge,
                            customSafTreeUri = customSafTreeUri,
                            scheduledForLater = scheduledForLater
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                    }
                }
            } else {
                ytDlpExtractor.enqueueDownload(
                    info = socialInfo,
                    selectedFormat = selectedFormat,
                    customFileName = safeFileName,
                    cookiesHeader = cookies,
                    turboMerge = turboMerge,
                    customSafTreeUri = customSafTreeUri
                )
            }
            finish()
        } else {
            val headers = buildMap {
                if (!cookies.isNullOrBlank()) put("Cookie", cookies)
                if (!userAgent.isNullOrBlank()) put("User-Agent", userAgent)
                if (!referer.isNullOrBlank()) put("Referer", referer)
                if (!selectedFileIndices.isNullOrBlank()) {
                    put(DownloadCoordinator.INTERNAL_SELECT_FILE_KEY, selectedFileIndices)
                }
                if (sourceType == DownloadSourceType.TORRENT) {
                    put(DownloadCoordinator.INTERNAL_TORRENT_SEQUENTIAL_KEY, btSequential.toString())
                }
            }
            val cleanStreamPath = resolvedUrl.substringBefore('#').substringBefore('?').lowercase()
            val isHls = cleanStreamPath.endsWith(".m3u8")
            val isDash = cleanStreamPath.endsWith(".mpd")
            if (isHls && !queueOnly && !scheduledForLater) {
                hlsStreamDownloader.enqueueStreamDownload(
                    streamUrl = resolvedUrl,
                    customFileName = safeFileName,
                    headers = headers,
                    turboMerge = turboMerge,
                    customSafTreeUri = customSafTreeUri
                )
                finish()
                return
            }
            if (isDash && !queueOnly && !scheduledForLater) {
                ytDlpExtractor.enqueueStreamUrlDownload(
                    streamUrl = resolvedUrl,
                    customFileName = safeFileName,
                    headers = headers,
                    turboMerge = turboMerge,
                    customSafTreeUri = customSafTreeUri
                )
                finish()
                return
            }
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    if (queueOnly || scheduledForLater) {
                        downloadCoordinator.enqueueQueuedDownload(
                            url = resolvedUrl,
                            fileName = safeFileName,
                            totalBytes = totalBytes,
                            sourceType = if (isHls || isDash) DownloadSourceType.SOCIAL_MEDIA else sourceType,
                            headers = headers,
                            turboMerge = turboMerge,
                            maxConnections = customConnections,
                            customSafTreeUri = customSafTreeUri,
                            scheduledForLater = scheduledForLater
                        )
                    } else {
                        downloadCoordinator.enqueueDirectDownload(
                            url = resolvedUrl,
                            fileName = safeFileName,
                            totalBytes = totalBytes,
                            sourceType = sourceType,
                            headers = headers,
                            turboMerge = turboMerge,
                            maxConnections = customConnections,
                            customSafTreeUri = customSafTreeUri
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
            }
            finish()
        }
    }

    private fun handleLocalUriAndFinishIfNeeded(intent: Intent?): Boolean {
        if (intent?.action != Intent.ACTION_VIEW) return false
        val uri = intent.data ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "content" && scheme != "file") return false

        val mime = intent.type?.lowercase().orEmpty()
        val path = uri.toString().lowercase().substringBefore("?")
        val isTorrent = mime == "application/x-bittorrent" || path.endsWith(".torrent")
        if (isTorrent) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    downloadCoordinator.enqueueFromStorageFile(uri)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
            }
        }
        finish()
        return true
    }

    private fun notifyMissingSelectionUrlIfNeeded(intent: Intent?) {
        if (intent?.action == Intent.ACTION_PROCESS_TEXT) {
            Toast.makeText(this, "No downloadable URL found in selection", Toast.LENGTH_SHORT).show()
        }
    }

    private fun extractUrlFromIntent(intent: Intent?): String? {
        if (intent == null) return null
        val clipText = runCatching {
            intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        }.getOrNull()
        val processText = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
        return resolveIntentUrl(
            action = intent.action,
            extraUrl = intent.getStringExtra(EXTRA_URL),
            extraText = intent.getStringExtra(Intent.EXTRA_TEXT),
            clipText = clipText,
            dataString = intent.dataString,
            processText = processText
        )
    }
}

private data class DuplicatePromptState(
    val existing: DownloadEntity,
    val suggestedRename: String,
    val queueOnly: Boolean
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CredStyleDownloadSheet(
    rawUrl: String,
    suggestedName: String?,
    cookies: String?,
    userAgent: String?,
    referer: String?,
    fromInAppBrowser: Boolean,
    isExternalViewIntent: Boolean,
    preselectedFormatId: String?,
    urlProbeHelper: UrlProbeHelper,
    downloadCoordinator: DownloadCoordinator,
    ytDlpExtractor: YtDlpExtractor,
    settingsRepository: SettingsRepository,
    downloadDao: DownloadDao,
    storageExporter: StorageExporter,
    onStartDownload: (
        resolvedUrl: String,
        fileName: String,
        totalBytes: Long,
        sourceType: DownloadSourceType,
        socialInfo: SocialMediaInfo?,
        selectedFormat: MediaFormatOption?,
        turboMerge: Boolean,
        effectiveReferer: String?,
        customConnections: Int,
        customSafTreeUri: String?,
        selectedFileIndices: String?,
        btSequential: Boolean,
        queueOnly: Boolean,
        scheduledForLater: Boolean
    ) -> Unit,
    onRefreshExisting: (
        existing: DownloadEntity,
        resolvedUrl: String,
        totalBytes: Long,
        sourceType: DownloadSourceType,
        turboMerge: Boolean,
        effectiveReferer: String?,
        customConnections: Int,
        customSafTreeUri: String?
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var isProbing by remember { mutableStateOf(true) }
    var isRefiningFormats by remember { mutableStateOf(false) }
    var fileNameEdited by remember { mutableStateOf(false) }
    var fileName by remember { mutableStateOf(suggestedName ?: "Probing...") }
    var resolvedUrl by remember { mutableStateOf(rawUrl) }
    var totalBytes by remember { mutableStateOf(0L) }
    var sourceBadge by remember { mutableStateOf<String?>(null) }
    var sourceType by remember { mutableStateOf(DownloadSourceType.HTTP) }
    var socialInfo by remember { mutableStateOf<SocialMediaInfo?>(null) }
    var selectedFormat by remember { mutableStateOf<MediaFormatOption?>(null) }
    var turboMerge by remember { mutableStateOf(true) }
    var selectedSafUri by remember { mutableStateOf<String?>(null) }
    var maxConnections by remember { mutableStateOf(16) }
    var btSequential by remember { mutableStateOf(false) }
    var refererInput by remember { mutableStateOf(referer.orEmpty()) }
    var showCustomizeOptions by remember { mutableStateOf(false) }
    var httpStatusCode by remember { mutableStateOf(200) }
    var duplicatePrompt by remember { mutableStateOf<DuplicatePromptState?>(null) }
    var torrentFiles by remember { mutableStateOf<List<TorrentFileInfo>>(emptyList()) }
    var selectedTorrentIndices by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var isProbingTorrentFiles by remember { mutableStateOf(false) }
    var probedMimeType by remember { mutableStateOf<String?>(null) }
    var isWebPageResponse by remember(rawUrl) { mutableStateOf(false) }
    var existingAutoRefreshEntity by remember(rawUrl) { mutableStateOf<DownloadEntity?>(null) }
    var isResolvingStreamUrl by remember { mutableStateOf(false) }
    var isCheckingDuplicate by remember { mutableStateOf(false) }
    var supportsResume by remember { mutableStateOf<Boolean?>(null) }
    var scheduleForLater by remember { mutableStateOf(false) }
    var scheduleStartMinute by remember { mutableIntStateOf(0) }

    val streamViewerType = remember(sourceType, resolvedUrl, fileName, probedMimeType, selectedFormat) {
        when (sourceType) {
            DownloadSourceType.SOCIAL_MEDIA -> {
                if (selectedFormat?.isAudioOnly == true) ViewerType.AUDIO else ViewerType.VIDEO
            }
            DownloadSourceType.HTTP, DownloadSourceType.BROWSER -> {
                detectStreamableViewerType(
                    url = resolvedUrl,
                    fileName = fileName,
                    mimeType = probedMimeType
                )
            }
            else -> null
        }
    }

    val selectedFileCsv = remember(torrentFiles, selectedTorrentIndices) {
        if (torrentFiles.isEmpty() || selectedTorrentIndices.size == torrentFiles.size) {
            null
        } else {
            selectedTorrentIndices.sorted().joinToString(",").takeIf { it.isNotBlank() }
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            selectedSafUri = uri.toString()
        }
    }

    val savePathLabel = remember(selectedSafUri) {
        storageExporter.resolveFolderDisplayName(selectedSafUri)
    }

    fun submitWithDuplicateCheck(queueOnly: Boolean) {
        if (isCheckingDuplicate) return
        if (sourceType == DownloadSourceType.TORRENT && torrentFiles.isNotEmpty() && selectedTorrentIndices.isEmpty()) {
            android.widget.Toast.makeText(context, "Select at least one file", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val safeBaseName = sanitizeInterceptorFileName(fileName, "download.bin")
        isCheckingDuplicate = true
        scope.launch {
            try {
                val checkName = resolveFinalFileName(safeBaseName, socialInfo, selectedFormat)
                val existing = downloadDao.findByFileName(checkName)
                if (existing != null) {
                    if (shouldAutoUpdateExistingDownload(existing, isWebPageResponse)) {
                        onRefreshExisting(
                            existing,
                            resolvedUrl,
                            totalBytes,
                            sourceType,
                            turboMerge,
                            refererInput.trim().takeIf { it.isNotBlank() },
                            maxConnections,
                            selectedSafUri
                        )
                    } else {
                        duplicatePrompt = DuplicatePromptState(
                            existing = existing,
                            suggestedRename = suggestRenamedFileName(safeBaseName),
                            queueOnly = queueOnly
                        )
                    }
                } else {
                    onStartDownload(
                        resolvedUrl,
                        safeBaseName,
                        totalBytes,
                        sourceType,
                        socialInfo,
                        selectedFormat,
                        turboMerge,
                        refererInput.trim().takeIf { it.isNotBlank() },
                        maxConnections,
                        selectedSafUri,
                        selectedFileCsv,
                        btSequential,
                        queueOnly || scheduleForLater,
                        scheduleForLater
                    )
                }
            } finally {
                isCheckingDuplicate = false
            }
        }
    }

    suspend fun probeDirect(activeReferer: String?): DirectProbeResult {
        val headers = buildMap {
            if (!cookies.isNullOrBlank()) put("Cookie", cookies)
            if (!userAgent.isNullOrBlank()) put("User-Agent", userAgent)
            if (!activeReferer.isNullOrBlank()) put("Referer", activeReferer.trim())
        }
        val probe = urlProbeHelper.probeDirectUrl(rawUrl, headers, suggestedName)
        resolvedUrl = probe.url
        if (!fileNameEdited) {
            fileName = probe.fileName
        }
        totalBytes = probe.totalBytes
        httpStatusCode = probe.httpStatusCode
        probedMimeType = probe.mimeType
        supportsResume = probe.supportsRanges
        if (refererInput.isBlank() && !probe.inferredReferer.isNullOrBlank()) {
            refererInput = probe.inferredReferer
        }
        if (probe.httpStatusCode >= 400) {
            showCustomizeOptions = true
        }
        sourceType = if (!cookies.isNullOrBlank()) DownloadSourceType.BROWSER else DownloadSourceType.HTTP
        sourceBadge = null
        val isHtmlResponse = probe.mimeType?.contains("text/html", ignoreCase = true) == true ||
            probe.mimeType?.contains("xhtml", ignoreCase = true) == true
        val isHttpScheme = rawUrl.startsWith("http://", ignoreCase = true) ||
            rawUrl.startsWith("https://", ignoreCase = true)
        isWebPageResponse = !fromInAppBrowser &&
            isHttpScheme &&
            !probe.isAttachment &&
            isHtmlResponse &&
            !looksLikeDirectBinaryUrl(rawUrl) &&
            !looksLikeDirectBinaryUrl(probe.url)
        return probe
    }

    LaunchedEffect(fileName, socialInfo, selectedFormat, isProbing, isWebPageResponse) {
        if (isProbing || isWebPageResponse) {
            existingAutoRefreshEntity = null
            return@LaunchedEffect
        }
        val safeBaseName = sanitizeInterceptorFileName(fileName, "download.bin")
        val checkName = resolveFinalFileName(safeBaseName, socialInfo, selectedFormat)
        val existing = downloadDao.findByFileName(checkName)
        existingAutoRefreshEntity = if (existing != null && shouldAutoUpdateExistingDownload(existing, isWebPageResponse = false)) {
            existing
        } else {
            null
        }
    }

    LaunchedEffect(rawUrl) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val settings = settingsRepository.settings.first()
        turboMerge = settings.turboMergeEnabled
        maxConnections = settings.maxConnections
        btSequential = settings.torrentSequentialDownload
        selectedSafUri = settings.safTreeUri
        scheduleStartMinute = settings.scheduleStartMinuteOfDay

        if (urlProbeHelper.isMagnetOrTorrent(rawUrl)) {
            sourceType = DownloadSourceType.TORRENT
            sourceBadge = "MAGNET • TORRENT"
            supportsResume = true
            fileName = suggestedName?.takeIf { it.isNotBlank() }
                ?: urlProbeHelper.extractMagnetDisplayName(rawUrl)
                ?: "torrent_${System.currentTimeMillis()}"
            isProbing = false
            isProbingTorrentFiles = true
            val probeResult = downloadCoordinator.probeTorrentFiles(rawUrl)
            isProbingTorrentFiles = false
            if (probeResult != null) {
                if (!fileNameEdited && !probeResult.name.isNullOrBlank()) {
                    fileName = probeResult.name!!
                }
                torrentFiles = probeResult.files
                selectedTorrentIndices = probeResult.files.map { it.index }.toSet()
                if (probeResult.totalBytes > 0L) {
                    totalBytes = probeResult.totalBytes
                }
            }
        } else if (urlProbeHelper.isSocialMediaUrl(rawUrl)) {
            sourceType = DownloadSourceType.SOCIAL_MEDIA
            val instant = ytDlpExtractor.fallbackSocialInfo(rawUrl, null)
            socialInfo = instant
            if (!fileNameEdited) {
                fileName = suggestedName?.takeIf { it.isNotBlank() } ?: instant.title
            }
            sourceBadge = "${instant.extractor.uppercase()} • YT-DLP"
            selectedFormat = instant.formats.firstOrNull { it.id == preselectedFormatId }
                ?: instant.formats.firstOrNull()
            isProbing = false
            isRefiningFormats = true

            val oEmbedDeferred = async { ytDlpExtractor.fastOEmbedProbe(rawUrl) }
            val fullProbeDeferred = async { ytDlpExtractor.probeUrl(rawUrl, cookies) }

            val oEmbed = oEmbedDeferred.await()
            if (oEmbed != null) {
                val currentSelectionId = selectedFormat?.id ?: preselectedFormatId
                socialInfo = oEmbed
                if (!fileNameEdited) {
                    fileName = oEmbed.title
                }
                sourceBadge = "${oEmbed.extractor.uppercase()} • YT-DLP"
                selectedFormat = oEmbed.formats.firstOrNull { it.id == currentSelectionId }
                    ?: oEmbed.formats.firstOrNull()
            }

            fullProbeDeferred.await().onSuccess { info ->
                val currentSelectionId = selectedFormat?.id ?: preselectedFormatId
                socialInfo = info
                if (!fileNameEdited) {
                    fileName = info.title
                }
                sourceBadge = "${info.extractor.uppercase()} • YT-DLP"
                selectedFormat = info.formats.firstOrNull { it.id == currentSelectionId }
                    ?: info.formats.firstOrNull()
            }
            isRefiningFormats = false
        } else {
            val probe = probeDirect(refererInput.takeIf { it.isNotBlank() })
            if (isExternalViewIntent && isWebPageResponse) {
                MainActivity.openUrlInBrowser(context, probe.url)
                onDismiss()
                return@LaunchedEffect
            }
            isProbing = false
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val sheetShape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
        val dragHandleShape = RoundedCornerShape(2.dp)
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            shape = sheetShape,
            containerColor = ObsidianColors.ElevatedCard,
            contentColor = ObsidianColors.PureWhite,
            dragHandle = {
                Box(
                    modifier = Modifier
                        .padding(top = 12.dp, bottom = 8.dp)
                        .width(44.dp)
                        .height(4.dp)
                        .clip(dragHandleShape)
                        .background(ObsidianColors.StrongBorder, dragHandleShape)
                )
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp)
            ) {
                // Header Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f, fill = false),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val badgeText = sourceBadge
                        if (!badgeText.isNullOrBlank()) {
                            NeoPopBadge(
                                text = badgeText,
                                accentColor = if (socialInfo != null) ObsidianColors.NeoGold else ObsidianColors.ElectricMint
                            )
                        } else {
                            Text(
                                text = "NEW DOWNLOAD",
                                style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.ElectricMint)
                            )
                        }
                        if (!isProbing && supportsResume != null) {
                            Text(
                                text = if (supportsResume == true) "• RESUMABLE" else "• NO RESUME",
                                style = NeoPopTypography.LabelUppercase.copy(
                                    fontSize = 9.sp,
                                    color = if (supportsResume == true) {
                                        ObsidianColors.ElectricMint.copy(alpha = 0.7f)
                                    } else {
                                        ObsidianColors.NeoGold.copy(alpha = 0.7f)
                                    }
                                ),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        if (!isProbing && httpStatusCode >= 400) {
                            NeoPopBadge(
                                text = "HTTP $httpStatusCode • CHECK REFERER",
                                accentColor = ObsidianColors.CoralRed
                            )
                        }
                        if (!isProbing && isRefiningFormats) {
                            NeoPopBadge(
                                text = "UPDATING FORMATS...",
                                accentColor = ObsidianColors.CellularCyan
                            )
                        } else if (!isProbing && !socialInfo?.probeWarning.isNullOrBlank()) {
                            NeoPopBadge(
                                text = "FALLBACK PRESETS",
                                accentColor = ObsidianColors.NeoGold
                            )
                        }
                    }
                    fun launchStreamPreview() {
                        if (isResolvingStreamUrl || streamViewerType == null) return
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val displayTitle = resolveFinalFileName(fileName, socialInfo, selectedFormat)
                        if (sourceType == DownloadSourceType.SOCIAL_MEDIA) {
                            isResolvingStreamUrl = true
                            val isAudio = streamViewerType == ViewerType.AUDIO
                            scope.launch {
                                val res = ytDlpExtractor.resolveDirectStreamUrl(
                                    url = resolvedUrl,
                                    isAudioOnly = isAudio,
                                    cookiesHeader = cookies
                                )
                                isResolvingStreamUrl = false
                                res.onSuccess { streamUrl ->
                                    FileViewerActivity.launchUri(
                                        context = context,
                                        uriString = streamUrl,
                                        fileName = displayTitle,
                                        forcedViewer = streamViewerType
                                    )
                                }.onFailure { err ->
                                    android.widget.Toast.makeText(
                                        context,
                                        "Stream failed: ${err.message ?: "Unavailable"}",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        } else {
                            val streamHeaders = buildMap {
                                if (!cookies.isNullOrBlank()) put("Cookie", cookies)
                                if (!userAgent.isNullOrBlank()) put("User-Agent", userAgent)
                                val effRef = refererInput.trim()
                                if (effRef.isNotBlank()) put("Referer", effRef)
                            }
                            FileViewerActivity.launchUri(
                                context = context,
                                uriString = resolvedUrl,
                                fileName = displayTitle,
                                forcedViewer = streamViewerType,
                                httpHeaders = streamHeaders
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (totalBytes > 0L) {
                            Text(
                                text = Formatters.formatBytes(totalBytes),
                                style = NeoPopTypography.MetricMedium.copy(color = ObsidianColors.ElectricMint)
                            )
                        }
                        if (!fromInAppBrowser && !isProbing && streamViewerType != null) {
                            val playDesc = if (streamViewerType == ViewerType.AUDIO) {
                                "Play audio in app"
                            } else {
                                "Play video in app"
                            }
                            if (isResolvingStreamUrl) {
                                CircularProgressIndicator(
                                    color = ObsidianColors.ElectricMint,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = playDesc,
                                    tint = ObsidianColors.ElectricMint,
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clickable { launchStreamPreview() }
                                )
                            }
                        }
                        if (!isProbing) {
                            Icon(
                                imageVector = Icons.Default.Schedule,
                                contentDescription = "Schedule start time",
                                tint = ObsidianColors.CellularCyan,
                                modifier = Modifier
                                    .size(20.dp)
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        TimePickerDialog(
                                            context,
                                            { _, hour, minute ->
                                                val pickedStart = hour * 60 + minute
                                                val pickedEnd = (pickedStart + 6 * 60) % 1440
                                                scheduleStartMinute = pickedStart
                                                scheduleForLater = true
                                                scope.launch {
                                                    settingsRepository.setScheduleWindow(pickedStart, pickedEnd)
                                                    settingsRepository.setScheduleEnabled(true)
                                                    submitWithDuplicateCheck(queueOnly = true)
                                                }
                                            },
                                            scheduleStartMinute / 60,
                                            scheduleStartMinute % 60,
                                            android.text.format.DateFormat.is24HourFormat(context)
                                        ).show()
                                    }
                            )
                        }
                        if (!fromInAppBrowser && (rawUrl.startsWith("http://", true) || rawUrl.startsWith("https://", true))) {
                            Icon(
                                imageVector = Icons.Default.Language,
                                contentDescription = "Open in Browser",
                                tint = ObsidianColors.CellularCyan,
                                modifier = Modifier
                                    .size(20.dp)
                                    .clickable {
                                        MainActivity.openUrlInBrowser(context, resolvedUrl)
                                        onDismiss()
                                    }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (isProbing) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(
                            color = ObsidianColors.ElectricMint,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "PROBING SOURCE METADATA...",
                            style = NeoPopTypography.LabelUppercase
                        )
                    }
                } else {
                    // Compact Thumbnail + Inline Filename
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!socialInfo?.thumbnailUrl.isNullOrBlank()) {
                            val thumbShape = RoundedCornerShape(8.dp)
                            AsyncImage(
                                model = socialInfo?.thumbnailUrl,
                                contentDescription = "Thumbnail",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(thumbShape)
                                    .border(1.dp, ObsidianColors.HairlineBorder, thumbShape)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "FILE NAME",
                                style = NeoPopTypography.LabelUppercase
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            val inputShape = RoundedCornerShape(10.dp)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(inputShape)
                                    .background(ObsidianColors.Background, inputShape)
                                    .border(1.dp, ObsidianColors.HairlineBorder, inputShape)
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                BasicTextField(
                                    value = fileName,
                                    onValueChange = {
                                        fileName = it
                                        fileNameEdited = true
                                    },
                                    singleLine = true,
                                    textStyle = NeoPopTypography.TitleMedium,
                                    cursorBrush = SolidColor(ObsidianColors.ElectricMint),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }

                    // Format Selector for Social Media (kept accessible above collapsed options)
                    val formats = socialInfo?.formats.orEmpty()
                    if (formats.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        val formatChipShape = RoundedCornerShape(8.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            formats.forEach { option ->
                                val isSelected = option.id == selectedFormat?.id
                                Box(
                                    modifier = Modifier
                                        .clip(formatChipShape)
                                        .background(
                                            if (isSelected) ObsidianColors.ElectricMint
                                            else ObsidianColors.SubtleSurface,
                                            formatChipShape
                                        )
                                        .border(
                                            1.dp,
                                            if (isSelected) ObsidianColors.PureWhite else ObsidianColors.HairlineBorder,
                                            formatChipShape
                                        )
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            selectedFormat = option
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = option.label,
                                        style = NeoPopTypography.LabelUppercase.copy(
                                            color = if (isSelected) ObsidianColors.Background else ObsidianColors.OffWhite
                                        )
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Collapsible Options Summary Bar (Folder, Turbo, Connections, Torrent Files, Add to Queue)
                    val optionsSummary = buildOptionsSummary(
                        savePathLabel = savePathLabel,
                        turboMerge = turboMerge,
                        sourceType = sourceType,
                        isSocial = socialInfo != null,
                        maxConnections = maxConnections,
                        torrentFiles = torrentFiles,
                        selectedTorrentCount = selectedTorrentIndices.size,
                        isProbingTorrentFiles = isProbingTorrentFiles
                    )
                    val optionsExpanded = showCustomizeOptions
                    val barShape = RoundedCornerShape(10.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(barShape)
                            .background(
                                if (optionsExpanded) ObsidianColors.ElectricMint.copy(alpha = 0.08f)
                                else ObsidianColors.SubtleSurface,
                                barShape
                            )
                            .border(
                                1.dp,
                                if (httpStatusCode >= 400) ObsidianColors.CoralRed.copy(alpha = 0.7f)
                                else if (optionsExpanded) ObsidianColors.ElectricMint.copy(alpha = 0.5f)
                                else ObsidianColors.HairlineBorder,
                                barShape
                            )
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                showCustomizeOptions = !showCustomizeOptions
                            }
                            .padding(horizontal = 11.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = "Options",
                                tint = if (optionsExpanded) ObsidianColors.ElectricMint else ObsidianColors.CellularCyan,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = optionsSummary,
                                style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.OffWhite),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = if (optionsExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = if (optionsExpanded) "Collapse options" else "Expand options",
                            tint = if (optionsExpanded) ObsidianColors.ElectricMint else ObsidianColors.MutedText,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    AnimatedVisibility(
                        visible = optionsExpanded,
                        enter = expandVertically(),
                        exit = shrinkVertically()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            DownloadOptionsPanel(
                                savePathLabel = savePathLabel,
                                hasCustomSafUri = !selectedSafUri.isNullOrBlank(),
                                onChangeFolder = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    folderPickerLauncher.launch(null)
                                },
                                onResetFolder = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    selectedSafUri = null
                                },
                                turboMerge = turboMerge,
                                onTurboMergeChange = { turboMerge = it },
                                isSocial = socialInfo != null,
                                sourceType = sourceType,
                                maxConnections = maxConnections,
                                onDecrementConnections = {
                                    if (maxConnections > 1) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        maxConnections--
                                    }
                                },
                                onIncrementConnections = {
                                    if (maxConnections < 16) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        maxConnections++
                                    }
                                },
                                btSequential = btSequential,
                                onBtSequentialChange = { btSequential = it },
                                refererInput = refererInput,
                                onRefererChange = { refererInput = it },
                                httpStatusCode = httpStatusCode,
                                onReprobe = {
                                    if (!isProbing) {
                                        scope.launch {
                                            isProbing = true
                                            try {
                                                probeDirect(refererInput.takeIf { it.isNotBlank() })
                                            } finally {
                                                isProbing = false
                                            }
                                        }
                                    }
                                },
                                torrentFiles = torrentFiles,
                                selectedTorrentIndices = selectedTorrentIndices,
                                isProbingTorrentFiles = isProbingTorrentFiles,
                                onSelectAllTorrentFiles = {
                                    selectedTorrentIndices = torrentFiles.map { it.index }.toSet()
                                    totalBytes = torrentFiles.sumOf { it.length }
                                },
                                onSelectNoTorrentFiles = {
                                    selectedTorrentIndices = emptySet()
                                    totalBytes = 0L
                                },
                                onToggleTorrentFile = { tf, checked ->
                                    val next = if (checked) {
                                        selectedTorrentIndices + tf.index
                                    } else {
                                        selectedTorrentIndices - tf.index
                                    }
                                    selectedTorrentIndices = next
                                    totalBytes = torrentFiles.filter { it.index in next }.sumOf { it.length }
                                },
                                onAddToQueue = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    submitWithDuplicateCheck(queueOnly = true)
                                }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    if (isWebPageResponse) {
                        val pageNoticeShape = RoundedCornerShape(10.dp)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(pageNoticeShape)
                                .background(ObsidianColors.CellularCyan.copy(alpha = 0.08f), pageNoticeShape)
                                .border(1.dp, ObsidianColors.CellularCyan.copy(alpha = 0.45f), pageNoticeShape)
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = "WEBPAGE DETECTED INSTEAD OF FILE",
                                style = NeoPopTypography.LabelUppercase.copy(
                                    color = ObsidianColors.CellularCyan,
                                    fontSize = 10.sp
                                )
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "Open in Velocity Browser to download the real file from the page.",
                                style = NeoPopTypography.BodyMedium.copy(
                                    color = ObsidianColors.OffWhite,
                                    fontSize = 12.sp
                                )
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            NeoPopButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    MainActivity.openUrlInBrowser(context, resolvedUrl)
                                    onDismiss()
                                },
                                faceColor = ObsidianColors.CellularCyan,
                                edgeColor = Color(0xFF0097A7),
                                bottomEdgeColor = Color(0xFF006064),
                                height = 46.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Language,
                                    contentDescription = null,
                                    tint = ObsidianColors.Background,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "OPEN IN BROWSER",
                                    style = NeoPopTypography.LabelUppercase.copy(
                                        color = ObsidianColors.Background
                                    )
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    if (existingAutoRefreshEntity != null && !isWebPageResponse) {
                        val refreshNoticeShape = RoundedCornerShape(10.dp)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(refreshNoticeShape)
                                .background(ObsidianColors.ElectricMint.copy(alpha = 0.08f), refreshNoticeShape)
                                .border(1.dp, ObsidianColors.ElectricMint.copy(alpha = 0.45f), refreshNoticeShape)
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = "UPDATING FAILED DOWNLOAD",
                                style = NeoPopTypography.LabelUppercase.copy(
                                    color = ObsidianColors.ElectricMint,
                                    fontSize = 10.sp
                                )
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Swipe to replace the failed link and resume directly in your existing card.",
                                style = NeoPopTypography.BodyMedium.copy(
                                    color = ObsidianColors.OffWhite,
                                    fontSize = 11.5.sp
                                )
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    NeoPopSwipeToDownload(
                        label = when {
                            isWebPageResponse -> "SWIPE TO DOWNLOAD PAGE"
                            existingAutoRefreshEntity != null -> "SWIPE TO UPDATE & DOWNLOAD"
                            else -> "SWIPE TO DOWNLOAD"
                        },
                        onConfirmed = {
                            scheduleForLater = false
                            submitWithDuplicateCheck(queueOnly = false)
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    duplicatePrompt?.let { prompt ->
        DuplicateFileDialog(
            existingFileName = prompt.existing.fileName,
            existingStatus = prompt.existing.status,
            suggestedRename = prompt.suggestedRename,
            queueOnly = prompt.queueOnly,
            onDismiss = { duplicatePrompt = null },
            onRenameAndDownload = { renamed ->
                duplicatePrompt = null
                val safeRename = sanitizeInterceptorFileName(renamed, "download.bin")
                onStartDownload(
                    resolvedUrl,
                    safeRename,
                    totalBytes,
                    sourceType,
                    socialInfo,
                    selectedFormat,
                    turboMerge,
                    refererInput.trim().takeIf { it.isNotBlank() },
                    maxConnections,
                    selectedSafUri,
                    selectedFileCsv,
                    btSequential,
                    prompt.queueOnly || scheduleForLater,
                    scheduleForLater
                )
            },
            onUpdateExistingLink = {
                duplicatePrompt = null
                onRefreshExisting(
                    prompt.existing,
                    resolvedUrl,
                    totalBytes,
                    sourceType,
                    turboMerge,
                    refererInput.trim().takeIf { it.isNotBlank() },
                    maxConnections,
                    selectedSafUri
                )
            }
        )
    }
}

private fun buildOptionsSummary(
    savePathLabel: String,
    turboMerge: Boolean,
    sourceType: DownloadSourceType,
    isSocial: Boolean,
    maxConnections: Int,
    torrentFiles: List<TorrentFileInfo>,
    selectedTorrentCount: Int,
    isProbingTorrentFiles: Boolean
): String {
    val parts = mutableListOf(savePathLabel)
    parts += if (turboMerge) "Turbo" else "Single"
    if (!isSocial) {
        parts += "$maxConnections conn"
    }
    if (sourceType == DownloadSourceType.TORRENT) {
        when {
            isProbingTorrentFiles -> parts += "Fetching files"
            torrentFiles.isNotEmpty() -> parts += "$selectedTorrentCount/${torrentFiles.size} files"
        }
    }
    return parts.joinToString(" • ")
}

@Composable
private fun DownloadOptionsPanel(
    savePathLabel: String,
    hasCustomSafUri: Boolean,
    onChangeFolder: () -> Unit,
    onResetFolder: () -> Unit,
    turboMerge: Boolean,
    onTurboMergeChange: (Boolean) -> Unit,
    isSocial: Boolean,
    sourceType: DownloadSourceType,
    maxConnections: Int,
    onDecrementConnections: () -> Unit,
    onIncrementConnections: () -> Unit,
    btSequential: Boolean,
    onBtSequentialChange: (Boolean) -> Unit,
    refererInput: String,
    onRefererChange: (String) -> Unit,
    httpStatusCode: Int,
    onReprobe: () -> Unit,
    torrentFiles: List<TorrentFileInfo>,
    selectedTorrentIndices: Set<Int>,
    isProbingTorrentFiles: Boolean,
    onSelectAllTorrentFiles: () -> Unit,
    onSelectNoTorrentFiles: () -> Unit,
    onToggleTorrentFile: (TorrentFileInfo, Boolean) -> Unit,
    onAddToQueue: () -> Unit
) {
    val panelShape = RoundedCornerShape(12.dp)
    val rowShape = RoundedCornerShape(8.dp)
    val stepperShape = RoundedCornerShape(7.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(panelShape)
            .background(ObsidianColors.Background, panelShape)
            .border(1.dp, ObsidianColors.HairlineBorder, panelShape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Compact Save Folder Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(rowShape)
                    .background(ObsidianColors.SubtleSurface, rowShape)
                    .border(1.dp, ObsidianColors.HairlineBorder, rowShape)
                    .clickable(onClick = onChangeFolder)
                    .padding(horizontal = 9.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = "Download Path",
                        tint = ObsidianColors.NeoGold,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = savePathLabel,
                        style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.OffWhite),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "CHANGE",
                    style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.ElectricMint)
                )
            }
            if (hasCustomSafUri) {
                Box(
                    modifier = Modifier
                        .clip(rowShape)
                        .background(ObsidianColors.SubtleSurface, rowShape)
                        .border(1.dp, ObsidianColors.HairlineBorder, rowShape)
                        .clickable(onClick = onResetFolder)
                        .padding(horizontal = 8.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = "DEFAULT",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.NeoGold)
                    )
                }
            }
        }

        // Compact Turbo Merge Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(rowShape)
                .background(ObsidianColors.SubtleSurface, rowShape)
                .border(
                    1.dp,
                    if (turboMerge) ObsidianColors.ElectricMint.copy(alpha = 0.45f) else ObsidianColors.HairlineBorder,
                    rowShape
                )
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Bolt,
                    contentDescription = null,
                    tint = if (turboMerge) ObsidianColors.ElectricMint else ObsidianColors.MutedText,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "TURBO MERGE • Wi-Fi + 5G/LTE",
                    style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite)
                )
            }
            NeoPopSwitch(
                checked = turboMerge,
                onCheckedChange = onTurboMergeChange
            )
        }

        if (!isSocial) {
            // Connections stepper
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "CONNECTIONS",
                    style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.MutedText)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(stepperShape)
                            .background(ObsidianColors.SubtleSurface, stepperShape)
                            .border(1.dp, ObsidianColors.HairlineBorder, stepperShape)
                            .clickable(onClick = onDecrementConnections),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Remove,
                            contentDescription = "Decrease connections",
                            tint = ObsidianColors.OffWhite,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    Text(
                        text = "$maxConnections",
                        style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.ElectricMint)
                    )
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(stepperShape)
                            .background(ObsidianColors.SubtleSurface, stepperShape)
                            .border(1.dp, ObsidianColors.HairlineBorder, stepperShape)
                            .clickable(onClick = onIncrementConnections),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Increase connections",
                            tint = ObsidianColors.OffWhite,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }

            if (sourceType == DownloadSourceType.TORRENT) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "SEQUENTIAL DOWNLOAD",
                            style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.PureWhite)
                        )
                        Text(
                            text = "Prioritize first pieces for early playback",
                            style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.MutedText)
                        )
                    }
                    NeoPopSwitch(
                        checked = btSequential,
                        onCheckedChange = onBtSequentialChange
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(rowShape)
                            .background(ObsidianColors.SubtleSurface, rowShape)
                            .border(
                                1.dp,
                                if (httpStatusCode >= 400) ObsidianColors.CoralRed else ObsidianColors.HairlineBorder,
                                rowShape
                            )
                            .padding(horizontal = 9.dp, vertical = 6.dp)
                    ) {
                        if (refererInput.isEmpty()) {
                            Text(
                                text = "Referer (https://source-site.com/)",
                                style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.SubtleText),
                                maxLines = 1
                            )
                        }
                        BasicTextField(
                            value = refererInput,
                            onValueChange = onRefererChange,
                            singleLine = true,
                            textStyle = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.OffWhite),
                            cursorBrush = SolidColor(ObsidianColors.ElectricMint),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(rowShape)
                            .background(ObsidianColors.SubtleSurface, rowShape)
                            .border(1.dp, ObsidianColors.ElectricMint.copy(alpha = 0.6f), rowShape)
                            .clickable(onClick = onReprobe)
                            .padding(horizontal = 9.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = "RE-PROBE",
                            style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.ElectricMint)
                        )
                    }
                }
            }
        }

        if (sourceType == DownloadSourceType.TORRENT) {
            TorrentFilesSection(
                torrentFiles = torrentFiles,
                selectedTorrentIndices = selectedTorrentIndices,
                isProbingTorrentFiles = isProbingTorrentFiles,
                onSelectAll = onSelectAllTorrentFiles,
                onSelectNone = onSelectNoTorrentFiles,
                onToggleFile = onToggleTorrentFile
            )
        }

        // Add to Queue Action inside Options
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(rowShape)
                .background(ObsidianColors.SubtleSurface, rowShape)
                .border(1.dp, ObsidianColors.ElectricMint.copy(alpha = 0.45f), rowShape)
                .clickable(onClick = onAddToQueue)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                contentDescription = "Add to Queue",
                tint = ObsidianColors.ElectricMint,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "ADD TO QUEUE",
                style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.ElectricMint)
            )
        }
    }
}

@Composable
private fun TorrentFilesSection(
    torrentFiles: List<TorrentFileInfo>,
    selectedTorrentIndices: Set<Int>,
    isProbingTorrentFiles: Boolean,
    onSelectAll: () -> Unit,
    onSelectNone: () -> Unit,
    onToggleFile: (TorrentFileInfo, Boolean) -> Unit
) {
    val boxShape = RoundedCornerShape(8.dp)
    val chipShape = RoundedCornerShape(6.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(boxShape)
            .background(ObsidianColors.SubtleSurface, boxShape)
            .border(1.dp, ObsidianColors.HairlineBorder, boxShape)
            .padding(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = when {
                    isProbingTorrentFiles -> "FETCHING TORRENT FILES..."
                    torrentFiles.isNotEmpty() -> "FILES (${selectedTorrentIndices.size}/${torrentFiles.size})"
                    else -> "FILES (EDITABLE AFTER START)"
                },
                style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.ElectricMint)
            )
            if (torrentFiles.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "ALL",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite),
                        modifier = Modifier
                            .clip(chipShape)
                            .background(ObsidianColors.ElevatedCard, chipShape)
                            .border(1.dp, ObsidianColors.HairlineBorder, chipShape)
                            .clickable(onClick = onSelectAll)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                    Text(
                        text = "NONE",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.MutedText),
                        modifier = Modifier
                            .clip(chipShape)
                            .background(ObsidianColors.ElevatedCard, chipShape)
                            .border(1.dp, ObsidianColors.HairlineBorder, chipShape)
                            .clickable(onClick = onSelectNone)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }
        if (isProbingTorrentFiles) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Resolving metadata via DHT/trackers — or swipe now for all.",
                style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.MutedText)
            )
        } else if (torrentFiles.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (torrentFiles.size > 3) 128.dp else (torrentFiles.size * 38).dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(torrentFiles, key = { it.index }) { tf ->
                    val checked = tf.index in selectedTorrentIndices
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(chipShape)
                            .background(ObsidianColors.ElevatedCard, chipShape)
                            .clickable { onToggleFile(tf, !checked) }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { isChecked -> onToggleFile(tf, isChecked) },
                            colors = CheckboxDefaults.colors(
                                checkedColor = ObsidianColors.ElectricMint,
                                checkmarkColor = ObsidianColors.Background,
                                uncheckedColor = ObsidianColors.MutedText
                            ),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = tf.path.substringAfterLast("/"),
                            style = NeoPopTypography.MetricSmall.copy(
                                color = if (checked) ObsidianColors.PureWhite else ObsidianColors.MutedText
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = Formatters.formatBytes(tf.length),
                            style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.MutedText)
                        )
                    }
                }
            }
        }
    }
}

internal fun resolveFinalFileName(
    baseName: String,
    socialInfo: SocialMediaInfo?,
    selectedFormat: MediaFormatOption?
): String {
    if (socialInfo == null || selectedFormat == null) return baseName
    val ext = when (selectedFormat.id) {
        "mp3" -> ".mp3"
        "m4a" -> ".m4a"
        else -> ".mp4"
    }
    return if (baseName.endsWith(ext, ignoreCase = true)) baseName else "$baseName$ext"
}

internal fun suggestRenamedFileName(name: String): String {
    val dotIndex = name.lastIndexOf('.')
    val stem = if (dotIndex > 0) name.substring(0, dotIndex) else name
    val ext = if (dotIndex > 0) name.substring(dotIndex) else ""
    val numbered = Regex("""^(.*)\s\((\d+)\)$""").matchEntire(stem)
    return if (numbered != null) {
        val base = numbered.groupValues[1]
        val next = (numbered.groupValues[2].toIntOrNull() ?: 1) + 1
        "$base ($next)$ext"
    } else {
        "$stem (1)$ext"
    }
}

internal fun sanitizeInterceptorFileName(raw: String, fallback: String): String {
    val noControl = raw.replace(Regex("[\\u0000-\\u001F\\u007F]"), "").trim()
    val leaf = noControl.substringAfterLast('/').substringAfterLast('\\')
    val cleaned = leaf.replace(Regex("""[\\/:*?"<>|]"""), "_").trim()
    return if (cleaned.isEmpty() || cleaned == "." || cleaned == ".." || cleaned.all { it == '.' }) {
        fallback
    } else {
        cleaned
    }
}

internal fun resolveIntentUrl(
    action: String?,
    extraUrl: String?,
    extraText: String?,
    clipText: String?,
    dataString: String?,
    processText: String? = null
): String? {
    val candidate = when {
        !extraUrl.isNullOrBlank() -> extraUrl
        action == Intent.ACTION_PROCESS_TEXT -> {
            extractUrlFromSharedText(processText)
                ?: extractUrlFromSharedText(extraText)
                ?: extractUrlFromSharedText(clipText)
        }
        action == Intent.ACTION_SEND -> {
            extractUrlFromSharedText(extraText)
                ?: extractUrlFromSharedText(clipText)
                ?: dataString
        }
        action == Intent.ACTION_VIEW -> dataString
        else -> null
    }
    return normalizeSupportedUrl(candidate)
}

internal fun extractUrlFromSharedText(sharedText: String?): String? {
    if (sharedText.isNullOrBlank()) return null
    val regex = Regex("https?://\\S+|magnet:\\?[^\\s\"'<>]+", RegexOption.IGNORE_CASE)
    val raw = regex.find(sharedText)?.value ?: return null
    return trimTrailingUrlPunctuation(raw)
}

private fun trimTrailingUrlPunctuation(url: String): String {
    var result = url.trim()
    val simpleTrailing = setOf('.', ',', ';', ':', '!', '?', '"', '\'', '>', ']')
    while (result.isNotEmpty()) {
        val last = result.last()
        if (last in simpleTrailing) {
            result = result.dropLast(1)
        } else if (last == ')') {
            val openCount = result.count { it == '(' }
            val closeCount = result.count { it == ')' }
            if (closeCount > openCount) {
                result = result.dropLast(1)
            } else {
                break
            }
        } else {
            break
        }
    }
    return result
}

internal fun normalizeSupportedUrl(candidate: String?): String? {
    val trimmed = candidate?.trim() ?: return null
    val isSupported = trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("magnet:", ignoreCase = true)
    return trimmed.takeIf { isSupported }
}

internal fun shouldAutoUpdateExistingDownload(
    existing: DownloadEntity,
    isWebPageResponse: Boolean
): Boolean {
    if (isWebPageResponse) return false
    return existing.status == DownloadStatus.ERROR
}

@Composable
private fun DuplicateFileDialog(
    existingFileName: String,
    existingStatus: DownloadStatus,
    suggestedRename: String,
    queueOnly: Boolean,
    onDismiss: () -> Unit,
    onRenameAndDownload: (String) -> Unit,
    onUpdateExistingLink: () -> Unit
) {
    var renamedInput by remember(suggestedRename) { mutableStateOf(suggestedRename) }
    val dialogShape = RoundedCornerShape(12.dp)
    val inputShape = RoundedCornerShape(10.dp)
    val isCompletedExisting = existingStatus == DownloadStatus.COMPLETED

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
                text = "DUPLICATE FILE",
                style = NeoPopTypography.HeadlineMedium
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (isCompletedExisting) {
                    "\"$existingFileName\" already exists. Rename or replace & re-download it."
                } else {
                    "\"$existingFileName\" already exists. Rename or update the existing link."
                },
                style = NeoPopTypography.BodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(text = "NEW FILE NAME", style = NeoPopTypography.LabelUppercase)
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
                    value = renamedInput,
                    onValueChange = { renamedInput = it },
                    textStyle = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.PureWhite),
                    cursorBrush = SolidColor(ObsidianColors.ElectricMint),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            NeoPopButton(
                onClick = {
                    if (renamedInput.isNotBlank()) onRenameAndDownload(renamedInput.trim())
                },
                enabled = renamedInput.isNotBlank(),
                faceColor = ObsidianColors.ElectricMint,
                edgeColor = ObsidianColors.ElectricMintDim,
                bottomEdgeColor = ObsidianColors.ElectricMintDim,
                height = 44.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (queueOnly) "RENAME & QUEUE" else "RENAME & DOWNLOAD",
                    style = NeoPopTypography.LabelUppercase.copy(
                        color = if (renamedInput.isNotBlank()) ObsidianColors.Background else ObsidianColors.MutedText
                    )
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            NeoPopButton(
                onClick = onUpdateExistingLink,
                faceColor = ObsidianColors.SubtleSurface,
                edgeColor = ObsidianColors.HairlineBorder,
                bottomEdgeColor = ObsidianColors.Background,
                height = 44.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (isCompletedExisting) "REPLACE & RE-DOWNLOAD" else "UPDATE EXISTING LINK",
                    style = NeoPopTypography.LabelUppercase.copy(
                        color = if (isCompletedExisting) ObsidianColors.CoralRed else ObsidianColors.CellularCyan
                    )
                )
            }
        }
    }
}

internal fun looksLikeDirectBinaryUrl(url: String): Boolean {
    val clean = url.substringBefore('#').substringBefore('?').lowercase()
    return listOf(
        ".zip", ".rar", ".7z", ".tar", ".gz", ".bz2", ".xz", ".apk", ".exe",
        ".msi", ".iso", ".dmg", ".pdf", ".mp4", ".mkv", ".webm", ".avi", ".mov",
        ".mp3", ".m4a", ".flac", ".wav", ".bin", ".torrent"
    ).any { clean.endsWith(it) }
}

internal fun detectStreamableViewerType(
    url: String,
    fileName: String,
    mimeType: String?
): ViewerType? {
    if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
        return null
    }
    val mime = mimeType?.lowercase().orEmpty()
    if (mime.startsWith("audio/")) return ViewerType.AUDIO
    if (mime.startsWith("video/") ||
        mime == "application/vnd.apple.mpegurl" ||
        mime == "application/x-mpegurl"
    ) {
        return ViewerType.VIDEO
    }
    val category = FileTypeClassifier.classify(fileName, isDirectory = false)
    if (category == FileCategory.AUDIO) return ViewerType.AUDIO
    if (category == FileCategory.VIDEO) return ViewerType.VIDEO

    val cleanUrl = url.substringBefore('?').substringBefore('#').lowercase()
    return when {
        cleanUrl.endsWith(".mp3") || cleanUrl.endsWith(".m4a") || cleanUrl.endsWith(".aac") ||
            cleanUrl.endsWith(".flac") || cleanUrl.endsWith(".ogg") || cleanUrl.endsWith(".opus") ||
            cleanUrl.endsWith(".wav") -> ViewerType.AUDIO
        cleanUrl.endsWith(".mp4") || cleanUrl.endsWith(".m4v") || cleanUrl.endsWith(".mkv") ||
            cleanUrl.endsWith(".webm") || cleanUrl.endsWith(".mov") || cleanUrl.endsWith(".avi") ||
            cleanUrl.endsWith(".3gp") || cleanUrl.endsWith(".m3u8") || cleanUrl.endsWith(".ts") -> ViewerType.VIDEO
        else -> null
    }
}

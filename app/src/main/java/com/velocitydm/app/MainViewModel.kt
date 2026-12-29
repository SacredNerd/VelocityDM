package com.velocitydm.app

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.velocitydm.core.storage.db.DownloadDao
import com.velocitydm.core.storage.db.DownloadEntity
import com.velocitydm.core.storage.export.StorageExporter
import com.velocitydm.core.storage.export.TrashEntry
import com.velocitydm.core.storage.export.TrashRepository
import com.velocitydm.core.storage.export.ZipExtractResult
import com.velocitydm.core.storage.export.ZipExtractor
import com.velocitydm.core.storage.model.DownloadScheduleHelper
import com.velocitydm.core.storage.model.DownloadSourceType
import com.velocitydm.core.storage.model.DownloadStatus
import com.velocitydm.core.storage.prefs.BrowserSearchEngine
import com.velocitydm.core.storage.prefs.DownloadsViewMode
import com.velocitydm.core.storage.prefs.SettingsRepository
import com.velocitydm.core.storage.prefs.VelocitySettings
import com.velocitydm.engine.aria2.BatchDownloadRequest
import com.velocitydm.engine.aria2.DownloadCoordinator
import com.velocitydm.engine.aria2.DownloadScheduleManager
import com.velocitydm.engine.aria2.HlsStreamDownloader
import com.velocitydm.engine.aria2.TorrentFileInfo
import com.velocitydm.engine.netmerge.NetMergeSnapshot
import com.velocitydm.engine.netmerge.NetworkMonitor
import com.velocitydm.engine.ytdlp.YtDlpExtractor
import com.velocitydm.feature.browser.BrowserClearDataHelper
import com.velocitydm.feature.browser.BrowserDownloadCapture
import com.velocitydm.feature.browser.BrowserResolvedMediaFormat
import com.velocitydm.feature.browser.UBlockFilterRepository
import com.velocitydm.feature.filemanager.data.FileTypeClassifier
import com.velocitydm.feature.filemanager.model.FileCategory
import com.velocitydm.feature.filemanager.model.ViewerType
import com.velocitydm.feature.filemanager.viewer.ApkSplitInstaller
import com.velocitydm.feature.filemanager.viewer.FileViewerActivity
import com.velocitydm.feature.filemanager.viewer.ViewerPayloadItem
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import javax.inject.Inject

data class ZipPromptState(
    val entity: DownloadEntity,
    val wrongPassword: Boolean = false
)

internal data class BatchCapturePlan(
    val streamCaptures: List<BrowserDownloadCapture>,
    val normalRequests: List<BatchDownloadRequest>
)

/**
 * Deduplicates foreground clipboard checks by clip timestamp and resolved URL
 * so Android 12+ paste indicators and UI prompts fire only for unseen copied links.
 */
internal class ClipboardPromptTracker {
    private var lastCheckedTimestamp: Long = -1L
    private var lastHandledUrl: String? = null

    fun evaluate(timestamp: Long, readClipText: () -> String?): String? {
        if (timestamp > 0L && timestamp == lastCheckedTimestamp) {
            return null
        }
        lastCheckedTimestamp = timestamp
        val extracted = extractUrlFromSharedText(readClipText()) ?: return null
        if (extracted == lastHandledUrl) {
            return null
        }
        lastHandledUrl = extracted
        return extracted
    }
}

@HiltViewModel
class MainViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val downloadDao: DownloadDao,
    private val downloadCoordinator: DownloadCoordinator,
    private val settingsRepository: SettingsRepository,
    private val networkMonitor: NetworkMonitor,
    private val ytDlpExtractor: YtDlpExtractor,
    private val hlsStreamDownloader: HlsStreamDownloader,
    private val storageExporter: StorageExporter,
    private val trashRepository: TrashRepository,
    private val zipExtractor: ZipExtractor,
    private val uBlockFilterRepository: UBlockFilterRepository
) : ViewModel() {

    val downloads: StateFlow<List<DownloadEntity>> = downloadDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<VelocitySettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VelocitySettings())

    val netMergeSnapshot: StateFlow<NetMergeSnapshot> = networkMonitor.snapshot

    private val _ytDlpStatus = MutableStateFlow<String?>(null)
    val ytDlpStatus: StateFlow<String?> = _ytDlpStatus.asStateFlow()

    val isFilterUpdating: StateFlow<Boolean> = uBlockFilterRepository.isUpdating
    val filterStatusText: StateFlow<String?> = uBlockFilterRepository.statusText

    private val _zipPasswordPrompt = MutableStateFlow<ZipPromptState?>(null)
    val zipPasswordPrompt: StateFlow<ZipPromptState?> = _zipPasswordPrompt.asStateFlow()

    private val _extractingIds = MutableStateFlow<Set<String>>(emptySet())
    val extractingIds: StateFlow<Set<String>> = _extractingIds.asStateFlow()

    private val _deletedDownloadIds = MutableStateFlow<Set<String>>(emptySet())
    val deletedDownloadIds: StateFlow<Set<String>> = _deletedDownloadIds.asStateFlow()

    private val _trashEntries = MutableStateFlow<List<TrashEntry>>(emptyList())
    val trashEntries: StateFlow<List<TrashEntry>> = _trashEntries.asStateFlow()

    private val storageSyncTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 2)

    private val _uiMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val uiMessages: SharedFlow<String> = _uiMessages.asSharedFlow()

    private val clipboardTracker = ClipboardPromptTracker()
    private val _clipboardPromptUrl = MutableStateFlow<String?>(null)
    val clipboardPromptUrl: StateFlow<String?> = _clipboardPromptUrl.asStateFlow()

    init {
        networkMonitor.startMonitoring()
        viewModelScope.launch {
            merge(
                downloadDao.observeAll().map { Unit },
                storageExporter.storageChanges.map { Unit },
                storageSyncTrigger
            ).collectLatest {
                val snapshot = downloads.value
                val missing = withContext(Dispatchers.IO) {
                    snapshot.asSequence()
                        .filter { it.status == DownloadStatus.COMPLETED }
                        .filter { !storageExporter.isUriPresentOnDisk(it.finalUri) }
                        .map { it.id }
                        .toSet()
                }
                _deletedDownloadIds.value = missing
            }
        }
        viewModelScope.launch {
            var initialized = false
            val previousStatuses = mutableMapOf<String, DownloadStatus>()
            downloadDao.observeAll().collect { list ->
                if (!initialized) {
                    list.forEach { previousStatuses[it.id] = it.status }
                    initialized = true
                    return@collect
                }
                val activeIds = list.mapTo(HashSet(list.size)) { it.id }
                previousStatuses.keys.retainAll(activeIds)
                val autoExtract = settingsRepository.settings.first().autoExtractZip
                list.forEach { item ->
                    val prev = previousStatuses[item.id]
                    if (autoExtract &&
                        item.status == DownloadStatus.COMPLETED &&
                        prev != DownloadStatus.COMPLETED &&
                        item.fileName.endsWith(".zip", ignoreCase = true) &&
                        !item.finalUri.isNullOrBlank()
                    ) {
                        extractZip(item)
                    }
                    previousStatuses[item.id] = item.status
                }
            }
        }
    }

    fun pause(entity: DownloadEntity) {
        viewModelScope.launch { downloadCoordinator.pause(entity) }
    }

    fun pauseAll() {
        viewModelScope.launch {
            val paused = downloadCoordinator.pauseAll()
            if (paused > 0) {
                _uiMessages.tryEmit("Paused $paused download${if (paused == 1) "" else "s"}")
            }
        }
    }

    fun resumeAll() {
        viewModelScope.launch {
            val targets = downloadDao.observeAll().first().filter {
                it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.ERROR
            }
            if (targets.isEmpty()) return@launch
            targets.forEach { item ->
                val cleanPath = item.url.substringBefore('#').substringBefore('?').lowercase()
                when {
                    cleanPath.endsWith(".m3u8") -> hlsStreamDownloader.resumeEntity(item)
                    item.sourceType == DownloadSourceType.SOCIAL_MEDIA || cleanPath.endsWith(".mpd") ->
                        ytDlpExtractor.retryEntity(item)
                    else -> downloadCoordinator.resume(item)
                }
            }
            _uiMessages.tryEmit("Resumed ${targets.size} download${if (targets.size == 1) "" else "s"}")
        }
    }

    fun resume(entity: DownloadEntity) {
        viewModelScope.launch {
            val cleanPath = entity.url.substringBefore('#').substringBefore('?').lowercase()
            when {
                cleanPath.endsWith(".m3u8") -> hlsStreamDownloader.resumeEntity(entity)
                entity.sourceType == DownloadSourceType.SOCIAL_MEDIA || cleanPath.endsWith(".mpd") ->
                    ytDlpExtractor.retryEntity(entity)
                else -> downloadCoordinator.resume(entity)
            }
        }
    }

    fun refreshDownloadLink(entity: DownloadEntity, newUrl: String, newReferer: String?) {
        val trimmedUrl = newUrl.trim()
        if (trimmedUrl.isEmpty()) return
        viewModelScope.launch {
            downloadCoordinator.refreshDownloadLink(
                entity = entity,
                newUrl = trimmedUrl,
                newReferer = newReferer?.trim()?.takeIf { it.isNotBlank() }
            )
            _uiMessages.tryEmit("Link refreshed, resuming ${entity.fileName}")
        }
    }

    fun delete(
        entity: DownloadEntity,
        deleteFromStorage: Boolean = settings.value.deleteFileFromStorageOnRemove,
        permanent: Boolean = false
    ) {
        viewModelScope.launch {
            val isHls = entity.url.substringBefore('#').substringBefore('?').lowercase().endsWith(".m3u8")
            if ((hlsStreamDownloader.isSessionActive(entity.id) || isHls) &&
                entity.status != DownloadStatus.COMPLETED
            ) {
                hlsStreamDownloader.cancel(entity.id)
            } else if (entity.sourceType == DownloadSourceType.SOCIAL_MEDIA &&
                entity.status != DownloadStatus.COMPLETED
            ) {
                ytDlpExtractor.cancel(entity.id)
            } else if (deleteFromStorage && entity.status == DownloadStatus.COMPLETED) {
                downloadCoordinator.deleteWithFile(entity, permanent = permanent)
                refreshTrashEntries()
            } else {
                downloadCoordinator.delete(entity)
            }
        }
    }

    fun refreshTrashEntries() {
        viewModelScope.launch {
            _trashEntries.value = trashRepository.listEntries()
        }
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
                                Uri.fromFile(java.io.File(restoredTarget)).toString()
                            )
                        }
                    }
                    refreshTrashEntries()
                    syncDeletedDownloads()
                    _uiMessages.tryEmit("Restored item from Trash")
                }
                .onFailure { err ->
                    _uiMessages.tryEmit("Restore failed: ${err.message}")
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
            _uiMessages.tryEmit("Emptied $cleared item(s) from Trash")
        }
    }

    fun enqueueFromStorage(uri: Uri) {
        viewModelScope.launch {
            downloadCoordinator.enqueueFromStorageFile(uri).onSuccess { msg ->
                _uiMessages.tryEmit(msg)
            }.onFailure { err ->
                _uiMessages.tryEmit("Import failed: ${err.message ?: err::class.simpleName}")
            }
        }
    }

    fun setTurboMerge(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setTurboMergeEnabled(enabled) }
    }

    fun setMaxConnections(connections: Int) {
        viewModelScope.launch { settingsRepository.setMaxConnections(connections) }
    }

    fun setMaxConcurrentDownloads(count: Int) {
        viewModelScope.launch {
            settingsRepository.setMaxConcurrentDownloads(count)
            downloadCoordinator.refreshNormalQueueDispatch()
        }
    }

    fun setTorrentSequentialDownload(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setTorrentSequentialDownload(enabled) }
    }

    fun setGlobalSpeedLimitKbps(kbps: Int) {
        viewModelScope.launch {
            val safe = kbps.coerceAtLeast(0)
            settingsRepository.setGlobalSpeedLimitKbps(safe)
            downloadCoordinator.applyGlobalSpeedLimit(safe)
        }
    }

    fun setScheduleEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setScheduleEnabled(enabled)
            val updated = settingsRepository.settings.first()
            DownloadScheduleManager.syncAlarm(appContext, updated)
            if (enabled) {
                val window = "${DownloadScheduleHelper.formatMinuteOfDay(updated.scheduleStartMinuteOfDay)}–${DownloadScheduleHelper.formatMinuteOfDay(updated.scheduleEndMinuteOfDay)}"
                _uiMessages.tryEmit("Download schedule active ($window)")
            }
        }
    }

    fun setScheduleWindow(startMinute: Int, endMinute: Int) {
        viewModelScope.launch {
            settingsRepository.setScheduleWindow(startMinute, endMinute)
            val updated = settingsRepository.settings.first()
            DownloadScheduleManager.syncAlarm(appContext, updated)
        }
    }

    fun setAutoRetryEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoRetryEnabled(enabled) }
    }

    fun toggleTorrentSequential(entity: DownloadEntity, sequential: Boolean) {
        viewModelScope.launch {
            downloadCoordinator.setTorrentSequential(entity, sequential)
                .onSuccess {
                    _uiMessages.tryEmit(
                        if (sequential) "Sequential mode ON" else "Sequential mode OFF"
                    )
                }
                .onFailure { err ->
                    _uiMessages.tryEmit(err.message ?: "Failed to update sequential mode")
                }
        }
    }

    fun enqueueBatchFromBrowser(captures: List<BrowserDownloadCapture>) {
        if (captures.isEmpty()) return
        val plan = buildBatchCapturePlan(captures)
        if (plan.streamCaptures.isEmpty() && plan.normalRequests.isEmpty()) return

        viewModelScope.launch {
            val currentSettings = settingsRepository.settings.first()
            var started = 0
            plan.streamCaptures.forEach { cap ->
                val name = resolveBatchFileName(cap.fileName, cap.url, "stream.mp4")
                val headers = buildMap {
                    if (!cap.cookies.isNullOrBlank()) put("Cookie", cap.cookies!!)
                    if (!cap.userAgent.isNullOrBlank()) put("User-Agent", cap.userAgent!!)
                    if (!cap.referer.isNullOrBlank()) put("Referer", cap.referer!!)
                }
                val cleanStreamUrl = cap.url.trim()
                val isHls = cleanStreamUrl.substringBefore('#').substringBefore('?').lowercase().endsWith(".m3u8")
                if (isHls) {
                    hlsStreamDownloader.enqueueStreamDownload(
                        streamUrl = cleanStreamUrl,
                        customFileName = name,
                        headers = headers,
                        turboMerge = currentSettings.turboMergeEnabled,
                        customSafTreeUri = currentSettings.safTreeUri
                    )
                } else {
                    ytDlpExtractor.enqueueStreamUrlDownload(
                        streamUrl = cleanStreamUrl,
                        customFileName = name,
                        headers = headers,
                        turboMerge = currentSettings.turboMergeEnabled,
                        customSafTreeUri = currentSettings.safTreeUri,
                        relativeSubdir = cap.relativeDir
                    )
                }
                started++
            }
            if (plan.normalRequests.isNotEmpty()) {
                started += downloadCoordinator.enqueueBatch(plan.normalRequests)
            }
            _uiMessages.tryEmit("Batch queued $started file(s)")
        }
    }

    suspend fun resolveSocialMediaFormats(
        url: String,
        cookies: String?
    ): List<BrowserResolvedMediaFormat> {
        val targetUrl = canonicalizeSocialProbeUrl(url)
        val info = ytDlpExtractor.probeUrl(targetUrl, cookies).getOrNull()
            ?: ytDlpExtractor.fastOEmbedProbe(targetUrl)
            ?: ytDlpExtractor.fallbackSocialInfo(targetUrl, null)
        return info.formats.map { fmt ->
            val ext = when (fmt.id) {
                "mp3" -> "mp3"
                "m4a" -> "m4a"
                else -> "mp4"
            }
            BrowserResolvedMediaFormat(
                id = fmt.id,
                label = fmt.label,
                title = info.title,
                ext = ext,
                isAudioOnly = fmt.isAudioOnly,
                estimatedBytes = fmt.estimatedBytes,
                pageUrl = targetUrl
            )
        }
    }

    private fun canonicalizeSocialProbeUrl(rawUrl: String): String {
        val parsed = runCatching { android.net.Uri.parse(rawUrl.trim()) }.getOrNull() ?: return rawUrl
        val host = parsed.host?.lowercase().orEmpty()
        if (host == "music.youtube.com" || host.endsWith(".youtube.com") || host == "youtube.com") {
            val videoId = parsed.getQueryParameter("v")?.takeIf { it.isNotBlank() }
            if (videoId != null) {
                return "https://www.youtube.com/watch?v=$videoId"
            }
        }
        return rawUrl
    }

    fun setCellularCapMb(capMb: Long) {
        viewModelScope.launch { settingsRepository.setCellularCapMb(capMb) }
    }

    fun setSafTreeUri(uri: String?) {
        viewModelScope.launch { settingsRepository.setSafTreeUri(uri) }
    }

    fun resetCellularUsage() {
        viewModelScope.launch { settingsRepository.resetCellularBytesUsed() }
    }

    fun setMediaSnifferEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setMediaSnifferEnabled(enabled) }
    }

    fun setAdBlockEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAdBlockEnabled(enabled) }
    }

    /** Checks primary clipboard text once per clip timestamp when window gains focus. */
    fun checkClipboardOnFocus(clipboardManager: ClipboardManager?) {
        if (clipboardManager == null || !clipboardManager.hasPrimaryClip()) return
        val desc = clipboardManager.primaryClipDescription ?: return
        val isText = desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
            desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
        if (!isText) return
        val detected = clipboardTracker.evaluate(desc.timestamp) {
            clipboardManager.primaryClip
                ?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)
                ?.coerceToText(appContext)
                ?.toString()
        }
        if (detected != null) {
            _clipboardPromptUrl.value = detected
        }
    }

    fun dismissClipboardPrompt() {
        _clipboardPromptUrl.value = null
    }

    fun consumeClipboardPrompt(): String? {
        val url = _clipboardPromptUrl.value
        _clipboardPromptUrl.value = null
        return url
    }

    fun setBlockAdultContent(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setBlockAdultContent(enabled)
            _uiMessages.tryEmit(
                if (enabled) "Adult content blocker enabled" else "Adult content blocker disabled"
            )
        }
    }

    fun updateFilterLists() {
        viewModelScope.launch {
            uBlockFilterRepository.updateAllFilterLists().onSuccess { res ->
                val warn = if (res.failedNames.isNotEmpty()) {
                    " (${res.failedNames.size} skipped)"
                } else {
                    ""
                }
                _uiMessages.tryEmit(
                    "Updated ${res.updatedCount} lists (${res.totalRules} uBlock rules)$warn"
                )
            }.onFailure { err ->
                _uiMessages.tryEmit("Filter update failed: ${err.message ?: "network error"}")
            }
        }
    }

    fun setAutoExtractZip(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoExtractZip(enabled) }
    }

    fun setDeleteZipAfterExtract(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setDeleteZipAfterExtract(enabled) }
    }

    fun setAutoSortByCategory(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAutoSortByCategory(enabled)
            if (enabled) {
                val movedCount = runCatching {
                    storageExporter.sortExistingRootDownloads(downloadDao)
                }.getOrDefault(0)
                val msg = if (movedCount > 0) {
                    "Auto-sort enabled — moved $movedCount file${if (movedCount == 1) "" else "s"}"
                } else {
                    "Auto-sort enabled for new downloads"
                }
                _uiMessages.tryEmit(msg)
            }
        }
    }

    fun setDeleteFileFromStorageOnRemove(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setDeleteFileFromStorageOnRemove(enabled) }
    }

    fun setBrowserBottomAddressBar(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setBrowserBottomAddressBar(enabled) }
    }

    fun setSearchEngine(engine: BrowserSearchEngine) {
        viewModelScope.launch { settingsRepository.setSearchEngine(engine) }
    }

    fun setForceDarkWeb(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setForceDarkWeb(enabled) }
    }

    suspend fun shouldPromptBatteryOptimization(): Boolean {
        return !settingsRepository.settings.first().batteryOptimizationPrompted
    }

    fun markBatteryOptimizationPrompted() {
        viewModelScope.launch { settingsRepository.setBatteryOptimizationPrompted(true) }
    }

    fun clearBrowsingData(clearHistory: Boolean, clearCookies: Boolean, clearCache: Boolean) {
        BrowserClearDataHelper.clear(
            context = appContext,
            clearHistory = clearHistory,
            clearCookiesAndSiteData = clearCookies,
            clearCache = clearCache
        )
        _uiMessages.tryEmit("Browsing data cleared")
    }

    fun setDownloadsViewMode(mode: DownloadsViewMode) {
        viewModelScope.launch { settingsRepository.setDownloadsViewMode(mode) }
    }

    fun setShowHiddenFiles(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setShowHiddenFiles(enabled) }
    }

    fun setDualPaneEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setDualPaneEnabled(enabled) }
    }

    suspend fun getTorrentFiles(gid: String): List<TorrentFileInfo> {
        return downloadCoordinator.getTorrentFiles(gid)
    }

    fun updateTorrentSelectedFiles(entity: DownloadEntity, selectedIndices: List<Int>) {
        viewModelScope.launch {
            downloadCoordinator.updateTorrentSelectedFiles(entity, selectedIndices)
                .onSuccess {
                    _uiMessages.tryEmit("Updated selected torrent files")
                }
                .onFailure { err ->
                    _uiMessages.tryEmit(err.message ?: "Failed to update torrent files")
                }
        }
    }

    fun syncDeletedDownloads() {
        storageSyncTrigger.tryEmit(Unit)
    }

    fun redownloadDeletedFile(entity: DownloadEntity) {
        val trimmedUrl = entity.url.trim()
        if (trimmedUrl.isEmpty()) {
            _uiMessages.tryEmit("Download link unavailable for ${entity.fileName}")
            return
        }
        viewModelScope.launch {
            _deletedDownloadIds.update { it - entity.id }
            val headers = parseStoredHeadersJson(entity.headersJson)
            val cleanPath = trimmedUrl.substringBefore('#').substringBefore('?').lowercase()
            if (cleanPath.endsWith(".m3u8")) {
                hlsStreamDownloader.resumeEntity(entity)
                _uiMessages.tryEmit("Re-downloading ${entity.fileName}")
                return@launch
            }
            if (entity.sourceType == DownloadSourceType.SOCIAL_MEDIA || cleanPath.endsWith(".mpd")) {
                ytDlpExtractor.retryEntity(entity)
                _uiMessages.tryEmit("Re-downloading ${entity.fileName}")
                return@launch
            }
            downloadDao.deleteById(entity.id)
            downloadCoordinator.enqueueDirectDownload(
                url = trimmedUrl,
                fileName = entity.fileName,
                totalBytes = entity.totalBytes,
                sourceType = entity.sourceType,
                headers = headers,
                turboMerge = entity.turboMerge,
                thumbnailUrl = entity.thumbnailUrl,
                maxConnections = entity.connections,
                customSafTreeUri = entity.customSafTreeUri
            ).onSuccess {
                _uiMessages.tryEmit("Re-downloading ${entity.fileName}")
            }.onFailure { err ->
                _uiMessages.tryEmit("Re-download failed: ${err.message ?: "Unable to start"}")
            }
        }
    }

    fun openDownloadedFile(context: Context, entity: DownloadEntity) {
        val uri = entity.finalUri
        if (uri.isNullOrBlank()) {
            _deletedDownloadIds.update { it + entity.id }
            _uiMessages.tryEmit("File was deleted from storage")
            return
        }
        viewModelScope.launch {
            val (exists, looksLikeDir, safTreeUri) = withContext(Dispatchers.IO) {
                val present = storageExporter.isUriPresentOnDisk(uri)
                val isDir = if (present) isDirectoryUriWithContext(context, uri, entity.fileName) else false
                val tree = entity.customSafTreeUri ?: settingsRepository.settings.first().safTreeUri
                Triple(present, isDir, tree)
            }
            if (!exists) {
                _deletedDownloadIds.update { it + entity.id }
                _uiMessages.tryEmit("${entity.fileName} was deleted from storage")
                return@launch
            }
            val completedSiblings = downloads.value.filter {
                it.status == DownloadStatus.COMPLETED &&
                    !it.finalUri.isNullOrBlank() &&
                    !_deletedDownloadIds.value.contains(it.id)
            }
            openPresentDownloadLikeFileManager(
                context = context,
                entity = entity,
                uri = uri,
                looksLikeDir = looksLikeDir,
                safTreeUri = safTreeUri,
                storageExporter = storageExporter,
                siblingEntities = completedSiblings,
                onError = { msg -> _uiMessages.tryEmit(msg) }
            )
        }
    }

    fun openDownloadedFileWithExternal(context: Context, entity: DownloadEntity) {
        val uri = entity.finalUri
        if (uri.isNullOrBlank()) {
            _deletedDownloadIds.update { it + entity.id }
            _uiMessages.tryEmit("File was deleted from storage")
            return
        }
        viewModelScope.launch {
            if (!storageExporter.doesUriExist(uri)) {
                _deletedDownloadIds.update { it + entity.id }
                _uiMessages.tryEmit("${entity.fileName} was deleted from storage")
                return@launch
            }
            storageExporter.openWithExternalChooser(context, uri, entity.fileName).onFailure {
                _uiMessages.tryEmit("No app installed to open ${entity.fileName}")
            }
        }
    }

    fun extractZip(entity: DownloadEntity, password: String? = null) {
        val uri = entity.finalUri
        if (uri.isNullOrBlank()) {
            _deletedDownloadIds.update { it + entity.id }
            _uiMessages.tryEmit("ZIP file was deleted from storage")
            return
        }
        var acquired = false
        _extractingIds.update { current ->
            if (entity.id in current) current
            else {
                acquired = true
                current + entity.id
            }
        }
        if (!acquired) return

        viewModelScope.launch {
            try {
                if (!storageExporter.doesUriExist(uri)) {
                    _deletedDownloadIds.update { it + entity.id }
                    _uiMessages.tryEmit("${entity.fileName} was deleted from storage")
                    return@launch
                }
                val currentSettings = settingsRepository.settings.first()
                val deleteOriginal = currentSettings.deleteZipAfterExtract
                val effectiveSafTreeUri = entity.customSafTreeUri ?: currentSettings.safTreeUri
                when (val result = zipExtractor.extractZip(
                    uriString = uri,
                    displayName = entity.fileName,
                    safTreeUri = effectiveSafTreeUri,
                    password = password,
                    deleteOriginal = deleteOriginal
                )) {
                    is ZipExtractResult.Success -> {
                        if (_zipPasswordPrompt.value?.entity?.id == entity.id) {
                            _zipPasswordPrompt.value = null
                        }
                        if (deleteOriginal) {
                            val extractedBytes = result.extractedTotalBytes.coerceAtLeast(1L)
                            val latest = downloadDao.getById(entity.id) ?: entity
                            downloadDao.upsert(
                                latest.copy(
                                    fileName = result.primaryFileName,
                                    finalUri = result.primaryUri ?: latest.finalUri,
                                    totalBytes = extractedBytes,
                                    downloadedBytes = extractedBytes
                                )
                            )
                        }
                        val label = if (result.fileCount == 1) "file" else "files"
                        _uiMessages.tryEmit("Extracted ${result.fileCount} $label to ${result.outputPath}")
                    }
                    is ZipExtractResult.NeedsPassword -> {
                        _zipPasswordPrompt.value = ZipPromptState(
                            entity = entity,
                            wrongPassword = password != null
                        )
                    }
                    is ZipExtractResult.Error -> {
                        if (_zipPasswordPrompt.value?.entity?.id == entity.id) {
                            _zipPasswordPrompt.value = null
                        }
                        _uiMessages.tryEmit("Extract failed: ${result.message}")
                    }
                }
            } finally {
                _extractingIds.update { it - entity.id }
            }
        }
    }

    fun dismissZipPrompt() {
        _zipPasswordPrompt.value = null
    }

    fun updateYtDlp() {
        viewModelScope.launch {
            _ytDlpStatus.value = "Updating yt-dlp..."
            val res = ytDlpExtractor.updateYtDlp()
            _ytDlpStatus.value = res.fold(
                onSuccess = { "yt-dlp: $it" },
                onFailure = { "Update failed: ${it.message}" }
            )
        }
    }
}

internal fun buildBatchCapturePlan(captures: List<BrowserDownloadCapture>): BatchCapturePlan {
    val valid = captures.filter { cap ->
        val trimmed = cap.url.trim()
        trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("magnet:", ignoreCase = true)
    }
    val (rawStreams, rawNormal) = valid.partition { cap ->
        val clean = cap.url.trim().substringBefore('#').substringBefore('?').lowercase()
        clean.endsWith(".m3u8") || clean.endsWith(".mpd")
    }
    val dedupStreams = rawStreams.distinctBy { cap ->
        Triple(cap.url.trim(), cap.fileName?.trim(), cap.relativeDir)
    }
    val normalRequests = rawNormal.map { cap ->
        val trimmedUrl = cap.url.trim()
        BatchDownloadRequest(
            url = trimmedUrl,
            fileName = resolveBatchFileName(cap.fileName, trimmedUrl, "download.bin"),
            cookies = cap.cookies,
            userAgent = cap.userAgent,
            referer = cap.referer,
            relativeSubdir = cap.relativeDir
        )
    }.distinctBy { Triple(it.url, it.fileName, it.relativeSubdir) }

    return BatchCapturePlan(
        streamCaptures = dedupStreams,
        normalRequests = normalRequests
    )
}

internal fun resolveBatchFileName(suggestedName: String?, url: String, fallback: String): String {
    val rawCandidate = suggestedName?.takeIf { it.isNotBlank() }
        ?: url.substringBefore('#').substringBefore('?').substringAfterLast('/').takeIf { it.isNotBlank() }
        ?: fallback
    val noControl = rawCandidate.replace(Regex("[\\u0000-\\u001F\\u007F]"), "").trim()
    val leaf = noControl.substringAfterLast('/').substringAfterLast('\\')
    val cleaned = leaf.replace(Regex("""[\\/:*?"<>|]"""), "_").trim()
    return if (cleaned.isEmpty() || cleaned == "." || cleaned == ".." || cleaned.all { it == '.' }) {
        fallback
    } else {
        cleaned
    }
}

private fun parseStoredHeadersJson(headersJson: String?): Map<String, String> {
    if (headersJson.isNullOrBlank()) return emptyMap()
    return runCatching {
        val obj = JSONObject(headersJson)
        buildMap {
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = obj.optString(key)
                if (key.isNotBlank() && value.isNotBlank()) {
                    put(key, value)
                }
            }
        }
    }.getOrDefault(emptyMap())
}

internal enum class DownloadOpenRoute {
    FOLDER,
    APK_INSTALL,
    IN_APP_VIEWER,
    PROBE_TEXT_OR_EXTERNAL,
    EXTERNAL_APP
}

internal fun resolveDownloadOpenRoute(
    category: FileCategory,
    looksLikeDir: Boolean,
    fileName: String = ""
): DownloadOpenRoute =
    when {
        looksLikeDir || category == FileCategory.FOLDER -> DownloadOpenRoute.FOLDER
        category == FileCategory.APK && FileTypeClassifier.extensionOf(fileName) == "apk" ->
            DownloadOpenRoute.APK_INSTALL
        category == FileCategory.ARCHIVE || category == FileCategory.TORRENT -> DownloadOpenRoute.EXTERNAL_APP
        category == FileCategory.BINARY -> DownloadOpenRoute.PROBE_TEXT_OR_EXTERNAL
        else -> DownloadOpenRoute.IN_APP_VIEWER
    }

internal suspend fun openPresentDownloadLikeFileManager(
    context: Context,
    entity: DownloadEntity,
    uri: String,
    looksLikeDir: Boolean,
    safTreeUri: String?,
    storageExporter: StorageExporter,
    siblingEntities: List<DownloadEntity> = emptyList(),
    onError: (String) -> Unit
) {
    val category = FileTypeClassifier.classify(entity.fileName, isDirectory = looksLikeDir)
    when (resolveDownloadOpenRoute(category, looksLikeDir, entity.fileName)) {
        DownloadOpenRoute.FOLDER -> {
            storageExporter.openDownloadedFolder(context, uri, safTreeUri).onFailure {
                onError("Unable to open folder for ${entity.fileName}")
            }
        }
        DownloadOpenRoute.APK_INSTALL -> {
            ApkSplitInstaller.installSingleApkFromUri(context, uri, entity.fileName).onFailure { err ->
                onError(err.localizedMessage ?: "Unable to open installer for ${entity.fileName}")
            }
        }
        DownloadOpenRoute.EXTERNAL_APP -> {
            storageExporter.openWithExternalChooser(context, uri, entity.fileName).onFailure {
                onError("No app installed to open ${entity.fileName}")
            }
        }
        DownloadOpenRoute.PROBE_TEXT_OR_EXTERNAL -> {
            val sample = storageExporter.readSampleBytes(uri, maxBytes = 2048)
            val isText = sample != null && (sample.isEmpty() || FileTypeClassifier.looksTextual(sample))
            if (isText) {
                FileViewerActivity.launchUri(
                    context = context,
                    uriString = uri,
                    fileName = entity.fileName,
                    forcedViewer = ViewerType.TEXT
                )
            } else {
                storageExporter.openWithExternalChooser(context, uri, entity.fileName).onFailure {
                    onError("No app installed to open ${entity.fileName}")
                }
            }
        }
        DownloadOpenRoute.IN_APP_VIEWER -> {
            val viewerType = FileTypeClassifier.defaultViewerFor(category)
            val (primaryPayload, siblings, initialIndex) = withContext(Dispatchers.IO) {
                buildInAppViewerQueue(
                    context = context,
                    entity = entity,
                    uri = uri,
                    category = category,
                    siblingEntities = siblingEntities,
                    storageExporter = storageExporter
                )
            }
            FileViewerActivity.launchPayloads(
                context = context,
                primary = primaryPayload,
                viewerType = viewerType,
                siblings = siblings,
                initialIndex = initialIndex
            )
        }
    }
}

private fun buildInAppViewerQueue(
    context: Context,
    entity: DownloadEntity,
    uri: String,
    category: FileCategory,
    siblingEntities: List<DownloadEntity>,
    storageExporter: StorageExporter
): Triple<ViewerPayloadItem, List<ViewerPayloadItem>, Int> {
    val primaryPayload = FileViewerActivity.buildPayloadFromUri(context, uri, entity.fileName)
    val supportsSiblings = category == FileCategory.AUDIO ||
        category == FileCategory.VIDEO ||
        category == FileCategory.IMAGE
    if (!supportsSiblings || siblingEntities.isEmpty()) {
        return Triple(primaryPayload, emptyList(), 0)
    }
    val matching = siblingEntities
        .asSequence()
        .filter { !it.finalUri.isNullOrBlank() }
        .filter { !isDirectoryUriWithContext(context, it.finalUri!!, it.fileName) }
        .filter { FileTypeClassifier.classify(it.fileName, isDirectory = false) == category }
        .take(200)
        .toList()
    if (matching.isEmpty()) {
        return Triple(primaryPayload, emptyList(), 0)
    }
    val payloads = ArrayList<ViewerPayloadItem>(matching.size)
    var initialIdx = -1
    for (sib in matching) {
        val sibUri = sib.finalUri ?: continue
        if (sib.id == entity.id) {
            initialIdx = payloads.size
            payloads.add(primaryPayload)
        } else if (storageExporter.isUriPresentOnDisk(sibUri)) {
            payloads.add(FileViewerActivity.buildPayloadFromUri(context, sibUri, sib.fileName))
        }
    }
    if (initialIdx < 0) {
        initialIdx = 0
        payloads.add(0, primaryPayload)
    }
    return if (payloads.size <= 1) {
        Triple(primaryPayload, emptyList(), 0)
    } else {
        Triple(primaryPayload, payloads, initialIdx)
    }
}

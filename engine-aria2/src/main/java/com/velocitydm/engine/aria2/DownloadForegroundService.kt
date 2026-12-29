package com.velocitydm.engine.aria2

import android.app.ActivityManager
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.velocitydm.core.storage.db.DownloadDao
import com.velocitydm.core.storage.db.DownloadEntity
import com.velocitydm.core.storage.export.StorageExporter
import com.velocitydm.core.storage.model.DownloadScheduleHelper
import com.velocitydm.core.storage.model.DownloadSourceType
import com.velocitydm.core.storage.model.DownloadStatus
import com.velocitydm.core.storage.prefs.SettingsRepository
import com.velocitydm.engine.netmerge.LocalMultiPathProxy
import com.velocitydm.engine.netmerge.NetworkMonitor
import com.velocitydm.engine.netmerge.TorrentNetMergeRelay
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject

@AndroidEntryPoint
class DownloadForegroundService : Service() {

    companion object {
        @Volatile
        private var isServiceRunning = false

        fun start(context: Context) {
            val intent = Intent(context, DownloadForegroundService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    if (isServiceRunning && !isAppInForeground(context)) {
                        context.startService(intent)
                    } else {
                        context.startForegroundService(intent)
                    }
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    e is ForegroundServiceStartNotAllowedException
                ) {
                    if (isServiceRunning) {
                        runCatching { context.startService(intent) }
                    }
                } else if (e is IllegalStateException || e is SecurityException) {
                    // BackgroundServiceStartNotAllowedException or FGS restriction: fall back safely without crashing.
                } else {
                    throw e
                }
            }
        }

        private fun isAppInForeground(context: Context): Boolean {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
            val appProcesses = am.runningAppProcesses ?: return false
            val pkg = context.packageName
            return appProcesses.any { process ->
                process.processName == pkg &&
                    process.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
            }
        }
    }

    @Inject lateinit var processManager: Aria2ProcessManager
    @Inject lateinit var rpcClient: Aria2RpcClient
    @Inject lateinit var downloadDao: DownloadDao
    @Inject lateinit var storageExporter: StorageExporter
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var multiPathProxy: LocalMultiPathProxy
    @Inject lateinit var torrentNetMergeRelay: TorrentNetMergeRelay
    @Inject lateinit var networkMonitor: NetworkMonitor
    @Inject lateinit var multiPartHttpEngine: MultiPartHttpEngine
    @Inject lateinit var hlsStreamDownloader: HlsStreamDownloader
    @Inject lateinit var notificationManager: DownloadNotificationManager
    @Inject lateinit var downloadCoordinatorLazy: Lazy<DownloadCoordinator>
    @Inject lateinit var socialDownloadControl: SocialDownloadControl

    private val json = Json { ignoreUnknownKeys = true }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val serviceLock = Any()
    private var pollJob: Job? = null
    private var isInForeground = false
    private var lastStartId = 0

    override fun onCreate() {
        super.onCreate()
        isServiceRunning = true
        synchronized(serviceLock) {
            promoteForeground(notificationManager.buildWaitingNotification())
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        synchronized(serviceLock) {
            lastStartId = startId
            if (!isInForeground) {
                promoteForeground(notificationManager.buildWaitingNotification())
            }
            if (pollJob?.isActive != true) {
                pollJob = scope.launch {
                    try {
                        syncRoomNotificationsImmediately()
                        val settings = settingsRepository.settings.first()
                        val rows = runCatching { downloadDao.observeAll().first() }.getOrDefault(emptyList())
                        val hasAria2Work = rows.any { isAria2ManagedRow(it) }
                        if (hasAria2Work) {
                            rows.filter {
                                it.sourceType == DownloadSourceType.TORRENT && it.status != DownloadStatus.COMPLETED
                            }.forEach { row ->
                                torrentNetMergeRelay.registerExtraTrackers(MagnetUtils.extractTrackers(row.url))
                            }
                            multiPathProxy.start()
                            torrentNetMergeRelay.start()
                            processManager.ensureStarted(
                                settings.maxConnections,
                                settings.torrentSequentialDownload,
                                settings.globalSpeedLimitKbps
                            )
                        } else {
                            multiPathProxy.start()
                        }
                        multiPartHttpEngine.setGlobalSpeedLimitKbps(settings.globalSpeedLimitKbps)
                        hlsStreamDownloader.setGlobalSpeedLimitKbps(settings.globalSpeedLimitKbps)
                        DownloadScheduleManager.syncAlarm(this@DownloadForegroundService, settings)
                        runPollingLoop()
                    } finally {
                        synchronized(serviceLock) {
                            pollJob = null
                        }
                    }
                }
            } else {
                notificationManager.requestImmediateRefresh()
            }
        }
        return START_NOT_STICKY
    }

    private fun promoteForeground(notification: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    DownloadNotificationManager.FOREGROUND_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(DownloadNotificationManager.FOREGROUND_NOTIFICATION_ID, notification)
            }
            isInForeground = true
            true
        } catch (e: Exception) {
            if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) ||
                e is IllegalStateException ||
                e is SecurityException
            ) {
                isInForeground = false
                false
            } else {
                throw e
            }
        }
    }

    private suspend fun syncRoomNotificationsImmediately() {
        runCatching {
            val allRows = downloadDao.observeAll().first()
            val activeEntities = allRows.filter {
                it.status == DownloadStatus.ACTIVE || it.status == DownloadStatus.EXTRACTING
            }
            val queuedEntities = allRows.filter { it.status == DownloadStatus.QUEUED }
            if (activeEntities.isNotEmpty() || queuedEntities.isNotEmpty()) {
                val settings = settingsRepository.settings.first()
                notificationManager.updateActiveNotifications(
                    activeEntities = activeEntities,
                    pausedEntities = emptyList(),
                    turboMergeEnabled = settings.turboMergeEnabled,
                    queuedEntities = queuedEntities
                )
            }
        }
    }

    private fun isAria2ManagedRow(row: DownloadEntity): Boolean {
        if (row.status == DownloadStatus.COMPLETED || row.status == DownloadStatus.ERROR) return false
        return row.gid != null ||
            row.sourceType == DownloadSourceType.TORRENT ||
            MagnetUtils.isMagnetUri(row.url) ||
            MagnetUtils.isTorrentUrl(row.url)
    }

    private suspend fun runPollingLoop() {
        var idleTicks = 0
        var pollTicks = 0
        var hadActiveDownloads = false
        val sessionTrackedIds = mutableSetOf<String>()
        val orphanRecoveryAttempted = mutableSetOf<String>()
        val autoRetryAttempts = mutableMapOf<String, Int>()
        var lastAppliedSpeedLimitKbps = -1

        while (scope.isActive) {
            try {
                pollTicks++
                val loopStartId = synchronized(serviceLock) { lastStartId }

                val currentSettings = settingsRepository.settings.first()
                if (currentSettings.globalSpeedLimitKbps != lastAppliedSpeedLimitKbps) {
                    lastAppliedSpeedLimitKbps = currentSettings.globalSpeedLimitKbps
                    runCatching {
                        downloadCoordinatorLazy.get().applyGlobalSpeedLimit(currentSettings.globalSpeedLimitKbps)
                    }
                }
                val preAllRows = downloadDao.observeAll().first()
                val needsAria2 = preAllRows.any { isAria2ManagedRow(it) } || processManager.isRunning()
                val allAriaTasks = if (needsAria2) {
                    if (!processManager.isRunning()) {
                        processManager.ensureStarted(
                            currentSettings.maxConnections,
                            currentSettings.torrentSequentialDownload,
                            currentSettings.globalSpeedLimitKbps
                        )
                        lastAppliedSpeedLimitKbps = currentSettings.globalSpeedLimitKbps
                        delay(250)
                    }
                    val active = rpcClient.tellActive()
                    val waiting = rpcClient.tellWaiting()
                    val stopped = rpcClient.tellStopped()
                    networkMonitor.reportDirectThroughput(active.sumOf { it.downloadSpeed })
                    active + waiting + stopped
                } else {
                    emptyList()
                }
                val matchedRowIdsInAria = mutableSetOf<String>()
                val aria2Overrides = mutableMapOf<String, DownloadEntity>()

                for (task in allAriaTasks) {
                    var existing = downloadDao.getByGid(task.gid)
                    if (existing == null && (!task.infoHash.isNullOrBlank() || task.dir != null || task.filePath != null)) {
                        // Adopt reloaded session tasks whose aria2c GID changed across app update/restart
                        val adopted = preAllRows.firstOrNull { row ->
                            row.status != DownloadStatus.COMPLETED && (
                                (row.sourceType == DownloadSourceType.TORRENT && (
                                    task.dir?.contains("torrent_${row.id.take(8)}") == true ||
                                        task.filePath?.contains("torrent_${row.id.take(8)}") == true ||
                                        task.filePaths.any { it.contains("torrent_${row.id.take(8)}") } ||
                                        (!task.infoHash.isNullOrBlank() &&
                                            MagnetUtils.extractInfoHashHex(row.url)
                                                .equals(task.infoHash, ignoreCase = true))
                                    )) ||
                                    (row.url.isNotBlank() && task.filePaths.any { it.endsWith(row.fileName) })
                                )
                        }
                        if (adopted != null) {
                            existing = adopted.copy(gid = task.gid)
                            downloadDao.upsert(existing)
                            if (adopted.sourceType == DownloadSourceType.TORRENT) {
                                val headerMap = adopted.headersJson?.let { raw ->
                                    runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrNull()
                                } ?: emptyMap()
                                val seq = headerMap[DownloadCoordinator.INTERNAL_TORRENT_SEQUENTIAL_KEY]
                                    ?.toBooleanStrictOrNull()
                                    ?: currentSettings.torrentSequentialDownload
                                val proxyUrl = "http://${LocalMultiPathProxy.PROXY_HOST}:${LocalMultiPathProxy.PROXY_PORT}"
                                runCatching {
                                    rpcClient.changeOption(
                                        task.gid,
                                        mapOf(
                                            "bt-max-peers" to "250",
                                            "bt-request-peer-speed-limit" to "80M",
                                            "bt-exclude-tracker" to "*",
                                            "bt-tracker" to TorrentNetMergeRelay.TRACKER_URL,
                                            "all-proxy" to proxyUrl,
                                            "bt-prioritize-piece" to if (seq) "head=512M" else "head,tail"
                                        )
                                    )
                                }
                                if (adopted.status == DownloadStatus.ACTIVE && task.status == "paused") {
                                    rpcClient.unpause(task.gid)
                                }
                            }
                        }
                    }
                    if (existing == null) continue
                    matchedRowIdsInAria.add(existing.id)

                    // Magnet metadata tasks finish with `followedBy` pointing to the actual torrent payload GID.
                    if (task.followedBy.isNotEmpty()) {
                        val nextGid = task.followedBy.first()
                        val headerMap = existing.headersJson?.let { raw ->
                            runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrNull()
                        } ?: emptyMap()
                        val selectedCsv = headerMap[DownloadCoordinator.INTERNAL_SELECT_FILE_KEY]
                        val sequential = headerMap[DownloadCoordinator.INTERNAL_TORRENT_SEQUENTIAL_KEY]
                            ?.toBooleanStrictOrNull()
                            ?: currentSettings.torrentSequentialDownload
                        val nextOpts = buildMap {
                            if (!selectedCsv.isNullOrBlank()) put("select-file", selectedCsv)
                            put("bt-prioritize-piece", if (sequential) "head=512M" else "head,tail")
                        }
                        if (nextOpts.isNotEmpty()) {
                            rpcClient.changeOption(nextGid, nextOpts)
                        }
                        val nextTask = rpcClient.tellStatus(nextGid)
                        val resolvedName = nextTask?.torrentName
                            ?.takeIf { isPlaceholderTorrentName(existing.fileName) }
                            ?: existing.fileName
                        val latestRow = downloadDao.getById(existing.id) ?: continue
                        val updated = latestRow.copy(
                            gid = nextGid,
                            fileName = resolvedName,
                            status = DownloadStatus.ACTIVE,
                            totalBytes = nextTask?.totalLength?.takeIf { it > 0 } ?: 0L,
                            downloadedBytes = nextTask?.completedLength ?: 0L,
                            speedBytesPerSec = nextTask?.downloadSpeed ?: 0L,
                            connections = (nextTask?.connections ?: 1).coerceAtLeast(1),
                            errorMessage = null
                        )
                        downloadDao.upsert(updated)
                        aria2Overrides[updated.id] = updated
                        rpcClient.remove(task.gid)
                        continue
                    }

                    val resolvedTorrentName = if (
                        existing.sourceType == DownloadSourceType.TORRENT &&
                        !task.torrentName.isNullOrBlank() &&
                        isPlaceholderTorrentName(existing.fileName)
                    ) {
                        task.torrentName
                    } else {
                        existing.fileName
                    }

                    when (task.status) {
                        "active" -> {
                            val latestRow = downloadDao.getById(existing.id) ?: continue
                            if (latestRow.status == DownloadStatus.PAUSED ||
                                latestRow.status == DownloadStatus.COMPLETED
                            ) {
                                continue
                            }
                            val safeCompleted = if (
                                task.completedLength == 0L &&
                                task.downloadSpeed == 0L &&
                                latestRow.downloadedBytes > 0L
                            ) {
                                latestRow.downloadedBytes
                            } else {
                                task.completedLength
                            }
                            val updated = latestRow.copy(
                                fileName = resolvedTorrentName,
                                status = DownloadStatus.ACTIVE,
                                totalBytes = if (task.totalLength > 0) task.totalLength else latestRow.totalBytes,
                                downloadedBytes = safeCompleted,
                                speedBytesPerSec = task.downloadSpeed,
                                connections = task.connections.coerceAtLeast(1),
                                stagingPath = task.filePath ?: latestRow.stagingPath,
                                errorMessage = null
                            )
                            downloadDao.upsert(updated)
                            aria2Overrides[updated.id] = updated
                        }
                        "waiting" -> {
                            val latestRow = downloadDao.getById(existing.id) ?: continue
                            if (latestRow.status != DownloadStatus.PAUSED &&
                                latestRow.status != DownloadStatus.COMPLETED
                            ) {
                                downloadDao.upsert(
                                    latestRow.copy(
                                        fileName = resolvedTorrentName,
                                        status = DownloadStatus.QUEUED,
                                        totalBytes = if (task.totalLength > 0) task.totalLength else latestRow.totalBytes,
                                        downloadedBytes = task.completedLength,
                                        speedBytesPerSec = 0L
                                    )
                                )
                            }
                        }
                        "paused" -> {
                            val latestRow = downloadDao.getById(existing.id) ?: continue
                            if (latestRow.status != DownloadStatus.PAUSED &&
                                latestRow.status != DownloadStatus.COMPLETED
                            ) {
                                val updated = latestRow.copy(
                                    fileName = resolvedTorrentName,
                                    status = DownloadStatus.PAUSED,
                                    downloadedBytes = task.completedLength,
                                    speedBytesPerSec = 0L
                                )
                                downloadDao.upsert(updated)
                                aria2Overrides[updated.id] = updated
                            }
                        }
                        "complete" -> {
                            if (existing.status != DownloadStatus.COMPLETED &&
                                existing.status != DownloadStatus.ERROR
                            ) {
                                val torrentRoot = if (existing.sourceType == DownloadSourceType.TORRENT) {
                                    File(storageExporter.getStagingDir(), "torrent_${existing.id.take(8)}")
                                        .takeIf { it.exists() }
                                } else null

                                val candidateFiles = task.filePaths
                                    .map { File(it) }
                                    .filter { it.exists() && it.isFile && !it.name.startsWith("[METADATA]") }
                                    .ifEmpty {
                                        listOfNotNull(task.filePath ?: existing.stagingPath)
                                            .map { File(it) }
                                            .filter { it.exists() && it.isFile && !it.name.startsWith("[METADATA]") }
                                    }

                                val finalDisplayName = if (
                                    existing.sourceType == DownloadSourceType.TORRENT &&
                                    candidateFiles.size == 1
                                ) {
                                    candidateFiles.first().name
                                } else if (
                                    existing.sourceType == DownloadSourceType.TORRENT &&
                                    isPlaceholderTorrentName(resolvedTorrentName)
                                ) {
                                    candidateFiles.singleOrNull()?.name ?: resolvedTorrentName
                                } else {
                                    resolvedTorrentName
                                }

                                val exportResult: Result<String> = when {
                                    candidateFiles.size > 1 -> {
                                        storageExporter.exportMultipleToDestination(
                                            stagingFiles = candidateFiles,
                                            stagingRoot = torrentRoot,
                                            folderName = finalDisplayName,
                                            safTreeUri = existing.customSafTreeUri ?: currentSettings.safTreeUri
                                        )
                                    }
                                    candidateFiles.size == 1 -> {
                                        val single = candidateFiles.first()
                                        val exportName = if (existing.sourceType == DownloadSourceType.TORRENT) {
                                            single.name
                                        } else {
                                            finalDisplayName
                                        }
                                        storageExporter.exportToDestination(
                                            stagingFile = single,
                                            displayName = exportName,
                                            safTreeUri = existing.customSafTreeUri ?: currentSettings.safTreeUri
                                        ).onSuccess {
                                            torrentRoot?.deleteRecursively()
                                        }
                                    }
                                    else -> Result.failure(
                                        IllegalStateException("Downloaded file missing from staging directory")
                                    )
                                }

                                val latestRow = downloadDao.getById(existing.id) ?: continue
                                if (exportResult.isSuccess) {
                                    val completedEntity = latestRow.copy(
                                        fileName = finalDisplayName,
                                        status = DownloadStatus.COMPLETED,
                                        totalBytes = if (task.totalLength > 0) task.totalLength else latestRow.totalBytes,
                                        downloadedBytes = if (task.totalLength > 0) task.totalLength else task.completedLength,
                                        speedBytesPerSec = 0L,
                                        finalUri = exportResult.getOrThrow(),
                                        errorMessage = null
                                    )
                                    downloadDao.upsert(completedEntity)
                                    sessionTrackedIds.add(completedEntity.id)
                                    rpcClient.remove(task.gid)
                                } else {
                                    val errMsg = exportResult.exceptionOrNull()?.message
                                        ?.takeIf { it.isNotBlank() }
                                        ?: "Failed to export downloaded file"
                                    val errorEntity = latestRow.copy(
                                        fileName = finalDisplayName,
                                        status = DownloadStatus.ERROR,
                                        totalBytes = if (task.totalLength > 0) task.totalLength else latestRow.totalBytes,
                                        downloadedBytes = task.completedLength,
                                        speedBytesPerSec = 0L,
                                        errorMessage = errMsg
                                    )
                                    downloadDao.upsert(errorEntity)
                                    notificationManager.showErrorNotification(errorEntity)
                                }
                            }
                        }
                        "error" -> {
                            val latestRow = downloadDao.getById(existing.id) ?: continue
                            if (latestRow.status != DownloadStatus.ERROR) {
                                val errorEntity = latestRow.copy(
                                    fileName = resolvedTorrentName,
                                    status = DownloadStatus.ERROR,
                                    speedBytesPerSec = 0L,
                                    errorMessage = task.errorMessage ?: "Download failed"
                                )
                                downloadDao.upsert(errorEntity)
                                notificationManager.showErrorNotification(errorEntity)
                            }
                        }
                    }
                }

                val allRows = downloadDao.observeAll().first()
                enforceScheduleAndRetries(currentSettings, allRows, autoRetryAttempts, pollTicks)
                if (pollTicks == 6) {
                    allRows.filter { row ->
                        row.sourceType == DownloadSourceType.TORRENT &&
                            row.status == DownloadStatus.ACTIVE &&
                            row.id !in matchedRowIdsInAria &&
                            orphanRecoveryAttempted.add(row.id)
                    }.forEach { orphan ->
                        scope.launch {
                            runCatching { downloadCoordinatorLazy.get().resume(orphan) }
                        }
                    }
                }
                val rowById = allRows.associateBy { it.id }

                val activeEntities = allRows
                    .filter { it.status == DownloadStatus.ACTIVE || it.status == DownloadStatus.EXTRACTING }
                    .map { aria2Overrides[it.id] ?: it }

                activeEntities.forEach { sessionTrackedIds.add(it.id) }

                val newlyCompletedEntities = mutableListOf<DownloadEntity>()
                val finishedTrackedIds = mutableListOf<String>()
                for (trackedId in sessionTrackedIds) {
                    val entity = rowById[trackedId]
                    if (entity == null) {
                        notificationManager.dismissForDownload(trackedId)
                        finishedTrackedIds.add(trackedId)
                    } else if (entity.status == DownloadStatus.COMPLETED) {
                        newlyCompletedEntities.add(entity)
                        finishedTrackedIds.add(trackedId)
                    } else if (entity.status == DownloadStatus.ERROR) {
                        notificationManager.showErrorNotification(entity)
                        finishedTrackedIds.add(trackedId)
                    }
                }
                sessionTrackedIds.removeAll(finishedTrackedIds.toSet())

                val pausedEntities = sessionTrackedIds
                    .mapNotNull { rowById[it] }
                    .filter { it.status == DownloadStatus.PAUSED }

                val queuedEntities = allRows.filter { it.status == DownloadStatus.QUEUED }

                if (activeEntities.isNotEmpty() || (multiPartHttpEngine.hasPendingWork() || hlsStreamDownloader.hasPendingWork()) && queuedEntities.isNotEmpty()) {
                    hadActiveDownloads = true
                    idleTicks = 0
                    notificationManager.updateActiveNotifications(
                        activeEntities = activeEntities,
                        pausedEntities = pausedEntities,
                        turboMergeEnabled = currentSettings.turboMergeEnabled,
                        queuedEntities = queuedEntities
                    )
                    newlyCompletedEntities.forEach { notificationManager.showCompletedNotification(it) }
                } else if (multiPartHttpEngine.hasPendingWork() || hlsStreamDownloader.hasPendingWork()) {
                    idleTicks = 0
                    newlyCompletedEntities.forEach { notificationManager.showCompletedNotification(it) }
                } else {
                    idleTicks++
                    if (hadActiveDownloads || newlyCompletedEntities.isNotEmpty() || idleTicks > 5) {
                        val stoppedForeground = synchronized(serviceLock) {
                            if (loopStartId == lastStartId && !multiPartHttpEngine.hasPendingWork() && !hlsStreamDownloader.hasPendingWork()) {
                                if (isInForeground) {
                                    stopForeground(STOP_FOREGROUND_REMOVE)
                                    isInForeground = false
                                } else {
                                    notificationManager.cancelForegroundNotification()
                                }
                                pollJob = null
                                true
                            } else {
                                false
                            }
                        }
                        newlyCompletedEntities.forEach { notificationManager.showCompletedNotification(it) }
                        if (stoppedForeground) {
                            if (hadActiveDownloads && pausedEntities.isNotEmpty()) {
                                notificationManager.showPausedNotificationsOnServiceStop(pausedEntities)
                            }
                            stopSelfResult(loopStartId)
                            break
                        }
                    }
                }

                notificationManager.awaitRefreshSignal(400L)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Keep polling loop alive on transient DB/RPC/notification errors so notifications never freeze
                delay(1_000L)
            }
        }
    }

    override fun onDestroy() {
        isServiceRunning = false
        synchronized(serviceLock) {
            isInForeground = false
            pollJob = null
        }
        scope.cancel()
        multiPathProxy.stop()
        torrentNetMergeRelay.stop()
        processManager.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private suspend fun enforceScheduleAndRetries(
        settings: com.velocitydm.core.storage.prefs.VelocitySettings,
        allRows: List<DownloadEntity>,
        autoRetryAttempts: MutableMap<String, Int>,
        pollTicks: Int
    ) {
        val coordinator = downloadCoordinatorLazy.get()
        if (settings.scheduleEnabled) {
            val inWindow = DownloadScheduleHelper.isWithinWindow(
                DownloadScheduleHelper.currentMinuteOfDay(),
                settings.scheduleStartMinuteOfDay,
                settings.scheduleEndMinuteOfDay
            )
            if (inWindow) {
                allRows.filter { row ->
                    row.status == DownloadStatus.QUEUED &&
                        (DownloadScheduleHelper.isScheduledForWindow(row.headersJson) ||
                            DownloadScheduleHelper.isPausedBySchedule(row.headersJson)) &&
                        !multiPartHttpEngine.isSessionActive(row.id) &&
                        !hlsStreamDownloader.isSessionActive(row.id)
                }.forEach { scheduled ->
                    val cleanedHeaders = DownloadScheduleHelper.withFlag(
                        scheduled.headersJson,
                        DownloadScheduleHelper.INTERNAL_SCHEDULED_PAUSED_KEY,
                        null
                    )
                    if (cleanedHeaders != scheduled.headersJson) {
                        downloadDao.upsert(scheduled.copy(headersJson = cleanedHeaders))
                    }
                    val target = scheduled.copy(headersJson = cleanedHeaders)
                    if (target.sourceType == DownloadSourceType.SOCIAL_MEDIA) {
                        socialDownloadControl.resumeSocial(target)
                    } else {
                        scope.launch { runCatching { coordinator.resume(target) } }
                    }
                }
            } else {
                allRows.filter { row ->
                    row.status == DownloadStatus.ACTIVE &&
                        row.sourceType != DownloadSourceType.SOCIAL_MEDIA &&
                        DownloadScheduleHelper.isScheduledForWindow(row.headersJson)
                }.forEach { activeRow ->
                    runCatching {
                        coordinator.pause(activeRow)
                        val latest = downloadDao.getById(activeRow.id) ?: activeRow
                        if (latest.status == DownloadStatus.PAUSED) {
                            downloadDao.upsert(
                                latest.copy(
                                    status = DownloadStatus.QUEUED,
                                    headersJson = DownloadScheduleHelper.withFlag(
                                        latest.headersJson,
                                        DownloadScheduleHelper.INTERNAL_SCHEDULED_PAUSED_KEY,
                                        "true"
                                    )
                                )
                            )
                        }
                    }
                }
            }
        }

        // Auto-retry transient drops periodically when connectivity is back
        if (settings.autoRetryEnabled && pollTicks % 6 == 0) {
            val hasNetwork = networkMonitor.wifiNetwork != null || networkMonitor.cellularNetwork != null
            if (hasNetwork) {
                for (row in allRows) {
                    if (row.status == DownloadStatus.ERROR &&
                        row.sourceType != DownloadSourceType.SOCIAL_MEDIA &&
                        coordinator.isTransientErrorMessage(row.errorMessage)
                    ) {
                        val attempts = autoRetryAttempts[row.id] ?: 0
                        if (attempts < 3) {
                            autoRetryAttempts[row.id] = attempts + 1
                            scope.launch { runCatching { coordinator.resume(row) } }
                        }
                    } else if (row.status == DownloadStatus.COMPLETED) {
                        autoRetryAttempts.remove(row.id)
                    }
                }
            }
        }
    }

    private fun isPlaceholderTorrentName(name: String): Boolean {
        return name.startsWith("magnet_", ignoreCase = true) ||
            name.startsWith("torrent_", ignoreCase = true) ||
            name.endsWith(".torrent", ignoreCase = true)
    }
}

package com.velocitydm.engine.aria2

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.velocitydm.core.storage.db.DownloadDao
import com.velocitydm.core.storage.db.DownloadEntity
import com.velocitydm.core.storage.export.StorageExporter
import com.velocitydm.core.storage.export.TrashRepository
import com.velocitydm.core.storage.model.DownloadScheduleHelper
import com.velocitydm.core.storage.model.DownloadSourceType
import com.velocitydm.core.storage.model.DownloadStatus
import com.velocitydm.core.storage.prefs.SettingsRepository
import com.velocitydm.engine.netmerge.LocalMultiPathProxy
import com.velocitydm.engine.netmerge.NetworkMonitor
import com.velocitydm.engine.netmerge.TorrentNetMergeRelay
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class TorrentProbeResult(
    val name: String?,
    val totalBytes: Long,
    val files: List<TorrentFileInfo>
)

data class BatchDownloadRequest(
    val url: String,
    val fileName: String,
    val cookies: String? = null,
    val userAgent: String? = null,
    val referer: String? = null,
    val relativeSubdir: String? = null
)

@Singleton
class DownloadCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloadDao: DownloadDao,
    private val processManager: Aria2ProcessManager,
    private val rpcClient: Aria2RpcClient,
    private val storageExporter: StorageExporter,
    private val trashRepository: TrashRepository,
    private val settingsRepository: SettingsRepository,
    private val multiPathProxy: LocalMultiPathProxy,
    private val torrentNetMergeRelay: TorrentNetMergeRelay,
    private val networkMonitor: NetworkMonitor,
    private val multiPartHttpEngine: MultiPartHttpEngine,
    private val hlsStreamDownloader: HlsStreamDownloader,
    private val notificationManager: DownloadNotificationManager
) {
    companion object {
        const val INTERNAL_SELECT_FILE_KEY = "__select_file"
        const val INTERNAL_SUBDIR_KEY = "__relative_subdir"
        const val INTERNAL_TORRENT_SEQUENTIAL_KEY = "__bt_sequential"
    }

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun enqueueDirectDownload(
        url: String,
        fileName: String,
        totalBytes: Long = 0L,
        sourceType: DownloadSourceType = DownloadSourceType.HTTP,
        headers: Map<String, String> = emptyMap(),
        turboMerge: Boolean? = null,
        thumbnailUrl: String? = null,
        maxConnections: Int? = null,
        customSafTreeUri: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val trimmedUrl = url.trim()
        if (trimmedUrl.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Download URL cannot be blank"))
        }
        val settings = settingsRepository.settings.first()
        val useMerge = turboMerge ?: settings.turboMergeEnabled
        val resolvedConnections = (maxConnections ?: settings.maxConnections).coerceIn(1, 16)
        val id = UUID.randomUUID().toString()
        notificationManager.clearCompletedMarker(id)
        val stagingDir = storageExporter.getStagingDir().absolutePath
        val serializedHeaders = if (headers.isNotEmpty()) json.encodeToString(headers) else null

        val initialEntity = DownloadEntity(
            id = id,
            gid = null,
            url = trimmedUrl,
            fileName = fileName,
            totalBytes = totalBytes,
            connections = resolvedConnections,
            status = DownloadStatus.QUEUED,
            sourceType = sourceType,
            turboMerge = useMerge,
            thumbnailUrl = thumbnailUrl,
            headersJson = serializedHeaders,
            customSafTreeUri = customSafTreeUri
        )
        downloadDao.upsert(initialEntity)
        notificationManager.requestImmediateRefresh()

        try {
            if (sourceType == DownloadSourceType.SOCIAL_MEDIA) {
                error("Social media downloads must use YtDlpExtractor")
            }
            DownloadForegroundService.start(context)
            notificationManager.requestImmediateRefresh()

            val isMagnetOrTorrent = sourceType == DownloadSourceType.TORRENT ||
                MagnetUtils.isMagnetUri(trimmedUrl) ||
                MagnetUtils.isTorrentUrl(trimmedUrl)
            val isDirectHttp = !isMagnetOrTorrent &&
                (trimmedUrl.startsWith("http://", ignoreCase = true) ||
                    trimmedUrl.startsWith("https://", ignoreCase = true))
            val cleanHttpHeaders = headers.filterKeys { !it.startsWith("__") }
            val selectFileIndices = headers[INTERNAL_SELECT_FILE_KEY]?.takeIf { it.isNotBlank() }
            val torrentSequential = headers[INTERNAL_TORRENT_SEQUENTIAL_KEY]?.toBooleanStrictOrNull()
                ?: settings.torrentSequentialDownload

            if (isDirectHttp) {
                val handled = multiPartHttpEngine.enqueue(
                    entity = initialEntity,
                    headers = cleanHttpHeaders,
                    maxConnections = resolvedConnections
                )
                if (handled) {
                    return@withContext Result.success(id)
                }
            }

            val resolvedDir = if (isMagnetOrTorrent) {
                File(stagingDir, "torrent_${id.take(8)}").apply { mkdirs() }.absolutePath
            } else {
                stagingDir
            }

            multiPathProxy.start()
            if (isMagnetOrTorrent) {
                torrentNetMergeRelay.registerExtraTrackers(MagnetUtils.extractTrackers(trimmedUrl))
                torrentNetMergeRelay.start()
            }
            processManager.ensureStarted(resolvedConnections, torrentSequential, settings.globalSpeedLimitKbps)

            // Wait briefly for aria2c RPC port to accept connections
            var gid: String? = null
            var lastError: Throwable? = null
            val proxyUrl = "http://${LocalMultiPathProxy.PROXY_HOST}:${LocalMultiPathProxy.PROXY_PORT}"

            for (attempt in 0 until 12) {
                val res = rpcClient.addUri(
                    url = trimmedUrl,
                    dir = resolvedDir,
                    outFileName = if (isMagnetOrTorrent) null else fileName,
                    headers = cleanHttpHeaders,
                    maxConnections = resolvedConnections,
                    proxyUrl = proxyUrl,
                    isTorrentOrMagnet = isMagnetOrTorrent,
                    selectedFileIndices = selectFileIndices,
                    disablePex = false,
                    btSequential = torrentSequential
                )
                if (res.isSuccess) {
                    gid = res.getOrThrow()
                    break
                }
                lastError = res.exceptionOrNull()
                delay(250L)
            }

            val resolvedGid = gid ?: throw (lastError ?: IllegalStateException("aria2c RPC unreachable"))

            val latest = downloadDao.getById(id) ?: initialEntity
            downloadDao.upsert(
                latest.copy(
                    gid = resolvedGid,
                    status = DownloadStatus.ACTIVE,
                    stagingPath = if (isMagnetOrTorrent) resolvedDir else null,
                    errorMessage = null
                )
            )
            DownloadForegroundService.start(context)
            notificationManager.requestImmediateRefresh()
            Result.success(id)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            val latest = downloadDao.getById(id)
            if (latest != null && latest.status != DownloadStatus.COMPLETED) {
                val errorEntity = latest.copy(
                    status = DownloadStatus.ERROR,
                    errorMessage = err.message ?: "Failed to start download"
                )
                downloadDao.upsert(errorEntity)
                notificationManager.showErrorNotification(errorEntity)
            }
            notificationManager.requestImmediateRefresh()
            Result.failure(err)
        }
    }

    private fun isHlsUrl(url: String): Boolean =
        url.substringBefore('#').substringBefore('?').lowercase().endsWith(".m3u8")

    suspend fun pause(entity: DownloadEntity) {
        val current = downloadDao.getById(entity.id) ?: entity
        if (current.status == DownloadStatus.COMPLETED) return
        val gid = current.gid
        if (gid == null) {
            if (hlsStreamDownloader.isSessionActive(current.id) || isHlsUrl(current.url)) {
                hlsStreamDownloader.pause(current.id)
            } else {
                multiPartHttpEngine.pause(current.id)
            }
        } else {
            rpcClient.pause(gid)
            rpcClient.saveSession()
            val latest = downloadDao.getById(current.id) ?: current
            if (latest.status != DownloadStatus.COMPLETED) {
                downloadDao.upsert(latest.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L))
            }
            notificationManager.requestImmediateRefresh()
        }
    }

    suspend fun resume(entity: DownloadEntity) {
        val current = downloadDao.getById(entity.id) ?: entity
        if (current.sourceType == DownloadSourceType.SOCIAL_MEDIA ||
            current.status == DownloadStatus.COMPLETED
        ) {
            return
        }
        notificationManager.clearErrorMarker(current.id)
        notificationManager.dismissProgressNotification(current.id)
        val gid = current.gid
        val isTorrent = current.sourceType == DownloadSourceType.TORRENT ||
            MagnetUtils.isMagnetUri(current.url) ||
            MagnetUtils.isTorrentUrl(current.url)

        if (gid == null && !isTorrent && isHlsUrl(current.url)) {
            hlsStreamDownloader.resumeEntity(current)
            return
        }
        if (gid == null && !isTorrent && multiPartHttpEngine.resume(current.id)) {
            DownloadForegroundService.start(context)
            return
        }

        val resumeHeaders = current.headersJson?.let {
            runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull()
        } ?: emptyMap()
        val settings = settingsRepository.settings.first()
        val btSequential = resumeHeaders[INTERNAL_TORRENT_SEQUENTIAL_KEY]?.toBooleanStrictOrNull()
            ?: settings.torrentSequentialDownload

        if (isTorrent) {
            torrentNetMergeRelay.resetPeerHealth()
            torrentNetMergeRelay.registerExtraTrackers(MagnetUtils.extractTrackers(current.url))
            torrentNetMergeRelay.start()
            if (settings.turboMergeEnabled && networkMonitor.cellularNetwork == null && !networkMonitor.isCellularCapReached()) {
                val deadline = System.currentTimeMillis() + 1_000L
                while (networkMonitor.cellularNetwork == null && System.currentTimeMillis() < deadline) {
                    delay(60L)
                }
            }
        }
        multiPathProxy.start()
        processManager.ensureStarted(current.connections, btSequential, settings.globalSpeedLimitKbps)
        DownloadForegroundService.start(context)

        val proxyUrl = "http://${LocalMultiPathProxy.PROXY_HOST}:${LocalMultiPathProxy.PROXY_PORT}"

        if (gid != null) {
            var unpaused = false
            for (attempt in 0 until 12) {
                if (isTorrent) {
                    runCatching {
                        rpcClient.changeOption(
                            gid,
                            mapOf(
                                "bt-max-peers" to "250",
                                "bt-request-peer-speed-limit" to "80M",
                                "bt-exclude-tracker" to "*",
                                "bt-tracker" to TorrentNetMergeRelay.TRACKER_URL,
                                "all-proxy" to proxyUrl,
                                "bt-prioritize-piece" to if (btSequential) "head=512M" else "head,tail"
                            )
                        )
                    }
                }
                val res = rpcClient.unpause(gid)
                if (res.isSuccess) {
                    val latest = downloadDao.getById(current.id) ?: current
                    downloadDao.upsert(latest.copy(status = DownloadStatus.ACTIVE, errorMessage = null))
                    notificationManager.requestImmediateRefresh()
                    unpaused = true
                    break
                }
                val msg = res.exceptionOrNull()?.message.orEmpty()
                // If RPC explicitly responded that GID is unknown, stop retrying that stale GID.
                if (msg.contains("is not found", ignoreCase = true) ||
                    msg.contains("HTTP 400", ignoreCase = true)
                ) {
                    break
                }
                delay(250L)
            }
            if (unpaused) return
        }

        // If GID changed across aria2 session save/followedBy (including [MEMORY][METADATA] tasks),
        // match existing task by its staging dir or BitTorrent infoHash before calling addUri again.
        val dirMarker = "torrent_${current.id.take(8)}"
        if (isTorrent) {
            val entityHash = MagnetUtils.extractInfoHashHex(current.url)
            val allTasks = rpcClient.tellActive() +
                rpcClient.tellWaiting(0, 200) +
                rpcClient.tellStopped(0, 200)
            val matched = allTasks.firstOrNull { task ->
                task.status != "error" && (
                    task.dir?.contains(dirMarker) == true ||
                        task.filePath?.contains(dirMarker) == true ||
                        task.filePaths.any { it.contains(dirMarker) } ||
                        (entityHash != null && task.infoHash.equals(entityHash, ignoreCase = true))
                    )
            }
            if (matched != null) {
                val targetGid = matched.followedBy.firstOrNull() ?: matched.gid
                val targetTask = rpcClient.tellStatus(targetGid) ?: matched
                val adopted = when (targetTask.status) {
                    "active", "waiting" -> true
                    "paused" -> rpcClient.unpause(targetGid).isSuccess
                    else -> false
                }
                if (adopted) {
                    runCatching {
                        rpcClient.changeOption(
                            targetGid,
                            mapOf(
                                "bt-max-peers" to "250",
                                "bt-request-peer-speed-limit" to "80M",
                                "bt-exclude-tracker" to "*",
                                "bt-tracker" to TorrentNetMergeRelay.TRACKER_URL,
                                "all-proxy" to proxyUrl,
                                "bt-prioritize-piece" to if (btSequential) "head=512M" else "head,tail"
                            )
                        )
                    }
                    val latest = downloadDao.getById(current.id) ?: current
                    downloadDao.upsert(
                        latest.copy(
                            gid = targetGid,
                            status = DownloadStatus.ACTIVE,
                            errorMessage = null
                        )
                    )
                    rpcClient.saveSession()
                    notificationManager.requestImmediateRefresh()
                    return
                }
            }
            // Remove any errored ghost task holding this dir/hash before re-attaching.
            allTasks.filter { task ->
                task.status == "error" && (
                    task.dir?.contains(dirMarker) == true ||
                        (entityHash != null && task.infoHash.equals(entityHash, ignoreCase = true))
                    )
            }.forEach { stale ->
                runCatching { rpcClient.remove(stale.gid) }
            }
            // Re-attach using the EXACT SAME entity ID and staging directory so partial files & .aria2 resume!
            resumeTorrentInSameDir(current)
            return
        }

        // Non-torrent HTTP fallback if range resume / gid expired
        val headers: Map<String, String> = current.headersJson?.let {
            runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull()
        } ?: emptyMap()
        delete(current)
        enqueueDirectDownload(
            url = current.url,
            fileName = current.fileName,
            totalBytes = current.totalBytes,
            sourceType = current.sourceType,
            headers = headers,
            turboMerge = current.turboMerge,
            thumbnailUrl = current.thumbnailUrl,
            maxConnections = current.connections,
            customSafTreeUri = current.customSafTreeUri
        )
    }

    private suspend fun resumeTorrentInSameDir(entity: DownloadEntity) {
        val stagingDir = File(storageExporter.getStagingDir(), "torrent_${entity.id.take(8)}")
            .apply { mkdirs() }
        val headersMap = entity.headersJson?.let {
            runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull()
        } ?: emptyMap()
        val selectedCsv = headersMap[INTERNAL_SELECT_FILE_KEY]?.takeIf { it.isNotBlank() }
        val btSequential = headersMap[INTERNAL_TORRENT_SEQUENTIAL_KEY]?.toBooleanStrictOrNull()
            ?: settingsRepository.settings.first().torrentSequentialDownload
        val proxyUrl = "http://${LocalMultiPathProxy.PROXY_HOST}:${LocalMultiPathProxy.PROXY_PORT}"

        val savedTorrentFile = stagingDir.listFiles()?.firstOrNull {
            it.isFile && it.extension.equals("torrent", ignoreCase = true) && it.length() > 0L
        }
        val contentTorrentBytes = if (savedTorrentFile == null &&
            entity.url.startsWith("content://", ignoreCase = true)
        ) {
            runCatching {
                context.contentResolver.openInputStream(Uri.parse(entity.url))?.use { it.readBytes() }
            }.getOrNull()
        } else null
        val torrentBytes = savedTorrentFile?.readBytes() ?: contentTorrentBytes

        var newGid: String? = null
        var lastErr: Throwable? = null
        for (attempt in 0 until 12) {
            val res = if (torrentBytes != null) {
                rpcClient.addTorrent(
                    torrentBytes = torrentBytes,
                    dir = stagingDir.absolutePath,
                    maxConnections = entity.connections,
                    proxyUrl = proxyUrl,
                    selectedFileIndices = selectedCsv,
                    btSequential = btSequential
                )
            } else {
                rpcClient.addUri(
                    url = entity.url,
                    dir = stagingDir.absolutePath,
                    outFileName = null,
                    headers = emptyMap(),
                    maxConnections = entity.connections,
                    proxyUrl = proxyUrl,
                    isTorrentOrMagnet = true,
                    selectedFileIndices = selectedCsv,
                    btMetadataOnly = false,
                    disablePex = false,
                    btSequential = btSequential
                )
            }
            if (res.isSuccess) {
                newGid = res.getOrThrow()
                break
            }
            lastErr = res.exceptionOrNull()
            delay(250L)
        }

        if (newGid != null) {
            downloadDao.upsert(
                entity.copy(
                    gid = newGid,
                    status = DownloadStatus.ACTIVE,
                    stagingPath = stagingDir.absolutePath,
                    errorMessage = null
                )
            )
            rpcClient.saveSession()
            DownloadForegroundService.start(context)
            notificationManager.requestImmediateRefresh()
        } else {
            val errorEntity = entity.copy(
                status = DownloadStatus.ERROR,
                speedBytesPerSec = 0L,
                errorMessage = lastErr?.message ?: "Failed to resume torrent"
            )
            downloadDao.upsert(errorEntity)
            notificationManager.showErrorNotification(errorEntity)
            notificationManager.requestImmediateRefresh()
        }
    }

    suspend fun delete(entity: DownloadEntity) {
        val current = downloadDao.getById(entity.id) ?: entity
        val gid = current.gid
        val isTorrent = current.sourceType == DownloadSourceType.TORRENT ||
            MagnetUtils.isMagnetUri(current.url) ||
            MagnetUtils.isTorrentUrl(current.url)
        if (gid == null) {
            if (hlsStreamDownloader.isSessionActive(current.id) || isHlsUrl(current.url)) {
                hlsStreamDownloader.cancel(current.id)
            } else {
                multiPartHttpEngine.cancel(current.id)
            }
        } else {
            rpcClient.remove(gid)
            rpcClient.saveSession()
            downloadDao.deleteById(current.id)
            notificationManager.dismissForDownload(current.id)
        }
        if (isTorrent) {
            runCatching {
                File(storageExporter.getStagingDir(), "torrent_${current.id.take(8)}").deleteRecursively()
            }
        }
    }

    suspend fun deleteWithFile(entity: DownloadEntity, permanent: Boolean = false) {
        val current = downloadDao.getById(entity.id) ?: entity
        val uri = current.finalUri
        if (!uri.isNullOrBlank()) {
            if (permanent) {
                storageExporter.deleteDownloadedFile(uri)
            } else {
                val moved = trashRepository.moveUriToTrash(uri, current.fileName).isSuccess
                if (!moved) {
                    storageExporter.deleteDownloadedFile(uri)
                }
            }
        }
        delete(current)
    }

    suspend fun refreshDownloadLink(
        entity: DownloadEntity,
        newUrl: String,
        newReferer: String?,
        newCookies: String? = null,
        newUserAgent: String? = null,
        newTotalBytes: Long = 0L,
        newTurboMerge: Boolean? = null,
        newConnections: Int? = null,
        newCustomSafTreeUri: String? = null,
        newSourceType: DownloadSourceType? = null
    ) {
        val current = downloadDao.getById(entity.id) ?: entity
        DownloadForegroundService.start(context)
        val existingHeaders: MutableMap<String, String> = current.headersJson?.let {
            runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull()
        }?.toMutableMap() ?: mutableMapOf()
        if (!newReferer.isNullOrBlank()) {
            existingHeaders["Referer"] = newReferer.trim()
        }
        if (!newCookies.isNullOrBlank()) {
            existingHeaders["Cookie"] = newCookies.trim()
        }
        if (!newUserAgent.isNullOrBlank()) {
            existingHeaders["User-Agent"] = newUserAgent.trim()
        }

        notificationManager.clearErrorMarker(current.id)
        notificationManager.dismissProgressNotification(current.id)

        val gid = current.gid
        if (gid == null) {
            multiPartHttpEngine.refreshLinkAndResume(
                id = current.id,
                newUrl = newUrl,
                newHeaders = existingHeaders,
                newTotalBytes = newTotalBytes,
                newConnections = newConnections,
                newTurboMerge = newTurboMerge,
                newCustomSafTreeUri = newCustomSafTreeUri,
                newSourceType = newSourceType
            )
        } else {
            rpcClient.remove(gid)
            downloadDao.deleteById(current.id)
            notificationManager.dismissForDownload(current.id)
            enqueueDirectDownload(
                url = newUrl,
                fileName = current.fileName,
                totalBytes = if (newTotalBytes > 0L) newTotalBytes else current.totalBytes,
                sourceType = newSourceType ?: current.sourceType,
                headers = existingHeaders,
                turboMerge = newTurboMerge ?: current.turboMerge,
                thumbnailUrl = current.thumbnailUrl,
                maxConnections = newConnections ?: current.connections,
                customSafTreeUri = newCustomSafTreeUri ?: current.customSafTreeUri
            )
        }
    }

    suspend fun enqueueQueuedDownload(
        url: String,
        fileName: String,
        totalBytes: Long = 0L,
        sourceType: DownloadSourceType = DownloadSourceType.HTTP,
        headers: Map<String, String> = emptyMap(),
        turboMerge: Boolean = true,
        thumbnailUrl: String? = null,
        maxConnections: Int? = null,
        customSafTreeUri: String? = null,
        scheduledForLater: Boolean = false
    ): String = withContext(Dispatchers.IO) {
        val settings = settingsRepository.settings.first()
        val resolvedConnections = (maxConnections ?: settings.maxConnections).coerceIn(1, 16)
        val id = UUID.randomUUID().toString()
        val effectiveHeaders = if (scheduledForLater) {
            headers + (DownloadScheduleHelper.INTERNAL_SCHEDULED_KEY to "true")
        } else {
            headers
        }
        val serializedHeaders = if (effectiveHeaders.isNotEmpty()) json.encodeToString(effectiveHeaders) else null
        val entity = DownloadEntity(
            id = id,
            gid = null,
            url = url,
            fileName = fileName,
            totalBytes = totalBytes,
            downloadedBytes = 0L,
            speedBytesPerSec = 0L,
            connections = resolvedConnections,
            status = DownloadStatus.QUEUED,
            sourceType = sourceType,
            turboMerge = turboMerge,
            thumbnailUrl = thumbnailUrl,
            headersJson = serializedHeaders,
            customSafTreeUri = customSafTreeUri
        )
        downloadDao.upsert(entity)
        if (scheduledForLater) {
            DownloadScheduleManager.syncAlarm(context, settings)
            if (settings.scheduleEnabled &&
                DownloadScheduleHelper.isWithinWindow(
                    DownloadScheduleHelper.currentMinuteOfDay(),
                    settings.scheduleStartMinuteOfDay,
                    settings.scheduleEndMinuteOfDay
                )
            ) {
                DownloadForegroundService.start(context)
            }
        }
        id
    }

    suspend fun enqueueFromStorageFile(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            val displayName = resolveDisplayName(uri) ?: "storage_file"
            val mimeType = resolver.getType(uri).orEmpty()
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Unable to read selected file")

            val isTorrent = displayName.endsWith(".torrent", ignoreCase = true) ||
                mimeType.equals("application/x-bittorrent", ignoreCase = true)

            if (isTorrent) {
                val settings = settingsRepository.settings.first()
                val id = UUID.randomUUID().toString()
                val stagingDirFile = File(storageExporter.getStagingDir(), "torrent_${id.take(8)}")
                    .apply { mkdirs() }
                val stagingDir = stagingDirFile.absolutePath
                // Cache the .torrent bytes in stagingDir so resume survives temporary SAF URI permission expiry
                val safeTorrentName = displayName
                    .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    .let { if (it.endsWith(".torrent", ignoreCase = true)) it else "$it.torrent" }
                runCatching {
                    File(stagingDirFile, safeTorrentName).writeBytes(bytes)
                }
                val initialEntity = DownloadEntity(
                    id = id,
                    gid = null,
                    url = uri.toString(),
                    fileName = displayName,
                    totalBytes = 0L,
                    connections = settings.maxConnections,
                    status = DownloadStatus.QUEUED,
                    sourceType = DownloadSourceType.TORRENT,
                    turboMerge = settings.turboMergeEnabled,
                    stagingPath = stagingDir
                )
                downloadDao.upsert(initialEntity)

                DownloadForegroundService.start(context)
                multiPathProxy.start()
                torrentNetMergeRelay.start()
                processManager.ensureStarted(settings.maxConnections, settings.torrentSequentialDownload, settings.globalSpeedLimitKbps)

                val proxyUrl = "http://${LocalMultiPathProxy.PROXY_HOST}:${LocalMultiPathProxy.PROXY_PORT}"
                var gid: String? = null
                var lastError: Throwable? = null
                for (attempt in 0 until 12) {
                    val res = rpcClient.addTorrent(
                        torrentBytes = bytes,
                        dir = stagingDir,
                        maxConnections = settings.maxConnections,
                        proxyUrl = proxyUrl,
                        btSequential = settings.torrentSequentialDownload
                    )
                    if (res.isSuccess) {
                        gid = res.getOrThrow()
                        break
                    }
                    lastError = res.exceptionOrNull()
                    delay(250L)
                }
                val resolvedGid = gid ?: throw (lastError ?: IllegalStateException("aria2c RPC unreachable"))
                val latest = downloadDao.getById(id) ?: initialEntity
                downloadDao.upsert(
                    latest.copy(
                        gid = resolvedGid,
                        status = DownloadStatus.ACTIVE,
                        errorMessage = null
                    )
                )
                DownloadForegroundService.start(context)
                notificationManager.requestImmediateRefresh()
                return@withContext Result.success(id)
            }

            val text = bytes.toString(Charsets.UTF_8)
            val isTextList = displayName.endsWith(".txt", ignoreCase = true) ||
                displayName.endsWith(".m3u", ignoreCase = true) ||
                displayName.endsWith(".lst", ignoreCase = true) ||
                text.trimStart().startsWith("http", ignoreCase = true) ||
                text.trimStart().startsWith("magnet:", ignoreCase = true)

            if (!isTextList) {
                error("Unsupported file type: $displayName")
            }

            val urlRegex = Regex("""(https?://\S+|magnet:\?[^\s"'<>]+)""", RegexOption.IGNORE_CASE)
            val urls = urlRegex.findAll(text).map { it.value.trimEnd(',', ';', '"', '\'') }.distinct().toList()
            if (urls.isEmpty()) {
                error("No valid download URLs found in $displayName")
            }

            var firstId: String? = null
            for (foundUrl in urls) {
                val isMagnet = MagnetUtils.isMagnetUri(foundUrl)
                val guessedName = if (isMagnet) {
                    MagnetUtils.extractDisplayName(foundUrl) ?: "magnet_download_${System.currentTimeMillis()}"
                } else {
                    Uri.parse(foundUrl).lastPathSegment?.takeIf { it.isNotBlank() } ?: "download.bin"
                }
                val enqueuedId = enqueueDirectDownload(
                    url = foundUrl,
                    fileName = guessedName,
                    sourceType = if (isMagnet) DownloadSourceType.TORRENT else DownloadSourceType.HTTP
                ).getOrThrow()
                if (firstId == null) firstId = enqueuedId
            }
            Result.success(firstId ?: error("No downloads enqueued"))
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        if (uri.scheme == "file") {
            return uri.lastPathSegment
        }
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull() ?: uri.lastPathSegment
    }

    suspend fun probeTorrentFiles(url: String, timeoutMs: Long = 18_000L): TorrentProbeResult? =
        withContext(Dispatchers.IO) {
            val probeDir = File(storageExporter.getStagingDir(), "probe_${UUID.randomUUID().toString().take(8)}")
                .apply { mkdirs() }
            var initialGid: String? = null
            var payloadGid: String? = null
            try {
                multiPathProxy.start()
                torrentNetMergeRelay.registerExtraTrackers(MagnetUtils.extractTrackers(url))
                torrentNetMergeRelay.start()
                val maxConn = settingsRepository.settings.first().maxConnections
                if (!processManager.ensureStarted(maxConn, globalSpeedLimitKbps = settingsRepository.settings.first().globalSpeedLimitKbps)) return@withContext null

                val proxyUrl = "http://${LocalMultiPathProxy.PROXY_HOST}:${LocalMultiPathProxy.PROXY_PORT}"
                for (attempt in 0 until 12) {
                    val res = rpcClient.addUri(
                        url = url,
                        dir = probeDir.absolutePath,
                        outFileName = null,
                        headers = emptyMap(),
                        maxConnections = maxConn,
                        proxyUrl = proxyUrl,
                        isTorrentOrMagnet = true
                    )
                    if (res.isSuccess) {
                        initialGid = res.getOrThrow()
                        break
                    }
                    delay(250L)
                }
                val rootGid = initialGid ?: return@withContext null
                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < deadline) {
                    val status = rpcClient.tellStatus(rootGid)
                    if (status != null) {
                        if (status.followedBy.isNotEmpty()) {
                            payloadGid = status.followedBy.first()
                            rpcClient.pause(payloadGid)
                            val pStatus = rpcClient.tellStatus(payloadGid)
                            val files = rpcClient.getFiles(payloadGid)
                            if (files.isNotEmpty()) {
                                val total = files.sumOf { it.length }
                                return@withContext TorrentProbeResult(
                                    name = pStatus?.torrentName ?: status.torrentName,
                                    totalBytes = if (total > 0L) total else (pStatus?.totalLength ?: 0L),
                                    files = files
                                )
                            }
                        } else if (!status.isMetadataOnly && status.filesAvailable()) {
                            rpcClient.pause(rootGid)
                            val files = rpcClient.getFiles(rootGid)
                            if (files.isNotEmpty()) {
                                val total = files.sumOf { it.length }
                                return@withContext TorrentProbeResult(
                                    name = status.torrentName,
                                    totalBytes = if (total > 0L) total else status.totalLength,
                                    files = files
                                )
                            }
                        }
                    }
                    delay(300L)
                }
                null
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                null
            } finally {
                initialGid?.let { runCatching { rpcClient.remove(it) } }
                payloadGid?.let { runCatching { rpcClient.remove(it) } }
                runCatching { probeDir.deleteRecursively() }
            }
        }

    private fun Aria2TaskStatus.filesAvailable(): Boolean {
        return filePaths.isNotEmpty() && !filePaths.first().substringAfterLast('/').startsWith("[METADATA]")
    }

    suspend fun getTorrentFiles(gid: String): List<TorrentFileInfo> = rpcClient.getFiles(gid)

    suspend fun updateTorrentSelectedFiles(entity: DownloadEntity, selectedIndices: List<Int>): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val current = downloadDao.getById(entity.id) ?: entity
                val sorted = selectedIndices.distinct().sorted()
                require(sorted.isNotEmpty()) { "Select at least one file" }
                val csv = sorted.joinToString(",")

                val existingMap = current.headersJson?.let {
                    runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull()
                }?.toMutableMap() ?: mutableMapOf()
                existingMap[INTERNAL_SELECT_FILE_KEY] = csv
                val updatedHeadersJson = json.encodeToString(existingMap)

                val gid = current.gid
                var newTotalBytes = current.totalBytes
                if (gid != null) {
                    rpcClient.changeOption(gid, mapOf("select-file" to csv)).getOrThrow()
                    val files = rpcClient.getFiles(gid)
                    val selectedSum = files.filter { it.index in sorted }.sumOf { it.length }
                    if (selectedSum > 0L) {
                        newTotalBytes = selectedSum
                    }
                }
                val latest = downloadDao.getById(current.id) ?: current
                downloadDao.upsert(
                    latest.copy(
                        headersJson = updatedHeadersJson,
                        totalBytes = newTotalBytes
                    )
                )
                Result.success(Unit)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

    fun refreshNormalQueueDispatch() {
        multiPartHttpEngine.triggerQueueDispatch()
    }

    suspend fun applyGlobalSpeedLimit(kbps: Int) = withContext(Dispatchers.IO) {
        val safeKbps = kbps.coerceAtLeast(0)
        multiPartHttpEngine.setGlobalSpeedLimitKbps(safeKbps)
        hlsStreamDownloader.setGlobalSpeedLimitKbps(safeKbps)
        if (processManager.isRunning()) {
            rpcClient.changeGlobalOption(
                mapOf("max-overall-download-limit" to if (safeKbps > 0) "${safeKbps}K" else "0")
            )
        }
    }

    suspend fun pauseAll(): Int = withContext(Dispatchers.IO) {
        val rows = downloadDao.observeAll().first()
        var count = 0
        for (row in rows) {
            when (row.status) {
                DownloadStatus.ACTIVE, DownloadStatus.EXTRACTING -> {
                    if (row.sourceType != DownloadSourceType.SOCIAL_MEDIA) {
                        pause(row)
                        count++
                    }
                }
                DownloadStatus.QUEUED -> {
                    val gid = row.gid
                    if (gid != null) {
                        rpcClient.pause(gid)
                    } else {
                        multiPartHttpEngine.pause(row.id)
                    }
                    val latest = downloadDao.getById(row.id) ?: row
                    if (latest.status == DownloadStatus.QUEUED) {
                        downloadDao.upsert(latest.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L))
                    }
                    count++
                }
                else -> Unit
            }
        }
        if (count > 0) {
            notificationManager.requestImmediateRefresh()
        }
        count
    }

    fun isTransientErrorMessage(errorMessage: String?): Boolean {
        val msg = errorMessage?.lowercase() ?: return false
        if (msg.contains("html page") || msg.contains("http 401") || msg.contains("http 404") ||
            msg.contains("http 410") || msg.contains("http 416") || msg.contains("403")
        ) {
            return msg.contains("token ip mismatch")
        }
        return msg.contains("timeout") ||
            msg.contains("timed out") ||
            msg.contains("reset") ||
            msg.contains("socket") ||
            msg.contains("connect") ||
            msg.contains("unknownhost") ||
            msg.contains("unable to resolve") ||
            msg.contains("network") ||
            msg.contains("eof") ||
            msg.contains("broken pipe") ||
            msg.contains("stream ended early") ||
            msg.contains("http 429") ||
            msg.contains("http 50") ||
            msg.contains("http 52") ||
            msg.contains("http 53") ||
            msg.contains("http 54")
    }

    suspend fun enqueueBatch(items: List<BatchDownloadRequest>): Int = withContext(Dispatchers.IO) {
        val uniqueItems = items
            .filter { it.url.isNotBlank() }
            .distinctBy { Triple(it.url.trim(), it.fileName, it.relativeSubdir) }
        var count = 0
        for (item in uniqueItems) {
            val isTorrent = MagnetUtils.isMagnetUri(item.url) || MagnetUtils.isTorrentUrl(item.url)
            val headers = buildMap {
                if (!item.cookies.isNullOrBlank()) put("Cookie", item.cookies)
                if (!item.userAgent.isNullOrBlank()) put("User-Agent", item.userAgent)
                if (!item.referer.isNullOrBlank()) put("Referer", item.referer)
                if (!item.relativeSubdir.isNullOrBlank()) put(INTERNAL_SUBDIR_KEY, item.relativeSubdir)
            }
            val result = enqueueDirectDownload(
                url = item.url,
                fileName = item.fileName,
                sourceType = if (isTorrent) DownloadSourceType.TORRENT else DownloadSourceType.HTTP,
                headers = headers
            )
            if (result.isSuccess) count++
        }
        count
    }

    suspend fun setTorrentSequential(entity: DownloadEntity, sequential: Boolean): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val current = downloadDao.getById(entity.id) ?: entity
                val existingMap = current.headersJson?.let {
                    runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull()
                }?.toMutableMap() ?: mutableMapOf()
                existingMap[INTERNAL_TORRENT_SEQUENTIAL_KEY] = sequential.toString()
                val updatedHeadersJson = json.encodeToString(existingMap)
                val latest = downloadDao.getById(current.id) ?: current
                downloadDao.upsert(latest.copy(headersJson = updatedHeadersJson))
                val gid = latest.gid
                if (!gid.isNullOrBlank()) {
                    runCatching {
                        rpcClient.changeOption(
                            gid,
                            mapOf("bt-prioritize-piece" to if (sequential) "head=512M" else "head,tail")
                        )
                    }
                }
                Result.success(Unit)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

    suspend fun reconcileStaleDownloads() = withContext(Dispatchers.IO) {
        val activeRows = downloadDao.getActiveOrExtracting()
        if (activeRows.isEmpty()) return@withContext

        val aria2ActiveGids = if (processManager.isRunning()) {
            runCatching { rpcClient.tellActive().map { it.gid }.toSet() }.getOrDefault(emptySet())
        } else {
            emptySet()
        }

        var updatedAny = false
        for (entity in activeRows) {
            val isActuallyRunning = when {
                entity.sourceType == DownloadSourceType.SOCIAL_MEDIA -> false
                entity.gid == null -> multiPartHttpEngine.isSessionActive(entity.id)
                else -> entity.gid in aria2ActiveGids
            }
            if (!isActuallyRunning) {
                downloadDao.upsert(
                    entity.copy(
                        status = DownloadStatus.PAUSED,
                        speedBytesPerSec = 0L
                    )
                )
                updatedAny = true
            }
        }
        if (updatedAny) {
            notificationManager.requestImmediateRefresh()
        }
    }
}

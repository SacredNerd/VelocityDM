package com.velocitydm.engine.aria2

import android.content.Context
import android.net.Network
import com.velocitydm.core.storage.cache.CachedStreamSpan
import com.velocitydm.core.storage.cache.StreamCacheRegistry
import com.velocitydm.core.storage.db.DownloadDao
import com.velocitydm.core.storage.db.DownloadEntity
import com.velocitydm.core.storage.export.StorageExporter
import com.velocitydm.core.storage.model.DownloadStatus
import com.velocitydm.core.storage.prefs.SettingsRepository
import com.velocitydm.engine.netmerge.NetworkMonitor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.SocketFactory

internal interface HttpEngineStorage {
    fun getStagingDir(): File
    suspend fun exportToDestination(
        stagingFile: File,
        displayName: String,
        safTreeUri: String?,
        relativeSubdir: String?
    ): Result<String>
}

internal interface HttpEngineSettings {
    suspend fun maxConcurrentDownloads(): Int
    suspend fun defaultSafTreeUri(): String?
    suspend fun globalSpeedLimitKbps(): Int = 0
    suspend fun autoRetryEnabled(): Boolean = true
}

/**
 * Lightweight sliding-window byte limiter shared across active HTTP part threads.
 */
internal class SharedBandwidthLimiter {
    @Volatile
    private var limitBytesPerSec: Long = 0L

    fun currentLimitBytesPerSec(): Long = limitBytesPerSec
    private val lock = Any()
    private var windowStartNs: Long = System.nanoTime()
    private var windowBytes: Long = 0L

    fun setLimitKbps(kbps: Int) {
        val next = if (kbps <= 0) 0L else kbps.toLong() * 1024L
        synchronized(lock) {
            if (limitBytesPerSec != next) {
                limitBytesPerSec = next
                windowStartNs = System.nanoTime()
                windowBytes = 0L
            }
        }
    }

    suspend fun acquire(bytes: Int) {
        if (bytes <= 0) return
        val cap = limitBytesPerSec
        if (cap <= 0L) return
        val windowBytesCap = (cap / 5L).coerceAtLeast(16 * 1024L) // 200ms slice
        val windowNs = 200_000_000L
        while (true) {
            val sleepMs: Long
            synchronized(lock) {
                val activeCap = limitBytesPerSec
                if (activeCap <= 0L) return
                val now = System.nanoTime()
                val elapsed = now - windowStartNs
                if (elapsed >= windowNs) {
                    windowStartNs = now
                    windowBytes = bytes.toLong()
                    return
                }
                if (windowBytes + bytes <= windowBytesCap) {
                    windowBytes += bytes
                    return
                }
                sleepMs = ((windowNs - elapsed) / 1_000_000L).coerceIn(5L, 200L)
            }
            delay(sleepMs)
        }
    }
}

internal interface HttpEngineNetwork {
    fun startMonitoring()
    val wifiNetwork: Network?
    val cellularNetwork: Network?
    fun isCellularCapReached(): Boolean
    fun isDefaultTransportCellular(): Boolean = false
    fun recordBytes(isCellular: Boolean, bytes: Long)
}

internal interface HttpEngineNotifications {
    fun startForegroundService()
    fun requestImmediateRefresh()
    fun dismissProgressNotification(downloadId: String)
    fun dismissForDownload(downloadId: String)
    fun showCompletedNotification(entity: DownloadEntity)
    fun showErrorNotification(entity: DownloadEntity)
}

@Singleton
class MultiPartHttpEngine internal constructor(
    private val downloadDao: DownloadDao,
    private val storage: HttpEngineStorage,
    private val settings: HttpEngineSettings,
    private val network: HttpEngineNetwork,
    private val notifications: HttpEngineNotifications
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        downloadDao: DownloadDao,
        storageExporter: StorageExporter,
        settingsRepository: SettingsRepository,
        networkMonitor: NetworkMonitor,
        notificationManager: DownloadNotificationManager
    ) : this(
        downloadDao = downloadDao,
        storage = object : HttpEngineStorage {
            override fun getStagingDir(): File = storageExporter.getStagingDir()
            override suspend fun exportToDestination(
                stagingFile: File,
                displayName: String,
                safTreeUri: String?,
                relativeSubdir: String?
            ): Result<String> = storageExporter.exportToDestination(
                stagingFile = stagingFile,
                displayName = displayName,
                safTreeUri = safTreeUri,
                relativeSubdir = relativeSubdir
            )
        },
        settings = object : HttpEngineSettings {
            override suspend fun maxConcurrentDownloads(): Int =
                settingsRepository.settings.first().maxConcurrentDownloads
            override suspend fun defaultSafTreeUri(): String? =
                settingsRepository.settings.first().safTreeUri
            override suspend fun globalSpeedLimitKbps(): Int =
                settingsRepository.settings.first().globalSpeedLimitKbps
            override suspend fun autoRetryEnabled(): Boolean =
                settingsRepository.settings.first().autoRetryEnabled
        },
        network = object : HttpEngineNetwork {
            override fun startMonitoring() = networkMonitor.startMonitoring()
            override val wifiNetwork: Network? get() = networkMonitor.wifiNetwork
            override val cellularNetwork: Network? get() = networkMonitor.cellularNetwork
            override fun isCellularCapReached(): Boolean = networkMonitor.isCellularCapReached()
            override fun isDefaultTransportCellular(): Boolean = networkMonitor.isDefaultTransportCellular()
            override fun recordBytes(isCellular: Boolean, bytes: Long) =
                networkMonitor.recordBytes(isCellular, bytes)
        },
        notifications = object : HttpEngineNotifications {
            override fun startForegroundService() = DownloadForegroundService.start(context)
            override fun requestImmediateRefresh() = notificationManager.requestImmediateRefresh()
            override fun dismissProgressNotification(downloadId: String) =
                notificationManager.dismissProgressNotification(downloadId)
            override fun dismissForDownload(downloadId: String) =
                notificationManager.dismissForDownload(downloadId)
            override fun showCompletedNotification(entity: DownloadEntity) =
                notificationManager.showCompletedNotification(entity)
            override fun showErrorNotification(entity: DownloadEntity) =
                notificationManager.showErrorNotification(entity)
        }
    )

    companion object {
        private const val MIN_MULTIPART_BYTES = 1024L * 1024L // 1 MB
        internal const val MIN_STEAL_REMAINING_BYTES = 512L * 1024L // 512 KB
        internal const val MIN_SLOW_TAIL_STEAL_REMAINING_BYTES = 96L * 1024L // 96 KB
        private const val PROGRESS_INTERVAL_MS = 300L
        private const val BUFFER_SIZE = 64 * 1024
        private const val CONNECT_TIMEOUT_MS = 12_000
        private const val MAX_PART_RETRIES = 6
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private fun sanitizeHeaderValue(raw: String): String {
            val sb = StringBuilder(raw.length)
            for (ch in raw) {
                if (ch == '\t' || (ch in '\u0020'..'\u007E')) {
                    sb.append(ch)
                }
            }
            return sb.toString().trim()
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeSessions = ConcurrentHashMap<String, DownloadSession>()
    private val activeCalls = ConcurrentHashMap<String, MutableSet<Call>>()
    private val stateMutexes = ConcurrentHashMap<String, Mutex>()
    private val probingIds = ConcurrentHashMap.newKeySet<String>()
    private val runningNormalIds = ConcurrentHashMap.newKeySet<String>()
    private val cancelledIds = ConcurrentHashMap.newKeySet<String>()
    private val pausedIds = ConcurrentHashMap.newKeySet<String>()
    private val queueMutex = Mutex()
    private val pendingNormalQueue = ArrayDeque<PendingNormalTask>()
    private val pendingQueueCount = AtomicInteger(0)
    private val bandwidthLimiter = SharedBandwidthLimiter()

    fun setGlobalSpeedLimitKbps(kbps: Int) {
        bandwidthLimiter.setLimitKbps(kbps)
    }

    private class RangeIgnoredException(message: String) : IOException(message)
    private class RangeMismatchException(message: String) : IOException(message)
    private class InterfaceSwitchIoException(val targetTag: Char, message: String) : IOException(message)

    private data class ContentRangeHeader(
        val start: Long,
        val end: Long,
        val total: Long?
    )

    private data class PendingNormalTask(
        val id: String,
        val headers: Map<String, String>,
        val maxConnections: Int
    )

    private val baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(okhttp3.ConnectionPool(64, 2, TimeUnit.MINUTES))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
    private val boundSocketFactories = ConcurrentHashMap<Pair<Long, Int>, NetworkBoundSocketFactory>()
    private val boundDnsResolvers = ConcurrentHashMap<Pair<Long, Int>, NetworkBoundDns>()

    data class ProbeResult(
        val resolvedUrl: String,
        val totalBytes: Long,
        val acceptsRanges: Boolean,
        val supportsSingleStream: Boolean,
        val httpCode: Int,
        val resolvedHeaders: Map<String, String>,
        val errorMessage: String? = null
    )

    @Serializable
    private data class PersistedPart(
        val index: Int,
        val start: Long,
        val end: Long,
        val downloaded: Long,
        val networkTag: String
    )

    @Serializable
    private data class PersistedMetadata(
        val id: String,
        val url: String,
        val fileName: String,
        val totalBytes: Long,
        val acceptsRanges: Boolean = true,
        val turboMerge: Boolean,
        val stagingPath: String,
        val parts: List<PersistedPart>
    )

    private class PartState(
        val index: Int,
        val start: Long,
        end: Long,
        initialDownloaded: Long,
        @Volatile var networkTag: Char
    ) {
        val rangeLock = Any()
        val isUnbounded: Boolean = end < 0L
        @Volatile
        var end: Long = end
            private set
        @Volatile
        var activeSpeedBps: Long = 0L
        val length: Long
            get() = if (end >= start) end - start + 1L else -1L
        val downloaded = AtomicLong(
            if (end >= start) initialDownloaded.coerceIn(0L, end - start + 1L)
            else initialDownloaded.coerceAtLeast(0L)
        )

        fun remainingBytes(): Long {
            if (isUnbounded) return Long.MAX_VALUE
            return (end - (start + downloaded.get()) + 1L).coerceAtLeast(0L)
        }

        fun shrinkEnd(newEnd: Long) {
            end = newEnd
        }
    }

    private class DownloadSession(
        val id: String,
        val url: String,
        val fileName: String,
        val totalBytes: Long,
        @Volatile var acceptsRanges: Boolean,
        val turboMerge: Boolean,
        val stagingFile: File,
        val metaFile: File,
        initialParts: List<PartState>,
        val cookieJar: SessionCookieJar,
        maxWorkers: Int = initialParts.size.coerceIn(1, 16)
    ) {
        val workerCount: Int = maxWorkers.coerceIn(1, 16)
        val parts = CopyOnWriteArrayList<PartState>(initialParts)
        val pendingWorkQueue = java.util.concurrent.ConcurrentLinkedQueue<PartState>(
            initialParts.filter { it.isUnbounded || it.remainingBytes() > 0L }
        )
        val partsLock = Any()
        val metaLock = Any()
        val wifiBytes = AtomicLong(0L)
        val cellBytes = AtomicLong(0L)
        @Volatile var wifiBytesPerSec: Long = 0L
        @Volatile var cellBytesPerSec: Long = 0L
        @Volatile var fallbackSinglePart: PartState? = null

        fun currentParts(): List<PartState> = fallbackSinglePart?.let { listOf(it) } ?: parts.toList()
    }

    /**
     * Probes the URL and starts either a simultaneous fixed-N-part download (when byte-ranges are
     * supported) or a 1-part single-stream download (when the server returns 200 OK without Range).
     * Returns `true` if handled (or failed with an explicit HTTP error recorded in Room), or `false`
     * only if caller should fall back to aria2c.
     */
    suspend fun enqueue(
        entity: DownloadEntity,
        headers: Map<String, String>,
        maxConnections: Int
    ): Boolean = withContext(Dispatchers.IO) {
        if (entity.sourceType == com.velocitydm.core.storage.model.DownloadSourceType.TORRENT ||
            MagnetUtils.isMagnetUri(entity.url) ||
            MagnetUtils.isTorrentUrl(entity.url)
        ) {
            return@withContext false
        }
        cancelledIds.remove(entity.id)
        pausedIds.remove(entity.id)
        val concurrentLimit = settings.maxConcurrentDownloads().coerceIn(1, 10)
        val shouldQueue = queueMutex.withLock {
            pendingNormalQueue.removeAll { it.id == entity.id }
            val result = if (runningNormalIds.size >= concurrentLimit && !runningNormalIds.contains(entity.id)) {
                pendingNormalQueue.addLast(PendingNormalTask(entity.id, headers, maxConnections))
                true
            } else {
                runningNormalIds.add(entity.id)
                false
            }
            pendingQueueCount.set(pendingNormalQueue.size)
            result
        }
        if (shouldQueue) {
            downloadDao.upsert(
                entity.copy(
                    status = DownloadStatus.QUEUED,
                    speedBytesPerSec = 0L,
                    errorMessage = null
                )
            )
            notifications.startForegroundService()
            notifications.requestImmediateRefresh()
            return@withContext true
        }
        return@withContext startNormalDownload(entity, headers, maxConnections)
    }

    private suspend fun startNormalDownload(
        entity: DownloadEntity,
        headers: Map<String, String>,
        maxConnections: Int
    ): Boolean {
        probingIds.add(entity.id)
        var handedOffToSession = false
        try {
            if (cancelledIds.contains(entity.id) || pausedIds.contains(entity.id)) {
                return true
            }
            network.startMonitoring()

            val cookieJar = SessionCookieJar()
            val normalizedHeaders = withDefaultUserAgent(sanitizeHeaders(headers))
            normalizedHeaders.entries
                .firstOrNull { it.key.equals("Cookie", ignoreCase = true) }
                ?.value
                ?.takeIf { it.isNotBlank() }
                ?.let { cookieJar.seedHeader(entity.url, it) }
            val probeHeaders = normalizedHeaders.filterKeys { !it.equals("Cookie", ignoreCase = true) }
            bandwidthLimiter.setLimitKbps(settings.globalSpeedLimitKbps())
            val allowAutoRetry = settings.autoRetryEnabled()
            var probe = probeUrl(entity.id, entity.url, probeHeaders, cookieJar, entity.fileName)
            var probeAttempt = 0
            while (!probe.acceptsRanges &&
                !probe.supportsSingleStream &&
                allowAutoRetry &&
                probeAttempt < 3 &&
                isTransientProbeFailure(probe) &&
                !cancelledIds.contains(entity.id) &&
                !pausedIds.contains(entity.id)
            ) {
                probeAttempt++
                delay(2_000L shl (probeAttempt - 1))
                probe = probeUrl(entity.id, entity.url, probeHeaders, cookieJar, entity.fileName)
            }

            if (cancelledIds.contains(entity.id) || pausedIds.contains(entity.id)) {
                return true
            }

            if (!probe.acceptsRanges && !probe.supportsSingleStream) {
                val message = probe.errorMessage ?: if (probe.httpCode > 0) {
                    "HTTP ${probe.httpCode} — may require Referer/Cookie from browser"
                } else {
                    "Failed to probe HTTP URL"
                }
                var failedEntity: DownloadEntity? = null
                stateMutexFor(entity.id).withLock {
                    if (!cancelledIds.contains(entity.id) && !pausedIds.contains(entity.id)) {
                        val latest = downloadDao.getById(entity.id) ?: entity
                        failedEntity = latest.copy(
                            status = DownloadStatus.ERROR,
                            speedBytesPerSec = 0L,
                            errorMessage = message
                        )
                        downloadDao.upsert(failedEntity!!)
                    }
                }
                failedEntity?.let { notifications.showErrorNotification(it) }
                notifications.requestImmediateRefresh()
                return true
            }

            val partCount = if (probe.acceptsRanges && probe.totalBytes >= MIN_MULTIPART_BYTES) {
                maxConnections.coerceIn(1, 16)
            } else {
                1
            }

            val latestEntity = downloadDao.getById(entity.id) ?: entity
            if (latestEntity.turboMerge &&
                network.wifiNetwork != null &&
                network.cellularNetwork == null &&
                !network.isCellularCapReached()
            ) {
                val cellDeadline = System.currentTimeMillis() + 250L
                while (network.cellularNetwork == null &&
                    System.currentTimeMillis() < cellDeadline &&
                    !cancelledIds.contains(entity.id) &&
                    !pausedIds.contains(entity.id)
                ) {
                    delay(40L)
                }
            }
            val parts = if (probe.acceptsRanges && probe.totalBytes > 0L) {
                buildFixedParts(
                    totalBytes = probe.totalBytes,
                    partCount = partCount,
                    turboMerge = latestEntity.turboMerge
                )
            } else {
                buildSingleStreamPart(
                    totalBytes = probe.totalBytes,
                    turboMerge = latestEntity.turboMerge
                )
            }

            val stagingDir = storage.getStagingDir()
            val stagingFile = File(stagingDir, "${latestEntity.id}_${sanitizeFileName(latestEntity.fileName)}")
            val metaFile = File(stagingDir, "${latestEntity.id}.meta.json")

            RandomAccessFile(stagingFile, "rw").use { raf ->
                if (probe.totalBytes > 0L) {
                    raf.setLength(probe.totalBytes)
                } else {
                    raf.setLength(0L)
                }
            }

            val seededBytes = if (probe.totalBytes > 0L) {
                seedPartsFromCache(
                    candidateUrls = listOf(latestEntity.url, probe.resolvedUrl),
                    totalBytes = probe.totalBytes,
                    acceptsRanges = probe.acceptsRanges,
                    parts = parts,
                    stagingFile = stagingFile
                )
            } else {
                0L
            }

            val session = DownloadSession(
                id = latestEntity.id,
                url = probe.resolvedUrl,
                fileName = latestEntity.fileName,
                totalBytes = probe.totalBytes.coerceAtLeast(0L),
                acceptsRanges = probe.acceptsRanges,
                turboMerge = latestEntity.turboMerge,
                stagingFile = stagingFile,
                metaFile = metaFile,
                initialParts = parts,
                cookieJar = cookieJar,
                maxWorkers = partCount
            )

            val persistedHeaders = buildMap {
                latestEntity.headersJson?.let { raw ->
                    runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrNull()
                }?.filterKeys { it.startsWith("__") }?.let { putAll(it) }
                normalizedHeaders.entries
                    .firstOrNull { it.key.equals("Cookie", ignoreCase = true) }
                    ?.let { put("Cookie", it.value) }
                putAll(probe.resolvedHeaders)
            }
            val serializedHeaders = if (persistedHeaders.isNotEmpty()) {
                json.encodeToString(persistedHeaders)
            } else {
                latestEntity.headersJson
            }

            stateMutexFor(session.id).withLock {
                if (cancelledIds.contains(session.id) || pausedIds.contains(session.id)) {
                    return true
                }
                val current = downloadDao.getById(session.id) ?: return true
                persistMetadata(session)
                val activeEntity = current.copy(
                    totalBytes = probe.totalBytes.coerceAtLeast(0L),
                    downloadedBytes = seededBytes,
                    speedBytesPerSec = 0L,
                    connections = session.workerCount,
                    partsProgress = formatPartsProgress(parts),
                    status = DownloadStatus.ACTIVE,
                    headersJson = serializedHeaders,
                    stagingPath = stagingFile.absolutePath,
                    errorMessage = null
                )
                activeSessions[session.id] = session
                downloadDao.upsert(activeEntity)
                launchSession(activeEntity, probe.resolvedHeaders, session)
                notifications.requestImmediateRefresh()
                handedOffToSession = true
            }
            return true
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            var failedEntity: DownloadEntity? = null
            stateMutexFor(entity.id).withLock {
                if (!cancelledIds.contains(entity.id) && !pausedIds.contains(entity.id)) {
                    val latest = downloadDao.getById(entity.id)
                    if (latest != null && latest.status != DownloadStatus.COMPLETED) {
                        failedEntity = latest.copy(
                            status = DownloadStatus.ERROR,
                            speedBytesPerSec = 0L,
                            errorMessage = t.message?.takeIf { it.isNotBlank() } ?: "Failed to start download"
                        )
                        downloadDao.upsert(failedEntity!!)
                    }
                }
            }
            failedEntity?.let { notifications.showErrorNotification(it) }
            notifications.requestImmediateRefresh()
            return true
        } finally {
            probingIds.remove(entity.id)
            if (!handedOffToSession) {
                releaseNormalSlot(entity.id)
            }
        }
    }

    fun hasPendingWork(): Boolean =
        runningNormalIds.isNotEmpty() || pendingQueueCount.get() > 0 || probingIds.isNotEmpty() || activeSessions.isNotEmpty() || activeJobs.values.any { it.isActive }

    fun isSessionActive(id: String): Boolean =
        probingIds.contains(id) || activeSessions.containsKey(id) || activeJobs[id]?.isActive == true

    fun triggerQueueDispatch() {
        scope.launch { scheduleNextFromQueue() }
    }

    private fun releaseNormalSlot(id: String) {
        runningNormalIds.remove(id)
        scope.launch { scheduleNextFromQueue() }
    }

    private suspend fun scheduleNextFromQueue() {
        val toLaunch = mutableListOf<Pair<DownloadEntity, PendingNormalTask>>()
        val limit = settings.maxConcurrentDownloads().coerceIn(1, 10)
        queueMutex.withLock {
            while (runningNormalIds.size < limit && pendingNormalQueue.isNotEmpty()) {
                val next = pendingNormalQueue.removeFirst()
                val entity = downloadDao.getById(next.id)
                if (entity != null && entity.status == DownloadStatus.QUEUED && !cancelledIds.contains(next.id) && !pausedIds.contains(next.id)) {
                    runningNormalIds.add(next.id)
                    toLaunch.add(entity to next)
                }
            }
            pendingQueueCount.set(pendingNormalQueue.size)
        }
        for ((entity, task) in toLaunch) {
            scope.launch {
                val cleanHeaders = task.headers.filterKeys { !it.startsWith("__") }
                startNormalDownload(entity, cleanHeaders, task.maxConnections)
            }
        }
    }

    suspend fun pause(id: String) = withContext(Dispatchers.IO) {
        pausedIds.add(id)
        queueMutex.withLock {
            pendingNormalQueue.removeAll { it.id == id }
            pendingQueueCount.set(pendingNormalQueue.size)
        }
        val session = activeSessions[id]
        cancelActiveCalls(id)
        val existingJob = activeJobs.remove(id)
        existingJob?.cancelAndJoin()
        activeSessions.remove(id)
        releaseNormalSlot(id)
        stateMutexFor(id).withLock {
            if (session != null) {
                persistMetadata(session)
            }
            val current = downloadDao.getById(id) ?: return@withLock
            if (current.status == DownloadStatus.COMPLETED) return@withLock
            val activeParts = session?.currentParts()
            val downloaded = activeParts?.sumOf { it.downloaded.get() } ?: current.downloadedBytes
            val partsProgress = activeParts?.let { formatPartsProgress(it) } ?: current.partsProgress
            downloadDao.upsert(
                current.copy(
                    status = DownloadStatus.PAUSED,
                    downloadedBytes = downloaded,
                    speedBytesPerSec = 0L,
                    partsProgress = partsProgress
                )
            )
        }
        notifications.requestImmediateRefresh()
    }

    suspend fun resume(id: String): Boolean = withContext(Dispatchers.IO) {
        val entity = downloadDao.getById(id) ?: return@withContext false
        if (entity.status == DownloadStatus.COMPLETED) return@withContext false
        if (entity.sourceType == com.velocitydm.core.storage.model.DownloadSourceType.TORRENT ||
            MagnetUtils.isMagnetUri(entity.url) ||
            MagnetUtils.isTorrentUrl(entity.url)
        ) {
            return@withContext false
        }
        if (activeJobs[id]?.isActive == true) {
            return@withContext true
        }

        cancelledIds.remove(id)
        pausedIds.remove(id)

        val concurrentLimit = settings.maxConcurrentDownloads().coerceIn(1, 10)
        val storedHeaders: Map<String, String> = entity.headersJson?.let {
            runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull()
        } ?: emptyMap()
        val cleanHeaders = withDefaultUserAgent(sanitizeHeaders(storedHeaders.filterKeys { !it.startsWith("__") }))

        val shouldQueue = queueMutex.withLock {
            pendingNormalQueue.removeAll { it.id == id }
            val result = if (runningNormalIds.size >= concurrentLimit && !runningNormalIds.contains(id)) {
                pendingNormalQueue.addLast(PendingNormalTask(id, cleanHeaders, entity.connections))
                true
            } else {
                runningNormalIds.add(id)
                false
            }
            pendingQueueCount.set(pendingNormalQueue.size)
            result
        }
        if (shouldQueue) {
            downloadDao.upsert(
                entity.copy(
                    status = DownloadStatus.QUEUED,
                    speedBytesPerSec = 0L,
                    errorMessage = null
                )
            )
            notifications.startForegroundService()
            notifications.requestImmediateRefresh()
            return@withContext true
        }

        probingIds.add(id)
        var handedOffToSession = false
        try {
            network.startMonitoring()
            notifications.dismissProgressNotification(id)

            val stagingDir = storage.getStagingDir()
            val metaFile = File(stagingDir, "${id}.meta.json")

            if (metaFile.exists()) {
                val metadata = runCatching {
                    json.decodeFromString<PersistedMetadata>(metaFile.readText())
                }.getOrNull()

                if (metadata != null && metadata.acceptsRanges) {
                    val stagingFile = File(metadata.stagingPath)
                    if (stagingFile.exists()) {
                        val parts = metadata.parts.map { p ->
                            PartState(
                                index = p.index,
                                start = p.start,
                                end = p.end,
                                initialDownloaded = p.downloaded,
                                networkTag = p.networkTag.firstOrNull() ?: 'D'
                            )
                        }
                        if (parts.isNotEmpty()) {
                            val latestEntity = downloadDao.getById(id) ?: return@withContext false
                            if (latestEntity.turboMerge &&
                                network.wifiNetwork != null &&
                                network.cellularNetwork == null &&
                                !network.isCellularCapReached()
                            ) {
                                val cellDeadline = System.currentTimeMillis() + 900L
                                while (network.cellularNetwork == null &&
                                    System.currentTimeMillis() < cellDeadline &&
                                    !cancelledIds.contains(id) &&
                                    !pausedIds.contains(id)
                                ) {
                                    delay(60L)
                                }
                            }
                            assignNetworkTags(parts, latestEntity.turboMerge)

                            val cookieJar = SessionCookieJar()
                            cleanHeaders.entries
                                .firstOrNull { it.key.equals("Cookie", ignoreCase = true) }
                                ?.value
                                ?.takeIf { it.isNotBlank() }
                                ?.let { cookieJar.seedHeader(latestEntity.url, it) }

                            val session = DownloadSession(
                                id = id,
                                url = metadata.url,
                                fileName = latestEntity.fileName,
                                totalBytes = metadata.totalBytes,
                                acceptsRanges = true,
                                turboMerge = latestEntity.turboMerge,
                                stagingFile = stagingFile,
                                metaFile = metaFile,
                                initialParts = parts,
                                cookieJar = cookieJar,
                                maxWorkers = latestEntity.connections.coerceIn(1, 16)
                            )

                            stateMutexFor(session.id).withLock {
                                if (cancelledIds.contains(id) || pausedIds.contains(id)) {
                                    return@withContext true
                                }
                                val resumedEntity = latestEntity.copy(
                                    totalBytes = metadata.totalBytes,
                                    downloadedBytes = parts.sumOf { it.downloaded.get() },
                                    speedBytesPerSec = 0L,
                                    connections = session.workerCount,
                                    partsProgress = formatPartsProgress(parts),
                                    status = DownloadStatus.ACTIVE,
                                    stagingPath = stagingFile.absolutePath,
                                    errorMessage = null
                                )
                                activeSessions[session.id] = session
                                downloadDao.upsert(resumedEntity)
                                launchSession(resumedEntity, cleanHeaders, session)
                                handedOffToSession = true
                            }
                            return@withContext true
                        }
                    }
                }
            }

            handedOffToSession = true
            startNormalDownload(entity, cleanHeaders, entity.connections)
        } finally {
            probingIds.remove(id)
            if (!handedOffToSession) {
                releaseNormalSlot(id)
            }
        }
    }

    suspend fun cancel(id: String) = withContext(Dispatchers.IO) {
        cancelledIds.add(id)
        pausedIds.remove(id)
        queueMutex.withLock {
            pendingNormalQueue.removeAll { it.id == id }
            pendingQueueCount.set(pendingNormalQueue.size)
        }
        cancelActiveCalls(id)
        activeJobs.remove(id)?.cancelAndJoin()
        val session = activeSessions.remove(id)
        releaseNormalSlot(id)
        stateMutexFor(id).withLock {
            val stagingDir = storage.getStagingDir()
            val metaFile = session?.metaFile ?: File(stagingDir, "${id}.meta.json")
            runCatching { metaFile.delete() }
            runCatching { File(metaFile.parentFile, "${metaFile.name}.tmp").delete() }

            val entity = downloadDao.getById(id)
            val stagingFile = session?.stagingFile
                ?: entity?.stagingPath?.let { File(it) }
                ?: entity?.let { File(stagingDir, "${id}_${sanitizeFileName(it.fileName)}") }
            runCatching { stagingFile?.delete() }

            downloadDao.deleteById(id)
            notifications.dismissForDownload(id)
        }
    }

    suspend fun refreshLinkAndResume(
        id: String,
        newUrl: String,
        newHeaders: Map<String, String>,
        newTotalBytes: Long = 0L,
        newConnections: Int? = null,
        newTurboMerge: Boolean? = null,
        newCustomSafTreeUri: String? = null,
        newSourceType: com.velocitydm.core.storage.model.DownloadSourceType? = null
    ): Boolean = withContext(Dispatchers.IO) {
        cancelledIds.remove(id)
        pausedIds.remove(id)
        cancelActiveCalls(id)
        activeJobs.remove(id)?.cancelAndJoin()
        activeSessions.remove(id)
        releaseNormalSlot(id)

        val entity = downloadDao.getById(id) ?: return@withContext false
        val mergedHeaders = withDefaultUserAgent(sanitizeHeaders(newHeaders))
        val serializedHeaders = if (mergedHeaders.isNotEmpty()) {
            json.encodeToString(mergedHeaders)
        } else {
            entity.headersJson
        }
        val effectiveConnections = (newConnections ?: entity.connections).coerceIn(1, 16)
        val effectiveTurboMerge = newTurboMerge ?: entity.turboMerge
        val effectiveSafUri = newCustomSafTreeUri ?: entity.customSafTreeUri
        val effectiveSourceType = newSourceType ?: entity.sourceType
        val effectiveTotalBytes = if (newTotalBytes > 0L) newTotalBytes else entity.totalBytes

        val needsFreshStart = entity.status == DownloadStatus.COMPLETED ||
            isWebpageErrorMessage(entity.errorMessage) ||
            entity.downloadedBytes <= 0L

        val stagingDir = storage.getStagingDir()
        val metaFile = File(stagingDir, "${id}.meta.json")
        if (!needsFreshStart && metaFile.exists()) {
            val metadata = runCatching {
                json.decodeFromString<PersistedMetadata>(metaFile.readText())
            }.getOrNull()
            val stagingFile = metadata?.let { File(it.stagingPath) }
            val sizeCompatible = metadata != null &&
                (newTotalBytes <= 0L || metadata.totalBytes <= 0L || metadata.totalBytes == newTotalBytes)
            if (sizeCompatible && metadata.acceptsRanges && stagingFile != null && stagingFile.exists()) {
                runCatching {
                    writeMetadataAtomically(metaFile, metadata.copy(url = newUrl))
                }
                downloadDao.upsert(
                    entity.copy(
                        url = newUrl,
                        totalBytes = effectiveTotalBytes,
                        connections = effectiveConnections,
                        turboMerge = effectiveTurboMerge,
                        customSafTreeUri = effectiveSafUri,
                        sourceType = effectiveSourceType,
                        headersJson = serializedHeaders,
                        errorMessage = null
                    )
                )
                return@withContext resume(id)
            }
        }

        // Remove stale staging/metadata before restarting a failed webpage or replaced download.
        runCatching { metaFile.delete() }
        runCatching { File(metaFile.parentFile, "${metaFile.name}.tmp").delete() }
        val staleStaging = entity.stagingPath?.let { File(it) }
            ?: File(stagingDir, "${id}_${sanitizeFileName(entity.fileName)}")
        runCatching { staleStaging.delete() }

        val updated = entity.copy(
            url = newUrl,
            totalBytes = effectiveTotalBytes,
            downloadedBytes = 0L,
            speedBytesPerSec = 0L,
            connections = effectiveConnections,
            partsProgress = null,
            status = DownloadStatus.QUEUED,
            sourceType = effectiveSourceType,
            turboMerge = effectiveTurboMerge,
            headersJson = serializedHeaders,
            finalUri = null,
            stagingPath = null,
            customSafTreeUri = effectiveSafUri,
            errorMessage = null
        )
        downloadDao.upsert(updated)
        enqueue(updated, mergedHeaders, effectiveConnections)
    }

    private fun seedPartsFromCache(
        candidateUrls: List<String>,
        totalBytes: Long,
        acceptsRanges: Boolean,
        parts: List<PartState>,
        stagingFile: File
    ): Long {
        val spans = StreamCacheRegistry.lookupSpans(candidateUrls)
            .filter { it.length > 0L && it.streamOffset < totalBytes }
            .sortedBy { it.streamOffset }
        if (spans.isEmpty() || totalBytes <= 0L) return 0L

        if (!acceptsRanges) {
            // Only reuse cache on non-Range servers when 100% of [0 .. totalBytes) is cached contiguously
            var covered = 0L
            for (span in spans) {
                if (span.streamOffset > covered) break
                val spanEnd = (span.streamOffset + span.length).coerceAtMost(totalBytes)
                if (spanEnd > covered) covered = spanEnd
                if (covered >= totalBytes) break
            }
            if (covered < totalBytes) return 0L
        }

        val copyBuf = ByteArray(BUFFER_SIZE)
        runCatching {
            RandomAccessFile(stagingFile, "rw").use { dstRaf ->
                val dstChannel = dstRaf.channel
                for (part in parts) {
                    val partEnd = if (part.end >= 0L) part.end else totalBytes - 1L
                    var cursor = part.start + part.downloaded.get()
                    while (cursor <= partEnd) {
                        val span = spans.firstOrNull {
                            it.streamOffset <= cursor && cursor < it.streamOffset + it.length
                        } ?: break

                        val srcFile = File(span.cacheFilePath)
                        if (!srcFile.exists() || !srcFile.isFile) break

                        val relOffset = cursor - span.streamOffset
                        val inFileOffset = span.fileOffset + relOffset
                        val availInSpan = span.length - relOffset
                        val remInPart = partEnd - cursor + 1L
                        val targetCopy = minOf(availInSpan, remInPart)
                        if (targetCopy <= 0L) break

                        var copiedThisSpan = 0L
                        val ok = runCatching {
                            RandomAccessFile(srcFile, "r").use { srcRaf ->
                                srcRaf.seek(inFileOffset)
                                while (copiedThisSpan < targetCopy) {
                                    val chunkLen = minOf(copyBuf.size.toLong(), targetCopy - copiedThisSpan).toInt()
                                    val n = srcRaf.read(copyBuf, 0, chunkLen)
                                    if (n <= 0) break
                                    val bb = ByteBuffer.wrap(copyBuf, 0, n)
                                    var written = 0
                                    while (bb.hasRemaining()) {
                                        written += dstChannel.write(bb, cursor + copiedThisSpan + written)
                                    }
                                    copiedThisSpan += n
                                }
                            }
                            copiedThisSpan == targetCopy
                        }.getOrDefault(false)

                        if (!ok) break
                        part.downloaded.addAndGet(copiedThisSpan)
                        cursor += copiedThisSpan
                    }
                }
                dstChannel.force(true)
            }
        }
        return parts.sumOf { it.downloaded.get() }
    }

    private fun launchSession(
        initialEntity: DownloadEntity,
        headers: Map<String, String>,
        session: DownloadSession
    ) {
        cancelledIds.remove(session.id)
        pausedIds.remove(session.id)
        activeJobs.remove(session.id)?.cancel()
        activeSessions[session.id] = session

        val job = scope.launch(start = CoroutineStart.LAZY) {
            var raf: RandomAccessFile? = null
            var channel: FileChannel? = null
            var reporterJob: Job? = null
            val selfJob = currentCoroutineContext()[Job]

            try {
                raf = RandomAccessFile(session.stagingFile, "rw")
                channel = raf.channel

                var lastBytes = session.currentParts().sumOf { it.downloaded.get() }
                var lastTickMs = System.currentTimeMillis()

                reporterJob = launch {
                    var lastBytes = session.currentParts().sumOf { it.downloaded.get() }
                    var lastWifiBytes = session.wifiBytes.get()
                    var lastCellBytes = session.cellBytes.get()
                    var lastTickMs = System.currentTimeMillis()
                    var tickCount = 0

                    while (isActive) {
                        delay(PROGRESS_INTERVAL_MS)
                        tickCount++
                        bandwidthLimiter.setLimitKbps(settings.globalSpeedLimitKbps())
                        val now = System.currentTimeMillis()
                        val partsSnapshot = session.currentParts()
                        val currentBytes = partsSnapshot.sumOf { it.downloaded.get() }
                        val elapsedMs = (now - lastTickMs).coerceAtLeast(1L)
                        val delta = (currentBytes - lastBytes).coerceAtLeast(0L)
                        val speed = (delta * 1000L) / elapsedMs
                        val curWifi = session.wifiBytes.get()
                        val curCell = session.cellBytes.get()
                        val instantWifiBps = ((curWifi - lastWifiBytes).coerceAtLeast(0L) * 1000L) / elapsedMs
                        val instantCellBps = ((curCell - lastCellBytes).coerceAtLeast(0L) * 1000L) / elapsedMs
                        session.wifiBytesPerSec = if (session.wifiBytesPerSec == 0L) instantWifiBps
                        else ((session.wifiBytesPerSec * 55L + instantWifiBps * 45L) / 100L)
                        session.cellBytesPerSec = if (session.cellBytesPerSec == 0L) instantCellBps
                        else ((session.cellBytesPerSec * 55L + instantCellBps * 45L) / 100L)
                        lastWifiBytes = curWifi
                        lastCellBytes = curCell
                        lastBytes = currentBytes
                        lastTickMs = now

                        stateMutexFor(session.id).withLock {
                            if (!isActive || cancelledIds.contains(session.id) || pausedIds.contains(session.id)) {
                                return@withLock
                            }
                            if (tickCount % 4 == 0) {
                                persistMetadata(session)
                            }
                            val latest = downloadDao.getById(session.id) ?: return@withLock
                            if (latest.status == DownloadStatus.ACTIVE) {
                                downloadDao.upsert(
                                    latest.copy(
                                        totalBytes = session.totalBytes,
                                        downloadedBytes = currentBytes,
                                        speedBytesPerSec = speed,
                                        connections = session.workerCount,
                                        partsProgress = formatPartsProgress(partsSnapshot),
                                        stagingPath = session.stagingFile.absolutePath,
                                        errorMessage = null
                                    )
                                )
                            }
                        }
                        if (tickCount == 1) {
                            notifications.requestImmediateRefresh()
                        }
                    }
                }

                // Dynamic work-stealing worker pool: workers pull chunks from
                // pendingWorkQueue on demand and steal trailing work from slower links
                // using speed-proportional split ratios.
                try {
                    coroutineScope {
                        val effectiveWorkers = if (session.acceptsRanges) session.workerCount else 1
                        (0 until effectiveWorkers).map { workerIdx ->
                            async(Dispatchers.IO) {
                                while (true) {
                                    val wifi = network.wifiNetwork
                                    val cell = if (network.isCellularCapReached()) null else network.cellularNetwork
                                    val workerTag = when {
                                        session.turboMerge && wifi != null && cell != null -> {
                                            if (workerIdx % 2 == 0) 'W' else 'C'
                                        }
                                        wifi != null -> 'W'
                                        cell != null -> 'C'
                                        else -> 'D'
                                    }
                                    val nextPart = session.pendingWorkQueue.poll()?.also {
                                        it.networkTag = workerTag
                                    } ?: stealWorkChunk(session, workerTag) ?: break
                                    downloadPart(
                                        downloadId = session.id,
                                        url = session.url,
                                        fileName = session.fileName,
                                        headers = headers,
                                        part = nextPart,
                                        totalParts = session.workerCount,
                                        sessionTotalBytes = session.totalBytes,
                                        channel = channel!!,
                                        acceptsRanges = session.acceptsRanges,
                                        cookieJar = session.cookieJar,
                                        workerSlot = workerIdx,
                                        session = session
                                    )
                                }
                            }
                        }.awaitAll()
                    }
                } catch (parallelErr: Throwable) {
                    if (parallelErr is CancellationException) throw parallelErr
                    val fallbackToSingleDirect = parallelErr is RangeIgnoredException || parallelErr is RangeMismatchException
                    if (!fallbackToSingleDirect && !isConcurrencyBlockedError(parallelErr)) {
                        throw parallelErr
                    }
                    var shouldRunSingleStream = fallbackToSingleDirect
                    if (!shouldRunSingleStream) {
                        // CDN likely throttles/blocks high concurrent range connections; retry with Semaphore(2)
                        try {
                            val semaphore = Semaphore(2)
                            coroutineScope {
                                session.parts.map { part ->
                                    async(Dispatchers.IO) {
                                        semaphore.withPermit {
                                            downloadPart(
                                                downloadId = session.id,
                                                url = session.url,
                                                fileName = session.fileName,
                                                headers = headers,
                                                part = part,
                                                totalParts = session.parts.size,
                                                sessionTotalBytes = session.totalBytes,
                                                channel = channel!!,
                                                acceptsRanges = session.acceptsRanges,
                                                cookieJar = session.cookieJar
                                            )
                                        }
                                    }
                                }.awaitAll()
                            }
                        } catch (throttledErr: Throwable) {
                            if (throttledErr is CancellationException) throw throttledErr
                            if (throttledErr is RangeIgnoredException ||
                                throttledErr is RangeMismatchException ||
                                isConcurrencyBlockedError(throttledErr)
                            ) {
                                shouldRunSingleStream = true
                            } else {
                                throw throttledErr
                            }
                        }
                    }
                    if (shouldRunSingleStream) {
                        // Final fallback: 1-part sequential single-stream without Range header
                        channel!!.truncate(0L)
                        val singlePart = PartState(
                            index = 0,
                            start = 0L,
                            end = if (session.totalBytes > 0L) session.totalBytes - 1L else -1L,
                            initialDownloaded = 0L,
                            networkTag = session.parts.firstOrNull()?.networkTag ?: 'D'
                        )
                        session.parts.forEach { it.downloaded.set(0L) }
                        session.acceptsRanges = false
                        session.fallbackSinglePart = singlePart
                        persistMetadata(session)
                        downloadPart(
                            downloadId = session.id,
                            url = session.url,
                            fileName = session.fileName,
                            headers = headers,
                            part = singlePart,
                            totalParts = 1,
                            sessionTotalBytes = session.totalBytes,
                            channel = channel!!,
                            acceptsRanges = false,
                            cookieJar = session.cookieJar
                        )
                    }
                }

                reporterJob.cancelAndJoin()
                runCatching { channel.close() }
                runCatching { raf.close() }
                channel = null
                raf = null

                if (cancelledIds.contains(session.id) || pausedIds.contains(session.id)) {
                    throw CancellationException("Download paused or cancelled")
                }

                val activeParts = session.currentParts()
                val finalDownloaded = activeParts.sumOf { it.downloaded.get() }
                val finalTotal = if (session.totalBytes > 0L) session.totalBytes else finalDownloaded

                val latestBeforeExport = downloadDao.getById(session.id) ?: return@launch
                val safTreeUri = latestBeforeExport.customSafTreeUri ?: settings.defaultSafTreeUri()
                val relativeSubdir = latestBeforeExport.headersJson?.let { raw ->
                    runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrNull()
                }?.get(DownloadCoordinator.INTERNAL_SUBDIR_KEY)?.takeIf { it.isNotBlank() }
                val exportedUri = storage.exportToDestination(
                    stagingFile = session.stagingFile,
                    displayName = session.fileName,
                    safTreeUri = safTreeUri,
                    relativeSubdir = relativeSubdir
                ).getOrThrow()

                // Delete .meta.json ONLY after successful export so export failures remain resumable
                runCatching { session.metaFile.delete() }
                runCatching { File(session.metaFile.parentFile, "${session.metaFile.name}.tmp").delete() }

                stateMutexFor(session.id).withLock {
                    if (cancelledIds.contains(session.id) || pausedIds.contains(session.id)) {
                        return@withLock
                    }
                    val latest = downloadDao.getById(session.id) ?: return@withLock
                    val completedEntity = latest.copy(
                        status = DownloadStatus.COMPLETED,
                        totalBytes = finalTotal,
                        downloadedBytes = finalTotal,
                        speedBytesPerSec = 0L,
                        connections = if (session.fallbackSinglePart != null) 1 else session.workerCount,
                        partsProgress = formatCompletedPartsProgress(activeParts),
                        finalUri = exportedUri,
                        errorMessage = null
                    )
                    if (selfJob != null) activeJobs.remove(session.id, selfJob)
                    activeSessions.remove(session.id, session)
                    downloadDao.upsert(completedEntity)
                    notifications.showCompletedNotification(completedEntity)
                }
            } catch (ce: CancellationException) {
                stateMutexFor(session.id).withLock {
                    if (!cancelledIds.contains(session.id)) {
                        persistMetadata(session)
                    }
                }
                throw ce
            } catch (err: Throwable) {
                runCatching { reporterJob?.cancelAndJoin() }
                stateMutexFor(session.id).withLock {
                    if (cancelledIds.contains(session.id) || pausedIds.contains(session.id)) {
                        return@withLock
                    }
                    persistMetadata(session)
                    if (selfJob != null) activeJobs.remove(session.id, selfJob)
                    activeSessions.remove(session.id, session)
                    val latest = downloadDao.getById(session.id) ?: return@withLock
                    if (latest.status == DownloadStatus.COMPLETED || latest.status == DownloadStatus.PAUSED) {
                        return@withLock
                    }
                    val activeParts = session.currentParts()
                    val reason = err.message?.takeIf { it.isNotBlank() }
                        ?: "${err::class.java.simpleName}: Download failed"
                    val errorEntity = latest.copy(
                        status = DownloadStatus.ERROR,
                        downloadedBytes = activeParts.sumOf { it.downloaded.get() },
                        speedBytesPerSec = 0L,
                        partsProgress = formatPartsProgress(activeParts),
                        errorMessage = reason
                    )
                    downloadDao.upsert(errorEntity)
                    notifications.showErrorNotification(errorEntity)
                    notifications.requestImmediateRefresh()
                }
            } finally {
                reporterJob?.cancel()
                runCatching { channel?.close() }
                runCatching { raf?.close() }
                if (selfJob != null) activeJobs.remove(session.id, selfJob) else activeJobs.remove(session.id)
                activeSessions.remove(session.id, session)
                releaseNormalSlot(session.id)
            }
        }

        activeJobs[session.id] = job
        job.start()
        notifications.startForegroundService()
        notifications.requestImmediateRefresh()
    }

    private suspend fun downloadPart(
        downloadId: String,
        url: String,
        fileName: String,
        headers: Map<String, String>,
        part: PartState,
        totalParts: Int,
        sessionTotalBytes: Long,
        channel: FileChannel,
        acceptsRanges: Boolean,
        cookieJar: SessionCookieJar,
        workerSlot: Int = part.index.coerceAtLeast(0),
        session: DownloadSession? = null
    ) {
        if (!part.isUnbounded && part.downloaded.get() >= part.length) return

        var lastError: Throwable? = null
        val buffer = ByteArray(BUFFER_SIZE)

        for (attempt in 0 until MAX_PART_RETRIES) {
            currentCoroutineContext().ensureActive()
            if (cancelledIds.contains(downloadId) || pausedIds.contains(downloadId)) {
                throw CancellationException("Download paused or cancelled")
            }

            if (!acceptsRanges) {
                part.downloaded.set(0L)
                channel.truncate(0L)
            }

            val rangeStart = part.start + part.downloaded.get()
            if (acceptsRanges && !part.isUnbounded && rangeStart > part.end) return

            val (client, activeTag) = clientForTag(
                tag = part.networkTag,
                cookieJar = cookieJar,
                workerSlot = workerSlot,
                attempt = attempt,
                isSingleStream = totalParts <= 1
            )
            part.networkTag = activeTag

            val reqBuilder = Request.Builder()
                .url(url)
                .get()
                .header("Accept-Encoding", "identity")
            if (acceptsRanges && !part.isUnbounded) {
                reqBuilder.header("Range", "bytes=$rangeStart-${part.end}")
            }
            sanitizeHeaders(headers).forEach { (k, v) ->
                if (!k.equals("Range", ignoreCase = true) &&
                    !k.equals("Cookie", ignoreCase = true) &&
                    !k.equals("Accept-Encoding", ignoreCase = true)
                ) {
                    reqBuilder.header(k, v)
                }
            }

            val call = client.newCall(reqBuilder.build())
            registerCall(downloadId, call)
            val completionHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                if (cause != null) call.cancel()
            }

            try {
                call.execute().use { response ->
                    val code = response.code
                    if (acceptsRanges && !part.isUnbounded) {
                        if (code == 200) {
                            if (part.index == 0 && rangeStart == 0L && totalParts == 1) {
                                channel.truncate(0L)
                            } else {
                                throw RangeIgnoredException("Server ignored Range and returned HTTP 200 for part ${part.index}")
                            }
                        } else if (code != 206) {
                            handleHttpErrorCode(code, activeTag, part, attempt)
                        }
                    } else if (!response.isSuccessful) {
                        handleHttpErrorCode(code, activeTag, part, attempt)
                    }

                    if (code == 206) {
                        val contentRangeHeader = response.header("Content-Range")
                        if (contentRangeHeader != null) {
                            val parsedRange = parseContentRange(contentRangeHeader)
                                ?: throw IOException("Malformed Content-Range header: $contentRangeHeader")
                            if (parsedRange.start != rangeStart) {
                                throw RangeMismatchException(
                                    "Content-Range start ${parsedRange.start} != requested $rangeStart"
                                )
                            }
                            if (sessionTotalBytes > 0L && parsedRange.total != null && parsedRange.total != sessionTotalBytes) {
                                throw IllegalStateException(
                                    "Remote file size changed (${parsedRange.total} != $sessionTotalBytes)"
                                )
                            }
                        }
                    }

                    if (isUnexpectedHtmlResponse(response.header("Content-Type"), fileName)) {
                        throw IllegalStateException("Server returned an HTML page instead of the file — refresh the download link")
                    }

                    val body = response.body ?: throw IOException("Empty body for part ${part.index}")
                    val stream = body.byteStream()
                    var stallWindowStartMs = System.currentTimeMillis()
                    var stallWindowBytes = 0L
                    val lastByteWallMs = AtomicLong(stallWindowStartMs)
                    val tailStallJob = if (totalParts > 1 && acceptsRanges && !part.isUnbounded) {
                        scope.launch {
                            while (isActive) {
                                delay(850L)
                                if (session?.pendingWorkQueue?.isEmpty() == true && part.remainingBytes() > 0L) {
                                    val cap = bandwidthLimiter.currentLimitBytesPerSec()
                                    val capAllows = cap <= 0L || cap >= (totalParts.toLong() * 32L * 1024L)
                                    if (capAllows && System.currentTimeMillis() - lastByteWallMs.get() >= 2_500L) {
                                        call.cancel()
                                        break
                                    }
                                }
                            }
                        }
                    } else null
                    try {
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            if (cancelledIds.contains(downloadId) || pausedIds.contains(downloadId)) {
                                throw CancellationException("Download paused or cancelled")
                            }
                            val read = stream.read(buffer)
                            if (read == -1) break
                            if (read > 0) {
                                lastByteWallMs.set(System.currentTimeMillis())
                                val toWrite: Int
                                synchronized(part.rangeLock) {
                                    val curDownloaded = part.downloaded.get()
                                    toWrite = if (part.isUnbounded) {
                                        read
                                    } else {
                                        val remainingInPart = (part.end - (part.start + curDownloaded) + 1L)
                                            .coerceAtLeast(0L)
                                        minOf(read.toLong(), remainingInPart).toInt()
                                    }
                                    if (toWrite > 0) {
                                        val writePos = part.start + curDownloaded
                                        val byteBuffer = ByteBuffer.wrap(buffer, 0, toWrite)
                                        var offset = 0
                                        while (byteBuffer.hasRemaining()) {
                                            val written = channel.write(byteBuffer, writePos + offset)
                                            offset += written
                                        }
                                        part.downloaded.addAndGet(toWrite.toLong())
                                    }
                                }
                                if (toWrite <= 0) break
                                val billedCellular = when (activeTag) {
                                    'C' -> true
                                    'W' -> false
                                    else -> network.isDefaultTransportCellular()
                                }
                                network.recordBytes(
                                    isCellular = billedCellular,
                                    bytes = toWrite.toLong()
                                )
                                if (billedCellular) {
                                    session?.cellBytes?.addAndGet(toWrite.toLong())
                                } else if (activeTag == 'W') {
                                    session?.wifiBytes?.addAndGet(toWrite.toLong())
                                }
                                bandwidthLimiter.acquire(toWrite)
                                stallWindowBytes += toWrite
                                val nowMs = System.currentTimeMillis()
                                val windowElapsed = nowMs - stallWindowStartMs
                                val inTailPhase = session?.pendingWorkQueue?.isEmpty() == true
                                val rateSampleMs = if (windowElapsed >= 600L) windowElapsed else 0L
                                if (rateSampleMs > 0L) {
                                    val instantPartBps = (stallWindowBytes * 1000L) / rateSampleMs
                                    part.activeSpeedBps = if (part.activeSpeedBps == 0L) instantPartBps
                                    else (part.activeSpeedBps * 50L + instantPartBps * 50L) / 100L
                                }
                                val watchdogWindowMs = if (inTailPhase) 1_800L else 3_500L
                                if (totalParts > 1 && acceptsRanges && !part.isUnbounded && windowElapsed >= watchdogWindowMs) {
                                    val cap = bandwidthLimiter.currentLimitBytesPerSec()
                                    val capAllowsWatchdog = cap <= 0L || cap >= (totalParts.toLong() * 32L * 1024L)
                                    val minBytesThreshold = if (inTailPhase) 16L * 1024L else 24L * 1024L
                                    val minRemForSlowCheck = if (inTailPhase) 64L * 1024L else 256L * 1024L
                                    if (capAllowsWatchdog &&
                                        ((inTailPhase && stallWindowBytes == 0L) ||
                                            (stallWindowBytes < minBytesThreshold && part.remainingBytes() > minRemForSlowCheck))
                                    ) {
                                        throw IOException("Stalled slow connection (${stallWindowBytes}B in ${windowElapsed}ms)")
                                    }
                                    stallWindowStartMs = nowMs
                                    stallWindowBytes = 0L
                                }
                            }
                        }
                        if (!acceptsRanges && part.isUnbounded) {
                            channel.truncate(part.downloaded.get())
                        }
                    } finally {
                        tailStallJob?.cancel()
                    }
                }

                if (part.isUnbounded || part.downloaded.get() >= part.length) {
                    return
                }
                lastError = IOException("Stream ended early for part ${part.index}")
            } catch (ce: CancellationException) {
                throw ce
            } catch (rie: RangeIgnoredException) {
                throw rie
            } catch (rme: RangeMismatchException) {
                throw rme
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                if (cancelledIds.contains(downloadId) || pausedIds.contains(downloadId)) {
                    throw CancellationException("Download paused or cancelled", e)
                }
                if (e is InterfaceSwitchIoException) {
                    part.networkTag = e.targetTag
                } else {
                    val wifi = network.wifiNetwork
                    val cell = if (network.isCellularCapReached()) null else network.cellularNetwork
                    // Keep each interface resilient: retry transient blips once on the same link,
                    // fail over to the peer link when available, and keep mobile-only on Cellular
                    // instead of prematurely dropping to unbound default ('U').
                    part.networkTag = when {
                        wifi == null && cell != null -> if (attempt < 4) 'C' else 'U'
                        wifi != null && cell == null -> if (attempt < 4) 'W' else 'U'
                        wifi != null && cell != null -> when {
                            attempt == 0 -> {
                                if (activeTag == 'W' && session != null && session.cellBytesPerSec > session.wifiBytesPerSec * 1.8) {
                                    'C'
                                } else if (activeTag == 'C' || activeTag == 'W') {
                                    activeTag
                                } else {
                                    'W'
                                }
                            }
                            attempt in 1..3 -> when (activeTag) {
                                'C' -> 'W'
                                'W' -> 'C'
                                else -> 'W'
                            }
                            else -> 'U'
                        }
                        else -> 'U'
                    }
                }
                lastError = e
            } finally {
                completionHandle?.dispose()
                unregisterCall(downloadId, call)
            }

            val backoffMs = (250L shl attempt.coerceAtMost(4))
            delay(backoffMs)
        }

        throw lastError ?: IOException("Part ${part.index} failed after $MAX_PART_RETRIES retries")
    }

    private fun stealWorkChunk(session: DownloadSession, workerTag: Char): PartState? {
        if (!session.acceptsRanges || session.fallbackSinglePart != null) return null
        if (cancelledIds.contains(session.id) || pausedIds.contains(session.id)) return null

        val myLinkRate = when (workerTag) {
            'C' -> session.cellBytesPerSec
            'W' -> session.wifiBytesPerSec
            else -> maxOf(session.cellBytesPerSec, session.wifiBytesPerSec)
        }

        synchronized(session.partsLock) {
            var bestPart: PartState? = null
            var bestRemaining = 0L
            var bestScoreMs = -1L

            for (candidate in session.parts) {
                if (candidate.isUnbounded) continue
                val rem = candidate.remainingBytes()
                if (rem < MIN_SLOW_TAIL_STEAL_REMAINING_BYTES) continue

                val candRate = candidate.activeSpeedBps.takeIf { it > 0L }
                    ?: when (candidate.networkTag) {
                        'C' -> session.cellBytesPerSec
                        'W' -> session.wifiBytesPerSec
                        else -> 0L
                    }
                val etaMs = if (candRate > 0L) (rem * 1000L) / candRate else 5_000L
                val isLargeSplit = rem >= MIN_STEAL_REMAINING_BYTES
                val isSlowTailSplit = !isLargeSplit && candRate > 0L && etaMs >= 700L
                if (!isLargeSplit && !isSlowTailSplit) continue

                // Avoid pulling fast small <2MB 5G tail work onto a much slower Wi-Fi worker
                if (workerTag == 'W' &&
                    candidate.networkTag == 'C' &&
                    session.wifiBytesPerSec > 0L &&
                    session.cellBytesPerSec > session.wifiBytesPerSec * 2.2 &&
                    rem < 2L * 1024L * 1024L &&
                    etaMs < 1_500L
                ) {
                    continue
                }

                // Prefer largest remaining work when unmeasured, or highest ETA straggler when speeds are known
                val score = if (candRate > 0L) etaMs else rem
                if (score > bestScoreMs || (score == bestScoreMs && rem > bestRemaining)) {
                    bestScoreMs = score
                    bestRemaining = rem
                    bestPart = candidate
                }
            }

            val target = bestPart ?: return null
            synchronized(target.rangeLock) {
                val curEnd = target.end
                val cursor = target.start + target.downloaded.get()
                val remaining = curEnd - cursor + 1L
                val ownerRate = target.activeSpeedBps.takeIf { it > 0L }
                    ?: when (target.networkTag) {
                        'C' -> session.cellBytesPerSec
                        'W' -> session.wifiBytesPerSec
                        else -> 0L
                    }
                val etaMs = if (ownerRate > 0L) (remaining * 1000L) / ownerRate else 5_000L
                val allowSlowTail = remaining >= MIN_SLOW_TAIL_STEAL_REMAINING_BYTES && ownerRate > 0L && etaMs >= 700L
                if (remaining < MIN_STEAL_REMAINING_BYTES && !allowSlowTail) return null

                // Give a much faster helper 75% of a slower chunk so both complete together in 1 hop
                val stealDivisor = if (myLinkRate > ownerRate * 2L && ownerRate > 0L && remaining >= 256L * 1024L) {
                    4L
                } else {
                    2L
                }
                val keepCount = (remaining / stealDivisor).coerceAtLeast(32L * 1024L)
                val stealStart = cursor + keepCount
                if (stealStart <= cursor || stealStart > curEnd) return null

                target.shrinkEnd(stealStart - 1L)
                val stolen = PartState(
                    index = session.parts.size,
                    start = stealStart,
                    end = curEnd,
                    initialDownloaded = 0L,
                    networkTag = workerTag
                )
                session.parts.add(stolen)
                return stolen
            }
        }
    }

    private fun handleHttpErrorCode(
        code: Int,
        activeTag: Char,
        part: PartState,
        attempt: Int
    ): Nothing {
        if ((code == 403 || code == 404 || code == 410) &&
            activeTag == 'C' &&
            network.wifiNetwork != null
        ) {
            throw InterfaceSwitchIoException('W', "Token IP mismatch ($code) on cellular; retrying on Wi-Fi")
        }
        if ((code == 403 || code == 429 || code == 503) && attempt < 3) {
            throw IOException("HTTP $code for part ${part.index}")
        }
        if (code == 429 || code in 500..599) {
            throw IOException("HTTP $code for part ${part.index}")
        }
        throw IllegalStateException("Unexpected HTTP $code for part ${part.index}")
    }

    private fun probeUrl(
        downloadId: String,
        url: String,
        headers: Map<String, String>,
        cookieJar: SessionCookieJar,
        fileName: String
    ): ProbeResult {
        val probeClient = baseClient.newBuilder()
            .callTimeout(20, TimeUnit.SECONDS)
            .cookieJar(cookieJar)
            .build()

        val firstAttempt = executeRangeProbe(downloadId, probeClient, url, headers, fileName, useRange = true)
        if (firstAttempt.acceptsRanges || firstAttempt.supportsSingleStream) {
            return firstAttempt
        }
        if (cancelledIds.contains(downloadId) || pausedIds.contains(downloadId)) {
            return firstAttempt
        }
        if (firstAttempt.httpCode in setOf(400, 403, 405, 416, 501)) {
            val noRangeAttempt = executeRangeProbe(downloadId, probeClient, url, headers, fileName, useRange = false)
            if (noRangeAttempt.acceptsRanges || noRangeAttempt.supportsSingleStream) {
                return noRangeAttempt
            }
        }

        val hasReferer = headers.keys.any { it.equals("Referer", ignoreCase = true) }
        if (!hasReferer && (firstAttempt.httpCode == 403 || firstAttempt.httpCode == 404)) {
            for (candidate in inferredRefererCandidates(url)) {
                if (cancelledIds.contains(downloadId) || pausedIds.contains(downloadId)) break
                val withRef = headers.toMutableMap().apply { put("Referer", candidate) }
                val retryResult = executeRangeProbe(downloadId, probeClient, url, withRef, fileName, useRange = true)
                if (retryResult.acceptsRanges || retryResult.supportsSingleStream) {
                    return retryResult
                }
            }
        }

        return firstAttempt
    }

    private fun executeRangeProbe(
        downloadId: String,
        client: OkHttpClient,
        url: String,
        headers: Map<String, String>,
        fileName: String,
        useRange: Boolean,
        driveDepth: Int = 0
    ): ProbeResult {
        return try {
            val rangeReq = Request.Builder()
                .url(url)
                .get()
                .header("Accept-Encoding", "identity")
                .apply {
                    if (useRange) header("Range", "bytes=0-0")
                    sanitizeHeaders(headers).forEach { (k, v) ->
                        if (!k.equals("Range", ignoreCase = true) &&
                            !k.equals("Cookie", ignoreCase = true) &&
                            !k.equals("Accept-Encoding", ignoreCase = true)
                        ) {
                            header(k, v)
                        }
                    }
                }
                .build()

            val call = client.newCall(rangeReq)
            registerCall(downloadId, call)
            try {
                call.execute().use { resp ->
                    val resolvedUrl = resp.request.url.toString()
                    if ((resp.code == 206 || resp.isSuccessful) &&
                        isUnexpectedHtmlResponse(resp.header("Content-Type"), fileName)
                    ) {
                        if (driveDepth == 0 && isGoogleDriveHost(resolvedUrl)) {
                            val htmlHead = runCatching {
                                resp.body?.byteStream()?.bufferedReader()?.use { reader ->
                                    val buf = CharArray(65536)
                                    val n = reader.read(buf)
                                    if (n > 0) String(buf, 0, n) else ""
                                }
                            }.getOrNull().orEmpty()
                            val confirmedUrl = extractGoogleDriveConfirmUrl(htmlHead, resolvedUrl)
                            if (!confirmedUrl.isNullOrBlank() && confirmedUrl != resolvedUrl) {
                                return executeRangeProbe(
                                    downloadId = downloadId,
                                    client = client,
                                    url = confirmedUrl,
                                    headers = headers,
                                    fileName = fileName,
                                    useRange = useRange,
                                    driveDepth = driveDepth + 1
                                )
                            }
                        }
                        return ProbeResult(
                            resolvedUrl = resolvedUrl,
                            totalBytes = -1L,
                            acceptsRanges = false,
                            supportsSingleStream = false,
                            httpCode = resp.code,
                            resolvedHeaders = headers,
                            errorMessage = "Server returned an HTML page instead of the file — refresh the download link"
                        )
                    }
                    when {
                        resp.code == 206 -> {
                            val total = resp.header("Content-Range")
                                ?.substringAfter('/', "")
                                ?.trim()
                                ?.toLongOrNull() ?: -1L
                            ProbeResult(
                                resolvedUrl = resolvedUrl,
                                totalBytes = total,
                                acceptsRanges = total > 0L,
                                supportsSingleStream = true,
                                httpCode = resp.code,
                                resolvedHeaders = headers
                            )
                        }
                        resp.isSuccessful -> {
                            // If we requested Range: bytes=0-0 and the server replied 200 OK,
                            // it ignored Range, so do NOT treat it as range-capable.
                            val len = resp.header("Content-Length")?.toLongOrNull()
                                ?: resp.body?.contentLength()
                                ?: -1L
                            if (useRange) {
                                call.cancel()
                            }
                            ProbeResult(
                                resolvedUrl = resolvedUrl,
                                totalBytes = len,
                                acceptsRanges = false,
                                supportsSingleStream = true,
                                httpCode = resp.code,
                                resolvedHeaders = headers
                            )
                        }
                        else -> {
                            ProbeResult(
                                resolvedUrl = resolvedUrl,
                                totalBytes = -1L,
                                acceptsRanges = false,
                                supportsSingleStream = false,
                                httpCode = resp.code,
                                resolvedHeaders = headers
                            )
                        }
                    }
                }
            } finally {
                unregisterCall(downloadId, call)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            ProbeResult(
                resolvedUrl = url,
                totalBytes = -1L,
                acceptsRanges = false,
                supportsSingleStream = false,
                httpCode = 0,
                resolvedHeaders = headers,
                errorMessage = t.message
            )
        }
    }

    private fun inferredRefererCandidates(url: String): List<String> {
        val httpUrl = url.toHttpUrlOrNull() ?: return emptyList()
        val host = httpUrl.host
        val candidates = linkedSetOf<String>()
        val firstLabel = host.substringBefore('.')
        if ('-' in firstLabel) {
            val afterDash = host.substringAfter('-')
            val baseName = afterDash.substringBefore('.')
            if (baseName.isNotBlank()) {
                candidates.add("https://$baseName.com/")
            }
            if (afterDash.contains('.')) {
                candidates.add("https://$afterDash/")
            }
        }
        candidates.add("${httpUrl.scheme}://$host/")
        return candidates.toList()
    }

    private fun withDefaultUserAgent(headers: Map<String, String>): Map<String, String> {
        if (headers.keys.any { it.equals("User-Agent", ignoreCase = true) }) {
            return headers
        }
        return headers.toMutableMap().apply {
            put("User-Agent", DEFAULT_USER_AGENT)
        }
    }

    private fun buildFixedParts(
        totalBytes: Long,
        partCount: Int,
        turboMerge: Boolean
    ): List<PartState> {
        val count = partCount.coerceIn(1, totalBytes.coerceIn(1L, 16L).toInt())
        val chunkSize = totalBytes / count
        val parts = (0 until count).map { i ->
            val start = i * chunkSize
            val end = if (i == count - 1) totalBytes - 1L else (start + chunkSize - 1L)
            PartState(
                index = i,
                start = start,
                end = end,
                initialDownloaded = 0L,
                networkTag = 'D'
            )
        }
        assignNetworkTags(parts, turboMerge)
        return parts
    }

    private fun buildSingleStreamPart(
        totalBytes: Long,
        turboMerge: Boolean
    ): List<PartState> {
        val end = if (totalBytes > 0L) totalBytes - 1L else -1L
        val parts = listOf(
            PartState(
                index = 0,
                start = 0L,
                end = end,
                initialDownloaded = 0L,
                networkTag = 'D'
            )
        )
        assignNetworkTags(parts, turboMerge)
        return parts
    }

    private fun assignNetworkTags(parts: List<PartState>, turboMerge: Boolean) {
        val wifi = network.wifiNetwork
        val cell = if (network.isCellularCapReached()) null else network.cellularNetwork

        parts.forEachIndexed { index, part ->
            part.networkTag = when {
                turboMerge && wifi != null && cell != null -> {
                    if (index % 2 == 0) 'W' else 'C'
                }
                wifi != null -> 'W'
                cell != null -> 'C'
                else -> 'D'
            }
        }
    }

    private fun clientForTag(
        tag: Char,
        cookieJar: SessionCookieJar,
        workerSlot: Int,
        attempt: Int,
        isSingleStream: Boolean
    ): Pair<OkHttpClient, Char> {
        val wifi = network.wifiNetwork
        val cell = if (network.isCellularCapReached()) null else network.cellularNetwork

        val (targetNetwork, resolvedTag) = when (tag) {
            'U' -> null to 'D'
            'W' -> when {
                wifi != null -> wifi to 'W'
                cell != null -> cell to 'C'
                else -> null to 'D'
            }
            'C' -> when {
                cell != null -> cell to 'C'
                wifi != null -> wifi to 'W'
                else -> null to 'D'
            }
            else -> when {
                wifi != null -> wifi to 'W'
                cell != null -> cell to 'C'
                else -> null to 'D'
            }
        }

        val builder = baseClient.newBuilder().cookieJar(cookieJar)
        if (isSingleStream) {
            builder.readTimeout(20, TimeUnit.SECONDS)
        }
        if (targetNetwork != null) {
            val handle = targetNetwork.networkHandle
            // Isolate socket identity per workerSlot so OkHttp never coalesces parallel workers onto
            // a single HTTP/2 TCP connection, and use uncached identities on retries for a fresh socket.
            val sf: NetworkBoundSocketFactory
            val dns: NetworkBoundDns
            if (attempt == 0) {
                val key = handle to workerSlot
                if (boundSocketFactories.size > 128) boundSocketFactories.clear()
                if (boundDnsResolvers.size > 128) boundDnsResolvers.clear()
                sf = boundSocketFactories.getOrPut(key) { NetworkBoundSocketFactory(targetNetwork, workerSlot) }
                dns = boundDnsResolvers.getOrPut(key) { NetworkBoundDns(targetNetwork, workerSlot) }
            } else {
                val retrySlot = workerSlot + (attempt * 64)
                sf = NetworkBoundSocketFactory(targetNetwork, retrySlot)
                dns = NetworkBoundDns(targetNetwork, retrySlot)
            }
            builder
                .socketFactory(sf)
                .dns(dns)
        } else if (attempt > 0) {
            builder.dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> = Dns.SYSTEM.lookup(hostname)
            })
        }

        return builder.build() to resolvedTag
    }

    private fun formatPartsProgress(parts: List<PartState>): String {
        if (parts.isEmpty()) return ""
        val ordered = parts.sortedBy { it.start }
        if (ordered.size <= 16) {
            return ordered.joinToString(",") { part ->
                val ratio = if (part.length > 0L) {
                    (part.downloaded.get().toDouble() / part.length.toDouble()).coerceIn(0.0, 1.0)
                } else if (part.downloaded.get() > 0L) {
                    0.5
                } else {
                    0.0
                }
                "${displayTagForProgress(part.networkTag)}:${String.format(Locale.US, "%.2f", ratio)}"
            }
        }
        return coalescePartsForProgress(ordered, maxBuckets = 16, forceComplete = false)
    }

    private fun formatCompletedPartsProgress(parts: List<PartState>): String {
        if (parts.isEmpty()) return ""
        val ordered = parts.sortedBy { it.start }
        if (ordered.size <= 16) {
            return ordered.joinToString(",") { "${displayTagForProgress(it.networkTag)}:1.00" }
        }
        return coalescePartsForProgress(ordered, maxBuckets = 16, forceComplete = true)
    }

    private fun displayTagForProgress(tag: Char): Char {
        return if (tag == 'D' && network.isDefaultTransportCellular()) 'C' else tag
    }

    private fun coalescePartsForProgress(
        ordered: List<PartState>,
        maxBuckets: Int,
        forceComplete: Boolean
    ): String {
        val bucketCount = minOf(maxBuckets.coerceAtLeast(1), ordered.size)
        val out = ArrayList<String>(bucketCount)
        for (b in 0 until bucketCount) {
            val startIdx = (b * ordered.size) / bucketCount
            val endIdx = ((b + 1) * ordered.size) / bucketCount
            val group = ordered.subList(startIdx, endIdx)
            var lenSum = 0L
            var dlSum = 0L
            var cellWeight = 0L
            var wifiWeight = 0L
            for (p in group) {
                val len = if (p.length > 0L) p.length else 1L
                val dl = p.downloaded.get().coerceAtLeast(0L)
                lenSum += len
                dlSum += minOf(dl, len)
                val w = if (dl > 0L) dl else len
                when (displayTagForProgress(p.networkTag)) {
                    'C' -> cellWeight += w
                    'W' -> wifiWeight += w
                }
            }
            val ratio = if (forceComplete) {
                1.0
            } else if (lenSum > 0L) {
                (dlSum.toDouble() / lenSum.toDouble()).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            val tag = when {
                cellWeight > wifiWeight -> 'C'
                wifiWeight > 0L -> 'W'
                cellWeight > 0L -> 'C'
                else -> displayTagForProgress(group.first().networkTag)
            }
            out.add("$tag:${String.format(Locale.US, "%.2f", ratio)}")
        }
        return out.joinToString(",")
    }

    private fun persistMetadata(session: DownloadSession) {
        runCatching {
            val activeParts = session.currentParts()
            val meta = PersistedMetadata(
                id = session.id,
                url = session.url,
                fileName = session.fileName,
                totalBytes = session.totalBytes,
                acceptsRanges = session.acceptsRanges,
                turboMerge = session.turboMerge,
                stagingPath = session.stagingFile.absolutePath,
                parts = activeParts.map { part ->
                    PersistedPart(
                        index = part.index,
                        start = part.start,
                        end = part.end,
                        downloaded = part.downloaded.get(),
                        networkTag = part.networkTag.toString()
                    )
                }
            )
            synchronized(session.metaLock) {
                writeMetadataAtomically(session.metaFile, meta)
            }
        }
    }

    private fun writeMetadataAtomically(metaFile: File, meta: PersistedMetadata) {
        val parent = metaFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val payload = json.encodeToString(meta)
        val tmpFile = File(parent, "${metaFile.name}.tmp")
        tmpFile.writeText(payload)
        if (!tmpFile.renameTo(metaFile)) {
            metaFile.writeText(payload)
            runCatching { tmpFile.delete() }
        }
    }

    private fun stateMutexFor(id: String): Mutex =
        stateMutexes.getOrPut(id) { Mutex() }

    private fun registerCall(id: String, call: Call) {
        val set = activeCalls.getOrPut(id) { ConcurrentHashMap.newKeySet() }
        set.add(call)
    }

    private fun unregisterCall(id: String, call: Call) {
        activeCalls[id]?.remove(call)
    }

    private fun cancelActiveCalls(id: String) {
        val set = activeCalls[id] ?: return
        set.toList().forEach { call ->
            runCatching { call.cancel() }
        }
        set.clear()
    }

    private fun parseContentRange(header: String): ContentRangeHeader? {
        val trimmed = header.trim()
        if (!trimmed.startsWith("bytes ", ignoreCase = true)) return null
        val spec = trimmed.substring(6).trim()
        val slashIdx = spec.indexOf('/')
        if (slashIdx <= 0) return null
        val rangePart = spec.substring(0, slashIdx).trim()
        val totalPart = spec.substring(slashIdx + 1).trim()
        val dashIdx = rangePart.indexOf('-')
        if (dashIdx <= 0) return null
        val start = rangePart.substring(0, dashIdx).trim().toLongOrNull() ?: return null
        val end = rangePart.substring(dashIdx + 1).trim().toLongOrNull() ?: return null
        if (start < 0L || end < start) return null
        val total = if (totalPart == "*") null else totalPart.toLongOrNull() ?: return null
        return ContentRangeHeader(start = start, end = end, total = total)
    }

    private fun sanitizeHeaders(headers: Map<String, String>): Map<String, String> {
        if (headers.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>(headers.size)
        for ((rawKey, rawVal) in headers) {
            val cleanKey = rawKey.replace(Regex("[^\\u0021-\\u007E]"), "").trim()
            if (cleanKey.isEmpty() || cleanKey.contains(':')) continue
            val cleanVal = sanitizeHeaderValue(rawVal)
            out[cleanKey] = cleanVal
        }
        return out
    }

    private fun isConcurrencyBlockedError(err: Throwable): Boolean {
        val msg = err.message ?: return false
        return msg.contains("403") || msg.contains("429") || msg.contains("503") || msg.contains("509")
    }

    private fun isTransientProbeFailure(probe: ProbeResult): Boolean {
        if (probe.httpCode == 0) return true
        return probe.httpCode == 429 || probe.httpCode in 500..599
    }

    private fun isUnexpectedHtmlResponse(contentType: String?, fileName: String): Boolean {
        val ct = contentType?.lowercase() ?: return false
        if (!ct.startsWith("text/html")) return false
        val lowerName = fileName.lowercase()
        return !lowerName.endsWith(".html") && !lowerName.endsWith(".htm")
    }

    private fun sanitizeFileName(name: String): String {
        return name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    }

    private fun isGoogleDriveHost(url: String): Boolean {
        val host = url.toHttpUrlOrNull()?.host?.lowercase().orEmpty()
        return host == "drive.google.com" ||
            host == "docs.google.com" ||
            host == "drive.usercontent.google.com" ||
            host.endsWith(".googleusercontent.com")
    }

    private fun extractGoogleDriveConfirmUrl(html: String, baseUrl: String): String? {
        if (html.isBlank()) return null
        val baseHttpUrl = baseUrl.toHttpUrlOrNull() ?: return null
        val formActionMatch = Regex(
            """<form[^>]*id=["']download-form["'][^>]*action=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        ).find(html) ?: Regex(
            """<form[^>]*action=["'](https?://[^"']*usercontent\.google\.com[^"']+)["']""",
            RegexOption.IGNORE_CASE
        ).find(html)
        if (formActionMatch != null) {
            val actionRaw = formActionMatch.groupValues[1].replace("&amp;", "&")
            val resolvedAction = baseHttpUrl.resolve(actionRaw) ?: return null
            val builder = resolvedAction.newBuilder()
            val inputRegex = Regex("""<input\b([^>]+)>""", RegexOption.IGNORE_CASE)
            val nameRegex = Regex("""\bname=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            val valueRegex = Regex("""\bvalue=["']([^"']*)["']""", RegexOption.IGNORE_CASE)
            for (m in inputRegex.findAll(html)) {
                val attrs = m.groupValues[1]
                val name = nameRegex.find(attrs)?.groupValues?.get(1) ?: continue
                val value = valueRegex.find(attrs)?.groupValues?.get(1)?.replace("&amp;", "&") ?: ""
                builder.setQueryParameter(name, value)
            }
            return builder.build().toString()
        }
        val linkMatch = Regex("""href=["']([^"']*confirm=[^"']+)["']""", RegexOption.IGNORE_CASE).find(html)
        if (linkMatch != null) {
            val rawHref = linkMatch.groupValues[1].replace("&amp;", "&")
            return baseHttpUrl.resolve(rawHref)?.toString()
        }
        return null
    }

    private class SessionCookieJar : CookieJar {
        private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

        fun seedHeader(url: String, cookieHeader: String) {
            val httpUrl = url.toHttpUrlOrNull() ?: return
            val pairs = cookieHeader.split(';')
                .mapNotNull { part ->
                    val idx = part.indexOf('=')
                    if (idx <= 0) return@mapNotNull null
                    val n = sanitizeHeaderValue(part.substring(0, idx)).trim()
                    val v = sanitizeHeaderValue(part.substring(idx + 1)).trim()
                    if (n.isEmpty()) {
                        null
                    } else {
                        runCatching {
                            Cookie.Builder().name(n).value(v).domain(httpUrl.host).path("/").build()
                        }.getOrNull()
                    }
                }
            if (pairs.isNotEmpty()) {
                saveFromResponse(httpUrl, pairs)
            }
        }

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isEmpty()) return
            val list = store.getOrPut(url.host) { mutableListOf() }
            synchronized(list) {
                for (cookie in cookies) {
                    list.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
                    list.add(cookie)
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            val matched = mutableListOf<Cookie>()
            val seenNames = HashSet<String>()
            for ((_, cookies) in store) {
                synchronized(cookies) {
                    cookies.removeAll { it.expiresAt < now }
                    for (cookie in cookies) {
                        if (cookie.matches(url) && seenNames.add(cookie.name)) {
                            matched.add(cookie)
                        }
                    }
                }
            }
            val webCookies = runCatching {
                android.webkit.CookieManager.getInstance().getCookie(url.toString())
            }.getOrNull()
            if (!webCookies.isNullOrBlank()) {
                for (part in webCookies.split(';')) {
                    val idx = part.indexOf('=')
                    if (idx <= 0) continue
                    val name = sanitizeHeaderValue(part.substring(0, idx)).trim()
                    val value = sanitizeHeaderValue(part.substring(idx + 1)).trim()
                    if (name.isNotEmpty() && seenNames.add(name)) {
                        runCatching {
                            Cookie.Builder()
                                .name(name)
                                .value(value)
                                .domain(url.host)
                                .path("/")
                                .build()
                        }.getOrNull()?.let { matched.add(it) }
                    }
                }
            }
            return matched
        }
    }

    private class NetworkBoundDns(
        private val network: Network,
        private val slot: Int
    ) : Dns {
        private val handle: Long = network.networkHandle

        override fun lookup(hostname: String): List<InetAddress> {
            return network.getAllByName(hostname).toList()
        }

        override fun equals(other: Any?): Boolean =
            other is NetworkBoundDns && handle == other.handle && slot == other.slot

        override fun hashCode(): Int = 31 * handle.hashCode() + slot
    }

    private class NetworkBoundSocketFactory(
        private val network: Network,
        private val slot: Int
    ) : SocketFactory() {
        private val handle: Long = network.networkHandle

        override fun equals(other: Any?): Boolean =
            other is NetworkBoundSocketFactory && handle == other.handle && slot == other.slot

        override fun hashCode(): Int = 31 * handle.hashCode() + slot
        override fun createSocket(): Socket {
            return Socket().apply { network.bindSocket(this) }
        }

        override fun createSocket(host: String, port: Int): Socket {
            val addrs = network.getAllByName(host)
            var lastErr: IOException? = null
            for (addr in addrs) {
                try {
                    return createConnectedSocket(addr, port, null, 0)
                } catch (e: IOException) {
                    lastErr = e
                }
            }
            throw (lastErr ?: IOException("Unable to connect to $host:$port"))
        }

        override fun createSocket(
            host: String,
            port: Int,
            localHost: InetAddress,
            localPort: Int
        ): Socket {
            val addrs = network.getAllByName(host)
            var lastErr: IOException? = null
            for (addr in addrs) {
                try {
                    return createConnectedSocket(addr, port, localHost, localPort)
                } catch (e: IOException) {
                    lastErr = e
                }
            }
            throw (lastErr ?: IOException("Unable to connect to $host:$port"))
        }

        override fun createSocket(host: InetAddress, port: Int): Socket {
            return createConnectedSocket(host, port, null, 0)
        }

        override fun createSocket(
            address: InetAddress,
            port: Int,
            localAddress: InetAddress,
            localPort: Int
        ): Socket {
            return createConnectedSocket(address, port, localAddress, localPort)
        }

        private fun createConnectedSocket(
            remoteAddr: InetAddress,
            remotePort: Int,
            localAddr: InetAddress?,
            localPort: Int
        ): Socket {
            val socket = Socket()
            try {
                network.bindSocket(socket)
                if (localAddr != null) {
                    socket.bind(InetSocketAddress(localAddr, localPort))
                }
                socket.connect(InetSocketAddress(remoteAddr, remotePort), CONNECT_TIMEOUT_MS)
                return socket
            } catch (e: IOException) {
                runCatching { socket.close() }
                throw e
            }
        }
    }
}

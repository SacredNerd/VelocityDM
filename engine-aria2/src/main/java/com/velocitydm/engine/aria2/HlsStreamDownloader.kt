package com.velocitydm.engine.aria2

import android.content.Context
import com.velocitydm.core.storage.db.DownloadDao
import com.velocitydm.core.storage.db.DownloadEntity
import com.velocitydm.core.storage.export.StorageExporter
import com.velocitydm.core.storage.model.DownloadSourceType
import com.velocitydm.core.storage.model.DownloadStatus
import com.velocitydm.core.storage.prefs.SettingsRepository
import com.velocitydm.engine.netmerge.NetworkMonitor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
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
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

data class HlsVariant(
    val url: String,
    val bandwidth: Long,
    val resolution: String?,
    val label: String
)

internal data class HlsSegment(
    val index: Int,
    val url: String,
    val keyUrl: String? = null,
    val keyIv: ByteArray? = null,
    val mediaSequence: Long = index.toLong()
)

internal data class HlsParsedPlaylist(
    val isMaster: Boolean,
    val variants: List<HlsVariant> = emptyList(),
    val initMapUrl: String? = null,
    val segments: List<HlsSegment> = emptyList()
)

/**
 * Pure-Kotlin 1DM-style multi-path HLS (.m3u8) stream downloader.
 */
@Singleton
class HlsStreamDownloader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloadDao: DownloadDao,
    private val storageExporter: StorageExporter,
    private val settingsRepository: SettingsRepository,
    private val networkMonitor: NetworkMonitor,
    private val notificationManager: DownloadNotificationManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeCalls = ConcurrentHashMap<String, MutableSet<Call>>()
    private val cancelledIds = ConcurrentHashMap.newKeySet<String>()
    private val pausedIds = ConcurrentHashMap.newKeySet<String>()
    private val bandwidthLimiter = SharedBandwidthLimiter()

    private val client = OkHttpClient.Builder()
        .connectionPool(okhttp3.ConnectionPool(32, 2, TimeUnit.MINUTES))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
    private val boundClients = ConcurrentHashMap<Pair<Long, Int>, OkHttpClient>()

    fun setGlobalSpeedLimitKbps(kbps: Int) {
        bandwidthLimiter.setLimitKbps(kbps)
    }

    fun isSessionActive(id: String): Boolean = activeJobs[id]?.isActive == true

    fun hasPendingWork(): Boolean = activeJobs.values.any { it.isActive }

    fun enqueueStreamDownload(
        streamUrl: String,
        customFileName: String? = null,
        headers: Map<String, String> = emptyMap(),
        turboMerge: Boolean = true,
        customSafTreeUri: String? = null
    ) {
        val id = UUID.randomUUID().toString()
        val cleanRaw = (customFileName?.takeIf { it.isNotBlank() } ?: "stream_${System.currentTimeMillis()}")
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .trim()
            .let { s ->
                when {
                    s.endsWith(".ts.txt", true) -> s.dropLast(4)
                    s.endsWith(".m3u8", true) -> s.dropLast(5)
                    s.endsWith(".mpd", true) -> s.dropLast(4)
                    else -> s
                }
            }
        val baseName = if (cleanRaw.endsWith(".mp4", true) || cleanRaw.endsWith(".ts", true)) {
            cleanRaw
        } else {
            "$cleanRaw.ts"
        }
        val serializedHeaders = if (headers.isNotEmpty()) json.encodeToString(headers) else null

        val entity = DownloadEntity(
            id = id,
            url = streamUrl,
            fileName = baseName,
            totalBytes = 0L,
            downloadedBytes = 0L,
            speedBytesPerSec = 0L,
            connections = 4,
            status = DownloadStatus.ACTIVE,
            sourceType = DownloadSourceType.BROWSER,
            turboMerge = turboMerge,
            headersJson = serializedHeaders,
            customSafTreeUri = customSafTreeUri
        )
        launchDownloadJob(entity, headers)
    }

    fun resumeEntity(entity: DownloadEntity) {
        val headers = entity.headersJson?.let { raw ->
            runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrNull()
        }?.filterKeys { !it.startsWith("__") }.orEmpty()
        launchDownloadJob(entity.copy(status = DownloadStatus.ACTIVE, errorMessage = null), headers)
    }

    suspend fun pause(id: String) = withContext(Dispatchers.IO) {
        pausedIds.add(id)
        cancelActiveCalls(id)
        activeJobs.remove(id)?.cancelAndJoin()
        val current = downloadDao.getById(id) ?: return@withContext
        if (current.status != DownloadStatus.COMPLETED) {
            downloadDao.upsert(current.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L))
        }
        notificationManager.requestImmediateRefresh()
    }

    suspend fun cancel(id: String) = withContext(Dispatchers.IO) {
        cancelledIds.add(id)
        pausedIds.remove(id)
        cancelActiveCalls(id)
        activeJobs.remove(id)?.cancelAndJoin()
        runCatching { File(storageExporter.getStagingDir(), "hls_$id").deleteRecursively() }
        downloadDao.deleteById(id)
        notificationManager.dismissForDownload(id)
    }

    private fun launchDownloadJob(entity: DownloadEntity, headers: Map<String, String>) {
        val id = entity.id
        cancelledIds.remove(id)
        pausedIds.remove(id)
        activeJobs.remove(id)?.cancel()

        val job = scope.launch {
            val stagingDir = File(storageExporter.getStagingDir(), "hls_$id").apply { mkdirs() }
            var reporterJob: Job? = null
            val downloadedTotal = AtomicLong(0L)
            var completedSuccessfully = false

            try {
                networkMonitor.startMonitoring()
                downloadDao.upsert(entity)
                DownloadForegroundService.start(context)
                notificationManager.requestImmediateRefresh()

                val cleanHeaders = headers.filterKeys { !it.startsWith("__") }
                var playlistUrl = entity.url
                var parsed = fetchAndParsePlaylist(id, playlistUrl, cleanHeaders)
                if (parsed.isMaster) {
                    val best = parsed.variants.maxByOrNull { it.bandwidth }
                        ?: throw IOException("No playable stream variants found in master playlist")
                    playlistUrl = best.url
                    parsed = fetchAndParsePlaylist(id, playlistUrl, cleanHeaders)
                }
                if (parsed.segments.isEmpty()) {
                    throw IOException("Playlist contains no downloadable segments")
                }

                val totalSegments = parsed.segments.size
                val isFmp4 = parsed.initMapUrl != null
                val finalFileName = if (isFmp4 && entity.fileName.endsWith(".ts", true)) {
                    entity.fileName.dropLast(3) + ".mp4"
                } else {
                    entity.fileName
                }

                val keyCache = ConcurrentHashMap<String, ByteArray>()
                val segmentsCompleted = AtomicLong(0L)
                val speedBytes = AtomicLong(0L)

                reporterJob = launch {
                    var lastBytes = 0L
                    var lastMs = System.currentTimeMillis()
                    while (isActive && !cancelledIds.contains(id)) {
                        delay(500L)
                        bandwidthLimiter.setLimitKbps(settingsRepository.settings.first().globalSpeedLimitKbps)
                        val curBytes = downloadedTotal.get()
                        val now = System.currentTimeMillis()
                        val elapsedMs = (now - lastMs).coerceAtLeast(1L)
                        val speed = ((curBytes - lastBytes).coerceAtLeast(0L) * 1000L) / elapsedMs
                        lastBytes = curBytes
                        lastMs = now
                        speedBytes.set(speed)

                        val doneSegs = segmentsCompleted.get()
                        val estimatedTotal = if (doneSegs > 0L) {
                            maxOf(curBytes, (curBytes * totalSegments) / doneSegs)
                        } else {
                            0L
                        }
                        val latest = downloadDao.getById(id) ?: continue
                        if (latest.status == DownloadStatus.ACTIVE) {
                            downloadDao.upsert(
                                latest.copy(
                                    fileName = finalFileName,
                                    downloadedBytes = curBytes,
                                    totalBytes = estimatedTotal,
                                    speedBytesPerSec = speed
                                )
                            )
                        }
                    }
                }

                val initFile: File? = parsed.initMapUrl?.let { mapUrl ->
                    val f = File(stagingDir, "init.bin")
                    if (f.exists() && f.length() > 0L) {
                        downloadedTotal.addAndGet(f.length())
                        f
                    } else {
                        val bytes = downloadBytes(id, mapUrl, cleanHeaders)
                        f.writeBytes(bytes)
                        downloadedTotal.addAndGet(bytes.size.toLong())
                        networkMonitor.recordBytes(networkMonitor.isDefaultTransportCellular(), bytes.size.toLong())
                        f
                    }
                }

                val segFiles = arrayOfNulls<File>(totalSegments)
                val remainingSegments = mutableListOf<HlsSegment>()
                for (seg in parsed.segments) {
                    val existingSeg = File(stagingDir, "seg_${seg.index}.bin")
                    if (existingSeg.exists() && existingSeg.length() > 0L) {
                        segFiles[seg.index] = existingSeg
                        downloadedTotal.addAndGet(existingSeg.length())
                        segmentsCompleted.incrementAndGet()
                    } else {
                        remainingSegments.add(seg)
                    }
                }

                val workerCount = if (entity.turboMerge) {
                    8
                } else {
                    6
                }.coerceAtMost(remainingSegments.size.coerceAtLeast(1))
                val segQueue = java.util.concurrent.ConcurrentLinkedQueue(remainingSegments)
                coroutineScope {
                    (0 until workerCount).map { workerIdx ->
                        async(Dispatchers.IO) {
                            while (true) {
                                ensureActive()
                                if (cancelledIds.contains(id) || pausedIds.contains(id)) {
                                    throw CancellationException("Paused or cancelled")
                                }
                                val seg = segQueue.poll() ?: break
                                val wifi = networkMonitor.wifiNetwork
                                val cell = if (networkMonitor.isCellularCapReached()) null else networkMonitor.cellularNetwork
                                val workerTag = when {
                                    entity.turboMerge && wifi != null && cell != null -> {
                                        if (workerIdx % 2 == 0) 'W' else 'C'
                                    }
                                    wifi != null -> 'W'
                                    cell != null -> 'C'
                                    else -> 'D'
                                }
                                val (segClient, activeTag) = clientForTag(workerTag, workerIdx)
                                val raw = downloadBytes(id, seg.url, cleanHeaders, segClient) { chunkLen ->
                                    val billedCellular = when (activeTag) {
                                        'C' -> true
                                        'W' -> false
                                        else -> networkMonitor.isDefaultTransportCellular()
                                    }
                                    networkMonitor.recordBytes(billedCellular, chunkLen)
                                }
                                val plain = if (seg.keyUrl != null) {
                                    val keyBytes = keyCache[seg.keyUrl] ?: downloadBytes(id, seg.keyUrl, cleanHeaders, segClient).also {
                                        keyCache[seg.keyUrl] = it
                                    }
                                    decryptAes128(raw, keyBytes, seg.keyIv ?: sequenceToIv(seg.mediaSequence))
                                } else {
                                    raw
                                }
                                val segFile = File(stagingDir, "seg_${seg.index}.bin")
                                val tmpSeg = File(stagingDir, "seg_${seg.index}.bin.tmp")
                                tmpSeg.writeBytes(plain)
                                if (!tmpSeg.renameTo(segFile)) {
                                    segFile.writeBytes(plain)
                                    tmpSeg.delete()
                                }
                                segFiles[seg.index] = segFile
                                val len = plain.size.toLong()
                                downloadedTotal.addAndGet(len)
                                segmentsCompleted.incrementAndGet()
                                bandwidthLimiter.acquire(plain.size)
                            }
                        }
                    }.awaitAll()
                }

                reporterJob.cancelAndJoin()
                if (cancelledIds.contains(id) || pausedIds.contains(id)) {
                    throw CancellationException("Paused or cancelled")
                }

                val assembledFile = File(stagingDir, finalFileName)
                BufferedOutputStream(FileOutputStream(assembledFile), 64 * 1024).use { out ->
                    initFile?.inputStream()?.use { it.copyTo(out) }
                    for (segFile in segFiles) {
                        segFile?.inputStream()?.use { it.copyTo(out) }
                    }
                    out.flush()
                }

                val settings = settingsRepository.settings.first()
                val safUri = entity.customSafTreeUri ?: settings.safTreeUri
                val exportedUri = storageExporter.exportToDestination(
                    stagingFile = assembledFile,
                    displayName = finalFileName,
                    safTreeUri = safUri,
                    relativeSubdir = null
                ).getOrThrow()

                val finalBytes = assembledFile.length().takeIf { it > 0L } ?: downloadedTotal.get()
                val latest = downloadDao.getById(id) ?: entity
                val completed = latest.copy(
                    fileName = finalFileName,
                    status = DownloadStatus.COMPLETED,
                    totalBytes = finalBytes,
                    downloadedBytes = finalBytes,
                    speedBytesPerSec = 0L,
                    finalUri = exportedUri,
                    errorMessage = null
                )
                downloadDao.upsert(completed)
                completedSuccessfully = true
                notificationManager.showCompletedNotification(completed)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                runCatching { reporterJob?.cancelAndJoin() }
                if (!cancelledIds.contains(id) && !pausedIds.contains(id)) {
                    val latest = downloadDao.getById(id)
                    if (latest != null && latest.status != DownloadStatus.COMPLETED && latest.status != DownloadStatus.PAUSED) {
                        val errorEntity = latest.copy(
                            status = DownloadStatus.ERROR,
                            speedBytesPerSec = 0L,
                            errorMessage = t.message?.takeIf { it.isNotBlank() } ?: "Stream download failed"
                        )
                        downloadDao.upsert(errorEntity)
                        notificationManager.showErrorNotification(errorEntity)
                        notificationManager.requestImmediateRefresh()
                    }
                }
            } finally {
                reporterJob?.cancel()
                activeJobs.remove(id)
                if (completedSuccessfully || cancelledIds.contains(id)) {
                    runCatching { stagingDir.deleteRecursively() }
                }
            }
        }
        activeJobs[id] = job
    }

    private fun fetchAndParsePlaylist(
        downloadId: String,
        playlistUrl: String,
        headers: Map<String, String>
    ): HlsParsedPlaylist {
        val text = String(downloadBytes(downloadId, playlistUrl, headers), Charsets.UTF_8)
        val base = playlistUrl.toHttpUrlOrNull() ?: throw IOException("Invalid playlist URL")
        return parseM3u8(text, base)
    }

    private fun clientForTag(tag: Char, workerSlot: Int): Pair<OkHttpClient, Char> {
        val wifi = networkMonitor.wifiNetwork
        val cell = if (networkMonitor.isCellularCapReached()) null else networkMonitor.cellularNetwork
        val (targetNet, resolvedTag) = when (tag) {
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
        if (targetNet == null) return client to resolvedTag
        val handle = targetNet.networkHandle
        val key = handle to workerSlot
        val boundClient = boundClients[key] ?: client.newBuilder()
            .socketFactory(SlotBoundSocketFactory(targetNet, workerSlot))
            .dns(SlotBoundDns(targetNet, workerSlot))
            .build()
            .also { created ->
                if (boundClients.size > 64) boundClients.clear()
                boundClients[key] = created
            }
        return boundClient to resolvedTag
    }

    private class SlotBoundDns(
        private val network: android.net.Network,
        private val slot: Int
    ) : okhttp3.Dns {
        private val handle: Long = network.networkHandle
        override fun lookup(hostname: String): List<java.net.InetAddress> {
            return runCatching { network.getAllByName(hostname).toList() }
                .getOrElse { okhttp3.Dns.SYSTEM.lookup(hostname) }
        }
        override fun equals(other: Any?): Boolean =
            other is SlotBoundDns && handle == other.handle && slot == other.slot
        override fun hashCode(): Int = 31 * handle.hashCode() + slot
    }

    private class SlotBoundSocketFactory(
        private val network: android.net.Network,
        private val slot: Int
    ) : javax.net.SocketFactory() {
        private val handle: Long = network.networkHandle
        override fun equals(other: Any?): Boolean =
            other is SlotBoundSocketFactory && handle == other.handle && slot == other.slot
        override fun hashCode(): Int = 31 * handle.hashCode() + slot
        override fun createSocket(): java.net.Socket =
            java.net.Socket().apply { network.bindSocket(this) }
        override fun createSocket(host: String, port: Int): java.net.Socket =
            network.socketFactory.createSocket(host, port)
        override fun createSocket(host: String, port: Int, localHost: java.net.InetAddress, localPort: Int): java.net.Socket =
            network.socketFactory.createSocket(host, port, localHost, localPort)
        override fun createSocket(host: java.net.InetAddress, port: Int): java.net.Socket =
            network.socketFactory.createSocket(host, port)
        override fun createSocket(address: java.net.InetAddress, port: Int, localAddress: java.net.InetAddress, localPort: Int): java.net.Socket =
            network.socketFactory.createSocket(address, port, localAddress, localPort)
    }

    private fun downloadBytes(
        downloadId: String,
        url: String,
        headers: Map<String, String>,
        httpClient: OkHttpClient = client,
        onBytesRead: ((Long) -> Unit)? = null
    ): ByteArray {
        val reqBuilder = Request.Builder().url(url).get()
        headers.forEach { (k, v) ->
            if (!k.equals("Accept-Encoding", ignoreCase = true)) {
                reqBuilder.header(k, v)
            }
        }
        val call = httpClient.newCall(reqBuilder.build())
        val set = activeCalls.getOrPut(downloadId) { ConcurrentHashMap.newKeySet() }
        set.add(call)
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("HTTP ${resp.code} fetching $url")
                }
                val stream = resp.body?.byteStream() ?: throw IOException("Empty response body")
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val read = stream.read(buf)
                    if (read == -1) break
                    if (read > 0) {
                        out.write(buf, 0, read)
                        onBytesRead?.invoke(read.toLong())
                    }
                }
                return out.toByteArray()
            }
        } finally {
            set.remove(call)
        }
    }

    private fun cancelActiveCalls(id: String) {
        val set = activeCalls.remove(id) ?: return
        set.forEach { runCatching { it.cancel() } }
    }

    internal companion object {
        fun parseM3u8(content: String, baseUrl: HttpUrl): HlsParsedPlaylist {
            val lines = content.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            val isMaster = lines.any { it.startsWith("#EXT-X-STREAM-INF:") }
            if (isMaster) {
                val variants = mutableListOf<HlsVariant>()
                var pendingBw = 0L
                var pendingRes: String? = null
                var expectUri = false
                for (line in lines) {
                    if (line.startsWith("#EXT-X-SESSION-KEY:")) {
                        checkDrmTag(line)
                    } else if (line.startsWith("#EXT-X-STREAM-INF:")) {
                        pendingBw = Regex("""BANDWIDTH=(\d+)""").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                        pendingRes = Regex("""RESOLUTION=(\d+x\d+)""").find(line)?.groupValues?.get(1)
                        expectUri = true
                    } else if (!line.startsWith("#") && expectUri) {
                        val resolved = baseUrl.resolve(line)?.toString()
                        if (resolved != null) {
                            val height = pendingRes?.substringAfter('x')?.toIntOrNull()
                            val label = if (height != null) "${height}p" else if (pendingBw > 0) "${pendingBw / 1000} kbps" else "Stream"
                            variants.add(HlsVariant(resolved, pendingBw, pendingRes, label))
                        }
                        expectUri = false
                    }
                }
                return HlsParsedPlaylist(isMaster = true, variants = variants)
            }

            var mediaSeq = 0L
            var currentKeyUrl: String? = null
            var currentIv: ByteArray? = null
            var initMapUrl: String? = null
            val segments = mutableListOf<HlsSegment>()

            for (line in lines) {
                when {
                    line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                        mediaSeq = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                    }
                    line.startsWith("#EXT-X-KEY:") -> {
                        checkDrmTag(line)
                        val method = Regex("""METHOD=([^,\s]+)""").find(line)?.groupValues?.get(1).orEmpty()
                        if (method.equals("NONE", ignoreCase = true)) {
                            currentKeyUrl = null
                            currentIv = null
                        } else if (method.equals("AES-128", ignoreCase = true)) {
                            val uriRaw = Regex("""URI="([^"]+)"""").find(line)?.groupValues?.get(1)
                            currentKeyUrl = uriRaw?.let { baseUrl.resolve(it)?.toString() }
                            val ivHex = Regex("""IV=0[xX]([0-9a-fA-F]+)""").find(line)?.groupValues?.get(1)
                            currentIv = ivHex?.let(::hexToBytes16)
                        }
                    }
                    line.startsWith("#EXT-X-MAP:") -> {
                        val uriRaw = Regex("""URI="([^"]+)"""").find(line)?.groupValues?.get(1)
                        if (uriRaw != null) {
                            initMapUrl = baseUrl.resolve(uriRaw)?.toString()
                        }
                    }
                    !line.startsWith("#") -> {
                        val segUrl = baseUrl.resolve(line)?.toString() ?: continue
                        val idx = segments.size
                        segments.add(
                            HlsSegment(
                                index = idx,
                                url = segUrl,
                                keyUrl = currentKeyUrl,
                                keyIv = currentIv,
                                mediaSequence = mediaSeq + idx
                            )
                        )
                    }
                }
            }
            return HlsParsedPlaylist(
                isMaster = false,
                initMapUrl = initMapUrl,
                segments = segments
            )
        }

        private fun checkDrmTag(line: String) {
            val upper = line.uppercase()
            if (upper.contains("SAMPLE-AES") ||
                upper.contains("WIDEVINE") ||
                upper.contains("EDEF8BA9") ||
                upper.contains("FAIRPLAY") ||
                upper.contains("PLAYREADY")
            ) {
                throw IllegalStateException("DRM-protected streams cannot be downloaded")
            }
        }

        private fun hexToBytes16(hex: String): ByteArray {
            val padded = hex.padStart(32, '0').takeLast(32)
            return ByteArray(16) { i ->
                padded.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        }

        private fun sequenceToIv(seq: Long): ByteArray {
            return ByteBuffer.allocate(16).apply {
                putLong(0L)
                putLong(seq)
            }.array()
        }

        private fun decryptAes128(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            return cipher.doFinal(data)
        }
    }
}

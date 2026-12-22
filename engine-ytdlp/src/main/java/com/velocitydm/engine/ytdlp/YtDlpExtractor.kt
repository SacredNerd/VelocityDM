package com.velocitydm.engine.ytdlp

import android.content.Context
import com.velocitydm.core.storage.db.DownloadDao
import com.velocitydm.core.storage.db.DownloadEntity
import com.velocitydm.core.storage.export.StorageExporter
import com.velocitydm.core.storage.model.DownloadScheduleHelper
import com.velocitydm.core.storage.model.DownloadSourceType
import com.velocitydm.core.storage.model.DownloadStatus
import com.velocitydm.core.storage.prefs.SettingsRepository
import com.velocitydm.engine.aria2.DownloadForegroundService
import com.velocitydm.engine.aria2.DownloadNotificationManager
import com.velocitydm.engine.netmerge.NetworkMonitor
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

data class MediaFormatOption(
    val id: String,
    val label: String,
    val formatSelector: String,
    val isAudioOnly: Boolean = false,
    val estimatedBytes: Long = 0L
)

data class SocialMediaInfo(
    val url: String,
    val title: String,
    val extractor: String,
    val thumbnailUrl: String?,
    val durationSec: Int,
    val formats: List<MediaFormatOption>,
    val probeWarning: String? = null
)

@Singleton
class YtDlpExtractor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloadDao: DownloadDao,
    private val storageExporter: StorageExporter,
    private val settingsRepository: SettingsRepository,
    private val notificationManager: DownloadNotificationManager,
    private val networkMonitor: NetworkMonitor
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeIds = ConcurrentHashMap.newKeySet<String>()
    private val cancelledIds = ConcurrentHashMap.newKeySet<String>()

    fun isJobActive(id: String): Boolean = activeIds.contains(id)

    suspend fun cancel(id: String) = withContext(Dispatchers.IO) {
        cancelledIds.add(id)
        activeIds.remove(id)
        runCatching { YoutubeDL.getInstance().destroyProcessById(id) }
        runCatching { File(storageExporter.getStagingDir(), "yt_$id").deleteRecursively() }
        runCatching { File(storageExporter.getStagingDir(), "hls_$id").deleteRecursively() }
        downloadDao.deleteById(id)
        notificationManager.dismissForDownload(id)
    }

    @Volatile
    private var initialized = false

    @Volatile
    private var autoUpdatedOnce = false

    @Synchronized
    fun ensureInitialized(): Result<Unit> {
        if (initialized) return Result.success(Unit)
        return runCatching {
            YoutubeDL.getInstance().init(context)
            FFmpeg.getInstance().init(context)
            Aria2c.getInstance().init(context)
            initialized = true
        }
    }

    @Synchronized
    private fun tryAutoUpdateOnce(): Boolean {
        if (autoUpdatedOnce) return false
        autoUpdatedOnce = true
        return runCatching {
            YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel._STABLE)
            true
        }.getOrDefault(false)
    }

    private fun quickJsRuntimeOption(): String? {
        val lib = File(context.applicationInfo.nativeLibraryDir, "libqjs.so")
        return if (lib.exists()) "quickjs:${lib.absolutePath}" else null
    }

    suspend fun probeUrl(url: String, cookiesHeader: String? = null): Result<SocialMediaInfo> =
        withContext(Dispatchers.IO) {
            runSuspendCatching {
                ensureInitialized().getOrThrow()
                val safeCookie = sanitizeCookieHeader(cookiesHeader)

                fun buildProbeRequest(cookie: String?, extractorArgs: String? = null): YoutubeDLRequest =
                    YoutubeDLRequest(url).apply {
                        addOption("--no-playlist")
                        addOption("--no-check-certificates")
                        addOption("--no-warnings")
                        addOption("--skip-download")
                        quickJsRuntimeOption()?.let { addOption("--js-runtimes", it) }
                        if (!extractorArgs.isNullOrBlank()) {
                            addOption("--extractor-args", extractorArgs)
                        }
                        sanitizeCookieHeader(cookie)?.let { cleanCookie ->
                            addOption("--add-header", "Cookie:$cleanCookie")
                        }
                    }

                val info = try {
                    YoutubeDL.getInstance().getInfo(buildProbeRequest(safeCookie, null))
                } catch (firstErr: Exception) {
                    if (firstErr is CancellationException) throw firstErr
                    val noCookie = if (safeCookie != null) {
                        runSuspendCatching { YoutubeDL.getInstance().getInfo(buildProbeRequest(null, null)) }.getOrNull()
                    } else null

                    noCookie ?: runSuspendCatching {
                        YoutubeDL.getInstance().getInfo(
                            buildProbeRequest(null, "youtube:player_client=android_vr,tv_simply")
                        )
                    }.getOrNull() ?: run {
                        if (tryAutoUpdateOnce()) {
                            runSuspendCatching {
                                YoutubeDL.getInstance().getInfo(buildProbeRequest(null, null))
                            }.getOrElse {
                                YoutubeDL.getInstance().getInfo(
                                    buildProbeRequest(null, "youtube:player_client=android_vr,tv_simply")
                                )
                            }
                        } else {
                            throw firstErr
                        }
                    }
                }

                val allFormats = info.formats.orEmpty()
                val durationSec = info.duration.coerceAtLeast(0)
                val bestAudioBytes = allFormats
                    .filter {
                        it.vcodec.equals("none", ignoreCase = true) ||
                            (it.vcodec.isNullOrBlank() && !it.acodec.isNullOrBlank() && !it.acodec.equals("none", ignoreCase = true) && it.height <= 0)
                    }
                    .maxOfOrNull { fmt ->
                        val explicit = maxOf(fmt.fileSize, fmt.fileSizeApproximate).coerceAtLeast(0L)
                        if (explicit > 0L) explicit
                        else {
                            val kbps = if (fmt.abr > 0) fmt.abr else fmt.tbr
                            if (kbps > 0 && durationSec > 0) (kbps.toLong() * 1000L / 8L) * durationSec else 0L
                        }
                    }
                    ?: 0L

                fun estimateBytesForHeight(maxHeight: Int): Long {
                    val candidates = allFormats.filter { it.height in 1..maxHeight }
                    if (candidates.isEmpty()) return 0L
                    val videoFormat = candidates.maxWithOrNull(
                        compareBy<com.yausername.youtubedl_android.mapper.VideoFormat>(
                            { it.height },
                            { maxOf(it.fileSize, it.fileSizeApproximate).coerceAtLeast(0L) },
                            { it.tbr }
                        )
                    ) ?: return 0L
                    val explicitBytes = maxOf(videoFormat.fileSize, videoFormat.fileSizeApproximate)
                        .coerceAtLeast(0L)
                    val videoBytes = if (explicitBytes > 0L) {
                        explicitBytes
                    } else if (videoFormat.tbr > 0 && durationSec > 0) {
                        (videoFormat.tbr.toLong() * 1000L / 8L) * durationSec
                    } else {
                        0L
                    }
                    if (videoBytes <= 0L) return 0L
                    return if (videoFormat.acodec.equals("none", ignoreCase = true)) {
                        videoBytes + bestAudioBytes
                    } else {
                        videoBytes
                    }
                }

                val formats = buildList {
                    val heights = allFormats.mapNotNull { it.height.takeIf { h -> h > 0 } }.distinct().sortedDescending()
                    if (heights.any { it >= 2160 }) {
                        add(MediaFormatOption("2160p", "2160p 4K", "bestvideo[height<=2160]+bestaudio/best[height<=2160]/best", estimatedBytes = estimateBytesForHeight(2160)))
                    }
                    if (heights.any { it >= 1440 }) {
                        add(MediaFormatOption("1440p", "1440p 2K", "bestvideo[height<=1440]+bestaudio/best[height<=1440]/best", estimatedBytes = estimateBytesForHeight(1440)))
                    }
                    if (heights.any { it >= 1080 } || heights.isEmpty()) {
                        add(MediaFormatOption("1080p", "1080p HD", "bestvideo[height<=1080]+bestaudio/best[height<=1080]/best", estimatedBytes = estimateBytesForHeight(1080)))
                    }
                    if (heights.any { it >= 720 } || heights.isEmpty()) {
                        add(MediaFormatOption("720p", "720p", "bestvideo[height<=720]+bestaudio/best[height<=720]/best", estimatedBytes = estimateBytesForHeight(720)))
                    }
                    if (heights.any { it >= 480 } || heights.isEmpty()) {
                        add(MediaFormatOption("480p", "480p", "bestvideo[height<=480]+bestaudio/best[height<=480]/best", estimatedBytes = estimateBytesForHeight(480)))
                    }
                    if (heights.any { it >= 360 }) {
                        add(MediaFormatOption("360p", "360p", "bestvideo[height<=360]+bestaudio/best[height<=360]/best", estimatedBytes = estimateBytesForHeight(360)))
                    }
                    if (heights.isNotEmpty() && heights.none { it >= 360 }) {
                        val maxLowHeight = heights.first()
                        add(
                            MediaFormatOption(
                                "${maxLowHeight}p",
                                "${maxLowHeight}p",
                                "bestvideo[height<=$maxLowHeight]+bestaudio/best[height<=$maxLowHeight]/best",
                                estimatedBytes = estimateBytesForHeight(maxLowHeight)
                            )
                        )
                    }
                    add(MediaFormatOption("mp3", "MP3 Audio", "bestaudio/best", isAudioOnly = true, estimatedBytes = bestAudioBytes))
                    add(MediaFormatOption("m4a", "M4A Audio", "bestaudio[ext=m4a]/bestaudio", isAudioOnly = true, estimatedBytes = bestAudioBytes))
                }
                SocialMediaInfo(
                    url = url,
                    title = info.title ?: "Media Download",
                    extractor = info.extractorKey ?: "Social",
                    thumbnailUrl = info.thumbnail,
                    durationSec = info.duration,
                    formats = formats
                )
            }
        }

    suspend fun resolveDirectStreamUrl(
        url: String,
        isAudioOnly: Boolean,
        cookiesHeader: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        runSuspendCatching {
            ensureInitialized().getOrThrow()
            val selector = if (isAudioOnly) {
                "bestaudio[ext=m4a]/bestaudio/best"
            } else {
                "best[ext=mp4]/best"
            }
            val req = YoutubeDLRequest(url).apply {
                addOption("--no-playlist")
                addOption("--no-check-certificates")
                addOption("--no-warnings")
                addOption("--get-url")
                addOption("-f", selector)
                quickJsRuntimeOption()?.let { addOption("--js-runtimes", it) }
                sanitizeCookieHeader(cookiesHeader)?.let { cleanCookie ->
                    addOption("--add-header", "Cookie:$cleanCookie")
                }
            }
            val response = YoutubeDL.getInstance().execute(req, null, null)
            val streamUrl = response.out
                .lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
                ?: error("No playable stream URL returned")
            streamUrl
        }
    }

    suspend fun fastOEmbedProbe(url: String): SocialMediaInfo? = withContext(Dispatchers.IO) {
        if (!isYouTubeUrl(url)) return@withContext null

        runSuspendCatching {
            val encoded = URLEncoder.encode(url, "UTF-8")
            val conn = (URL("https://www.youtube.com/oembed?url=$encoded&format=json")
                .openConnection() as HttpURLConnection).apply {
                connectTimeout = 2500
                readTimeout = 2500
                requestMethod = "GET"
            }
            try {
                if (conn.responseCode !in 200..299) return@runSuspendCatching null
                if (conn.contentLengthLong > MAX_OEMBED_BYTES) return@runSuspendCatching null
                val body = conn.inputStream.use { readBoundedText(it, MAX_OEMBED_BYTES) }
                    ?: return@runSuspendCatching null
                val json = JSONObject(body)
                val title = json.optString("title").takeIf { it.isNotBlank() } ?: "YouTube Media"
                val thumb = json.optString("thumbnail_url").takeIf { it.isNotBlank() }
                SocialMediaInfo(
                    url = url,
                    title = title,
                    extractor = "YouTube",
                    thumbnailUrl = thumb,
                    durationSec = 0,
                    formats = listOf(
                        MediaFormatOption("2160p", "2160p 4K", "bestvideo[height<=2160]+bestaudio/best[height<=2160]/best"),
                        MediaFormatOption("1080p", "1080p HD", "bestvideo[height<=1080]+bestaudio/best[height<=1080]/best"),
                        MediaFormatOption("720p", "720p", "bestvideo[height<=720]+bestaudio/best[height<=720]/best"),
                        MediaFormatOption("480p", "480p", "bestvideo[height<=480]+bestaudio/best[height<=480]/best"),
                        MediaFormatOption("mp3", "MP3 Audio", "bestaudio/best", isAudioOnly = true),
                        MediaFormatOption("m4a", "M4A Audio", "bestaudio[ext=m4a]/bestaudio", isAudioOnly = true)
                    )
                )
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    fun fallbackSocialInfo(url: String, errorHint: String? = null): SocialMediaInfo {
        return SocialMediaInfo(
            url = url,
            title = "Media Download",
            extractor = "Social",
            thumbnailUrl = null,
            durationSec = 0,
            formats = listOf(
                MediaFormatOption("1080p", "1080p HD", "bestvideo[height<=1080]+bestaudio/best[height<=1080]/best"),
                MediaFormatOption("720p", "720p", "bestvideo[height<=720]+bestaudio/best[height<=720]/best"),
                MediaFormatOption("480p", "480p", "bestvideo[height<=480]+bestaudio/best[height<=480]/best"),
                MediaFormatOption("mp3", "MP3 Audio", "bestaudio/best", isAudioOnly = true),
                MediaFormatOption("m4a", "M4A Audio", "bestaudio[ext=m4a]/bestaudio", isAudioOnly = true)
            ),
            probeWarning = errorHint
        )
    }

    fun enqueueStreamUrlDownload(
        streamUrl: String,
        customFileName: String,
        headers: Map<String, String> = emptyMap(),
        turboMerge: Boolean = true,
        customSafTreeUri: String? = null,
        relativeSubdir: String? = null
    ): String {
        val id = UUID.randomUUID().toString()
        val rawBase = sanitizeOutputFileName(customFileName, "stream_${System.currentTimeMillis()}")
        val baseWithoutStreamExt = rawBase
            .replace(Regex("\\.(m3u8|mpd)$", RegexOption.IGNORE_CASE), "")
            .let { if (it == "." || it == ".." || it.isBlank()) "stream_${System.currentTimeMillis()}" else it }
        val finalName = if (baseWithoutStreamExt.endsWith(".mp4", ignoreCase = true) ||
            baseWithoutStreamExt.endsWith(".m4a", ignoreCase = true) ||
            baseWithoutStreamExt.endsWith(".mp3", ignoreCase = true)
        ) {
            baseWithoutStreamExt
        } else {
            "$baseWithoutStreamExt.mp4"
        }

        val cleanStreamHeaders = sanitizeHeadersMap(headers)
        val serializedHeaders = serializeHeadersJson(cleanStreamHeaders)

        scope.launch {
            cancelledIds.remove(id)
            activeIds.add(id)
            val terminalStateReached = AtomicBoolean(false)
            val progressMutex = Mutex()
            var jobDir: File? = null
            try {
                DownloadForegroundService.start(context)
                downloadDao.upsert(
                    DownloadEntity(
                        id = id,
                        url = streamUrl,
                        fileName = finalName,
                        totalBytes = 0L,
                        status = DownloadStatus.EXTRACTING,
                        sourceType = DownloadSourceType.SOCIAL_MEDIA,
                        turboMerge = turboMerge,
                        headersJson = serializedHeaders,
                        customSafTreeUri = customSafTreeUri,
                        connections = 8
                    )
                )
                notificationManager.requestImmediateRefresh()

                val result = runSuspendCatching {
                    ensureInitialized().getOrThrow()
                    val stagingDir = File(storageExporter.getStagingDir(), "hls_$id").apply { mkdirs() }
                    jobDir = stagingDir
                    val outputTemplate = File(stagingDir, "stream.%(ext)s").absolutePath
                    val speedCapKbps = settingsRepository.settings.first().globalSpeedLimitKbps
                    val req = YoutubeDLRequest(streamUrl).apply {
                        addOption("-o", outputTemplate)
                        addOption("--no-playlist")
                        addOption("--no-check-certificates")
                        addOption("--concurrent-fragments", "8")
                        addOption("--merge-output-format", "mp4")
                        if (speedCapKbps > 0) {
                            addOption("--limit-rate", "${speedCapKbps}K")
                        }
                        quickJsRuntimeOption()?.let { addOption("--js-runtimes", it) }
                        headers.forEach { (k, v) ->
                            val cleanKey = sanitizeHeaderName(k)
                            val cleanVal = sanitizeHeaderValue(v)
                            if (cleanKey != null && cleanVal != null) {
                                addOption("--add-header", "$cleanKey:$cleanVal")
                            }
                        }
                    }
                    val progressCallback: (Float, Long, String) -> Unit = { progress, _, line ->
                        val pct = progress.coerceIn(0f, 100f)
                        val parsedTotal = parseYtDlpSizeBytes(line)
                        val parsedSpeed = parseYtDlpSpeedBytes(line)
                        scope.launch {
                            progressMutex.withLock {
                                if (terminalStateReached.get() || cancelledIds.contains(id) || !activeIds.contains(id)) {
                                    return@withLock
                                }
                                val current = downloadDao.getById(id) ?: return@withLock
                                if (current.status != DownloadStatus.COMPLETED && current.status != DownloadStatus.ERROR) {
                                    val resolvedTotal = parsedTotal ?: current.totalBytes.takeIf { it > 0L } ?: 0L
                                    val resolvedDownloaded = if (resolvedTotal > 0L) {
                                        ((resolvedTotal * pct.toDouble()) / 100.0).toLong().coerceIn(0L, resolvedTotal)
                                    } else {
                                        current.downloadedBytes
                                    }
                                    downloadDao.upsert(
                                        current.copy(
                                            status = DownloadStatus.ACTIVE,
                                            totalBytes = resolvedTotal,
                                            downloadedBytes = resolvedDownloaded,
                                            speedBytesPerSec = parsedSpeed ?: current.speedBytesPerSec
                                        )
                                    )
                                }
                            }
                        }
                    }

                    val diskTickerJob: Job = launchDiskProgressMonitor(
                        id = id,
                        stagingDir = stagingDir,
                        progressMutex = progressMutex,
                        terminalStateReached = terminalStateReached
                    )
                    val response = try {
                        YoutubeDL.getInstance().execute(req, id, progressCallback)
                    } finally {
                        diskTickerJob.cancel()
                    }
                    val outFile = stagingDir.walkTopDown()
                        .filter { file ->
                            file.isFile &&
                                !file.name.endsWith(".part", ignoreCase = true) &&
                                !file.name.endsWith(".ytdl", ignoreCase = true) &&
                                file.extension.lowercase() in MEDIA_EXTENSIONS
                        }
                        .maxByOrNull { it.length() }
                        ?: run {
                            val diag = response.err.orEmpty().ifBlank { response.out.orEmpty() }.takeLast(200)
                            error("Stream output not produced${if (diag.isNotBlank()) ": $diag" else ""}")
                        }

                    if (cancelledIds.contains(id)) {
                        throw CancellationException("Download cancelled")
                    }

                    val settings = settingsRepository.settings.first()
                    val currentForExport = downloadDao.getById(id)
                    val effectiveSafUri = currentForExport?.customSafTreeUri ?: customSafTreeUri ?: settings.safTreeUri
                    val finalLength = outFile.length().coerceAtLeast(1L)
                    val exportedUri = storageExporter.exportToDestination(
                        stagingFile = outFile,
                        displayName = finalName,
                        safTreeUri = effectiveSafUri,
                        relativeSubdir = relativeSubdir
                    ).getOrThrow()

                    progressMutex.withLock {
                        terminalStateReached.set(true)
                        activeIds.remove(id)
                        if (!cancelledIds.contains(id)) {
                            val completedEntity = (downloadDao.getById(id) ?: DownloadEntity(
                                id = id,
                                url = streamUrl,
                                fileName = finalName,
                                totalBytes = finalLength,
                                downloadedBytes = finalLength,
                                status = DownloadStatus.COMPLETED,
                                sourceType = DownloadSourceType.SOCIAL_MEDIA,
                                turboMerge = turboMerge
                            )).copy(
                                fileName = finalName,
                                totalBytes = finalLength,
                                downloadedBytes = finalLength,
                                speedBytesPerSec = 0L,
                                status = DownloadStatus.COMPLETED,
                                finalUri = exportedUri.toString(),
                                errorMessage = null
                            )
                            downloadDao.upsert(completedEntity)
                            notificationManager.showCompletedNotification(completedEntity)
                        }
                    }
                }

                result.onFailure { err ->
                    progressMutex.withLock {
                        terminalStateReached.set(true)
                        activeIds.remove(id)
                        if (!cancelledIds.contains(id)) {
                            val existing = downloadDao.getById(id)
                            if (existing != null) {
                                downloadDao.upsert(
                                    existing.copy(
                                        status = DownloadStatus.ERROR,
                                        speedBytesPerSec = 0L,
                                        errorMessage = err.message ?: "Stream download failed"
                                    )
                                )
                                notificationManager.requestImmediateRefresh()
                            }
                        }
                    }
                }
            } finally {
                runCatching { jobDir?.deleteRecursively() }
                activeIds.remove(id)
                cancelledIds.remove(id)
            }
        }
        return id
    }

    fun enqueueDownload(
        info: SocialMediaInfo,
        selectedFormat: MediaFormatOption,
        customFileName: String,
        cookiesHeader: String? = null,
        turboMerge: Boolean = true,
        customSafTreeUri: String? = null
    ): String {
        val id = UUID.randomUUID().toString()
        val ext = when {
            selectedFormat.id == "m4a" -> "m4a"
            selectedFormat.isAudioOnly -> "mp3"
            else -> "mp4"
        }
        val cleanName = sanitizeOutputFileName(customFileName, "video")
        val finalName = if (cleanName.endsWith(".$ext", ignoreCase = true)) cleanName else "$cleanName.$ext"

        val safeCookie = sanitizeCookieHeader(cookiesHeader)
        val serializedHeaders = serializeHeadersJson(
            if (safeCookie != null) mapOf("Cookie" to safeCookie) else emptyMap()
        )

        scope.launch {
            cancelledIds.remove(id)
            activeIds.add(id)
            val terminalStateReached = AtomicBoolean(false)
            val progressMutex = Mutex()
            var jobDir: File? = null
            try {
                DownloadForegroundService.start(context)
                downloadDao.upsert(
                    DownloadEntity(
                        id = id,
                        url = info.url,
                        fileName = finalName,
                        totalBytes = selectedFormat.estimatedBytes.coerceAtLeast(0L),
                        status = DownloadStatus.EXTRACTING,
                        sourceType = DownloadSourceType.SOCIAL_MEDIA,
                        turboMerge = turboMerge,
                        thumbnailUrl = info.thumbnailUrl,
                        headersJson = serializedHeaders,
                        customSafTreeUri = customSafTreeUri,
                        connections = 4
                    )
                )
                notificationManager.requestImmediateRefresh()

                val result = runSuspendCatching {
                    ensureInitialized().getOrThrow()
                    val stagingDir = File(storageExporter.getStagingDir(), "yt_$id").apply { mkdirs() }
                    jobDir = stagingDir
                    val outputTemplate = File(stagingDir, "%(title).80s.%(ext)s").absolutePath

                    val speedCapKbps = settingsRepository.settings.first().globalSpeedLimitKbps
                    fun buildDownloadRequest(cookie: String?, extractorArgs: String? = null): YoutubeDLRequest =
                        YoutubeDLRequest(info.url).apply {
                            addOption("-f", selectedFormat.formatSelector)
                            addOption("-o", outputTemplate)
                            addOption("--no-playlist")
                            addOption("--no-check-certificates")
                            if (speedCapKbps > 0) {
                                addOption("--limit-rate", "${speedCapKbps}K")
                            }
                            quickJsRuntimeOption()?.let { addOption("--js-runtimes", it) }
                            if (!extractorArgs.isNullOrBlank()) {
                                addOption("--extractor-args", extractorArgs)
                            }
                            sanitizeCookieHeader(cookie)?.let { cleanCookie ->
                                addOption("--add-header", "Cookie:$cleanCookie")
                            }
                            if (selectedFormat.id == "m4a") {
                                addOption("--extract-audio")
                                addOption("--audio-format", "m4a")
                            } else if (selectedFormat.isAudioOnly) {
                                addOption("--extract-audio")
                                addOption("--audio-format", "mp3")
                            } else {
                                addOption("--merge-output-format", "mp4")
                            }
                            if (selectedFormat.isAudioOnly) {
                                addOption("--embed-thumbnail")
                                addOption("--convert-thumbnails", "jpg")
                                addOption("--embed-metadata")
                                addOption("--write-subs")
                                addOption("--write-auto-subs")
                                addOption("--sub-langs", "en.*,en,.*")
                                addOption("--sub-format", "lrc/srt/vtt/best")
                            }
                        }

                    val progressCallback: (Float, Long, String) -> Unit = { progress, _, line ->
                        val pct = progress.coerceIn(0f, 100f)
                        val parsedTotal = parseYtDlpSizeBytes(line)
                        val parsedSpeed = parseYtDlpSpeedBytes(line)
                        scope.launch {
                            progressMutex.withLock {
                                if (terminalStateReached.get() || cancelledIds.contains(id) || !activeIds.contains(id)) {
                                    return@withLock
                                }
                                val current = downloadDao.getById(id) ?: return@withLock
                                if (current.status != DownloadStatus.COMPLETED && current.status != DownloadStatus.ERROR) {
                                    val resolvedTotal = parsedTotal ?: current.totalBytes.takeIf { it > 0L } ?: 0L
                                    val resolvedDownloaded = if (resolvedTotal > 0L) {
                                        ((resolvedTotal * pct.toDouble()) / 100.0).toLong().coerceIn(0L, resolvedTotal)
                                    } else {
                                        current.downloadedBytes
                                    }
                                    downloadDao.upsert(
                                        current.copy(
                                            status = DownloadStatus.ACTIVE,
                                            totalBytes = resolvedTotal,
                                            downloadedBytes = resolvedDownloaded,
                                            speedBytesPerSec = parsedSpeed ?: current.speedBytesPerSec
                                        )
                                    )
                                }
                            }
                        }
                    }

                    val diskTickerJob: Job = launchDiskProgressMonitor(
                        id = id,
                        stagingDir = stagingDir,
                        progressMutex = progressMutex,
                        terminalStateReached = terminalStateReached
                    )
                    val response = try {
                        try {
                            YoutubeDL.getInstance().execute(buildDownloadRequest(safeCookie, null), id, progressCallback)
                        } catch (firstErr: Exception) {
                            if (firstErr is CancellationException) throw firstErr
                            val noCookie = if (safeCookie != null) {
                                runSuspendCatching {
                                    YoutubeDL.getInstance().execute(buildDownloadRequest(null, null), id, progressCallback)
                                }.getOrNull()
                            } else null

                            noCookie ?: runSuspendCatching {
                                YoutubeDL.getInstance().execute(
                                    buildDownloadRequest(null, "youtube:player_client=android_vr,tv_simply"),
                                    id,
                                    progressCallback
                                )
                            }.getOrNull() ?: run {
                                if (tryAutoUpdateOnce()) {
                                    runSuspendCatching {
                                        YoutubeDL.getInstance().execute(buildDownloadRequest(null, null), id, progressCallback)
                                    }.getOrElse {
                                        YoutubeDL.getInstance().execute(
                                            buildDownloadRequest(null, "youtube:player_client=android_vr,tv_simply"),
                                            id,
                                            progressCallback
                                        )
                                    }
                                } else {
                                    throw firstErr
                                }
                            }
                        }
                    } finally {
                        diskTickerJob.cancel()
                    }

                    val outFile = stagingDir.walkTopDown()
                        .filter { file ->
                            file.isFile &&
                                !file.name.endsWith(".part", ignoreCase = true) &&
                                !file.name.endsWith(".ytdl", ignoreCase = true) &&
                                file.extension.lowercase() in MEDIA_EXTENSIONS
                        }
                        .maxByOrNull { it.length() }
                        ?: run {
                            val diag = response.err.orEmpty().ifBlank { response.out.orEmpty() }.takeLast(200)
                            error("Output file not produced by yt-dlp${if (diag.isNotBlank()) ": $diag" else ""}")
                        }

                    if (cancelledIds.contains(id)) {
                        throw CancellationException("Download cancelled")
                    }

                    val exportName = if (cleanName.equals("Media Download", ignoreCase = true) || cleanName == "video") {
                        sanitizeOutputFileName(outFile.name, finalName)
                    } else {
                        finalName
                    }

                    val settings = settingsRepository.settings.first()
                    val currentForExport = downloadDao.getById(id)
                    val effectiveSafUri = currentForExport?.customSafTreeUri ?: customSafTreeUri ?: settings.safTreeUri

                    val lyricsText = if (selectedFormat.isAudioOnly) {
                        resolveAudioLyrics(stagingDir, exportName, info.title)
                    } else {
                        null
                    }
                    if (selectedFormat.isAudioOnly && !lyricsText.isNullOrBlank()) {
                        embedLyricsWithFfmpeg(outFile, lyricsText)
                    }

                    val finalLength = outFile.length().coerceAtLeast(1L)

                    val exportedUri = storageExporter.exportToDestination(
                        stagingFile = outFile,
                        displayName = exportName,
                        safTreeUri = effectiveSafUri
                    ).getOrThrow()

                    if (selectedFormat.isAudioOnly && !lyricsText.isNullOrBlank()) {
                        val lrcBase = exportName.substringBeforeLast('.').ifBlank { "lyrics" }
                        runCatching {
                            storageExporter.exportCompanionTextFile(
                                content = lyricsText,
                                displayName = "$lrcBase.lrc",
                                mimeType = "text/plain",
                                safTreeUri = effectiveSafUri
                            )
                        }
                    }

                    progressMutex.withLock {
                        terminalStateReached.set(true)
                        activeIds.remove(id)
                        val current = downloadDao.getById(id)
                        if (current != null && !cancelledIds.contains(id)) {
                            val completedEntity = current.copy(
                                fileName = exportName,
                                status = DownloadStatus.COMPLETED,
                                totalBytes = finalLength,
                                downloadedBytes = finalLength,
                                speedBytesPerSec = 0L,
                                finalUri = exportedUri,
                                errorMessage = null
                            )
                            downloadDao.upsert(completedEntity)
                            notificationManager.showCompletedNotification(completedEntity)
                        }
                    }
                }

                result.onFailure { err ->
                    progressMutex.withLock {
                        terminalStateReached.set(true)
                        activeIds.remove(id)
                        if (!cancelledIds.contains(id)) {
                            val current = downloadDao.getById(id)
                            if (current != null) {
                                val reason = err.message?.takeIf { it.isNotBlank() }
                                    ?: "${err::class.java.simpleName}: yt-dlp extraction failed"
                                downloadDao.upsert(
                                    current.copy(
                                        status = DownloadStatus.ERROR,
                                        speedBytesPerSec = 0L,
                                        errorMessage = reason
                                    )
                                )
                                notificationManager.requestImmediateRefresh()
                            }
                        }
                    }
                }
            } finally {
                runCatching { jobDir?.deleteRecursively() }
                activeIds.remove(id)
                cancelledIds.remove(id)
            }
        }
        return id
    }

    suspend fun enqueueQueuedSocial(
        info: SocialMediaInfo,
        selectedFormat: MediaFormatOption,
        customFileName: String,
        cookiesHeader: String?,
        turboMerge: Boolean,
        customSafTreeUri: String? = null,
        scheduledForLater: Boolean = false
    ): String {
        val id = UUID.randomUUID().toString()
        val ext = when {
            selectedFormat.id == "m4a" -> "m4a"
            selectedFormat.isAudioOnly -> "mp3"
            else -> "mp4"
        }
        val cleanName = sanitizeOutputFileName(customFileName, "video")
        val finalName = if (cleanName.endsWith(".$ext", ignoreCase = true)) cleanName else "$cleanName.$ext"
        val safeCookie = sanitizeCookieHeader(cookiesHeader)
        val headerMap = buildMap {
            if (safeCookie != null) put("Cookie", safeCookie)
            if (scheduledForLater) put(DownloadScheduleHelper.INTERNAL_SCHEDULED_KEY, "true")
        }
        val serializedHeaders = serializeHeadersJson(headerMap)
        downloadDao.upsert(
            DownloadEntity(
                id = id,
                url = info.url,
                fileName = finalName,
                totalBytes = selectedFormat.estimatedBytes.coerceAtLeast(0L),
                downloadedBytes = 0L,
                speedBytesPerSec = 0L,
                status = DownloadStatus.QUEUED,
                sourceType = DownloadSourceType.SOCIAL_MEDIA,
                turboMerge = turboMerge,
                thumbnailUrl = info.thumbnailUrl,
                headersJson = serializedHeaders,
                customSafTreeUri = customSafTreeUri,
                connections = 4
            )
        )
        return id
    }

    private fun launchDiskProgressMonitor(
        id: String,
        stagingDir: File,
        progressMutex: Mutex,
        terminalStateReached: AtomicBoolean
    ): Job = scope.launch {
        networkMonitor.startMonitoring()
        var lastDiskBytes = 0L
        var lastTickMs = System.currentTimeMillis()
        while (isActive && !terminalStateReached.get() && activeIds.contains(id) && !cancelledIds.contains(id)) {
            delay(500L)
            if (terminalStateReached.get() || cancelledIds.contains(id)) break
            val diskBytes = runCatching {
                stagingDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            }.getOrDefault(0L)
            val now = System.currentTimeMillis()
            val elapsedMs = (now - lastTickMs).coerceAtLeast(1L)
            val delta = (diskBytes - lastDiskBytes).coerceAtLeast(0L)
            if (diskBytes > lastDiskBytes) {
                lastDiskBytes = diskBytes
            }
            lastTickMs = now
            if (delta > 0L) {
                networkMonitor.recordBytes(networkMonitor.isDefaultTransportCellular(), delta)
            }
            val diskSpeed = (delta * 1000L) / elapsedMs
            if (diskBytes > 0L || diskSpeed > 0L) {
                progressMutex.withLock {
                    if (terminalStateReached.get() || cancelledIds.contains(id) || !activeIds.contains(id)) {
                        return@withLock
                    }
                    val current = downloadDao.getById(id) ?: return@withLock
                    if (current.status != DownloadStatus.COMPLETED && current.status != DownloadStatus.ERROR) {
                        val effectiveDownloaded = maxOf(current.downloadedBytes, diskBytes)
                        val effectiveSpeed = if (diskSpeed > 0L) maxOf(current.speedBytesPerSec, diskSpeed) else current.speedBytesPerSec
                        downloadDao.upsert(
                            current.copy(
                                status = if (effectiveDownloaded > 0L) DownloadStatus.ACTIVE else current.status,
                                downloadedBytes = effectiveDownloaded,
                                speedBytesPerSec = effectiveSpeed
                            )
                        )
                    }
                }
            }
        }
    }

    fun retryEntity(entity: DownloadEntity) {
        val cleanUrlPath = entity.url.substringBefore('?').substringBefore('#').lowercase()
        val isStreamManifest = cleanUrlPath.endsWith(".m3u8") || cleanUrlPath.endsWith(".mpd")
        if (isStreamManifest) {
            scope.launch {
                downloadDao.deleteById(entity.id)
                notificationManager.dismissForDownload(entity.id)
                enqueueStreamUrlDownload(
                    streamUrl = entity.url,
                    customFileName = entity.fileName,
                    turboMerge = entity.turboMerge,
                    customSafTreeUri = entity.customSafTreeUri
                )
            }
            return
        }
        val storedHeaders = parseHeadersJson(entity.headersJson)
        val isHlsOrDash = entity.url.substringBefore('#').substringBefore('?').lowercase().let {
            it.endsWith(".m3u8") || it.endsWith(".mpd")
        }
        if (isHlsOrDash) {
            scope.launch {
                downloadDao.deleteById(entity.id)
                notificationManager.dismissForDownload(entity.id)
                enqueueStreamUrlDownload(
                    streamUrl = entity.url,
                    customFileName = entity.fileName,
                    headers = storedHeaders,
                    turboMerge = entity.turboMerge,
                    customSafTreeUri = entity.customSafTreeUri
                )
            }
            return
        }
        val storedCookie = storedHeaders.entries.firstOrNull { it.key.equals("Cookie", ignoreCase = true) }?.value
        val lower = entity.fileName.lowercase()
        val format = when {
            lower.endsWith(".mp3") -> MediaFormatOption("mp3", "MP3 Audio", "bestaudio/best", isAudioOnly = true)
            lower.endsWith(".m4a") -> MediaFormatOption("m4a", "M4A Audio", "bestaudio[ext=m4a]/bestaudio", isAudioOnly = true)
            else -> MediaFormatOption("1080p", "1080p HD", "bestvideo[height<=1080]+bestaudio/best[height<=1080]/best")
        }
        val info = SocialMediaInfo(
            url = entity.url,
            title = entity.fileName.substringBeforeLast('.').ifBlank { "Media Download" },
            extractor = "Social",
            thumbnailUrl = entity.thumbnailUrl,
            durationSec = 0,
            formats = listOf(format)
        )
        scope.launch {
            downloadDao.deleteById(entity.id)
            notificationManager.dismissForDownload(entity.id)
            enqueueDownload(
                info = info,
                selectedFormat = format,
                customFileName = entity.fileName,
                cookiesHeader = storedCookie,
                turboMerge = entity.turboMerge,
                customSafTreeUri = entity.customSafTreeUri
            )
        }
    }

    suspend fun updateYtDlp(): Result<String> = withContext(Dispatchers.IO) {
        runSuspendCatching {
            ensureInitialized().getOrThrow()
            val status = YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel._STABLE)
            status?.name ?: "UP_TO_DATE"
        }
    }

    private fun resolveAudioLyrics(jobDir: File, exportName: String, infoTitle: String): String? {
        val subtitleFiles = jobDir.walkTopDown().filter { it.isFile }.toList()
        val lrcFile = subtitleFiles.firstOrNull { it.extension.equals("lrc", ignoreCase = true) }
        if (lrcFile != null) {
            val text = runCatching { lrcFile.readText(Charsets.UTF_8).trim() }.getOrNull()
            if (!text.isNullOrBlank()) return text
        }

        val timedSubFile = subtitleFiles.firstOrNull { it.extension.equals("srt", ignoreCase = true) }
            ?: subtitleFiles.firstOrNull { it.extension.equals("vtt", ignoreCase = true) }
        if (timedSubFile != null) {
            val raw = runCatching { timedSubFile.readText(Charsets.UTF_8) }.getOrNull()
            val converted = raw?.let(::convertSrtOrVttToLrc)
            if (!converted.isNullOrBlank()) return converted
        }

        val cleanedFromFile = cleanTitleForLyricsSearch(exportName.substringBeforeLast('.'))
        if (cleanedFromFile.isNotBlank()) {
            fetchLyricsFromLrcLib(cleanedFromFile)?.let { return it }
        }
        val cleanedFromInfo = cleanTitleForLyricsSearch(infoTitle)
        if (cleanedFromInfo.isNotBlank() && !cleanedFromInfo.equals(cleanedFromFile, ignoreCase = true)) {
            fetchLyricsFromLrcLib(cleanedFromInfo)?.let { return it }
        }
        return null
    }

    private fun cleanTitleForLyricsSearch(rawTitle: String): String {
        return rawTitle
            .replace('_', ' ')
            .replace(LYRICS_NOISE_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim(' ', '-', '|', '_')
    }

    private fun convertSrtOrVttToLrc(raw: String): String? {
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.lines()
        val lrcLines = mutableListOf<String>()
        var lastEmittedText = ""

        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            val match = CUE_TIMESTAMP_REGEX.find(line)
            if (match == null) {
                i++
                continue
            }
            val hours = match.groupValues[1].toIntOrNull() ?: 0
            val minutes = match.groupValues[2].toIntOrNull() ?: 0
            val seconds = match.groupValues[3].toIntOrNull() ?: 0
            val millisStr = match.groupValues[4].padEnd(3, '0').take(3)
            val centis = (millisStr.toIntOrNull() ?: 0) / 10
            val totalMinutes = hours * 60 + minutes
            val timestamp = String.format(Locale.US, "[%02d:%02d.%02d]", totalMinutes, seconds, centis)

            i++
            val cueParts = mutableListOf<String>()
            while (i < lines.size) {
                val contentLine = lines[i].trim()
                if (contentLine.isEmpty()) break
                if (CUE_TIMESTAMP_REGEX.containsMatchIn(contentLine)) break
                val stripped = contentLine
                    .replace(HTML_TAG_REGEX, "")
                    .replace("&amp;", "&")
                    .replace("&lt;", "<")
                    .replace("&gt;", ">")
                    .replace("&nbsp;", " ")
                    .replace(WHITESPACE_REGEX, " ")
                    .trim()
                if (stripped.isNotBlank() && stripped != lastEmittedText) {
                    cueParts.add(stripped)
                }
                i++
            }
            val cueText = cueParts.joinToString(" ").trim()
            if (cueText.isNotBlank() && cueText != lastEmittedText) {
                lrcLines.add("$timestamp $cueText")
                lastEmittedText = cueText
            }
        }
        return lrcLines.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    private fun fetchLyricsFromLrcLib(query: String): String? {
        return runSuspendCatching {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val conn = (URL("https://lrclib.net/api/search?q=$encoded")
                .openConnection() as HttpURLConnection).apply {
                connectTimeout = 3500
                readTimeout = 3500
                requestMethod = "GET"
                setRequestProperty("User-Agent", "VelocityDM/1.0")
            }
            try {
                if (conn.responseCode !in 200..299) return@runSuspendCatching null
                if (conn.contentLengthLong > MAX_LYRICS_BYTES) return@runSuspendCatching null
                val body = conn.inputStream.use { readBoundedText(it, MAX_LYRICS_BYTES) }
                    ?: return@runSuspendCatching null
                val arr = JSONArray(body)
                if (arr.length() == 0) return@runSuspendCatching null
                var firstPlain: String? = null
                for (idx in 0 until minOf(arr.length(), 5)) {
                    val item = arr.optJSONObject(idx) ?: continue
                    val synced = item.optString("syncedLyrics")
                        .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                    if (synced != null) return@runSuspendCatching synced.trim()
                    if (firstPlain == null) {
                        firstPlain = item.optString("plainLyrics")
                            .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                            ?.trim()
                    }
                }
                firstPlain
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun embedLyricsWithFfmpeg(audioFile: File, lyricsText: String) {
        runSuspendCatching {
            val ffmpegBin = File(context.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/bin/ffmpeg")
            if (!ffmpegBin.exists() || !ffmpegBin.canExecute()) return@runSuspendCatching

            val parent = audioFile.parentFile ?: return@runSuspendCatching
            val tempOut = File(parent, "tagged_${audioFile.name}")
            val logFile = File(parent, "ffmpeg_lyrics.log")
            try {
                val pb = ProcessBuilder(
                    ffmpegBin.absolutePath,
                    "-y",
                    "-i", audioFile.absolutePath,
                    "-c", "copy",
                    "-map", "0",
                    "-metadata", "lyrics=$lyricsText",
                    tempOut.absolutePath
                ).apply {
                    redirectErrorStream(true)
                    redirectOutput(logFile)
                    val libDirs = listOfNotNull(
                        ffmpegBin.parentFile?.parentFile?.let { File(it, "lib").absolutePath },
                        context.applicationInfo.nativeLibraryDir
                    ).joinToString(":")
                    if (libDirs.isNotBlank()) {
                        environment()["LD_LIBRARY_PATH"] = libDirs
                    }
                }
                val process = pb.start()
                val finished = process.waitFor(15, TimeUnit.SECONDS)
                if (!finished) {
                    process.destroyForcibly()
                    runCatching { process.waitFor(2, TimeUnit.SECONDS) }
                    return@runSuspendCatching
                }
                if (process.exitValue() == 0 && tempOut.exists() && tempOut.length() > 0L) {
                    if (!tempOut.renameTo(audioFile)) {
                        tempOut.copyTo(audioFile, overwrite = true)
                    }
                }
            } finally {
                tempOut.delete()
                logFile.delete()
            }
        }
    }

    private fun parseYtDlpSizeBytes(line: String): Long? {
        val match = SIZE_REGEX.find(line) ?: return null
        val value = match.groupValues[1].toDoubleOrNull() ?: return null
        val unit = match.groupValues[2]
        return (value * unitMultiplier(unit)).toLong().takeIf { it > 0L }
    }

    private fun parseYtDlpSpeedBytes(line: String): Long? {
        val match = SPEED_REGEX.find(line) ?: return null
        val value = match.groupValues[1].toDoubleOrNull() ?: return null
        val unit = match.groupValues[2]
        return (value * unitMultiplier(unit)).toLong().takeIf { it >= 0L }
    }

    private fun unitMultiplier(unit: String): Long {
        return when (unit.lowercase()) {
            "b" -> 1L
            "kb" -> 1000L
            "kib" -> 1024L
            "mb" -> 1000L * 1000L
            "mib" -> 1024L * 1024L
            "gb" -> 1000L * 1000L * 1000L
            "gib" -> 1024L * 1024L * 1024L
            else -> 1L
        }
    }

    private inline fun <T> runSuspendCatching(block: () -> T): Result<T> {
        return try {
            Result.success(block())
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun sanitizeHeaderName(name: String): String? {
        val cleaned = name.replace(CONTROL_CHARS_REGEX, "").trim()
        if (cleaned.isEmpty() || cleaned.startsWith("__") || cleaned.startsWith("-")) return null
        if (!HEADER_NAME_REGEX.matches(cleaned)) return null
        return cleaned
    }

    private fun sanitizeHeaderValue(value: String): String? {
        val cleaned = value.replace(CONTROL_CHARS_REGEX, "").trim()
        return cleaned.takeIf { it.isNotEmpty() }
    }

    private fun sanitizeCookieHeader(cookie: String?): String? {
        if (cookie == null) return null
        return sanitizeHeaderValue(cookie)
    }

    private fun sanitizeHeadersMap(headers: Map<String, String>): Map<String, String> = buildMap {
        headers.forEach { (k, v) ->
            val cleanKey = sanitizeHeaderName(k)
            val cleanVal = sanitizeHeaderValue(v)
            if (cleanKey != null && cleanVal != null) {
                put(cleanKey, cleanVal)
            }
        }
    }

    private fun serializeHeadersJson(headers: Map<String, String>): String? {
        if (headers.isEmpty()) return null
        return JSONObject(headers).toString()
    }

    private fun parseHeadersJson(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = obj.optString(key, "")
                    val cleanKey = sanitizeHeaderName(key)
                    val cleanVal = sanitizeHeaderValue(value)
                    if (cleanKey != null && cleanVal != null) {
                        put(cleanKey, cleanVal)
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun sanitizeOutputFileName(raw: String, fallback: String): String {
        val cleaned = raw
            .replace(CONTROL_CHARS_REGEX, "")
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim()
        return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") fallback else cleaned
    }

    private fun isYouTubeUrl(url: String): Boolean {
        val host = runCatching { URI(url.trim()).host }.getOrNull()?.lowercase() ?: return false
        return host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be"
    }

    private fun readBoundedText(input: InputStream, maxBytes: Int): String? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    companion object {
        private const val MAX_OEMBED_BYTES = 256 * 1024
        private const val MAX_LYRICS_BYTES = 512 * 1024
        private val CONTROL_CHARS_REGEX = Regex("[\\r\\n\\u0000]")
        private val HEADER_NAME_REGEX = Regex("^[!#$%&'*+\\-.^_`|~0-9A-Za-z]+$")
        private val SIZE_REGEX = Regex("""of\s+~?\s*([\d.]+)\s*(B|KiB|MiB|GiB|KB|MB|GB)""", RegexOption.IGNORE_CASE)
        private val SPEED_REGEX = Regex("""at\s+~?\s*([\d.]+)\s*(B|KiB|MiB|GiB|KB|MB|GB)/s""", RegexOption.IGNORE_CASE)
        private val MEDIA_EXTENSIONS = setOf("mp3", "m4a", "mp4", "mkv", "webm", "opus", "aac", "flac", "ogg")
        private val CUE_TIMESTAMP_REGEX = Regex("""(?:(\d{1,2}):)?(\d{2}):(\d{2})[.,](\d{2,3})\s*-->""")
        private val HTML_TAG_REGEX = Regex("""<[^>]+>""")
        private val WHITESPACE_REGEX = Regex("""\s+""")
        private val LYRICS_NOISE_REGEX = Regex(
            """(\(|\[)\s*(official\s*(music\s*)?(video|audio|lyric\s*video|visualizer)|lyrics?|lyric\s*video|hd|4k|hq|audio|video|explicit|remastered|feat\.?[^)\]]*)\s*(\)|\])""",
            RegexOption.IGNORE_CASE
        )
    }
}

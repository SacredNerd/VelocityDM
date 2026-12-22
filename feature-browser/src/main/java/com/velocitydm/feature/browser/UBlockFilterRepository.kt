package com.velocitydm.feature.browser

import android.content.Context
import android.webkit.WebResourceRequest
import com.velocitydm.core.storage.prefs.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.inject.Inject
import javax.inject.Singleton

data class FilterListSource(
    val id: String,
    val fileName: String,
    val title: String,
    val url: String,
    val isAdultList: Boolean = false
)

data class FilterUpdateResult(
    val updatedCount: Int,
    val failedNames: List<String>,
    val totalRules: Int,
    val adultHosts: Int
)

data class InferredResourceType(
    val type: FilterResourceType,
    val isAmbiguousSubresource: Boolean = false
)

@Singleton
class UBlockFilterRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository
) {
    val engine = UBlockFilterEngine()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loadMutex = Mutex()

    @Volatile
    private var initialized = false

    @Volatile
    private var adultLoaded = false

    @Volatile
    var latestAdBlockEnabled: Boolean = true
        private set

    @Volatile
    var latestAdultBlockEnabled: Boolean = false
        private set

    private val _isUpdating = MutableStateFlow(false)
    val isUpdating: StateFlow<Boolean> = _isUpdating.asStateFlow()

    private val _statusText = MutableStateFlow<String?>(null)
    val statusText: StateFlow<String?> = _statusText.asStateFlow()

    private val storageDir: File
        get() = File(context.filesDir, "ublock_lists").apply {
            if (!exists()) mkdirs()
        }

    init {
        scope.launch {
            ensureInitialized()
            settingsRepository.settings
                .map { it.adBlockEnabled to it.blockAdultContent }
                .distinctUntilChanged()
                .collect { (adBlock, blockAdult) ->
                    latestAdBlockEnabled = adBlock
                    latestAdultBlockEnabled = blockAdult
                    loadMutex.withLock {
                        if (blockAdult && !adultLoaded) {
                            loadAdultListLocked()
                        } else if (!blockAdult && adultLoaded) {
                            engine.clearAdultHosts()
                            adultLoaded = false
                        }
                    }
                }
        }
    }

    fun ensureAdultLoadedBlocking() {
        ensureInitializedBlocking()
        if (adultLoaded) return
        runBlocking {
            withContext(Dispatchers.IO) {
                loadMutex.withLock {
                    if (!adultLoaded) {
                        loadAdultListLocked()
                    }
                }
            }
        }
    }
    fun ensureInitializedBlocking() {
        if (initialized) return
        runBlocking {
            ensureInitialized()
        }
    }

    suspend fun ensureInitialized() {
        if (initialized) return
        withContext(Dispatchers.IO) {
            loadMutex.withLock {
                if (initialized) return@withLock
                val currentSettings = settingsRepository.settings.first()
                latestAdBlockEnabled = currentSettings.adBlockEnabled
                latestAdultBlockEnabled = currentSettings.blockAdultContent

                loadAdListsLocked()
                if (currentSettings.blockAdultContent) {
                    loadAdultListLocked()
                }
                if (engine.totalRuleCount > 0 && currentSettings.filterListsRuleCount != engine.totalRuleCount) {
                    settingsRepository.setFilterListsMeta(
                        lastUpdatedMs = currentSettings.filterListsLastUpdatedMs,
                        ruleCount = engine.totalRuleCount
                    )
                }
                initialized = true
            }
        }
    }

    suspend fun updateAllFilterLists(): Result<FilterUpdateResult> = withContext(Dispatchers.IO) {
        if (_isUpdating.value) {
            return@withContext Result.failure(IllegalStateException("Update already in progress"))
        }
        _isUpdating.value = true
        var updatedCount = 0
        val failed = mutableListOf<String>()

        try {
            for (source in FILTER_SOURCES) {
                _statusText.value = "Updating ${source.title}..."
                val ok = downloadAndSaveGzipped(source)
                if (ok) {
                    updatedCount++
                } else {
                    failed.add(source.title)
                }
            }

            if (updatedCount == 0) {
                val errMsg = "Unable to download filter lists"
                _statusText.value = errMsg
                return@withContext Result.failure(IllegalStateException(errMsg))
            }

            _statusText.value = "Compiling uBlock rules..."
            loadMutex.withLock {
                loadAdListsLocked()
                if (settingsRepository.settings.first().blockAdultContent) {
                    loadAdultListLocked()
                }
                initialized = true
            }

            val totalRules = engine.totalRuleCount
            settingsRepository.setFilterListsMeta(
                lastUpdatedMs = System.currentTimeMillis(),
                ruleCount = totalRules
            )
            _statusText.value = null
            Result.success(
                FilterUpdateResult(
                    updatedCount = updatedCount,
                    failedNames = failed,
                    totalRules = totalRules,
                    adultHosts = engine.adultHostCount
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            _statusText.value = "Update failed: ${t.message}"
            Result.failure(t)
        } finally {
            _isUpdating.value = false
        }
    }

    private fun loadAdListsLocked() {
        val adSources = FILTER_SOURCES.filter { !it.isAdultList }
        engine.loadFilterLists(sequence {
            for (source in adSources) {
                val reader = openListReader(source.fileName) ?: continue
                reader.useLines { seq ->
                    yieldAll(seq)
                }
            }
        })
    }

    private fun loadAdultListLocked() {
        val adultSources = FILTER_SOURCES.filter { it.isAdultList }
        if (adultSources.isEmpty()) return
        engine.loadAdultHosts(sequence {
            for (adultSource in adultSources) {
                val reader = openListReader(adultSource.fileName) ?: continue
                reader.useLines { seq ->
                    yieldAll(seq)
                }
            }
        })
        adultLoaded = true
    }

    /**
     * Reads downloaded gzipped lists from `filesDir/ublock_lists/<name>.gz` first,
     * falling back to bundled APK assets (`ublock/<name>.gzbin`, `.gz`, or plain `.txt`
     * in case AAPT stripped `.gz`).
     */
    private fun openListReader(fileName: String): BufferedReader? {
        val localFile = File(storageDir, fileName)
        if (localFile.exists() && localFile.length() > 64) {
            val stream = runCatching {
                GZIPInputStream(FileInputStream(localFile))
            }.getOrNull()
            if (stream != null) {
                return BufferedReader(InputStreamReader(stream, Charsets.UTF_8), 32 * 1024)
            }
        }

        val plainName = fileName.removeSuffix(".gz")
        val assetCandidates: List<Pair<String, Boolean>> = listOf(
            "ublock/$plainName.gzbin" to true,
            "ublock/$fileName" to true,
            "ublock/$plainName" to false
        )
        for ((assetPath, gzipped) in assetCandidates) {
            val raw: InputStream = runCatching { context.assets.open(assetPath) }.getOrNull() ?: continue
            val reader = try {
                val stream = if (gzipped) GZIPInputStream(raw) else raw
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8), 32 * 1024)
            } catch (_: Throwable) {
                runCatching { raw.close() }
                null
            }
            if (reader != null) return reader
        }
        return null
    }

    private fun downloadAndSaveGzipped(source: FilterListSource): Boolean {
        val tmpFile = File(storageDir, "${source.fileName}.tmp")
        val targetFile = File(storageDir, source.fileName)
        return runCatching {
            val conn = (URL(source.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 20_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) VelocityDM/1.0")
                setRequestProperty("Accept", "text/plain, */*")
                setRequestProperty("Accept-Encoding", "gzip")
            }
            try {
                if (conn.responseCode !in 200..299) {
                    return false
                }
                val isGzippedResp = conn.contentEncoding?.contains("gzip", ignoreCase = true) == true
                val input = if (isGzippedResp) GZIPInputStream(conn.inputStream) else conn.inputStream
                val bytes = input.use { it.readBytes() }
                if (bytes.size < 256) return false
                val head = String(bytes, 0, minOf(bytes.size, 256), Charsets.UTF_8).trimStart().lowercase()
                if (head.startsWith("<!doctype html") || head.startsWith("<html")) return false

                GZIPOutputStream(FileOutputStream(tmpFile)).use { gzOut ->
                    gzOut.write(bytes)
                }
                if (tmpFile.exists() && tmpFile.length() > 32) {
                    if (targetFile.exists()) targetFile.delete()
                    if (!tmpFile.renameTo(targetFile)) {
                        tmpFile.copyTo(targetFile, overwrite = true)
                        tmpFile.delete()
                    }
                    true
                } else {
                    tmpFile.delete()
                    false
                }
            } finally {
                conn.disconnect()
            }
        }.getOrElse {
            runCatching { tmpFile.delete() }
            false
        }
    }

    companion object {
        val FILTER_SOURCES: List<FilterListSource> = listOf(
            FilterListSource(
                id = "ublock-filters",
                fileName = "filters.min.txt.gz",
                title = "uBlock filters",
                url = "https://ublockorigin.github.io/uAssetsCDN/filters/filters.min.txt"
            ),
            FilterListSource(
                id = "ublock-privacy",
                fileName = "privacy.min.txt.gz",
                title = "uBlock Privacy",
                url = "https://ublockorigin.github.io/uAssetsCDN/filters/privacy.min.txt"
            ),
            FilterListSource(
                id = "ublock-quick-fixes",
                fileName = "quick-fixes.min.txt.gz",
                title = "uBlock Quick Fixes",
                url = "https://ublockorigin.github.io/uAssetsCDN/filters/quick-fixes.min.txt"
            ),
            FilterListSource(
                id = "ublock-badware",
                fileName = "badware.min.txt.gz",
                title = "uBlock Badware",
                url = "https://ublockorigin.github.io/uAssetsCDN/filters/badware.min.txt"
            ),
            FilterListSource(
                id = "ublock-unbreak",
                fileName = "unbreak.min.txt.gz",
                title = "uBlock Unbreak",
                url = "https://ublockorigin.github.io/uAssetsCDN/filters/unbreak.min.txt"
            ),
            FilterListSource(
                id = "easylist",
                fileName = "easylist.txt.gz",
                title = "EasyList",
                url = "https://ublockorigin.github.io/uAssetsCDN/thirdparties/easylist.txt"
            ),
            FilterListSource(
                id = "easyprivacy",
                fileName = "easyprivacy.txt.gz",
                title = "EasyPrivacy",
                url = "https://ublockorigin.github.io/uAssetsCDN/thirdparties/easyprivacy.txt"
            ),
            FilterListSource(
                id = "peter-lowe",
                fileName = "peterlowe.txt.gz",
                title = "Peter Lowe Ads",
                url = "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&showintro=1&mimetype=plaintext"
            ),
            FilterListSource(
                id = "adult-hosts",
                fileName = "porn_hosts.txt.gz",
                title = "Adult Blocklist",
                url = "https://raw.githubusercontent.com/StevenBlack/hosts/master/alternates/porn-only/hosts",
                isAdultList = true
            ),
            FilterListSource(
                id = "hagezi-nsfw",
                fileName = "hagezi_nsfw.txt.gz",
                title = "HaGeZi NSFW",
                url = "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/domains/nsfw.txt",
                isAdultList = true
            ),
            FilterListSource(
                id = "oisd-nsfw",
                fileName = "oisd_nsfw.txt.gz",
                title = "OISD NSFW",
                url = "https://nsfw.oisd.nl/domainswild2",
                isAdultList = true
            )
        )

        fun inferResourceType(request: WebResourceRequest, url: String): InferredResourceType {
            if (request.isForMainFrame) {
                return InferredResourceType(FilterResourceType.DOCUMENT, isAmbiguousSubresource = false)
            }
            val headers = request.requestHeaders ?: emptyMap()
            val secFetchDest = headers.entries.firstOrNull { it.key.equals("Sec-Fetch-Dest", ignoreCase = true) }?.value?.lowercase()
            when (secFetchDest) {
                "script" -> return InferredResourceType(FilterResourceType.SCRIPT)
                "image" -> return InferredResourceType(FilterResourceType.IMAGE)
                "style" -> return InferredResourceType(FilterResourceType.STYLESHEET)
                "iframe", "frame" -> return InferredResourceType(FilterResourceType.SUBDOCUMENT)
                "video", "audio" -> return InferredResourceType(FilterResourceType.MEDIA)
                "font" -> return InferredResourceType(FilterResourceType.FONT)
                "empty" -> {
                    val hasRange = headers.keys.any { it.equals("Range", ignoreCase = true) }
                    return if (hasRange) {
                        InferredResourceType(FilterResourceType.MEDIA)
                    } else {
                        InferredResourceType(FilterResourceType.XHR)
                    }
                }
                "document" -> return InferredResourceType(FilterResourceType.DOCUMENT)
            }
            val hasRange = headers.keys.any { it.equals("Range", ignoreCase = true) }
            val accept = headers.entries.firstOrNull { it.key.equals("Accept", ignoreCase = true) }?.value?.lowercase().orEmpty()
            if (accept.contains("text/css")) return InferredResourceType(FilterResourceType.STYLESHEET)
            if (accept.contains("image/")) return InferredResourceType(FilterResourceType.IMAGE)
            if (accept.contains("video/") || accept.contains("audio/")) return InferredResourceType(FilterResourceType.MEDIA)
            if (accept.contains("text/html") || accept.contains("application/xhtml")) {
                return InferredResourceType(FilterResourceType.SUBDOCUMENT)
            }
            if (accept.contains("application/json")) {
                return InferredResourceType(FilterResourceType.XHR)
            }

            val clean = url.lowercase().substringBefore('?').substringBefore('#')
            return when {
                clean.endsWith(".js") || clean.endsWith(".mjs") -> InferredResourceType(FilterResourceType.SCRIPT)
                clean.endsWith(".css") -> InferredResourceType(FilterResourceType.STYLESHEET)
                clean.endsWith(".png") || clean.endsWith(".jpg") || clean.endsWith(".jpeg") ||
                    clean.endsWith(".gif") || clean.endsWith(".webp") || clean.endsWith(".svg") ||
                    clean.endsWith(".ico") -> InferredResourceType(FilterResourceType.IMAGE)
                clean.endsWith(".woff") || clean.endsWith(".woff2") || clean.endsWith(".ttf") ||
                    clean.endsWith(".otf") -> InferredResourceType(FilterResourceType.FONT)
                clean.endsWith(".mp4") || clean.endsWith(".webm") || clean.endsWith(".m3u8") ||
                    clean.endsWith(".mpd") || clean.endsWith(".mp3") || clean.endsWith(".m4a") ||
                    clean.endsWith(".ts") || clean.endsWith(".m4s") || clean.endsWith(".cmfv") ||
                    clean.endsWith(".cmfa") || clean.endsWith(".aac") || clean.endsWith(".ogg") ||
                    clean.endsWith(".opus") || clean.endsWith(".flac") || clean.endsWith(".wav") ||
                    clean.endsWith(".mkv") || clean.endsWith(".mov") || clean.endsWith(".avi") ||
                    hasRange -> {
                    InferredResourceType(FilterResourceType.MEDIA)
                }
                else -> InferredResourceType(FilterResourceType.OTHER, isAmbiguousSubresource = true)
            }
        }

        fun buildAdultBlockedHtml(blockedUrl: String): String {
            val rawHost = UBlockFilterEngine.extractHost(blockedUrl) ?: "this site"
            val safeHost = rawHost
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;")
            return """
                <!doctype html>
                <html>
                <head>
                  <meta name="viewport" content="width=device-width, initial-scale=1.0">
                  <title>Blocked by Adult Filter</title>
                  <style>
                    body { margin:0; padding:24px; background:#0D0D0D; color:#F5F5F5; font-family:system-ui,-apple-system,sans-serif; display:flex; align-items:center; justify-content:center; min-height:100vh; box-sizing:border-box; }
                    .card { max-width:380px; width:100%; background:#161616; border:1px solid #2A2A2A; border-radius:16px; padding:24px; text-align:center; }
                    .badge { display:inline-block; padding:4px 10px; border-radius:999px; background:rgba(255,82,82,0.14); color:#FF5252; border:1px solid rgba(255,82,82,0.45); font-size:11px; font-weight:700; letter-spacing:1px; margin-bottom:14px; }
                    h1 { margin:0 0 8px 0; font-size:18px; color:#FFFFFF; }
                    p { margin:0 0 18px 0; font-size:13px; color:#9E9E9E; line-height:1.5; word-break:break-word; }
                    button { background:#00E676; color:#0D0D0D; border:none; border-radius:10px; padding:10px 18px; font-size:13px; font-weight:700; cursor:pointer; }
                  </style>
                </head>
                <body>
                  <div class="card">
                    <div class="badge">ADULT FILTER ACTIVE</div>
                    <h1>Website Blocked</h1>
                    <p>Access to <strong>$safeHost</strong> is blocked by VelocityDM's Adult Content Filter. You can manage this in Settings.</p>
                    <button onclick="if (history.length > 1) history.back(); else location.href='about:blank';">Go Back</button>
                  </div>
                </body>
                </html>
            """.trimIndent()
        }
    }
}

package com.velocitydm.feature.browser

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class GrabberMediaType(val label: String) {
    ALL("ALL"),
    VIDEO("VIDEO"),
    AUDIO("AUDIO"),
    STREAM("STREAM"),
    IMAGE("IMAGE"),
    FILE("FILE")
}

enum class GrabberSortField(val label: String) {
    NAME("NAME"),
    SIZE("SIZE"),
    TYPE("TYPE")
}

enum class GrabberSizeFilter(val label: String, val minBytes: Long) {
    ANY("ANY", 0L),
    GT_1MB(">1 MB", 1024L * 1024L),
    GT_10MB(">10 MB", 10L * 1024L * 1024L),
    GT_50MB(">50 MB", 50L * 1024L * 1024L),
    GT_100MB(">100 MB", 100L * 1024L * 1024L)
}

data class GrabbedMediaItem(
    val url: String,
    val fileName: String,
    val type: GrabberMediaType,
    val mimeType: String? = null,
    val sizeBytes: Long? = null,
    val folderPath: String = "",
    val sourcePageUrl: String? = null
)

data class GrabCrawlProgress(
    val pagesScanned: Int = 0,
    val foldersFound: Int = 0,
    val itemsFound: Int = 0,
    val isRunning: Boolean = false
)

/**
 * Crawls a webpage and its same-host subpages/directories for non-DRM media & downloadable files,
 * probes file sizes, computes relative folder hierarchy, and provides sort/filter utilities
 * for batch downloading files and folders.
 */
object SiteGrabber {

    private val AUDIO_EXT = setOf(
        ".mp3", ".m4a", ".aac", ".flac", ".ogg", ".opus", ".wav", ".wma", ".weba", ".alac", ".aiff"
    )
    private val VIDEO_EXT = setOf(
        ".mp4", ".m4v", ".webm", ".mkv", ".mov", ".avi", ".flv", ".3gp", ".ts", ".m2ts"
    )
    private val STREAM_EXT = setOf(".m3u8", ".mpd")
    private val IMAGE_EXT = setOf(
        ".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp", ".avif", ".tiff"
    )
    private val FILE_EXT = setOf(
        ".zip", ".rar", ".7z", ".tar", ".gz", ".bz2", ".xz", ".apk", ".xapk", ".pdf",
        ".epub", ".mobi", ".cbz", ".cbr", ".exe", ".msi", ".dmg", ".iso", ".torrent",
        ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx", ".csv", ".json", ".srt", ".ass"
    )

    private val SEGMENT_NAMES = Regex("""^(?:seg|chunk|frag)[_-]?\d+\.(?:ts|m4s|cmfv|cmfa)$""", RegexOption.IGNORE_CASE)

    private val TAG_ATTRS_REGEX = Regex(
        """<(?:a|source|video|audio|img|track|embed)\b([^>]*)>""",
        setOf(RegexOption.IGNORE_CASE)
    )

    private val ATTR_URL_REGEX = Regex(
        """\b(?:href|src|data-src|data-url|data-href)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""",
        setOf(RegexOption.IGNORE_CASE)
    )

    private val PAGE_SKIP_EXT = setOf(
        ".css", ".js", ".mjs", ".ico", ".woff", ".woff2", ".ttf", ".eot", ".map", ".svg"
    )

    private val SCRIPT_OR_PAGE_EXT = setOf(
        ".php", ".asp", ".aspx", ".jsp", ".cgi", ".do", ".html", ".htm"
    )

    data class ExtractedLinks(
        val mediaItems: List<GrabbedMediaItem>,
        val crawlTargets: List<String>
    )

    fun classifyGrabUrl(
        rawUrl: String,
        startRootUrl: String,
        sourcePageUrl: String,
        mimeType: String? = null,
        suggestedName: String? = null
    ): GrabbedMediaItem? {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) return null
        if (MediaSniffer.isDrmUrl(trimmed)) return null

        val cleanPath = trimmed.lowercase(Locale.US).substringBefore("?").substringBefore("#")
        val lastSeg = cleanPath.substringAfterLast('/', "")
        if (SEGMENT_NAMES.matches(lastSeg)) return null
        if (PAGE_SKIP_EXT.any { cleanPath.endsWith(it) }) return null

        val normalizedMime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }
        val type = resolveGrabType(cleanPath, trimmed.lowercase(Locale.US), normalizedMime)
            ?: return null

        // Skip tiny inline tracker pixels unless explicitly image file extension
        if (type == GrabberMediaType.IMAGE && (lastSeg.contains("pixel") || lastSeg.contains("beacon"))) {
            return null
        }

        val fileName = deriveCleanFileName(trimmed, suggestedName, type)
        val folderPath = computeRelativeFolder(startRootUrl, trimmed)
        return GrabbedMediaItem(
            url = trimmed,
            fileName = fileName,
            type = type,
            mimeType = normalizedMime,
            sizeBytes = null,
            folderPath = folderPath,
            sourcePageUrl = sourcePageUrl
        )
    }

    private fun resolveGrabType(
        cleanPath: String,
        lowerFullUrl: String,
        lowerMime: String?
    ): GrabberMediaType? {
        return when {
            VIDEO_EXT.any { cleanPath.endsWith(it) } -> GrabberMediaType.VIDEO
            AUDIO_EXT.any { cleanPath.endsWith(it) } -> GrabberMediaType.AUDIO
            STREAM_EXT.any { cleanPath.endsWith(it) } -> GrabberMediaType.STREAM
            IMAGE_EXT.any { cleanPath.endsWith(it) } -> GrabberMediaType.IMAGE
            FILE_EXT.any { cleanPath.endsWith(it) } -> GrabberMediaType.FILE
            lowerMime != null -> when {
                lowerMime.startsWith("video/") -> GrabberMediaType.VIDEO
                lowerMime.startsWith("audio/") -> GrabberMediaType.AUDIO
                lowerMime.contains("mpegurl") || lowerMime.contains("dash+xml") -> GrabberMediaType.STREAM
                lowerMime.startsWith("image/") && !lowerMime.contains("svg") -> GrabberMediaType.IMAGE
                lowerMime.startsWith("application/zip") ||
                    lowerMime.startsWith("application/x-") ||
                    lowerMime == "application/pdf" ||
                    lowerMime == "application/octet-stream" ||
                    lowerMime == "application/vnd.android.package-archive" -> GrabberMediaType.FILE
                else -> null
            }
            hasFormatParam(lowerFullUrl, VIDEO_EXT) -> GrabberMediaType.VIDEO
            hasFormatParam(lowerFullUrl, AUDIO_EXT) -> GrabberMediaType.AUDIO
            hasFormatParam(lowerFullUrl, STREAM_EXT) -> GrabberMediaType.STREAM
            else -> null
        }
    }

    private fun hasFormatParam(lowerFullUrl: String, extensions: Set<String>): Boolean {
        val query = lowerFullUrl.substringBefore("#").substringAfter("?", "")
        if (query.isEmpty()) return false
        val pairs = query.split('&')
        return extensions.any { ext ->
            val bare = ext.removePrefix(".")
            pairs.any { pair ->
                val key = pair.substringBefore('=', "")
                val value = pair.substringAfter('=', "").let { rawVal ->
                    runCatching { URLDecoder.decode(rawVal.replace("+", "%2B"), "UTF-8") }
                        .getOrDefault(rawVal)
                        .lowercase(Locale.US)
                }
                (key == "format" || key == "ext" || key == "type") && value == bare
            }
        }
    }

    internal fun extractFromHtml(
        html: String,
        pageUrl: String,
        startRootUrl: String
    ): ExtractedLinks {
        val baseUri = parseUriLenient(pageUrl) ?: return ExtractedLinks(emptyList(), emptyList())
        val startHost = parseHost(startRootUrl)
        val media = LinkedHashMap<String, GrabbedMediaItem>()
        val targets = LinkedHashSet<String>()

        for (tagMatch in TAG_ATTRS_REGEX.findAll(html)) {
            val attrs = tagMatch.groupValues[1]
            for (match in ATTR_URL_REGEX.findAll(attrs)) {
                val rawRef = (match.groupValues[1].ifEmpty { match.groupValues[2].ifEmpty { match.groupValues[3] } })
                    .trim()
                    .replace("&amp;", "&")
                    .replace("&#38;", "&")
                if (rawRef.isEmpty() ||
                    rawRef.startsWith("#") ||
                    rawRef.startsWith("javascript:", ignoreCase = true) ||
                    rawRef.startsWith("mailto:", ignoreCase = true) ||
                    rawRef.startsWith("data:", ignoreCase = true)
                ) continue

                // Ignore parent directory up-navigation links in Apache/Nginx directory listings
                if (rawRef == "../" || rawRef == ".." || rawRef == "/" || rawRef.startsWith("?C=")) continue

                val resolved = resolveUrlLenient(baseUri, rawRef)
                    ?.substringBefore("#")
                    ?: continue
                if (!resolved.startsWith("http://", ignoreCase = true) &&
                    !resolved.startsWith("https://", ignoreCase = true)
                ) continue
                if (MediaSniffer.isDrmUrl(resolved)) continue

                val grabbed = classifyGrabUrl(resolved, startRootUrl, pageUrl)
                if (grabbed != null) {
                    media.putIfAbsent(grabbed.url, grabbed)
                    continue
                }

                if (isCrawlableTarget(resolved, startHost, startRootUrl)) {
                    targets.add(resolved)
                }
            }
        }
        return ExtractedLinks(media.values.toList(), targets.toList())
    }

    private fun isCrawlableTarget(
        resolvedUrl: String,
        startHost: String,
        startRootUrl: String
    ): Boolean {
        if (startHost.isEmpty()) return false
        val host = parseHost(resolvedUrl)
        if (host != startHost) return false
        val cleanPath = resolvedUrl.lowercase(Locale.US).substringBefore("?").substringBefore("#")
        if (PAGE_SKIP_EXT.any { cleanPath.endsWith(it) }) return false
        val isDirOrPage = resolvedUrl.substringBefore("?").endsWith("/") ||
            cleanPath.endsWith(".html") ||
            cleanPath.endsWith(".htm") ||
            cleanPath.endsWith(".php") ||
            !cleanPath.substringAfterLast('/', "").contains('.')
        return isDirOrPage && !isParentDirectoryUrl(resolvedUrl, startRootUrl)
    }

    private fun parseUriLenient(rawUrl: String): URI? {
        return runCatching { URI(rawUrl) }.getOrNull()
            ?: runCatching { URI(rawUrl.replace(" ", "%20")) }.getOrNull()
    }

    private fun resolveUrlLenient(baseUri: URI, rawRef: String): String? {
        return runCatching { baseUri.resolve(rawRef).toString() }.getOrNull()
            ?: runCatching { baseUri.resolve(rawRef.replace(" ", "%20")).toString() }.getOrNull()
    }

    private fun parseHost(rawUrl: String): String {
        return parseUriLenient(rawUrl)?.host?.lowercase(Locale.US)
            ?: runCatching { URL(rawUrl).host?.lowercase(Locale.US) }.getOrNull().orEmpty()
    }

    private fun isParentDirectoryUrl(candidate: String, rootUrl: String): Boolean {
        val cPath = parseUriLenient(candidate)?.path ?: "/"
        val rPath = parseUriLenient(rootUrl)?.path ?: "/"
        val normalizedRoot = rPath.substringBeforeLast("/", "")
        if (normalizedRoot.isEmpty()) return false
        val cDir = if (cPath.endsWith("/")) cPath else "$cPath/"
        val rDir = "$normalizedRoot/"
        return cDir.length < rDir.length && rDir.startsWith(cDir)
    }

    internal fun computeRelativeFolder(startRootUrl: String, fileUrl: String): String {
        val rootUri = parseUriLenient(startRootUrl)
        val fileUri = parseUriLenient(fileUrl)
        if (rootUri == null || fileUri == null) return ""

        val rootHost = rootUri.host?.lowercase(Locale.US).orEmpty()
        val fileHost = fileUri.host?.lowercase(Locale.US).orEmpty()
        if (fileHost != rootHost && fileHost.isNotBlank()) {
            return sanitizePathSegment(fileHost)
        }

        val rootDir = (rootUri.path ?: "/").let { p ->
            if (p.endsWith("/")) p else p.substringBeforeLast("/", "") + "/"
        }
        val fileDir = (fileUri.path ?: "/").substringBeforeLast("/", "") + "/"

        val rel = if (fileDir.startsWith(rootDir)) {
            fileDir.removePrefix(rootDir)
        } else {
            fileDir.trimStart('/')
        }.trim('/')

        if (rel.isEmpty()) return ""
        return rel.split('/')
            .mapNotNull { seg ->
                if (seg.isBlank()) return@mapNotNull null
                val decoded = runCatching {
                    URLDecoder.decode(seg.replace("+", "%2B"), "UTF-8")
                }.getOrDefault(seg).trim()
                val safe = sanitizePathSegment(decoded)
                safe.takeIf { it.isNotBlank() && it != "." && it != ".." }
            }
            .joinToString("/")
    }

    private fun sanitizePathSegment(segment: String): String {
        return segment
            .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_")
            .trim()
    }

    private fun deriveCleanFileName(
        url: String,
        suggestedName: String?,
        type: GrabberMediaType
    ): String {
        val rawSeg = url.substringBefore("?").substringBefore("#").substringAfterLast("/", "")
        val decoded = runCatching {
            URLDecoder.decode(rawSeg.replace("+", "%2B"), "UTF-8")
        }.getOrDefault(rawSeg).trim()
        val safeSeg = sanitizePathSegment(decoded)
        val isScript = type != GrabberMediaType.FILE &&
            SCRIPT_OR_PAGE_EXT.any { safeSeg.lowercase(Locale.US).endsWith(it) }
        if (safeSeg.isNotBlank() && safeSeg.contains('.') && safeSeg != "." && safeSeg != ".." && !isScript) {
            return safeSeg
        }
        val cleanTitle = suggestedName?.trim()
            ?.let(::sanitizePathSegment)
            ?.trim('.', ' ')
            ?.take(60)
            ?.takeIf { it.isNotBlank() }
        val ext = when (type) {
            GrabberMediaType.VIDEO -> ".mp4"
            GrabberMediaType.AUDIO -> ".mp3"
            GrabberMediaType.STREAM -> ".m3u8"
            GrabberMediaType.IMAGE -> ".jpg"
            GrabberMediaType.FILE, GrabberMediaType.ALL -> ".bin"
        }
        return if (cleanTitle != null) "$cleanTitle$ext" else "grab_${url.hashCode().toUInt()}$ext"
    }

    suspend fun crawlSite(
        startUrl: String,
        seedItems: List<GrabbedMediaItem>,
        domUrls: List<String>,
        maxDepth: Int,
        cookies: String?,
        userAgent: String?,
        maxPages: Int = 35,
        cookieProvider: (String) -> String? = { null },
        onUpdate: (List<GrabbedMediaItem>, GrabCrawlProgress) -> Unit
    ): List<GrabbedMediaItem> = withContext(Dispatchers.IO) {
        val found = ConcurrentHashMap<String, GrabbedMediaItem>()
        seedItems.forEach { found.putIfAbsent(it.url, it) }

        val queuedTargets = ArrayDeque<Pair<String, Int>>()
        val enqueuedUrls = HashSet<String>()
        val visitedPages = HashSet<String>()
        val cleanStart = startUrl.substringBefore("#")
        enqueuedUrls.add(cleanStart)

        // Process links captured directly from active WebView DOM first
        val startHost = parseHost(startUrl)
        for (raw in domUrls) {
            val clean = raw.trim().substringBefore("#")
            if (!clean.startsWith("http://", ignoreCase = true) &&
                !clean.startsWith("https://", ignoreCase = true)
            ) continue
            val item = classifyGrabUrl(clean, startUrl, startUrl)
            if (item != null) {
                found.putIfAbsent(item.url, item)
            } else if (maxDepth > 0 &&
                isCrawlableTarget(clean, startHost, startUrl) &&
                enqueuedUrls.add(clean)
            ) {
                queuedTargets.add(clean to 1)
            }
        }

        // Always fetch startUrl HTML too in case page has raw directory links or lazy attributes
        queuedTargets.addFirst(cleanStart to 0)

        var pagesScanned = 0
        fun emitSnapshot(running: Boolean) {
            val list = found.values.toList()
            val foldersCount = list.map { it.folderPath }.filter { it.isNotEmpty() }.distinct().size
            onUpdate(
                list,
                GrabCrawlProgress(
                    pagesScanned = pagesScanned,
                    foldersFound = foldersCount,
                    itemsFound = list.size,
                    isRunning = running
                )
            )
        }

        emitSnapshot(running = true)

        while (queuedTargets.isNotEmpty() && pagesScanned < maxPages) {
            currentCoroutineContext().ensureActive()
            val (pageUrl, depth) = queuedTargets.removeFirst()
            val cleanPage = pageUrl.substringBefore("#")
            if (!visitedPages.add(cleanPage)) continue

            val pageCookies = cookieProvider(cleanPage) ?: cookies
            val html = fetchHtmlIfText(cleanPage, pageCookies, userAgent, startUrl)
            pagesScanned++
            if (html != null) {
                val extracted = extractFromHtml(html, cleanPage, startUrl)
                extracted.mediaItems.forEach { item ->
                    found.putIfAbsent(item.url, item)
                }
                if (depth < maxDepth) {
                    extracted.crawlTargets.forEach { nextUrl ->
                        val cleanNext = nextUrl.substringBefore("#")
                        if (!visitedPages.contains(cleanNext) && enqueuedUrls.add(cleanNext)) {
                            queuedTargets.addLast(nextUrl to (depth + 1))
                        }
                    }
                }
            }
            emitSnapshot(running = true)
        }

        // Probe file sizes (Content-Length) in bounded parallel batches for non-stream items
        val probeTargets = found.values.filter { it.sizeBytes == null && it.type != GrabberMediaType.STREAM }
        val semaphore = Semaphore(8)
        coroutineScope {
            probeTargets.map { item ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        currentCoroutineContext().ensureActive()
                        val itemCookies = cookieProvider(item.url) ?: cookies
                        val size = probeContentLength(item.url, itemCookies, userAgent, item.sourcePageUrl ?: startUrl)
                        if (size != null && size > 0L) {
                            found[item.url] = item.copy(sizeBytes = size)
                        }
                    }
                }
            }.awaitAll()
        }

        val finalList = found.values.toList()
        emitSnapshot(running = false)
        finalList
    }

    private fun fetchHtmlIfText(
        url: String,
        cookies: String?,
        userAgent: String?,
        referer: String?
    ): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 5_000
                readTimeout = 6_000
                if (!userAgent.isNullOrBlank()) setRequestProperty("User-Agent", userAgent)
                if (!cookies.isNullOrBlank()) setRequestProperty("Cookie", cookies)
                if (!referer.isNullOrBlank()) setRequestProperty("Referer", referer)
            }
            if (conn.responseCode !in 200..299) return null
            val contentType = conn.contentType?.lowercase(Locale.US).orEmpty()
            if (contentType.isNotBlank() &&
                !contentType.contains("text/html") &&
                !contentType.contains("application/xhtml")
            ) {
                return null
            }
            conn.inputStream.bufferedReader().use { reader ->
                val buf = CharArray(8192)
                val sb = StringBuilder()
                var total = 0
                while (total < 1_000_000) {
                    val read = reader.read(buf)
                    if (read <= 0) break
                    sb.append(buf, 0, read)
                    total += read
                }
                sb.toString()
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun probeContentLength(
        url: String,
        cookies: String?,
        userAgent: String?,
        referer: String?
    ): Long? {
        // Try HEAD first
        val headLen = runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                instanceFollowRedirects = true
                connectTimeout = 3_500
                readTimeout = 3_500
                setRequestProperty("Accept-Encoding", "identity")
                if (!userAgent.isNullOrBlank()) setRequestProperty("User-Agent", userAgent)
                if (!cookies.isNullOrBlank()) setRequestProperty("Cookie", cookies)
                if (!referer.isNullOrBlank()) setRequestProperty("Referer", referer)
            }
            try {
                if (conn.responseCode in 200..299) {
                    conn.contentLengthLong.takeIf { it > 0L }
                } else null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
        if (headLen != null) return headLen

        // Fallback to 1-byte GET Range to read Content-Range: bytes 0-0/<total>
        return runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 3_500
                readTimeout = 3_500
                setRequestProperty("Range", "bytes=0-0")
                setRequestProperty("Accept-Encoding", "identity")
                if (!userAgent.isNullOrBlank()) setRequestProperty("User-Agent", userAgent)
                if (!cookies.isNullOrBlank()) setRequestProperty("Cookie", cookies)
                if (!referer.isNullOrBlank()) setRequestProperty("Referer", referer)
            }
            try {
                val range = conn.getHeaderField("Content-Range")
                val totalFromRange = range?.substringAfterLast("/")?.toLongOrNull()
                if (totalFromRange != null && totalFromRange > 0L) {
                    totalFromRange
                } else if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                    conn.contentLengthLong.takeIf { it > 0L }
                } else null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    fun filterAndSortItems(
        items: List<GrabbedMediaItem>,
        typeFilter: GrabberMediaType,
        sizeFilter: GrabberSizeFilter,
        folderFilter: String?,
        searchQuery: String,
        sortField: GrabberSortField,
        ascending: Boolean
    ): List<GrabbedMediaItem> {
        val trimmedQuery = searchQuery.trim().lowercase(Locale.US)
        val filtered = items.filter { item ->
            val typeOk = typeFilter == GrabberMediaType.ALL || item.type == typeFilter
            val sizeOk = if (sizeFilter == GrabberSizeFilter.ANY) {
                true
            } else {
                (item.sizeBytes ?: -1L) >= sizeFilter.minBytes
            }
            val folderOk = folderFilter == null || item.folderPath == folderFilter
            val queryOk = trimmedQuery.isEmpty() ||
                item.fileName.lowercase(Locale.US).contains(trimmedQuery) ||
                item.folderPath.lowercase(Locale.US).contains(trimmedQuery) ||
                item.url.lowercase(Locale.US).contains(trimmedQuery)
            typeOk && sizeOk && folderOk && queryOk
        }

        val comparator = when (sortField) {
            GrabberSortField.NAME -> compareBy<GrabbedMediaItem>(
                { it.folderPath.lowercase(Locale.US) },
                { it.fileName.lowercase(Locale.US) }
            )
            GrabberSortField.SIZE -> compareBy<GrabbedMediaItem>(
                { it.sizeBytes ?: -1L },
                { it.fileName.lowercase(Locale.US) }
            )
            GrabberSortField.TYPE -> compareBy<GrabbedMediaItem>(
                { it.type.name },
                { it.fileName.lowercase(Locale.US) }
            )
        }
        return if (ascending) filtered.sortedWith(comparator) else filtered.sortedWith(comparator.reversed())
    }
}

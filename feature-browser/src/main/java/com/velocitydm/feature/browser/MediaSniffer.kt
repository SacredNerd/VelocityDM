package com.velocitydm.feature.browser

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.util.Locale

enum class SniffedMediaKind(val badge: String) {
    AUDIO("AUDIO"),
    VIDEO("VIDEO"),
    STREAM("STREAM"),
    FILE("FILE")
}

data class SniffedMediaItem(
    val url: String,
    val fileName: String,
    val kind: SniffedMediaKind,
    val mimeType: String? = null,
    val sourcePageUrl: String? = null,
    val resolution: String? = null
)

data class ManifestInspectResult(
    val isDrm: Boolean,
    val variants: List<SniffedMediaItem> = emptyList()
)

/**
 * Detects downloadable media and files from browser network/DOM activity while
 * strictly skipping DRM-protected streams (Widevine, PlayReady, FairPlay, EME).
 */
object MediaSniffer {

    private val AUDIO_EXTENSIONS = setOf(
        ".mp3", ".m4a", ".aac", ".flac", ".ogg", ".opus", ".wav", ".wma", ".weba", ".alac", ".aiff"
    )

    private val VIDEO_EXTENSIONS = setOf(
        ".mp4", ".m4v", ".webm", ".mkv", ".mov", ".avi", ".flv", ".3gp"
    )

    private val STREAM_EXTENSIONS = setOf(
        ".m3u8", ".mpd"
    )

    private val FILE_EXTENSIONS = setOf(
        ".zip", ".rar", ".7z", ".tar", ".gz", ".apk", ".pdf", ".epub", ".exe", ".dmg", ".iso", ".torrent"
    )

    private val SEGMENT_EXTENSIONS = setOf(
        ".ts", ".m4s", ".cmfv", ".cmfa", ".vtt", ".srt"
    )

    private val SCRIPT_OR_PAGE_EXTENSIONS = setOf(
        ".php", ".asp", ".aspx", ".jsp", ".cgi", ".do", ".html", ".htm"
    )

    private val DRM_URL_TOKENS = listOf(
        "widevine",
        "playready",
        "fairplay",
        "clearkey",
        "getlicense",
        "acquirelicense",
        "license=",
        "drm=",
        "/drm/",
        "pssh",
        "skd://",
        "com.widevine.alpha",
        "com.microsoft.playready",
        "com.apple.fps"
    )

    private val DRM_CENC_REGEX = Regex("""(?:^|[^a-z0-9])cenc(?:[^a-z0-9]|$)""")
    private val DRM_LICENSE_PATH_REGEX = Regex("""/license(?:$|[/\?&_=-]|server|key)""")

    private val DRM_PLATFORM_HOSTS = setOf(
        "music.amazon.com",
        "music.amazon.in",
        "music.amazon.co.uk",
        "music.amazon.de",
        "music.amazon.co.jp",
        "open.spotify.com",
        "music.apple.com",
        "listen.tidal.com",
        "tidal.com",
        "netflix.com",
        "nflxvideo.net",
        "primevideo.com",
        "disneyplus.com",
        "hulu.com",
        "hbomax.com",
        "max.com",
        "peacocktv.com"
    )

    private val DRM_MANIFEST_MARKERS = listOf(
        "method=sample-aes",
        "method=sample-aes-ctr",
        "method=sample-aes-cenc",
        "edef8ba9-79d6-4ace-a3c8-27dcd51d21ed", // Widevine UUID
        "9a04f079-9840-4286-ab92-e65be0885f95", // PlayReady UUID
        "94ce86fb-07ff-4f43-adb8-93d2fa968ca2", // FairPlay UUID
        "com.widevine",
        "com.microsoft.playready",
        "com.apple.streamingkeydelivery",
        "<contentprotection",
        "cenc:pssh"
    )

    /**
     * Returns true if the URL or host is associated with DRM license/key servers
     * or known DRM-protected streaming services.
     */
    fun isDrmUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        val lower = trimmed.lowercase(Locale.US)
        if (lower.startsWith("blob:") || lower.startsWith("data:") || lower.startsWith("skd:")) {
            return true
        }
        if (DRM_URL_TOKENS.any { lower.contains(it) } ||
            DRM_CENC_REGEX.containsMatchIn(lower) ||
            DRM_LICENSE_PATH_REGEX.containsMatchIn(lower)
        ) {
            return true
        }
        val host = extractHost(trimmed)
        if (host.isNotEmpty() && DRM_PLATFORM_HOSTS.any { host == it || host.endsWith(".$it") }) {
            return true
        }
        return false
    }

    /**
     * Returns true if an HLS (.m3u8) or DASH (.mpd) manifest contains DRM protection tags.
     */
    fun isDrmManifest(manifestBody: String): Boolean {
        if (manifestBody.isBlank()) return false
        val lower = manifestBody.lowercase(Locale.US)
        return DRM_MANIFEST_MARKERS.any { lower.contains(it) }
    }

    /**
     * Classifies a candidate URL (and optional MIME type / page context) into a [SniffedMediaItem],
     * or returns null if the URL is not a supported downloadable asset, is a raw stream segment,
     * or is DRM-protected (either by URL/host or active EME session on the page for media streams).
     */
    fun classifyCandidate(
        url: String,
        mimeType: String? = null,
        pageUrl: String? = null,
        pageHasActiveDrm: Boolean = false,
        suggestedTitle: String? = null
    ): SniffedMediaItem? {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) return null
        if (isDrmUrl(trimmed)) return null

        val lower = trimmed.lowercase(Locale.US)
        val cleanPath = lower.substringBefore("?").substringBefore("#")
        if (SEGMENT_EXTENSIONS.any { cleanPath.endsWith(it) }) {
            return null
        }

        val normalizedMime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }
        val kind = resolveKind(cleanPath, lower, normalizedMime) ?: return null

        // If the active page has triggered EME/Widevine DRM, skip audio/video/stream candidates
        // so DRM-protected playback streams never leak into the download list.
        if (pageHasActiveDrm && kind != SniffedMediaKind.FILE) {
            return null
        }
        if (!pageUrl.isNullOrBlank() && isDrmUrl(pageUrl) && kind != SniffedMediaKind.FILE) {
            return null
        }

        val fileName = deriveFileName(trimmed, cleanPath, kind, suggestedTitle)
        val resolution = extractResolutionLabel(trimmed, fileName)
        return SniffedMediaItem(
            url = trimmed,
            fileName = fileName,
            kind = kind,
            mimeType = normalizedMime,
            sourcePageUrl = pageUrl,
            resolution = resolution
        )
    }

    fun extractResolutionLabel(url: String, fileName: String = ""): String? {
        val combined = "$fileName $url".lowercase(Locale.US)
        Regex("""(?:^|[^0-9])(\d{3,4})x(\d{3,4})(?:[^0-9]|$)""").find(combined)?.let { m ->
            val h = m.groupValues[2].toIntOrNull()
            if (h != null && h in 144..4320) return "${h}p"
        }
        Regex("""(?:^|[^0-9a-z])(4320p|2160p|1440p|1080p|720p|480p|360p|240p|144p)(?:[^0-9a-z]|$)""")
            .find(combined)?.let { m ->
                return m.groupValues[1]
            }
        Regex("""(?:^|[^0-9a-z])(4k|uhd|fhd|hd)(?:[^0-9a-z]|$)""")
            .find(combined)?.let { m ->
                return when (m.groupValues[1]) {
                    "4k", "uhd" -> "2160p"
                    "fhd" -> "1080p"
                    "hd" -> "720p"
                    else -> null
                }
            }
        return null
    }

    fun isManifestUrl(url: String): Boolean {
        val clean = url.trim().lowercase(Locale.US).substringBefore("?").substringBefore("#")
        return STREAM_EXTENSIONS.any { clean.endsWith(it) }
    }

    /**
     * Fetches the head of an HLS/DASH manifest to verify it is not DRM-encrypted.
     * Returns true if the manifest is confirmed DRM-protected, false otherwise.
     */
    fun fetchAndCheckManifestDrm(
        manifestUrl: String,
        cookies: String? = null,
        userAgent: String? = null,
        referer: String? = null
    ): Boolean = inspectManifest(
        manifestUrl = manifestUrl,
        cookies = cookies,
        userAgent = userAgent,
        referer = referer
    ).isDrm

    /**
     * Fetches an HLS/DASH manifest to verify it is not DRM-encrypted and extracts
     * individual resolution variants if it is an HLS master playlist.
     */
    fun inspectManifest(
        manifestUrl: String,
        cookies: String? = null,
        userAgent: String? = null,
        referer: String? = null,
        pageUrl: String? = null,
        suggestedTitle: String? = null
    ): ManifestInspectResult {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(manifestUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 3000
                readTimeout = 3000
                instanceFollowRedirects = true
                if (!userAgent.isNullOrBlank()) setRequestProperty("User-Agent", userAgent)
                if (!cookies.isNullOrBlank()) setRequestProperty("Cookie", cookies)
                if (!referer.isNullOrBlank()) setRequestProperty("Referer", referer)
            }
            if (conn.responseCode !in 200..299) return ManifestInspectResult(isDrm = false)
            val body = BufferedReader(InputStreamReader(conn.inputStream)).use { reader ->
                val sb = StringBuilder()
                val buf = CharArray(4096)
                val maxChars = 131_072
                while (sb.length < maxChars) {
                    val read = reader.read(buf, 0, minOf(buf.size, maxChars - sb.length))
                    if (read <= 0) break
                    sb.append(buf, 0, read)
                }
                sb.toString()
            }
            if (isDrmManifest(body)) {
                return ManifestInspectResult(isDrm = true)
            }
            val variants = parseHlsMasterVariants(
                manifestUrl = manifestUrl,
                body = body,
                pageUrl = pageUrl,
                suggestedTitle = suggestedTitle
            )
            ManifestInspectResult(isDrm = false, variants = variants)
        } catch (_: Exception) {
            ManifestInspectResult(isDrm = false)
        } finally {
            conn?.disconnect()
        }
    }

    private fun parseHlsMasterVariants(
        manifestUrl: String,
        body: String,
        pageUrl: String?,
        suggestedTitle: String?
    ): List<SniffedMediaItem> {
        val lines = body.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.none { it.startsWith("#EXT-X-STREAM-INF:") }) return emptyList()
        val baseUri = runCatching { URI(manifestUrl) }.getOrNull() ?: return emptyList()
        val titleBase = suggestedTitle?.takeIf { it.isNotBlank() }
            ?.replace(Regex("""[\\/:*?"<>|]"""), "_")
            ?.take(60)
            ?: "stream"
        val out = mutableListOf<SniffedMediaItem>()
        var pendingRes: String? = null
        var pendingBw = 0L
        var expectUri = false
        for (line in lines) {
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                val resAttr = Regex("""RESOLUTION=(\d+x\d+)""").find(line)?.groupValues?.get(1)
                val h = resAttr?.substringAfter('x')?.toIntOrNull()
                pendingBw = Regex("""BANDWIDTH=(\d+)""").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                pendingRes = when {
                    h != null && h > 0 -> "${h}p"
                    pendingBw > 0L -> "${pendingBw / 1000} kbps"
                    else -> null
                }
                expectUri = true
            } else if (!line.startsWith("#") && expectUri) {
                val resolved = runCatching { baseUri.resolve(line).toString() }.getOrNull()
                if (!resolved.isNullOrBlank() && !isDrmUrl(resolved)) {
                    val resLabel = pendingRes ?: extractResolutionLabel(resolved)
                    val name = if (resLabel != null) "${titleBase}_$resLabel.ts" else "$titleBase.ts"
                    out.add(
                        SniffedMediaItem(
                            url = resolved,
                            fileName = name,
                            kind = SniffedMediaKind.STREAM,
                            mimeType = "application/x-mpegURL",
                            sourcePageUrl = pageUrl,
                            resolution = resLabel
                        )
                    )
                }
                expectUri = false
            }
        }
        return out.distinctBy { it.url }.sortedByDescending { item ->
            item.resolution?.removeSuffix("p")?.toIntOrNull() ?: 0
        }
    }

    private fun resolveKind(
        cleanPath: String,
        fullLowerUrl: String,
        lowerMime: String?
    ): SniffedMediaKind? {
        return when {
            AUDIO_EXTENSIONS.any { cleanPath.endsWith(it) } -> SniffedMediaKind.AUDIO
            VIDEO_EXTENSIONS.any { cleanPath.endsWith(it) } -> SniffedMediaKind.VIDEO
            STREAM_EXTENSIONS.any { cleanPath.endsWith(it) } -> SniffedMediaKind.STREAM
            FILE_EXTENSIONS.any { cleanPath.endsWith(it) } -> SniffedMediaKind.FILE
            lowerMime != null && lowerMime != "application/octet-stream" -> when {
                lowerMime.startsWith("audio/") -> SniffedMediaKind.AUDIO
                lowerMime.startsWith("video/") -> SniffedMediaKind.VIDEO
                lowerMime.contains("mpegurl") || lowerMime.contains("dash+xml") -> SniffedMediaKind.STREAM
                lowerMime == "application/pdf" ||
                    lowerMime == "application/zip" ||
                    lowerMime == "application/x-zip-compressed" ||
                    lowerMime == "application/x-rar-compressed" ||
                    lowerMime == "application/vnd.rar" ||
                    lowerMime == "application/x-7z-compressed" ||
                    lowerMime == "application/x-bittorrent" ||
                    lowerMime == "application/epub+zip" ||
                    lowerMime == "application/vnd.android.package-archive" -> SniffedMediaKind.FILE
                else -> null
            }
            hasMimeQueryParam(fullLowerUrl, "audio/") -> SniffedMediaKind.AUDIO
            hasMimeQueryParam(fullLowerUrl, "video/") -> SniffedMediaKind.VIDEO
            hasFormatQueryParam(fullLowerUrl, AUDIO_EXTENSIONS) -> SniffedMediaKind.AUDIO
            hasFormatQueryParam(fullLowerUrl, VIDEO_EXTENSIONS) -> SniffedMediaKind.VIDEO
            hasFormatQueryParam(fullLowerUrl, STREAM_EXTENSIONS) -> SniffedMediaKind.STREAM
            else -> null
        }
    }

    private fun hasMimeQueryParam(fullLowerUrl: String, prefix: String): Boolean {
        if (fullLowerUrl.contains("googlevideo.com") && fullLowerUrl.contains("range=")) {
            return false
        }
        val query = fullLowerUrl.substringBefore("#").substringAfter("?", "")
        if (query.isEmpty()) return false
        return query.split('&').any { pair ->
            val key = pair.substringBefore('=', "")
            if (key != "mime" && key != "mime_type" && key != "contenttype") return@any false
            val valDecoded = runCatching {
                URLDecoder.decode(pair.substringAfter('=', "").replace("+", "%2B"), "UTF-8")
            }.getOrDefault("").lowercase(Locale.US)
            valDecoded.startsWith(prefix)
        }
    }

    private fun hasFormatQueryParam(fullLowerUrl: String, extensions: Set<String>): Boolean {
        val query = fullLowerUrl.substringBefore("#").substringAfter("?", "")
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
                val isFormatKey = key == "format" || key == "ext" || key == "type"
                (isFormatKey && value == bare) ||
                    value.substringBefore('?').substringBefore('#').endsWith(ext)
            }
        }
    }

    private fun deriveFileName(
        url: String,
        cleanPath: String,
        kind: SniffedMediaKind,
        suggestedTitle: String?
    ): String {
        val rawSeg = url.substringBefore("?").substringBefore("#").substringAfterLast("/", "")
        val decodedSeg = runCatching {
            URLDecoder.decode(rawSeg.replace("+", "%2B"), "UTF-8")
        }.getOrDefault(rawSeg).trim()
        val sanitizedSeg = sanitizeFileName(decodedSeg)
        val cleanLowerSeg = sanitizedSeg.lowercase(Locale.US)
        val isScriptPage = kind != SniffedMediaKind.FILE &&
            SCRIPT_OR_PAGE_EXTENSIONS.any { cleanLowerSeg.endsWith(it) }
        val isKnownExt = AUDIO_EXTENSIONS.any { cleanLowerSeg.endsWith(it) } ||
            VIDEO_EXTENSIONS.any { cleanLowerSeg.endsWith(it) } ||
            STREAM_EXTENSIONS.any { cleanLowerSeg.endsWith(it) } ||
            FILE_EXTENSIONS.any { cleanLowerSeg.endsWith(it) }
        if (sanitizedSeg.isNotBlank() &&
            sanitizedSeg.contains('.') &&
            sanitizedSeg != "." &&
            sanitizedSeg != ".." &&
            !isScriptPage &&
            (isKnownExt || kind == SniffedMediaKind.FILE)
        ) {
            return sanitizedSeg
        }

        val ext = when (kind) {
            SniffedMediaKind.AUDIO -> ".mp3"
            SniffedMediaKind.VIDEO -> ".mp4"
            SniffedMediaKind.STREAM -> ".m3u8"
            SniffedMediaKind.FILE -> ".bin"
        }
        val cleanTitle = suggestedTitle
            ?.trim()
            ?.replace(Regex("[^A-Za-z0-9._ -]"), "_")
            ?.trim('.', ' ')
            ?.take(60)
            ?.takeIf { it.isNotBlank() }
        return if (cleanTitle != null) "$cleanTitle$ext" else "media_${url.hashCode().toUInt()}$ext"
    }

    private fun sanitizeFileName(name: String): String {
        return name
            .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_")
            .trim()
    }

    private fun extractHost(url: String): String {
        val parsed = runCatching { URI(url).host }.getOrNull()
            ?: runCatching { URI(url.replace(" ", "%20")).host }.getOrNull()
            ?: runCatching { URL(url).host }.getOrNull()
        return parsed?.lowercase(Locale.US).orEmpty()
    }
}

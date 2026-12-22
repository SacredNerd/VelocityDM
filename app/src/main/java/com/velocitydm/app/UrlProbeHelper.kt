package com.velocitydm.app

import android.webkit.CookieManager
import com.velocitydm.engine.aria2.MagnetUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class DirectProbeResult(
    val url: String,
    val fileName: String,
    val totalBytes: Long,
    val supportsRanges: Boolean,
    val httpStatusCode: Int = 200,
    val inferredReferer: String? = null,
    val mimeType: String? = null,
    val isAttachment: Boolean = false
)

@Singleton
class UrlProbeHelper @Inject constructor() {

    internal companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        const val MAX_REDIRECTS = 10

        private val CONTROL_CHARS_REGEX = Regex("[\\u0000-\\u001F\\u007F]")
        private val ILLEGAL_FILENAME_CHARS_REGEX = Regex("""[\\/:*?"<>|]""")
        private val HEADER_NAME_REGEX = Regex("^[!#$%&'*+\\-.^_`|~0-9A-Za-z]+$")
    }

    private class TooManyRedirectsException(count: Int) : IOException("Too many redirects ($count)")

    private data class ExplicitCookieTag(
        val originHost: String,
        val cookieHeader: String,
        val isRedirected: Boolean
    )

    private class SessionCookieJar : CookieJar {
        private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isEmpty()) return
            val list = store.getOrPut(url.host) { mutableListOf() }
            synchronized(list) {
                for (cookie in cookies) {
                    list.removeAll {
                        it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path
                    }
                    list.add(cookie)
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            val result = mutableListOf<Cookie>()
            val seen = HashSet<String>()
            for ((_, cookies) in store) {
                synchronized(cookies) {
                    cookies.removeAll { it.expiresAt < now }
                    for (cookie in cookies) {
                        if (cookie.matches(url) && seen.add(cookie.name)) {
                            result.add(cookie)
                        }
                    }
                }
            }
            val webCookies = runCatching {
                CookieManager.getInstance().getCookie(url.toString())
            }.getOrNull()
            if (!webCookies.isNullOrBlank()) {
                for (part in webCookies.split(';')) {
                    val idx = part.indexOf('=')
                    if (idx <= 0) continue
                    val name = part.substring(0, idx).trim()
                    val value = part.substring(idx + 1).trim()
                    if (name.isNotEmpty() && seen.add(name)) {
                        result.add(
                            Cookie.Builder()
                                .name(name)
                                .value(value)
                                .domain(url.host)
                                .path("/")
                                .build()
                        )
                    }
                }
            }
            return result
        }
    }

    private val client = OkHttpClient.Builder()
        .cookieJar(SessionCookieJar())
        .followRedirects(false)
        .followSslRedirects(false)
        .addNetworkInterceptor { chain ->
            val req = chain.request()
            val tag = req.tag(ExplicitCookieTag::class.java)
            if (tag != null && shouldForwardCookies(tag.originHost, req.url.host)) {
                val merged = mergeCookieHeaders(
                    jarCookieHeader = req.header("Cookie"),
                    explicitCookieHeader = tag.cookieHeader,
                    preferJar = tag.isRedirected
                )
                if (!merged.isNullOrBlank()) {
                    return@addNetworkInterceptor chain.proceed(
                        req.newBuilder().header("Cookie", merged).build()
                    )
                }
            }
            chain.proceed(req)
        }
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val socialDomains = listOf(
        "youtube.com",
        "youtu.be",
        "instagram.com",
        "x.com",
        "twitter.com",
        "tiktok.com",
        "reddit.com",
        "facebook.com",
        "fb.watch",
        "vimeo.com"
    )

    fun isSocialMediaUrl(url: String): Boolean {
        val host = url.trim().toHttpUrlOrNull()?.host?.lowercase().orEmpty()
        if (host.isEmpty()) return false
        return socialDomains.any { host == it || host.endsWith(".$it") }
    }

    fun isMagnetOrTorrent(url: String): Boolean {
        return MagnetUtils.isMagnetUri(url) || MagnetUtils.isTorrentUrl(url)
    }

    fun extractMagnetDisplayName(url: String): String? {
        return MagnetUtils.extractDisplayName(url)
    }

    suspend fun probeDirectUrl(
        url: String,
        headers: Map<String, String> = emptyMap(),
        suggestedFileName: String? = null
    ): DirectProbeResult {
        val sanitizedSuggested = suggestedFileName?.let(::sanitizeFileName)
        val initialFallback = sanitizedSuggested
            ?: guessFileNameFromUrlOrNull(url)
            ?: defaultDownloadName()

        val hasReferer = headers.keys.any { it.equals("Referer", ignoreCase = true) }
        val activeCallRef = AtomicReference<Call?>(null)
        val cancelled = AtomicBoolean(false)

        return try {
            runCancellableIo(activeCallRef, cancelled) {
                val initial = executeProbe(
                    url = url,
                    headers = headers,
                    suggestedFileName = sanitizedSuggested,
                    originalUrl = url,
                    inferredReferer = null,
                    activeCallRef = activeCallRef,
                    cancelled = cancelled
                )
                if (cancelled.get()) throw CancellationException("Probe cancelled")
                if ((initial.httpStatusCode == 403 || initial.httpStatusCode == 404) && !hasReferer) {
                    for (candidateReferer in buildRefererCandidates(url)) {
                        if (cancelled.get()) throw CancellationException("Probe cancelled")
                        val retryHeaders = headers.toMutableMap().apply {
                            put("Referer", candidateReferer)
                        }
                        val retryResult = executeProbe(
                            url = url,
                            headers = retryHeaders,
                            suggestedFileName = sanitizedSuggested,
                            originalUrl = url,
                            inferredReferer = candidateReferer,
                            activeCallRef = activeCallRef,
                            cancelled = cancelled
                        )
                        if (retryResult.httpStatusCode in 200..299) {
                            return@runCancellableIo retryResult
                        }
                    }
                }
                initial
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            if (cancelled.get()) throw CancellationException("Probe cancelled")
            DirectProbeResult(
                url = url,
                fileName = initialFallback,
                totalBytes = 0L,
                supportsRanges = true,
                httpStatusCode = 0,
                inferredReferer = null
            )
        } finally {
            activeCallRef.set(null)
        }
    }

    private suspend fun <T> runCancellableIo(
        activeCallRef: AtomicReference<Call?>,
        cancelled: AtomicBoolean,
        block: () -> T
    ): T = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation {
            cancelled.set(true)
            activeCallRef.get()?.cancel()
        }
        Dispatchers.IO.dispatch(EmptyCoroutineContext) {
            if (cancelled.get() || !cont.isActive) {
                return@dispatch
            }
            try {
                val result = block()
                if (cont.isActive && !cancelled.get()) {
                    cont.resume(result)
                }
            } catch (t: Throwable) {
                if (cont.isActive) {
                    cont.resumeWithException(t)
                }
            }
        }
    }

    private fun executeProbe(
        url: String,
        headers: Map<String, String>,
        suggestedFileName: String?,
        originalUrl: String,
        inferredReferer: String?,
        activeCallRef: AtomicReference<Call?>,
        cancelled: AtomicBoolean,
        driveDepth: Int = 0
    ): DirectProbeResult {
        if (cancelled.get()) throw CancellationException("Probe cancelled")
        val headOutcome = try {
            executeWithRedirects(
                url = url,
                method = "HEAD",
                useRange = false,
                headers = headers,
                activeCallRef = activeCallRef,
                cancelled = cancelled
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (tooMany: TooManyRedirectsException) {
            throw tooMany
        } catch (_: IOException) {
            if (cancelled.get()) throw CancellationException("Probe cancelled")
            null
        }

        if (headOutcome != null) {
            headOutcome.response.use { headResp ->
                val code = headResp.code
                val finalUrl = headResp.request.url.toString()
                val contentType = parseContentType(headResp)

                val shouldFallbackToGet = code == 405 || code == 501 || code == 400 ||
                    code == 403 || code == 404 ||
                    (driveDepth == 0 && code in 200..299 && isGoogleDriveHtml(finalUrl, contentType))

                if (!shouldFallbackToGet) {
                    return buildProbeResult(
                        resp = headResp,
                        finalUrl = finalUrl,
                        originalUrl = originalUrl,
                        suggestedFileName = suggestedFileName,
                        inferredReferer = inferredReferer
                    )
                }

                // If HEAD returned a Google Drive HTML page, probe with GET (no range) to read confirm form.
                if (driveDepth == 0 && code in 200..299 && isGoogleDriveHtml(finalUrl, contentType)) {
                    return executeGetProbe(
                        url = finalUrl,
                        headers = headers,
                        useRange = false,
                        suggestedFileName = suggestedFileName,
                        originalUrl = originalUrl,
                        inferredReferer = inferredReferer,
                        activeCallRef = activeCallRef,
                        cancelled = cancelled,
                        driveDepth = driveDepth
                    )
                }

                // Fall back to GET with Range on the resolved URL (or original if no redirect).
                return executeGetProbe(
                    url = finalUrl,
                    headers = headers,
                    useRange = true,
                    suggestedFileName = suggestedFileName,
                    originalUrl = originalUrl,
                    inferredReferer = inferredReferer,
                    activeCallRef = activeCallRef,
                    cancelled = cancelled,
                    driveDepth = driveDepth
                )
            }
        }

        return executeGetProbe(
            url = url,
            headers = headers,
            useRange = true,
            suggestedFileName = suggestedFileName,
            originalUrl = originalUrl,
            inferredReferer = inferredReferer,
            activeCallRef = activeCallRef,
            cancelled = cancelled,
            driveDepth = driveDepth
        )
    }

    private fun executeGetProbe(
        url: String,
        headers: Map<String, String>,
        useRange: Boolean,
        suggestedFileName: String?,
        originalUrl: String,
        inferredReferer: String?,
        activeCallRef: AtomicReference<Call?>,
        cancelled: AtomicBoolean,
        driveDepth: Int
    ): DirectProbeResult {
        if (cancelled.get()) throw CancellationException("Probe cancelled")
        val outcome = executeWithRedirects(
            url = url,
            method = "GET",
            useRange = useRange,
            headers = headers,
            activeCallRef = activeCallRef,
            cancelled = cancelled
        )
        outcome.response.use { resp ->
            val finalUrl = resp.request.url.toString()
            val code = resp.code
            val contentType = parseContentType(resp)

            if (driveDepth == 0 && code in 200..299 && isGoogleDriveHtml(finalUrl, contentType)) {
                val htmlHead = runCatching {
                    resp.body?.byteStream()?.bufferedReader()?.use { r ->
                        val buf = CharArray(65536)
                        val n = r.read(buf)
                        if (n > 0) String(buf, 0, n) else ""
                    }
                }.getOrNull().orEmpty()
                val confirmUrl = extractDriveConfirmUrl(htmlHead, finalUrl)
                if (!confirmUrl.isNullOrBlank() && confirmUrl != finalUrl) {
                    return executeProbe(
                        url = confirmUrl,
                        headers = headers,
                        suggestedFileName = suggestedFileName,
                        originalUrl = originalUrl,
                        inferredReferer = inferredReferer,
                        activeCallRef = activeCallRef,
                        cancelled = cancelled,
                        driveDepth = driveDepth + 1
                    )
                }
            }

            return buildProbeResult(
                resp = resp,
                finalUrl = finalUrl,
                originalUrl = originalUrl,
                suggestedFileName = suggestedFileName,
                inferredReferer = inferredReferer
            )
        }
    }

    private data class RedirectOutcome(val response: Response)

    private fun executeWithRedirects(
        url: String,
        method: String,
        useRange: Boolean,
        headers: Map<String, String>,
        activeCallRef: AtomicReference<Call?>,
        cancelled: AtomicBoolean
    ): RedirectOutcome {
        val initialHttpUrl = url.trim().toHttpUrlOrNull()
            ?: throw IOException("Unsupported URL: $url")
        val originHost = initialHttpUrl.host
        val explicitCookie = headers.entries
            .firstOrNull { it.key.equals("Cookie", ignoreCase = true) }
            ?.value
            ?.let(::sanitizeHeaderValue)

        var currentUrl = initialHttpUrl
        var redirects = 0

        while (true) {
            if (cancelled.get()) throw CancellationException("Probe cancelled")
            val reqBuilder = Request.Builder().url(currentUrl)
            if (method == "HEAD") {
                reqBuilder.head()
            } else {
                reqBuilder.get()
                if (useRange) {
                    reqBuilder.header("Range", "bytes=0-0")
                }
            }

            val sameOriginOrSubdomain = shouldForwardCookies(originHost, currentUrl.host)
            headers.forEach { (rawKey, rawVal) ->
                val key = sanitizeHeaderName(rawKey) ?: return@forEach
                val value = sanitizeHeaderValue(rawVal) ?: return@forEach
                if (key.equals("Cookie", ignoreCase = true)) return@forEach
                if (key.equals("Range", ignoreCase = true)) return@forEach
                if (key.equals("Authorization", ignoreCase = true) &&
                    !currentUrl.host.equals(originHost, ignoreCase = true)
                ) {
                    return@forEach
                }
                reqBuilder.header(key, value)
            }
            if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                reqBuilder.header("User-Agent", DEFAULT_USER_AGENT)
            }
            if (!explicitCookie.isNullOrBlank() && sameOriginOrSubdomain) {
                reqBuilder.tag(
                    ExplicitCookieTag::class.java,
                    ExplicitCookieTag(
                        originHost = originHost,
                        cookieHeader = explicitCookie,
                        isRedirected = redirects > 0
                    )
                )
            }

            val call = client.newCall(reqBuilder.build())
            activeCallRef.set(call)
            if (cancelled.get()) {
                call.cancel()
                throw CancellationException("Probe cancelled")
            }
            val resp = call.execute()
            val code = resp.code
            val isRedirect = code == 301 || code == 302 || code == 303 || code == 307 || code == 308
            if (!isRedirect) {
                return RedirectOutcome(resp)
            }

            val location = resp.header("Location")?.trim()
            if (location.isNullOrEmpty()) {
                return RedirectOutcome(resp)
            }
            val nextUrl = currentUrl.resolve(location)
            if (nextUrl == null || (nextUrl.scheme != "http" && nextUrl.scheme != "https")) {
                return RedirectOutcome(resp)
            }

            resp.close()
            redirects++
            if (redirects > MAX_REDIRECTS) {
                throw TooManyRedirectsException(redirects)
            }
            currentUrl = nextUrl
        }
    }

    private fun buildProbeResult(
        resp: Response,
        finalUrl: String,
        originalUrl: String,
        suggestedFileName: String?,
        inferredReferer: String?
    ): DirectProbeResult {
        val code = resp.code
        val contentType = parseContentType(resp)
        val totalBytes = if (code == 206) {
            parseTotalFromContentRange(resp.header("Content-Range"))
                ?: resp.header("Content-Length")?.toLongOrNull()?.coerceAtLeast(0L)
                ?: 0L
        } else {
            resp.header("Content-Length")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        }
        val acceptRanges = code == 206 ||
            resp.header("Accept-Ranges")?.equals("bytes", ignoreCase = true) == true
        val disposition = resp.header("Content-Disposition")
        val isAttachment = disposition?.contains("attachment", ignoreCase = true) == true
        val parsedName = parseDispositionFileName(disposition)
            ?: suggestedFileName
            ?: guessFileNameFromUrlOrNull(finalUrl)
            ?: guessFileNameFromUrlOrNull(originalUrl)
            ?: defaultDownloadName()

        return DirectProbeResult(
            url = finalUrl,
            fileName = parsedName,
            totalBytes = totalBytes,
            supportsRanges = acceptRanges,
            httpStatusCode = code,
            inferredReferer = inferredReferer,
            mimeType = contentType,
            isAttachment = isAttachment
        )
    }

    private fun parseContentType(resp: Response): String? {
        return resp.header("Content-Type")
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotBlank() }
    }

    private fun isGoogleDriveHtml(finalUrl: String, contentType: String?): Boolean {
        return contentType?.contains("text/html") == true &&
            (finalUrl.contains("drive.google.com", ignoreCase = true) ||
                finalUrl.contains("docs.google.com", ignoreCase = true) ||
                finalUrl.contains("drive.usercontent.google.com", ignoreCase = true))
    }

    internal fun extractDriveConfirmUrl(html: String, baseUrl: String): String? {
        if (html.isBlank()) return null
        val baseHttpUrl = baseUrl.toHttpUrlOrNull() ?: return null
        val formAction = Regex(
            """<form[^>]*id=["']download-form["'][^>]*action=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        ).find(html) ?: Regex(
            """<form[^>]*action=["'](https?://[^"']*usercontent\.google\.com[^"']+)["']""",
            RegexOption.IGNORE_CASE
        ).find(html)
        if (formAction != null) {
            val actionRaw = formAction.groupValues[1].replace("&amp;", "&")
            val resolved = baseHttpUrl.resolve(actionRaw) ?: return null
            val builder = resolved.newBuilder()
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
        return linkMatch?.groupValues?.get(1)?.replace("&amp;", "&")?.let { baseHttpUrl.resolve(it)?.toString() }
    }

    internal fun parseTotalFromContentRange(contentRange: String?): Long? {
        if (contentRange.isNullOrBlank()) return null
        val totalPart = contentRange.substringAfterLast('/', "").trim()
        if (totalPart.isEmpty() || totalPart == "*") return null
        return totalPart.toLongOrNull()?.takeIf { it >= 0L }
    }

    internal fun buildRefererCandidates(url: String): List<String> {
        val httpUrl = url.trim().toHttpUrlOrNull() ?: return emptyList()
        val host = httpUrl.host.lowercase().takeIf { it.isNotBlank() } ?: return emptyList()
        val scheme = httpUrl.scheme

        val candidates = linkedSetOf<String>()
        val stripped = host.replace(
            Regex("^(s\\d+-|dl\\d*-|cdn\\d*-|srv\\d*-|file\\d*-)", RegexOption.IGNORE_CASE),
            ""
        )
        if (stripped != host && stripped.contains('.')) {
            val baseName = stripped.substringBeforeLast('.')
            candidates.add("https://$baseName.com/")
            candidates.add("$scheme://$stripped/")
        }
        candidates.add("$scheme://$host/")
        return candidates.toList()
    }

    internal fun parseDispositionFileName(disposition: String?): String? {
        if (disposition.isNullOrBlank()) return null
        val params = splitHeaderParameters(disposition)
        var extValue: String? = null
        var stdValue: String? = null

        for (param in params) {
            val eqIdx = param.indexOf('=')
            if (eqIdx <= 0) continue
            val key = param.substring(0, eqIdx).trim().lowercase()
            val rawVal = param.substring(eqIdx + 1).trim()
            when (key) {
                "filename*" -> {
                    val decoded = decodeRfc5987Value(rawVal)
                    val safe = decoded?.let(::sanitizeFileName)
                    if (safe != null) extValue = safe
                }
                "filename" -> {
                    val unquoted = unquoteDispositionValue(rawVal)
                    val safe = sanitizeFileName(unquoted)
                    if (safe != null) stdValue = safe
                }
            }
        }
        return extValue ?: stdValue
    }

    private fun splitHeaderParameters(header: String): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var escaped = false
        for (ch in header) {
            when {
                escaped -> {
                    current.append(ch)
                    escaped = false
                }
                ch == '\\' && inQuotes -> {
                    current.append(ch)
                    escaped = true
                }
                ch == '"' -> {
                    inQuotes = !inQuotes
                    current.append(ch)
                }
                ch == ';' && !inQuotes -> {
                    parts.add(current.toString())
                    current.clear()
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) {
            parts.add(current.toString())
        }
        return parts
    }

    private fun unquoteDispositionValue(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')) {
            val inner = trimmed.substring(1, trimmed.length - 1)
            val sb = StringBuilder(inner.length)
            var escaped = false
            for (ch in inner) {
                if (escaped) {
                    sb.append(ch)
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else {
                    sb.append(ch)
                }
            }
            if (escaped) sb.append('\\')
            return sb.toString()
        }
        return trimmed
    }

    private fun decodeRfc5987Value(raw: String): String? {
        val unwrapped = unquoteDispositionValue(raw).trim()
        val firstQuote = unwrapped.indexOf('\'')
        if (firstQuote <= 0) return null
        val secondQuote = unwrapped.indexOf('\'', firstQuote + 1)
        if (secondQuote <= firstQuote) return null

        val charsetName = unwrapped.substring(0, firstQuote).trim()
        val encoded = unwrapped.substring(secondQuote + 1).trim()
        if (encoded.isEmpty()) return null

        val charset = runCatching { Charset.forName(charsetName) }.getOrDefault(Charsets.UTF_8)
        return percentDecode(encoded, charset)
    }

    private fun percentDecode(input: String, charset: Charset): String {
        val out = ByteArrayOutputStream(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '%' && i + 2 < input.length) {
                val hi = input[i + 1].digitToIntOrNull(16)
                val lo = input[i + 2].digitToIntOrNull(16)
                if (hi != null && lo != null) {
                    out.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            val bytes = ch.toString().toByteArray(charset)
            out.write(bytes)
            i++
        }
        return String(out.toByteArray(), charset)
    }

    internal fun sanitizeFileName(raw: String): String? {
        val noControl = raw.replace(CONTROL_CHARS_REGEX, "").trim()
        if (noControl.isEmpty()) return null
        val leaf = noControl.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = leaf.replace(ILLEGAL_FILENAME_CHARS_REGEX, "_").trim()
        if (cleaned.isEmpty() || cleaned == "." || cleaned == ".." || cleaned.all { it == '.' }) {
            return null
        }
        return cleaned
    }

    internal fun guessFileNameFromUrlOrNull(url: String): String? {
        val httpUrl = url.trim().toHttpUrlOrNull() ?: return null
        val lastSegment = httpUrl.pathSegments.lastOrNull { it.isNotBlank() } ?: return null
        val sanitized = sanitizeFileName(lastSegment) ?: return null
        val dot = sanitized.lastIndexOf('.')
        return if (dot > 0 && dot < sanitized.length - 1) sanitized else null
    }

    private fun defaultDownloadName(): String = "download_${System.currentTimeMillis()}.bin"

    private fun sanitizeHeaderName(name: String): String? {
        val cleaned = name.replace(CONTROL_CHARS_REGEX, "").trim()
        if (cleaned.isEmpty() || cleaned.startsWith("__")) return null
        return cleaned.takeIf { HEADER_NAME_REGEX.matches(it) }
    }

    private fun sanitizeHeaderValue(value: String): String? {
        return value.replace(CONTROL_CHARS_REGEX, "").trim().takeIf { it.isNotEmpty() }
    }

    private fun shouldForwardCookies(originHost: String, targetHost: String): Boolean {
        val o = originHost.lowercase()
        val t = targetHost.lowercase()
        return o == t || t.endsWith(".$o") || o.endsWith(".$t")
    }

    private fun mergeCookieHeaders(
        jarCookieHeader: String?,
        explicitCookieHeader: String,
        preferJar: Boolean
    ): String? {
        val merged = linkedMapOf<String, String>()
        fun putAll(raw: String?, overwrite: Boolean) {
            if (raw.isNullOrBlank()) return
            for (part in raw.split(';')) {
                val idx = part.indexOf('=')
                if (idx <= 0) continue
                val name = part.substring(0, idx).trim()
                val value = part.substring(idx + 1).trim()
                if (name.isNotEmpty() && (overwrite || !merged.containsKey(name))) {
                    merged[name] = value
                }
            }
        }
        if (preferJar) {
            putAll(explicitCookieHeader, overwrite = true)
            putAll(jarCookieHeader, overwrite = true)
        } else {
            putAll(jarCookieHeader, overwrite = true)
            putAll(explicitCookieHeader, overwrite = true)
        }
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }.takeIf { it.isNotBlank() }
    }
}

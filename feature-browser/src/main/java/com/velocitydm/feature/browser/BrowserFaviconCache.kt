package com.velocitydm.feature.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

internal object BrowserFaviconCache {
    private val memoryCache = LruCache<String, ImageBitmap>(160)
    private val failedHosts = ConcurrentHashMap<String, Long>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val diskScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun hostForUrl(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim() ?: return null
        if (trimmed.isBlank() ||
            trimmed.equals("about:blank", ignoreCase = true) ||
            trimmed.startsWith("velocity://", ignoreCase = true)
        ) {
            return null
        }
        val host = runCatching { URI(trimmed).host }.getOrNull()
            ?: runCatching { URI(trimmed.replace(" ", "%20")).host }.getOrNull()
            ?: runCatching { URL(trimmed).host }.getOrNull()
        return host?.lowercase(Locale.US)?.removePrefix("www.")?.takeIf { it.isNotBlank() }
    }

    fun peekMemory(rawUrl: String?): ImageBitmap? {
        val host = hostForUrl(rawUrl) ?: return null
        return memoryCache.get(host)
    }

    fun saveWebViewBitmap(context: Context, pageUrl: String?, bitmap: Bitmap?) {
        val host = hostForUrl(pageUrl) ?: return
        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return

        val scaled = if (bitmap.width > 64 || bitmap.height > 64) {
            Bitmap.createScaledBitmap(bitmap, 64, 64, true)
        } else {
            bitmap.copy(bitmap.config ?: Bitmap.Config.ARGB_8888, false) ?: bitmap
        }
        memoryCache.put(host, scaled.asImageBitmap())
        failedHosts.remove(host)

        val appCtx = context.applicationContext ?: context
        val file = diskFile(appCtx, host)
        diskScope.launch {
            writeBitmapSafely(file, scaled)
        }
    }

    private fun writeBitmapSafely(file: File, bitmap: Bitmap) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.${Thread.currentThread().id}.tmp")
            FileOutputStream(tmp).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 90, out)
            }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }

    suspend fun getOrFetch(context: Context, rawUrl: String?): ImageBitmap? {
        val host = hostForUrl(rawUrl) ?: return null
        memoryCache.get(host)?.let { return it }

        val appCtx = context.applicationContext ?: context
        return withContext(Dispatchers.IO) {
            memoryCache.get(host)?.let { return@withContext it }

            val cachedFile = diskFile(appCtx, host)
            if (cachedFile.exists() && cachedFile.length() > 0L) {
                val decoded = runCatching { BitmapFactory.decodeFile(cachedFile.absolutePath) }.getOrNull()
                if (decoded != null) {
                    val img = decoded.asImageBitmap()
                    memoryCache.put(host, img)
                    return@withContext img
                }
            }

            val failedAt = failedHosts[host]
            if (failedAt != null && System.currentTimeMillis() - failedAt < 300_000L) {
                return@withContext null
            }

            if (!inFlight.add(host)) {
                return@withContext memoryCache.get(host)
            }
            try {
                val fetched = fetchFaviconBitmap(host)
                if (fetched != null) {
                    val scaled = if (fetched.width > 64 || fetched.height > 64) {
                        Bitmap.createScaledBitmap(fetched, 64, 64, true)
                    } else {
                        fetched
                    }
                    writeBitmapSafely(cachedFile, scaled)
                    val img = scaled.asImageBitmap()
                    memoryCache.put(host, img)
                    failedHosts.remove(host)
                    img
                } else {
                    failedHosts[host] = System.currentTimeMillis()
                    null
                }
            } finally {
                inFlight.remove(host)
            }
        }
    }

    private fun fetchFaviconBitmap(host: String): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            val encoded = URLEncoder.encode(host, "UTF-8")
            val endpoint = URL("https://www.google.com/s2/favicons?domain=$encoded&sz=64")
            conn = (endpoint.openConnection() as HttpURLConnection).apply {
                connectTimeout = 2500
                readTimeout = 2500
                instanceFollowRedirects = true
                requestMethod = "GET"
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.use { input ->
                    BitmapFactory.decodeStream(input)
                }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun diskFile(context: Context, host: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(host.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)
        return File(File(context.cacheDir, "browser_favicons"), "$digest.png")
    }
}

@Composable
internal fun WebsiteFavicon(
    url: String?,
    fallbackTint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp
) {
    val context = LocalContext.current
    val host = remember(url) { BrowserFaviconCache.hostForUrl(url) }
    var iconBitmap by remember(host) { mutableStateOf(BrowserFaviconCache.peekMemory(url)) }

    LaunchedEffect(host) {
        if (host != null && iconBitmap == null) {
            iconBitmap = BrowserFaviconCache.getOrFetch(context, url)
        }
    }

    val bmp = iconBitmap
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(4.dp))
        )
    } else {
        Icon(
            imageVector = Icons.Default.Public,
            contentDescription = null,
            tint = fallbackTint,
            modifier = modifier.size(size)
        )
    }
}

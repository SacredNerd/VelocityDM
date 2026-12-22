package com.velocitydm.feature.filemanager.viewer

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.velocitydm.core.storage.cache.CachedStreamSpan
import com.velocitydm.core.storage.cache.StreamCacheProvider
import com.velocitydm.core.storage.cache.StreamCacheRegistry
import java.io.File

internal object StreamCacheHelpers {
    private const val MIN_FREE_DISK_RESERVE_BYTES = 128L * 1024L * 1024L // 128 MB reserve
    private const val MIN_CACHE_BYTES = 16L * 1024L * 1024L // 16 MB floor when space permits

    fun computeEffectiveMaxCacheBytes(
        usableSpaceBytes: Long,
        desiredMaxBytes: Long = 512L * 1024L * 1024L
    ): Long {
        if (usableSpaceBytes <= 0L || desiredMaxBytes <= 0L) return 0L
        val availableAfterReserve = usableSpaceBytes - minOf(MIN_FREE_DISK_RESERVE_BYTES, usableSpaceBytes / 4L)
        if (availableAfterReserve < MIN_CACHE_BYTES) return 0L
        val halfUsable = usableSpaceBytes / 2L
        return minOf(desiredMaxBytes, availableAfterReserve, halfUsable).coerceAtLeast(MIN_CACHE_BYTES)
    }

    fun sanitizeCachedSpans(spans: List<CachedStreamSpan>): List<CachedStreamSpan> {
        return spans.filter { span ->
            span.streamOffset >= 0L &&
                span.length > 0L &&
                span.fileOffset >= 0L &&
                span.cacheFilePath.isNotBlank()
        }.sortedBy { it.streamOffset }
    }

    fun computeUniqueCachedBytes(spans: List<CachedStreamSpan>): Long {
        val sorted = sanitizeCachedSpans(spans)
        if (sorted.isEmpty()) return 0L
        var total = 0L
        var curStart = sorted[0].streamOffset
        var curEnd = curStart + sorted[0].length
        for (i in 1 until sorted.size) {
            val s = sorted[i]
            val sStart = s.streamOffset
            val sEnd = sStart + s.length
            if (sStart <= curEnd) {
                if (sEnd > curEnd) curEnd = sEnd
            } else {
                total += (curEnd - curStart)
                curStart = sStart
                curEnd = sEnd
            }
        }
        total += (curEnd - curStart)
        return total
    }
}

/**
 * Manages an LRU disk cache for HTTP/HTTPS progressive stream playback in VideoPlayerPane
 * and exposes completed byte spans to [StreamCacheRegistry] so downloading the stream
 * reuses already-buffered data instead of re-fetching those byte ranges.
 */
@OptIn(UnstableApi::class)
object StreamMediaCache {
    private const val MAX_CACHE_BYTES = 512L * 1024L * 1024L // 512 MB
    private val lock = Any()

    @Volatile
    private var cache: SimpleCache? = null

    fun ensureInitialized(context: Context) {
        runCatching { getCache(context) }
    }

    fun getCache(context: Context): SimpleCache {
        cache?.let { return it }
        return synchronized(lock) {
            cache?.let { return it }
            val appCtx = context.applicationContext
            val cacheDir = File(appCtx.cacheDir, "stream_media_cache").apply { mkdirs() }
            val maxBytes = StreamCacheHelpers.computeEffectiveMaxCacheBytes(
                usableSpaceBytes = cacheDir.usableSpace,
                desiredMaxBytes = MAX_CACHE_BYTES
            )
            val evictor = LeastRecentlyUsedCacheEvictor(maxBytes)
            val dbProvider = StandaloneDatabaseProvider(appCtx)
            val created = SimpleCache(cacheDir, evictor, dbProvider)
            cache = created
            StreamCacheRegistry.registerProvider(object : StreamCacheProvider {
                override fun getCachedSpans(url: String): List<CachedStreamSpan> =
                    snapshotSpans(created, url)
            })
            created
        }
    }

    fun getCachedByteCount(context: Context, url: String?): Long {
        if (url.isNullOrBlank()) return 0L
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return 0L
        }
        val activeCache = cache ?: runCatching { getCache(context) }.getOrNull() ?: return 0L
        return StreamCacheHelpers.computeUniqueCachedBytes(snapshotSpans(activeCache, url))
    }

    private fun snapshotSpans(simpleCache: SimpleCache, url: String): List<CachedStreamSpan> {
        return runCatching {
            val spans = simpleCache.getCachedSpans(url)
            val mapped = spans.mapNotNull { span ->
                val f = span.file
                if (span.isCached &&
                    span.position >= 0L &&
                    f != null &&
                    f.exists() &&
                    span.length > 0L &&
                    f.length() >= span.length
                ) {
                    CachedStreamSpan(
                        streamOffset = span.position,
                        length = span.length,
                        cacheFilePath = f.absolutePath,
                        fileOffset = 0L
                    )
                } else {
                    null
                }
            }
            StreamCacheHelpers.sanitizeCachedSpans(mapped)
        }.getOrElse { err ->
            Log.w("VelocityStreamCache", "Failed reading spans for $url: ${err.message}")
            emptyList()
        }
    }
}

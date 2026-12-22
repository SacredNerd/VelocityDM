package com.velocitydm.core.storage.cache

import java.util.concurrent.CopyOnWriteArrayList

/**
 * Represents a verified cached byte slice on disk for an HTTP/HTTPS stream URL.
 */
data class CachedStreamSpan(
    val streamOffset: Long,
    val length: Long,
    val cacheFilePath: String,
    val fileOffset: Long = 0L
)

interface StreamCacheProvider {
    fun getCachedSpans(url: String): List<CachedStreamSpan>
}

interface StreamDownloadHandler {
    fun launchStreamDownload(
        url: String,
        fileName: String,
        headers: Map<String, String> = emptyMap(),
        totalBytes: Long = 0L
    )
}

/**
 * Bridges playback stream caches (e.g. Media3 SimpleCache in feature-filemanager)
 * with download engines (engine-aria2 MultiPartHttpEngine) without circular module dependencies.
 */
object StreamCacheRegistry {
    private val providers = CopyOnWriteArrayList<StreamCacheProvider>()

    fun registerProvider(provider: StreamCacheProvider) {
        providers.addIfAbsent(provider)
    }

    fun unregisterProvider(provider: StreamCacheProvider) {
        providers.remove(provider)
    }

    internal fun clearProviders() {
        providers.clear()
    }

    fun lookupSpans(candidateUrls: List<String>): List<CachedStreamSpan> {
        val seenKeys = LinkedHashSet<String>()
        candidateUrls.forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty()) seenKeys.add(trimmed)
        }
        if (seenKeys.isEmpty()) return emptyList()

        for (provider in providers) {
            for (url in seenKeys) {
                val spans = runCatching { provider.getCachedSpans(url) }
                    .getOrDefault(emptyList())
                    .filter {
                        it.length > 0L &&
                            it.streamOffset >= 0L &&
                            it.fileOffset >= 0L &&
                            it.cacheFilePath.isNotBlank()
                    }
                if (spans.isNotEmpty()) return spans
            }
        }
        return emptyList()
    }
}

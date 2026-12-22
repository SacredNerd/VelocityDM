package com.velocitydm.core.storage.cache

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.Executors

class StreamCacheRegistryTest {

    @Before
    @After
    fun resetRegistry() {
        StreamCacheRegistry.clearProviders()
    }

    @Test
    fun filtersInvalidSpansAndDeduplicatesCandidateUrls() {
        val provider = object : StreamCacheProvider {
            override fun getCachedSpans(url: String): List<CachedStreamSpan> {
                return if (url == "https://cdn.example.com/video.mp4") {
                    listOf(
                        CachedStreamSpan(streamOffset = -1L, length = 100L, cacheFilePath = "/tmp/bad1"),
                        CachedStreamSpan(streamOffset = 0L, length = 0L, cacheFilePath = "/tmp/bad2"),
                        CachedStreamSpan(streamOffset = 0L, length = 512L, cacheFilePath = "   "),
                        CachedStreamSpan(streamOffset = 0L, length = 1024L, cacheFilePath = "/tmp/good.exo")
                    )
                } else {
                    emptyList()
                }
            }
        }
        StreamCacheRegistry.registerProvider(provider)

        val spans = StreamCacheRegistry.lookupSpans(
            listOf("  ", "https://cdn.example.com/video.mp4 ", "https://cdn.example.com/video.mp4")
        )
        assertEquals(1, spans.size)
        assertEquals("/tmp/good.exo", spans.first().cacheFilePath)
    }

    @Test
    fun handlesConcurrentRegistrationWithoutDuplicates() {
        var callCount = 0
        val provider = object : StreamCacheProvider {
            override fun getCachedSpans(url: String): List<CachedStreamSpan> {
                callCount++
                return emptyList()
            }
        }

        val pool = Executors.newFixedThreadPool(8)
        try {
            val futures = (1..20).map {
                pool.submit { StreamCacheRegistry.registerProvider(provider) }
            }
            futures.forEach { it.get() }
        } finally {
            pool.shutdownNow()
        }

        assertTrue(StreamCacheRegistry.lookupSpans(listOf("https://example.com/a")).isEmpty())
        assertEquals(1, callCount)
    }
}
package com.velocitydm.engine.aria2

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsStreamDownloaderTest {

    @Test
    fun `parseM3u8 parses master playlist variants`() {
        val m3u8 = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            low/prog.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2800000,RESOLUTION=1920x1080
            https://cdn.example.com/high/prog.m3u8
        """.trimIndent()

        val parsed = HlsStreamDownloader.parseM3u8(
            m3u8,
            "https://example.com/videos/master.m3u8".toHttpUrl()
        )
        assertTrue(parsed.isMaster)
        assertEquals(2, parsed.variants.size)
        assertEquals("https://example.com/videos/low/prog.m3u8", parsed.variants[0].url)
        assertEquals("360p", parsed.variants[0].label)
        assertEquals("https://cdn.example.com/high/prog.m3u8", parsed.variants[1].url)
        assertEquals("1080p", parsed.variants[1].label)
        assertEquals(2800000L, parsed.variants[1].bandwidth)
    }

    @Test
    fun `parseM3u8 parses media playlist with init map and AES-128 key`() {
        val m3u8 = """
            #EXTM3U
            #EXT-X-MEDIA-SEQUENCE:10
            #EXT-X-MAP:URI="init.mp4"
            #EXT-X-KEY:METHOD=AES-128,URI="keys/key1.bin",IV=0x0000000000000000000000000000000A
            #EXTINF:6.0,
            seg_0.m4s
            #EXT-X-KEY:METHOD=NONE
            #EXTINF:6.0,
            seg_1.m4s
        """.trimIndent()

        val parsed = HlsStreamDownloader.parseM3u8(
            m3u8,
            "https://example.com/hls/stream.m3u8".toHttpUrl()
        )
        assertFalse(parsed.isMaster)
        assertEquals("https://example.com/hls/init.mp4", parsed.initMapUrl)
        assertEquals(2, parsed.segments.size)

        val seg0 = parsed.segments[0]
        assertEquals("https://example.com/hls/seg_0.m4s", seg0.url)
        assertEquals("https://example.com/hls/keys/key1.bin", seg0.keyUrl)
        assertNotNull(seg0.keyIv)
        assertEquals(16, seg0.keyIv!!.size)
        assertEquals(10L, seg0.mediaSequence)

        val seg1 = parsed.segments[1]
        assertEquals("https://example.com/hls/seg_1.m4s", seg1.url)
        assertNull(seg1.keyUrl)
        assertNull(seg1.keyIv)
        assertEquals(11L, seg1.mediaSequence)
    }

    @Test
    fun `parseM3u8 rejects DRM-protected playlists`() {
        val drmMedia = """
            #EXTM3U
            #EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://fairplay.example.com/key"
            #EXTINF:4.0,
            seg0.ts
        """.trimIndent()

        assertThrows(IllegalStateException::class.java) {
            HlsStreamDownloader.parseM3u8(
                drmMedia,
                "https://example.com/drm/stream.m3u8".toHttpUrl()
            )
        }
    }
}

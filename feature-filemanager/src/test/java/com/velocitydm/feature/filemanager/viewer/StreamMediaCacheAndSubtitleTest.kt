package com.velocitydm.feature.filemanager.viewer

import com.velocitydm.core.storage.cache.CachedStreamSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.net.ServerSocket
import kotlin.concurrent.thread

class StreamMediaCacheAndSubtitleTest {

    @Test
    fun streamCacheHelpers_computeEffectiveMaxCacheBytesRespectsDiskHeadroom() {
        assertEquals(0L, StreamCacheHelpers.computeEffectiveMaxCacheBytes(0L))
        assertEquals(0L, StreamCacheHelpers.computeEffectiveMaxCacheBytes(-100L))
        // Less than 32MB usable space -> disabled (0) to avoid exhausting disk
        assertEquals(0L, StreamCacheHelpers.computeEffectiveMaxCacheBytes(20L * 1024L * 1024L))
        // 400 MB usable space -> half is 200 MB (with 128 MB reserve leaving 272 MB) -> 200 MB
        assertEquals(
            200L * 1024L * 1024L,
            StreamCacheHelpers.computeEffectiveMaxCacheBytes(400L * 1024L * 1024L)
        )
        // 4 GB usable space -> capped at desiredMaxBytes (512 MB)
        assertEquals(
            512L * 1024L * 1024L,
            StreamCacheHelpers.computeEffectiveMaxCacheBytes(4L * 1024L * 1024L * 1024L)
        )
    }

    @Test
    fun streamCacheHelpers_sanitizesAndMergesOverlappingSpans() {
        val spans = listOf(
            CachedStreamSpan(streamOffset = -1L, length = 100L, cacheFilePath = "/tmp/bad"),
            CachedStreamSpan(streamOffset = 0L, length = 0L, cacheFilePath = "/tmp/empty"),
            CachedStreamSpan(streamOffset = 100L, length = 50L, cacheFilePath = ""),
            CachedStreamSpan(streamOffset = 200L, length = 100L, cacheFilePath = "/tmp/c"),
            CachedStreamSpan(streamOffset = 0L, length = 100L, cacheFilePath = "/tmp/a"),
            CachedStreamSpan(streamOffset = 50L, length = 80L, cacheFilePath = "/tmp/b")
        )
        val sanitized = StreamCacheHelpers.sanitizeCachedSpans(spans)
        assertEquals(3, sanitized.size)
        assertEquals(listOf(0L, 50L, 200L), sanitized.map { it.streamOffset })
        // [0..130) = 130 bytes + [200..300) = 100 bytes => 230 unique bytes
        assertEquals(230L, StreamCacheHelpers.computeUniqueCachedBytes(spans))
    }

    @Test
    fun onlineSubtitleFetcher_validatesUrlsAndSanitizesFilenames() {
        assertTrue(OnlineSubtitleFetcher.isSafeHttpUrl("https://opensubtitles-v3.strem.io/sub.srt"))
        assertTrue(OnlineSubtitleFetcher.isSafeHttpUrl("http://127.0.0.1:8080/test.srt"))
        assertFalse(OnlineSubtitleFetcher.isSafeHttpUrl("file:///etc/passwd"))
        assertFalse(OnlineSubtitleFetcher.isSafeHttpUrl("ftp://example.com/sub.srt"))
        assertFalse(OnlineSubtitleFetcher.isSafeHttpUrl("javascript:alert(1)"))
        assertFalse(OnlineSubtitleFetcher.isSafeHttpUrl("   "))

        assertEquals("passwd", OnlineSubtitleFetcher.sanitizeSubtitleBaseName("../../etc/passwd.mp4"))
        assertEquals("evil_movie_", OnlineSubtitleFetcher.sanitizeSubtitleBaseName("..\\..\\evil:movie*.mkv"))
        assertEquals("subtitle", OnlineSubtitleFetcher.sanitizeSubtitleBaseName(".."))
        assertEquals("subtitle", OnlineSubtitleFetcher.sanitizeSubtitleBaseName("   "))
        assertEquals("My Movie 2025", OnlineSubtitleFetcher.sanitizeSubtitleBaseName("My Movie 2025.mp4"))
    }

    @Test
    fun onlineSubtitleFetcher_readBoundedBytesEnforcesLimit() {
        val ok = OnlineSubtitleFetcher.readBoundedBytes(ByteArrayInputStream("hello".toByteArray()), maxBytes = 10)
        assertEquals("hello", ok.toString(Charsets.UTF_8))

        val exceeded = runCatching {
            OnlineSubtitleFetcher.readBoundedBytes(ByteArrayInputStream(ByteArray(25)), maxBytes = 16)
        }
        assertTrue(exceeded.isFailure)
    }

    @Test
    fun onlineSubtitleFetcher_httpGetBytesHandlesSuccess404AndOversizedPayload() {
        val server = ServerSocket(0)
        val thread = thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                sock.use { client ->
                    val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                    val reqLine = reader.readLine().orEmpty()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val os = client.getOutputStream()
                    when {
                        reqLine.contains("/ok.srt") -> {
                            val body = "1\n00:00:01,000 --> 00:00:02,000\nHi\n".toByteArray()
                            os.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            os.write(body)
                        }
                        reqLine.contains("/big.srt") -> {
                            val body = ByteArray(1024)
                            os.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            os.write(body)
                        }
                        else -> {
                            os.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        }
                    }
                    os.flush()
                }
            }
        }

        try {
            val base = "http://127.0.0.1:${server.localPort}"
            val ok = OnlineSubtitleFetcher.httpGetBytes("$base/ok.srt", maxBytes = 512)!!
            assertTrue(ok.toString(Charsets.UTF_8).contains("Hi"))

            assertNull(OnlineSubtitleFetcher.httpGetBytes("$base/missing.srt", maxBytes = 512))

            val tooBig = runCatching { OnlineSubtitleFetcher.httpGetBytes("$base/big.srt", maxBytes = 256) }
            assertTrue(tooBig.isFailure)

            val badScheme = runCatching { OnlineSubtitleFetcher.httpGetBytes("file:///etc/passwd", maxBytes = 256) }
            assertTrue(badScheme.isFailure)
        } finally {
            runCatching { server.close() }
            thread.join(1000)
        }
    }

    @Test
    fun apkSplitInstaller_validatesEntriesAndGeneratesUniqueStagedNames() {
        assertTrue(ApkSplitInstaller.isSafeApkEntryPath("base.apk"))
        assertTrue(ApkSplitInstaller.isSafeApkEntryPath("splits/config.arm64_v8a.apk"))
        assertFalse(ApkSplitInstaller.isSafeApkEntryPath("../evil.apk"))
        assertFalse(ApkSplitInstaller.isSafeApkEntryPath("..\\evil.apk"))
        assertFalse(ApkSplitInstaller.isSafeApkEntryPath("dir/../../evil.apk"))
        assertFalse(ApkSplitInstaller.isSafeApkEntryPath("/absolute.apk"))
        assertFalse(ApkSplitInstaller.isSafeApkEntryPath("C:drive.apk"))
        assertFalse(ApkSplitInstaller.isSafeApkEntryPath("bad\u0000.apk"))

        val staged = ApkSplitInstaller.uniqueStagedApkNames(
            listOf("base.apk", "arm64/config.apk", "armeabi/config.apk", "xxhdpi/config.apk")
        )
        assertEquals(4, staged.toSet().size)
        assertEquals(listOf("base.apk", "config.apk", "config_1.apk", "config_2.apk"), staged)
    }

    @Test
    fun musicMetadataHelper_calculatesSampleSizeAndParsesFilenames() {
        assertEquals(1, MusicMetadataHelper.calculateInSampleSize(400, 400, 512))
        assertEquals(8, MusicMetadataHelper.calculateInSampleSize(4096, 4096, 512))
        assertEquals(2, MusicMetadataHelper.calculateInSampleSize(1200, 800, 512))

        val (title, artist, album) = MusicMetadataHelper.parseFromFileName("Artist Name - Song Title (From Movie) [320kbps].mp3")
        assertEquals("Song Title", title)
        assertEquals("Artist Name", artist)
        assertEquals("Movie", album)
    }
}

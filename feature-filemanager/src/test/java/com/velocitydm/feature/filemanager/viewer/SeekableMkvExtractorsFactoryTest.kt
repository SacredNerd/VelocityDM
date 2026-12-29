package com.velocitydm.feature.filemanager.viewer

import androidx.media3.common.C
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStreamReader
import java.net.ServerSocket
import kotlin.concurrent.thread

class SeekableMkvExtractorsFactoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `MkvClusterSeekMap finds CRC-32 prefixed clusters like HandBrake Vibe MKV`() {
        val mkv = tempFolder.newFile("vibe_sample.mkv")
        val out = ByteArrayOutputStream()
        // 10 KB header padding
        out.write(ByteArray(10_000))
        // Cluster 0 at 0 ms with CRC-32 (0xBF) before Timecode (0xE7)
        val c0Offset = out.size().toLong()
        out.write(byteArrayOf(
            0x1F, 0x43, 0xB6.toByte(), 0x75,
            0x22, 0x23, 0x20,
            0xBF.toByte(), 0x84.toByte(), 0xE7.toByte(), 0xBB.toByte(), 0xFF.toByte(), 0x97.toByte(),
            0xE7.toByte(), 0x81.toByte(), 0x00
        ))
        out.write(ByteArray(300_000))
        // Cluster 1 at 600_000 ms (10 min) with CRC-32
        val c1Offset = out.size().toLong()
        out.write(byteArrayOf(
            0x1F, 0x43, 0xB6.toByte(), 0x75,
            0x20, 0xDF.toByte(), 0x4C,
            0xBF.toByte(), 0x84.toByte(), 0x7A, 0xBE.toByte(), 0x99.toByte(), 0x33,
            0xE7.toByte(), 0x83.toByte(), 0x09, 0x27, 0xC0.toByte()
        ))
        out.write(ByteArray(300_000))
        // Cluster 2 at 1_200_000 ms (20 min)
        val c2Offset = out.size().toLong()
        out.write(byteArrayOf(
            0x1F, 0x43, 0xB6.toByte(), 0x75,
            0x20, 0xDF.toByte(), 0x4C,
            0xBF.toByte(), 0x84.toByte(), 0x11, 0x22, 0x33, 0x44,
            0xE7.toByte(), 0x83.toByte(), 0x12, 0x4F, 0x80.toByte()
        ))
        out.write(ByteArray(200_000))
        mkv.writeBytes(out.toByteArray())

        val seekMap = MkvClusterSeekMap(mkv, 1_200_000_000L)
        assertTrue(seekMap.isSeekable)
        val midPts = seekMap.getSeekPoints(650_000_000L)
        assertEquals(600_000_000L, midPts.first.timeUs)
        assertEquals(c1Offset, midPts.first.position)
        assertTrue(midPts.first.position > c0Offset && midPts.first.position < c2Offset)
    }

    @Test
    fun `MkvClusterSeekMap handles large pre-cluster header over 3MB`() {
        val mkv = tempFolder.newFile("large_header.mkv")
        val out = ByteArrayOutputStream()
        // 3.8 MB pre-cluster header
        out.write(ByteArray(3_800_000))
        val c0Offset = out.size().toLong()
        out.write(byteArrayOf(
            0x1F, 0x43, 0xB6.toByte(), 0x75,
            0x2C, 0xF2.toByte(), 0xBF.toByte(),
            0xE7.toByte(), 0x81.toByte(), 0x00
        ))
        out.write(ByteArray(900_000))
        val c1Offset = out.size().toLong()
        out.write(byteArrayOf(
            0x1F, 0x43, 0xB6.toByte(), 0x75,
            0x29, 0x46, 0xED.toByte(),
            0xE7.toByte(), 0x83.toByte(), 0x09, 0x27, 0xC0.toByte()
        ))
        out.write(ByteArray(100_000))
        mkv.writeBytes(out.toByteArray())

        val seekMap = MkvClusterSeekMap(mkv, 610_000_000L)
        val startPts = seekMap.getSeekPoints(0L)
        assertEquals(c0Offset, startPts.first.position)

        val midPts = seekMap.getSeekPoints(605_000_000L)
        assertEquals(600_000_000L, midPts.first.timeUs)
        assertEquals(c1Offset, midPts.first.position)
    }

    @Test
    fun `OnlineSubtitleFetcher cleanSearchQuery strips release tags`() {
        assertEquals(
            "Vibe 2026",
            OnlineSubtitleFetcher.cleanSearchQuery("Vibe.2026.720p.WEB-DL.Multi.Audio.ESub.x264.mkv")
        )
        assertEquals(
            "Udta Teer 2026",
            OnlineSubtitleFetcher.cleanSearchQuery("(Movies4u.Foo).Udta.Teer.2026.720p.Hindi.DS4K.WEB-DL.5.1.ESub.x264.mkv")
        )
    }

    @Test
    fun `MkvClusterSeekMap seeks over HTTP Range requests with auth headers`() {
        val out = ByteArrayOutputStream()
        out.write(ByteArray(10_000))
        val c0Offset = out.size().toLong()
        out.write(byteArrayOf(
            0x1F, 0x43, 0xB6.toByte(), 0x75,
            0x22, 0x23, 0x20,
            0xE7.toByte(), 0x81.toByte(), 0x00
        ))
        out.write(ByteArray(220_000))
        val c1Offset = out.size().toLong()
        out.write(byteArrayOf(
            0x1F, 0x43, 0xB6.toByte(), 0x75,
            0x20, 0xDF.toByte(), 0x4C,
            0xE7.toByte(), 0x83.toByte(), 0x09, 0x27, 0xC0.toByte()
        ))
        out.write(ByteArray(220_000))
        val c2Offset = out.size().toLong()
        out.write(byteArrayOf(
            0x1F, 0x43, 0xB6.toByte(), 0x75,
            0x20, 0xDF.toByte(), 0x4C,
            0xE7.toByte(), 0x83.toByte(), 0x12, 0x4F, 0x80.toByte()
        ))
        out.write(ByteArray(100_000))
        val payload = out.toByteArray()

        var observedReferer: String? = null
        val server = ServerSocket(0)
        val serverThread = thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                sock.use { client ->
                    val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                    val headers = mutableListOf<String>()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        headers += line
                    }
                    val rangeHeader = headers.firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                    observedReferer = headers.firstOrNull { it.startsWith("Referer:", ignoreCase = true) }
                        ?.substringAfter(':')?.trim() ?: observedReferer
                    val match = Regex("bytes=(\\d+)-(\\d+)", RegexOption.IGNORE_CASE).find(rangeHeader.orEmpty())
                    val start = match?.groupValues?.get(1)?.toInt() ?: 0
                    val end = (match?.groupValues?.get(2)?.toInt() ?: (payload.size - 1)).coerceAtMost(payload.size - 1)
                    val sliceLen = (end - start + 1).coerceAtLeast(0)
                    val os = client.getOutputStream()
                    os.write(
                        ("HTTP/1.1 206 Partial Content\r\n" +
                            "Content-Range: bytes $start-$end/${payload.size}\r\n" +
                            "Content-Length: $sliceLen\r\n" +
                            "Connection: close\r\n\r\n").toByteArray()
                    )
                    os.write(payload, start, sliceLen)
                    os.flush()
                }
            }
        }

        try {
            val httpReader = HttpRangeByteReader(
                url = "http://127.0.0.1:${server.localPort}/movie.mkv",
                headers = mapOf("Referer" to "https://source.example/")
            ).also { it.ensureLength() }

            val seekMap = MkvClusterSeekMap(httpReader, 1_200_000_000L)
            assertTrue(seekMap.isSeekable)
            val midPts = seekMap.getSeekPoints(650_000_000L)
            assertEquals(600_000_000L, midPts.first.timeUs)
            assertEquals(c1Offset, midPts.first.position)
            assertTrue(midPts.first.position > c0Offset && midPts.first.position < c2Offset)
            assertEquals("https://source.example/", observedReferer)
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun `HttpRangeByteReader disables gracefully when server returns 200 without Range support`() {
        val server = ServerSocket(0)
        val serverThread = thread(isDaemon = true) {
            val sock = runCatching { server.accept() }.getOrNull() ?: return@thread
            sock.use { client ->
                val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }
                val os = client.getOutputStream()
                os.write("HTTP/1.1 200 OK\r\nContent-Length: 4\r\nConnection: close\r\n\r\ntest".toByteArray())
                os.flush()
            }
        }

        try {
            val httpReader = HttpRangeByteReader(
                url = "http://127.0.0.1:${server.localPort}/stream.mkv"
            ).also { it.ensureLength() }
            assertEquals(-1L, httpReader.length)
            assertFalse(MkvClusterSeekMap(httpReader, 600_000_000L).isSeekable)
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun `MkvClusterSeekMap handles invalid duration or empty file without throwing`() {
        val emptyFile = tempFolder.newFile("empty.mkv")
        val unsetSeekMap = MkvClusterSeekMap(emptyFile, C.TIME_UNSET)
        assertFalse(unsetSeekMap.isSeekable)
        val pt = unsetSeekMap.getSeekPoints(5_000_000L)
        assertEquals(0L, pt.first.timeUs)
        assertEquals(0L, pt.first.position)

        val zeroDurSeekMap = MkvClusterSeekMap(emptyFile, 0L)
        assertFalse(zeroDurSeekMap.isSeekable)
        assertEquals(0L, zeroDurSeekMap.getSeekPoints(10_000L).first.position)
    }

    @Test
    fun `MkvClusterSeekMap skips Void Position and PrevSize headers before Timecode`() {
        val mkv = tempFolder.newFile("header_elements.mkv")
        val out = ByteArrayOutputStream()
        out.write(ByteArray(4096))
        val c0Offset = out.size().toLong()
        // Cluster with Void (0xEC, len 2), Position (0xA7, len 1), PrevSize (0xAB, len 1), then Timecode (0xE7 = 0)
        out.write(byteArrayOf(
            0x1F, 0x43, 0xB6.toByte(), 0x75,
            0x20, 0x10, 0x00,
            0xEC.toByte(), 0x82.toByte(), 0x00, 0x00,
            0xA7.toByte(), 0x81.toByte(), 0x01,
            0xAB.toByte(), 0x81.toByte(), 0x00,
            0xE7.toByte(), 0x81.toByte(), 0x00
        ))
        out.write(ByteArray(120_000))
        val c1Offset = out.size().toLong()
        // Cluster 1 at 300_000 ms with Void then Timecode
        out.write(byteArrayOf(
            0x1F, 0x43, 0xB6.toByte(), 0x75,
            0x20, 0x10, 0x00,
            0xEC.toByte(), 0x81.toByte(), 0x00,
            0xE7.toByte(), 0x83.toByte(), 0x04, 0x93.toByte(), 0xE0.toByte()
        ))
        out.write(ByteArray(60_000))
        mkv.writeBytes(out.toByteArray())

        val seekMap = MkvClusterSeekMap(mkv, 350_000_000L)
        assertTrue(seekMap.isSeekable)
        assertEquals(c0Offset, seekMap.getSeekPoints(0L).first.position)
        val mid = seekMap.getSeekPoints(310_000_000L)
        assertEquals(300_000_000L, mid.first.timeUs)
        assertEquals(c1Offset, mid.first.position)
    }

    @Test
    fun `HttpRangeByteReader caches chunks and clamps out of bounds reads`() {
        val payload = ByteArray(1024) { (it % 251).toByte() }
        var requestCount = 0
        val server = ServerSocket(0)
        val serverThread = thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                sock.use { client ->
                    requestCount++
                    val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                    var rangeHeader: String? = null
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Range:", ignoreCase = true)) rangeHeader = line
                    }
                    val match = Regex("bytes=(\\d+)-(\\d+)").find(rangeHeader.orEmpty())
                    val start = match?.groupValues?.get(1)?.toInt() ?: 0
                    val end = (match?.groupValues?.get(2)?.toInt() ?: (payload.size - 1)).coerceAtMost(payload.size - 1)
                    val len = (end - start + 1).coerceAtLeast(0)
                    val os = client.getOutputStream()
                    os.write(
                        ("HTTP/1.1 206 Partial Content\r\n" +
                            "Content-Range: bytes $start-$end/${payload.size}\r\n" +
                            "Content-Length: $len\r\n" +
                            "Connection: close\r\n\r\n").toByteArray()
                    )
                    os.write(payload, start, len)
                    os.flush()
                }
            }
        }

        try {
            val reader = HttpRangeByteReader(
                url = "http://127.0.0.1:${server.localPort}/chunk.mkv",
                knownLength = payload.size.toLong()
            )
            val full = reader.readRange(0L, 512)
            assertEquals(512, full.size)
            assertEquals(1, requestCount)

            // Sub-slice inside [0, 512) should be served from chunkCache without HTTP call
            val sub = reader.readRange(100L, 64)
            assertEquals(64, sub.size)
            assertEquals(payload[100], sub[0])
            assertEquals(1, requestCount)

            // Out-of-bounds reads return empty without hitting network
            assertEquals(0, reader.readRange(-1L, 16).size)
            assertEquals(0, reader.readRange(2048L, 16).size)
            assertEquals(0, reader.readRange(0L, 0).size)
            assertEquals(1, requestCount)
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun `MkvClusterSeekMap skips non-keyframe video clusters and aligns to video keyframe time`() {
        val mkv = tempFolder.newFile("keyframe_align.mkv")
        val out = ByteArrayOutputStream()

        // EBML Tracks (0x1654AE6B) defining Track 1 = Video (0x01) and Track 2 = Audio (0x02)
        // TrackEntry 1: AE 86 D7 81 01 83 81 01
        // TrackEntry 2: AE 86 D7 81 02 83 81 02
        out.write(byteArrayOf(
            0x16, 0x54, 0xAE.toByte(), 0x6B, 0x90.toByte(),
            0xAE.toByte(), 0x86.toByte(), 0xD7.toByte(), 0x81.toByte(), 0x01, 0x83.toByte(), 0x81.toByte(), 0x01,
            0xAE.toByte(), 0x86.toByte(), 0xD7.toByte(), 0x81.toByte(), 0x02, 0x83.toByte(), 0x81.toByte(), 0x02
        ))
        out.write(ByteArray(4096))

        // Cluster 0 at 0 ms with Video Keyframe (SimpleBlock track=1, rel=0, flags=0x80)
        val c0Offset = out.size().toLong()
        out.write(byteArrayOf(
            0x1F, 0x43, 0xB6.toByte(), 0x75, 0x01, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00,
            0xE7.toByte(), 0x81.toByte(), 0x00,
            0xA3.toByte(), 0x85.toByte(), 0x81.toByte(), 0x00, 0x00, 0x80.toByte(), 0x11
        ))
        out.write(ByteArray(80_000))

        // Cluster 1 at 8_000 ms: Audio at rel=0, Video Keyframe at rel=1500ms (0x05DC)
        val c1Offset = out.size().toLong()
        out.write(byteArrayOf(
            0x1F, 0x43, 0xB6.toByte(), 0x75, 0x01, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00,
            0xE7.toByte(), 0x82.toByte(), 0x1F, 0x40, // 8000 ms
            0xA3.toByte(), 0x85.toByte(), 0x82.toByte(), 0x00, 0x00, 0x80.toByte(), 0x22, // Audio KF at +0ms
            0xA3.toByte(), 0x85.toByte(), 0x81.toByte(), 0x05, 0xDC.toByte(), 0x80.toByte(), 0x33 // Video KF at +1500ms
        ))
        out.write(ByteArray(80_000))

        // Cluster 2 at 10_000 ms: Audio KF at +0ms, Video P-frame ONLY (flags=0x00 -> NO video keyframe!)
        val c2Offset = out.size().toLong()
        out.write(byteArrayOf(
            0x1F, 0x43, 0xB6.toByte(), 0x75, 0x01, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00,
            0xE7.toByte(), 0x82.toByte(), 0x27, 0x10, // 10000 ms
            0xA3.toByte(), 0x85.toByte(), 0x82.toByte(), 0x00, 0x00, 0x80.toByte(), 0x22, // Audio KF at +0ms
            0xA3.toByte(), 0x85.toByte(), 0x81.toByte(), 0x00, 0x20, 0x00, 0x44 // Video P-frame (flags=0x00)
        ))
        out.write(ByteArray(60_000))
        mkv.writeBytes(out.toByteArray())

        val seekMap = MkvClusterSeekMap(mkv, 15_000_000L)
        assertTrue(seekMap.isSeekable)

        // Seeking to 10.5s must avoid Cluster 2 (no video keyframe -> freezes video!) and align to Cluster 1's video keyframe (8000+1500 = 9500ms)
        val pts = seekMap.getSeekPoints(10_500_000L)
        assertEquals(c1Offset, pts.first.position)
        assertEquals(9_500_000L, pts.first.timeUs)
        assertTrue(pts.first.position != c2Offset)
        assertTrue(pts.first.position > c0Offset)
    }
}

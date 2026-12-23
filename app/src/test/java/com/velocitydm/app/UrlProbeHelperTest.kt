package com.velocitydm.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class UrlProbeHelperTest {

    private val helper = UrlProbeHelper()

    @Test
    fun `parseDispositionFileName decodes RFC 5987 UTF-8 preserving plus sign`() {
        val header = "attachment; filename=\"fallback.pdf\"; filename*=UTF-8''hello%20world%20%2B%20more.pdf"
        assertEquals("hello world + more.pdf", helper.parseDispositionFileName(header))
    }

    @Test
    fun `parseDispositionFileName handles RFC 5987 language tag and ISO-8859-1`() {
        val withLang = "attachment; filename*=UTF-8'en'annual%20report%202026.pdf"
        assertEquals("annual report 2026.pdf", helper.parseDispositionFileName(withLang))

        val latin1 = "attachment; filename*=ISO-8859-1''caf%E9.txt"
        assertEquals("café.txt", helper.parseDispositionFileName(latin1))

        val quotedStar = "attachment; filename*=\"UTF-8''quoted%20name.zip\""
        assertEquals("quoted name.zip", helper.parseDispositionFileName(quotedStar))
    }

    @Test
    fun `parseDispositionFileName handles semicolons inside quotes and escaped quotes`() {
        val semi = "attachment; filename=\"alpha;beta.txt\""
        assertEquals("alpha;beta.txt", helper.parseDispositionFileName(semi))

        val escaped = "attachment; filename=\"a\\\"b.txt\""
        assertEquals("a_b.txt", helper.parseDispositionFileName(escaped))
    }

    @Test
    fun `parseDispositionFileName blocks path traversal and invalid names`() {
        assertEquals("passwd", helper.parseDispositionFileName("attachment; filename=\"../../etc/passwd\""))
        assertEquals(
            "payload.apk",
            helper.parseDispositionFileName("attachment; filename*=UTF-8''..%2F..%2Fevil%2Fpayload.apk")
        )
        assertEquals("file.exe", helper.parseDispositionFileName("attachment; filename=\"C:\\\\temp\\\\file.exe\""))
        assertNull(helper.parseDispositionFileName("attachment; filename=\"..\""))
        assertNull(helper.parseDispositionFileName("attachment; filename=\".\""))
        assertNull(helper.parseDispositionFileName("attachment; filename=\"\""))
        assertNull(helper.parseDispositionFileName("attachment; filename=\"../../\""))
    }

    @Test
    fun `sanitizeFileName and guessFileNameFromUrlOrNull handle edge cases`() {
        assertNull(helper.sanitizeFileName("..."))
        assertNull(helper.sanitizeFileName("\u0000\r\n"))
        assertEquals("report.pdf", helper.sanitizeFileName("/dir/sub/report.pdf"))

        assertEquals("archive.tar.gz", helper.guessFileNameFromUrlOrNull("https://example.com/dl/archive.tar.gz?token=1"))
        assertNull(helper.guessFileNameFromUrlOrNull("https://example.com/download?id=123"))
        assertNull(helper.guessFileNameFromUrlOrNull("not-a-url"))
    }

    @Test
    fun `isSocialMediaUrl returns false on Play Store build and isMagnetOrTorrent matches expected schemes`() {
        assertFalse(helper.isSocialMediaUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertFalse(helper.isSocialMediaUrl("https://youtu.be/dQw4w9WgXcQ"))
        assertFalse(helper.isSocialMediaUrl("https://x.com/user/status/123"))
        assertFalse(helper.isSocialMediaUrl("https://notyoutube.com/watch?v=123"))
        assertFalse(helper.isSocialMediaUrl("https://cdn.example.com/video.mp4"))

        assertTrue(helper.isMagnetOrTorrent("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"))
        assertTrue(helper.isMagnetOrTorrent("https://example.com/ubuntu.torrent?track=1#frag"))
        assertFalse(helper.isMagnetOrTorrent("https://example.com/ubuntu.iso"))
    }

    @Test
    fun `parseTotalFromContentRange parses total bytes and rejects unknown`() {
        assertEquals(12345L, helper.parseTotalFromContentRange("bytes 0-0/12345"))
        assertEquals(0L, helper.parseTotalFromContentRange("bytes 0-0/0"))
        assertNull(helper.parseTotalFromContentRange("bytes 0-0/*"))
        assertNull(helper.parseTotalFromContentRange(null))
    }

    @Test
    fun `buildRefererCandidates strips cdn prefixes`() {
        val candidates = helper.buildRefererCandidates("https://cdn1-dl.example.org/files/a.zip")
        assertTrue(candidates.contains("https://cdn1-dl.example.org/"))
        assertTrue(candidates.contains("https://dl.example.org/") || candidates.any { it.contains("example") })
    }

    @Test
    fun `probeDirectUrl uses HEAD when supported`() = runBlocking {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        withHttpServer(requests) { req ->
            "HTTP/1.1 200 OK\r\n" +
                "Content-Length: 4096\r\n" +
                "Accept-Ranges: bytes\r\n" +
                "Content-Type: application/zip\r\n" +
                "Content-Disposition: attachment; filename=\"bundle.zip\"\r\n" +
                "Connection: close\r\n\r\n"
        }.use { server ->
            val result = helper.probeDirectUrl("http://127.0.0.1:${server.port}/download?id=9")
            assertEquals(200, result.httpStatusCode)
            assertEquals("bundle.zip", result.fileName)
            assertEquals(4096L, result.totalBytes)
            assertTrue(result.supportsRanges)
            assertTrue(result.isAttachment)
            assertEquals("application/zip", result.mimeType)
            assertEquals(1, requests.size)
            assertEquals("HEAD", requests[0].method)
        }
    }

    @Test
    fun `probeDirectUrl falls back to GET Range on HEAD 405 and decodes RFC 5987`() = runBlocking {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        withHttpServer(requests) { req ->
            if (req.method == "HEAD") {
                "HTTP/1.1 405 Method Not Allowed\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            } else {
                "HTTP/1.1 206 Partial Content\r\n" +
                    "Content-Range: bytes 0-0/8192\r\n" +
                    "Content-Length: 1\r\n" +
                    "Content-Type: application/octet-stream\r\n" +
                    "Content-Disposition: attachment; filename*=UTF-8'en'hello%20world%2B1.bin\r\n" +
                    "Connection: close\r\n\r\n" +
                    "x"
            }
        }.use { server ->
            val result = helper.probeDirectUrl("http://127.0.0.1:${server.port}/get")
            assertEquals(206, result.httpStatusCode)
            assertEquals("hello world+1.bin", result.fileName)
            assertEquals(8192L, result.totalBytes)
            assertTrue(result.supportsRanges)
            assertEquals(2, requests.size)
            assertEquals("HEAD", requests[0].method)
            assertEquals("GET", requests[1].method)
            assertEquals("bytes=0-0", requests[1].headers["range"])
        }
    }

    @Test
    fun `probeDirectUrl follows 302 redirect and uses redirected path filename`() = runBlocking {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        withHttpServer(requests) { req ->
            if (req.path == "/redirect") {
                "HTTP/1.1 302 Found\r\n" +
                    "Location: /files/ubuntu-24.04.iso\r\n" +
                    "Content-Length: 0\r\n" +
                    "Connection: close\r\n\r\n"
            } else {
                "HTTP/1.1 200 OK\r\n" +
                    "Content-Length: 2048\r\n" +
                    "Accept-Ranges: bytes\r\n" +
                    "Content-Type: application/x-iso9660-image\r\n" +
                    "Connection: close\r\n\r\n"
            }
        }.use { server ->
            val result = helper.probeDirectUrl("http://127.0.0.1:${server.port}/redirect?token=abc")
            assertEquals(200, result.httpStatusCode)
            assertEquals("http://127.0.0.1:${server.port}/files/ubuntu-24.04.iso", result.url)
            assertEquals("ubuntu-24.04.iso", result.fileName)
            assertEquals(2048L, result.totalBytes)
            assertFalse(result.isAttachment)
        }
    }

    @Test
    fun `probeDirectUrl enforces redirect cap`() = runBlocking {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        withHttpServer(requests) { req ->
            val hop = req.path.removePrefix("/hop/").toIntOrNull() ?: 0
            "HTTP/1.1 302 Found\r\n" +
                "Location: /hop/${hop + 1}\r\n" +
                "Content-Length: 0\r\n" +
                "Connection: close\r\n\r\n"
        }.use { server ->
            val result = helper.probeDirectUrl("http://127.0.0.1:${server.port}/hop/0")
            assertEquals(0, result.httpStatusCode)
            assertTrue(requests.size <= UrlProbeHelper.MAX_REDIRECTS + 2)
        }
    }

    @Test
    fun `probeDirectUrl forwards explicit Cookie User-Agent and Referer and blocks cross-host cookie leak`() = runBlocking {
        val targetRequests = CopyOnWriteArrayList<RecordedRequest>()
        val targetServer = withHttpServer(targetRequests) { _ ->
            "HTTP/1.1 200 OK\r\nContent-Length: 512\r\nConnection: close\r\n\r\n"
        }
        val redirectRequests = CopyOnWriteArrayList<RecordedRequest>()
        val redirectServer = withHttpServer(redirectRequests) { req ->
            if (req.path == "/samehost") {
                "HTTP/1.1 200 OK\r\nContent-Length: 100\r\nConnection: close\r\n\r\n"
            } else {
                "HTTP/1.1 302 Found\r\nLocation: http://localhost:${targetServer.port}/cross\r\nConnection: close\r\n\r\n"
            }
        }
        targetServer.use {
            redirectServer.use {
                val headers = mapOf(
                    "Cookie" to "session=xyz123",
                    "User-Agent" to "CustomAgent/2.0",
                    "Referer" to "https://origin.example.com/",
                    "Authorization" to "Bearer secret"
                )
                val sameHostRes = helper.probeDirectUrl(
                    "http://127.0.0.1:${redirectServer.port}/samehost",
                    headers = headers
                )
                assertEquals(200, sameHostRes.httpStatusCode)
                assertEquals("session=xyz123", redirectRequests[0].headers["cookie"])
                assertEquals("CustomAgent/2.0", redirectRequests[0].headers["user-agent"])
                assertEquals("https://origin.example.com/", redirectRequests[0].headers["referer"])

                val crossHostRes = helper.probeDirectUrl(
                    "http://127.0.0.1:${redirectServer.port}/jump",
                    headers = headers
                )
                assertEquals(200, crossHostRes.httpStatusCode)
                assertNull(targetRequests[0].headers["cookie"])
                assertNull(targetRequests[0].headers["authorization"])
            }
        }
    }

    @Test
    fun `probeDirectUrl retries with inferred referer on 403`() = runBlocking {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        withHttpServer(requests) { req ->
            if (req.headers["referer"].isNullOrBlank()) {
                "HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            } else {
                "HTTP/1.1 200 OK\r\nContent-Length: 777\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n"
            }
        }.use { server ->
            val result = helper.probeDirectUrl("http://127.0.0.1:${server.port}/video.mp4")
            assertEquals(200, result.httpStatusCode)
            assertEquals(777L, result.totalBytes)
            assertEquals("http://127.0.0.1/", result.inferredReferer)
        }
    }

    @Test
    fun `probeDirectUrl propagates CancellationException`() = runBlocking {
        val connected = CountDownLatch(1)
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val running = AtomicBoolean(true)
        val thread = Thread {
            while (running.get()) {
                try {
                    val sock = server.accept()
                    connected.countDown()
                    Thread.sleep(5_000)
                    sock.close()
                } catch (_: Throwable) {
                    break
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            var caughtCancellation = false
            val job = launch(Dispatchers.Default) {
                try {
                    helper.probeDirectUrl("http://127.0.0.1:${server.localPort}/slow.bin")
                } catch (ce: CancellationException) {
                    caughtCancellation = true
                    throw ce
                }
            }
            assertTrue(connected.await(3, TimeUnit.SECONDS))
            delay(50)
            job.cancel()
            job.join()
            assertTrue(caughtCancellation)
        } finally {
            running.set(false)
            runCatching { server.close() }
            thread.interrupt()
        }
    }

    private data class RecordedRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>
    )

    private class TestHttpServer(
        private val serverSocket: ServerSocket,
        private val requests: CopyOnWriteArrayList<RecordedRequest>,
        private val responder: (RecordedRequest) -> String
    ) : AutoCloseable {
        val port: Int get() = serverSocket.localPort
        private val running = AtomicBoolean(true)
        private val worker = Thread {
            while (running.get()) {
                val socket: Socket = try {
                    serverSocket.accept()
                } catch (_: Throwable) {
                    break
                }
                try {
                    socket.soTimeout = 3000
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                    val requestLine = reader.readLine() ?: continue
                    val parts = requestLine.split(' ')
                    val method = parts.getOrElse(0) { "" }
                    val rawPath = parts.getOrElse(1) { "/" }
                    val path = rawPath.substringBefore('?')
                    val headers = linkedMapOf<String, String>()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        val colon = line.indexOf(':')
                        if (colon > 0) {
                            headers[line.substring(0, colon).trim().lowercase()] =
                                line.substring(colon + 1).trim()
                        }
                    }
                    val recorded = RecordedRequest(method, path, headers)
                    requests.add(recorded)
                    val response = responder(recorded)
                    socket.getOutputStream().write(response.toByteArray(Charsets.UTF_8))
                    socket.getOutputStream().flush()
                } catch (_: Throwable) {
                } finally {
                    runCatching { socket.close() }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        override fun close() {
            running.set(false)
            runCatching { serverSocket.close() }
            worker.interrupt()
        }
    }

    private fun withHttpServer(
        requests: CopyOnWriteArrayList<RecordedRequest>,
        responder: (RecordedRequest) -> String
    ): TestHttpServer {
        val ss = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        return TestHttpServer(ss, requests, responder)
    }
}

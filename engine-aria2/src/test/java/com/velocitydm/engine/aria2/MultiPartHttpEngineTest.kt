package com.velocitydm.engine.aria2

import android.net.Network
import com.velocitydm.core.storage.db.DownloadDao
import com.velocitydm.core.storage.db.DownloadEntity
import com.velocitydm.core.storage.model.DownloadSourceType
import com.velocitydm.core.storage.model.DownloadStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class MultiPartHttpEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }

    private class FakeDownloadDao : DownloadDao {
        private val map = ConcurrentHashMap<String, DownloadEntity>()
        private val flow = MutableStateFlow<List<DownloadEntity>>(emptyList())

        private fun publish() {
            flow.value = map.values.sortedByDescending { it.createdAt }
        }

        override fun observeAll(): Flow<List<DownloadEntity>> = flow

        override fun observeByStatuses(statuses: List<DownloadStatus>): Flow<List<DownloadEntity>> =
            flow.map { list -> list.filter { it.status in statuses } }

        override suspend fun getById(id: String): DownloadEntity? = map[id]

        override suspend fun getByGid(gid: String): DownloadEntity? =
            map.values.firstOrNull { it.gid == gid }

        override suspend fun getActiveOrExtracting(): List<DownloadEntity> =
            map.values.filter { it.status == DownloadStatus.ACTIVE || it.status == DownloadStatus.EXTRACTING }

        override suspend fun findByFileName(fileName: String): DownloadEntity? =
            map.values.firstOrNull { it.fileName.equals(fileName, ignoreCase = true) }

        override suspend fun getCompleted(): List<DownloadEntity> =
            map.values.filter { it.status == DownloadStatus.COMPLETED }

        override suspend fun updateFinalUri(oldUri: String, newUri: String) {
            map.entries.forEach { (k, v) ->
                if (v.finalUri == oldUri) map[k] = v.copy(finalUri = newUri)
            }
            publish()
        }

        override suspend fun upsert(entity: DownloadEntity) {
            map[entity.id] = entity
            publish()
        }

        override suspend fun deleteById(id: String) {
            map.remove(id)
            publish()
        }
    }

    private class FakeHttpStorage(
        private val stagingDir: File,
        private val exportDir: File
    ) : HttpEngineStorage {
        val failNextExport = AtomicBoolean(false)

        override fun getStagingDir(): File = stagingDir.apply { mkdirs() }

        override suspend fun exportToDestination(
            stagingFile: File,
            displayName: String,
            safTreeUri: String?,
            relativeSubdir: String?
        ): Result<String> {
            if (failNextExport.getAndSet(false)) {
                return Result.failure(IllegalStateException("Simulated SAF export failure"))
            }
            exportDir.mkdirs()
            val dest = File(exportDir, displayName)
            stagingFile.copyTo(dest, overwrite = true)
            stagingFile.delete()
            return Result.success(dest.toURI().toString())
        }
    }

    private class FakeSettings(
        var maxConcurrent: Int = 3,
        var defaultSaf: String? = null
    ) : HttpEngineSettings {
        override suspend fun maxConcurrentDownloads(): Int = maxConcurrent
        override suspend fun defaultSafTreeUri(): String? = defaultSaf
    }

    private class FakeNetwork(
        var defaultTransportCellular: Boolean = false
    ) : HttpEngineNetwork {
        val wifiBytes = AtomicLong(0L)
        val cellularBytes = AtomicLong(0L)
        override fun startMonitoring() {}
        override val wifiNetwork: Network? = null
        override val cellularNetwork: Network? = null
        override fun isCellularCapReached(): Boolean = false
        override fun isDefaultTransportCellular(): Boolean = defaultTransportCellular
        override fun recordBytes(isCellular: Boolean, bytes: Long) {
            if (isCellular) cellularBytes.addAndGet(bytes) else wifiBytes.addAndGet(bytes)
        }
    }

    private class FakeNotifications : HttpEngineNotifications {
        val completedEntities = CopyOnWriteArrayList<DownloadEntity>()
        val failedEntities = CopyOnWriteArrayList<DownloadEntity>()
        override fun startForegroundService() {}
        override fun requestImmediateRefresh() {}
        override fun dismissProgressNotification(downloadId: String) {}
        override fun dismissForDownload(downloadId: String) {}
        override fun showCompletedNotification(entity: DownloadEntity) {
            completedEntities.add(entity)
        }
        override fun showErrorNotification(entity: DownloadEntity) {
            failedEntities.add(entity)
        }
    }

    private data class HttpReq(
        val method: String,
        val path: String,
        val headers: Map<String, String>
    )

    private class TestHttpServer(
        private val handler: (HttpReq, OutputStream, Socket) -> Unit
    ) : AutoCloseable {
        private val serverSocket = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        private val running = AtomicBoolean(true)
        val requests = CopyOnWriteArrayList<HttpReq>()
        val port: Int get() = serverSocket.localPort

        fun url(path: String = "/file.bin"): String = "http://127.0.0.1:$port$path"

        private val acceptThread = thread(isDaemon = true) {
            while (running.get()) {
                val socket = runCatching { serverSocket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        socket.use { s ->
                            val input = BufferedInputStream(s.getInputStream())
                            val headerBytes = ByteArrayOutputStream()
                            var p3 = 0
                            var p2 = 0
                            var p1 = 0
                            while (true) {
                                val b = input.read()
                                if (b == -1) return@use
                                headerBytes.write(b)
                                if (p3 == '\r'.code && p2 == '\n'.code && p1 == '\r'.code && b == '\n'.code) break
                                p3 = p2
                                p2 = p1
                                p1 = b
                            }
                            val lines = headerBytes.toString(StandardCharsets.UTF_8.name())
                                .split("\r\n")
                                .filter { it.isNotEmpty() }
                            if (lines.isEmpty()) return@use
                            val requestLine = lines.first().split(' ')
                            val method = requestLine.getOrElse(0) { "GET" }
                            val path = requestLine.getOrElse(1) { "/" }
                            val headers = LinkedHashMap<String, String>()
                            for (line in lines.drop(1)) {
                                val idx = line.indexOf(':')
                                if (idx > 0) {
                                    headers[line.substring(0, idx).trim().lowercase()] =
                                        line.substring(idx + 1).trim()
                                }
                            }
                            val req = HttpReq(method, path, headers)
                            requests.add(req)
                            handler(req, s.getOutputStream(), s)
                        }
                    }
                }
            }
        }

        override fun close() {
            running.set(false)
            runCatching { serverSocket.close() }
            acceptThread.join(1_000L)
        }
    }

    private fun createEngine(
        dao: FakeDownloadDao = FakeDownloadDao(),
        storage: FakeHttpStorage = FakeHttpStorage(tempFolder.newFolder("staging"), tempFolder.newFolder("export")),
        settings: FakeSettings = FakeSettings(),
        network: FakeNetwork = FakeNetwork(),
        notifications: FakeNotifications = FakeNotifications()
    ): Triple<MultiPartHttpEngine, FakeDownloadDao, FakeHttpStorage> {
        val engine = MultiPartHttpEngine(
            downloadDao = dao,
            storage = storage,
            settings = settings,
            network = network,
            notifications = notifications
        )
        return Triple(engine, dao, storage)
    }

    private suspend fun awaitTerminalStatus(
        dao: FakeDownloadDao,
        id: String,
        timeoutMs: Long = 10_000L
    ): DownloadEntity {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val entity = dao.getById(id)
            if (entity != null && (entity.status == DownloadStatus.COMPLETED || entity.status == DownloadStatus.ERROR)) {
                return entity
            }
            delay(30L)
        }
        error("Timed out waiting for terminal status for $id; current=${dao.getById(id)}")
    }

    private fun parseRangeHeader(range: String?): Pair<Long, Long>? {
        if (range == null || !range.startsWith("bytes=")) return null
        val spec = range.removePrefix("bytes=").trim()
        val dash = spec.indexOf('-')
        if (dash <= 0) return null
        val start = spec.substring(0, dash).toLongOrNull() ?: return null
        val end = spec.substring(dash + 1).toLongOrNull() ?: return null
        return start to end
    }

    private fun writeBytesRangeResponse(out: OutputStream, payload: ByteArray, start: Long, end: Long) {
        val clampedEnd = end.coerceAtMost(payload.size.toLong() - 1L)
        val len = (clampedEnd - start + 1L).toInt()
        val header = buildString {
            append("HTTP/1.1 206 Partial Content\r\n")
            append("Content-Type: application/octet-stream\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Range: bytes $start-$clampedEnd/${payload.size}\r\n")
            append("Content-Length: $len\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(StandardCharsets.UTF_8)
        out.write(header)
        out.write(payload, start.toInt(), len)
        out.flush()
    }

    @Test
    fun `downloads large file over multiple Range 206 parts with exact byte integrity`() = runBlocking {
        val payload = ByteArray(1_500_000) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
        val rangeRequests = CopyOnWriteArrayList<Pair<Long, Long>>()

        TestHttpServer { req, out, _ ->
            val range = parseRangeHeader(req.headers["range"])
            if (range != null) {
                rangeRequests.add(range)
                writeBytesRangeResponse(out, payload, range.first, range.second)
            } else {
                val hdr = "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                out.write(hdr.toByteArray())
                out.write(payload)
                out.flush()
            }
        }.use { server ->
            val notifications = FakeNotifications()
            val (engine, dao, storage) = createEngine(notifications = notifications)
            val id = "dl-multipart"
            val entity = DownloadEntity(
                id = id,
                url = server.url("/movie.bin"),
                fileName = "movie.bin",
                sourceType = DownloadSourceType.HTTP,
                connections = 4
            )
            dao.upsert(entity)

            assertTrue(engine.enqueue(entity, emptyMap(), maxConnections = 4))
            val finished = awaitTerminalStatus(dao, id)

            assertEquals(DownloadStatus.COMPLETED, finished.status)
            assertEquals(payload.size.toLong(), finished.totalBytes)
            assertEquals(4, finished.connections)
            // 1 probe (0-0) + 4 parts
            assertTrue("Expected >= 4 part range requests, got ${rangeRequests.size}", rangeRequests.size >= 5)
            assertFalse(File(storage.getStagingDir(), "$id.meta.json").exists())

            val exportedFile = File(java.net.URI(finished.finalUri!!))
            assertTrue(exportedFile.exists())
            assertArrayEquals(payload, exportedFile.readBytes())
        }
    }

    @Test
    fun `falls back to 200 single stream when server ignores Range despite Accept-Ranges header`() = runBlocking {
        val payload = ByteArray(1_200_000) { idx -> ((idx * 17 + 3) and 0xFF).toByte() }
        val probeWas200 = AtomicBoolean(false)

        TestHttpServer { req, out, _ ->
            // Ignore Range header completely and always return 200 OK with Accept-Ranges: bytes
            if (req.headers["range"] == "bytes=0-0") {
                probeWas200.set(true)
            }
            val hdr = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: application/octet-stream\r\n")
                append("Accept-Ranges: bytes\r\n")
                append("Content-Length: ${payload.size}\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(hdr.toByteArray())
            out.write(payload)
            out.flush()
        }.use { server ->
            val (engine, dao, _) = createEngine()
            val id = "dl-200-fallback"
            val entity = DownloadEntity(
                id = id,
                url = server.url("/ignored-range.bin"),
                fileName = "ignored-range.bin",
                sourceType = DownloadSourceType.HTTP,
                connections = 4
            )
            dao.upsert(entity)

            assertTrue(engine.enqueue(entity, emptyMap(), maxConnections = 4))
            val finished = awaitTerminalStatus(dao, id)

            assertTrue(probeWas200.get())
            assertEquals(DownloadStatus.COMPLETED, finished.status)
            assertEquals(1, finished.connections)
            val exportedFile = File(java.net.URI(finished.finalUri!!))
            assertArrayEquals(payload, exportedFile.readBytes())
        }
    }

    @Test
    fun `falls back cleanly to single stream without corruption when 206 Content-Range start mismatches`() = runBlocking {
        val payload = ByteArray(1_200_000) { idx -> ((idx * 13 + 5) and 0xFF).toByte() }

        TestHttpServer { req, out, _ ->
            val range = parseRangeHeader(req.headers["range"])
            when {
                range != null && range.first == 0L && range.second == 0L -> {
                    writeBytesRangeResponse(out, payload, 0L, 0L)
                }
                range != null -> {
                    // Broken server: ignores requested offset and returns Content-Range: bytes 0-...
                    val len = (range.second - range.first + 1L).toInt().coerceAtMost(payload.size)
                    val hdr = buildString {
                        append("HTTP/1.1 206 Partial Content\r\n")
                        append("Content-Range: bytes 0-${len - 1}/${payload.size}\r\n")
                        append("Content-Length: $len\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(hdr.toByteArray())
                    out.write(payload, 0, len)
                    out.flush()
                }
                else -> {
                    // Clean 200 single-stream fallback when Range is omitted
                    val hdr = "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                    out.write(hdr.toByteArray())
                    out.write(payload)
                    out.flush()
                }
            }
        }.use { server ->
            val (engine, dao, _) = createEngine()
            val id = "dl-cr-mismatch"
            val entity = DownloadEntity(
                id = id,
                url = server.url("/broken-range.bin"),
                fileName = "broken-range.bin",
                sourceType = DownloadSourceType.HTTP,
                connections = 4
            )
            dao.upsert(entity)

            assertTrue(engine.enqueue(entity, emptyMap(), maxConnections = 4))
            val finished = awaitTerminalStatus(dao, id)

            assertEquals(DownloadStatus.COMPLETED, finished.status)
            assertEquals(1, finished.connections)
            val exportedFile = File(java.net.URI(finished.finalUri!!))
            assertArrayEquals(payload, exportedFile.readBytes())
        }
    }

    @Test
    fun `pause writes atomic metadata and resume seeds cookies without data corruption`() = runBlocking {
        val payload = ByteArray(1_300_000) { idx -> ((idx * 29 + 11) and 0xFF).toByte() }
        val partChunkSent = CountDownLatch(2)
        val allowFinish = AtomicBoolean(false)
        val resumedCookies = CopyOnWriteArrayList<String>()

        TestHttpServer { req, out, _ ->
            if (req.headers["cookie"] != "session=abc123") {
                val hdr = "HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                out.write(hdr.toByteArray())
                out.flush()
                return@TestHttpServer
            }
            if (allowFinish.get()) {
                resumedCookies.add(req.headers["cookie"].orEmpty())
            }
            val range = parseRangeHeader(req.headers["range"])
            if (range != null && range.first == 0L && range.second == 0L) {
                writeBytesRangeResponse(out, payload, 0L, 0L)
            } else if (range != null) {
                val start = range.first.toInt()
                val end = range.second.toInt().coerceAtMost(payload.size - 1)
                val totalLen = end - start + 1
                val hdr = buildString {
                    append("HTTP/1.1 206 Partial Content\r\n")
                    append("Content-Range: bytes $start-$end/${payload.size}\r\n")
                    append("Content-Length: $totalLen\r\n")
                    append("Connection: close\r\n\r\n")
                }.toByteArray()
                out.write(hdr)
                if (!allowFinish.get()) {
                    val partial = minOf(totalLen, 16_384)
                    out.write(payload, start, partial)
                    out.flush()
                    partChunkSent.countDown()
                    // Hold stream open briefly until paused
                    Thread.sleep(5_000L)
                } else {
                    out.write(payload, start, totalLen)
                    out.flush()
                }
            }
        }.use { server ->
            val notifications = FakeNotifications()
            val (engine, dao, storage) = createEngine(notifications = notifications)
            val id = "dl-pause-resume"
            val headers = mapOf("Cookie" to "session=abc123")
            val entity = DownloadEntity(
                id = id,
                url = server.url("/protected.bin"),
                fileName = "protected.bin",
                sourceType = DownloadSourceType.HTTP,
                connections = 2,
                headersJson = json.encodeToString(headers)
            )
            dao.upsert(entity)

            assertTrue(engine.enqueue(entity, headers, maxConnections = 2))
            assertTrue(partChunkSent.await(5, TimeUnit.SECONDS))
            delay(100L)

            engine.pause(id)
            val paused = dao.getById(id)
            assertNotNull(paused)
            assertEquals(DownloadStatus.PAUSED, paused!!.status)
            assertTrue("Expected partial bytes > 0 before pause", paused.downloadedBytes > 0L)

            val metaFile = File(storage.getStagingDir(), "$id.meta.json")
            assertTrue(metaFile.exists())
            assertFalse(File(storage.getStagingDir(), "$id.meta.json.tmp").exists())

            allowFinish.set(true)
            assertTrue(engine.resume(id))
            val finished = awaitTerminalStatus(dao, id)

            assertEquals(DownloadStatus.COMPLETED, finished.status)
            assertTrue("Expected resumed requests to include seeded Cookie", resumedCookies.isNotEmpty())
            val exportedFile = File(java.net.URI(finished.finalUri!!))
            assertArrayEquals(payload, exportedFile.readBytes())
        }
    }

    @Test
    fun `follows redirect while forwarding headers and Set-Cookie cookies`() = runBlocking {
        val payload = "redirected-payload-content-0123456789".toByteArray()
        val finalRequestHeaders = AtomicReference<Map<String, String>>(emptyMap())

        TestHttpServer { req, out, _ ->
            when {
                req.path == "/start" -> {
                    val hdr = buildString {
                        append("HTTP/1.1 302 Found\r\n")
                        append("Location: /final\r\n")
                        append("Set-Cookie: edge_token=xyz789; Path=/\r\n")
                        append("Content-Length: 0\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(hdr.toByteArray())
                    out.flush()
                }
                req.path == "/final" -> {
                    finalRequestHeaders.set(req.headers)
                    if (req.headers["cookie"]?.contains("edge_token=xyz789") != true) {
                        out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        out.flush()
                        return@TestHttpServer
                    }
                    val hdr = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Length: ${payload.size}\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(hdr.toByteArray())
                    out.write(payload)
                    out.flush()
                }
            }
        }.use { server ->
            val (engine, dao, _) = createEngine()
            val id = "dl-redirect"
            val headers = mapOf(
                "User-Agent" to "VelocityAgent/2.0\r\nEvil: injected",
                "Referer" to "https://portal.example.com/page\n"
            )
            val entity = DownloadEntity(
                id = id,
                url = server.url("/start"),
                fileName = "redirected.txt",
                sourceType = DownloadSourceType.HTTP,
                connections = 2,
                headersJson = json.encodeToString(headers)
            )
            dao.upsert(entity)

            assertTrue(engine.enqueue(entity, headers, maxConnections = 2))
            val finished = awaitTerminalStatus(dao, id)

            assertEquals(DownloadStatus.COMPLETED, finished.status)
            val sent = finalRequestHeaders.get()
            assertEquals("VelocityAgent/2.0Evil: injected", sent["user-agent"])
            assertEquals("https://portal.example.com/page", sent["referer"])
            assertTrue(sent["cookie"]?.contains("edge_token=xyz789") == true)
            val exportedFile = File(java.net.URI(finished.finalUri!!))
            assertArrayEquals(payload, exportedFile.readBytes())
        }
    }

    @Test
    fun `preserves resume metadata on export failure and records HTML or HTTP errors`() = runBlocking {
        val payload = ByteArray(1_100_000) { idx -> (idx and 0xFF).toByte() }
        TestHttpServer { req, out, _ ->
            when {
                req.path == "/html-error" -> {
                    val html = "<html><body>Expired link</body></html>".toByteArray()
                    val hdr = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${html.size}\r\nConnection: close\r\n\r\n"
                    out.write(hdr.toByteArray())
                    out.write(html)
                    out.flush()
                }
                req.path == "/not-found" -> {
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    out.flush()
                }
                else -> {
                    val range = parseRangeHeader(req.headers["range"])
                    if (range != null) {
                        writeBytesRangeResponse(out, payload, range.first, range.second)
                    } else {
                        out.write("HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        out.write(payload)
                        out.flush()
                    }
                }
            }
        }.use { server ->
            val notifications = FakeNotifications()
            val (engine, dao, storage) = createEngine(notifications = notifications)

            // 1) HTML page error
            val htmlId = "dl-html"
            val htmlEntity = DownloadEntity(htmlId, url = server.url("/html-error"), fileName = "video.mp4")
            dao.upsert(htmlEntity)
            engine.enqueue(htmlEntity, emptyMap(), 2)
            val htmlRes = awaitTerminalStatus(dao, htmlId)
            assertEquals(DownloadStatus.ERROR, htmlRes.status)
            assertTrue(htmlRes.errorMessage?.contains("HTML", ignoreCase = true) == true)
            assertTrue(notifications.failedEntities.any { it.id == htmlId })

            // 2) HTTP 404 error
            val notFoundId = "dl-404"
            val nfEntity = DownloadEntity(notFoundId, url = server.url("/not-found"), fileName = "missing.zip")
            dao.upsert(nfEntity)
            engine.enqueue(nfEntity, emptyMap(), 2)
            val nfRes = awaitTerminalStatus(dao, notFoundId)
            assertEquals(DownloadStatus.ERROR, nfRes.status)
            assertTrue(nfRes.errorMessage?.contains("404") == true)

            // 3) Export failure keeps .meta.json + staging file so resume() succeeds without re-downloading!
            storage.failNextExport.set(true)
            val exportFailId = "dl-export-fail"
            val efEntity = DownloadEntity(exportFailId, url = server.url("/good.bin"), fileName = "good.bin")
            dao.upsert(efEntity)
            engine.enqueue(efEntity, emptyMap(), 4)
            val failedExport = awaitTerminalStatus(dao, exportFailId)
            assertEquals(DownloadStatus.ERROR, failedExport.status)
            val metaFile = File(storage.getStagingDir(), "$exportFailId.meta.json")
            assertTrue(".meta.json must survive export failure", metaFile.exists())
            assertTrue(File(failedExport.stagingPath!!).exists())

            assertTrue(engine.resume(exportFailId))
            val recovered = awaitTerminalStatus(dao, exportFailId)
            assertEquals(DownloadStatus.COMPLETED, recovered.status)
            assertFalse(".meta.json must be deleted after export succeeds", metaFile.exists())
            assertArrayEquals(payload, File(java.net.URI(recovered.finalUri!!)).readBytes())
        }
    }

    @Test
    fun `refreshLinkAndResume recovers HTML error download and clears error state`() = runBlocking {
        val goodPayload = ByteArray(4096) { (it % 199).toByte() }
        TestHttpServer { req, out, _ ->
            when (req.path) {
                "/bad-html" -> {
                    val html = "<html><body>webpage</body></html>".toByteArray()
                    val hdr = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${html.size}\r\nConnection: close\r\n\r\n"
                    out.write(hdr.toByteArray())
                    out.write(html)
                    out.flush()
                }
                "/good-file" -> {
                    val range = parseRangeHeader(req.headers["range"])
                    if (range != null) {
                        writeBytesRangeResponse(out, goodPayload, range.first, range.second)
                    } else {
                        val hdr = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${goodPayload.size}\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n"
                        out.write(hdr.toByteArray())
                        out.write(goodPayload)
                        out.flush()
                    }
                }
                else -> {
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    out.flush()
                }
            }
        }.use { server ->
            val notifications = FakeNotifications()
            val (engine, dao, _) = createEngine(notifications = notifications)
            val id = "dl-refresh-html"
            val entity = DownloadEntity(id, url = server.url("/bad-html"), fileName = "Cosmic.Samson.mkv")
            dao.upsert(entity)
            engine.enqueue(entity, emptyMap(), 2)

            val errState = awaitTerminalStatus(dao, id)
            assertEquals(DownloadStatus.ERROR, errState.status)
            assertTrue(errState.errorMessage?.contains("HTML", ignoreCase = true) == true)

            engine.refreshLinkAndResume(
                id = id,
                newUrl = server.url("/good-file"),
                newHeaders = mapOf("Cookie" to "auth=1"),
                newTotalBytes = goodPayload.size.toLong(),
                newConnections = 4,
                newSourceType = com.velocitydm.core.storage.model.DownloadSourceType.BROWSER
            )
            val doneState = awaitTerminalStatus(dao, id)
            assertEquals(DownloadStatus.COMPLETED, doneState.status)
            assertEquals(goodPayload.size.toLong(), doneState.downloadedBytes)
            assertEquals(null, doneState.errorMessage)
            assertEquals(com.velocitydm.core.storage.model.DownloadSourceType.BROWSER, doneState.sourceType)
        }
    }

    @Test
    fun `cancel unblocks stalled stream immediately and cleans up staging files and DB row`() = runBlocking {
        val streamStarted = CountDownLatch(1)

        TestHttpServer { req, out, _ ->
            if (req.headers["range"] == "bytes=0-0") {
                val hdr = "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 0-0/2097152\r\nContent-Length: 1\r\nConnection: close\r\n\r\n"
                out.write(hdr.toByteArray())
                out.write(byteArrayOf(42))
                out.flush()
            } else {
                val hdr = "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 0-524287/2097152\r\nContent-Length: 524288\r\nConnection: close\r\n\r\n"
                out.write(hdr.toByteArray())
                out.write(ByteArray(1024))
                out.flush()
                streamStarted.countDown()
                // Simulate stalled TCP stream that would otherwise block for 30s readTimeout
                Thread.sleep(20_000L)
            }
        }.use { server ->
            val notifications = FakeNotifications()
            val (engine, dao, storage) = createEngine(notifications = notifications)
            val id = "dl-cancel"
            val entity = DownloadEntity(
                id = id,
                url = server.url("/stalled.bin"),
                fileName = "stalled.bin",
                connections = 4
            )
            dao.upsert(entity)
            assertTrue(engine.enqueue(entity, emptyMap(), maxConnections = 4))
            assertTrue(streamStarted.await(5, TimeUnit.SECONDS))

            val startMs = System.currentTimeMillis()
            engine.cancel(id)
            val elapsedMs = System.currentTimeMillis() - startMs

            assertTrue("cancel() took ${elapsedMs}ms; expected immediate cancellation < 2500ms", elapsedMs < 2500L)
            assertNull(dao.getById(id))
            assertFalse(File(storage.getStagingDir(), "$id.meta.json").exists())
            assertFalse(File(storage.getStagingDir(), "${id}_stalled.bin").exists())
            assertFalse(engine.isSessionActive(id))
            // Ensure background coroutine doesn't resurrect the row after cancel() returns
            delay(200L)
            assertNull(dao.getById(id))
        }
    }

    @Test
    fun `shared bandwidth limiter paces bursts when cap is set and passes immediately when unlimited`() = runBlocking {
        val limiter = SharedBandwidthLimiter()
        val unlimitedStart = System.currentTimeMillis()
        limiter.acquire(64 * 1024)
        limiter.acquire(64 * 1024)
        val unlimitedElapsed = System.currentTimeMillis() - unlimitedStart
        assertTrue("Unlimited acquire should not sleep (took ${unlimitedElapsed}ms)", unlimitedElapsed < 100L)

        // Cap at 100 KB/s -> 200ms slice is ~20 KB; 3x 16KB acquires must span at least one 200ms window
        limiter.setLimitKbps(100)
        val cappedStart = System.currentTimeMillis()
        repeat(3) {
            limiter.acquire(16 * 1024)
        }
        val cappedElapsed = System.currentTimeMillis() - cappedStart
        assertTrue("Capped acquire should pace across windows (took ${cappedElapsed}ms)", cappedElapsed >= 150L)
    }

    @Test
    fun `transient 503 probe failure auto-retries and completes when server recovers`() = runBlocking {
        val payload = ByteArray(16 * 1024) { (it % 127).toByte() }
        val probeAttempts = AtomicInteger(0)

        TestHttpServer { req, out, _ ->
            if (req.headers["range"] == "bytes=0-0") {
                val n = probeAttempts.incrementAndGet()
                if (n == 1) {
                    val hdr = "HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    out.write(hdr.toByteArray())
                    out.flush()
                    return@TestHttpServer
                }
                val hdr = "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 0-0/${payload.size}\r\nContent-Length: 1\r\nConnection: close\r\n\r\n"
                out.write(hdr.toByteArray())
                out.write(payload, 0, 1)
                out.flush()
            } else {
                val hdr = "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                out.write(hdr.toByteArray())
                out.write(payload)
                out.flush()
            }
        }.use { server ->
            val (engine, dao, _) = createEngine()
            val id = "dl-autoretry"
            val entity = DownloadEntity(
                id = id,
                url = server.url("/recover.bin"),
                fileName = "recover.bin",
                connections = 2
            )
            dao.upsert(entity)
            assertTrue(engine.enqueue(entity, emptyMap(), maxConnections = 2))
            val terminal = awaitTerminalStatus(dao, id, timeoutMs = 10_000L)
            assertEquals(DownloadStatus.COMPLETED, terminal.status)
            assertTrue("Expected retry attempt >= 2, got ${probeAttempts.get()}", probeAttempts.get() >= 2)
        }
    }

    @Test
    fun `fast worker steals remaining bytes from slow worker without data corruption`() = runBlocking {
        val payload = ByteArray(2_400_000) { idx -> ((idx * 19 + 5) and 0xFF).toByte() }
        val rangeRequests = CopyOnWriteArrayList<Pair<Long, Long>>()

        TestHttpServer { req, out, _ ->
            val range = parseRangeHeader(req.headers["range"])
            if (range != null) {
                if (!(range.first == 0L && range.second == 0L)) {
                    rangeRequests.add(range)
                }
                if (range.first == 1_200_000L) {
                    // Simulate a slow link on part 1 so worker 0 finishes part 0 and steals from part 1
                    val clampedEnd = range.second.coerceAtMost(payload.size.toLong() - 1L)
                    val len = (clampedEnd - range.first + 1L).toInt()
                    val hdr = buildString {
                        append("HTTP/1.1 206 Partial Content\r\n")
                        append("Content-Type: application/octet-stream\r\n")
                        append("Accept-Ranges: bytes\r\n")
                        append("Content-Range: bytes ${range.first}-$clampedEnd/${payload.size}\r\n")
                        append("Content-Length: $len\r\n")
                        append("Connection: close\r\n\r\n")
                    }.toByteArray(StandardCharsets.UTF_8)
                    out.write(hdr)
                    var pos = range.first.toInt()
                    val endIdx = clampedEnd.toInt()
                    val firstBurst = minOf(65_536, endIdx - pos + 1)
                    out.write(payload, pos, firstBurst)
                    out.flush()
                    pos += firstBurst
                    while (pos <= endIdx) {
                        Thread.sleep(25L)
                        val chunk = minOf(32_768, endIdx - pos + 1)
                        out.write(payload, pos, chunk)
                        out.flush()
                        pos += chunk
                    }
                } else {
                    writeBytesRangeResponse(out, payload, range.first, range.second)
                }
            } else {
                val hdr = "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                out.write(hdr.toByteArray())
                out.write(payload)
                out.flush()
            }
        }.use { server ->
            val (engine, dao, _) = createEngine()
            val id = "dl-work-steal"
            val entity = DownloadEntity(
                id = id,
                url = server.url("/steal.bin"),
                fileName = "steal.bin",
                sourceType = DownloadSourceType.HTTP,
                connections = 2
            )
            dao.upsert(entity)

            assertTrue(engine.enqueue(entity, emptyMap(), maxConnections = 2))
            val finished = awaitTerminalStatus(dao, id, timeoutMs = 15_000L)

            assertEquals(DownloadStatus.COMPLETED, finished.status)
            assertEquals(2, finished.connections)
            assertTrue(
                "Expected work-stealing to issue >= 3 part range requests, got ${rangeRequests.size}: $rangeRequests",
                rangeRequests.size >= 3
            )
            val exportedFile = File(java.net.URI(finished.finalUri!!))
            assertArrayEquals(payload, exportedFile.readBytes())
        }
    }

    @Test
    fun `large multipart download caps partsProgress to connection count instead of 48 ticks`() = runBlocking {
        val payload = ByteArray(18 * 1024 * 1024) { idx -> ((idx * 17 + 3) and 0xFF).toByte() }
        val partRanges = CopyOnWriteArrayList<Pair<Long, Long>>()

        TestHttpServer { req, out, _ ->
            val range = parseRangeHeader(req.headers["range"])
            if (range != null) {
                if (!(range.first == 0L && range.second == 0L)) {
                    partRanges.add(range)
                }
                writeBytesRangeResponse(out, payload, range.first, range.second)
            } else {
                val hdr = "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                out.write(hdr.toByteArray())
                out.write(payload)
                out.flush()
            }
        }.use { server ->
            val (engine, dao, _) = createEngine()
            val id = "dl-18mb-segments"
            val entity = DownloadEntity(
                id = id,
                url = server.url("/large.bin"),
                fileName = "large.bin",
                sourceType = DownloadSourceType.HTTP,
                connections = 10
            )
            dao.upsert(entity)

            assertTrue(engine.enqueue(entity, emptyMap(), maxConnections = 10))
            val finished = awaitTerminalStatus(dao, id, timeoutMs = 20_000L)

            assertEquals(DownloadStatus.COMPLETED, finished.status)
            assertEquals(10, finished.connections)
            val segments = finished.partsProgress.orEmpty().split(",").filter { it.isNotBlank() }
            assertTrue("Expected <= 16 progress segments, got ${segments.size}: ${finished.partsProgress}", segments.size <= 16)
            assertTrue("Expected >= 10 progress segments, got ${segments.size}", segments.size >= 10)
            val exportedFile = File(java.net.URI(finished.finalUri!!))
            assertArrayEquals(payload, exportedFile.readBytes())
        }
    }

    @Test
    fun `mobile only download bills cellular bytes even across transient IO retries`() = runBlocking {
        val payload = ByteArray(1_400_000) { idx -> ((idx * 11 + 9) and 0xFF).toByte() }
        val dropFirstPartOnce = AtomicBoolean(true)

        TestHttpServer { req, out, _ ->
            val range = parseRangeHeader(req.headers["range"])
            if (range != null) {
                if (range.first == 0L && range.second > 0L && dropFirstPartOnce.compareAndSet(true, false)) {
                    // Send partial response then abruptly drop connection to force retry
                    val hdr = "HTTP/1.1 206 Partial Content\r\n" +
                        "Content-Range: bytes 0-${range.second}/${payload.size}\r\n" +
                        "Content-Length: ${range.second + 1}\r\nConnection: close\r\n\r\n"
                    out.write(hdr.toByteArray())
                    out.write(payload, 0, 8192)
                    out.flush()
                    return@TestHttpServer
                }
                writeBytesRangeResponse(out, payload, range.first, range.second)
            } else {
                val hdr = "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                out.write(hdr.toByteArray())
                out.write(payload)
                out.flush()
            }
        }.use { server ->
            val fakeNet = FakeNetwork(defaultTransportCellular = true)
            val (engine, dao, _) = createEngine(network = fakeNet)
            val id = "dl-mobile-only"
            val entity = DownloadEntity(
                id = id,
                url = server.url("/mobile.bin"),
                fileName = "mobile.bin",
                sourceType = DownloadSourceType.HTTP,
                connections = 4
            )
            dao.upsert(entity)

            assertTrue(engine.enqueue(entity, emptyMap(), maxConnections = 4))
            val finished = awaitTerminalStatus(dao, id, timeoutMs = 15_000L)

            assertEquals(DownloadStatus.COMPLETED, finished.status)
            assertEquals(0L, fakeNet.wifiBytes.get())
            assertTrue("Expected cellularBytes >= payload size, got ${fakeNet.cellularBytes.get()}", fakeNet.cellularBytes.get() >= payload.size)
            val segments = finished.partsProgress.orEmpty().split(",").filter { it.isNotBlank() }
            assertTrue("Expected all mobile segments tagged C, got ${finished.partsProgress}", segments.all { it.startsWith("C:") })
            assertArrayEquals(payload, File(java.net.URI(finished.finalUri!!)).readBytes())
        }
    }

    @Test
    fun `parallel workers open distinct concurrent sockets simultaneously`() = runBlocking {
        val payload = ByteArray(1_600_000) { idx -> ((idx * 7 + 1) and 0xFF).toByte() }
        val concurrentBarrier = CountDownLatch(4)

        TestHttpServer { req, out, _ ->
            val range = parseRangeHeader(req.headers["range"])
            if (range != null && !(range.first == 0L && range.second == 0L)) {
                concurrentBarrier.countDown()
                // Hold each socket briefly until all 4 workers are connected simultaneously
                assertTrue("Expected 4 concurrent sockets", concurrentBarrier.await(5, TimeUnit.SECONDS))
                writeBytesRangeResponse(out, payload, range.first, range.second)
            } else if (range != null) {
                writeBytesRangeResponse(out, payload, range.first, range.second)
            } else {
                val hdr = "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                out.write(hdr.toByteArray())
                out.write(payload)
                out.flush()
            }
        }.use { server ->
            val (engine, dao, _) = createEngine()
            val id = "dl-concurrent-sockets"
            val entity = DownloadEntity(
                id = id,
                url = server.url("/concurrent.bin"),
                fileName = "concurrent.bin",
                sourceType = DownloadSourceType.HTTP,
                connections = 4
            )
            dao.upsert(entity)

            assertTrue(engine.enqueue(entity, emptyMap(), maxConnections = 4))
            val finished = awaitTerminalStatus(dao, id, timeoutMs = 15_000L)

            assertEquals(DownloadStatus.COMPLETED, finished.status)
            assertEquals(0L, concurrentBarrier.count)
            assertArrayEquals(payload, File(java.net.URI(finished.finalUri!!)).readBytes())
        }
    }

    @Test
    fun `stalled final tail socket recovers rapidly without waiting full read timeout`() = runBlocking {
        val payload = ByteArray(1_600_000) { idx -> ((idx * 13 + 7) and 0xFF).toByte() }
        val stallTailOnce = AtomicBoolean(true)

        TestHttpServer { req, out, _ ->
            val range = parseRangeHeader(req.headers["range"])
            if (range != null && range.first >= 800_000L && !(range.first == 0L && range.second == 0L) && stallTailOnce.compareAndSet(true, false)) {
                val clampedEnd = range.second.coerceAtMost(payload.size.toLong() - 1L)
                val len = (clampedEnd - range.first + 1L).toInt()
                val hdr = "HTTP/1.1 206 Partial Content\r\n" +
                    "Content-Range: bytes ${range.first}-$clampedEnd/${payload.size}\r\n" +
                    "Content-Length: $len\r\nConnection: close\r\n\r\n"
                out.write(hdr.toByteArray())
                // Send everything except the final 150 KB (< 256 KB!), then stall silently until client cancels
                val sendBeforeStall = (len - 150_000).coerceAtLeast(16_384)
                out.write(payload, range.first.toInt(), sendBeforeStall)
                out.flush()
                runCatching { Thread.sleep(10_000L) }
                return@TestHttpServer
            }
            if (range != null) {
                writeBytesRangeResponse(out, payload, range.first, range.second)
            } else {
                val hdr = "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                out.write(hdr.toByteArray())
                out.write(payload)
                out.flush()
            }
        }.use { server ->
            val (engine, dao, _) = createEngine()
            val id = "dl-tail-stall"
            val entity = DownloadEntity(
                id = id,
                url = server.url("/tailstall.bin"),
                fileName = "tailstall.bin",
                sourceType = DownloadSourceType.HTTP,
                connections = 2
            )
            dao.upsert(entity)

            val startedAt = System.currentTimeMillis()
            assertTrue(engine.enqueue(entity, emptyMap(), maxConnections = 2))
            val finished = awaitTerminalStatus(dao, id, timeoutMs = 8_500L)
            val elapsedMs = System.currentTimeMillis() - startedAt

            assertEquals(DownloadStatus.COMPLETED, finished.status)
            assertTrue("Expected rapid tail recovery under 8s, took ${elapsedMs}ms", elapsedMs < 8_000L)
            assertArrayEquals(payload, File(java.net.URI(finished.finalUri!!)).readBytes())
        }
    }
}

package com.velocitydm.engine.aria2

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class Aria2RpcClientTest {

    private val json = Json { ignoreUnknownKeys = true }

    private data class CapturedRpcRequest(
        val method: String,
        val payload: JsonObject
    )

    private class MockJsonRpcServer(
        private val handler: (CapturedRpcRequest) -> Pair<Int, String>
    ) : AutoCloseable {
        private val serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        private val running = AtomicBoolean(true)
        val requests = CopyOnWriteArrayList<CapturedRpcRequest>()
        val port: Int get() = serverSocket.localPort
        val endpoint: String get() = "http://127.0.0.1:$port/jsonrpc"

        private val worker = thread(isDaemon = true) {
            while (running.get()) {
                val socket = runCatching { serverSocket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    socket.use { s ->
                        val input = BufferedInputStream(s.getInputStream())
                        val headerBytes = ByteArrayOutputStream()
                        var prev3 = 0
                        var prev2 = 0
                        var prev1 = 0
                        while (true) {
                            val b = input.read()
                            if (b == -1) return@use
                            headerBytes.write(b)
                            if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) {
                                break
                            }
                            prev3 = prev2
                            prev2 = prev1
                            prev1 = b
                        }
                        val headerText = headerBytes.toString(StandardCharsets.UTF_8.name())
                        val contentLength = headerText.lineSequence()
                            .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                            ?.substringAfter(':')
                            ?.trim()
                            ?.toIntOrNull()
                            ?: 0
                        val bodyBytes = ByteArray(contentLength)
                        var readTotal = 0
                        while (readTotal < contentLength) {
                            val n = input.read(bodyBytes, readTotal, contentLength - readTotal)
                            if (n <= 0) break
                            readTotal += n
                        }
                        val bodyStr = String(bodyBytes, 0, readTotal, StandardCharsets.UTF_8)
                        val parsed = json.parseToJsonElement(bodyStr).jsonObject
                        val captured = CapturedRpcRequest(
                            method = parsed["method"]?.jsonPrimitive?.content.orEmpty(),
                            payload = parsed
                        )
                        requests.add(captured)
                        val (status, respBody) = handler(captured)
                        val respBytes = respBody.toByteArray(StandardCharsets.UTF_8)
                        val reason = if (status == 200) "OK" else "Error"
                        val httpResponse = buildString {
                            append("HTTP/1.1 $status $reason\r\n")
                            append("Content-Type: application/json\r\n")
                            append("Content-Length: ${respBytes.size}\r\n")
                            append("Connection: close\r\n")
                            append("\r\n")
                        }.toByteArray(StandardCharsets.UTF_8)
                        val out = s.getOutputStream()
                        out.write(httpResponse)
                        out.write(respBytes)
                        out.flush()
                    }
                }
            }
        }

        private val json = Json { ignoreUnknownKeys = true }

        override fun close() {
            running.set(false)
            runCatching { serverSocket.close() }
            worker.join(1_000L)
        }
    }

    @Test
    fun `frames JSON-RPC addUri and addTorrent requests with auth token and sanitized headers`() = runBlocking {
        MockJsonRpcServer { req ->
            val id = req.payload["id"]?.jsonPrimitive?.content ?: "1"
            when (req.method) {
                "aria2.addUri" -> 200 to """{"jsonrpc":"2.0","id":"$id","result":"gid-http-1"}"""
                "aria2.addTorrent" -> 200 to """{"jsonrpc":"2.0","id":"$id","result":"gid-bt-2"}"""
                else -> 200 to """{"jsonrpc":"2.0","id":"$id","result":"OK"}"""
            }
        }.use { server ->
            val client = Aria2RpcClient(
                rpcSecretProvider = { "my-secret-token" },
                endpoint = server.endpoint
            )

            val httpRes = client.addUri(
                url = "https://cdn.example.com/archive.zip",
                dir = "/tmp/staging",
                outFileName = "archive.zip",
                headers = mapOf(
                    "Referer" to "https://example.com/\r\nX-Injected: evil",
                    "User-Agent" to "VelocityTest/1.0"
                ),
                maxConnections = 32, // should clamp to 16
                proxyUrl = "http://127.0.0.1:8899",
                isTorrentOrMagnet = false
            )
            assertEquals("gid-http-1", httpRes.getOrThrow())

            val torrentBytes = "d8:announce19:http://t.local/test4:infod4:name4:demoee".toByteArray()
            val btRes = client.addTorrent(
                torrentBytes = torrentBytes,
                dir = "/tmp/staging/torrent_1",
                maxConnections = 8,
                proxyUrl = null,
                selectedFileIndices = "1,3",
                btSequential = true
            )
            assertEquals("gid-bt-2", btRes.getOrThrow())

            assertEquals(2, server.requests.size)

            val addUriReq = server.requests[0].payload
            assertEquals("2.0", addUriReq["jsonrpc"]?.jsonPrimitive?.content)
            val addUriParams = addUriReq["params"]!!.jsonArray
            assertEquals("token:my-secret-token", addUriParams[0].jsonPrimitive.content)
            assertEquals("https://cdn.example.com/archive.zip", addUriParams[1].jsonArray[0].jsonPrimitive.content)
            val addUriOpts = addUriParams[2].jsonObject
            assertEquals("/tmp/staging", addUriOpts["dir"]?.jsonPrimitive?.content)
            assertEquals("archive.zip", addUriOpts["out"]?.jsonPrimitive?.content)
            assertEquals("16", addUriOpts["max-connection-per-server"]?.jsonPrimitive?.content)
            assertEquals("16", addUriOpts["split"]?.jsonPrimitive?.content)
            assertEquals("http://127.0.0.1:8899", addUriOpts["all-proxy"]?.jsonPrimitive?.content)
            val sentHeaders = addUriOpts["header"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertEquals(
                listOf(
                    "Referer: https://example.com/X-Injected: evil",
                    "User-Agent: VelocityTest/1.0"
                ),
                sentHeaders
            )

            val addTorrentParams = server.requests[1].payload["params"]!!.jsonArray
            assertEquals("token:my-secret-token", addTorrentParams[0].jsonPrimitive.content)
            assertEquals(Base64.getEncoder().encodeToString(torrentBytes), addTorrentParams[1].jsonPrimitive.content)
            val btOpts = addTorrentParams[3].jsonObject
            assertEquals("1,3", btOpts["select-file"]?.jsonPrimitive?.content)
            assertEquals("head=512M", btOpts["bt-prioritize-piece"]?.jsonPrimitive?.content)
        }
    }

    @Test
    fun `parses tellActive tellWaiting tellStopped and ignores JsonNull error field`() = runBlocking {
        MockJsonRpcServer { req ->
            val id = req.payload["id"]?.jsonPrimitive?.content ?: "1"
            when (req.method) {
                "aria2.tellActive" -> 200 to """
                    {
                      "jsonrpc": "2.0",
                      "id": "$id",
                      "error": null,
                      "result": [
                        {
                          "gid": "g1",
                          "status": "active",
                          "totalLength": "1000",
                          "completedLength": "250",
                          "downloadSpeed": "500",
                          "connections": "4",
                          "numSeeders": "7",
                          "infoHash": "0123456789abcdef0123456789abcdef01234567",
                          "dir": "/staging/torrent_1",
                          "bittorrent": { "info": { "name": "UbuntuISO" } },
                          "files": [
                            { "path": "/staging/torrent_1/ubuntu.iso", "selected": "true" },
                            { "path": "/staging/torrent_1/readme.txt", "selected": "false" }
                          ]
                        }
                      ]
                    }
                """.trimIndent()
                "aria2.tellWaiting" -> 200 to """
                    {
                      "jsonrpc": "2.0",
                      "id": "$id",
                      "result": [
                        {
                          "gid": "g2",
                          "status": "waiting",
                          "totalLength": "2048",
                          "completedLength": "0",
                          "downloadSpeed": "0",
                          "connections": "0",
                          "files": []
                        }
                      ]
                    }
                """.trimIndent()
                "aria2.tellStopped" -> 200 to """
                    {
                      "jsonrpc": "2.0",
                      "id": "$id",
                      "result": [
                        {
                          "gid": "g3",
                          "status": "error",
                          "totalLength": "5000",
                          "completedLength": "1200",
                          "downloadSpeed": "0",
                          "connections": "0",
                          "errorCode": "19",
                          "errorMessage": ""
                        }
                      ]
                    }
                """.trimIndent()
                else -> 200 to """{"jsonrpc":"2.0","id":"$id","result":[]}"""
            }
        }.use { server ->
            val client = Aria2RpcClient({ "secret" }, server.endpoint)

            val active = client.tellActive()
            assertEquals(1, active.size)
            assertEquals("g1", active[0].gid)
            assertEquals("active", active[0].status)
            assertEquals(1000L, active[0].totalLength)
            assertEquals(250L, active[0].completedLength)
            assertEquals(500L, active[0].downloadSpeed)
            assertEquals(4, active[0].connections)
            assertEquals(7, active[0].numSeeders)
            assertEquals("UbuntuISO", active[0].torrentName)
            assertEquals(listOf("/staging/torrent_1/ubuntu.iso"), active[0].filePaths)

            val waiting = client.tellWaiting()
            assertEquals(1, waiting.size)
            assertEquals("g2", waiting[0].gid)
            assertEquals("waiting", waiting[0].status)

            val stopped = client.tellStopped()
            assertEquals(1, stopped.size)
            assertEquals("g3", stopped[0].gid)
            assertEquals("error", stopped[0].status)
            assertEquals("aria2 error code 19", stopped[0].errorMessage)
        }
    }

    @Test
    fun `handles RPC errors, HTTP errors, and null or malformed JSON fields safely`() = runBlocking {
        MockJsonRpcServer { req ->
            val id = req.payload["id"]?.jsonPrimitive?.content ?: "1"
            when (req.method) {
                "aria2.addUri" -> 200 to """{"jsonrpc":"2.0","id":"$id","error":{"code":1,"message":"Unauthorized"}}"""
                "aria2.forcePause" -> 400 to """{"error":"Bad Request"}"""
                "aria2.tellStatus" -> 200 to """{"jsonrpc":"2.0","id":"$id","result":null}"""
                "aria2.tellActive" -> 200 to """
                    {
                      "jsonrpc": "2.0",
                      "id": "$id",
                      "result": [
                        null,
                        "not-an-object",
                        {
                          "gid": null,
                          "status": null,
                          "totalLength": "bad-num",
                          "completedLength": "-10",
                          "downloadSpeed": null,
                          "connections": {},
                          "followedBy": [null, "", "next-gid"],
                          "bittorrent": { "info": null },
                          "files": [null, { "path": null, "selected": "true" }, { "path": "/ok.bin", "selected": "true" }]
                        }
                      ]
                    }
                """.trimIndent()
                "aria2.getFiles" -> 200 to """
                    {
                      "jsonrpc": "2.0",
                      "id": "$id",
                      "result": [
                        null,
                        { "index": "1", "path": "", "length": "100" },
                        { "index": "2", "path": "/valid/file.mkv", "length": "2048", "completedLength": "1024", "selected": "true" }
                      ]
                    }
                """.trimIndent()
                else -> 200 to """"not-a-json-object""""
            }
        }.use { server ->
            val client = Aria2RpcClient({ "secret" }, server.endpoint)

            val rpcErr = client.addUri("https://example.com/a", "/tmp", null, emptyMap(), 4, null)
            assertTrue(rpcErr.isFailure)
            assertTrue(rpcErr.exceptionOrNull()?.message?.contains("Unauthorized") == true)

            val httpErr = client.pause("gid1")
            assertTrue(httpErr.isFailure)
            assertTrue(httpErr.exceptionOrNull()?.message?.contains("HTTP 400") == true)

            assertNull(client.tellStatus("gid-null"))

            val active = client.tellActive()
            assertEquals(1, active.size)
            assertEquals("", active[0].gid)
            assertEquals("unknown", active[0].status)
            assertEquals(0L, active[0].totalLength)
            assertEquals(0L, active[0].completedLength)
            assertEquals(listOf("next-gid"), active[0].followedBy)
            assertEquals(listOf("/ok.bin"), active[0].filePaths)
            assertNull(active[0].torrentName)

            val files = client.getFiles("gid-files")
            assertEquals(1, files.size)
            assertEquals(2, files[0].index)
            assertEquals("/valid/file.mkv", files[0].path)
            assertEquals(2048L, files[0].length)
            assertEquals(1024L, files[0].completedLength)

            val malformed = client.saveSession()
            assertTrue(malformed.isFailure)
        }
    }

    @Test
    fun `rethrows CancellationException instead of swallowing it`() = runBlocking {
        val requestStarted = CountDownLatch(1)
        val releaseServer = CountDownLatch(1)

        MockJsonRpcServer { req ->
            requestStarted.countDown()
            releaseServer.await(5, TimeUnit.SECONDS)
            val id = req.payload["id"]?.jsonPrimitive?.content ?: "1"
            200 to """{"jsonrpc":"2.0","id":"$id","result":[]}"""
        }.use { server ->
            val client = Aria2RpcClient({ "secret" }, server.endpoint)
            var tellActiveResultReturned = false
            val deferred = async(Dispatchers.Default) {
                client.tellActive()
                tellActiveResultReturned = true
            }
            assertTrue(requestStarted.await(3, TimeUnit.SECONDS))
            delay(50L)
            deferred.cancel(CancellationException("user cancelled"))
            releaseServer.countDown()

            var caughtCe: CancellationException? = null
            try {
                deferred.await()
            } catch (ce: CancellationException) {
                caughtCe = ce
            }
            assertNotNull(caughtCe)
            assertFalse("tellActive() must rethrow CancellationException rather than returning emptyList()", tellActiveResultReturned)
        }
    }
}

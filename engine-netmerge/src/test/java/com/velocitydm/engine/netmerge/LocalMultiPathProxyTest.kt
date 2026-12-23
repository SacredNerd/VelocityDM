package com.velocitydm.engine.netmerge

import android.net.Network
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class LocalMultiPathProxyTest {

    private class FakeNetMergeState(
        override var wifiNetwork: Network? = null,
        override var cellularNetwork: Network? = null,
        override var turboMergeEnabled: Boolean = true,
        var cellularCapReached: Boolean = false,
        var defaultTransportCellular: Boolean = false
    ) : NetMergeState {
        val recordedBytes = AtomicLong(0L)
        val wifiRecordedBytes = AtomicLong(0L)
        val cellularRecordedBytes = AtomicLong(0L)
        val proxyRunningState = AtomicBoolean(false)
        val monitoringStarted = AtomicBoolean(false)

        override fun isCellularCapReached(): Boolean = cellularCapReached
        override fun isDefaultTransportCellular(): Boolean = defaultTransportCellular
        override fun getSpeedRatio(): Pair<Long, Long> = 1L to 1L
        override fun recordBytes(isCellular: Boolean, bytes: Long) {
            recordedBytes.addAndGet(bytes)
            if (isCellular) {
                cellularRecordedBytes.addAndGet(bytes)
            } else {
                wifiRecordedBytes.addAndGet(bytes)
            }
        }
        override fun setProxyRunning(running: Boolean) {
            proxyRunningState.set(running)
        }
        override fun startMonitoring() {
            monitoringStarted.set(true)
        }
    }

    private fun readUntilEnd(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            out.write(buf, 0, read)
        }
        return out.toString(Charsets.ISO_8859_1.name())
    }

    private fun readHeaders(input: InputStream): String {
        val out = ByteArrayOutputStream()
        var state = 0
        while (out.size() < 64 * 1024) {
            val b = input.read()
            if (b == -1) break
            out.write(b)
            state = when (state) {
                0 -> if (b == '\r'.code) 1 else 0
                1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
                2 -> if (b == '\r'.code) 3 else 0
                3 -> if (b == '\n'.code) return out.toString(Charsets.ISO_8859_1.name()) else if (b == '\r'.code) 1 else 0
                else -> 0
            }
        }
        return out.toString(Charsets.ISO_8859_1.name())
    }

    @Test
    fun `http GET forwarding relays request and response and rewrites connection header`() {
        val netState = FakeNetMergeState()
        val proxy = LocalMultiPathProxy(netState, bindPort = 0)
        val receivedRequest = AtomicReference<String>("")

        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { upstream ->
            val serverThread = thread(start = true) {
                upstream.accept().use { client ->
                    client.soTimeout = 5_000
                    val rawReq = readHeaders(BufferedInputStream(client.getInputStream()))
                    receivedRequest.set(rawReq)
                    val body = "hello-from-upstream"
                    val resp = "HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                    client.getOutputStream().write(resp.toByteArray(Charsets.ISO_8859_1))
                    client.getOutputStream().flush()
                }
            }

            proxy.start()
            try {
                assertTrue(proxy.isRunning)
                assertTrue(netState.monitoringStarted.get())
                assertTrue(netState.proxyRunningState.get())
                assertTrue(proxy.boundPort > 0)

                Socket("127.0.0.1", proxy.boundPort).use { client ->
                    client.soTimeout = 5_000
                    val req = "GET http://127.0.0.1:${upstream.localPort}/file.bin?part=1 HTTP/1.1\r\n" +
                        "Host: 127.0.0.1:${upstream.localPort}\r\n" +
                        "Proxy-Connection: keep-alive\r\n" +
                        "Connection: keep-alive\r\n" +
                        "X-Test: yes\r\n\r\n"
                    client.getOutputStream().write(req.toByteArray(Charsets.ISO_8859_1))
                    client.getOutputStream().flush()

                    val response = readUntilEnd(client.getInputStream())
                    assertTrue(response.startsWith("HTTP/1.1 200 OK"))
                    assertTrue(response.endsWith("hello-from-upstream"))
                }

                serverThread.join(3_000)
                val forwarded = receivedRequest.get()
                assertTrue(forwarded.startsWith("GET /file.bin?part=1 HTTP/1.1\r\n"))
                assertTrue(forwarded.contains("X-Test: yes\r\n"))
                assertTrue(forwarded.contains("Connection: close\r\n"))
                assertFalse(forwarded.contains("Proxy-Connection:"))
                assertTrue(netState.recordedBytes.get() > 0L)
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun `http CONNECT tunnel relays bidirectional bytes and handles half close`() {
        val netState = FakeNetMergeState()
        val proxy = LocalMultiPathProxy(netState, bindPort = 0)

        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { echoServer ->
            val serverThread = thread(start = true) {
                echoServer.accept().use { remote ->
                    remote.soTimeout = 5_000
                    val incoming = readUntilEnd(remote.getInputStream())
                    val reply = "ECHO:$incoming"
                    remote.getOutputStream().write(reply.toByteArray(Charsets.UTF_8))
                    remote.getOutputStream().flush()
                }
            }

            proxy.start()
            try {
                Socket("127.0.0.1", proxy.boundPort).use { client ->
                    client.soTimeout = 5_000
                    val connectReq = "CONNECT 127.0.0.1:${echoServer.localPort} HTTP/1.1\r\n" +
                        "Host: 127.0.0.1:${echoServer.localPort}\r\n\r\n"
                    val out = client.getOutputStream()
                    out.write(connectReq.toByteArray(Charsets.ISO_8859_1))
                    out.flush()

                    val input = BufferedInputStream(client.getInputStream())
                    val statusHeaders = readHeaders(input)
                    assertTrue(statusHeaders.startsWith("HTTP/1.1 200 Connection Established"))

                    out.write("tunnel-payload".toByteArray(Charsets.UTF_8))
                    out.flush()
                    client.shutdownOutput()

                    val echoed = readUntilEnd(input)
                    assertEquals("ECHO:tunnel-payload", echoed)
                }
                serverThread.join(3_000)
                assertTrue(netState.recordedBytes.get() > 0L)
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun `cellular cap enforcement returns 503 and blocks upstream connection when wifi is absent`() {
        val netState = FakeNetMergeState(
            wifiNetwork = null,
            cellularNetwork = null,
            cellularCapReached = true
        )
        val proxy = LocalMultiPathProxy(netState, bindPort = 0)
        val upstreamTouched = AtomicBoolean(false)

        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { upstream ->
            val acceptThread = thread(start = true) {
                runCatching {
                    upstream.soTimeout = 1_000
                    upstream.accept().use { upstreamTouched.set(true) }
                }
            }

            proxy.start()
            try {
                // HTTP GET should be rejected with 503
                Socket("127.0.0.1", proxy.boundPort).use { client ->
                    client.soTimeout = 5_000
                    val req = "GET http://127.0.0.1:${upstream.localPort}/blocked HTTP/1.1\r\n" +
                        "Host: 127.0.0.1:${upstream.localPort}\r\n\r\n"
                    client.getOutputStream().write(req.toByteArray(Charsets.ISO_8859_1))
                    client.getOutputStream().flush()
                    val resp = readUntilEnd(client.getInputStream())
                    assertTrue(resp.startsWith("HTTP/1.1 503 Service Unavailable"))
                }

                // HTTP CONNECT should also be rejected with 503
                Socket("127.0.0.1", proxy.boundPort).use { client ->
                    client.soTimeout = 5_000
                    val req = "CONNECT 127.0.0.1:${upstream.localPort} HTTP/1.1\r\n" +
                        "Host: 127.0.0.1:${upstream.localPort}\r\n\r\n"
                    client.getOutputStream().write(req.toByteArray(Charsets.ISO_8859_1))
                    client.getOutputStream().flush()
                    val resp = readUntilEnd(client.getInputStream())
                    assertTrue(resp.startsWith("HTTP/1.1 503 Service Unavailable"))
                }

                acceptThread.join(1_500)
                assertFalse(upstreamTouched.get())
            } finally {
                proxy.stop()
            }
        }
    }

    @Test
    fun `malformed requests and out of range ports return 400 Bad Request`() {
        val netState = FakeNetMergeState()
        val proxy = LocalMultiPathProxy(netState, bindPort = 0)
        proxy.start()
        try {
            val badRequests = listOf(
                "INVALID_LINE\r\n\r\n",
                "GET /missing-version\r\n\r\n",
                "GET /no-host HTTP/1.1\r\n\r\n",
                "GET http://127.0.0.1:99999/badport HTTP/1.1\r\nHost: 127.0.0.1:99999\r\n\r\n",
                "GET http://127.0.0.1:0/zero HTTP/1.1\r\nHost: 127.0.0.1:0\r\n\r\n",
                "GET /bad-host-port HTTP/1.1\r\nHost: [::1]:99999\r\n\r\n",
                "CONNECT 127.0.0.1:0 HTTP/1.1\r\n\r\n",
                "CONNECT 127.0.0.1:70000 HTTP/1.1\r\n\r\n",
                "CONNECT [::1]:65536 HTTP/1.1\r\n\r\n"
            )

            for (rawReq in badRequests) {
                Socket("127.0.0.1", proxy.boundPort).use { client ->
                    client.soTimeout = 5_000
                    client.getOutputStream().write(rawReq.toByteArray(Charsets.ISO_8859_1))
                    client.getOutputStream().flush()
                    val resp = readUntilEnd(client.getInputStream())
                    assertTrue("Expected 400 for [$rawReq] but got [$resp]", resp.startsWith("HTTP/1.1 400 Bad Request"))
                }
            }
        } finally {
            proxy.stop()
        }
    }

    @Test
    fun `ipv6 host and port parsing handles bracketed and unbracketed literals`() {
        val proxy = LocalMultiPathProxy(FakeNetMergeState(), bindPort = 0)

        assertEquals("::1" to 8443, proxy.parseConnectTarget("[::1]:8443"))
        assertEquals("::1" to 443, proxy.parseConnectTarget("[::1]"))
        assertEquals("2001:db8::1" to 443, proxy.parseConnectTarget("2001:db8::1"))
        assertNull(proxy.parseConnectTarget("[::1]:0"))
        assertNull(proxy.parseConnectTarget("[::1]:65536"))
        assertNull(proxy.parseConnectTarget("[::1]garbage"))
        assertNull(proxy.parseConnectTarget("[]:443"))
        assertNull(proxy.parseConnectTarget("not-ipv6:80:90"))

        assertEquals("::1" to 8080, proxy.extractHostAndPort(listOf("GET / HTTP/1.1", "Host: [::1]:8080")))
        assertEquals("::1" to null, proxy.extractHostAndPort(listOf("GET / HTTP/1.1", "Host: [::1]")))
        assertEquals("2001:db8::1" to null, proxy.extractHostAndPort(listOf("GET / HTTP/1.1", "Host: 2001:db8::1")))
        assertNull(proxy.extractHostAndPort(listOf("GET / HTTP/1.1", "Host: [::1]:99999")))
        assertNull(proxy.extractHostAndPort(listOf("GET / HTTP/1.1", "Host: [::1]bad")))

        assertEquals(
            Triple("::1", 9000, "/stream?q=1"),
            proxy.parseHttpRequestTarget("http://[::1]:9000/stream?q=1", emptyList())
        )
        assertNull(proxy.parseHttpRequestTarget("http://[::1]:70000/stream", emptyList()))
    }

    @Test
    fun `stop shuts down server and unblocks active connections cleanly`() {
        val netState = FakeNetMergeState()
        val proxy = LocalMultiPathProxy(netState, bindPort = 0)
        val connectedLatch = CountDownLatch(1)

        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { silentUpstream ->
            val upstreamThread = thread(start = true) {
                runCatching {
                    silentUpstream.accept().use { sock ->
                        connectedLatch.countDown()
                        // Hold connection open until closed by proxy.stop()
                        sock.getInputStream().read()
                    }
                }
            }

            proxy.start()
            val port = proxy.boundPort
            assertTrue(proxy.isRunning)

            val client = Socket("127.0.0.1", port)
            try {
                client.soTimeout = 5_000
                val req = "CONNECT 127.0.0.1:${silentUpstream.localPort} HTTP/1.1\r\n\r\n"
                client.getOutputStream().write(req.toByteArray(Charsets.ISO_8859_1))
                client.getOutputStream().flush()
                val headers = readHeaders(BufferedInputStream(client.getInputStream()))
                assertTrue(headers.startsWith("HTTP/1.1 200 Connection Established"))
                assertTrue(connectedLatch.await(3, TimeUnit.SECONDS))

                proxy.stop()
                assertFalse(proxy.isRunning)
                assertFalse(netState.proxyRunningState.get())

                // Active client stream must reach EOF / close quickly without hanging
                val nextByte = runCatching { client.getInputStream().read() }.getOrDefault(-1)
                assertEquals(-1, nextByte)

                // Subsequent connections to stopped proxy port must be refused
                // (allow brief Linux kernel socket teardown after ServerSocket.close)
                var connectFailed = false
                for (attempt in 0 until 20) {
                    connectFailed = runCatching {
                        Socket().use { s -> s.connect(InetSocketAddress("127.0.0.1", port), 1_000) }
                    }.isFailure
                    if (connectFailed) break
                    Thread.sleep(25L)
                }
                assertTrue(connectFailed)
            } finally {
                runCatching { client.close() }
                proxy.stop()
                upstreamThread.join(2_000)
            }
        }
    }

    @Test
    fun `unbound fallback bills cellular bytes when default transport is cellular`() {
        val netState = FakeNetMergeState(
            wifiNetwork = null,
            cellularNetwork = null,
            defaultTransportCellular = true
        )
        val proxy = LocalMultiPathProxy(netState, bindPort = 0)

        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { upstream ->
            val serverThread = thread(start = true) {
                upstream.accept().use { client ->
                    client.soTimeout = 5_000
                    readHeaders(BufferedInputStream(client.getInputStream()))
                    val body = "cellular-payload-12345"
                    val resp = "HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                    client.getOutputStream().write(resp.toByteArray(Charsets.ISO_8859_1))
                    client.getOutputStream().flush()
                }
            }

            proxy.start()
            try {
                Socket("127.0.0.1", proxy.boundPort).use { client ->
                    client.soTimeout = 5_000
                    val req = "GET http://127.0.0.1:${upstream.localPort}/mobile.bin HTTP/1.1\r\n" +
                        "Host: 127.0.0.1:${upstream.localPort}\r\n\r\n"
                    client.getOutputStream().write(req.toByteArray(Charsets.ISO_8859_1))
                    client.getOutputStream().flush()
                    val response = readUntilEnd(client.getInputStream())
                    assertTrue(response.endsWith("cellular-payload-12345"))
                }
                serverThread.join(3_000)
                assertTrue(netState.cellularRecordedBytes.get() > 0L)
                assertEquals(0L, netState.wifiRecordedBytes.get())
            } finally {
                proxy.stop()
            }
        }
    }
}

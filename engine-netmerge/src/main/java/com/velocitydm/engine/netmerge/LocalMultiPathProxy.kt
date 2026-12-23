package com.velocitydm.engine.netmerge

import android.net.Network
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-App Local HTTP/CONNECT Multi-Path Proxy listening on 127.0.0.1:10808.
 * Distributes outgoing TCP connections across Wi-Fi and Cellular Networks via
 * Network.bindSocket() using adaptive weighted round-robin.
 */
@Singleton
class LocalMultiPathProxy internal constructor(
    private val netState: NetMergeState,
    private val bindPort: Int = PROXY_PORT
) {
    @Inject
    constructor(networkMonitor: NetworkMonitor) : this(networkMonitor, PROXY_PORT)

    companion object {
        const val PROXY_HOST = "127.0.0.1"
        const val PROXY_PORT = 10808
        private const val CONNECT_TIMEOUT_MS = 4_500
        private const val BUFFER_SIZE = 64 * 1024
        private const val SOCKET_BUFFER_SIZE = 256 * 1024
    }

    private val relayDispatcher = Executors.newCachedThreadPool().asCoroutineDispatcher()
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        runCatching { Log.w("LocalMultiPathProxy", "Suppressed background proxy error: ${throwable.message}") }
    }
    private val scope = CoroutineScope(SupervisorJob() + relayDispatcher + exceptionHandler)
    @Volatile
    private var serverSocket: ServerSocket? = null
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val rrCounter = AtomicInteger(0)

    @Volatile
    var isRunning: Boolean = false
        private set

    val boundPort: Int
        get() = serverSocket?.localPort ?: bindPort

    @Synchronized
    fun start() {
        if (isRunning) return
        netState.startMonitoring()
        val server = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName(PROXY_HOST), bindPort), 128)
            }
        } catch (e: Exception) {
            runCatching { Log.e("LocalMultiPathProxy", "Failed to bind proxy server on $PROXY_HOST:$bindPort", e) }
            isRunning = false
            netState.setProxyRunning(false)
            return
        }
        serverSocket = server
        isRunning = true
        netState.setProxyRunning(true)

        scope.launch {
            try {
                while (isActive && isRunning && serverSocket === server) {
                    val client = try {
                        server.accept()
                    } catch (_: Exception) {
                        break
                    }
                    activeSockets.add(client)
                    launch { handleClient(client) }
                }
            } catch (e: Exception) {
                runCatching { Log.e("LocalMultiPathProxy", "Proxy server error", e) }
            } finally {
                runCatching { server.close() }
                if (serverSocket === server) {
                    serverSocket = null
                    isRunning = false
                    netState.setProxyRunning(false)
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        isRunning = false
        netState.setProxyRunning(false)
        val srv = serverSocket
        serverSocket = null
        runCatching { srv?.close() }
        val sockets = activeSockets.toList()
        activeSockets.clear()
        sockets.forEach { sock -> runCatching { sock.close() } }
        scope.coroutineContext[Job]?.cancelChildren()
    }

    private fun selectNetwork(): Pair<Network?, Boolean> {
        val wifi = netState.wifiNetwork
        val cell = if (netState.isCellularCapReached()) null else netState.cellularNetwork

        if (!netState.turboMergeEnabled) {
            return (wifi ?: cell) to (wifi == null && cell != null)
        }

        return when {
            wifi != null && cell != null -> {
                // Adaptive weighted round-robin: allocate connections proportionally to recent speed
                val (wSpeed, cSpeed) = netState.getSpeedRatio()
                val total = (wSpeed + cSpeed).coerceAtLeast(2L)
                val wifiSlots = ((wSpeed * 10) / total).toInt().coerceIn(2, 8)
                val slot = (rrCounter.getAndIncrement() and 0x7FFFFFFF) % 10
                if (slot < wifiSlots) (wifi to false) else (cell to true)
            }
            wifi != null -> wifi to false
            cell != null -> cell to true
            else -> null to netState.isDefaultTransportCellular()
        }
    }

    private fun handleClient(client: Socket) {
        activeSockets.add(client)
        try {
            client.use { clientSocket ->
                clientSocket.tcpNoDelay = true
                clientSocket.soTimeout = 15_000
                val clientIn = BufferedInputStream(clientSocket.getInputStream(), BUFFER_SIZE)
                val clientOut = clientSocket.getOutputStream()

                val headerBytes = readHttpHeader(clientIn) ?: return
                clientSocket.soTimeout = 0
                val headerText = headerBytes.toString(Charsets.ISO_8859_1)
                val lines = headerText.split("\r\n")
                val requestLine = lines.firstOrNull() ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 3 || parts[0].isBlank() || parts[1].isBlank() || !parts[2].startsWith("HTTP/")) {
                    writeErrorResponse(clientOut, "400 Bad Request")
                    return
                }

                val method = parts[0].uppercase()
                val target = parts[1]
                val version = parts[2]

                if (method == "CONNECT") {
                    val (host, port) = parseConnectTarget(target) ?: run {
                        writeErrorResponse(clientOut, "400 Bad Request")
                        return
                    }

                    if (netState.isCellularCapReached() && netState.wifiNetwork == null) {
                        writeErrorResponse(clientOut, "503 Service Unavailable")
                        return
                    }

                    val (network, isCellular) = selectNetwork()
                    val (remote, actualCellular) = connectWithFallback(network, isCellular, host, port) ?: run {
                        writeErrorResponse(clientOut, "502 Bad Gateway")
                        return
                    }

                    activeSockets.add(remote)
                    try {
                        remote.use { remoteSocket ->
                            clientOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
                            clientOut.flush()
                            relayBidirectional(clientIn, clientOut, remoteSocket, actualCellular)
                        }
                    } finally {
                        activeSockets.remove(remote)
                    }
                } else {
                    val (host, port, path) = parseHttpRequestTarget(target, lines) ?: run {
                        writeErrorResponse(clientOut, "400 Bad Request")
                        return
                    }

                    if (netState.isCellularCapReached() && netState.wifiNetwork == null) {
                        writeErrorResponse(clientOut, "503 Service Unavailable")
                        return
                    }

                    val (network, isCellular) = selectNetwork()
                    val (remote, actualCellular) = connectWithFallback(network, isCellular, host, port) ?: run {
                        writeErrorResponse(clientOut, "502 Bad Gateway")
                        return
                    }

                    activeSockets.add(remote)
                    try {
                        remote.use { remoteSocket ->
                            val remoteOut = remoteSocket.getOutputStream()
                            val rewritten = buildString {
                                append("$method $path $version\r\n")
                                for (i in 1 until lines.size) {
                                    val line = lines[i]
                                    if (line.isEmpty()) continue
                                    if (line.startsWith("Proxy-Connection:", ignoreCase = true)) continue
                                    if (line.startsWith("Connection:", ignoreCase = true)) continue
                                    append(line).append("\r\n")
                                }
                                append("Connection: close\r\n")
                                append("\r\n")
                            }
                            remoteOut.write(rewritten.toByteArray(Charsets.ISO_8859_1))
                            remoteOut.flush()
                            relayBidirectional(clientIn, clientOut, remoteSocket, actualCellular)
                        }
                    } finally {
                        activeSockets.remove(remote)
                    }
                }
            }
        } catch (_: Exception) {
            // Client disconnected or proxy write aborted
        } finally {
            activeSockets.remove(client)
        }
    }

    private fun writeErrorResponse(out: OutputStream, status: String) {
        out.write("HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    internal fun parseHttpRequestTarget(target: String, lines: List<String>): Triple<String, Int, String>? {
        if (target.contains("://")) {
            val uri = runCatching { URI(target) }.getOrNull() ?: return null
            val host = uri.host?.removeSurrounding("[", "]")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (uri.port != -1 && uri.port !in 1..65535) return null
            val port = when {
                uri.port in 1..65535 -> uri.port
                uri.scheme.equals("https", ignoreCase = true) -> 443
                else -> 80
            }
            val path = buildString {
                append(uri.rawPath?.ifEmpty { "/" } ?: "/")
                if (!uri.rawQuery.isNullOrEmpty()) {
                    append("?").append(uri.rawQuery)
                }
            }
            return Triple(host, port, path)
        }

        val headerHostPort = extractHostAndPort(lines) ?: return null
        val uri = runCatching { URI(target) }.getOrNull() ?: return null
        val port = headerHostPort.second ?: 80
        val path = buildString {
            append(uri.rawPath?.ifEmpty { "/" } ?: "/")
            if (!uri.rawQuery.isNullOrEmpty()) {
                append("?").append(uri.rawQuery)
            }
        }
        return Triple(headerHostPort.first, port, path)
    }

    internal fun parseConnectTarget(target: String): Pair<String, Int>? {
        val trimmed = target.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null

        if (trimmed.startsWith("[")) {
            val closeBracket = trimmed.indexOf(']')
            if (closeBracket <= 1) return null
            val host = trimmed.substring(1, closeBracket).trim()
            if (host.isEmpty()) return null
            val remainder = trimmed.substring(closeBracket + 1)
            return when {
                remainder.isEmpty() -> host to 443
                remainder.startsWith(":") -> {
                    val port = remainder.substring(1).toIntOrNull()
                    if (port != null && port in 1..65535) host to port else null
                }
                else -> null
            }
        }

        val firstColon = trimmed.indexOf(':')
        val lastColon = trimmed.lastIndexOf(':')
        return when {
            firstColon < 0 -> trimmed to 443
            firstColon == lastColon -> {
                if (firstColon == 0) return null
                val host = trimmed.substring(0, firstColon).trim()
                val port = trimmed.substring(firstColon + 1).toIntOrNull()
                if (host.isNotEmpty() && port != null && port in 1..65535) host to port else null
            }
            else -> {
                // Unbracketed IPv6 literal without explicit port
                if (trimmed.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) {
                    trimmed to 443
                } else {
                    null
                }
            }
        }
    }

    private fun connectWithFallback(
        primaryNetwork: Network?,
        primaryCellular: Boolean,
        host: String,
        port: Int
    ): Pair<Socket, Boolean>? {
        connectBoundSocket(primaryNetwork, host, port)?.let { (sock, usedUnboundFallback) ->
            val actualCellular = if (usedUnboundFallback) netState.isDefaultTransportCellular() else primaryCellular
            return sock to actualCellular
        }
        if (!netState.turboMergeEnabled) return null

        val wifi = netState.wifiNetwork
        val cell = if (netState.isCellularCapReached()) null else netState.cellularNetwork
        val fallbackPair = if (primaryCellular) (wifi to false) else (cell to true)
        val fallbackNet = fallbackPair.first ?: return null
        if (fallbackNet == primaryNetwork) return null
        return connectBoundSocket(fallbackNet, host, port)?.let { (sock, usedUnboundFallback) ->
            val actualCellular = if (usedUnboundFallback) netState.isDefaultTransportCellular() else fallbackPair.second
            sock to actualCellular
        }
    }

    private fun connectBoundSocket(network: Network?, host: String, port: Int): Pair<Socket, Boolean>? {
        if (port !in 1..65535) return null
        val isLoopback = host == "127.0.0.1" ||
            host.equals("localhost", ignoreCase = true) ||
            host == "::1" ||
            host == "0:0:0:0:0:0:0:1"
        val addresses = try {
            if (!isLoopback && network != null) {
                runCatching { network.getAllByName(host) }.getOrNull()
            } else {
                null
            } ?: InetAddress.getAllByName(host)
        } catch (_: Exception) {
            return null
        }

        var lastErr: Exception? = null
        for (addr in addresses) {
            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                socket.receiveBufferSize = SOCKET_BUFFER_SIZE
                socket.sendBufferSize = SOCKET_BUFFER_SIZE
                if (!isLoopback && network != null) {
                    network.bindSocket(socket)
                }
                socket.connect(InetSocketAddress(addr, port), CONNECT_TIMEOUT_MS)
                return socket to (network == null)
            } catch (e: Exception) {
                lastErr = e
                runCatching { socket.close() }
            }
        }
        // If network.bindSocket failed under VPN or restricted interface, retry unbound socket cleanly
        if (!isLoopback && network != null && lastErr != null) {
            for (addr in addresses) {
                val fallbackSock = Socket()
                try {
                    fallbackSock.tcpNoDelay = true
                    fallbackSock.receiveBufferSize = SOCKET_BUFFER_SIZE
                    fallbackSock.sendBufferSize = SOCKET_BUFFER_SIZE
                    fallbackSock.connect(InetSocketAddress(addr, port), CONNECT_TIMEOUT_MS)
                    return fallbackSock to true
                } catch (_: Exception) {
                    runCatching { fallbackSock.close() }
                }
            }
        }
        return null
    }

    private fun relayBidirectional(
        clientIn: InputStream,
        clientOut: OutputStream,
        remoteSocket: Socket,
        isCellular: Boolean
    ) {
        val remoteIn = remoteSocket.getInputStream()
        val remoteOut = remoteSocket.getOutputStream()

        val upstreamJob = scope.launch {
            copyStream(clientIn, remoteOut, isCellular)
            runCatching { remoteSocket.shutdownOutput() }
        }

        try {
            copyStream(remoteIn, clientOut, isCellular)
        } finally {
            runCatching { upstreamJob.cancel() }
        }
    }

    private fun copyStream(input: InputStream, output: OutputStream, isCellular: Boolean) {
        val buffer = ByteArray(BUFFER_SIZE)
        try {
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                output.write(buffer, 0, read)
                output.flush()
                netState.recordProxyBytes(isCellular, read.toLong())
            }
        } catch (_: Exception) {
            // Connection closed
        }
    }

    private fun readHttpHeader(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        var state = 0
        while (out.size() < 64 * 1024) {
            val b = input.read()
            if (b == -1) return null
            out.write(b)
            state = when (state) {
                0 -> if (b == '\r'.code) 1 else 0
                1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
                2 -> if (b == '\r'.code) 3 else 0
                3 -> if (b == '\n'.code) return out.toByteArray() else if (b == '\r'.code) 1 else 0
                else -> 0
            }
        }
        return null
    }

    internal fun extractHostAndPort(lines: List<String>): Pair<String, Int?>? {
        val hostLine = lines.firstOrNull { it.startsWith("Host:", ignoreCase = true) } ?: return null
        val value = hostLine.substringAfter(":").trim()
        if (value.isEmpty() || value.any { it.isWhitespace() }) return null
        if (value.startsWith("[")) {
            val closeBracket = value.indexOf(']')
            if (closeBracket <= 1) return null
            val host = value.substring(1, closeBracket).trim()
            if (host.isEmpty()) return null
            val rest = value.substring(closeBracket + 1)
            return when {
                rest.isEmpty() -> host to null
                rest.startsWith(":") -> {
                    val port = rest.substring(1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                    host to port
                }
                else -> null
            }
        }
        val firstColon = value.indexOf(':')
        val lastColon = value.lastIndexOf(':')
        return when {
            firstColon < 0 -> value to null
            firstColon == lastColon -> {
                if (firstColon == 0) return null
                val host = value.substring(0, firstColon).trim()
                val port = value.substring(firstColon + 1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                if (host.isNotEmpty()) host to port else null
            }
            else -> {
                if (value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) {
                    value to null
                } else {
                    null
                }
            }
        }
    }
}

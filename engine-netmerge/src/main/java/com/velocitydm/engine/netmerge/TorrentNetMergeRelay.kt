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
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

data class PeerEndpoint(val ip: String, val port: Int)

/**
 * Local BitTorrent Tracker & Multi-Path Peer Relay (`http://127.0.0.1:10809/announce`).
 *
 * 1. Queries public UDP (BEP-15) & HTTP trackers simultaneously over BOTH Wi-Fi and Cellular
 *    using `Network.bindSocket()` so peer/metadata discovery is resilient and immediate.
 * 2. Exposes local TCP relay listeners bound to Cellular and Wi-Fi sockets via `Network.bindSocket()`
 *    and returns them to `aria2c` as compact BEP-23 peers, enabling true Wi-Fi + Mobile Data
 *    link aggregation for BitTorrent peer transfers while reporting live speeds to [NetworkMonitor].
 */
@Singleton
class TorrentNetMergeRelay internal constructor(
    private val netState: NetMergeState,
    private val trackerPort: Int = TRACKER_PORT
) {
    @Inject
    constructor(networkMonitor: NetworkMonitor) : this(networkMonitor, TRACKER_PORT)

    companion object {
        private const val TAG = "TorrentNetMergeRelay"
        const val TRACKER_HOST = "127.0.0.1"
        const val TRACKER_PORT = 10809
        val TRACKER_URL = "http://$TRACKER_HOST:$TRACKER_PORT/announce"

        private const val MAX_RELAYS = 384
        private const val RELAY_IDLE_MS = 180_000L
        private const val TRACKER_DISCOVERY_DEADLINE_MS = 1_600L
        private const val PEER_CACHE_TTL_MS = 18_000L
        private const val FAILED_PEER_COOLDOWN_MS = 20_000L
        private const val PEER_CONNECT_TIMEOUT_MS = 2_800
        private const val BUFFER_SIZE = 64 * 1024
        private const val SOCKET_BUFFER_SIZE = 512 * 1024
        internal const val MAX_TRACKER_HTTP_BYTES = 2 * 1024 * 1024

        val PUBLIC_UDP_TRACKERS = listOf(
            "tracker.opentrackr.org" to 1337,
            "open.stealth.si" to 80,
            "tracker.torrent.eu.org" to 451,
            "exodus.desync.com" to 6969,
            "tracker.moeking.me" to 6969,
            "open.demonii.com" to 1337,
            "explodie.org" to 6969,
            "tracker1.bt.moack.co.kr" to 80,
            "tracker.bittor.pw" to 1337,
            "tracker.dler.org" to 6969,
            "tracker.0x7c0.com" to 6969
        )

        val PUBLIC_HTTP_TRACKERS = listOf(
            "https://tracker.opentrackr.org:443/announce",
            "http://tracker.opentrackr.org:1337/announce",
            "http://open.stealth.si:80/announce"
        )

        internal fun decodePercentEncodedBytes(raw: String): ByteArray {
            val out = ByteArrayOutputStream(20)
            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                if (c == '%' && i + 2 < raw.length) {
                    val hex = raw.substring(i + 1, i + 3).toIntOrNull(16)
                    if (hex != null) {
                        out.write(hex)
                        i += 3
                        continue
                    }
                } else if (c == '+') {
                    out.write(' '.code)
                    i++
                    continue
                }
                out.write(c.code and 0xFF)
                i++
            }
            return out.toByteArray()
        }

        internal fun encodePercentBytes(bytes: ByteArray): String {
            val sb = StringBuilder(bytes.size * 3)
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                sb.append('%')
                sb.append(v.toString(16).padStart(2, '0'))
            }
            return sb.toString()
        }

        internal fun encodeCompactTrackerResponse(localPorts: List<Int>, intervalSec: Int = 20): ByteArray {
            val peersBytes = ByteArrayOutputStream(localPorts.size * 6)
            for (port in localPorts) {
                if (port !in 1..65535) continue
                peersBytes.write(127)
                peersBytes.write(0)
                peersBytes.write(0)
                peersBytes.write(1)
                peersBytes.write((port ushr 8) and 0xFF)
                peersBytes.write(port and 0xFF)
            }
            val compact = peersBytes.toByteArray()
            val out = ByteArrayOutputStream(64 + compact.size)
            val header = "d8:completei12e10:incompletei12e8:intervali${intervalSec}e5:peers${compact.size}:"
            out.write(header.toByteArray(Charsets.ISO_8859_1))
            out.write(compact)
            out.write('e'.code)
            return out.toByteArray()
        }

        internal fun parseCompactPeers(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): List<PeerEndpoint> {
            if (offset < 0 || length <= 0 || offset >= data.size) return emptyList()
            val peers = mutableListOf<PeerEndpoint>()
            var pos = offset
            val end = minOf(data.size.toLong(), offset.toLong() + length.toLong()).toInt()
            while (pos + 6 <= end) {
                val b0 = data[pos].toInt() and 0xFF
                val b1 = data[pos + 1].toInt() and 0xFF
                val b2 = data[pos + 2].toInt() and 0xFF
                val b3 = data[pos + 3].toInt() and 0xFF
                val port = ((data[pos + 4].toInt() and 0xFF) shl 8) or (data[pos + 5].toInt() and 0xFF)
                if (port in 1..65535 && b0 != 127 && b0 != 0) {
                    peers.add(PeerEndpoint("$b0.$b1.$b2.$b3", port))
                }
                pos += 6
            }
            return peers
        }

        internal fun parseBencodedPeers(bencode: ByteArray): List<PeerEndpoint> {
            val out = mutableListOf<PeerEndpoint>()
            val marker = "5:peers".toByteArray(Charsets.ISO_8859_1)
            val idx = indexOf(bencode, marker)
            if (idx >= 0) {
                val p = idx + marker.size
                if (p < bencode.size && bencode[p].toInt().toChar().isDigit()) {
                    val colon = bencode.indexOf(':'.code.toByte(), p)
                    if (colon > p) {
                        val len = String(bencode, p, colon - p, Charsets.ISO_8859_1).toIntOrNull()?.takeIf { it > 0 }
                        if (len != null) {
                            out.addAll(parseCompactPeers(bencode, colon + 1, len))
                        }
                    }
                }
            }
            val marker6 = "6:peers6".toByteArray(Charsets.ISO_8859_1)
            val idx6 = indexOf(bencode, marker6)
            if (idx6 >= 0) {
                val p6 = idx6 + marker6.size
                if (p6 < bencode.size && bencode[p6].toInt().toChar().isDigit()) {
                    val colon6 = bencode.indexOf(':'.code.toByte(), p6)
                    if (colon6 > p6) {
                        val len6 = String(bencode, p6, colon6 - p6, Charsets.ISO_8859_1).toIntOrNull()?.takeIf { it > 0 }
                        if (len6 != null) {
                            out.addAll(parseCompactPeers6(bencode, colon6 + 1, len6))
                        }
                    }
                }
            }
            return out
        }

        internal fun parseCompactPeers6(
            data: ByteArray,
            offset: Int = 0,
            length: Int = data.size - offset
        ): List<PeerEndpoint> {
            if (offset < 0 || length <= 0 || offset >= data.size) return emptyList()
            val peers = mutableListOf<PeerEndpoint>()
            var pos = offset
            val end = minOf(data.size.toLong(), offset.toLong() + length.toLong()).toInt()
            while (pos + 18 <= end) {
                val ipBytes = data.copyOfRange(pos, pos + 16)
                val port = ((data[pos + 16].toInt() and 0xFF) shl 8) or (data[pos + 17].toInt() and 0xFF)
                val addr = runCatching { InetAddress.getByAddress(ipBytes) }.getOrNull()
                if (port in 1..65535 && addr != null && !addr.isLoopbackAddress && !addr.isAnyLocalAddress) {
                    addr.hostAddress?.let { host ->
                        peers.add(PeerEndpoint(host, port))
                    }
                }
                pos += 18
            }
            return peers
        }

        internal fun normalizeInfoHashToHex(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.length == 40) {
                return if (trimmed.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                    trimmed.lowercase()
                } else {
                    null
                }
            }
            if (trimmed.length != 32) return null
            val bytes = decodeBase32(trimmed) ?: return null
            if (bytes.size != 20) return null
            return bytes.joinToString("") { "%02x".format(it) }
        }

        internal fun decodeBase32(input: String): ByteArray? {
            val out = ByteArrayOutputStream((input.length * 5) / 8)
            var buffer = 0
            var bitsLeft = 0
            for (ch in input) {
                val val5 = when (ch) {
                    in 'A'..'Z' -> ch - 'A'
                    in 'a'..'z' -> ch - 'a'
                    in '2'..'7' -> (ch - '2') + 26
                    else -> return null
                }
                buffer = (buffer shl 5) or val5
                bitsLeft += 5
                if (bitsLeft >= 8) {
                    bitsLeft -= 8
                    out.write((buffer ushr bitsLeft) and 0xFF)
                }
            }
            return if (bitsLeft == 0) out.toByteArray() else null
        }

        internal fun parseUdpTrackerEndpoint(raw: String): Pair<String, Int>? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it == '\u0000' }) return null
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            if (!uri.scheme.equals("udp", ignoreCase = true)) return null
            val host = uri.host?.removeSurrounding("[", "]")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val port = if (uri.port == -1) 80 else uri.port
            if (port !in 1..65535) return null
            return host to port
        }

        internal fun isValidHttpTrackerUrl(raw: String): Boolean {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it == '\u0000' }) return false
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
            val schemeOk = uri.scheme.equals("http", ignoreCase = true) || uri.scheme.equals("https", ignoreCase = true)
            if (!schemeOk) return false
            val host = uri.host?.removeSurrounding("[", "]")?.trim()
            if (host.isNullOrEmpty()) return false
            return uri.port == -1 || uri.port in 1..65535
        }

        internal fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray? {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) return null
                out.write(buf, 0, read)
            }
            return out.toByteArray()
        }

        private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
            outer@ for (i in 0..(haystack.size - needle.size)) {
                for (j in needle.indices) {
                    if (haystack[i + j] != needle[j]) continue@outer
                }
                return i
            }
            return -1
        }

        private fun ByteArray.indexOf(byte: Byte, startIndex: Int): Int {
            for (i in startIndex until size) {
                if (this[i] == byte) return i
            }
            return -1
        }
    }

    private data class RelayEntry(
        val remote: PeerEndpoint,
        val serverSocket: ServerSocket,
        val localPort: Int,
        @Volatile var lastUsedMs: Long = System.currentTimeMillis()
    )

    private data class CachedPeers(
        val peers: List<PeerEndpoint>,
        val timestampMs: Long
    )

    private val relayDispatcher = Executors.newCachedThreadPool().asCoroutineDispatcher()
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        runCatching { Log.w(TAG, "Suppressed background relay error: ${throwable.message}") }
    }
    private val scope = CoroutineScope(SupervisorJob() + relayDispatcher + exceptionHandler)
    private val probeSemaphore = Semaphore(16)
    @Volatile
    private var trackerServer: ServerSocket? = null
    private val relayLock = Any()
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val activeRelays = ConcurrentHashMap<PeerEndpoint, RelayEntry>()
    private val peerCache = ConcurrentHashMap<String, CachedPeers>()
    private val failedPeers = ConcurrentHashMap<PeerEndpoint, Long>()
    private val verifiedCellPeers = ConcurrentHashMap<PeerEndpoint, Long>()
    private val probingPeers = ConcurrentHashMap.newKeySet<PeerEndpoint>()
    private val extraTrackers = ConcurrentHashMap.newKeySet<String>()
    private val rrCounter = AtomicInteger(0)
    private val activeCellConnections = AtomicInteger(0)
    private val activeWifiConnections = AtomicInteger(0)
    private val cellConnectOk = AtomicLong(0L)
    private val cellConnectFail = AtomicLong(0L)
    private val wifiConnectOk = AtomicLong(0L)
    private val wifiConnectFail = AtomicLong(0L)
    private val cellRelayedBytes = AtomicLong(0L)
    private val wifiRelayedBytes = AtomicLong(0L)
    private val lastRelayLogMs = AtomicLong(0L)

    fun hasCachedPeersForMagnet(magnetOrUrl: String): Boolean {
        val hex = extractInfoHashHex(magnetOrUrl) ?: return false
        val cached = peerCache[hex] ?: return false
        return cached.peers.size >= 12 &&
            (System.currentTimeMillis() - cached.timestampMs <= PEER_CACHE_TTL_MS * 3)
    }

    internal fun extractInfoHashHex(magnetOrUrl: String): String? {
        val match = Regex("(?:xt=urn:btih:|xt=urn%3Abtih%3A)([A-Za-z0-9]{32,40})(?![A-Za-z0-9])", RegexOption.IGNORE_CASE)
            .find(magnetOrUrl)
            ?: return null
        return normalizeInfoHashToHex(match.groupValues[1])
    }

    fun registerExtraTrackers(urls: List<String>) {
        urls.forEach { raw ->
            val trimmed = raw.trim()
            if (parseUdpTrackerEndpoint(trimmed) != null || isValidHttpTrackerUrl(trimmed)) {
                extraTrackers.add(trimmed)
            }
        }
    }

    internal fun extraTrackersSnapshot(): Set<String> = extraTrackers.toSet()

    internal fun activeRelayCount(): Int = activeRelays.size

    internal fun ensureRelayPortForTest(peer: PeerEndpoint): Int? = ensureRelayForPeer(peer)?.localPort

    internal fun putCachedPeersForTest(
        infoHashHex: String,
        peers: List<PeerEndpoint>,
        timestampMs: Long = System.currentTimeMillis()
    ) {
        peerCache[infoHashHex.lowercase()] = CachedPeers(peers, timestampMs)
    }

    fun resetPeerHealth() {
        failedPeers.clear()
        peerCache.clear()
    }

    @Volatile
    var isRunning: Boolean = false
        private set

    val boundPort: Int
        get() = trackerServer?.localPort ?: trackerPort

    @Synchronized
    fun start() {
        if (isRunning) return
        netState.startMonitoring()
        val server = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName(TRACKER_HOST), trackerPort), 64)
            }
        } catch (e: Exception) {
            runCatching { Log.e(TAG, "Failed to bind tracker relay on $TRACKER_HOST:$trackerPort", e) }
            isRunning = false
            return
        }
        trackerServer = server
        isRunning = true
        runCatching { Log.d(TAG, "Tracker relay listening on http://$TRACKER_HOST:${server.localPort}/announce") }

        scope.launch {
            try {
                while (isActive && isRunning && trackerServer === server) {
                    val client = try {
                        server.accept()
                    } catch (_: Exception) {
                        break
                    }
                    activeSockets.add(client)
                    launch { handleAnnounceRequest(client) }
                }
            } catch (e: Exception) {
                runCatching { Log.e(TAG, "Tracker relay loop error", e) }
            } finally {
                runCatching { server.close() }
                if (trackerServer === server) {
                    trackerServer = null
                    isRunning = false
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        isRunning = false
        val srv = trackerServer
        trackerServer = null
        runCatching { srv?.close() }
        val relays = activeRelays.values.toList()
        activeRelays.clear()
        relays.forEach { entry ->
            runCatching { entry.serverSocket.close() }
        }
        val sockets = activeSockets.toList()
        activeSockets.clear()
        sockets.forEach { sock -> runCatching { sock.close() } }
        scope.coroutineContext[Job]?.cancelChildren()
    }

    private fun handleAnnounceRequest(client: Socket) {
        activeSockets.add(client)
        try {
            client.use { socket ->
                socket.soTimeout = 6_000
                val input = BufferedInputStream(socket.getInputStream(), 8192)
                val requestLine = readFirstLine(input) ?: return
                // Drain remaining HTTP request headers before writing response
                while (readFirstLine(input) != null) {
                    // consume headers until empty CRLF line
                }
                val pathPart = requestLine.split(" ").getOrNull(1) ?: return
                val query = pathPart.substringAfter("?", "")
                val params = query.split("&").associate { entry ->
                    val eq = entry.indexOf('=')
                    if (eq > 0) entry.substring(0, eq) to entry.substring(eq + 1) else entry to ""
                }
                val rawInfoHash = params["info_hash"] ?: run {
                    val out = socket.getOutputStream()
                    out.write("HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                    out.flush()
                    return
                }
                val event = params["event"]

                val infoHash = decodePercentEncodedBytes(rawInfoHash)
                if (infoHash.size != 20 || event.equals("stopped", ignoreCase = true)) {
                    writeHttpBencode(socket.getOutputStream(), encodeCompactTrackerResponse(emptyList()))
                    return
                }

                pruneStaleRelays()

                val hashHex = infoHash.joinToString("") { "%02x".format(it) }
                if (netState.turboMergeEnabled && netState.cellularNetwork == null && !netState.isCellularCapReached()) {
                    val waitDeadline = System.currentTimeMillis() + 900L
                    while (netState.cellularNetwork == null && System.currentTimeMillis() < waitDeadline && isRunning) {
                        runCatching { Thread.sleep(60L) }
                    }
                }
                val startMs = System.currentTimeMillis()
                runCatching {
                    Log.d(
                        TAG,
                        "Announce req hash=${hashHex.take(10)} event=${event ?: "none"} turbo=${netState.turboMergeEnabled} wifi=${netState.wifiNetwork != null} cell=${netState.cellularNetwork != null}"
                    )
                }

                val cached = peerCache[hashHex]?.takeIf {
                    System.currentTimeMillis() - it.timestampMs <= PEER_CACHE_TTL_MS && it.peers.isNotEmpty()
                }
                val discovered = if (cached != null) {
                    scope.launch {
                        val refreshed = discoverPeersAcrossNetworks(infoHash)
                        if (refreshed.isNotEmpty()) {
                            peerCache[hashHex] = CachedPeers(refreshed, System.currentTimeMillis())
                            probeReachableCellularPeers(refreshed)
                        }
                    }
                    cached.peers
                } else {
                    discoverPeersAcrossNetworks(infoHash).also { fresh ->
                        if (fresh.isNotEmpty()) {
                            peerCache[hashHex] = CachedPeers(fresh, System.currentTimeMillis())
                            scope.launch { probeReachableCellularPeers(fresh) }
                        }
                    }
                }

                val now = System.currentTimeMillis()
                val candidatePeers = discovered
                    .filter { peer ->
                        val cooldownUntil = failedPeers[peer]
                        cooldownUntil == null || cooldownUntil < now
                    }
                    .sortedByDescending { peer -> verifiedCellPeers.containsKey(peer) }

                val ports = candidatePeers.take(200).mapNotNull { peer ->
                    ensureRelayForPeer(peer)?.localPort
                }
                val elapsedMs = System.currentTimeMillis() - startMs
                runCatching {
                    Log.d(
                        TAG,
                        "Announce hash=${hashHex.take(10)} discovered=${discovered.size} eligible=${candidatePeers.size} verified=${verifiedCellPeers.size} relays=${ports.size} elapsed=${elapsedMs}ms"
                    )
                }

                writeHttpBencode(socket.getOutputStream(), encodeCompactTrackerResponse(ports))
            }
        } catch (e: Exception) {
            runCatching { Log.d(TAG, "Announce client closed early: ${e.message}") }
        } finally {
            activeSockets.remove(client)
        }
    }

    private fun probeReachableCellularPeers(peers: List<PeerEndpoint>) {
        val cell = if (netState.isCellularCapReached()) null else netState.cellularNetwork
        val targetNet = cell ?: return
        val now = System.currentTimeMillis()
        for (peer in peers.take(64)) {
            val cooldownUntil = failedPeers[peer]
            if (cooldownUntil != null && cooldownUntil >= now) continue
            if (verifiedCellPeers.containsKey(peer)) continue
            if (!probingPeers.add(peer)) continue

            scope.launch {
                var acquired = false
                try {
                    probeSemaphore.acquire()
                    acquired = true
                    if (!isRunning) return@launch
                    val sock = tryBindAndConnect(targetNet, peer, timeoutMs = 1_500)
                    if (sock != null) {
                        runCatching { sock.close() }
                        verifiedCellPeers[peer] = System.currentTimeMillis()
                        failedPeers.remove(peer)
                    }
                } finally {
                    if (acquired) probeSemaphore.release()
                    probingPeers.remove(peer)
                }
            }
        }
    }

    private fun discoverPeersAcrossNetworks(infoHash: ByteArray): List<PeerEndpoint> {
        val wifi = netState.wifiNetwork
        val cell = if (netState.isCellularCapReached()) null else netState.cellularNetwork
        val networks = buildList<Pair<Network?, Boolean>> {
            if (cell != null && netState.turboMergeEnabled) add(cell to true)
            if (wifi != null) add(wifi to false)
            if (isEmpty()) add(null to netState.isDefaultTransportCellular())
        }

        val extraUdp = extraTrackers
            .mapNotNull { parseUdpTrackerEndpoint(it) }
        val allUdp = (PUBLIC_UDP_TRACKERS + extraUdp).distinct()

        val extraHttp = extraTrackers.filter { isValidHttpTrackerUrl(it) }
        val allHttp = (PUBLIC_HTTP_TRACKERS + extraHttp).distinct()

        val cellMerged = ConcurrentHashMap.newKeySet<PeerEndpoint>()
        val wifiMerged = ConcurrentHashMap.newKeySet<PeerEndpoint>()
        val totalTasks = networks.size * (allUdp.size + allHttp.size)
        if (totalTasks == 0) return emptyList()

        val latch = CountDownLatch(totalTasks)
        for ((net, isCell) in networks) {
            val targetSet = if (isCell) cellMerged else wifiMerged
            for ((host, port) in allUdp) {
                scope.launch {
                    try {
                        targetSet.addAll(queryUdpTracker(net, host, port, infoHash))
                    } finally {
                        latch.countDown()
                    }
                }
            }
            for (trackerUrl in allHttp) {
                scope.launch {
                    try {
                        targetSet.addAll(queryHttpTracker(net, isCell, trackerUrl, infoHash))
                    } finally {
                        latch.countDown()
                    }
                }
            }
        }

        latch.await(TRACKER_DISCOVERY_DEADLINE_MS, TimeUnit.MILLISECONDS)
        // Return cellular-discovered peers first so mobile link joins immediately, plus Wi-Fi peers.
        val combined = LinkedHashSet<PeerEndpoint>(cellMerged.size + wifiMerged.size)
        combined.addAll(cellMerged)
        combined.addAll(wifiMerged)
        return combined.toList()
    }

    private fun queryUdpTracker(
        network: Network?,
        host: String,
        port: Int,
        infoHash: ByteArray
    ): List<PeerEndpoint> {
        if (infoHash.size != 20 || port !in 1..65535) return emptyList()
        var ds: DatagramSocket? = null
        return try {
            ds = DatagramSocket()
            ds.soTimeout = 2_000
            network?.bindSocket(ds)
            val addr = if (network != null) {
                runCatching { network.getAllByName(host) }.getOrNull()?.firstOrNull()
            } else {
                InetAddress.getByName(host)
            } ?: return emptyList()

            val txId1 = Random.nextInt()
            val connectReq = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
                putLong(0x41727101980L) // protocol_id
                putInt(0) // action = connect
                putInt(txId1)
            }.array()
            ds.send(DatagramPacket(connectReq, connectReq.size, addr, port))

            val connectBuf = ByteArray(16)
            val connectResp = DatagramPacket(connectBuf, connectBuf.size)
            ds.receive(connectResp)
            if (connectResp.length < 16) return emptyList()
            val cbb = ByteBuffer.wrap(connectBuf).order(ByteOrder.BIG_ENDIAN)
            if (cbb.int != 0 || cbb.int != txId1) return emptyList()
            val connId = cbb.long

            val txId2 = Random.nextInt()
            val peerId = ByteArray(20) { i -> ('A'.code + (i % 26)).toByte() }
            val announceReq = ByteBuffer.allocate(98).order(ByteOrder.BIG_ENDIAN).apply {
                putLong(connId)
                putInt(1) // action = announce
                putInt(txId2)
                put(infoHash)
                put(peerId)
                putLong(0L) // downloaded
                putLong(0L) // left
                putLong(0L) // uploaded
                putInt(2) // event = started
                putInt(0) // ip = default
                putInt(Random.nextInt()) // key
                putInt(200) // num_want
                putShort(6992.toShort())
            }.array()
            ds.send(DatagramPacket(announceReq, announceReq.size, addr, port))

            val respBuf = ByteArray(4096)
            val announceResp = DatagramPacket(respBuf, respBuf.size)
            ds.receive(announceResp)
            if (announceResp.length < 20) return emptyList()
            val abb = ByteBuffer.wrap(respBuf, 0, announceResp.length).order(ByteOrder.BIG_ENDIAN)
            if (abb.int != 1 || abb.int != txId2) return emptyList()
            parseCompactPeers(respBuf, 20, announceResp.length - 20)
        } catch (_: Exception) {
            emptyList()
        } finally {
            runCatching { ds?.close() }
        }
    }

    private fun queryHttpTracker(
        network: Network?,
        isCellular: Boolean,
        trackerUrl: String,
        infoHash: ByteArray
    ): List<PeerEndpoint> {
        if (infoHash.size != 20 || !isValidHttpTrackerUrl(trackerUrl)) return emptyList()
        var conn: HttpURLConnection? = null
        return try {
            val sep = if (trackerUrl.contains("?")) "&" else "?"
            val peerId = URLEncoder.encode("-VD0100-012345678901", "UTF-8")
            val fullUrl = "$trackerUrl${sep}info_hash=${encodePercentBytes(infoHash)}&peer_id=$peerId&port=6992&uploaded=0&downloaded=0&left=1&compact=1&numwant=200"
            val parsedUrl = URL(fullUrl)
            conn = ((network?.openConnection(parsedUrl) ?: parsedUrl.openConnection()) as? HttpURLConnection)
                ?: return emptyList()
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 1_500
            conn.readTimeout = 1_500
            conn.setRequestProperty("User-Agent", "VelocityDM/1.0")
            conn.setRequestProperty("Connection", "close")
            if (conn.responseCode !in 200..299) return emptyList()
            if (conn.contentLengthLong > MAX_TRACKER_HTTP_BYTES) return emptyList()
            val body = conn.inputStream.use { readBoundedBytes(it, MAX_TRACKER_HTTP_BYTES) }
                ?: return emptyList()
            netState.recordBytes(isCellular, body.size.toLong())
            parseBencodedPeers(body)
        } catch (_: Exception) {
            emptyList()
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun ensureRelayForPeer(peer: PeerEndpoint): RelayEntry? {
        if (!isRunning) return null
        activeRelays[peer]?.let { existing ->
            existing.lastUsedMs = System.currentTimeMillis()
            return existing
        }
        synchronized(relayLock) {
            if (!isRunning) return null
            activeRelays[peer]?.let { existing ->
                existing.lastUsedMs = System.currentTimeMillis()
                return existing
            }
            if (activeRelays.size >= MAX_RELAYS) {
                val oldest = activeRelays.values.minByOrNull { it.lastUsedMs }
                if (oldest != null) {
                    activeRelays.remove(oldest.remote, oldest)
                    runCatching { oldest.serverSocket.close() }
                }
            }
            var srv: ServerSocket? = null
            return try {
                srv = ServerSocket(0, 8, InetAddress.getByName(TRACKER_HOST))
                val entry = RelayEntry(peer, srv, srv.localPort)
                if (!isRunning) {
                    runCatching { srv.close() }
                    return null
                }
                activeRelays[peer] = entry
                scope.launch { acceptRelayLoop(entry) }
                entry
            } catch (_: Exception) {
                runCatching { srv?.close() }
                null
            }
        }
    }

    private fun acceptRelayLoop(entry: RelayEntry) {
        try {
            while (isRunning && !entry.serverSocket.isClosed) {
                val localClient = entry.serverSocket.accept()
                entry.lastUsedMs = System.currentTimeMillis()
                activeSockets.add(localClient)
                scope.launch {
                    bridgePeerConnection(localClient, entry.remote)
                }
            }
        } catch (_: Exception) {
            // Closed
        } finally {
            activeRelays.remove(entry.remote, entry)
            runCatching { entry.serverSocket.close() }
        }
    }

    private fun selectPeerNetwork(): Pair<Network?, Boolean> {
        val wifi = netState.wifiNetwork
        val cell = if (netState.isCellularCapReached()) null else netState.cellularNetwork

        if (!netState.turboMergeEnabled) {
            return (wifi ?: cell) to (wifi == null && cell != null)
        }

        return when {
            wifi != null && cell != null -> {
                // Strongly favor Cellular on relayed tracker peers because aria2's direct
                // DHT/PEX connections already saturate Wi-Fi. connectPeerSocket falls back to Wi-Fi.
                val slot = (rrCounter.getAndIncrement() and 0x7FFFFFFF) % 10
                if (slot < 9) (cell to true) else (wifi to false)
            }
            cell != null -> cell to true
            wifi != null -> wifi to false
            else -> null to netState.isDefaultTransportCellular()
        }
    }

    private fun bridgePeerConnection(localClient: Socket, remote: PeerEndpoint) {
        activeSockets.add(localClient)
        try {
            localClient.use { client ->
                client.tcpNoDelay = true
                val (primaryNet, primaryCell) = selectPeerNetwork()
                val (remoteSocket, isCellular) = connectPeerSocket(primaryNet, primaryCell, remote)
                    ?: return

                val counter = if (isCellular) activeCellConnections else activeWifiConnections
                counter.incrementAndGet()
                val now = System.currentTimeMillis()
                val prev = lastRelayLogMs.get()
                if (now - prev > 3_000L && lastRelayLogMs.compareAndSet(prev, now)) {
                    runCatching {
                        Log.d(
                            TAG,
                            "Relays active[cell=${activeCellConnections.get()},wifi=${activeWifiConnections.get()}] " +
                                "conn[cOk=${cellConnectOk.get()}/cFail=${cellConnectFail.get()},wOk=${wifiConnectOk.get()}/wFail=${wifiConnectFail.get()}] " +
                                "rxKB[cell=${cellRelayedBytes.get() / 1024},wifi=${wifiRelayedBytes.get() / 1024}]"
                        )
                    }
                }

                activeSockets.add(remoteSocket)
                try {
                    remoteSocket.use { remoteSock ->
                        val clientIn = client.getInputStream()
                        val clientOut = client.getOutputStream()
                        val remoteIn = remoteSock.getInputStream()
                        val remoteOut = remoteSock.getOutputStream()

                        val up = scope.launch {
                            relayBytes(clientIn, remoteOut, isCellular, countSpeed = false)
                            runCatching { remoteSock.shutdownOutput() }
                        }
                        relayBytes(remoteIn, clientOut, isCellular, countSpeed = true)
                        runCatching { up.cancel() }
                    }
                } finally {
                    activeSockets.remove(remoteSocket)
                    counter.decrementAndGet()
                }
            }
        } catch (_: Exception) {
            // Peer or local aria2 socket disconnected
        } finally {
            activeSockets.remove(localClient)
        }
    }

    private fun connectPeerSocket(
        primaryNet: Network?,
        primaryCell: Boolean,
        remote: PeerEndpoint
    ): Pair<Socket, Boolean>? {
        tryBindAndConnect(primaryNet, remote)?.let {
            if (primaryCell) {
                cellConnectOk.incrementAndGet()
                verifiedCellPeers[remote] = System.currentTimeMillis()
            } else {
                wifiConnectOk.incrementAndGet()
            }
            failedPeers.remove(remote)
            return it to primaryCell
        }
        if (primaryCell) cellConnectFail.incrementAndGet() else wifiConnectFail.incrementAndGet()

        val wifi = netState.wifiNetwork
        val cell = if (netState.isCellularCapReached()) null else netState.cellularNetwork
        // If Cellular was picked while Wi-Fi is also up (for DHT/PEX), don't waste an extra 2s
        // probing unreachable peers over Wi-Fi; blacklist the dead peer immediately instead.
        if (primaryCell && wifi != null && netState.turboMergeEnabled) {
            failedPeers[remote] = System.currentTimeMillis() + FAILED_PEER_COOLDOWN_MS
            verifiedCellPeers.remove(remote)
            return null
        }

        if (!netState.turboMergeEnabled) {
            failedPeers[remote] = System.currentTimeMillis() + FAILED_PEER_COOLDOWN_MS
            return null
        }

        val (altNet, altCell) = if (primaryCell) (wifi to false) else (cell to true)
        if (altNet == null || altNet == primaryNet) {
            failedPeers[remote] = System.currentTimeMillis() + FAILED_PEER_COOLDOWN_MS
            return null
        }
        return tryBindAndConnect(altNet, remote)?.let {
            if (altCell) cellConnectOk.incrementAndGet() else wifiConnectOk.incrementAndGet()
            failedPeers.remove(remote)
            it to altCell
        } ?: run {
            if (altCell) cellConnectFail.incrementAndGet() else wifiConnectFail.incrementAndGet()
            failedPeers[remote] = System.currentTimeMillis() + FAILED_PEER_COOLDOWN_MS
            null
        }
    }

    private fun tryBindAndConnect(
        network: Network?,
        remote: PeerEndpoint,
        timeoutMs: Int = PEER_CONNECT_TIMEOUT_MS
    ): Socket? {
        val s = Socket()
        return try {
            s.tcpNoDelay = true
            s.receiveBufferSize = SOCKET_BUFFER_SIZE
            s.sendBufferSize = SOCKET_BUFFER_SIZE
            network?.bindSocket(s)
            s.connect(InetSocketAddress(remote.ip, remote.port), timeoutMs)
            s
        } catch (_: Exception) {
            runCatching { s.close() }
            null
        }
    }

    private fun relayBytes(
        input: InputStream,
        output: OutputStream,
        isCellular: Boolean,
        countSpeed: Boolean
    ) {
        val buf = ByteArray(BUFFER_SIZE)
        try {
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                output.write(buf, 0, read)
                output.flush()
                if (countSpeed) {
                    if (isCellular) cellRelayedBytes.addAndGet(read.toLong()) else wifiRelayedBytes.addAndGet(read.toLong())
                    netState.recordProxyBytes(isCellular, read.toLong())
                }
            }
        } catch (_: Exception) {
            // Closed
        }
    }

    private fun pruneStaleRelays() {
        val now = System.currentTimeMillis()
        val expiredFailed = failedPeers.entries.filter { it.value < now }.map { it.key }
        expiredFailed.forEach { failedPeers.remove(it) }
        val expiredVerified = verifiedCellPeers.entries.filter { now - it.value > 180_000L }.map { it.key }
        expiredVerified.forEach { verifiedCellPeers.remove(it) }
        val iter = activeRelays.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next().value
            if (now - entry.lastUsedMs > RELAY_IDLE_MS) {
                iter.remove()
                runCatching { entry.serverSocket.close() }
            }
        }
    }

    private fun readFirstLine(input: InputStream): String? {
        val sb = StringBuilder()
        var b = input.read()
        while (b != -1 && sb.length < 4096) {
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            b = input.read()
        }
        return sb.toString().takeIf { it.isNotBlank() }
    }

    private fun writeHttpBencode(out: OutputStream, body: ByteArray) {
        val header = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.ISO_8859_1))
        out.write(body)
        out.flush()
    }
}

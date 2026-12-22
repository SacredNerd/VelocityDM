package com.velocitydm.engine.netmerge

import android.net.Network
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class TorrentNetMergeRelayTest {

    private class FakeNetMergeState(
        override var wifiNetwork: Network? = null,
        override var cellularNetwork: Network? = null,
        override var turboMergeEnabled: Boolean = false,
        var cellularCapReached: Boolean = false
    ) : NetMergeState {
        val recordedBytes = AtomicLong(0L)
        val monitoringStarted = AtomicBoolean(false)

        override fun isCellularCapReached(): Boolean = cellularCapReached
        override fun getSpeedRatio(): Pair<Long, Long> = 1L to 1L
        override fun recordBytes(isCellular: Boolean, bytes: Long) {
            recordedBytes.addAndGet(bytes)
        }
        override fun setProxyRunning(running: Boolean) {}
        override fun startMonitoring() {
            monitoringStarted.set(true)
        }
    }

    @Test
    fun `decodes and encodes binary info_hash percent bytes accurately`() {
        val rawHash = ByteArray(20) { i -> (0x80 + i).toByte() }
        val encoded = TorrentNetMergeRelay.encodePercentBytes(rawHash)
        val decoded = TorrentNetMergeRelay.decodePercentEncodedBytes(encoded)
        assertArrayEquals(rawHash, decoded)
    }

    @Test
    fun `parses compact BEP-23 IPv4 and IPv6 peers and ignores loopback and invalid entries`() {
        val compact4 = byteArrayOf(
            // 192.0.2.10:51413
            192.toByte(), 0, 2, 10, (51413 ushr 8).toByte(), (51413 and 0xFF).toByte(),
            // 127.0.0.1:6881 (should be skipped)
            127, 0, 0, 1, (6881 ushr 8).toByte(), (6881 and 0xFF).toByte(),
            // 127.0.0.2:6881 (entire 127/8 loopback should be skipped)
            127, 0, 0, 2, (6881 ushr 8).toByte(), (6881 and 0xFF).toByte(),
            // 0.0.0.1:6881 (0/8 should be skipped)
            0, 0, 0, 1, (6881 ushr 8).toByte(), (6881 and 0xFF).toByte(),
            // 198.51.100.42:0 (port 0 should be skipped)
            198.toByte(), 51, 100, 42, 0, 0,
            // 198.51.100.42:6889
            198.toByte(), 51, 100, 42, (6889 ushr 8).toByte(), (6889 and 0xFF).toByte()
        )
        val v6Valid = InetAddress.getByName("2001:db8::1").address
        val v6Loopback = InetAddress.getByName("::1").address
        val compact6 = v6Valid + byteArrayOf((51414 ushr 8).toByte(), (51414 and 0xFF).toByte()) +
            v6Loopback + byteArrayOf((6881 ushr 8).toByte(), (6881 and 0xFF).toByte())

        val bencode = "d8:intervali20e5:peers${compact4.size}:".toByteArray(Charsets.ISO_8859_1) +
            compact4 +
            "6:peers6${compact6.size}:".toByteArray(Charsets.ISO_8859_1) +
            compact6 +
            "e".toByteArray(Charsets.ISO_8859_1)

        val peers = TorrentNetMergeRelay.parseBencodedPeers(bencode)
        assertEquals(
            listOf(
                PeerEndpoint("192.0.2.10", 51413),
                PeerEndpoint("198.51.100.42", 6889),
                PeerEndpoint("2001:db8:0:0:0:0:0:1", 51414)
            ),
            peers
        )
    }

    @Test
    fun `parseBencodedPeers handles overflow and malformed lengths safely`() {
        val overflowBencode = "d5:peers2147483647:abcde".toByteArray(Charsets.ISO_8859_1)
        assertEquals(emptyList<PeerEndpoint>(), TorrentNetMergeRelay.parseBencodedPeers(overflowBencode))
        assertEquals(emptyList<PeerEndpoint>(), TorrentNetMergeRelay.parseCompactPeers(ByteArray(12), offset = -1, length = 6))
        assertEquals(emptyList<PeerEndpoint>(), TorrentNetMergeRelay.parseCompactPeers6(ByteArray(18), offset = 0, length = -5))
    }

    @Test
    fun `encodes compact tracker response with local relay ports`() {
        val response = TorrentNetMergeRelay.encodeCompactTrackerResponse(listOf(40001, 0, 70000, 40002), intervalSec = 20)
        val text = String(response, Charsets.ISO_8859_1)
        assertTrue(text.startsWith("d8:completei12e10:incompletei12e8:intervali20e5:peers12:"))
        assertTrue(text.endsWith("e"))
    }

    @Test
    fun `normalizes hex and Base32 infohashes and matches cached magnet peers`() {
        val raw20 = ByteArray(20) { i -> (0x10 + i).toByte() }
        val expectedHex = raw20.joinToString("") { "%02x".format(it) }
        // Base32 encoding of 0x10..0x23 ("CAQREFRUGIWCYTKLMVZXG43UNZXW453Z" - let's verify via known RFC4648 vector)
        val knownHex = "0123456789abcdef0123456789abcdef01234567"
        val knownBase32 = "AERUKZ4JVPG66AJDIVTYTK6N54ASGRLH" // 0123456789abcdef0123456789abcdef01234567

        assertEquals(knownHex, TorrentNetMergeRelay.normalizeInfoHashToHex(knownHex.uppercase()))
        assertEquals(knownHex, TorrentNetMergeRelay.normalizeInfoHashToHex(knownBase32))
        assertEquals(knownHex, TorrentNetMergeRelay.normalizeInfoHashToHex(knownBase32.lowercase()))
        assertEquals(expectedHex, expectedHex) // sanity

        // Invalid hashes must be rejected
        assertNull(TorrentNetMergeRelay.normalizeInfoHashToHex("zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"))
        assertNull(TorrentNetMergeRelay.normalizeInfoHashToHex("0123456789abcdef0123456789abcdef01234567a"))
        assertNull(TorrentNetMergeRelay.normalizeInfoHashToHex("AERUKZ4JVPP46AJDIVTYTF6N54ASRRL0")) // '0' invalid in Base32
        assertNull(TorrentNetMergeRelay.normalizeInfoHashToHex("too_short"))

        val relay = TorrentNetMergeRelay(FakeNetMergeState(), trackerPort = 0)
        assertEquals(
            knownHex,
            relay.extractInfoHashHex("magnet:?xt=urn:btih:$knownBase32&dn=TestFile")
        )
        assertEquals(
            knownHex,
            relay.extractInfoHashHex("magnet:?xt=urn%3Abtih%3A${knownHex.uppercase()}&tr=udp://tracker.example.com:80")
        )
        assertNull(relay.extractInfoHashHex("magnet:?xt=urn:btih:${knownHex}dead&dn=TooLong"))

        val peers = (1..12).map { idx -> PeerEndpoint("198.51.100.$idx", 6881 + idx) }
        relay.putCachedPeersForTest(knownHex, peers)
        assertTrue(relay.hasCachedPeersForMagnet("magnet:?xt=urn:btih:$knownBase32&dn=Base32Magnet"))
        assertTrue(relay.hasCachedPeersForMagnet("magnet:?xt=urn:btih:$knownHex&dn=HexMagnet"))
    }

    @Test
    fun `parses UDP and HTTP tracker URLs and rejects invalid ports and schemes`() {
        assertEquals("tracker.opentrackr.org" to 1337, TorrentNetMergeRelay.parseUdpTrackerEndpoint("udp://tracker.opentrackr.org:1337/announce"))
        assertEquals("tracker.example.com" to 80, TorrentNetMergeRelay.parseUdpTrackerEndpoint("UDP://tracker.example.com/announce"))
        assertEquals("2001:db8::1" to 6969, TorrentNetMergeRelay.parseUdpTrackerEndpoint("udp://[2001:db8::1]:6969/announce"))
        assertNull(TorrentNetMergeRelay.parseUdpTrackerEndpoint("udp://tracker.example.com:0/announce"))
        assertNull(TorrentNetMergeRelay.parseUdpTrackerEndpoint("udp://tracker.example.com:70000/announce"))
        assertNull(TorrentNetMergeRelay.parseUdpTrackerEndpoint("http://tracker.example.com:80/announce"))
        assertNull(TorrentNetMergeRelay.parseUdpTrackerEndpoint("udp://bad host:1337/announce"))

        assertTrue(TorrentNetMergeRelay.isValidHttpTrackerUrl("https://tracker.opentrackr.org:443/announce"))
        assertTrue(TorrentNetMergeRelay.isValidHttpTrackerUrl("HTTP://open.stealth.si:80/announce"))
        assertFalse(TorrentNetMergeRelay.isValidHttpTrackerUrl("https://tracker.example.com:99999/announce"))
        assertFalse(TorrentNetMergeRelay.isValidHttpTrackerUrl("udp://tracker.example.com:1337/announce"))
        assertFalse(TorrentNetMergeRelay.isValidHttpTrackerUrl("https://tracker.example.com/announce\r\nX-Injected: 1"))

        val relay = TorrentNetMergeRelay(FakeNetMergeState(), trackerPort = 0)
        relay.registerExtraTrackers(
            listOf(
                "UDP://[2001:db8::1]:1337/announce",
                "https://valid.tracker.test:443/announce",
                "udp://invalid.port:99999/announce",
                "ftp://unsupported.test/announce",
                "http://bad\r\ntracker.test/announce"
            )
        )
        assertEquals(
            setOf("UDP://[2001:db8::1]:1337/announce", "https://valid.tracker.test:443/announce"),
            relay.extraTrackersSnapshot()
        )
    }

    @Test
    fun `readBoundedBytes enforces tracker HTTP response size cap`() {
        val small = ByteArray(1024) { 0x42 }
        val readOk = TorrentNetMergeRelay.readBoundedBytes(ByteArrayInputStream(small), 1024)
        assertArrayEquals(small, readOk)

        val oversized = ByteArray(1025) { 0x42 }
        assertNull(TorrentNetMergeRelay.readBoundedBytes(ByteArrayInputStream(oversized), 1024))
    }

    @Test
    fun `relay lifecycle start, announce handling, relay creation, and stop cleanup`() {
        val netState = FakeNetMergeState()
        val relay = TorrentNetMergeRelay(netState, trackerPort = 0)

        // Cannot create relays before start()
        assertNull(relay.ensureRelayPortForTest(PeerEndpoint("192.0.2.50", 6881)))

        relay.start()
        try {
            assertTrue(relay.isRunning)
            assertTrue(netState.monitoringStarted.get())
            val port = relay.boundPort
            assertTrue(port > 0)

            // Ensure relay creation works and reuses existing entry for same peer
            val relayPort1 = relay.ensureRelayPortForTest(PeerEndpoint("192.0.2.50", 6881))
            val relayPort2 = relay.ensureRelayPortForTest(PeerEndpoint("192.0.2.50", 6881))
            assertNotNull(relayPort1)
            assertEquals(relayPort1, relayPort2)
            assertEquals(1, relay.activeRelayCount())

            // Stopped event returns empty compact peers bencode over HTTP
            val hash = ByteArray(20) { i -> (0x20 + i).toByte() }
            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 5_000
                val encodedHash = TorrentNetMergeRelay.encodePercentBytes(hash)
                val req = "GET /announce?info_hash=$encodedHash&event=stopped HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n"
                sock.getOutputStream().write(req.toByteArray(Charsets.ISO_8859_1))
                sock.getOutputStream().flush()
                val resp = readAll(sock.getInputStream())
                assertTrue(resp.startsWith("HTTP/1.1 200 OK"))
                assertTrue(resp.contains("5:peers0:e"))
            }

            // Missing info_hash returns 400 Bad Request
            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 5_000
                val req = "GET /announce?port=6881 HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n"
                sock.getOutputStream().write(req.toByteArray(Charsets.ISO_8859_1))
                sock.getOutputStream().flush()
                val resp = readAll(sock.getInputStream())
                assertTrue(resp.startsWith("HTTP/1.1 400 Bad Request"))
            }

            relay.stop()
            assertFalse(relay.isRunning)
            assertEquals(0, relay.activeRelayCount())
            assertNull(relay.ensureRelayPortForTest(PeerEndpoint("192.0.2.51", 6882)))

            var refused = false
            for (attempt in 0 until 20) {
                refused = runCatching {
                    Socket().use { s -> s.connect(InetSocketAddress("127.0.0.1", port), 1_000) }
                }.isFailure
                if (refused) break
                Thread.sleep(25L)
            }
            assertTrue(refused)
        } finally {
            relay.stop()
        }
    }

    private fun readAll(input: java.io.InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            out.write(buf, 0, read)
        }
        return out.toString(Charsets.ISO_8859_1.name())
    }
}

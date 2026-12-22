package com.velocitydm.engine.aria2

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MagnetUtilsTest {

    @Test
    fun `detects magnet URIs and torrent URLs`() {
        assertTrue(MagnetUtils.isMagnetUri("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"))
        assertTrue(MagnetUtils.isMagnetUri("  MAGNET:?xt=urn:btih:abc"))
        assertFalse(MagnetUtils.isMagnetUri("https://example.com/file.mp4"))

        assertTrue(MagnetUtils.isTorrentUrl("https://example.com/ubuntu.torrent?token=1"))
        assertFalse(MagnetUtils.isTorrentUrl("https://example.com/ubuntu.zip"))
    }

    @Test
    fun `extracts decoded display name or hash fallback from magnet URI`() {
        val withDn = "magnet:?xt=urn:btih:0123456789abcdef&dn=Ubuntu+24.04+LTS%20Desktop&tr=udp://tracker.opentrackr.org:1337"
        assertEquals("Ubuntu 24.04 LTS Desktop", MagnetUtils.extractDisplayName(withDn))

        val withoutDn = "magnet:?xt=urn:btih:deadbeef1234567890abcdef"
        assertEquals("torrent_deadbeef1234", MagnetUtils.extractDisplayName(withoutDn))

        val trackers = MagnetUtils.extractTrackers(
            "magnet:?xt=urn:btih:abc&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce&tr=http%3A%2F%2Fnyaa.tracker.wf%3A7777%2Fannounce"
        )
        assertEquals(
            listOf(
                "udp://tracker.opentrackr.org:1337/announce",
                "http://nyaa.tracker.wf:7777/announce"
            ),
            trackers
        )
    }

    @Test
    fun `parses aria2 followedBy metadata and multi-file torrent info`() {
        val json = Json { ignoreUnknownKeys = true }
        val payload = json.parseToJsonElement(
            """
            {
              "gid": "meta1",
              "status": "complete",
              "totalLength": "4096",
              "completedLength": "4096",
              "downloadSpeed": "0",
              "connections": "2",
              "followedBy": ["payload2"],
              "files": [
                {"path": "/staging/[METADATA]ubuntu.iso", "selected": "true"}
              ]
            }
            """.trimIndent()
        ).jsonObject

        val metaStatus = Aria2RpcClient.parseTaskStatus(payload)
        assertEquals("meta1", metaStatus.gid)
        assertEquals(listOf("payload2"), metaStatus.followedBy)
        assertTrue(metaStatus.isMetadataOnly)

        val multiPayload = json.parseToJsonElement(
            """
            {
              "gid": "payload2",
              "status": "active",
              "totalLength": "1048576",
              "completedLength": "524288",
              "downloadSpeed": "65536",
              "connections": "12",
              "numSeeders": "8",
              "bittorrent": {
                "info": { "name": "MyAlbum" }
              },
              "files": [
                {"path": "/staging/MyAlbum/01.flac", "selected": "true"},
                {"path": "/staging/MyAlbum/02.flac", "selected": "true"},
                {"path": "/staging/MyAlbum/cover.jpg", "selected": "false"}
              ]
            }
            """.trimIndent()
        ).jsonObject

        val torrentStatus = Aria2RpcClient.parseTaskStatus(multiPayload)
        assertFalse(torrentStatus.isMetadataOnly)
        assertEquals("MyAlbum", torrentStatus.torrentName)
        assertEquals(8, torrentStatus.numSeeders)
        assertEquals(
            listOf("/staging/MyAlbum/01.flac", "/staging/MyAlbum/02.flac"),
            torrentStatus.filePaths
        )

        val parsedFiles = Aria2RpcClient.parseTorrentFiles(multiPayload["files"]!!.jsonArray)
        assertEquals(3, parsedFiles.size)
        assertEquals(1, parsedFiles[0].index)
        assertTrue(parsedFiles[0].selected)
        assertEquals(3, parsedFiles[2].index)
        assertFalse(parsedFiles[2].selected)
    }

    @Test
    fun `excludes URI fragments from display name, trackers, and infohash`() {
        val magnetWithDnFrag = "magnet:?xt=urn:btih:ABCDEF0123456789ABCDEF0123456789ABCDEF01" +
            "&dn=ArchLinux.iso#frag-ignored"
        val magnetWithTrFrag = "magnet:?xt=urn:btih:ABCDEF0123456789ABCDEF0123456789ABCDEF01" +
            "&tr=udp%3A%2F%2Ftracker.example.com%3A6969%2Fannounce#ignored-frag"
        assertEquals("ArchLinux.iso", MagnetUtils.extractDisplayName(magnetWithDnFrag))
        assertEquals(
            listOf("udp://tracker.example.com:6969/announce"),
            MagnetUtils.extractTrackers(magnetWithTrFrag)
        )
        assertEquals(
            "abcdef0123456789abcdef0123456789abcdef01",
            MagnetUtils.extractInfoHashHex(magnetWithTrFrag)
        )

        val fragOnlyBtih = "magnet:?dn=Test#xt=urn:btih:0123456789abcdef0123456789abcdef01234567"
        assertNull(MagnetUtils.extractInfoHashHex(fragOnlyBtih))
    }

    @Test
    fun `rejects dot-segment path traversal in display names`() {
        val hash = "0123456789abcdef0123456789abcdef01234567"
        val dotDot = "magnet:?xt=urn:btih:$hash&dn=.."
        val singleDot = "magnet:?xt=urn:btih:$hash&dn=."
        val encodedTraversal = "magnet:?xt=urn:btih:$hash&dn=%2e%2e%2F%2e%2e%2Fetc%2Fpasswd"
        val windowsTraversal = "magnet:?xt=urn:btih:$hash&dn=folder%5C..%5Csecret.txt"
        val tripleDots = "magnet:?xt=urn:btih:$hash&dn=..."

        assertEquals("torrent_0123456789ab", MagnetUtils.extractDisplayName(dotDot))
        assertEquals("torrent_0123456789ab", MagnetUtils.extractDisplayName(singleDot))
        assertEquals("torrent_0123456789ab", MagnetUtils.extractDisplayName(encodedTraversal))
        assertEquals("torrent_0123456789ab", MagnetUtils.extractDisplayName(windowsTraversal))
        assertEquals("torrent_0123456789ab", MagnetUtils.extractDisplayName(tripleDots))
    }

    @Test
    fun `normalizes Base32 and uppercase hex infohashes`() {
        // RFC 4648 Base32 test vector for "12345678901234567890" (20 bytes -> 32 Base32 chars)
        val expectedHex = "3132333435363738393031323334353637383930"
        val base32Lower = "magnet:?xt=urn:btih:gezdgnbvgy3tqojqgezdgnbvgy3tqojq"
        val base32Upper = "magnet:?xt.1=urn:btih:GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
        val hexUpper = "magnet:?xt=urn:btih:${expectedHex.uppercase()}"

        assertEquals(expectedHex, MagnetUtils.extractInfoHashHex(base32Lower))
        assertEquals(expectedHex, MagnetUtils.extractInfoHashHex(base32Upper))
        assertEquals(expectedHex, MagnetUtils.extractInfoHashHex(hexUpper))
        assertEquals("torrent_${expectedHex.take(12)}", MagnetUtils.extractDisplayName(base32Upper))

        assertNull(MagnetUtils.extractInfoHashHex("magnet:?xt=urn:btih:not-valid-hash"))
        assertNull(MagnetUtils.extractInfoHashHex("https://example.com/file.torrent"))
    }
}

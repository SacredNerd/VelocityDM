package com.velocitydm.feature.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import kotlin.concurrent.thread

class MediaSnifferTest {

    @Test
    fun `classifies audio video stream and general files`() {
        val mp3 = MediaSniffer.classifyCandidate("https://cdn.example.com/tracks/song.mp3?token=abc")
        assertNotNull(mp3)
        assertEquals(SniffedMediaKind.AUDIO, mp3!!.kind)
        assertEquals("song.mp3", mp3.fileName)

        val flac = MediaSniffer.classifyCandidate("https://cdn.example.com/audio/master.flac")
        assertNotNull(flac)
        assertEquals(SniffedMediaKind.AUDIO, flac!!.kind)

        val mp4 = MediaSniffer.classifyCandidate("HTTPS://cdn.example.com/video/clip.mp4")
        assertNotNull(mp4)
        assertEquals(SniffedMediaKind.VIDEO, mp4!!.kind)

        val m3u8 = MediaSniffer.classifyCandidate("https://cdn.example.com/live/playlist.m3u8")
        assertNotNull(m3u8)
        assertEquals(SniffedMediaKind.STREAM, m3u8!!.kind)

        val zip = MediaSniffer.classifyCandidate("https://cdn.example.com/files/archive.zip")
        assertNotNull(zip)
        assertEquals(SniffedMediaKind.FILE, zip!!.kind)

        val torrent = MediaSniffer.classifyCandidate("https://cdn.example.com/releases/distro.torrent")
        assertNotNull(torrent)
        assertEquals(SniffedMediaKind.FILE, torrent!!.kind)
    }

    @Test
    fun `classifies by mime type including parameters and octet-stream fallback`() {
        val audio = MediaSniffer.classifyCandidate(
            url = "https://cdn.example.com/stream?id=42",
            mimeType = " audio/mpeg ",
            suggestedTitle = "My Track"
        )
        assertNotNull(audio)
        assertEquals(SniffedMediaKind.AUDIO, audio!!.kind)
        assertEquals("My Track.mp3", audio.fileName)

        val pdf = MediaSniffer.classifyCandidate(
            url = "https://cdn.example.com/download?id=99",
            mimeType = "application/pdf; charset=utf-8",
            suggestedTitle = "Manual"
        )
        assertNotNull(pdf)
        assertEquals(SniffedMediaKind.FILE, pdf!!.kind)
        assertEquals("Manual.bin", pdf.fileName)

        val octetWithFormat = MediaSniffer.classifyCandidate(
            url = "https://cdn.example.com/watch.php?format=mp4",
            mimeType = "application/octet-stream",
            suggestedTitle = "Demo Video"
        )
        assertNotNull(octetWithFormat)
        assertEquals(SniffedMediaKind.VIDEO, octetWithFormat!!.kind)
        assertEquals("Demo Video.mp4", octetWithFormat.fileName)
    }

    @Test
    fun `query param detection avoids substring false positives`() {
        assertNull(MediaSniffer.classifyCandidate("https://example.com/page?text=mp3"))
        assertNull(MediaSniffer.classifyCandidate("https://example.com/page?next=mp4"))
        assertNull(MediaSniffer.classifyCandidate("https://example.com/page?host=cdn.mp3.example.com"))
        assertNull(MediaSniffer.classifyCandidate("https://example.com/page?format=mp4_invalid"))

        val validFormat = MediaSniffer.classifyCandidate(
            url = "https://example.com/get?ext=flac#player",
            suggestedTitle = "Lossless"
        )
        assertNotNull(validFormat)
        assertEquals(SniffedMediaKind.AUDIO, validFormat!!.kind)
        assertEquals("Lossless.mp3", validFormat.fileName)

        val validFileQuery = MediaSniffer.classifyCandidate(
            url = "https://example.com/fetch?file=song.mp3#top"
        )
        assertNotNull(validFileQuery)
        assertEquals(SniffedMediaKind.AUDIO, validFileQuery!!.kind)
    }

    @Test
    fun `decodes filenames preserving plus and sanitizes unsafe characters`() {
        val plusSong = MediaSniffer.classifyCandidate("https://cdn.example.com/C%2B%2B%20Lecture%201.mp3")
        assertNotNull(plusSong)
        assertEquals("C++ Lecture 1.mp3", plusSong!!.fileName)

        val traversal = MediaSniffer.classifyCandidate("https://cdn.example.com/files/..%2Fevil.mp4")
        assertNotNull(traversal)
        assertFalse(traversal!!.fileName.contains("/"))
        assertFalse(traversal.fileName.contains("\\"))
    }

    @Test
    fun `skips streaming segment chunks`() {
        assertNull(MediaSniffer.classifyCandidate("https://cdn.example.com/seg-1.ts"))
        assertNull(MediaSniffer.classifyCandidate("https://cdn.example.com/chunk-001.m4s"))
        assertNull(MediaSniffer.classifyCandidate("https://cdn.example.com/sub.vtt"))
    }

    @Test
    fun `skips DRM urls and DRM platform hosts without false positives on English words or license docs`() {
        assertTrue(MediaSniffer.isDrmUrl("https://music.amazon.com/albums/B00123"))
        assertTrue(MediaSniffer.isDrmUrl("https://music.amazon.in/tracks/123"))
        assertTrue(MediaSniffer.isDrmUrl("https://music.amazon.com/my album/track.mp3"))
        assertTrue(MediaSniffer.isDrmUrl("https://open.spotify.com/track/abc"))
        assertTrue(MediaSniffer.isDrmUrl("https://license.example.com/widevine/acquire"))
        assertTrue(MediaSniffer.isDrmUrl("https://cdn.example.com/drm/cenc/stream.mpd"))
        assertTrue(MediaSniffer.isDrmUrl("https://cdn.example.com/api/license?token=abc"))
        assertTrue(MediaSniffer.isDrmUrl("blob:https://example.com/1234-5678"))
        assertTrue(MediaSniffer.isDrmUrl("skd://key-id"))

        // Words containing 'cenc' and static license documents must not trigger DRM false positives
        assertFalse(MediaSniffer.isDrmUrl("https://cdn.example.com/tracks/innocence.mp3"))
        assertFalse(MediaSniffer.isDrmUrl("https://cdn.example.com/tracks/adolescence.mp4"))
        assertFalse(MediaSniffer.isDrmUrl("https://example.com/license.pdf"))
        assertFalse(MediaSniffer.isDrmUrl("https://example.com/licenses/mit.pdf"))

        val innocence = MediaSniffer.classifyCandidate("https://cdn.example.com/tracks/innocence.mp3")
        assertNotNull(innocence)
        assertEquals("innocence.mp3", innocence!!.fileName)

        val licensePdf = MediaSniffer.classifyCandidate("https://example.com/license.pdf")
        assertNotNull(licensePdf)
        assertEquals(SniffedMediaKind.FILE, licensePdf!!.kind)

        assertNull(MediaSniffer.classifyCandidate("https://cdn.example.com/widevine/track.mp4"))
        assertNull(
            MediaSniffer.classifyCandidate(
                url = "https://cdn.example.com/audio/stream.m4a",
                pageUrl = "https://music.amazon.com/home"
            )
        )
    }

    @Test
    fun `skips media streams when active EME DRM is detected on page but allows plain files`() {
        assertNull(
            MediaSniffer.classifyCandidate(
                url = "https://cdn.example.com/audio/track.m4a",
                pageUrl = "https://example.com/player",
                pageHasActiveDrm = true
            )
        )

        val pdf = MediaSniffer.classifyCandidate(
            url = "https://example.com/booklet.pdf",
            pageUrl = "https://example.com/player",
            pageHasActiveDrm = true
        )
        assertNotNull(pdf)
        assertEquals(SniffedMediaKind.FILE, pdf!!.kind)
    }

    @Test
    fun `detects DRM in HLS and DASH manifests`() {
        assertTrue(MediaSniffer.isManifestUrl("https://cdn.example.com/live/master.m3u8?token=1#top"))
        assertTrue(MediaSniffer.isManifestUrl("https://cdn.example.com/live/stream.MPD"))
        assertFalse(MediaSniffer.isManifestUrl("https://cdn.example.com/live/video.mp4"))

        val hlsWidevine = """
            #EXTM3U
            #EXT-X-VERSION:5
            #EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://key",KEYFORMAT="urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed"
            #EXTINF:6.0,
            seg0.m4s
        """.trimIndent()
        assertTrue(MediaSniffer.isDrmManifest(hlsWidevine))

        val hlsClear = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXTINF:6.0,
            seg0.ts
        """.trimIndent()
        assertFalse(MediaSniffer.isDrmManifest(hlsClear))

        val dashDrm = """
            <MPD>
              <Period>
                <AdaptationSet>
                  <ContentProtection schemeIdUri="urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed"/>
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent()
        assertTrue(MediaSniffer.isDrmManifest(dashDrm))
    }

    @Test
    fun `fetchAndCheckManifestDrm fetches manifest over HTTP and checks DRM markers`() {
        val responses = mapOf(
            "/clear.m3u8" to (200 to "#EXTM3U\n#EXTINF:6.0,\nseg0.ts\n"),
            "/drm.m3u8" to (200 to "#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://k\"\n"),
            "/minified.mpd" to (200 to "<MPD><Period><AdaptationSet><ContentProtection value=\"cenc\"/></AdaptationSet></Period></MPD>"),
            "/missing.m3u8" to (404 to "Not Found")
        )
        ServerSocket(0).use { server ->
            val t = thread(isDaemon = true) {
                while (!server.isClosed) {
                    val sock = runCatching { server.accept() }.getOrNull() ?: break
                    sock.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                        val requestLine = reader.readLine() ?: return@use
                        val path = requestLine.split(" ").getOrNull(1) ?: "/"
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val (code, body) = responses[path] ?: (404 to "")
                        val bodyBytes = body.toByteArray(StandardCharsets.UTF_8)
                        val header = "HTTP/1.1 $code OK\r\nContent-Length: ${bodyBytes.size}\r\nConnection: close\r\n\r\n"
                        s.getOutputStream().write(header.toByteArray(StandardCharsets.US_ASCII))
                        s.getOutputStream().write(bodyBytes)
                        s.getOutputStream().flush()
                    }
                }
            }
            val base = "http://127.0.0.1:${server.localPort}"
            assertFalse(MediaSniffer.fetchAndCheckManifestDrm("$base/clear.m3u8"))
            assertTrue(MediaSniffer.fetchAndCheckManifestDrm("$base/drm.m3u8"))
            assertTrue(MediaSniffer.fetchAndCheckManifestDrm("$base/minified.mpd"))
            assertFalse(MediaSniffer.fetchAndCheckManifestDrm("$base/missing.m3u8"))
            server.close()
            t.join(1000)
        }
    }

    @Test
    fun `detects encoded mime query params for direct streams while skipping chunked googlevideo requests`() {
        val directAudio = MediaSniffer.classifyCandidate(
            url = "https://cdn.example.com/playback?itag=140&mime=audio%2Fmp4&clen=12345",
            suggestedTitle = "Album Track"
        )
        assertNotNull(directAudio)
        assertEquals(SniffedMediaKind.AUDIO, directAudio!!.kind)

        val directVideo = MediaSniffer.classifyCandidate(
            url = "https://cdn.example.com/playback?itag=22&mime=video/mp4&clen=99999"
        )
        assertNotNull(directVideo)
        assertEquals(SniffedMediaKind.VIDEO, directVideo!!.kind)

        val chunkedYt = MediaSniffer.classifyCandidate(
            url = "https://rr3---sn-abc.googlevideo.com/videoplayback?itag=251&mime=audio%2Fwebm&range=0-131071"
        )
        assertNull(chunkedYt)
    }
}

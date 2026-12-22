package com.velocitydm.feature.browser

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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

class SiteGrabberTest {

    @Test
    fun `extracts media files folders and skips drm or parent links`() {
        val html = """
            <html><body>
              <a href="../">Parent Directory/</a>
              <a href="Season%201/">Season 1/</a>
              <a href="Season%201/episode01.mkv">Episode 1</a>
              <video src="/trailers/preview.mp4"></video>
              <a href="https://cdn.example.com/audio/ost.flac">OST</a>
              <a href="https://music.amazon.com/tracks/123.mp3">DRM</a>
              <img src="https://files.example.com/covers/poster.jpg" />
            </body></html>
        """.trimIndent()

        val extracted = SiteGrabber.extractFromHtml(
            html = html,
            pageUrl = "https://files.example.com/shows/",
            startRootUrl = "https://files.example.com/shows/"
        )

        assertEquals(listOf("https://files.example.com/shows/Season%201/"), extracted.crawlTargets)
        val names = extracted.mediaItems.map { it.fileName }
        assertTrue("episode01.mkv" in names)
        assertTrue("preview.mp4" in names)
        assertTrue("ost.flac" in names)
        assertTrue("poster.jpg" in names)
        assertTrue(names.none { it.contains("123") })

        val ep1 = extracted.mediaItems.first { it.fileName == "episode01.mkv" }
        assertEquals("Season 1", ep1.folderPath)
        assertEquals(GrabberMediaType.VIDEO, ep1.type)
    }

    @Test
    fun `extracts multiple URL attributes on same tag and handles unencoded spaces`() {
        val html = """
            <html><body>
              <a href="Season 2/episode 01.mp4" data-src="Season 2/thumb 01.jpg">Ep 1</a>
              <a href="https://files.example.com/show/">Sibling Show</a>
              <a href="https://files.example.com/shows/">Parent Shows</a>
              <img src="https://files.example.com/img/pixel.png" />
            </body></html>
        """.trimIndent()

        val extracted = SiteGrabber.extractFromHtml(
            html = html,
            pageUrl = "https://files.example.com/shows/season1/",
            startRootUrl = "https://files.example.com/shows/season1/"
        )

        val names = extracted.mediaItems.map { it.fileName }
        assertTrue("episode 01.mp4" in names)
        assertTrue("thumb 01.jpg" in names)
        assertFalse("pixel.png" in names)
        // Sibling '/show/' is not a parent of '/shows/season1/', while '/shows/' IS a parent
        assertTrue("https://files.example.com/show/" in extracted.crawlTargets)
        assertFalse("https://files.example.com/shows/" in extracted.crawlTargets)
    }

    @Test
    fun `sanitizes path traversal and preserves plus in relative folders and filenames`() {
        val folder = SiteGrabber.computeRelativeFolder(
            startRootUrl = "https://files.example.com/root/",
            fileUrl = "https://files.example.com/root/%2e%2e/C%2B%2B%20Course/lesson+1.mp4"
        )
        assertEquals("C++ Course", folder)

        val grabbed = SiteGrabber.classifyGrabUrl(
            rawUrl = "https://files.example.com/root/C%2B%2B%20Guide%2B2.pdf",
            startRootUrl = "https://files.example.com/root/",
            sourcePageUrl = "https://files.example.com/root/"
        )
        assertNotNull(grabbed)
        assertEquals("C++ Guide+2.pdf", grabbed!!.fileName)

        val scriptGrab = SiteGrabber.classifyGrabUrl(
            rawUrl = "https://files.example.com/download.php?format=mp4",
            startRootUrl = "https://files.example.com/",
            sourcePageUrl = "https://files.example.com/",
            suggestedName = "Lecture 01"
        )
        assertNotNull(scriptGrab)
        assertEquals("Lecture 01.mp4", scriptGrab!!.fileName)

        // Format param false positive check
        assertNull(
            SiteGrabber.classifyGrabUrl(
                rawUrl = "https://files.example.com/watch?next=mp4",
                startRootUrl = "https://files.example.com/",
                sourcePageUrl = "https://files.example.com/"
            )
        )
    }

    @Test
    fun `crawlSite crawls bounded depth skips static domUrls and probes sizes safely`() = runBlocking {
        val server = ServerSocket(0)
        val serverThread = thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                sock.use { s ->
                    val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                    val reqLine = reader.readLine() ?: return@use
                    val parts = reqLine.split(" ")
                    val method = parts.getOrNull(0) ?: "GET"
                    val path = parts.getOrNull(1) ?: "/"
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }

                    val resp: String = when {
                        path == "/root/" -> {
                            val html = """
                                <html><body>
                                  <a href="sub/">Sub</a>
                                  <a href="sub/">Sub Dup</a>
                                  <a href="track.mp3">Track</a>
                                  <a href="range_only.mp4">Range</a>
                                  <a href="bad_206.mp4">Bad206</a>
                                </body></html>
                            """.trimIndent()
                            val bytes = html.toByteArray(StandardCharsets.UTF_8)
                            "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n$html"
                        }
                        path == "/root/sub/" -> {
                            val html = """<html><body><a href="deep.mkv">Deep</a><a href="deeper/">Deeper</a></body></html>"""
                            val bytes = html.toByteArray(StandardCharsets.UTF_8)
                            "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n$html"
                        }
                        path == "/root/sub/deeper/" -> {
                            val html = """<html><body><a href="too_deep.mp4">TooDeep</a></body></html>"""
                            val bytes = html.toByteArray(StandardCharsets.UTF_8)
                            "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n$html"
                        }
                        path == "/root/track.mp3" && method == "HEAD" -> {
                            "HTTP/1.1 200 OK\r\nContent-Length: 4096\r\nConnection: close\r\n\r\n"
                        }
                        path == "/root/range_only.mp4" && method == "HEAD" -> {
                            "HTTP/1.1 405 Method Not Allowed\r\nConnection: close\r\n\r\n"
                        }
                        path == "/root/range_only.mp4" && method == "GET" -> {
                            "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 0-0/98765\r\nContent-Length: 1\r\nConnection: close\r\n\r\nx"
                        }
                        path == "/root/bad_206.mp4" && method == "HEAD" -> {
                            "HTTP/1.1 405 Method Not Allowed\r\nConnection: close\r\n\r\n"
                        }
                        path == "/root/bad_206.mp4" && method == "GET" -> {
                            // 206 without Content-Range must NOT report 1 byte as file size
                            "HTTP/1.1 206 Partial Content\r\nContent-Length: 1\r\nConnection: close\r\n\r\nx"
                        }
                        path == "/root/sub/deep.mkv" && method == "HEAD" -> {
                            "HTTP/1.1 200 OK\r\nContent-Length: 123456\r\nConnection: close\r\n\r\n"
                        }
                        else -> "HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\n"
                    }
                    s.getOutputStream().write(resp.toByteArray(StandardCharsets.UTF_8))
                    s.getOutputStream().flush()
                }
            }
        }

        try {
            val base = "http://127.0.0.1:${server.localPort}/root/"
            val updates = mutableListOf<GrabCrawlProgress>()
            val result = SiteGrabber.crawlSite(
                startUrl = base,
                seedItems = emptyList(),
                domUrls = listOf(
                    "${base}app.js",
                    "${base}styles.css",
                    "${base}logo.svg"
                ),
                maxDepth = 1,
                cookies = null,
                userAgent = "TestAgent",
                maxPages = 10,
                onUpdate = { _, progress -> updates.add(progress) }
            )

            val byName = result.associateBy { it.fileName }
            assertTrue("track.mp3" in byName)
            assertTrue("deep.mkv" in byName)
            assertTrue("range_only.mp4" in byName)
            assertTrue("bad_206.mp4" in byName)
            assertFalse("too_deep.mp4" in byName)

            assertEquals(4096L, byName["track.mp3"]?.sizeBytes)
            assertEquals(98765L, byName["range_only.mp4"]?.sizeBytes)
            assertNull(byName["bad_206.mp4"]?.sizeBytes)
            assertEquals(123456L, byName["deep.mkv"]?.sizeBytes)
            assertEquals("sub", byName["deep.mkv"]?.folderPath)

            assertTrue(updates.isNotEmpty())
            assertFalse(updates.last().isRunning)
            // Only /root/ and /root/sub/ should have been scanned (not app.js/styles.css/logo.svg or duplicate sub/)
            assertEquals(2, updates.last().pagesScanned)
        } finally {
            server.close()
            serverThread.join(1000)
        }
    }

    @Test
    fun `crawlSite supports coroutine cancellation`() = runBlocking {
        var cancelled = false
        val job = launch {
            try {
                cancel()
                SiteGrabber.crawlSite(
                    startUrl = "http://127.0.0.1:1/unreachable/",
                    seedItems = emptyList(),
                    domUrls = emptyList(),
                    maxDepth = 1,
                    cookies = null,
                    userAgent = null,
                    onUpdate = { _, _ -> }
                )
            } catch (_: CancellationException) {
                cancelled = true
            }
        }
        job.join()
        assertTrue(cancelled)
    }

    @Test
    fun `filters by type and size and sorts descending by size`() {
        val items = listOf(
            GrabbedMediaItem("https://a.com/a.mp3", "a.mp3", GrabberMediaType.AUDIO, sizeBytes = 5_000_000L, folderPath = "Audio"),
            GrabbedMediaItem("https://a.com/b.mp4", "b.mp4", GrabberMediaType.VIDEO, sizeBytes = 80_000_000L, folderPath = "Video"),
            GrabbedMediaItem("https://a.com/c.mp4", "c.mp4", GrabberMediaType.VIDEO, sizeBytes = 20_000_000L, folderPath = "Video"),
            GrabbedMediaItem("https://a.com/d.zip", "d.zip", GrabberMediaType.FILE, sizeBytes = 500_000L, folderPath = ""),
            GrabbedMediaItem("https://a.com/e.mp4", "e.mp4", GrabberMediaType.VIDEO, sizeBytes = null, folderPath = "Video")
        )

        val filtered = SiteGrabber.filterAndSortItems(
            items = items,
            typeFilter = GrabberMediaType.VIDEO,
            sizeFilter = GrabberSizeFilter.GT_10MB,
            folderFilter = null,
            searchQuery = "",
            sortField = GrabberSortField.SIZE,
            ascending = false
        )
        assertEquals(listOf("b.mp4", "c.mp4"), filtered.map { it.fileName })

        val folderOnly = SiteGrabber.filterAndSortItems(
            items = items,
            typeFilter = GrabberMediaType.ALL,
            sizeFilter = GrabberSizeFilter.ANY,
            folderFilter = "Audio",
            searchQuery = "a.mp3",
            sortField = GrabberSortField.NAME,
            ascending = true
        )
        assertEquals(listOf("a.mp3"), folderOnly.map { it.fileName })
        assertNull(SiteGrabber.classifyGrabUrl("blob:https://example.com/abc", "https://example.com/", "https://example.com/"))
    }
}

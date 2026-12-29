package com.velocitydm.app

import android.content.Intent
import com.velocitydm.core.storage.model.DownloadSourceType
import com.velocitydm.feature.browser.BrowserDownloadCapture
import com.velocitydm.feature.filemanager.data.FileTypeClassifier
import com.velocitydm.feature.filemanager.model.FileCategory
import com.velocitydm.feature.filemanager.model.ViewerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppRoutingAndClassificationTest {

    @Test
    fun `extractUrlFromSharedText strips trailing punctuation and preserves balanced parens`() {
        assertEquals(
            "https://example.com/file.zip",
            extractUrlFromSharedText("Download this: https://example.com/file.zip.")
        )
        assertEquals(
            "https://example.com/a.mp4",
            extractUrlFromSharedText("Watch <https://example.com/a.mp4>!")
        )
        assertEquals(
            "https://example.com/b.bin",
            extractUrlFromSharedText("(https://example.com/b.bin)")
        )
        assertEquals(
            "https://en.wikipedia.org/wiki/Kotlin_(programming_language)",
            extractUrlFromSharedText("Read https://en.wikipedia.org/wiki/Kotlin_(programming_language), please")
        )
        assertEquals(
            "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Ubuntu",
            extractUrlFromSharedText("Magnet: magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Ubuntu.")
        )
    }

    @Test
    fun `resolveIntentUrl handles EXTRA_URL, ACTION_SEND clip fallback, ACTION_VIEW, and rejects unsupported`() {
        assertEquals(
            "https://example.com/a.zip",
            resolveIntentUrl(
                action = Intent.ACTION_SEND,
                extraUrl = "   ",
                extraText = null,
                clipText = "Link: https://example.com/a.zip",
                dataString = null
            )
        )
        assertEquals(
            "https://example.com/direct.apk",
            resolveIntentUrl(
                action = Intent.ACTION_VIEW,
                extraUrl = " https://example.com/direct.apk ",
                extraText = null,
                clipText = null,
                dataString = "https://other.example.com"
            )
        )
        assertNull(
            resolveIntentUrl(
                action = Intent.ACTION_VIEW,
                extraUrl = null,
                extraText = null,
                clipText = null,
                dataString = "ftp://example.com/file.bin"
            )
        )
        assertNull(
            resolveIntentUrl(
                action = Intent.ACTION_SEND,
                extraUrl = null,
                extraText = "no link here",
                clipText = null,
                dataString = null
            )
        )
    }

    @Test
    fun `interceptor filename sanitization and rename suggestions`() {
        assertEquals("evil.apk", sanitizeInterceptorFileName("../../evil.apk", "download.bin"))
        assertEquals("download.bin", sanitizeInterceptorFileName("..", "download.bin"))
        assertEquals("download.bin", sanitizeInterceptorFileName("...", "download.bin"))
        assertEquals("a_b_c.txt", sanitizeInterceptorFileName("a:b*c.txt", "download.bin"))

        assertEquals("video (1).mp4", suggestRenamedFileName("video.mp4"))
        assertEquals("video (2).mp4", suggestRenamedFileName("video (1).mp4"))
        assertEquals("readme (1)", suggestRenamedFileName("readme"))
    }

    @Test
    fun `looksLikeDirectBinaryUrl and detectStreamableViewerType handle fragments and queries`() {
        assertTrue(looksLikeDirectBinaryUrl("https://cdn.example.com/app.apk#top?v=2"))
        assertFalse(looksLikeDirectBinaryUrl("https://example.com/watch?v=123"))

        assertEquals(
            ViewerType.VIDEO,
            detectStreamableViewerType("https://cdn.example.com/master.m3u8?token=1", "stream", null)
        )
        assertEquals(
            ViewerType.AUDIO,
            detectStreamableViewerType("https://cdn.example.com/stream?id=4", "song.opus", null)
        )
        assertEquals(
            ViewerType.VIDEO,
            detectStreamableViewerType("https://cdn.example.com/file?id=4", "download.bin", "application/vnd.apple.mpegurl")
        )
        assertNull(
            detectStreamableViewerType("magnet:?xt=urn:btih:123", "movie.mp4", "video/mp4")
        )
    }

    @Test
    fun `resolveMainTabIntent routes browser, tabs, direct files, magnets, and web search`() {
        val explicit = resolveMainTabIntent(
            action = Intent.ACTION_VIEW,
            explicitBrowserUrl = "https://example.com/page",
            openTabName = null,
            dataString = null,
            searchQuery = null
        )
        assertEquals(MainIntentRoute.OPEN_BROWSER, explicit.route)
        assertEquals(NavTab.BROWSER, explicit.tab)
        assertEquals("https://example.com/page", explicit.urlOrQuery)

        val tab = resolveMainTabIntent(
            action = null,
            explicitBrowserUrl = null,
            openTabName = "CONTROL",
            dataString = null,
            searchQuery = null
        )
        assertEquals(MainIntentRoute.OPEN_TAB, tab.route)
        assertEquals(NavTab.CONTROL, tab.tab)

        val directZip = resolveMainTabIntent(
            action = Intent.ACTION_VIEW,
            explicitBrowserUrl = null,
            openTabName = null,
            dataString = "https://example.com/archive.zip#frag?dl=1",
            searchQuery = null
        )
        assertEquals(MainIntentRoute.LAUNCH_INTERCEPTOR, directZip.route)

        val webPage = resolveMainTabIntent(
            action = Intent.ACTION_VIEW,
            explicitBrowserUrl = null,
            openTabName = null,
            dataString = "https://youtube.com/watch?v=abc",
            searchQuery = null
        )
        assertEquals(MainIntentRoute.OPEN_BROWSER, webPage.route)

        val search = resolveMainTabIntent(
            action = Intent.ACTION_WEB_SEARCH,
            explicitBrowserUrl = null,
            openTabName = null,
            dataString = "https://duckduckgo.com/?q=kotlin",
            searchQuery = "   "
        )
        assertEquals(MainIntentRoute.OPEN_BROWSER, search.route)
        assertEquals("https://duckduckgo.com/?q=kotlin", search.urlOrQuery)
    }

    @Test
    fun `isLikelyDirectoryUri does not misclassify SAF files under Download Velocity or tree URIs`() {
        // Bug regression: SAF file URI in Downloads/Velocity contains both /tree/ and primary%3adownload%2fvelocity%2f
        val safFileInVelocity =
            "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FVelocity/document/primary%3ADownload%2FVelocity%2Finstaller.msi"
        assertFalse(isLikelyDirectoryUri("installer.msi", safFileInVelocity))
        assertEquals(
            FileVisualKind.GENERIC,
            classifyFileVisualKind("installer.msi", DownloadSourceType.HTTP, safFileInVelocity)
        )

        // SAF file URI in custom SAF folder
        val safFileInCustom =
            "content://com.android.externalstorage.documents/tree/1234-5678%3AMedia/document/1234-5678%3AMedia%2Fdata.json"
        assertFalse(isLikelyDirectoryUri("data.json", safFileInCustom))
        assertEquals(
            FileVisualKind.GENERIC,
            classifyFileVisualKind("data.json", DownloadSourceType.BROWSER, safFileInCustom)
        )

        // Pure SAF tree URI (no /document/) IS a directory
        val pureTree = "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FVelocity"
        assertTrue(isLikelyDirectoryUri("Velocity", pureTree))
        assertEquals(
            FileVisualKind.FOLDER,
            classifyFileVisualKind("Velocity", DownloadSourceType.HTTP, pureTree)
        )

        // Non-SAF folder URI built by StorageExporter.exportMultipleToDestination IS a directory
        val nonSafFolder =
            "content://com.android.externalstorage.documents/document/primary%3ADownload%2FVelocity%2FExtractedPack"
        assertTrue(isLikelyDirectoryUri("ExtractedPack", nonSafFolder))
        assertEquals(
            FileVisualKind.FOLDER,
            classifyFileVisualKind("ExtractedPack", DownloadSourceType.HTTP, nonSafFolder)
        )

        // MediaStore file URI is never a directory even without file extension
        val mediaStoreUri = "content://media/external/downloads/9812"
        assertFalse(isLikelyDirectoryUri("README", mediaStoreUri))
        assertEquals(
            FileVisualKind.GENERIC,
            classifyFileVisualKind("README", DownloadSourceType.HTTP, mediaStoreUri)
        )

        // Extended archive formats
        assertEquals(
            FileVisualKind.ARCHIVE,
            classifyFileVisualKind("bundle.cbz", DownloadSourceType.HTTP, safFileInCustom)
        )
        assertEquals(
            FileVisualKind.TORRENT,
            classifyFileVisualKind("Ubuntu 24.04", DownloadSourceType.TORRENT, nonSafFolder)
        )
    }

    @Test
    fun `buildBatchCapturePlan partitions streams, deduplicates, filters invalid, and preserves auth headers`() {
        val captures = listOf(
            BrowserDownloadCapture(
                url = "https://cdn.example.com/hls/master.m3u8?token=1#top",
                fileName = "../../stream",
                cookies = "sid=abc",
                userAgent = "UA/1",
                referer = "https://example.com/",
                relativeDir = "Movies"
            ),
            BrowserDownloadCapture(
                url = "https://cdn.example.com/hls/master.m3u8?token=1#top",
                fileName = "../../stream",
                cookies = "sid=abc",
                userAgent = "UA/1",
                referer = "https://example.com/",
                relativeDir = "Movies"
            ),
            BrowserDownloadCapture(
                url = "https://cdn.example.com/files/pack.zip#part1",
                fileName = null,
                cookies = "sid=abc",
                userAgent = "UA/1",
                referer = "https://example.com/",
                relativeDir = "Archives"
            ),
            BrowserDownloadCapture(
                url = "https://cdn.example.com/files/pack.zip#part1",
                fileName = null,
                cookies = "sid=abc",
                userAgent = "UA/1",
                referer = "https://example.com/",
                relativeDir = "Archives"
            ),
            BrowserDownloadCapture(
                url = "javascript:void(0)",
                fileName = "bad.js",
                cookies = null,
                userAgent = null,
                referer = null
            )
        )

        val plan = buildBatchCapturePlan(captures)
        assertEquals(1, plan.streamCaptures.size)
        assertEquals(1, plan.normalRequests.size)

        val req = plan.normalRequests[0]
        assertEquals("pack.zip", req.fileName)
        assertEquals("sid=abc", req.cookies)
        assertEquals("UA/1", req.userAgent)
        assertEquals("https://example.com/", req.referer)
        assertEquals("Archives", req.relativeSubdir)

        assertEquals(
            "stream",
            resolveBatchFileName("../../stream", "https://cdn.example.com/master.m3u8", "stream.mp4")
        )
    }

    @Test
    fun `resolveDownloadOpenRoute avoids opening zip folders and binary files in hex`() {
        assertEquals(
            DownloadOpenRoute.EXTERNAL_APP,
            resolveDownloadOpenRoute(FileTypeClassifier.classify("bundle.zip", false), looksLikeDir = false)
        )
        assertEquals(
            DownloadOpenRoute.EXTERNAL_APP,
            resolveDownloadOpenRoute(FileTypeClassifier.classify("distro.torrent", false), looksLikeDir = false)
        )
        assertEquals(
            DownloadOpenRoute.FOLDER,
            resolveDownloadOpenRoute(FileCategory.FOLDER, looksLikeDir = true)
        )
        assertEquals(
            DownloadOpenRoute.FOLDER,
            resolveDownloadOpenRoute(FileTypeClassifier.classify("Movie.2025.1080p", false), looksLikeDir = true)
        )
        assertEquals(
            DownloadOpenRoute.PROBE_TEXT_OR_EXTERNAL,
            resolveDownloadOpenRoute(FileTypeClassifier.classify("report.docx", false), looksLikeDir = false)
        )
        assertEquals(
            DownloadOpenRoute.IN_APP_VIEWER,
            resolveDownloadOpenRoute(FileTypeClassifier.classify("song.mp3", false), looksLikeDir = false)
        )
        assertEquals(
            DownloadOpenRoute.APK_INSTALL,
            resolveDownloadOpenRoute(FileTypeClassifier.classify("app.apk", false), looksLikeDir = false, fileName = "app.apk")
        )
        assertEquals(
            DownloadOpenRoute.IN_APP_VIEWER,
            resolveDownloadOpenRoute(FileTypeClassifier.classify("bundle.apks", false), looksLikeDir = false, fileName = "bundle.apks")
        )
        assertEquals(
            DownloadOpenRoute.IN_APP_VIEWER,
            resolveDownloadOpenRoute(FileTypeClassifier.classify("game.xapk", false), looksLikeDir = false, fileName = "game.xapk")
        )
        assertEquals(
            DownloadOpenRoute.IN_APP_VIEWER,
            resolveDownloadOpenRoute(FileTypeClassifier.classify("doc.pdf", false), looksLikeDir = false)
        )
    }

    @Test
    fun `resolveIntentUrl handles ACTION_PROCESS_TEXT and rejects non-url selections`() {
        assertEquals(
            "https://example.com/archive.zip",
            resolveIntentUrl(
                action = Intent.ACTION_PROCESS_TEXT,
                extraUrl = null,
                extraText = null,
                clipText = null,
                dataString = null,
                processText = "Grab https://example.com/archive.zip."
            )
        )
        assertEquals(
            "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
            resolveIntentUrl(
                action = Intent.ACTION_PROCESS_TEXT,
                extraUrl = null,
                extraText = null,
                clipText = null,
                dataString = null,
                processText = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"
            )
        )
        assertNull(
            resolveIntentUrl(
                action = Intent.ACTION_PROCESS_TEXT,
                extraUrl = null,
                extraText = null,
                clipText = null,
                dataString = null,
                processText = "just some highlighted words"
            )
        )
    }

    @Test
    fun `ClipboardPromptTracker deduplicates timestamps and already handled URLs`() {
        val tracker = ClipboardPromptTracker()
        var clipReads = 0

        // First unseen timestamp extracts normalized URL
        val first = tracker.evaluate(timestamp = 100L) {
            clipReads += 1
            "Check https://cdn.example.com/ubuntu.iso!"
        }
        assertEquals("https://cdn.example.com/ubuntu.iso", first)
        assertEquals(1, clipReads)

        // Same timestamp does not re-read clipboard (prevents Android 12+ paste toast spam)
        val sameTs = tracker.evaluate(timestamp = 100L) {
            clipReads += 1
            "https://cdn.example.com/other.iso"
        }
        assertNull(sameTs)
        assertEquals(1, clipReads)

        // New timestamp with identical URL still suppresses duplicate prompt
        val sameUrl = tracker.evaluate(timestamp = 200L) {
            clipReads += 1
            "https://cdn.example.com/ubuntu.iso"
        }
        assertNull(sameUrl)
        assertEquals(2, clipReads)

        // New timestamp with new URL triggers prompt
        val nextUrl = tracker.evaluate(timestamp = 300L) {
            clipReads += 1
            "https://cdn.example.com/fedora.iso"
        }
        assertEquals("https://cdn.example.com/fedora.iso", nextUrl)
        assertEquals(3, clipReads)
    }

    @Test
    fun `isWebpageErrorMessage matches HTML and webpage failure messages only`() {
        assertTrue(com.velocitydm.engine.aria2.isWebpageErrorMessage("Server returned an HTML page instead of the file — refresh the download link"))
        assertTrue(com.velocitydm.engine.aria2.isWebpageErrorMessage("Unexpected text/html response"))
        assertFalse(com.velocitydm.engine.aria2.isWebpageErrorMessage("HTTP 404 — Not Found"))
        assertFalse(com.velocitydm.engine.aria2.isWebpageErrorMessage(null))
    }

    @Test
    fun `shouldAutoUpdateExistingDownload auto-updates ERROR entries for real files only`() {
        val errEntity = com.velocitydm.core.storage.db.DownloadEntity(
            id = "e1",
            url = "https://example.com/page",
            fileName = "Cosmic.Samson.mkv",
            status = com.velocitydm.core.storage.model.DownloadStatus.ERROR,
            errorMessage = "Server returned an HTML page instead of the file"
        )
        assertTrue(shouldAutoUpdateExistingDownload(errEntity, isWebPageResponse = false))
        assertFalse(shouldAutoUpdateExistingDownload(errEntity, isWebPageResponse = true))

        assertFalse(
            shouldAutoUpdateExistingDownload(
                errEntity.copy(status = com.velocitydm.core.storage.model.DownloadStatus.COMPLETED),
                isWebPageResponse = false
            )
        )
        assertFalse(
            shouldAutoUpdateExistingDownload(
                errEntity.copy(status = com.velocitydm.core.storage.model.DownloadStatus.PAUSED),
                isWebPageResponse = false
            )
        )
    }
}

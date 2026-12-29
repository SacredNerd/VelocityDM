package com.velocitydm.feature.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Calendar
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class BrowserStoresAndHelpersTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `bookmark url normalization rejects blank internal and script schemes`() {
        assertNull(BrowserBookmarksStore.normalizeBookmarkUrl(null))
        assertNull(BrowserBookmarksStore.normalizeBookmarkUrl("   "))
        assertNull(BrowserBookmarksStore.normalizeBookmarkUrl("about:blank"))
        assertNull(BrowserBookmarksStore.normalizeBookmarkUrl("ABOUT:BLANK"))
        assertNull(BrowserBookmarksStore.normalizeBookmarkUrl("velocity://home"))
        assertNull(BrowserBookmarksStore.normalizeBookmarkUrl("VELOCITY://home"))
        assertNull(BrowserBookmarksStore.normalizeBookmarkUrl("javascript:alert(1)"))
        assertNull(BrowserBookmarksStore.normalizeBookmarkUrl("data:text/html,hi"))
        assertNull(BrowserBookmarksStore.normalizeBookmarkUrl("blob:https://example.com/123"))

        assertEquals(
            "https://github.com/trending",
            BrowserBookmarksStore.normalizeBookmarkUrl("  https://github.com/trending  ")
        )
    }

    @Test
    fun `history normalization and upsert deduplicates consecutive visits and caps capacity`() {
        assertNull(BrowserHistoryStore.normalizeHistoryUrl("about:blank"))
        assertNull(BrowserHistoryStore.normalizeHistoryUrl("ABOUT:BLANK"))
        assertNull(BrowserHistoryStore.normalizeHistoryUrl("velocity://home"))
        assertNull(BrowserHistoryStore.normalizeHistoryUrl("javascript:void(0)"))
        assertNull(BrowserHistoryStore.normalizeHistoryUrl("data:text/plain,abc"))
        assertNull(BrowserHistoryStore.normalizeHistoryUrl("blob:https://example.com/x"))
        assertEquals("https://example.com", BrowserHistoryStore.normalizeHistoryUrl(" https://example.com "))

        var nextId = 1
        val genId = { "id-${nextId++}" }

        // First visit
        var entries = BrowserHistoryStore.upsertEntry(
            entries = emptyList(),
            url = "https://a.com",
            title = "https://a.com",
            nowMs = 100L,
            idProvider = genId
        )
        assertEquals(1, entries.size)
        assertEquals("id-1", entries[0].id)

        // Consecutive visit to same URL updates title and timestamp without creating duplicate
        entries = BrowserHistoryStore.upsertEntry(
            entries = entries,
            url = "https://a.com",
            title = "Site A",
            nowMs = 200L,
            idProvider = genId
        )
        assertEquals(1, entries.size)
        assertEquals("Site A", entries[0].title)
        assertEquals(200L, entries[0].visitedAt)

        // Visit different URL then return to A creates new entry
        entries = BrowserHistoryStore.upsertEntry(entries, "https://b.com", "Site B", 300L, genId)
        entries = BrowserHistoryStore.upsertEntry(entries, "https://a.com", "Site A", 400L, genId)
        assertEquals(3, entries.size)
        assertEquals(listOf("https://a.com", "https://b.com", "https://a.com"), entries.map { it.url })

        // Capacity cap at MAX_ENTRIES (500)
        var full = emptyList<BrowserHistoryEntry>()
        for (i in 1..(BrowserHistoryStore.MAX_ENTRIES + 25)) {
            full = BrowserHistoryStore.upsertEntry(full, "https://example.com/$i", "P$i", i.toLong(), genId)
        }
        assertEquals(BrowserHistoryStore.MAX_ENTRIES, full.size)
        assertEquals("https://example.com/${BrowserHistoryStore.MAX_ENTRIES + 25}", full.first().url)
    }

    @Test
    fun `shortcut url normalization and upsert enforces scheme safety dedup and max capacity`() {
        assertNull(BrowserShortcutsStore.normalizeShortcutUrl(null))
        assertNull(BrowserShortcutsStore.normalizeShortcutUrl("   "))
        assertNull(BrowserShortcutsStore.normalizeShortcutUrl("http:missing-slashes"))
        assertNull(BrowserShortcutsStore.normalizeShortcutUrl("javascript:alert(1)"))
        assertNull(BrowserShortcutsStore.normalizeShortcutUrl("data:text/html,x"))
        assertNull(BrowserShortcutsStore.normalizeShortcutUrl("file:///etc/passwd"))
        assertNull(BrowserShortcutsStore.normalizeShortcutUrl("https://"))

        assertEquals("https://github.com", BrowserShortcutsStore.normalizeShortcutUrl("github.com"))
        assertEquals("https://github.com", BrowserShortcutsStore.normalizeShortcutUrl("HTTPS://github.com"))
        assertEquals("http://localhost:8080", BrowserShortcutsStore.normalizeShortcutUrl("HTTP://localhost:8080"))

        var idCounter = 1
        val genId = { "sc-${idCounter++}" }
        var list = BrowserShortcutsStore.upsertShortcut(emptyList(), "GitHub", "https://github.com", genId)
        // Duplicate URL (case-insensitive) updates existing entry instead of duplicating
        list = BrowserShortcutsStore.upsertShortcut(list, "GH", "HTTPS://github.com", genId)
        assertEquals(1, list.size)
        assertEquals("GH", list[0].title)

        // Evicts oldest beyond MAX_SHORTCUTS
        var capped = emptyList<BrowserShortcut>()
        for (i in 1..(BrowserShortcutsStore.MAX_SHORTCUTS + 5)) {
            capped = BrowserShortcutsStore.upsertShortcut(capped, "S$i", "https://s$i.example.com", genId)
        }
        assertEquals(BrowserShortcutsStore.MAX_SHORTCUTS, capped.size)
        assertEquals("https://s6.example.com", capped.first().url)
        assertEquals("https://s${BrowserShortcutsStore.MAX_SHORTCUTS + 5}.example.com", capped.last().url)
    }

    @Test
    fun `normalizeUrl handles home localhost domains schemes and encoded search queries`() {
        assertEquals("velocity://home", normalizeUrl(""))
        assertEquals("velocity://home", normalizeUrl("  VELOCITY://HOME  "))
        assertEquals("http://localhost:8080/api", normalizeUrl("localhost:8080/api"))
        assertEquals("http://127.0.0.1:3000", normalizeUrl("127.0.0.1:3000"))
        assertEquals("https://example.org/path", normalizeUrl("example.org/path"))
        assertEquals("magnet:?xt=urn:btih:abc", normalizeUrl("magnet:?xt=urn:btih:abc"))
        assertEquals(
            "https://www.google.com/search?q=c%2B%2B+%26+rust+%231",
            normalizeUrl("c++ & rust #1")
        )
    }

    @Test
    fun `extractMagnetOrTorrentName decodes sanitizes and handles invalid encoding`() {
        assertEquals(
            "Ubuntu 24.04 ISO",
            extractMagnetOrTorrentName("magnet:?xt=urn:btih:1234&dn=Ubuntu+24.04+ISO&tr=udp://tracker")
        )
        assertEquals(
            "bad_name",
            extractMagnetOrTorrentName("magnet:?dn=bad/name")
        )
        assertNull(extractMagnetOrTorrentName("magnet:?dn=.."))
        assertNull(extractMagnetOrTorrentName("magnet:?xt=urn:btih:1234"))
        // Malformed percent sequence falls back gracefully instead of returning null
        assertEquals(
            "100%legit",
            extractMagnetOrTorrentName("magnet:?dn=100%legit")
        )
    }

    @Test
    fun `buildAddressSuggestions deduplicates ranks and caps at five`() {
        val shortcuts = listOf(
            BrowserShortcut("1", "GitHub", "https://github.com")
        )
        val history = listOf(
            BrowserHistoryEntry("h1", "https://github.com", "GitHub Home", 200L),
            BrowserHistoryEntry("h2", "https://gist.github.com", "Gists", 100L)
        )
        val suggestions = buildAddressSuggestions("git", history, shortcuts)
        assertTrue(suggestions.isNotEmpty())
        assertTrue(suggestions.size <= 5)
        assertEquals("https://github.com", suggestions.first().url)
        assertEquals(1, suggestions.count { it.url == "https://github.com" })
        assertTrue(buildAddressSuggestions("   ", history, shortcuts).isEmpty())
    }

    @Test
    fun `isSocialOrMediaSite matches exact and subdomains without false positives`() {
        assertTrue(isSocialOrMediaSite("https://www.youtube.com/watch?v=123"))
        assertTrue(isSocialOrMediaSite("https://music.youtube.com/playlist?list=1"))
        assertTrue(isSocialOrMediaSite("https://youtu.be/abc"))
        assertTrue(isSocialOrMediaSite("https://x.com/user/status/1"))
        assertFalse(isSocialOrMediaSite("https://notyoutube.com/video"))
        assertFalse(isSocialOrMediaSite("not a url"))
    }

    @Test
    fun `groupHistoryByDate groups today yesterday and older entries`() {
        val now = Calendar.getInstance()
        val todayTs = now.timeInMillis
        val yesterdayTs = todayTs - 86_400_000L
        val olderCal = (now.clone() as Calendar).apply { add(Calendar.YEAR, -1) }
        val olderTs = olderCal.timeInMillis

        val entries = listOf(
            BrowserHistoryEntry("3", "https://old.com", "Old", olderTs),
            BrowserHistoryEntry("1", "https://today.com", "Today", todayTs),
            BrowserHistoryEntry("2", "https://yesterday.com", "Yesterday", yesterdayTs)
        )
        val groups = groupHistoryByDate(entries)
        assertEquals(3, groups.size)
        assertEquals("TODAY", groups[0].label)
        assertEquals("YESTERDAY", groups[1].label)
        assertEquals("https://old.com", groups[2].entries.first().url)
    }

    @Test
    fun `canonicalYouTubeWatchUrl and hasResolvableSocialMediaUrl normalize music youtube tracks and skip browse pages`() {
        assertEquals(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            canonicalYouTubeWatchUrl("https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=RDAMVMdQw4w9WgXcQ")
        )
        assertEquals(
            "https://www.youtube.com/watch?v=abc123XYZ",
            canonicalYouTubeWatchUrl("https://youtu.be/abc123XYZ?si=test")
        )
        assertEquals(
            "https://www.youtube.com/watch?v=shortId99",
            canonicalYouTubeWatchUrl("https://www.youtube.com/shorts/shortId99")
        )
        assertNull(canonicalYouTubeWatchUrl("https://music.youtube.com/"))
        assertNull(canonicalYouTubeWatchUrl("https://music.youtube.com/library"))

        assertFalse(hasResolvableSocialMediaUrl("https://music.youtube.com/"))
        assertFalse(hasResolvableSocialMediaUrl("https://music.youtube.com/explore"))
        assertFalse(hasResolvableSocialMediaUrl("https://music.youtube.com/playlist?list=PL123"))
        assertTrue(hasResolvableSocialMediaUrl("https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=RD1"))
        assertTrue(hasResolvableSocialMediaUrl("https://x.com/user/status/42"))
    }

    @Test
    fun `normalizeUrl respects custom search engine prefix and tab session round-trips`() {
        assertEquals(
            "https://duckduckgo.com/?q=velocity+dm",
            normalizeUrl("velocity dm", "https://duckduckgo.com/?q=")
        )
        assertEquals(
            "https://search.brave.com/search?q=kotlin",
            normalizeUrl("kotlin", "https://search.brave.com/search?q=")
        )

        val encoded = BrowserTabsStore.encodeSession(
            tabs = listOf(
                PersistedBrowserTab("t1", "https://example.com", "Example"),
                PersistedBrowserTab("", "https://invalid.com", "Invalid"),
                PersistedBrowserTab("t2", "velocity://home", "New Tab")
            ),
            activeIndex = 5
        )
        val decoded = BrowserTabsStore.decodeSession(encoded)
        assertEquals(2, decoded?.tabs?.size)
        assertEquals("t1", decoded?.tabs?.get(0)?.id)
        assertEquals(1, decoded?.activeIndex)
        assertNull(BrowserTabsStore.decodeSession("not-json"))
    }

    @Test
    fun `password store encrypts vault on disk and supports origin normalization upsert search and never save`() {
        assertNull(BrowserPasswordStore.normalizeOrigin("about:blank"))
        assertNull(BrowserPasswordStore.normalizeOrigin("velocity://home"))
        assertNull(BrowserPasswordStore.normalizeOrigin("javascript:alert(1)"))
        assertEquals(
            "https://accounts.google.com",
            BrowserPasswordStore.normalizeOrigin("https://accounts.google.com/v3/signin?hl=en#step1")
        )
        assertEquals(
            "http://localhost:8080",
            BrowserPasswordStore.normalizeOrigin("http://localhost:8080/login")
        )
        assertTrue(BrowserPasswordStore.hostsMatch("github.com", "gist.github.com"))
        assertFalse(BrowserPasswordStore.hostsMatch("github.com", "notgithub.com"))

        val aesCipher = object : VaultCipher {
            private val key = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")
            override fun encrypt(plain: ByteArray): ByteArray {
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.ENCRYPT_MODE, key)
                val iv = c.iv
                val enc = c.doFinal(plain)
                return byteArrayOf(iv.size.toByte()) + iv + enc
            }

            override fun decrypt(blob: ByteArray): ByteArray {
                val ivLen = blob[0].toInt() and 0xFF
                val iv = blob.copyOfRange(1, 1 + ivLen)
                val enc = blob.copyOfRange(1 + ivLen, blob.size)
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                return c.doFinal(enc)
            }
        }

        val vaultFile = File(tempFolder.root, "test_vault.enc")
        var clock = 1000L
        var seq = 1
        val store = BrowserPasswordStore(
            vaultFile = vaultFile,
            cipher = aesCipher,
            nowProvider = { clock++ },
            idProvider = { "pw-${seq++}" }
        )

        val saved = store.upsert("https://www.github.com/login", "octocat@example.com", "s3cr3tPass!")
        assertEquals("github.com", saved?.host)
        assertEquals("https://www.github.com", saved?.origin)
        assertTrue(vaultFile.exists())
        // Ciphertext on disk must not leak raw password or username
        val rawText = vaultFile.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(rawText.contains("s3cr3tPass!"))
        assertFalse(rawText.contains("octocat@example.com"))

        // Re-opening store decrypts the vault cleanly
        val reopened = BrowserPasswordStore(
            vaultFile = vaultFile,
            cipher = aesCipher,
            nowProvider = { clock++ },
            idProvider = { "pw-${seq++}" }
        )
        assertEquals(1, reopened.findForUrl("https://gist.github.com/auth").size)
        assertTrue(reopened.hasExactCredential("https://github.com", "OCTOCAT@example.com", "s3cr3tPass!"))

        // Upsert with matching host + username updates password in place
        val updated = reopened.upsert("https://github.com/session", "octocat@example.com", "newPass#2")
        assertEquals(saved?.id, updated?.id)
        assertEquals(1, reopened.getAll().size)
        assertEquals("newPass#2", reopened.getAll().first().password)

        // Never-save host tracking
        reopened.markNeverSave("https://bank.example.org/signin")
        assertTrue(reopened.isNeverSave("https://www.bank.example.org/home"))
        assertEquals(1, reopened.search("octocat").size)

        // Delete & clear all
        reopened.delete(saved!!.id)
        assertTrue(reopened.getAll().isEmpty())
        reopened.clearAll()
        assertFalse(vaultFile.exists())
    }

    @Test
    fun `password js bridge dispatches callbacks without self-recursion`() {
        val events = mutableListOf<String>()
        val bridge = VelocityPasswordJsBridge(
            isDebuggable = false,
            handleCredentialsSubmitted = { u, user, pass -> events.add("sub:$u|$user|$pass") },
            handleCredentialsDraft = { u, user, pass -> events.add("draft:$u|$user|$pass") },
            handleUsernameDraft = { u, user -> events.add("user:$u|$user") },
            handleLoginFormDetected = { u, hu, hp -> events.add("det:$u|$hu|$hp") }
        )
        bridge.onLoginFormDetected("https://graylogix.in/my-account", true, true)
        bridge.onUsernameDraft("https://graylogix.in/my-account", "alice@test.in")
        bridge.onCredentialsDraft("https://graylogix.in/my-account", "alice@test.in", "secret")
        bridge.onCredentialsSubmitted("https://graylogix.in/my-account", "alice@test.in", "secret")

        assertEquals(
            listOf(
                "det:https://graylogix.in/my-account|true|true",
                "user:https://graylogix.in/my-account|alice@test.in",
                "draft:https://graylogix.in/my-account|alice@test.in|secret",
                "sub:https://graylogix.in/my-account|alice@test.in|secret"
            ),
            events
        )
    }
}

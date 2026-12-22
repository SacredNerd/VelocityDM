package com.velocitydm.core.storage.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadAutoSorterTest {

    @Test
    fun classifiesSupportedExtensionsIntoOnlyFiveCategories() {
        assertEquals(AutoSortCategory.MOVIES, DownloadAutoSorter.classify("sample.mkv"))
        assertEquals(AutoSortCategory.MOVIES, DownloadAutoSorter.classify("clip.MP4"))
        assertEquals(AutoSortCategory.MOVIES, DownloadAutoSorter.classify("stream.ts", "video/mp2t"))

        assertEquals(AutoSortCategory.MUSIC, DownloadAutoSorter.classify("song.mp3"))
        assertEquals(AutoSortCategory.MUSIC, DownloadAutoSorter.classify("track.m4a"))
        assertEquals(AutoSortCategory.MUSIC, DownloadAutoSorter.classify("track.lrc"))

        assertEquals(AutoSortCategory.DOCS, DownloadAutoSorter.classify("book.pdf"))
        assertEquals(AutoSortCategory.DOCS, DownloadAutoSorter.classify("notes.txt"))
        assertEquals(AutoSortCategory.DOCS, DownloadAutoSorter.classify("report.docx"))
        assertEquals(AutoSortCategory.DOCS, DownloadAutoSorter.classify("index.ts", "text/plain"))
        assertEquals(AutoSortCategory.DOCS, DownloadAutoSorter.classify("standalone.srt"))

        assertEquals(AutoSortCategory.APPS, DownloadAutoSorter.classify("Velocity.apk"))
        assertEquals(AutoSortCategory.APPS, DownloadAutoSorter.classify("bundle.xapk"))
        assertEquals(AutoSortCategory.APPS, DownloadAutoSorter.classify("installer.exe"))

        assertEquals(AutoSortCategory.MISC, DownloadAutoSorter.classify("archive.zip"))
        assertEquals(AutoSortCategory.MISC, DownloadAutoSorter.classify("photo.jpg"))
        assertEquals(AutoSortCategory.MISC, DownloadAutoSorter.classify("ubuntu.iso"))
        assertEquals(AutoSortCategory.MISC, DownloadAutoSorter.classify("README_NO_EXT"))
    }

    @Test
    fun stripsQueryParametersAndUrlFragmentsDuringExtensionParsing() {
        assertEquals(
            "mp4",
            DownloadAutoSorter.extensionOf("https://cdn.example.com/media/movie.mp4?token=abc.def&dl=1")
        )
        assertEquals(
            "movie",
            DownloadAutoSorter.stemOf("https://cdn.example.com/media/movie.mp4?token=abc.def&dl=1")
        )
        assertEquals(
            AutoSortCategory.MOVIES,
            DownloadAutoSorter.classify("https://cdn.example.com/media/movie.mp4?token=abc.def&dl=1")
        )
        assertEquals("mkv", DownloadAutoSorter.extensionOf("video.mkv#t=10.5"))
        assertEquals("video", DownloadAutoSorter.stemOf("video.mkv#t=10.5"))
        assertEquals("mp3", DownloadAutoSorter.extensionOf("https://host.org/song.mp3?v=2#frag.1"))
    }

    @Test
    fun preservesLocalFilenamesContainingHashBeforeExtension() {
        assertEquals("mp4", DownloadAutoSorter.extensionOf("C# Tutorial.mp4"))
        assertEquals("c# tutorial", DownloadAutoSorter.stemOf("C# Tutorial.mp4"))
        assertEquals(AutoSortCategory.MOVIES, DownloadAutoSorter.classify("C# Tutorial.mp4"))

        assertEquals("mp3", DownloadAutoSorter.extensionOf("Track #1.mp3"))
        assertEquals(AutoSortCategory.MUSIC, DownloadAutoSorter.classify("Track #1.mp3"))
    }

    @Test
    fun handlesMultiDotHiddenNoExtAndWindowsPaths() {
        assertEquals("gz", DownloadAutoSorter.extensionOf("archive.tar.gz"))
        assertEquals("archive.tar", DownloadAutoSorter.stemOf("archive.tar.gz"))

        assertEquals("", DownloadAutoSorter.extensionOf(".gitignore"))
        assertEquals(".gitignore", DownloadAutoSorter.stemOf(".gitignore"))
        assertEquals("", DownloadAutoSorter.extensionOf(".mp4"))
        assertEquals("", DownloadAutoSorter.extensionOf("trailing."))
        assertEquals("", DownloadAutoSorter.extensionOf("   "))

        assertEquals("mp4", DownloadAutoSorter.extensionOf("""C:\Users\Downloads\Clip.MP4"""))
        assertEquals("clip", DownloadAutoSorter.stemOf("""C:\Users\Downloads\Clip.MP4"""))
    }

    @Test
    fun normalizesMimeParametersAndTextScriptsConsistently() {
        assertEquals(
            AutoSortCategory.DOCS,
            DownloadAutoSorter.classify("download", "application/pdf; charset=utf-8")
        )
        assertEquals(
            AutoSortCategory.MOVIES,
            DownloadAutoSorter.classify("stream", "video/mp4; codecs=\"avc1.42E01E\"")
        )
        assertEquals(
            AutoSortCategory.MISC,
            DownloadAutoSorter.classify("main.ts", "application/typescript; charset=utf-8")
        )
        assertFalse(DownloadAutoSorter.isVideoFile("main.ts", "application/typescript; charset=utf-8"))
        assertFalse(DownloadAutoSorter.isVideoFile("index.ts", "text/plain; charset=utf-8"))
        assertTrue(DownloadAutoSorter.isVideoFile("clip.mkv"))
    }

    @Test
    fun keepsCompanionSubtitlesWithMatchingMovie() {
        val stems = setOf(DownloadAutoSorter.stemOf("Vibe.2026.720p.mkv"))
        assertEquals(
            AutoSortCategory.MOVIES,
            DownloadAutoSorter.classify("Vibe.2026.720p.srt", companionVideoStems = stems)
        )
        assertEquals(
            AutoSortCategory.DOCS,
            DownloadAutoSorter.classify("other_subs.srt", companionVideoStems = stems)
        )
    }

    @Test
    fun classifiesMultiFileBatchByDominantNonMiscContent() {
        val movieBatch = listOf(
            "poster.jpg" to 250_000L,
            "readme.txt" to 2_000L,
            "feature_film.mkv" to 1_800_000_000L
        )
        assertEquals(AutoSortCategory.MOVIES, DownloadAutoSorter.classifyBatch(movieBatch))

        val musicBatch = listOf(
            "cover.png" to 500_000L,
            "01_intro.flac" to 28_000_000L,
            "02_main.flac" to 42_000_000L
        )
        assertEquals(AutoSortCategory.MUSIC, DownloadAutoSorter.classifyBatch(musicBatch))

        val miscOnlyBatch = listOf(
            "wallpaper1.png" to 2_000_000L,
            "wallpaper2.png" to 3_000_000L
        )
        assertEquals(AutoSortCategory.MISC, DownloadAutoSorter.classifyBatch(miscOnlyBatch))
    }

    @Test
    fun handlesBatchEdgeCasesEmptyZeroSizesAndLargeValues() {
        assertEquals(AutoSortCategory.MISC, DownloadAutoSorter.classifyBatch(emptyList()))

        val zeroByteTieBreak = listOf(
            "a.mp3" to 0L,
            "b.mp3" to 0L,
            "c.pdf" to 0L
        )
        assertEquals(AutoSortCategory.MUSIC, DownloadAutoSorter.classifyBatch(zeroByteTieBreak))

        val overflowGuardBatch = listOf(
            "huge1.mkv" to Long.MAX_VALUE,
            "huge2.mkv" to Long.MAX_VALUE,
            "small.txt" to 10L
        )
        assertEquals(AutoSortCategory.MOVIES, DownloadAutoSorter.classifyBatch(overflowGuardBatch))
    }

    @Test
    fun exposesExactlyFiveRequestedFolderNames() {
        assertEquals(
            setOf("Movies", "Music", "Docs", "Apps", "Misc"),
            DownloadAutoSorter.folderNames
        )
    }
}

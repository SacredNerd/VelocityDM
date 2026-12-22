package com.velocitydm.feature.filemanager.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsParserTest {

    @Test
    fun parse_stripsUtf8BomFromMetadataAndTimedLines() {
        val raw = "\uFEFF[ti:Sample Title]\n\uFEFF[ar:Velocity Artist]\n\uFEFF[00:02.50]First line\n[00:05.00]Second line"
        val parsed = LyricsParser.parse(raw)!!
        assertTrue(parsed.isSynced)
        assertEquals(2, parsed.lines.size)
        assertEquals("First line", parsed.lines[0].text)
        assertEquals(2500, parsed.lines[0].timeMs)
        assertEquals("Second line", parsed.lines[1].text)
        assertEquals(5000, parsed.lines[1].timeMs)
    }

    @Test
    fun parse_handlesFractionalSecondsVariations() {
        val raw = """
            [00:01]Zero frac
            [00:02.5]One digit frac
            [00:03.05]Two digit leading zero
            [00:04.50]Two digit frac
            [00:05.123]Three digit frac
            [00:06:25]Colon frac
        """.trimIndent()
        val parsed = LyricsParser.parse(raw)!!
        assertTrue(parsed.isSynced)
        assertEquals(listOf(1000, 2500, 3050, 4500, 5123, 6250), parsed.lines.map { it.timeMs })
    }

    @Test
    fun parse_appliesPositiveAndNegativeOffsetAndClampsAtZero() {
        val positiveRaw = """
            [offset:+500]
            [00:01.00]Line A
            [00:02.50]Line B
        """.trimIndent()
        val pos = LyricsParser.parse(positiveRaw)!!
        assertEquals(listOf(1500, 3000), pos.lines.map { it.timeMs })

        val negativeRaw = """
            [offset:-2000]
            [00:01.00]Clamped
            [00:03.50]Shifted
        """.trimIndent()
        val neg = LyricsParser.parse(negativeRaw)!!
        assertEquals(listOf(0, 1500), neg.lines.map { it.timeMs })
    }

    @Test
    fun parse_stripsInlineWordTimestamps_preservingSyllablesAndWords() {
        val raw = """
            [00:10.00]<00:10.00>Hello <00:10.40>world
            [00:12.00]Hel<00:12.20>lo <00:12.50>there
        """.trimIndent()
        val parsed = LyricsParser.parse(raw)!!
        assertEquals(2, parsed.lines.size)
        assertEquals("Hello world", parsed.lines[0].text)
        assertEquals("Hello there", parsed.lines[1].text)
    }

    @Test
    fun parse_sortsUnsortedAndMultiTimestampLines() {
        val raw = """
            [00:30.00]Late line
            [00:05.00][00:20.00]Chorus
            [00:10.00]Early line
        """.trimIndent()
        val parsed = LyricsParser.parse(raw)!!
        assertTrue(parsed.isSynced)
        assertEquals(listOf(5000, 10000, 20000, 30000), parsed.lines.map { it.timeMs })
        assertEquals(listOf("Chorus", "Early line", "Chorus", "Late line"), parsed.lines.map { it.text })
    }

    @Test
    fun parse_ignoresMetadataTagsAndFallsBackToPlainLyrics() {
        val raw = """
            [ti:Plain Song]
            [re-1:Velocity]
            [tool_ver:1.2]
            Verse one line one
            Verse one line two
        """.trimIndent()
        val parsed = LyricsParser.parse(raw)!!
        assertFalse(parsed.isSynced)
        assertEquals(listOf("Verse one line one", "Verse one line two"), parsed.lines.map { it.text })
        assertEquals(-1, LyricsParser.activeLineIndex(parsed, 5000))
    }

    @Test
    fun parse_returnsNullForEmptyOrMetadataOnlyInput() {
        assertNull(LyricsParser.parse("   \n\t  "))
        assertNull(LyricsParser.parse("\uFEFF[ti:Only Meta]\n[ar:No Lyrics]"))
        assertNull(LyricsParser.parse("[00:05.00]   "))
    }

    @Test
    fun activeLineIndex_handlesUnsortedManualLyricsAndDuplicates() {
        val manual = ParsedLyrics(
            lines = listOf(
                LyricLine(20_000, "Twenty"),
                LyricLine(5_000, "Five"),
                LyricLine(10_000, "Ten A"),
                LyricLine(10_000, "Ten B")
            ),
            isSynced = true
        )
        assertEquals(-1, LyricsParser.activeLineIndex(manual, 2_000))
        assertEquals(1, LyricsParser.activeLineIndex(manual, 7_000))
        assertEquals(3, LyricsParser.activeLineIndex(manual, 10_000))
        assertEquals(0, LyricsParser.activeLineIndex(manual, 25_000))
    }
}

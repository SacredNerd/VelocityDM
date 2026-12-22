package com.velocitydm.feature.filemanager.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsRomanizerTest {

    @Test
    fun `needsRomanization detects indic scripts and skips pure latin`() {
        assertFalse(LyricsRomanizer.needsRomanization("Hello world\n[00:12.34] Singing along"))
        assertTrue(LyricsRomanizer.needsRomanization("तुम ही हो"))
        assertTrue(LyricsRomanizer.needsRomanization("ਚੰਨ ਵੇ"))
        assertTrue(LyricsRomanizer.needsRomanization("స్వాగతం కృష్ణ"))
        assertTrue(LyricsRomanizer.needsRomanization("வீழா வீரா"))
        assertTrue(LyricsRomanizer.needsRomanization("കിളിയേ കിളിയേ"))
    }

    @Test
    fun `romanizes hindi devanagari with schwa deletion and nukta`() {
        val result = LyricsRomanizer.romanizeLrcOrText("दिलरुबा दिलनशीन\nबर्बाद ज़िन्दगी")
        assertFalse(LyricsRomanizer.needsRomanization(result))
        assertTrue("Expected dilruba in: $result", result.lowercase().contains("dilruba"))
        assertTrue("Expected zindagi in: $result", result.lowercase().contains("zindagi"))
    }

    @Test
    fun `preserves synced lrc timestamps and metadata tags`() {
        val lrc = """
            [ar:Arijit Singh]
            [ti:बर्बाद]
            [00:15.40]हम तेरे बिन अब रह नहीं सकते
            [00:20.10][01:05.20]तेरे बिना क्या वजूद मेरा
        """.trimIndent()

        val romanized = LyricsRomanizer.romanizeLrcOrText(lrc)
        assertTrue(romanized.contains("[ar:Arijit Singh]"))
        assertTrue(romanized.contains("[00:15.40]"))
        assertTrue(romanized.contains("[00:20.10][01:05.20]"))
        assertFalse(LyricsRomanizer.needsRomanization(romanized))
        assertTrue(romanized.lowercase().contains("tere"))
    }

    @Test
    fun `romanizes gurmukhi telugu tamil and malayalam`() {
        val sample = """
            ਚੰਨ ਮਾਹੀ
            స్వాగతం కృష్ణ
            வீரா வா
            കിളിയേ
        """.trimIndent()

        val out = LyricsRomanizer.romanizeLrcOrText(sample)
        assertFalse("Remaining non-latin in: $out", LyricsRomanizer.needsRomanization(out))
        assertTrue(out.isNotBlank())
    }

    @Test
    fun `romanizeParsedLyrics preserves timestamps and synced flag`() {
        val parsed = ParsedLyrics(
            lines = listOf(
                LyricLine(timeMs = 1500, text = "तुम ही हो"),
                LyricLine(timeMs = 4500, text = "Instrumental")
            ),
            isSynced = true
        )
        val out = LyricsRomanizer.romanizeParsedLyrics(parsed)
        assertEquals(true, out.isSynced)
        assertEquals(2, out.lines.size)
        assertEquals(1500, out.lines[0].timeMs)
        assertEquals("Instrumental", out.lines[1].text)
        assertFalse(LyricsRomanizer.needsRomanization(out.lines[0].text))
    }
}

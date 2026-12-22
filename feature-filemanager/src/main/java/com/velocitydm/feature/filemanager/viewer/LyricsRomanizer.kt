package com.velocitydm.feature.filemanager.viewer

import android.os.Build

/**
 * Transliterates Hindi, Punjabi, Bengali, Gujarati, Odia, Tamil, Telugu, Kannada, Malayalam,
 * and other non-Latin lyrics (e.g. Korean, Japanese, Arabic, Cyrillic) into readable Roman/English script,
 * while preserving LRC timestamps, metadata tags, and existing English text.
 */
object LyricsRomanizer {

    private val TIME_TAG_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val INLINE_WORD_TAG_REGEX = Regex("""<\d{1,3}:\d{2}(?:[.:]\d{1,3})?>""")
    private val META_TAG_REGEX = Regex("""^\s*\[[a-zA-Z0-9_-]+:.*]\s*$""")

    // Unicode Indic blocks are aligned in 128-codepoint grids (0x0900 .. 0x0D7F)
    private data class IndicBlock(val base: Int, val dropSchwa: Boolean, val finalAnusvaraM: Boolean)

    private val INDIC_BLOCKS = listOf(
        IndicBlock(0x0900, dropSchwa = true, finalAnusvaraM = false),  // Devanagari (Hindi/Marathi/Nepali)
        IndicBlock(0x0980, dropSchwa = true, finalAnusvaraM = false),  // Bengali / Assamese
        IndicBlock(0x0A00, dropSchwa = true, finalAnusvaraM = false),  // Gurmukhi (Punjabi)
        IndicBlock(0x0A80, dropSchwa = true, finalAnusvaraM = false),  // Gujarati
        IndicBlock(0x0B00, dropSchwa = true, finalAnusvaraM = false),  // Odia
        IndicBlock(0x0B80, dropSchwa = false, finalAnusvaraM = true),  // Tamil
        IndicBlock(0x0C00, dropSchwa = false, finalAnusvaraM = true),  // Telugu
        IndicBlock(0x0C80, dropSchwa = false, finalAnusvaraM = true),  // Kannada
        IndicBlock(0x0D00, dropSchwa = false, finalAnusvaraM = true)   // Malayalam
    )

    fun needsRomanization(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (!Character.isLetter(cp)) continue
            if (!isLatinCodePoint(cp)) return true
        }
        return false
    }

    fun needsRomanization(parsed: ParsedLyrics): Boolean =
        parsed.lines.any { needsRomanization(it.text) }

    fun romanizeParsedLyrics(parsed: ParsedLyrics): ParsedLyrics =
        parsed.copy(
            lines = parsed.lines.map { line ->
                if (needsRomanization(line.text)) {
                    line.copy(text = romanizeText(line.text))
                } else {
                    line
                }
            }
        )

    fun romanizeLrcOrText(raw: String): String {
        if (!needsRomanization(raw)) return raw
        return raw.lineSequence().joinToString("\n") { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                line
            } else if (META_TAG_REGEX.matches(trimmed)) {
                val colonIdx = line.indexOf(':')
                val closeIdx = line.lastIndexOf(']')
                if (colonIdx > 0 && closeIdx > colonIdx) {
                    val value = line.substring(colonIdx + 1, closeIdx)
                    if (needsRomanization(value)) {
                        line.substring(0, colonIdx + 1) + romanizeText(value) + line.substring(closeIdx)
                    } else {
                        line
                    }
                } else {
                    line
                }
            } else {
                romanizeLinePreservingTags(line)
            }
        }
    }

    private fun romanizeLinePreservingTags(line: String): String {
        val matches = (TIME_TAG_REGEX.findAll(line) + INLINE_WORD_TAG_REGEX.findAll(line))
            .sortedBy { it.range.first }
            .toList()
        if (matches.isEmpty()) return romanizeText(line)

        val sb = StringBuilder(line.length)
        var cursor = 0
        for (m in matches) {
            if (m.range.first > cursor) {
                val segment = line.substring(cursor, m.range.first)
                sb.append(romanizeText(segment))
            }
            sb.append(m.value)
            cursor = m.range.last + 1
        }
        if (cursor < line.length) {
            sb.append(romanizeText(line.substring(cursor)))
        }
        return sb.toString()
    }

    fun romanizeText(input: String): String {
        if (!needsRomanization(input)) return input

        // Pass 1: Transliterate Indic script runs natively with schwa-deletion & phonetic rules
        val indicResolved = transliterateIndicRuns(input)
        if (!needsRomanization(indicResolved)) {
            return capitalizeFirstRoman(indicResolved)
        }

        // Pass 2: Any remaining non-Latin scripts (Arabic/Urdu, Korean, Japanese, Chinese, Cyrillic, Thai...)
        val icuResult = transliterateViaAndroidIcu(indicResolved)
        return capitalizeFirstRoman(icuResult)
    }

    private fun isLatinCodePoint(cp: Int): Boolean {
        // Basic Latin, Latin-1 Supplement, Latin Extended A/B, Latin Extended Additional
        return cp in 0x0000..0x024F || cp in 0x1E00..0x1EFF
    }

    private fun findIndicBlock(cp: Int): IndicBlock? =
        INDIC_BLOCKS.firstOrNull { cp in it.base until (it.base + 0x80) }

    private fun transliterateIndicRuns(text: String): String {
        val sb = StringBuilder(text.length * 2)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val block = findIndicBlock(cp)
            if (block == null) {
                sb.appendCodePoint(cp)
                i += Character.charCount(cp)
            } else {
                val start = i
                i += Character.charCount(cp)
                while (i < text.length) {
                    val nextCp = text.codePointAt(i)
                    val nextBlock = findIndicBlock(nextCp)
                    if (nextBlock != null && nextBlock.base == block.base) {
                        i += Character.charCount(nextCp)
                    } else {
                        break
                    }
                }
                val word = text.substring(start, i)
                sb.append(transliterateIndicWord(word, block))
            }
        }
        return sb.toString()
    }

    private data class IndicSyllable(
        var consonant: String? = null,
        var vowel: String? = null,
        var hasVirama: Boolean = false,
        var isExplicitVowel: Boolean = false,
        var nasal: String? = null,
        var isChandra: Boolean = false,
        var isVisarga: Boolean = false,
        var isAddak: Boolean = false,
        var isFixedChillu: Boolean = false
    )

    private fun transliterateIndicWord(word: String, block: IndicBlock): String {
        val base = block.base
        val syllables = mutableListOf<IndicSyllable>()
        var pendingDouble = false

        var idx = 0
        while (idx < word.length) {
            val cp = word.codePointAt(idx)
            idx += Character.charCount(cp)
            val off = cp - base

            when {
                // Danda / Double Danda
                off == 0x64 -> { syllables.add(IndicSyllable(consonant = ".", isFixedChillu = true)); continue }
                off == 0x65 -> { syllables.add(IndicSyllable(consonant = ".", isFixedChillu = true)); continue }
                // Digits 0..9
                off in 0x66..0x6F -> {
                    syllables.add(IndicSyllable(consonant = ('0' + (off - 0x66)).toString(), isFixedChillu = true))
                    continue
                }
                // Malayalam chillu consonants (0D7A..0D7F) — bare coda consonants with no inherent vowel
                base == 0x0D00 && off in 0x7A..0x7F -> {
                    val ch = when (off) {
                        0x7A, 0x7B -> "n"
                        0x7C -> "r"
                        0x7D, 0x7E -> "l"
                        0x7F -> "k"
                        else -> ""
                    }
                    syllables.add(IndicSyllable(consonant = ch, hasVirama = true, isFixedChillu = true))
                    continue
                }
                // Gurmukhi Addak (0x71): doubles next consonant
                base == 0x0A00 && off == 0x71 -> {
                    pendingDouble = true
                    continue
                }
                // Gurmukhi Tippi (0x70) / Bindi (0x02) / Devanagari Anusvara / Candrabindu
                off == 0x01 || off == 0x02 || (base == 0x0A00 && off == 0x70) -> {
                    val last = syllables.lastOrNull()
                    if (last != null) {
                        last.nasal = if (off == 0x01) "n" else "*"
                        last.isChandra = (off == 0x01)
                    } else {
                        syllables.add(IndicSyllable(consonant = "n", isFixedChillu = true))
                    }
                    continue
                }
                // Visarga
                off == 0x03 -> {
                    val last = syllables.lastOrNull()
                    if (last != null) {
                        last.isVisarga = true
                    } else {
                        syllables.add(IndicSyllable(consonant = "h", isFixedChillu = true))
                    }
                    continue
                }
                // Tamil Aytham (0x0B83)
                base == 0x0B80 && off == 0x03 -> {
                    syllables.add(IndicSyllable(consonant = "h", isFixedChillu = true))
                    continue
                }
                // Nukta (0x3C): modifies preceding consonant
                off == 0x3C -> {
                    val last = syllables.lastOrNull()
                    if (last != null && last.consonant != null) {
                        last.consonant = applyNukta(last.consonant!!)
                    }
                    continue
                }
                // Virama / Halant (0x4D)
                off == 0x4D -> {
                    syllables.lastOrNull()?.let { it.hasVirama = true }
                    continue
                }
                // Independent vowels (0x04..0x14)
                off in 0x04..0x14 -> {
                    val v = independentVowel(off)
                    syllables.add(
                        IndicSyllable(
                            consonant = null,
                            vowel = v,
                            isExplicitVowel = true
                        )
                    )
                    pendingDouble = false
                    continue
                }
                // Dependent vowel matras (0x3E..0x4C, 0x55..0x57, 0x62..0x63)
                off in 0x3E..0x4C || off in 0x55..0x57 -> {
                    val v = dependentVowel(off, block)
                    val last = syllables.lastOrNull()
                    if (last != null && !last.isFixedChillu) {
                        last.vowel = v
                        last.isExplicitVowel = true
                        last.hasVirama = false
                    } else {
                        syllables.add(IndicSyllable(vowel = v, isExplicitVowel = true))
                    }
                    continue
                }
                // Consonants (0x15..0x39, 0x58..0x5F)
                else -> {
                    val cons = mapConsonant(off, base)
                    if (cons != null) {
                        val doubledCons = if (pendingDouble) {
                            pendingDouble = false
                            doubleConsonantPrefix(cons) + cons
                        } else {
                            cons
                        }
                        syllables.add(IndicSyllable(consonant = doubledCons))
                    } else {
                        pendingDouble = false
                    }
                }
            }
        }

        if (syllables.isEmpty()) return ""

        // Special Indo-Aryan ligatures: j + virama + ny -> gy (ज्ञान -> gyaan)
        if (block.dropSchwa) {
            var sIdx = 0
            while (sIdx < syllables.lastIndex) {
                val cur = syllables[sIdx]
                val nxt = syllables[sIdx + 1]
                if (cur.consonant == "j" && cur.hasVirama && nxt.consonant == "ny") {
                    cur.consonant = "gy"
                    cur.hasVirama = nxt.hasVirama
                    cur.vowel = nxt.vowel
                    cur.isExplicitVowel = nxt.isExplicitVowel
                    cur.nasal = nxt.nasal
                    cur.isChandra = nxt.isChandra
                    cur.isVisarga = nxt.isVisarga
                    syllables.removeAt(sIdx + 1)
                    continue
                }
                sIdx++
            }
        }

        // Resolve contextual anusvara '*' -> 'm' before labials (p, ph, b, bh, m) or word-end in Dravidian/Sanskrit
        for (i in syllables.indices) {
            val s = syllables[i]
            if (s.nasal == "*") {
                val nextCons = syllables.getOrNull(i + 1)?.consonant
                s.nasal = when {
                    nextCons != null && (nextCons.startsWith("p") || nextCons.startsWith("b") || nextCons.startsWith("m")) -> "m"
                    i == syllables.lastIndex && block.finalAnusvaraM -> "m"
                    else -> "n"
                }
            }
        }

        // Determine inherent vowel 'a' retention vs schwa deletion
        val out = StringBuilder(syllables.size * 3)
        var prevEndedInVowel = false

        for (i in syllables.indices) {
            val s = syllables[i]
            val isLast = (i == syllables.lastIndex)
            val prev = syllables.getOrNull(i - 1)
            val next = syllables.getOrNull(i + 1)

            if (s.isFixedChillu) {
                out.append(s.consonant.orEmpty())
                s.nasal?.let { out.append(it) }
                prevEndedInVowel = false
                continue
            }

            if (s.consonant == null) {
                val v = s.vowel.orEmpty()
                out.append(v)
                if (s.nasal != null) {
                    out.append(s.nasal)
                    prevEndedInVowel = false
                } else {
                    if (s.isVisarga) out.append("h")
                    prevEndedInVowel = v.isNotEmpty()
                }
                continue
            }

            out.append(s.consonant)

            val resolvedVowel: String = when {
                s.hasVirama -> ""
                s.isExplicitVowel -> {
                    val rawV = s.vowel.orEmpty()
                    // Colloquial Hindi/Indo-Aryan word-final '-aa' and '-ee' shorten to '-a' / '-i'
                    // (e.g. दिलरुबा -> dilruba, ज़िन्दगी -> zindagi) while keeping medial 'aa'/'ee' (barbaad)
                    if (block.dropSchwa && isLast && syllables.size > 1 && s.nasal == null) {
                        when (rawV) {
                            "aa" -> "a"
                            "ee" -> "i"
                            else -> rawV
                        }
                    } else {
                        rawV
                    }
                }
                !block.dropSchwa -> {
                    // Tamil/Telugu/Kannada/Malayalam keep inherent 'a' unless virama is present
                    "a"
                }
                syllables.size == 1 -> {
                    // Single-consonant word keeps 'a' (e.g. न -> na) unless nasalized
                    "a"
                }
                isLast -> {
                    // Word-final inherent 'a' is dropped in Hindi/Punjabi/Bengali/Gujarati/Odia,
                    // UNLESS preceded by a conjunct with y/r/l/v (e.g. इंद्र -> indra, मित्र -> mitra)
                    val prevWasVirama = prev?.hasVirama == true && !prev.isFixedChillu
                    if (prevWasVirama && s.consonant in setOf("r", "y", "l", "v")) "a" else ""
                }
                i == 0 -> {
                    // Word-initial CV keeps its inherent vowel (e.g. कमज़ोर -> ka..., दिल -> di..., अपना -> a...)
                    "a"
                }
                else -> {
                    // Medial syllable schwa deletion: drop 'a' if previous ended in vowel
                    // AND next syllable will carry a vowel (explicit vowel or non-virama non-final)
                    val nextHasGuaranteedVowel = next != null && !next.hasVirama &&
                        (next.isExplicitVowel || !isWordFinalDropCandidate(syllables, i + 1, block))
                    if (prevEndedInVowel && nextHasGuaranteedVowel && s.nasal == null) {
                        ""
                    } else {
                        "a"
                    }
                }
            }

            out.append(resolvedVowel)
            if (s.nasal != null) {
                out.append(s.nasal)
                prevEndedInVowel = false
            } else {
                if (s.isVisarga) out.append("h")
                prevEndedInVowel = resolvedVowel.isNotEmpty()
            }
        }

        return out.toString()
    }

    private fun isWordFinalDropCandidate(
        syllables: List<IndicSyllable>,
        index: Int,
        block: IndicBlock
    ): Boolean {
        if (!block.dropSchwa) return false
        return index == syllables.lastIndex && !syllables[index].isExplicitVowel && !syllables[index].hasVirama
    }

    private fun applyNukta(baseConsonant: String): String = when (baseConsonant) {
        "k" -> "q"
        "kh" -> "kh"
        "g" -> "gh"
        "j" -> "z"
        "d" -> "r"
        "dh" -> "rh"
        "ph" -> "f"
        "y" -> "y"
        else -> baseConsonant
    }

    private fun doubleConsonantPrefix(cons: String): String = when {
        cons.startsWith("chh") -> "ch"
        cons.startsWith("ch") -> "c"
        cons.startsWith("sh") -> "s"
        cons.isNotEmpty() -> cons.first().toString()
        else -> ""
    }

    private fun independentVowel(off: Int): String = when (off) {
        0x04 -> "o"
        0x05 -> "a"
        0x06 -> "aa"
        0x07 -> "i"
        0x08 -> "ee"
        0x09 -> "u"
        0x0A -> "oo"
        0x0B -> "ri"
        0x0C -> "lri"
        0x0D, 0x0E, 0x0F -> "e"
        0x10 -> "ai"
        0x11, 0x12, 0x13 -> "o"
        0x14 -> "au"
        else -> "a"
    }

    private fun dependentVowel(off: Int, block: IndicBlock): String = when (off) {
        0x3E -> "aa"
        0x3F -> "i"
        0x40 -> if (block.dropSchwa) "ee" else "ee"
        0x41 -> "u"
        0x42 -> "oo"
        0x43, 0x44 -> "ri"
        0x45, 0x46, 0x47 -> "e"
        0x48 -> "ai"
        0x49, 0x4A, 0x4B -> "o"
        0x4C -> "au"
        0x55, 0x56, 0x57 -> "ai"
        else -> ""
    }

    private fun mapConsonant(off: Int, base: Int): String? {
        // Gurmukhi pre-nukta additional consonants (0x0A59..0x0A5E)
        if (base == 0x0A00) {
            when (off) {
                0x59 -> return "kh"
                0x5A -> return "gh"
                0x5B -> return "z"
                0x5C -> return "r"
                0x5E -> return "f"
            }
        }
        // Bengali pre-nukta consonants (0x09DC, 0x09DD, 0x09DF, 0x09CE)
        if (base == 0x0980) {
            when (off) {
                0x4E -> return "t" // Khanda Ta
                0x5C -> return "r"
                0x5D -> return "rh"
                0x5F -> return "y"
            }
        }
        // Devanagari nukta precomposed consonants (0x0958..0x095F)
        if (base == 0x0900) {
            when (off) {
                0x58 -> return "q"
                0x59 -> return "kh"
                0x5A -> return "gh"
                0x5B -> return "z"
                0x5C -> return "r"
                0x5D -> return "rh"
                0x5E -> return "f"
                0x5F -> return "y"
            }
        }

        val isTamil = (base == 0x0B80)
        return when (off) {
            0x15 -> "k"
            0x16 -> "kh"
            0x17 -> "g"
            0x18 -> "gh"
            0x19 -> "ng"
            0x1A -> "ch"
            0x1B -> "chh"
            0x1C -> "j"
            0x1D -> "jh"
            0x1E -> "ny"
            0x1F -> "t"
            0x20 -> "th"
            0x21 -> "d"
            0x22 -> "dh"
            0x23 -> "n"
            0x24 -> if (isTamil) "th" else "t"
            0x25 -> "th"
            0x26 -> "d"
            0x27 -> "dh"
            0x28, 0x29 -> "n"
            0x2A -> "p"
            0x2B -> "ph"
            0x2C -> "b"
            0x2D -> "bh"
            0x2E -> "m"
            0x2F -> "y"
            0x30 -> "r"
            0x31 -> "r"
            0x32, 0x33 -> "l"
            0x34 -> if (isTamil || base == 0x0D00) "zh" else "l"
            0x35 -> "v"
            0x36, 0x37 -> "sh"
            0x38 -> "s"
            0x39 -> "h"
            else -> null
        }
    }

    private fun transliterateViaAndroidIcu(text: String): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return text
        return runCatching {
            val transliterator = android.icu.text.Transliterator.getInstance("Any-Latin; Latin-ASCII")
            transliterator.transliterate(text)
        }.getOrDefault(text)
    }

    private fun capitalizeFirstRoman(line: String): String {
        val idx = line.indexOfFirst { it.isLetter() }
        if (idx < 0) return line
        val ch = line[idx]
        return if (ch.isLowerCase()) {
            line.substring(0, idx) + ch.uppercaseChar() + line.substring(idx + 1)
        } else {
            line
        }
    }
}

package com.velocitydm.engine.aria2

import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Helpers for parsing and validating BitTorrent magnet URIs.
 */
object MagnetUtils {

    private val BTIH_REGEX = Regex("""(?:^|[?&])xt(?:\.\d+)?=urn:btih:([A-Za-z0-9=]+)""", RegexOption.IGNORE_CASE)
    private val HEX_40_REGEX = Regex("""^[0-9a-fA-F]{40}$""")
    private val BASE32_32_REGEX = Regex("""^[A-Za-z2-7]{32}$""")
    private val DN_REGEX = Regex("""(?:[?&])dn=([^&#]+)""", RegexOption.IGNORE_CASE)
    private val TR_REGEX = Regex("""(?:[?&])tr(?:\.\d+)?=([^&#]+)""", RegexOption.IGNORE_CASE)
    private val ILLEGAL_NAME_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F\u007F]""")

    fun extractTrackers(magnetUri: String): List<String> {
        if (!isMagnetUri(magnetUri)) return emptyList()
        val clean = magnetUri.substringBefore('#')
        return TR_REGEX.findAll(clean).mapNotNull { match ->
            runCatching {
                URLDecoder.decode(match.groupValues[1], StandardCharsets.UTF_8.name()).trim()
            }.getOrNull()?.takeIf { it.isNotBlank() }
        }.distinct().toList()
    }

    fun isMagnetUri(url: String): Boolean =
        url.trimStart().startsWith("magnet:", ignoreCase = true)

    fun isTorrentUrl(url: String): Boolean {
        val clean = url.trim().lowercase(Locale.US).substringBefore("?").substringBefore("#")
        return clean.endsWith(".torrent")
    }

    /**
     * Extracts and normalizes the BitTorrent v1 infohash (`urn:btih:...`) to 40-char lowercase hex,
     * supporting both 40-char hex and 32-char Base32 encodings while ignoring URI fragments.
     */
    fun extractInfoHashHex(magnetUri: String): String? {
        if (!isMagnetUri(magnetUri)) return null
        val clean = magnetUri.substringBefore('#')
        val raw = BTIH_REGEX.find(clean)?.groupValues?.getOrNull(1)?.trimEnd('=') ?: return null
        return when {
            HEX_40_REGEX.matches(raw) -> raw.lowercase(Locale.US)
            BASE32_32_REGEX.matches(raw) -> decodeBase32ToHex(raw)
            else -> null
        }
    }

    /**
     * Extracts a human-readable display name from a magnet URI's `dn=` parameter,
     * or falls back to a short `btih` hash label if `dn=` is absent or unsafe.
     */
    fun extractDisplayName(magnetUri: String): String? {
        if (!isMagnetUri(magnetUri)) return null
        val clean = magnetUri.substringBefore('#')
        val dnMatch = DN_REGEX.find(clean)
        if (dnMatch != null) {
            val decoded = runCatching {
                URLDecoder.decode(dnMatch.groupValues[1], StandardCharsets.UTF_8.name())
            }.getOrNull()
            val hasDotTraversalSegment = decoded != null && decoded
                .split('/', '\\')
                .any { segment ->
                    val trimmed = segment.trim()
                    trimmed == "." || trimmed == ".."
                }
            if (!hasDotTraversalSegment) {
                val sanitized = decoded
                    ?.replace(ILLEGAL_NAME_CHARS, "_")
                    ?.trim()
                    ?.takeIf { it.isNotBlank() && !it.all { ch -> ch == '.' } }
                if (sanitized != null) return sanitized
            }
        }
        val normalizedHex = extractInfoHashHex(clean)
        if (normalizedHex != null) {
            return "torrent_${normalizedHex.take(12)}"
        }
        val rawBtih = BTIH_REGEX.find(clean)?.groupValues?.getOrNull(1)?.trimEnd('=')
            ?.takeIf { it.isNotBlank() }
        return rawBtih?.take(12)?.let { "torrent_$it" }
    }

    private fun decodeBase32ToHex(base32: String): String? {
        var buffer = 0
        var bitsLeft = 0
        val out = ByteArray(20)
        var outIndex = 0
        for (ch in base32) {
            val value = when (ch) {
                in 'A'..'Z' -> ch - 'A'
                in 'a'..'z' -> ch - 'a'
                in '2'..'7' -> ch - '2' + 26
                else -> return null
            }
            buffer = (buffer shl 5) or value
            bitsLeft += 5
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                if (outIndex >= out.size) return null
                out[outIndex++] = ((buffer shr bitsLeft) and 0xFF).toByte()
            }
        }
        if (outIndex != out.size) return null
        val hexChars = "0123456789abcdef"
        val sb = StringBuilder(40)
        for (b in out) {
            val v = b.toInt() and 0xFF
            sb.append(hexChars[v ushr 4])
            sb.append(hexChars[v and 0x0F])
        }
        return sb.toString()
    }
}

package com.velocitydm.feature.filemanager.viewer

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

data class LyricLine(
    val timeMs: Int?,
    val text: String
)

data class ParsedLyrics(
    val lines: List<LyricLine>,
    val isSynced: Boolean
)

object LyricsParser {

    private val TIME_TAG_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val INLINE_WORD_TAG_REGEX = Regex("""<\d{1,3}:\d{2}(?:[.:]\d{1,3})?>""")
    private val OFFSET_TAG_REGEX = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
    private val META_TAG_REGEX = Regex("""^\[[a-zA-Z0-9_-]+:.*]$""")

    fun parse(raw: String): ParsedLyrics? {
        val text = raw.replace("\uFEFF", "").trim()
        if (text.isEmpty()) return null

        var offsetMs = 0L
        OFFSET_TAG_REGEX.find(text)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
            offsetMs = it
        }

        val timed = mutableListOf<LyricLine>()
        val plain = mutableListOf<LyricLine>()

        for (rawLine in text.lineSequence()) {
            val line = rawLine.replace("\uFEFF", "").trim()
            if (line.isEmpty()) continue
            val matches = TIME_TAG_REGEX.findAll(line).toList()
            if (matches.isNotEmpty()) {
                val lyricText = line
                    .replace(TIME_TAG_REGEX, "")
                    .replace(INLINE_WORD_TAG_REGEX, "")
                    .trim()
                if (lyricText.isEmpty()) continue
                for (m in matches) {
                    val mins = m.groupValues[1].toLongOrNull() ?: continue
                    val secs = m.groupValues[2].toLongOrNull() ?: continue
                    val fracStr = m.groupValues[3]
                    val millis = when (fracStr.length) {
                        0 -> 0L
                        1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                        2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                        else -> fracStr.take(3).toLongOrNull() ?: 0L
                    }
                    val totalMs = (mins * 60_000L + secs * 1_000L + millis + offsetMs)
                        .coerceIn(0L, Int.MAX_VALUE.toLong())
                        .toInt()
                    timed.add(LyricLine(timeMs = totalMs, text = lyricText))
                }
            } else if (!META_TAG_REGEX.matches(line)) {
                plain.add(LyricLine(timeMs = null, text = line))
            }
        }

        return when {
            timed.isNotEmpty() -> ParsedLyrics(
                lines = timed.sortedBy { it.timeMs ?: 0 },
                isSynced = true
            )
            plain.isNotEmpty() -> ParsedLyrics(
                lines = plain,
                isSynced = false
            )
            else -> null
        }
    }

    fun activeLineIndex(lyrics: ParsedLyrics, positionMs: Int): Int {
        if (!lyrics.isSynced || lyrics.lines.isEmpty()) return -1
        var active = -1
        var bestTime = Int.MIN_VALUE
        for (i in lyrics.lines.indices) {
            val t = lyrics.lines[i].timeMs ?: continue
            if (t <= positionMs && t >= bestTime) {
                bestTime = t
                active = i
            }
        }
        return active
    }

    fun findLyricsForItem(context: Context, item: ViewerPayloadItem): ParsedLyrics? {
        val rawBase = item.displayName.substringBeforeLast('.').trim()
        val baseName = rawBase.replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_").trim()
        if (baseName.isEmpty() || baseName == "." || baseName == "..") return null

        // 1. Check sibling .lrc / .txt in the same local directory
        item.localPath?.let { path ->
            val parent = File(path).parentFile
            if (parent != null && parent.exists()) {
                for (ext in listOf("lrc", "txt")) {
                    val candidate = File(parent, "$baseName.$ext")
                    if (candidate.exists() && candidate.isFile && candidate.canRead()) {
                        val parsed = runCatching { parse(candidate.readText()) }.getOrNull()
                        if (parsed != null) return parsed
                    }
                }
            }
        }

        // 2. Check default Download/Velocity folder
        @Suppress("DEPRECATION")
        val velocityDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "Velocity"
        )
        if (velocityDir.exists() && velocityDir.isDirectory) {
            for (ext in listOf("lrc", "txt")) {
                val candidate = File(velocityDir, "$baseName.$ext")
                if (candidate.exists() && candidate.isFile && candidate.canRead()) {
                    val parsed = runCatching { parse(candidate.readText()) }.getOrNull()
                    if (parsed != null) return parsed
                }
            }
        }

        // 3. Query MediaStore.Downloads for <baseName>.lrc (scoped-storage safe)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val lrcName = "$baseName.lrc"
            runCatching {
                context.contentResolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Downloads._ID),
                    "${MediaStore.Downloads.DISPLAY_NAME} = ?",
                    arrayOf(lrcName),
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val id = cursor.getLong(0)
                        val uri: Uri = ContentUris.withAppendedId(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            id
                        )
                        val text = context.contentResolver.openInputStream(uri)
                            ?.bufferedReader()
                            ?.use { it.readText() }
                        if (!text.isNullOrBlank()) {
                            return parse(text)
                        }
                    }
                }
            }
        }

        return null
    }
}

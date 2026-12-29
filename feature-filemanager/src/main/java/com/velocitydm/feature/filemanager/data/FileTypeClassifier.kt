package com.velocitydm.feature.filemanager.data

import android.webkit.MimeTypeMap
import com.velocitydm.feature.filemanager.model.FileCategory
import com.velocitydm.feature.filemanager.model.ViewerType

object FileTypeClassifier {

    private val imageExtensions = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "ico", "svg", "avif"
    )
    private val videoExtensions = setOf(
        "mp4", "mkv", "webm", "avi", "mov", "m4v", "3gp", "ts", "flv", "wmv", "mpg", "mpeg"
    )
    private val audioExtensions = setOf(
        "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "wma", "amr", "mid", "midi"
    )
    private val archiveExtensions = setOf(
        "zip", "cbz", "jar", "tar", "gz", "tgz", "7z", "rar"
    )
    private val apkExtensions = setOf("apk", "apks", "xapk", "apkm")
    private val sqliteExtensions = setOf("db", "sqlite", "sqlite3")
    private val fontExtensions = setOf("ttf", "otf")
    private val markdownExtensions = setOf("md", "markdown")
    private val htmlExtensions = setOf("html", "htm", "xhtml")
    private val codeExtensions = setOf(
        "kt", "kts", "java", "py", "js", "jsx", "mjs", "cjs", "ts", "tsx",
        "json", "xml", "yaml", "yml", "toml", "gradle", "c", "cpp", "cc", "h", "hpp",
        "rs", "go", "rb", "php", "sh", "bash", "zsh", "sql", "css", "scss", "less",
        "swift", "dart", "cs", "lua", "r", "pl", "makefile", "dockerfile"
    )
    private val textExtensions = setOf(
        "txt", "log", "csv", "tsv", "ini", "conf", "cfg", "properties", "env",
        "srt", "ass", "ssa", "vtt", "m3u", "m3u8", "nfo", "gitignore", "license",
        "readme", "bat", "cmd", "ps1", "reg", "plist", "svg"
    )

    private val mimeOverrides = mapOf(
        "mkv" to "video/x-matroska",
        "mp4" to "video/mp4",
        "m4v" to "video/mp4",
        "webm" to "video/webm",
        "avi" to "video/x-msvideo",
        "mov" to "video/quicktime",
        "flv" to "video/x-flv",
        "wmv" to "video/x-ms-wmv",
        "ts" to "video/mp2t",
        "3gp" to "video/3gpp",
        "mp3" to "audio/mpeg",
        "m4a" to "audio/mp4",
        "aac" to "audio/aac",
        "flac" to "audio/flac",
        "opus" to "audio/opus",
        "ogg" to "audio/ogg",
        "wav" to "audio/wav",
        "wma" to "audio/x-ms-wma",
        "zip" to "application/zip",
        "cbz" to "application/zip",
        "jar" to "application/java-archive",
        "tar" to "application/x-tar",
        "gz" to "application/gzip",
        "tgz" to "application/gzip",
        "rar" to "application/vnd.rar",
        "7z" to "application/x-7z-compressed",
        "apk" to "application/vnd.android.package-archive",
        "apks" to "application/vnd.android.package-archive",
        "xapk" to "application/vnd.android.package-archive",
        "apkm" to "application/vnd.android.package-archive",
        "pdf" to "application/pdf",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "png" to "image/png",
        "gif" to "image/gif",
        "webp" to "image/webp",
        "bmp" to "image/bmp",
        "heic" to "image/heic",
        "heif" to "image/heif",
        "svg" to "image/svg+xml",
        "txt" to "text/plain",
        "log" to "text/plain",
        "md" to "text/markdown",
        "json" to "application/json",
        "xml" to "text/xml",
        "html" to "text/html",
        "htm" to "text/html",
        "csv" to "text/csv",
        "srt" to "application/x-subrip",
        "vtt" to "text/vtt",
        "ass" to "text/x-ssa",
        "ssa" to "text/x-ssa",
        "m3u" to "audio/x-mpegurl",
        "m3u8" to "application/vnd.apple.mpegurl",
        "yaml" to "text/yaml",
        "yml" to "text/yaml",
        "toml" to "application/toml",
        "kt" to "text/x-kotlin",
        "kts" to "text/x-kotlin",
        "py" to "text/x-python",
        "js" to "application/javascript",
        "mjs" to "application/javascript",
        "css" to "text/css",
        "ico" to "image/x-icon",
        "avif" to "image/avif",
        "mid" to "audio/midi",
        "midi" to "audio/midi",
        "amr" to "audio/amr",
        "mpg" to "video/mpeg",
        "mpeg" to "video/mpeg",
        "db" to "application/x-sqlite3",
        "sqlite" to "application/x-sqlite3",
        "sqlite3" to "application/x-sqlite3",
        "ttf" to "font/ttf",
        "otf" to "font/otf",
        "torrent" to "application/x-bittorrent"
    )

    fun extensionOf(fileName: String): String {
        val clean = fileName.substringAfterLast('/')
        val dot = clean.lastIndexOf('.')
        if (dot <= 0 || dot == clean.lastIndex) return ""
        return clean.substring(dot + 1).lowercase()
    }

    fun classify(fileName: String, isDirectory: Boolean, mimeHint: String? = null): FileCategory {
        if (isDirectory) return FileCategory.FOLDER
        val ext = extensionOf(fileName)
        val cleanName = fileName.substringAfterLast('/').lowercase()
        val cleanMime = mimeHint?.substringBefore(';')?.trim()?.lowercase()

        return when {
            ext in imageExtensions -> FileCategory.IMAGE
            ext in videoExtensions -> FileCategory.VIDEO
            ext in audioExtensions -> FileCategory.AUDIO
            ext == "pdf" -> FileCategory.PDF
            ext in apkExtensions -> FileCategory.APK
            ext in archiveExtensions -> FileCategory.ARCHIVE
            ext in sqliteExtensions -> FileCategory.SQLITE
            ext in fontExtensions -> FileCategory.FONT
            ext == "torrent" -> FileCategory.TORRENT
            ext in markdownExtensions -> FileCategory.MARKDOWN
            ext in htmlExtensions -> FileCategory.HTML
            ext in codeExtensions -> FileCategory.CODE
            ext in textExtensions || cleanName in setOf("makefile", "dockerfile", "readme", "license") ->
                FileCategory.TEXT
            cleanMime?.startsWith("image/") == true -> FileCategory.IMAGE
            cleanMime?.startsWith("video/") == true -> FileCategory.VIDEO
            cleanMime?.startsWith("audio/") == true -> FileCategory.AUDIO
            cleanMime == "application/pdf" -> FileCategory.PDF
            cleanMime == "application/vnd.android.package-archive" -> FileCategory.APK
            cleanMime == "application/x-bittorrent" -> FileCategory.TORRENT
            cleanMime == "application/zip" -> FileCategory.ARCHIVE
            cleanMime in setOf("application/x-sqlite3", "application/vnd.sqlite3") -> FileCategory.SQLITE
            cleanMime?.startsWith("font/") == true ||
                cleanMime in setOf(
                    "application/font-ttf",
                    "application/font-otf",
                    "application/x-font-ttf",
                    "application/x-font-otf"
                ) -> FileCategory.FONT
            cleanMime in setOf("text/html", "application/xhtml+xml") -> FileCategory.HTML
            cleanMime in setOf("text/markdown", "text/x-markdown") -> FileCategory.MARKDOWN
            cleanMime in setOf(
                "application/json",
                "application/xml",
                "text/xml",
                "application/javascript",
                "application/x-javascript",
                "application/yaml",
                "application/x-yaml",
                "application/toml",
                "application/sql"
            ) -> FileCategory.CODE
            cleanMime in setOf(
                "application/x-subrip",
                "application/ttml+xml",
                "text/vtt"
            ) || cleanMime?.startsWith("text/") == true -> FileCategory.TEXT
            else -> FileCategory.BINARY
        }
    }

    fun isExpandableArchive(fileName: String): Boolean {
        val ext = extensionOf(fileName)
        return ext in setOf("zip", "cbz", "jar", "tar", "gz", "tgz", "7z", "rar")
    }

    fun isZipContainer(fileName: String): Boolean {
        val ext = extensionOf(fileName)
        return ext in setOf("zip", "cbz", "jar")
    }

    fun guessMimeType(fileName: String): String {
        val ext = extensionOf(fileName)
        if (ext.isEmpty()) return "application/octet-stream"
        mimeOverrides[ext]?.let { return it }
        return runCatching { MimeTypeMap.getSingleton()?.getMimeTypeFromExtension(ext) }
            .getOrNull()
            ?: "application/octet-stream"
    }

    fun defaultViewerFor(category: FileCategory): ViewerType = when (category) {
        FileCategory.IMAGE -> ViewerType.IMAGE
        FileCategory.VIDEO -> ViewerType.VIDEO
        FileCategory.AUDIO -> ViewerType.AUDIO
        FileCategory.PDF -> ViewerType.PDF
        FileCategory.TEXT, FileCategory.CODE, FileCategory.MARKDOWN, FileCategory.HTML -> ViewerType.TEXT
        FileCategory.APK -> ViewerType.APK
        FileCategory.SQLITE -> ViewerType.SQLITE
        FileCategory.FONT -> ViewerType.FONT
        FileCategory.FOLDER, FileCategory.ARCHIVE, FileCategory.TORRENT, FileCategory.BINARY -> ViewerType.HEX
    }

    fun resolveExternalViewerType(
        fileName: String,
        mimeHint: String? = null,
        isTextualProbe: () -> Boolean = { false }
    ): ViewerType? {
        return when (classify(fileName, isDirectory = false, mimeHint = mimeHint)) {
            FileCategory.IMAGE -> ViewerType.IMAGE
            FileCategory.VIDEO -> ViewerType.VIDEO
            FileCategory.AUDIO -> ViewerType.AUDIO
            FileCategory.PDF -> ViewerType.PDF
            FileCategory.TEXT, FileCategory.CODE, FileCategory.MARKDOWN, FileCategory.HTML -> ViewerType.TEXT
            FileCategory.SQLITE -> ViewerType.SQLITE
            FileCategory.FONT -> ViewerType.FONT
            FileCategory.BINARY -> if (isTextualProbe()) ViewerType.TEXT else null
            FileCategory.FOLDER, FileCategory.ARCHIVE, FileCategory.TORRENT, FileCategory.APK -> null
        }
    }

    fun looksTextual(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return true
        var controlCount = 0
        val limit = minOf(bytes.size, 4096)
        for (i in 0 until limit) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return false
            if (b < 0x09 || (b in 0x0E..0x1F)) {
                controlCount++
            }
        }
        return controlCount.toFloat() / limit.toFloat() < 0.05f
    }
}

package com.velocitydm.core.storage.export

/**
 * Fixed 5-folder category taxonomy for auto-sorting downloads without folder clutter.
 */
enum class AutoSortCategory(val folderName: String) {
    MOVIES("Movies"),
    MUSIC("Music"),
    DOCS("Docs"),
    APPS("Apps"),
    MISC("Misc")
}

object DownloadAutoSorter {

    val folderNames: Set<String> = AutoSortCategory.entries.mapTo(linkedSetOf()) { it.folderName }

    private val movieExtensions = setOf(
        "mp4", "mkv", "webm", "avi", "mov", "m4v", "3gp", "ts", "flv", "wmv",
        "mpg", "mpeg", "ogv", "vob", "m2ts", "mts", "rmvb", "rm", "divx", "asf", "f4v"
    )

    private val subtitleExtensions = setOf(
        "srt", "ass", "ssa", "vtt", "sub", "idx"
    )

    private val musicExtensions = setOf(
        "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "wma", "amr",
        "mid", "midi", "alac", "aiff", "ape", "mka", "ac3", "dts", "eac3", "weba", "lrc"
    )

    private val docsExtensions = setOf(
        "pdf", "doc", "docx", "odt", "rtf", "txt", "md", "markdown",
        "csv", "tsv", "xls", "xlsx", "ods", "ppt", "pptx", "odp",
        "epub", "mobi", "azw", "azw3", "djvu", "fb2", "cbr", "cbz",
        "pages", "numbers", "key", "log", "json", "xml", "yaml", "yml",
        "html", "htm", "xhtml", "srt", "ass", "ssa", "vtt", "sub"
    )

    private val appsExtensions = setOf(
        "apk", "apks", "xapk", "apkm", "aab",
        "exe", "msi", "dmg", "pkg", "deb", "rpm", "appimage", "ipa", "jar"
    )

    private val trailingFragmentAfterExtRegex = Regex("""(\.[A-Za-z0-9]{1,12})#.*$""")

    private fun cleanFileName(fileName: String): String {
        val trimmed = fileName.trim()
        if (trimmed.isEmpty()) return ""
        val withoutUrlParams = if (trimmed.contains("://")) {
            trimmed.substringBefore('#').substringBefore('?')
        } else {
            trimmed.substringBefore('?')
        }
        val segment = withoutUrlParams
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .trim()
        return trailingFragmentAfterExtRegex.replace(segment, "$1").trim()
    }

    private fun normalizeMime(mimeType: String?): String =
        mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()

    private fun isExplicitTextMime(normalizedMime: String): Boolean =
        normalizedMime.startsWith("text/") ||
            normalizedMime == "application/typescript" ||
            normalizedMime == "application/javascript"

    fun extensionOf(fileName: String): String {
        val clean = cleanFileName(fileName)
        val dot = clean.lastIndexOf('.')
        if (dot <= 0 || dot == clean.lastIndex) return ""
        return clean.substring(dot + 1).lowercase()
    }

    fun stemOf(fileName: String): String {
        val clean = cleanFileName(fileName)
        val dot = clean.lastIndexOf('.')
        return (if (dot > 0) clean.substring(0, dot) else clean).lowercase()
    }

    fun isVideoFile(fileName: String, mimeType: String? = null): Boolean {
        val mime = normalizeMime(mimeType)
        if (mime.startsWith("video/")) return true
        val ext = extensionOf(fileName)
        return ext in movieExtensions && !isExplicitTextMime(mime)
    }

    fun classify(
        fileName: String,
        mimeType: String? = null,
        companionVideoStems: Set<String> = emptySet()
    ): AutoSortCategory {
        val ext = extensionOf(fileName)
        val mime = normalizeMime(mimeType)

        // Explicit text MIME (e.g., .ts script served as text/plain) should not be treated as video
        val explicitTextMime = isExplicitTextMime(mime)

        if (!explicitTextMime && (mime.startsWith("video/") || ext in movieExtensions)) {
            return AutoSortCategory.MOVIES
        }

        if (ext in subtitleExtensions && companionVideoStems.isNotEmpty()) {
            if (stemOf(fileName) in companionVideoStems) {
                return AutoSortCategory.MOVIES
            }
        }

        if (mime.startsWith("audio/") || ext in musicExtensions) {
            return AutoSortCategory.MUSIC
        }

        if (ext in appsExtensions ||
            mime == "application/vnd.android.package-archive" ||
            mime == "application/x-msdownload" ||
            mime == "application/x-debian-package" ||
            mime == "application/vnd.microsoft.portable-executable"
        ) {
            return AutoSortCategory.APPS
        }

        if (ext in docsExtensions ||
            mime.startsWith("text/") ||
            mime == "application/pdf" ||
            mime == "application/msword" ||
            mime == "application/rtf" ||
            mime == "application/epub+zip" ||
            mime == "application/json" ||
            mime.startsWith("application/vnd.openxmlformats-officedocument") ||
            mime.startsWith("application/vnd.ms-")
        ) {
            return AutoSortCategory.DOCS
        }

        return AutoSortCategory.MISC
    }

    /**
     * Picks the primary category for a multi-file batch (e.g. a multi-file torrent)
     * by total file size per category, preferring media/docs/apps over Misc when present.
     */
    fun classifyBatch(fileNamesWithSizes: List<Pair<String, Long>>): AutoSortCategory {
        if (fileNamesWithSizes.isEmpty()) return AutoSortCategory.MISC

        val videoStems = fileNamesWithSizes
            .map { it.first }
            .filter { isVideoFile(it) }
            .mapTo(hashSetOf()) { stemOf(it) }

        val bytesByCategory = LinkedHashMap<AutoSortCategory, Long>()
        val countsByCategory = LinkedHashMap<AutoSortCategory, Int>()
        for ((name, size) in fileNamesWithSizes) {
            val cat = classify(name, companionVideoStems = videoStems)
            val prevBytes = bytesByCategory[cat] ?: 0L
            val safeSize = size.coerceAtLeast(0L)
            bytesByCategory[cat] = if (Long.MAX_VALUE - prevBytes < safeSize) {
                Long.MAX_VALUE
            } else {
                prevBytes + safeSize
            }
            countsByCategory[cat] = (countsByCategory[cat] ?: 0) + 1
        }

        val nonMisc = AutoSortCategory.entries.filter { it != AutoSortCategory.MISC }
        if (nonMisc.any { (bytesByCategory[it] ?: 0L) > 0L }) {
            return nonMisc.maxBy { bytesByCategory[it] ?: 0L }
        }
        if (nonMisc.any { (countsByCategory[it] ?: 0) > 0 }) {
            return nonMisc.maxBy { countsByCategory[it] ?: 0 }
        }
        return AutoSortCategory.MISC
    }
}

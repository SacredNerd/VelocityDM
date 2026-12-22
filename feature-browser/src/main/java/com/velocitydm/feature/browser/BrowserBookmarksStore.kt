package com.velocitydm.feature.browser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class BrowserBookmark(
    val id: String,
    val url: String,
    val title: String,
    val createdAt: Long
)

class BrowserBookmarksStore(context: Context) {

    private val prefs = (context.applicationContext ?: context).getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )
    private val lock = Any()

    fun isBookmarked(url: String?): Boolean {
        val target = normalizeBookmarkUrl(url) ?: return false
        return synchronized(lock) {
            readLocked().any { it.url == target }
        }
    }

    /**
     * Toggles [url] in bookmarks. Returns `true` if added, `false` if removed.
     */
    fun toggleBookmark(url: String, title: String): Boolean {
        val trimmedUrl = normalizeBookmarkUrl(url) ?: return false
        val resolvedTitle = title.trim().ifBlank { trimmedUrl }

        return synchronized(lock) {
            val current = readLocked().toMutableList()
            val existingIdx = current.indexOfFirst { it.url == trimmedUrl }
            if (existingIdx >= 0) {
                current.removeAt(existingIdx)
                writeLocked(current)
                false
            } else {
                current.add(
                    0,
                    BrowserBookmark(
                        id = UUID.randomUUID().toString(),
                        url = trimmedUrl,
                        title = resolvedTitle,
                        createdAt = System.currentTimeMillis()
                    )
                )
                if (current.size > MAX_BOOKMARKS) {
                    current.subList(MAX_BOOKMARKS, current.size).clear()
                }
                writeLocked(current)
                true
            }
        }
    }

    fun getBookmarks(): List<BrowserBookmark> = synchronized(lock) {
        readLocked().sortedByDescending { it.createdAt }
    }

    fun deleteBookmark(id: String) {
        synchronized(lock) {
            writeLocked(readLocked().filterNot { it.id == id })
        }
    }

    private fun readLocked(): List<BrowserBookmark> {
        val raw = prefs.getString(KEY_BOOKMARKS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    val url = obj.optString("url")
                    if (id.isBlank() || url.isBlank() || id == "null" || url == "null") continue
                    val title = if (obj.isNull("title")) url else obj.optString("title").ifBlank { url }
                    add(
                        BrowserBookmark(
                            id = id,
                            url = url,
                            title = title,
                            createdAt = obj.optLong("createdAt", 0L)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeLocked(items: List<BrowserBookmark>) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("url", item.url)
                    put("title", item.title)
                    put("createdAt", item.createdAt)
                }
            )
        }
        prefs.edit().putString(KEY_BOOKMARKS, array.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "velocity_browser_bookmarks"
        private const val KEY_BOOKMARKS = "bookmarks"
        internal const val MAX_BOOKMARKS = 1000

        internal fun normalizeBookmarkUrl(rawUrl: String?): String? {
            val trimmed = rawUrl?.trim() ?: return null
            if (trimmed.isBlank()) return null
            if (trimmed.equals("about:blank", ignoreCase = true) ||
                trimmed.startsWith("velocity://", ignoreCase = true) ||
                trimmed.startsWith("javascript:", ignoreCase = true) ||
                trimmed.startsWith("data:", ignoreCase = true) ||
                trimmed.startsWith("blob:", ignoreCase = true)
            ) {
                return null
            }
            return trimmed
        }
    }
}

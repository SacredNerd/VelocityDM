package com.velocitydm.feature.browser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class BrowserHistoryEntry(
    val id: String,
    val url: String,
    val title: String,
    val visitedAt: Long
)

class BrowserHistoryStore(context: Context) {

    private val prefs = (context.applicationContext ?: context).getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )
    private val lock = Any()

    fun addEntry(url: String, title: String) {
        val trimmedUrl = normalizeHistoryUrl(url) ?: return
        val resolvedTitle = title.trim().ifBlank { trimmedUrl }

        synchronized(lock) {
            val current = readEntriesLocked()
            val updated = upsertEntry(
                entries = current,
                url = trimmedUrl,
                title = resolvedTitle,
                nowMs = System.currentTimeMillis(),
                idProvider = { UUID.randomUUID().toString() }
            )
            writeEntriesLocked(updated)
        }
    }

    fun getEntries(): List<BrowserHistoryEntry> = synchronized(lock) {
        readEntriesLocked().sortedByDescending { it.visitedAt }
    }

    fun deleteEntry(id: String) {
        synchronized(lock) {
            val updated = readEntriesLocked().filterNot { it.id == id }
            writeEntriesLocked(updated)
        }
    }

    fun deleteEntries(ids: Set<String>) {
        if (ids.isEmpty()) return
        synchronized(lock) {
            val updated = readEntriesLocked().filterNot { it.id in ids }
            writeEntriesLocked(updated)
        }
    }

    fun clearSince(sinceEpochMs: Long) {
        synchronized(lock) {
            val updated = readEntriesLocked().filter { it.visitedAt < sinceEpochMs }
            writeEntriesLocked(updated)
        }
    }

    fun clearAll() {
        synchronized(lock) {
            prefs.edit().remove(KEY_HISTORY).apply()
        }
    }

    private fun readEntriesLocked(): List<BrowserHistoryEntry> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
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
                        BrowserHistoryEntry(
                            id = id,
                            url = url,
                            title = title,
                            visitedAt = obj.optLong("visitedAt", 0L)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeEntriesLocked(entries: List<BrowserHistoryEntry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("url", entry.url)
                    put("title", entry.title)
                    put("visitedAt", entry.visitedAt)
                }
            )
        }
        prefs.edit().putString(KEY_HISTORY, array.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "velocity_browser_history"
        private const val KEY_HISTORY = "entries"
        internal const val MAX_ENTRIES = 500

        internal fun normalizeHistoryUrl(rawUrl: String?): String? {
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

        internal fun upsertEntry(
            entries: List<BrowserHistoryEntry>,
            url: String,
            title: String,
            nowMs: Long,
            idProvider: () -> String
        ): List<BrowserHistoryEntry> {
            val mutable = entries.toMutableList()
            val latest = mutable.firstOrNull()
            if (latest != null && latest.url == url) {
                mutable[0] = latest.copy(
                    title = if (title != url || latest.title.isBlank()) title else latest.title,
                    visitedAt = nowMs
                )
            } else {
                mutable.add(
                    0,
                    BrowserHistoryEntry(
                        id = idProvider(),
                        url = url,
                        title = title,
                        visitedAt = nowMs
                    )
                )
            }
            if (mutable.size > MAX_ENTRIES) {
                mutable.subList(MAX_ENTRIES, mutable.size).clear()
            }
            return mutable
        }
    }
}

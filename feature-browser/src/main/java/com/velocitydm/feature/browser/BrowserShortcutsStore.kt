package com.velocitydm.feature.browser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class BrowserShortcut(
    val id: String,
    val title: String,
    val url: String
)

class BrowserShortcutsStore(context: Context) {

    private val prefs = (context.applicationContext ?: context).getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )
    private val lock = Any()

    fun addShortcut(title: String, url: String) {
        val normalizedUrl = normalizeShortcutUrl(url) ?: return
        val resolvedTitle = title.trim().ifBlank { normalizedUrl }

        synchronized(lock) {
            val updated = upsertShortcut(
                existing = readShortcutsLocked(),
                title = resolvedTitle,
                normalizedUrl = normalizedUrl,
                idProvider = { UUID.randomUUID().toString() }
            )
            writeShortcutsLocked(updated)
        }
    }

    fun getShortcuts(): List<BrowserShortcut> = synchronized(lock) {
        readShortcutsLocked()
    }

    fun deleteShortcut(id: String) {
        synchronized(lock) {
            val updated = readShortcutsLocked().filterNot { it.id == id }
            writeShortcutsLocked(updated)
        }
    }

    private fun readShortcutsLocked(): List<BrowserShortcut> {
        val raw = prefs.getString(KEY_SHORTCUTS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    val url = obj.optString("url")
                    if (id.isBlank() || url.isBlank() || id == "null" || url == "null") continue
                    val title = if (obj.isNull("title")) "" else obj.optString("title")
                    add(
                        BrowserShortcut(
                            id = id,
                            title = title.ifBlank { url },
                            url = url
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeShortcutsLocked(shortcuts: List<BrowserShortcut>) {
        val array = JSONArray()
        shortcuts.forEach { shortcut ->
            array.put(
                JSONObject().apply {
                    put("id", shortcut.id)
                    put("title", shortcut.title)
                    put("url", shortcut.url)
                }
            )
        }
        prefs.edit().putString(KEY_SHORTCUTS, array.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "velocity_browser_shortcuts"
        private const val KEY_SHORTCUTS = "shortcuts"
        internal const val MAX_SHORTCUTS = 50
        private val SCHEME_REGEX = Regex("""^([a-zA-Z][a-zA-Z0-9+.-]*):""")

        internal fun normalizeShortcutUrl(raw: String?): String? {
            val rawUrl = raw?.trim() ?: return null
            if (rawUrl.isBlank()) return null
            val scheme = SCHEME_REGEX.find(rawUrl)?.groupValues?.getOrNull(1)?.lowercase()
            return when {
                scheme == null -> "https://$rawUrl"
                rawUrl.startsWith("http://", ignoreCase = true) -> "http://${rawUrl.substring(7)}"
                rawUrl.startsWith("https://", ignoreCase = true) -> "https://${rawUrl.substring(8)}"
                else -> null
            }?.takeIf { it != "http://" && it != "https://" }
        }

        internal fun upsertShortcut(
            existing: List<BrowserShortcut>,
            title: String,
            normalizedUrl: String,
            idProvider: () -> String
        ): List<BrowserShortcut> {
            val mutable = existing.toMutableList()
            val existingIdx = mutable.indexOfFirst { it.url.equals(normalizedUrl, ignoreCase = true) }
            if (existingIdx >= 0) {
                mutable[existingIdx] = mutable[existingIdx].copy(title = title, url = normalizedUrl)
                return mutable
            }
            if (mutable.size >= MAX_SHORTCUTS) {
                mutable.removeAt(0)
            }
            mutable.add(
                BrowserShortcut(
                    id = idProvider(),
                    title = title,
                    url = normalizedUrl
                )
            )
            return mutable
        }
    }
}

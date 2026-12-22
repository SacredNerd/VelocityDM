package com.velocitydm.feature.browser

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class PersistedBrowserTab(
    val id: String,
    val url: String,
    val title: String
)

@Serializable
data class PersistedTabSession(
    val tabs: List<PersistedBrowserTab>,
    val activeIndex: Int = 0
)

/**
 * Persists normal (non-incognito) browser tabs across app restarts.
 */
class BrowserTabsStore(context: Context) {

    private val prefs = (context.applicationContext ?: context).getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )
    private val lock = Any()

    fun load(): PersistedTabSession? = synchronized(lock) {
        decodeSession(prefs.getString(KEY_SESSION, null))
    }

    fun save(tabs: List<PersistedBrowserTab>, activeIndex: Int) {
        synchronized(lock) {
            val encoded = encodeSession(tabs, activeIndex)
            prefs.edit().putString(KEY_SESSION, encoded).apply()
        }
    }

    companion object {
        private const val PREFS_NAME = "velocity_browser_tabs"
        private const val KEY_SESSION = "tab_session_v1"
        internal const val MAX_PERSISTED_TABS = 30
        private val json = Json { ignoreUnknownKeys = true }

        internal fun encodeSession(tabs: List<PersistedBrowserTab>, activeIndex: Int): String {
            val sanitized = tabs
                .filter { it.id.isNotBlank() && it.url.isNotBlank() }
                .take(MAX_PERSISTED_TABS)
            val clampedIdx = if (sanitized.isEmpty()) 0 else activeIndex.coerceIn(0, sanitized.lastIndex)
            return json.encodeToString(PersistedTabSession(tabs = sanitized, activeIndex = clampedIdx))
        }

        internal fun decodeSession(raw: String?): PersistedTabSession? {
            if (raw.isNullOrBlank()) return null
            val decoded = runCatching { json.decodeFromString<PersistedTabSession>(raw) }.getOrNull()
                ?: return null
            val sanitized = decoded.tabs
                .filter { it.id.isNotBlank() && it.url.isNotBlank() }
                .take(MAX_PERSISTED_TABS)
            if (sanitized.isEmpty()) return null
            return PersistedTabSession(
                tabs = sanitized,
                activeIndex = decoded.activeIndex.coerceIn(0, sanitized.lastIndex)
            )
        }
    }
}

package com.velocitydm.feature.filemanager.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class PinnedFolder(
    val path: String,
    val label: String
)

/**
 * Lightweight SharedPreferences store for pinned/favorite File Manager folders.
 */
class PinnedFoldersStore(context: Context) {

    private val prefs = (context.applicationContext ?: context).getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )
    private val lock = Any()

    fun getPinned(): List<PinnedFolder> = synchronized(lock) {
        decode(prefs.getString(KEY_PINNED, null))
    }

    fun isPinned(path: String): Boolean = synchronized(lock) {
        getPinned().any { it.path == path }
    }

    fun togglePin(path: String, label: String): Boolean = synchronized(lock) {
        val current = getPinned().toMutableList()
        val existingIdx = current.indexOfFirst { it.path == path }
        val pinnedNow = if (existingIdx >= 0) {
            current.removeAt(existingIdx)
            false
        } else {
            current.add(PinnedFolder(path = path, label = label.ifBlank { path.substringAfterLast('/') }))
            true
        }
        prefs.edit().putString(KEY_PINNED, encode(current)).apply()
        pinnedNow
    }

    companion object {
        private const val PREFS_NAME = "velocity_fm_pinned_folders"
        private const val KEY_PINNED = "pinned_v1"
        private val json = Json { ignoreUnknownKeys = true }

        internal fun encode(items: List<PinnedFolder>): String = json.encodeToString(items)
        internal fun decode(raw: String?): List<PinnedFolder> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching { json.decodeFromString<List<PinnedFolder>>(raw) }.getOrDefault(emptyList())
        }
    }
}

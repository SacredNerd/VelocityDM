package com.velocitydm.feature.filemanager.viewer

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

internal data class SavedVideoState(
    val positionMs: Long = 0L,
    val speed: Float = 1f,
    val subtitlesVisible: Boolean = true,
    val isMuted: Boolean = false
)

/**
 * Persists per-video playback position and global video player preferences
 * (playback speed, subtitles visibility, mute) in SharedPreferences.
 */
internal object VideoPlaybackPrefs {
    private const val PREFS_NAME = "velocity_video_playback"
    private const val KEY_POSITIONS = "video_positions_json"
    private const val KEY_SPEED = "video_speed"
    private const val KEY_SUBTITLES_VISIBLE = "video_subtitles_visible"
    private const val KEY_MUTED = "video_muted"
    private const val MAX_TRACKED_VIDEOS = 200

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun videoKey(localPath: String?, contentUri: String?): String? =
        localPath?.takeIf { it.isNotBlank() } ?: contentUri?.takeIf { it.isNotBlank() }

    fun loadState(context: Context, key: String?): SavedVideoState {
        val p = prefs(context)
        val pos = if (key != null) {
            runCatching {
                val json = JSONObject(p.getString(KEY_POSITIONS, "{}") ?: "{}")
                json.optLong(key, 0L).coerceAtLeast(0L)
            }.getOrDefault(0L)
        } else {
            0L
        }
        return SavedVideoState(
            positionMs = pos,
            speed = p.getFloat(KEY_SPEED, 1f).coerceIn(0.25f, 3f),
            subtitlesVisible = p.getBoolean(KEY_SUBTITLES_VISIBLE, true),
            isMuted = p.getBoolean(KEY_MUTED, false)
        )
    }

    fun savePosition(context: Context, key: String?, positionMs: Long, durationMs: Long) {
        if (key == null) return
        // If within 5 seconds of the end (for videos > 15s), reset saved position so next open starts fresh
        val effectivePos = if (durationMs > 15_000L && positionMs >= durationMs - 5_000L) {
            0L
        } else {
            positionMs.coerceAtLeast(0L)
        }
        runCatching {
            val p = prefs(context)
            val json = JSONObject(p.getString(KEY_POSITIONS, "{}") ?: "{}")
            if (effectivePos <= 2_000L) {
                json.remove(key)
            } else {
                json.put(key, effectivePos)
                while (json.length() > MAX_TRACKED_VIDEOS) {
                    val firstKey = json.keys().asSequence().firstOrNull() ?: break
                    json.remove(firstKey)
                }
            }
            p.edit().putString(KEY_POSITIONS, json.toString()).apply()
        }
    }

    fun savePlayerOptions(
        context: Context,
        speed: Float,
        subtitlesVisible: Boolean,
        isMuted: Boolean
    ) {
        prefs(context).edit()
            .putFloat(KEY_SPEED, speed)
            .putBoolean(KEY_SUBTITLES_VISIBLE, subtitlesVisible)
            .putBoolean(KEY_MUTED, isMuted)
            .apply()
    }
}

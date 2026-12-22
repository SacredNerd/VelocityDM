package com.velocitydm.core.storage.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Calendar
import java.util.Locale

/**
 * Pure scheduling and header-flag helpers for download time windows.
 */
object DownloadScheduleHelper {
    const val INTERNAL_SCHEDULED_KEY = "__scheduled"
    const val INTERNAL_SCHEDULED_PAUSED_KEY = "__sched_paused"
    private const val MINUTES_PER_DAY = 24 * 60
    private val json = Json { ignoreUnknownKeys = true }

    fun isWithinWindow(
        minuteOfDay: Int,
        startMinute: Int,
        endMinute: Int
    ): Boolean {
        val m = ((minuteOfDay % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY
        val s = startMinute.coerceIn(0, MINUTES_PER_DAY - 1)
        val e = endMinute.coerceIn(0, MINUTES_PER_DAY - 1)
        return when {
            s == e -> true
            s < e -> m in s until e
            else -> m >= s || m < e
        }
    }

    fun currentMinuteOfDay(nowMillis: Long = System.currentTimeMillis()): Int {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }

    fun nextTransitionTimeMillis(
        nowMillis: Long,
        startMinute: Int,
        endMinute: Int
    ): Long? {
        val s = startMinute.coerceIn(0, MINUTES_PER_DAY - 1)
        val e = endMinute.coerceIn(0, MINUTES_PER_DAY - 1)
        if (s == e) return null

        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val candidates = listOf(s, e).flatMap { targetMin ->
            val h = targetMin / 60
            val m = targetMin % 60
            listOf(0, 1).map { addDays ->
                (cal.clone() as Calendar).apply {
                    add(Calendar.DAY_OF_YEAR, addDays)
                    set(Calendar.HOUR_OF_DAY, h)
                    set(Calendar.MINUTE, m)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
            }
        }
        return candidates.filter { it > nowMillis + 1_000L }.minOrNull()
    }

    fun formatMinuteOfDay(minuteOfDay: Int): String {
        val clamped = ((minuteOfDay % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY
        val h = clamped / 60
        val m = clamped % 60
        return String.format(Locale.US, "%02d:%02d", h, m)
    }

    fun parseFlags(headersJson: String?): Map<String, String> {
        if (headersJson.isNullOrBlank()) return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, String>>(headersJson)
                .filter { (k, v) -> k.isNotBlank() && v.isNotBlank() }
        }.getOrDefault(emptyMap())
    }

    fun isScheduledForWindow(headersJson: String?): Boolean =
        parseFlags(headersJson)[INTERNAL_SCHEDULED_KEY].equals("true", ignoreCase = true)

    fun isPausedBySchedule(headersJson: String?): Boolean =
        parseFlags(headersJson)[INTERNAL_SCHEDULED_PAUSED_KEY].equals("true", ignoreCase = true)

    fun withFlag(headersJson: String?, key: String, value: String?): String? {
        val map = parseFlags(headersJson).toMutableMap()
        if (value == null) {
            map.remove(key)
        } else {
            map[key] = value
        }
        if (map.isEmpty()) return null
        return json.encodeToString(map)
    }
}

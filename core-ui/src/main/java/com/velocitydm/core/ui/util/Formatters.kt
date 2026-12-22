package com.velocitydm.core.ui.util

import java.util.Locale

object Formatters {
    private val BYTE_UNITS = arrayOf("B", "KB", "MB", "GB", "TB")

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        if (bytes < 1024L) return "$bytes B"
        var unitIndex = 0
        var value = bytes.toDouble()
        while (value >= 1024.0 && unitIndex < BYTE_UNITS.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        if (Math.round(value * 10.0) >= 10240L && unitIndex < BYTE_UNITS.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        return String.format(Locale.US, "%.1f %s", value, BYTE_UNITS[unitIndex])
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0 B/s"
        return "${formatBytes(bytesPerSec)}/s"
    }

    fun formatEta(remainingBytes: Long, bytesPerSec: Long): String {
        if (remainingBytes <= 0L || bytesPerSec <= 0L) return "--"
        val seconds = (remainingBytes / bytesPerSec) + if (remainingBytes % bytesPerSec != 0L) 1L else 0L
        val hrs = seconds / 3600
        val mins = (seconds % 3600) / 60
        val secs = seconds % 60
        return when {
            hrs > 0 -> String.format(Locale.US, "%dh %02dm", hrs, mins)
            mins > 0 -> String.format(Locale.US, "%dm %02ds", mins, secs)
            else -> String.format(Locale.US, "%ds", secs)
        }
    }
}

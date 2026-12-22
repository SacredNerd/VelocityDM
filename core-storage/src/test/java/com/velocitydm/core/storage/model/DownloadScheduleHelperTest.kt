package com.velocitydm.core.storage.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadScheduleHelperTest {

    @Test
    fun isWithinWindowHandlesSameDayAndOvernightRanges() {
        // Daytime: 09:00 .. 17:00
        assertFalse(DownloadScheduleHelper.isWithinWindow(8 * 60 + 59, 9 * 60, 17 * 60))
        assertTrue(DownloadScheduleHelper.isWithinWindow(9 * 60, 9 * 60, 17 * 60))
        assertTrue(DownloadScheduleHelper.isWithinWindow(16 * 60 + 59, 9 * 60, 17 * 60))
        assertFalse(DownloadScheduleHelper.isWithinWindow(17 * 60, 9 * 60, 17 * 60))

        // Overnight: 23:00 .. 06:00
        assertFalse(DownloadScheduleHelper.isWithinWindow(22 * 60 + 59, 23 * 60, 6 * 60))
        assertTrue(DownloadScheduleHelper.isWithinWindow(23 * 60, 23 * 60, 6 * 60))
        assertTrue(DownloadScheduleHelper.isWithinWindow(2 * 60, 23 * 60, 6 * 60))
        assertFalse(DownloadScheduleHelper.isWithinWindow(6 * 60, 23 * 60, 6 * 60))

        // Equal start & end means always open
        assertTrue(DownloadScheduleHelper.isWithinWindow(12 * 60, 0, 0))
    }

    @Test
    fun formatMinuteOfDayAndHeaderFlagsRoundTrip() {
        assertEquals("00:00", DownloadScheduleHelper.formatMinuteOfDay(0))
        assertEquals("23:05", DownloadScheduleHelper.formatMinuteOfDay(23 * 60 + 5))

        val added = DownloadScheduleHelper.withFlag(null, DownloadScheduleHelper.INTERNAL_SCHEDULED_KEY, "true")
        assertTrue(DownloadScheduleHelper.isScheduledForWindow(added))
        assertFalse(DownloadScheduleHelper.isPausedBySchedule(added))

        val both = DownloadScheduleHelper.withFlag(added, DownloadScheduleHelper.INTERNAL_SCHEDULED_PAUSED_KEY, "true")
        assertTrue(DownloadScheduleHelper.isScheduledForWindow(both))
        assertTrue(DownloadScheduleHelper.isPausedBySchedule(both))

        val cleared = DownloadScheduleHelper.withFlag(both, DownloadScheduleHelper.INTERNAL_SCHEDULED_KEY, null)
        assertFalse(DownloadScheduleHelper.isScheduledForWindow(cleared))
        assertTrue(DownloadScheduleHelper.isPausedBySchedule(cleared))

        assertNull(DownloadScheduleHelper.withFlag(cleared, DownloadScheduleHelper.INTERNAL_SCHEDULED_PAUSED_KEY, null))
    }

    @Test
    fun nextTransitionTimeMillisFindsFutureBoundaryOrNullWhenEqual() {
        assertNull(DownloadScheduleHelper.nextTransitionTimeMillis(1_700_000_000_000L, 120, 120))
        val next = DownloadScheduleHelper.nextTransitionTimeMillis(1_700_000_000_000L, 0, 6 * 60)
        assertNotNull(next)
        assertTrue(next!! > 1_700_000_000_000L)
    }
}

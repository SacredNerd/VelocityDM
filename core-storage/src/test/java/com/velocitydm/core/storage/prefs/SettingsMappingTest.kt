package com.velocitydm.core.storage.prefs

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsMappingTest {

    @Test
    fun mapsDefaultsWhenPreferencesEmpty() {
        val settings = SettingsRepository.mapPreferences(emptyPreferences())
        assertEquals(VelocitySettings(), settings)
    }

    @Test
    fun clampsOutOfRangeNumericPrefsAndSanitizesEnumsAndBlankSafUri() {
        val prefs = preferencesOf(
            SettingsRepository.Keys.MAX_CONNECTIONS to 99,
            SettingsRepository.Keys.MAX_CONCURRENT_DOWNLOADS to -5,
            SettingsRepository.Keys.CELLULAR_CAP_MB to -100L,
            SettingsRepository.Keys.CELLULAR_BYTES_USED to -50L,
            SettingsRepository.Keys.SAF_TREE_URI to "   ",
            SettingsRepository.Keys.DOWNLOADS_VIEW_MODE to "UNKNOWN_MODE",
            SettingsRepository.Keys.FILE_SORT_MODE to "INVALID_SORT",
            SettingsRepository.Keys.GLOBAL_SPEED_LIMIT_KBPS to -400,
            SettingsRepository.Keys.SCHEDULE_START_MINUTE to 2000,
            SettingsRepository.Keys.SCHEDULE_END_MINUTE to -10,
            SettingsRepository.Keys.SEARCH_ENGINE to "UNKNOWN_ENGINE",
            SettingsRepository.Keys.FORCE_DARK_WEB to true,
            SettingsRepository.Keys.ADS_ENABLED to false
        )

        val settings = SettingsRepository.mapPreferences(prefs)
        assertEquals(16, settings.maxConnections)
        assertEquals(1, settings.maxConcurrentDownloads)
        assertEquals(0L, settings.cellularCapMb)
        assertEquals(0L, settings.cellularBytesUsed)
        assertNull(settings.safTreeUri)
        assertEquals(DownloadsViewMode.FILE_MANAGER, settings.downloadsViewMode)
        assertEquals(FileSortMode.NAME, settings.fileSortMode)
        assertEquals(0, settings.globalSpeedLimitKbps)
        assertEquals(1439, settings.scheduleStartMinuteOfDay)
        assertEquals(0, settings.scheduleEndMinuteOfDay)
        assertEquals(BrowserSearchEngine.GOOGLE, settings.searchEngine)
        assertEquals(true, settings.forceDarkWeb)
        assertEquals(false, settings.adsEnabled)
    }
}
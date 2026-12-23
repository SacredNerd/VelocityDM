package com.velocitydm.core.storage.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "velocity_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

enum class DownloadsViewMode {
    SIMPLE_LIST,
    FILE_MANAGER
}

enum class FileSortMode {
    NAME,
    SIZE,
    DATE,
    EXTENSION
}

enum class BrowserSearchEngine(
    val label: String,
    val shortLabel: String,
    val queryUrlPrefix: String
) {
    GOOGLE("Google", "GOOGLE", "https://www.google.com/search?q="),
    DUCKDUCKGO("DuckDuckGo", "DDG", "https://duckduckgo.com/?q="),
    BING("Bing", "BING", "https://www.bing.com/search?q="),
    BRAVE("Brave Search", "BRAVE", "https://search.brave.com/search?q=")
}

data class VelocitySettings(
    val turboMergeEnabled: Boolean = true,
    val maxConnections: Int = 16,
    val maxConcurrentDownloads: Int = 3,
    val torrentSequentialDownload: Boolean = false,
    val cellularCapMb: Long = 0L, // 0 = unlimited
    val safTreeUri: String? = null,
    val cellularBytesUsed: Long = 0L,
    val mediaSnifferEnabled: Boolean = true,
    val adBlockEnabled: Boolean = true,
    val blockAdultContent: Boolean = false,
    val filterListsLastUpdatedMs: Long = 0L,
    val filterListsRuleCount: Int = 0,
    val autoExtractZip: Boolean = false,
    val deleteZipAfterExtract: Boolean = false,
    val autoSortByCategory: Boolean = false,
    val deleteFileFromStorageOnRemove: Boolean = false,
    val browserBottomAddressBar: Boolean = true,
    val downloadsViewMode: DownloadsViewMode = DownloadsViewMode.FILE_MANAGER,
    val showHiddenFiles: Boolean = false,
    val dualPaneEnabled: Boolean = false,
    val fileSortMode: FileSortMode = FileSortMode.NAME,
    val fileSortAscending: Boolean = true,
    val globalSpeedLimitKbps: Int = 0, // 0 = unlimited
    val scheduleEnabled: Boolean = false,
    val scheduleStartMinuteOfDay: Int = 0, // 00:00
    val scheduleEndMinuteOfDay: Int = 6 * 60, // 06:00
    val autoRetryEnabled: Boolean = true,
    val searchEngine: BrowserSearchEngine = BrowserSearchEngine.GOOGLE,
    val forceDarkWeb: Boolean = false,
    val batteryOptimizationPrompted: Boolean = false,
    val adsEnabled: Boolean = true
)

@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {
    internal object Keys {
        val TURBO_MERGE = booleanPreferencesKey("turbo_merge_enabled")
        val MAX_CONNECTIONS = intPreferencesKey("max_connections")
        val MAX_CONCURRENT_DOWNLOADS = intPreferencesKey("max_concurrent_downloads")
        val TORRENT_SEQUENTIAL_DOWNLOAD = booleanPreferencesKey("torrent_sequential_download")
        val CELLULAR_CAP_MB = longPreferencesKey("cellular_cap_mb")
        val SAF_TREE_URI = stringPreferencesKey("saf_tree_uri")
        val CELLULAR_BYTES_USED = longPreferencesKey("cellular_bytes_used")
        val MEDIA_SNIFFER_ENABLED = booleanPreferencesKey("media_sniffer_enabled")
        val AD_BLOCK_ENABLED = booleanPreferencesKey("ad_block_enabled")
        val BLOCK_ADULT_CONTENT = booleanPreferencesKey("block_adult_content")
        val FILTER_LISTS_LAST_UPDATED_MS = longPreferencesKey("filter_lists_last_updated_ms")
        val FILTER_LISTS_RULE_COUNT = intPreferencesKey("filter_lists_rule_count")
        val AUTO_EXTRACT_ZIP = booleanPreferencesKey("auto_extract_zip")
        val DELETE_ZIP_AFTER_EXTRACT = booleanPreferencesKey("delete_zip_after_extract")
        val AUTO_SORT_BY_CATEGORY = booleanPreferencesKey("auto_sort_by_category")
        val DELETE_FILE_FROM_STORAGE_ON_REMOVE = booleanPreferencesKey("delete_file_from_storage_on_remove")
        val BROWSER_BOTTOM_ADDRESS_BAR = booleanPreferencesKey("browser_bottom_address_bar")
        val DOWNLOADS_VIEW_MODE = stringPreferencesKey("downloads_view_mode")
        val SHOW_HIDDEN_FILES = booleanPreferencesKey("show_hidden_files")
        val DUAL_PANE_ENABLED = booleanPreferencesKey("dual_pane_enabled")
        val FILE_SORT_MODE = stringPreferencesKey("file_sort_mode")
        val FILE_SORT_ASCENDING = booleanPreferencesKey("file_sort_ascending")
        val GLOBAL_SPEED_LIMIT_KBPS = intPreferencesKey("global_speed_limit_kbps")
        val SCHEDULE_ENABLED = booleanPreferencesKey("schedule_enabled")
        val SCHEDULE_START_MINUTE = intPreferencesKey("schedule_start_minute")
        val SCHEDULE_END_MINUTE = intPreferencesKey("schedule_end_minute")
        val AUTO_RETRY_ENABLED = booleanPreferencesKey("auto_retry_enabled")
        val SEARCH_ENGINE = stringPreferencesKey("browser_search_engine")
        val FORCE_DARK_WEB = booleanPreferencesKey("browser_force_dark_web")
        val BATTERY_OPTIMIZATION_PROMPTED = booleanPreferencesKey("battery_optimization_prompted")
        val ADS_ENABLED = booleanPreferencesKey("ads_enabled")
    }

    internal companion object {
        fun mapPreferences(prefs: Preferences): VelocitySettings {
            val viewMode = prefs[Keys.DOWNLOADS_VIEW_MODE]
                ?.let { raw -> runCatching { DownloadsViewMode.valueOf(raw) }.getOrNull() }
                ?: DownloadsViewMode.FILE_MANAGER
            val sortMode = prefs[Keys.FILE_SORT_MODE]
                ?.let { raw -> runCatching { FileSortMode.valueOf(raw) }.getOrNull() }
                ?: FileSortMode.NAME
            val searchEngine = prefs[Keys.SEARCH_ENGINE]
                ?.let { raw -> runCatching { BrowserSearchEngine.valueOf(raw) }.getOrNull() }
                ?: BrowserSearchEngine.GOOGLE
            return VelocitySettings(
                turboMergeEnabled = prefs[Keys.TURBO_MERGE] ?: true,
                maxConnections = (prefs[Keys.MAX_CONNECTIONS] ?: 16).coerceIn(1, 16),
                maxConcurrentDownloads = (prefs[Keys.MAX_CONCURRENT_DOWNLOADS] ?: 3).coerceIn(1, 10),
                torrentSequentialDownload = prefs[Keys.TORRENT_SEQUENTIAL_DOWNLOAD] ?: false,
                cellularCapMb = (prefs[Keys.CELLULAR_CAP_MB] ?: 0L).coerceAtLeast(0L),
                safTreeUri = prefs[Keys.SAF_TREE_URI]?.takeIf { it.isNotBlank() },
                cellularBytesUsed = (prefs[Keys.CELLULAR_BYTES_USED] ?: 0L).coerceAtLeast(0L),
                mediaSnifferEnabled = prefs[Keys.MEDIA_SNIFFER_ENABLED] ?: true,
                adBlockEnabled = prefs[Keys.AD_BLOCK_ENABLED] ?: true,
                blockAdultContent = prefs[Keys.BLOCK_ADULT_CONTENT] ?: false,
                filterListsLastUpdatedMs = prefs[Keys.FILTER_LISTS_LAST_UPDATED_MS] ?: 0L,
                filterListsRuleCount = (prefs[Keys.FILTER_LISTS_RULE_COUNT] ?: 0).coerceAtLeast(0),
                autoExtractZip = prefs[Keys.AUTO_EXTRACT_ZIP] ?: false,
                deleteZipAfterExtract = prefs[Keys.DELETE_ZIP_AFTER_EXTRACT] ?: false,
                autoSortByCategory = prefs[Keys.AUTO_SORT_BY_CATEGORY] ?: false,
                deleteFileFromStorageOnRemove = prefs[Keys.DELETE_FILE_FROM_STORAGE_ON_REMOVE] ?: false,
                browserBottomAddressBar = prefs[Keys.BROWSER_BOTTOM_ADDRESS_BAR] ?: true,
                downloadsViewMode = viewMode,
                showHiddenFiles = prefs[Keys.SHOW_HIDDEN_FILES] ?: false,
                dualPaneEnabled = prefs[Keys.DUAL_PANE_ENABLED] ?: false,
                fileSortMode = sortMode,
                fileSortAscending = prefs[Keys.FILE_SORT_ASCENDING] ?: true,
                globalSpeedLimitKbps = (prefs[Keys.GLOBAL_SPEED_LIMIT_KBPS] ?: 0).coerceAtLeast(0),
                scheduleEnabled = prefs[Keys.SCHEDULE_ENABLED] ?: false,
                scheduleStartMinuteOfDay = (prefs[Keys.SCHEDULE_START_MINUTE] ?: 0).coerceIn(0, 1439),
                scheduleEndMinuteOfDay = (prefs[Keys.SCHEDULE_END_MINUTE] ?: (6 * 60)).coerceIn(0, 1439),
                autoRetryEnabled = prefs[Keys.AUTO_RETRY_ENABLED] ?: true,
                searchEngine = searchEngine,
                forceDarkWeb = prefs[Keys.FORCE_DARK_WEB] ?: false,
                batteryOptimizationPrompted = prefs[Keys.BATTERY_OPTIMIZATION_PROMPTED] ?: false,
                adsEnabled = prefs[Keys.ADS_ENABLED] ?: true
            )
        }
    }

    val settings: Flow<VelocitySettings> = context.dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs -> mapPreferences(prefs) }

    suspend fun setTurboMergeEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.TURBO_MERGE] = enabled }
    }

    suspend fun setMaxConnections(connections: Int) {
        context.dataStore.edit { it[Keys.MAX_CONNECTIONS] = connections.coerceIn(1, 16) }
    }

    suspend fun setMaxConcurrentDownloads(count: Int) {
        context.dataStore.edit { it[Keys.MAX_CONCURRENT_DOWNLOADS] = count.coerceIn(1, 10) }
    }

    suspend fun setTorrentSequentialDownload(enabled: Boolean) {
        context.dataStore.edit { it[Keys.TORRENT_SEQUENTIAL_DOWNLOAD] = enabled }
    }

    suspend fun setCellularCapMb(capMb: Long) {
        context.dataStore.edit { it[Keys.CELLULAR_CAP_MB] = capMb.coerceAtLeast(0L) }
    }

    suspend fun setSafTreeUri(uri: String?) {
        context.dataStore.edit { prefs ->
            if (uri.isNullOrBlank()) prefs.remove(Keys.SAF_TREE_URI) else prefs[Keys.SAF_TREE_URI] = uri
        }
    }

    suspend fun addCellularBytesUsed(bytes: Long) {
        if (bytes <= 0L) return
        context.dataStore.edit { prefs ->
            val current = (prefs[Keys.CELLULAR_BYTES_USED] ?: 0L).coerceAtLeast(0L)
            prefs[Keys.CELLULAR_BYTES_USED] = if (Long.MAX_VALUE - current < bytes) {
                Long.MAX_VALUE
            } else {
                current + bytes
            }
        }
    }

    suspend fun resetCellularBytesUsed() {
        context.dataStore.edit { it[Keys.CELLULAR_BYTES_USED] = 0L }
    }

    suspend fun setMediaSnifferEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.MEDIA_SNIFFER_ENABLED] = enabled }
    }

    suspend fun setAdBlockEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AD_BLOCK_ENABLED] = enabled }
    }

    suspend fun setAdsEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ADS_ENABLED] = enabled }
    }

    suspend fun setBlockAdultContent(enabled: Boolean) {
        context.dataStore.edit { it[Keys.BLOCK_ADULT_CONTENT] = enabled }
    }

    suspend fun setFilterListsMeta(lastUpdatedMs: Long, ruleCount: Int) {
        context.dataStore.edit {
            it[Keys.FILTER_LISTS_LAST_UPDATED_MS] = lastUpdatedMs
            it[Keys.FILTER_LISTS_RULE_COUNT] = ruleCount.coerceAtLeast(0)
        }
    }

    suspend fun setAutoExtractZip(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_EXTRACT_ZIP] = enabled }
    }

    suspend fun setDeleteZipAfterExtract(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DELETE_ZIP_AFTER_EXTRACT] = enabled }
    }

    suspend fun setAutoSortByCategory(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_SORT_BY_CATEGORY] = enabled }
    }

    suspend fun setDeleteFileFromStorageOnRemove(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DELETE_FILE_FROM_STORAGE_ON_REMOVE] = enabled }
    }

    suspend fun setBrowserBottomAddressBar(enabled: Boolean) {
        context.dataStore.edit { it[Keys.BROWSER_BOTTOM_ADDRESS_BAR] = enabled }
    }

    suspend fun setDownloadsViewMode(mode: DownloadsViewMode) {
        context.dataStore.edit { it[Keys.DOWNLOADS_VIEW_MODE] = mode.name }
    }

    suspend fun setShowHiddenFiles(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SHOW_HIDDEN_FILES] = enabled }
    }

    suspend fun setDualPaneEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DUAL_PANE_ENABLED] = enabled }
    }

    suspend fun setFileSort(mode: FileSortMode, ascending: Boolean) {
        context.dataStore.edit {
            it[Keys.FILE_SORT_MODE] = mode.name
            it[Keys.FILE_SORT_ASCENDING] = ascending
        }
    }

    suspend fun setGlobalSpeedLimitKbps(kbps: Int) {
        context.dataStore.edit { it[Keys.GLOBAL_SPEED_LIMIT_KBPS] = kbps.coerceAtLeast(0) }
    }

    suspend fun setScheduleEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SCHEDULE_ENABLED] = enabled }
    }

    suspend fun setScheduleWindow(startMinuteOfDay: Int, endMinuteOfDay: Int) {
        context.dataStore.edit {
            it[Keys.SCHEDULE_START_MINUTE] = startMinuteOfDay.coerceIn(0, 1439)
            it[Keys.SCHEDULE_END_MINUTE] = endMinuteOfDay.coerceIn(0, 1439)
        }
    }

    suspend fun setAutoRetryEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_RETRY_ENABLED] = enabled }
    }

    suspend fun setSearchEngine(engine: BrowserSearchEngine) {
        context.dataStore.edit { it[Keys.SEARCH_ENGINE] = engine.name }
    }

    suspend fun setForceDarkWeb(enabled: Boolean) {
        context.dataStore.edit { it[Keys.FORCE_DARK_WEB] = enabled }
    }

    suspend fun setBatteryOptimizationPrompted(prompted: Boolean) {
        context.dataStore.edit { it[Keys.BATTERY_OPTIMIZATION_PROMPTED] = prompted }
    }
}

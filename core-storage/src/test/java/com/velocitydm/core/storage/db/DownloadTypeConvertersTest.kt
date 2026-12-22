package com.velocitydm.core.storage.db

import com.velocitydm.core.storage.model.DownloadSourceType
import com.velocitydm.core.storage.model.DownloadStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadTypeConvertersTest {

    private val converters = DownloadTypeConverters()

    @Test
    fun roundTripsAllEnumValuesAndFallsBackOnUnknownStrings() {
        for (status in DownloadStatus.entries) {
            assertEquals(status, converters.toStatus(converters.fromStatus(status)))
        }
        for (source in DownloadSourceType.entries) {
            assertEquals(source, converters.toSourceType(converters.fromSourceType(source)))
        }
        assertEquals(DownloadStatus.ERROR, converters.toStatus("LEGACY_UNKNOWN"))
        assertEquals(DownloadSourceType.HTTP, converters.toSourceType("LEGACY_UNKNOWN"))
    }
}
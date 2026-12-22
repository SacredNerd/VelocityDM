package com.velocitydm.engine.netmerge

data class NetMergeSnapshot(
    val wifiAvailable: Boolean = false,
    val cellularAvailable: Boolean = false,
    val turboMergeActive: Boolean = true,
    val proxyRunning: Boolean = false,
    val wifiBytesPerSec: Long = 0L,
    val cellularBytesPerSec: Long = 0L,
    val directWifiBytesPerSec: Long = 0L,
    val directCellularBytesPerSec: Long = 0L,
    val cellularBytesSession: Long = 0L,
    val cellularCapReached: Boolean = false
) {
    val effectiveWifiBytesPerSec: Long get() = wifiBytesPerSec + directWifiBytesPerSec
    val effectiveCellularBytesPerSec: Long get() = cellularBytesPerSec + directCellularBytesPerSec
    val totalBytesPerSec: Long get() = effectiveWifiBytesPerSec + effectiveCellularBytesPerSec
    val isDualLinkActive: Boolean get() = turboMergeActive && wifiAvailable && cellularAvailable && !cellularCapReached
}

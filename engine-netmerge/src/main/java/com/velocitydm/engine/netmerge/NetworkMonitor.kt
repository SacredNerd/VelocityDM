package com.velocitydm.engine.netmerge

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.velocitydm.core.storage.prefs.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

internal interface NetMergeState {
    val wifiNetwork: Network?
    val cellularNetwork: Network?
    val turboMergeEnabled: Boolean
    fun isCellularCapReached(): Boolean
    fun isDefaultTransportCellular(): Boolean = false
    fun getSpeedRatio(): Pair<Long, Long>
    fun recordBytes(isCellular: Boolean, bytes: Long)
    fun recordProxyBytes(isCellular: Boolean, bytes: Long) = recordBytes(isCellular, bytes)
    fun setProxyRunning(running: Boolean)
    fun startMonitoring()
}

@Singleton
class NetworkMonitor @Inject constructor(
    @ApplicationContext context: Context,
    private val settingsRepository: SettingsRepository
) : NetMergeState {
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile override var wifiNetwork: Network? = null
        private set
    @Volatile override var cellularNetwork: Network? = null
        private set
    @Volatile override var turboMergeEnabled: Boolean = true
        private set
    @Volatile var cellularCapBytes: Long = 0L
        private set
    @Volatile var cellularBytesUsedTotal: Long = 0L
        private set

    private val wifiWindowBytes = AtomicLong(0L)
    private val cellularWindowBytes = AtomicLong(0L)
    private val proxyWindowBytes = AtomicLong(0L)
    private val cellularSessionBytes = AtomicLong(0L)
    private val unsavedCellularBytes = AtomicLong(0L)

    @Volatile private var lastWifiSpeed = 1L
    @Volatile private var lastCellularSpeed = 1L
    @Volatile private var lastProxySpeed = 0L
    @Volatile private var directWifiSpeed = 0L
    @Volatile private var directCellularSpeed = 0L
    @Volatile private var directSpeedUpdatedAt = 0L

    private val _snapshot = MutableStateFlow(NetMergeSnapshot())
    val snapshot: StateFlow<NetMergeSnapshot> = _snapshot.asStateFlow()

    private var callbacksRegistered = false
    private var wifiCallbackRegistered = false
    private var cellularCallbackRegistered = false

    private val wifiCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            updateWifiFromCallback(network)
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            if (isWifiUsable(network, networkCapabilities)) {
                wifiNetwork = network
            } else if (wifiNetwork == network) {
                wifiNetwork = activeWifiNetwork()
            }
            refreshSnapshot()
        }

        override fun onLost(network: Network) {
            if (wifiNetwork == network) {
                wifiNetwork = activeWifiNetwork(excluding = network)
            }
            refreshSnapshot()
        }

        override fun onUnavailable() {
            wifiNetwork = activeWifiNetwork()
            refreshSnapshot()
        }
    }

    private val cellularCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            cellularNetwork = network
            refreshSnapshot()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            if (networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            ) {
                cellularNetwork = network
            } else if (cellularNetwork == network) {
                cellularNetwork = activeCellularNetwork(excluding = network)
            }
            refreshSnapshot()
        }

        override fun onLost(network: Network) {
            if (cellularNetwork == network) {
                cellularNetwork = activeCellularNetwork(excluding = network)
            }
            refreshSnapshot()
        }

        override fun onUnavailable() {
            cellularNetwork = activeCellularNetwork()
            refreshSnapshot()
        }
    }

    init {
        scope.launch {
            settingsRepository.settings.collectLatest { settings ->
                turboMergeEnabled = settings.turboMergeEnabled
                cellularCapBytes = settings.cellularCapMb * 1024L * 1024L
                cellularBytesUsedTotal = settings.cellularBytesUsed
                refreshSnapshot()
            }
        }
        scope.launch {
            while (isActive) {
                delay(1000L)
                revalidateTrackedNetworks()
                val wSpeed = wifiWindowBytes.getAndSet(0L)
                val cSpeed = cellularWindowBytes.getAndSet(0L)
                lastProxySpeed = proxyWindowBytes.getAndSet(0L)
                lastWifiSpeed = if (wSpeed > 0L) wSpeed else maxOf(1L, lastWifiSpeed / 2L)
                lastCellularSpeed = if (cSpeed > 0L) cSpeed else maxOf(1L, lastCellularSpeed / 2L)

                val pendingPersist = unsavedCellularBytes.get()
                if (pendingPersist > 0L) {
                    try {
                        settingsRepository.addCellularBytesUsed(pendingPersist)
                        unsavedCellularBytes.addAndGet(-pendingPersist)
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        // Keep pendingPersist in unsavedCellularBytes for retry next tick
                    }
                }

                val now = System.currentTimeMillis()
                val staleDirect = now - directSpeedUpdatedAt > 2_500L
                val dWifi = if (staleDirect) 0L else directWifiSpeed
                val dCell = if (staleDirect) 0L else directCellularSpeed

                _snapshot.update { current ->
                    current.copy(
                        wifiAvailable = wifiNetwork != null,
                        cellularAvailable = cellularNetwork != null,
                        turboMergeActive = turboMergeEnabled,
                        wifiBytesPerSec = wSpeed,
                        cellularBytesPerSec = cSpeed,
                        directWifiBytesPerSec = dWifi,
                        directCellularBytesPerSec = dCell,
                        cellularBytesSession = cellularSessionBytes.get(),
                        cellularCapReached = isCellularCapReached()
                    )
                }
            }
        }
    }

    @Synchronized
    override fun startMonitoring() {
        if (wifiNetwork == null) {
            wifiNetwork = activeWifiNetwork()
        }
        if (cellularNetwork == null) {
            cellularNetwork = activeCellularNetwork()
        }
        if (wifiCallbackRegistered && cellularCallbackRegistered) {
            refreshSnapshot()
            return
        }
        val wifiReq = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val cellReq = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        if (!wifiCallbackRegistered) {
            try {
                cm.registerNetworkCallback(wifiReq, wifiCallback)
                wifiCallbackRegistered = true
            } catch (_: SecurityException) {
                wifiNetwork = activeWifiNetwork()
            } catch (_: Exception) {
                wifiNetwork = activeWifiNetwork()
            }
        }
        if (!cellularCallbackRegistered) {
            try {
                cm.requestNetwork(cellReq, cellularCallback)
                cellularCallbackRegistered = true
            } catch (_: SecurityException) {
                // Missing CHANGE_NETWORK_STATE; cellular bind unavailable
            } catch (_: Exception) {
                // Ignore if cellular network request fails
            }
        }
        callbacksRegistered = wifiCallbackRegistered || cellularCallbackRegistered
        refreshSnapshot()
    }

    @Synchronized
    fun stopMonitoring() {
        if (!callbacksRegistered && !wifiCallbackRegistered && !cellularCallbackRegistered) return
        if (wifiCallbackRegistered) {
            runCatching { cm.unregisterNetworkCallback(wifiCallback) }
            wifiCallbackRegistered = false
        }
        if (cellularCallbackRegistered) {
            runCatching { cm.unregisterNetworkCallback(cellularCallback) }
            cellularCallbackRegistered = false
        }
        callbacksRegistered = false
        wifiNetwork = null
        cellularNetwork = null
        refreshSnapshot()
    }

    override fun recordProxyBytes(isCellular: Boolean, bytes: Long) {
        if (bytes <= 0L) return
        proxyWindowBytes.addAndGet(bytes)
        recordBytes(isCellular, bytes)
    }

    override fun recordBytes(isCellular: Boolean, bytes: Long) {
        if (bytes <= 0L) return
        val effectiveCellular = isCellular || (wifiNetwork == null && isDefaultTransportCellular())
        if (effectiveCellular) {
            cellularWindowBytes.addAndGet(bytes)
            cellularSessionBytes.addAndGet(bytes)
            unsavedCellularBytes.addAndGet(bytes)
            if (isCellularCapReached()) {
                refreshSnapshot()
            }
        } else {
            wifiWindowBytes.addAndGet(bytes)
        }
    }

    override fun isDefaultTransportCellular(): Boolean {
        val activeCaps = cm.activeNetwork?.let { runCatching { cm.getNetworkCapabilities(it) }.getOrNull() }
        if (activeCaps != null) {
            if (activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                !activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            ) {
                return true
            }
            if (activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                return false
            }
            if (activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                return wifiNetwork == null && cellularNetwork != null
            }
        }
        return wifiNetwork == null && cellularNetwork != null
    }

    override fun setProxyRunning(running: Boolean) {
        _snapshot.update { it.copy(proxyRunning = running) }
    }

    /**
     * Reports unproxied download throughput (e.g. direct aria2 BitTorrent peer sockets)
     * attributed to the OS default transport without mutating cellular usage counters.
     */
    fun reportDirectThroughput(totalDirectBytesPerSec: Long) {
        val currentSnap = _snapshot.value
        val trackedProxySpeed = maxOf(
            lastProxySpeed,
            proxyWindowBytes.get()
        )
        val unproxied = (totalDirectBytesPerSec - trackedProxySpeed).coerceAtLeast(0L)
        if (unproxied == 0L) {
            directWifiSpeed = 0L
            directCellularSpeed = 0L
            directSpeedUpdatedAt = System.currentTimeMillis()
            return
        }
        if (isDefaultTransportCellular()) {
            directWifiSpeed = 0L
            directCellularSpeed = unproxied
        } else {
            directWifiSpeed = unproxied
            directCellularSpeed = 0L
        }
        directSpeedUpdatedAt = System.currentTimeMillis()
    }

    override fun isCellularCapReached(): Boolean {
        return cellularCapBytes > 0L &&
            (cellularBytesUsedTotal + unsavedCellularBytes.get()) >= cellularCapBytes
    }

    override fun getSpeedRatio(): Pair<Long, Long> = lastWifiSpeed to lastCellularSpeed

    private fun updateWifiFromCallback(network: Network) {
        val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull()
        if (caps == null || isWifiUsable(network, caps)) {
            wifiNetwork = network
        } else if (wifiNetwork == network) {
            wifiNetwork = activeWifiNetwork(excluding = network)
        }
        refreshSnapshot()
    }

    private fun isWifiUsable(network: Network, caps: NetworkCapabilities): Boolean {
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        // If Android auto-switched default route away from Wi-Fi (e.g. unvalidated / no-internet Wi-Fi),
        // don't treat that unvalidated Wi-Fi as usable.
        if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return true
        val active = cm.activeNetwork ?: return true
        if (active == network) return true
        val activeCaps = runCatching { cm.getNetworkCapabilities(active) }.getOrNull() ?: return true
        return activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun revalidateTrackedNetworks() {
        val currentWifi = wifiNetwork
        if (currentWifi != null) {
            val caps = runCatching { cm.getNetworkCapabilities(currentWifi) }.getOrNull()
            if (caps == null || !isWifiUsable(currentWifi, caps)) {
                wifiNetwork = activeWifiNetwork(excluding = currentWifi)
            }
        } else {
            wifiNetwork = activeWifiNetwork()
        }

        val currentCell = cellularNetwork
        if (currentCell != null) {
            val caps = runCatching { cm.getNetworkCapabilities(currentCell) }.getOrNull()
            if (caps == null ||
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            ) {
                cellularNetwork = activeCellularNetwork(excluding = currentCell)
            }
        } else {
            cellularNetwork = activeCellularNetwork()
        }
    }

    private fun activeWifiNetwork(excluding: Network? = null): Network? {
        val active = cm.activeNetwork
        if (active != null && active != excluding) {
            val caps = runCatching { cm.getNetworkCapabilities(active) }.getOrNull()
            if (caps != null && isWifiUsable(active, caps)) return active
        }
        @Suppress("DEPRECATION")
        return cm.allNetworks.firstOrNull { net ->
            if (net == excluding) return@firstOrNull false
            val nc = runCatching { cm.getNetworkCapabilities(net) }.getOrNull()
            nc != null && isWifiUsable(net, nc)
        }
    }

    private fun activeCellularNetwork(excluding: Network? = null): Network? {
        val active = cm.activeNetwork
        if (active != null && active != excluding) {
            val caps = runCatching { cm.getNetworkCapabilities(active) }.getOrNull()
            if (caps != null &&
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            ) {
                return active
            }
        }
        @Suppress("DEPRECATION")
        return cm.allNetworks.firstOrNull { net ->
            if (net == excluding) return@firstOrNull false
            val nc = runCatching { cm.getNetworkCapabilities(net) }.getOrNull()
            nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    }

    private fun refreshSnapshot() {
        _snapshot.update { current ->
            current.copy(
                wifiAvailable = wifiNetwork != null,
                cellularAvailable = cellularNetwork != null,
                turboMergeActive = turboMergeEnabled,
                cellularCapReached = isCellularCapReached()
            )
        }
    }
}

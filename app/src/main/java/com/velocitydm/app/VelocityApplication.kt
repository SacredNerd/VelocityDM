package com.velocitydm.app

import android.app.Application
import com.velocitydm.engine.aria2.DownloadCoordinator
import com.velocitydm.engine.netmerge.NetworkMonitor
import com.velocitydm.engine.ytdlp.YtDlpExtractor
import com.velocitydm.feature.browser.BrowserMediaSessionHost
import com.velocitydm.feature.filemanager.viewer.StreamMediaCache
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class VelocityApplication : Application() {

    @Inject lateinit var ytDlpExtractor: YtDlpExtractor
    @Inject lateinit var networkMonitor: NetworkMonitor
    @Inject lateinit var downloadCoordinator: DownloadCoordinator

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        BrowserMediaSessionHost.getInstance(this).smallNotificationIconRes = R.drawable.ic_stat_velocity
        networkMonitor.startMonitoring()
        appScope.launch {
            try {
                StreamMediaCache.ensureInitialized(this@VelocityApplication)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            }
        }
        appScope.launch {
            try {
                downloadCoordinator.reconcileStaleDownloads()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            }
        }
        appScope.launch {
            try {
                ytDlpExtractor.ensureInitialized()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            }
        }
    }
}

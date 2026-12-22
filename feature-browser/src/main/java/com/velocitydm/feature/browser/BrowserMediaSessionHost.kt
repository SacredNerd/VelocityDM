package com.velocitydm.feature.browser

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.webkit.JavascriptInterface
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap

data class BrowserMediaState(
    val tabId: String,
    val isPlaying: Boolean,
    val title: String,
    val artist: String,
    val album: String,
    val artworkUrl: String?,
    val positionMs: Long,
    val durationMs: Long,
    val playbackRate: Float
)

class BrowserMediaSessionHost private constructor(private val appContext: Context) {

    companion object {
        @Volatile
        private var instance: BrowserMediaSessionHost? = null

        fun getInstance(context: Context): BrowserMediaSessionHost {
            return instance ?: synchronized(this) {
                instance ?: BrowserMediaSessionHost(context.applicationContext).also {
                    instance = it
                }
            }
        }

        internal fun isAppInForeground(context: Context): Boolean {
            val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return false
            val myPid = Process.myPid()
            val processes = activityManager.runningAppProcesses ?: return false
            return processes.any {
                it.pid == myPid &&
                    it.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val stateLock = Any()
    private val webViews = ConcurrentHashMap<String, WeakReference<BackgroundMediaWebView>>()

    @Volatile
    var smallNotificationIconRes: Int = 0

    @Volatile
    var activeTabId: String? = null
        private set

    @Volatile
    var currentState: BrowserMediaState? = null
        private set

    fun isAppInForeground(): Boolean = Companion.isAppInForeground(appContext)

    fun registerWebView(tabId: String, webView: BackgroundMediaWebView) {
        webViews[tabId] = WeakReference(webView)
    }

    fun unregisterWebView(tabId: String) {
        val shouldStop = synchronized(stateLock) {
            webViews.remove(tabId)?.get()?.keepAliveInBackground = false
            if (activeTabId == tabId) {
                activeTabId = null
                currentState = null
                true
            } else {
                false
            }
        }
        if (shouldStop) {
            BrowserMediaPlaybackService.stop(appContext)
        }
    }

    fun onTabPageNavigating(tabId: String) {
        val shouldStop = synchronized(stateLock) {
            if (activeTabId == tabId) {
                webViews[tabId]?.get()?.keepAliveInBackground = false
                activeTabId = null
                currentState = null
                true
            } else {
                false
            }
        }
        if (shouldStop) {
            BrowserMediaPlaybackService.stop(appContext)
        }
    }

    fun onWebViewMediaUpdate(state: BrowserMediaState) {
        var prevWebViewToPause: BackgroundMediaWebView? = null
        var notifyService = false
        synchronized(stateLock) {
            val targetWv = webViews[state.tabId]?.get() ?: return
            if (state.isPlaying) {
                val prevTabId = activeTabId
                if (prevTabId != null && prevTabId != state.tabId) {
                    webViews[prevTabId]?.get()?.let { prevWv ->
                        prevWv.keepAliveInBackground = false
                        prevWebViewToPause = prevWv
                    }
                }
                activeTabId = state.tabId
                targetWv.keepAliveInBackground = true
                currentState = state
                notifyService = BrowserMediaPlaybackService.isRunning() || isAppInForeground()
            } else if (activeTabId == state.tabId) {
                currentState = state
                notifyService = BrowserMediaPlaybackService.isRunning()
            }
        }
        prevWebViewToPause?.let { prevWv ->
            mainHandler.post {
                prevWv.evaluateJavascript("window.__velocityMediaControl && window.__velocityMediaControl('pause');", null)
            }
        }
        if (notifyService) {
            BrowserMediaPlaybackService.update(appContext, state)
        }
    }

    fun onWebViewMediaEnded(tabId: String) {
        var pausedToNotify: BrowserMediaState? = null
        synchronized(stateLock) {
            if (activeTabId == tabId) {
                val prev = currentState
                if (prev != null) {
                    val paused = prev.copy(isPlaying = false, positionMs = prev.durationMs.coerceAtLeast(0L))
                    currentState = paused
                    if (BrowserMediaPlaybackService.isRunning()) {
                        pausedToNotify = paused
                    }
                }
            }
        }
        pausedToNotify?.let { paused ->
            BrowserMediaPlaybackService.update(appContext, paused)
        }
    }

    fun play() {
        dispatchControl("play")
    }

    fun pause() {
        dispatchControl("pause")
    }

    fun next() {
        dispatchControl("next")
    }

    fun previous() {
        dispatchControl("prev")
    }

    fun seekTo(positionMs: Long) {
        val wv = synchronized(stateLock) {
            val tabId = activeTabId ?: return
            webViews[tabId]?.get() ?: return
        }
        val clamped = positionMs.coerceAtLeast(0L)
        mainHandler.post {
            wv.evaluateJavascript("window.__velocityMediaControl && window.__velocityMediaControl('seek', $clamped);", null)
        }
    }

    fun stop() {
        val wvToPause = synchronized(stateLock) {
            val tabId = activeTabId
            val wv = if (tabId != null) {
                webViews[tabId]?.get()?.also { it.keepAliveInBackground = false }
            } else {
                null
            }
            activeTabId = null
            currentState = null
            wv
        }
        wvToPause?.let { wv ->
            mainHandler.post {
                wv.evaluateJavascript("window.__velocityMediaControl && window.__velocityMediaControl('pause');", null)
            }
        }
        BrowserMediaPlaybackService.stop(appContext)
    }

    fun releaseAll() {
        synchronized(stateLock) {
            webViews.values.forEach { it.get()?.keepAliveInBackground = false }
            webViews.clear()
            activeTabId = null
            currentState = null
        }
        BrowserMediaPlaybackService.stop(appContext)
    }

    private fun dispatchControl(command: String) {
        val wv = synchronized(stateLock) {
            val tabId = activeTabId ?: return
            webViews[tabId]?.get() ?: return
        }
        mainHandler.post {
            wv.evaluateJavascript("window.__velocityMediaControl && window.__velocityMediaControl('$command');", null)
        }
    }

    class JsBridge(
        private val tabId: String,
        private val host: BrowserMediaSessionHost
    ) {
        @JavascriptInterface
        fun onMediaState(
            isPlaying: Boolean,
            title: String?,
            artist: String?,
            album: String?,
            artworkUrl: String?,
            positionMs: Double,
            durationMs: Double,
            playbackRate: Double
        ) {
            val safeTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: "Playing Media"
            val safeArtist = artist?.trim()?.takeIf { it.isNotEmpty() } ?: "Velocity Browser"
            val safeAlbum = album?.trim().orEmpty()
            val safeArtwork = artworkUrl?.trim()?.takeIf {
                it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
            }
            val pos = if (positionMs.isFinite() && positionMs >= 0.0) positionMs.toLong() else 0L
            val dur = if (durationMs.isFinite() && durationMs > 0.0) durationMs.toLong() else -1L
            val rate = if (playbackRate.isFinite() && playbackRate > 0.0) playbackRate.toFloat() else 1f

            host.onWebViewMediaUpdate(
                BrowserMediaState(
                    tabId = tabId,
                    isPlaying = isPlaying,
                    title = safeTitle,
                    artist = safeArtist,
                    album = safeAlbum,
                    artworkUrl = safeArtwork,
                    positionMs = pos,
                    durationMs = dur,
                    playbackRate = rate
                )
            )
        }

        @JavascriptInterface
        fun onMediaEnded() {
            host.onWebViewMediaEnded(tabId)
        }
    }
}

package com.velocitydm.feature.browser

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

class BrowserMediaPlaybackService : Service() {

    companion object {
        private const val TAG = "BrowserMediaService"
        private const val CHANNEL_ID = "velocity_media_playback"
        private const val NOTIFICATION_ID = 2001

        private const val ACTION_UPDATE = "com.velocitydm.browser.media.UPDATE"
        private const val ACTION_PLAY = "com.velocitydm.browser.media.PLAY"
        private const val ACTION_PAUSE = "com.velocitydm.browser.media.PAUSE"
        private const val ACTION_NEXT = "com.velocitydm.browser.media.NEXT"
        private const val ACTION_PREV = "com.velocitydm.browser.media.PREV"
        private const val ACTION_STOP = "com.velocitydm.browser.media.STOP"
        private const val EXTRA_REQUIRE_FOREGROUND = "extra_require_foreground"

        const val EXTRA_OPEN_TAB = "extra_open_tab"
        const val TAB_BROWSER = "BROWSER"

        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        private var isServiceRunning = false

        @Volatile
        private var isServiceInForeground = false

        @Volatile
        private var activeInstance: BrowserMediaPlaybackService? = null

        fun isRunning(): Boolean = isServiceRunning

        fun update(context: Context, state: BrowserMediaState) {
            if (!state.isPlaying && !isServiceRunning) return
            val appForeground = BrowserMediaSessionHost.isAppInForeground(context)
            val intent = Intent(context, BrowserMediaPlaybackService::class.java).apply {
                action = ACTION_UPDATE
            }
            if (!isServiceRunning) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    if (!appForeground) {
                        // Do not start a new foreground service while the app is in background.
                        return
                    }
                    intent.putExtra(EXTRA_REQUIRE_FOREGROUND, true)
                    try {
                        context.startForegroundService(intent)
                    } catch (e: Exception) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            e is ForegroundServiceStartNotAllowedException
                        ) {
                            Log.w(TAG, "startForegroundService denied from background", e)
                        } else if (e is IllegalStateException || e is SecurityException) {
                            Log.w(TAG, "startForegroundService failed", e)
                        } else {
                            throw e
                        }
                    }
                } else {
                    runCatching { context.startService(intent) }
                }
            } else if (appForeground || isServiceInForeground) {
                try {
                    context.startService(intent)
                } catch (e: Exception) {
                    Log.w(TAG, "startService failed for running service; updating in-process", e)
                    mainHandler.post {
                        activeInstance?.ensureForegroundForCurrentState(requiresForeground = false)
                    }
                }
            } else {
                // Service is already running but detached (paused) while app is in background;
                // update directly in-process to avoid background startService restrictions.
                mainHandler.post {
                    activeInstance?.ensureForegroundForCurrentState(requiresForeground = false)
                }
            }
        }

        fun stop(context: Context) {
            if (!isServiceRunning) return
            val intent = Intent(context, BrowserMediaPlaybackService::class.java).apply {
                action = ACTION_STOP
            }
            val started = runCatching { context.startService(intent) }.isSuccess
            if (!started) {
                mainHandler.post { activeInstance?.stopPlaybackAndSelf() }
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var host: BrowserMediaSessionHost
    private lateinit var mediaSession: MediaSession
    private lateinit var notificationManager: NotificationManager

    private var isInForeground = false

    private var cachedArtworkUrl: String? = null
    private var cachedArtworkBitmap: Bitmap? = null
    private var artworkJob: Job? = null

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                host.pause()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isServiceRunning = true
        setForegroundState(false)
        activeInstance = this
        host = BrowserMediaSessionHost.getInstance(this)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        createNotificationChannel()

        mediaSession = MediaSession(this, "VelocityBrowserMedia").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    host.play()
                }

                override fun onPause() {
                    host.pause()
                }

                override fun onSkipToNext() {
                    host.next()
                }

                override fun onSkipToPrevious() {
                    host.previous()
                }

                override fun onSeekTo(pos: Long) {
                    host.seekTo(pos)
                }

                override fun onStop() {
                    host.stop()
                }
            })
            isActive = true
        }

        val noisyFilter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(noisyReceiver, noisyFilter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(noisyReceiver, noisyFilter)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val requiresForeground = intent?.getBooleanExtra(EXTRA_REQUIRE_FOREGROUND, false) == true
        when (intent?.action) {
            ACTION_PLAY -> {
                host.play()
                ensureForegroundForCurrentState(requiresForeground)
            }
            ACTION_PAUSE -> {
                host.pause()
                ensureForegroundForCurrentState(requiresForeground)
            }
            ACTION_NEXT -> {
                host.next()
                ensureForegroundForCurrentState(requiresForeground)
            }
            ACTION_PREV -> {
                host.previous()
                ensureForegroundForCurrentState(requiresForeground)
            }
            ACTION_STOP -> {
                if (!isInForeground && requiresForeground) {
                    runCatching {
                        promoteForeground(buildFallbackNotification(), postNotificationOnFailure = false)
                    }
                }
                stopPlaybackAndSelf()
                return START_NOT_STICKY
            }
            else -> {
                ensureForegroundForCurrentState(requiresForeground)
            }
        }
        return START_NOT_STICKY
    }

    private fun buildFallbackNotification(): Notification = buildMediaNotification(
        BrowserMediaState(
            tabId = "",
            isPlaying = false,
            title = "Velocity Media",
            artist = "Browser",
            album = "",
            artworkUrl = null,
            positionMs = 0L,
            durationMs = -1L,
            playbackRate = 1f
        )
    )

    private fun ensureForegroundForCurrentState(requiresForeground: Boolean = false) {
        val state = host.currentState
        if (state == null) {
            // Only satisfy startForeground contract when started via startForegroundService and not yet foreground.
            if (!isInForeground && requiresForeground) {
                runCatching {
                    promoteForeground(buildFallbackNotification(), postNotificationOnFailure = false)
                }
            }
            stopPlaybackAndSelf()
            return
        }

        val artworkUrl = state.artworkUrl
        if (artworkUrl != cachedArtworkUrl) {
            cachedArtworkUrl = artworkUrl
            cachedArtworkBitmap = null
            artworkJob?.cancel()
            if (!artworkUrl.isNullOrBlank()) {
                artworkJob = scope.launch {
                    val bmp = fetchArtworkBitmap(artworkUrl)
                    if (bmp != null) {
                        withContext(Dispatchers.Main) {
                            if (isServiceRunning && cachedArtworkUrl == artworkUrl) {
                                cachedArtworkBitmap = bmp
                                host.currentState?.let { latest ->
                                    updateSessionAndNotification(latest, requiresForeground = false)
                                }
                            }
                        }
                    }
                }
            }
        }

        updateSessionAndNotification(state, requiresForeground = requiresForeground)
    }

    private fun updateSessionAndNotification(
        state: BrowserMediaState,
        requiresForeground: Boolean = false
    ) {
        val metadataBuilder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, state.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, state.artist)
        if (state.album.isNotBlank()) {
            metadataBuilder.putString(MediaMetadata.METADATA_KEY_ALBUM, state.album)
        }
        if (state.durationMs > 0L) {
            metadataBuilder.putLong(MediaMetadata.METADATA_KEY_DURATION, state.durationMs)
        }
        cachedArtworkBitmap?.let { bmp ->
            metadataBuilder.putBitmap(MediaMetadata.METADATA_KEY_ART, bmp)
            metadataBuilder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, bmp)
        }
        mediaSession.setMetadata(metadataBuilder.build())

        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_STOP

        val playbackState = PlaybackState.Builder()
            .setActions(actions)
            .setState(
                if (state.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                state.positionMs.coerceAtLeast(0L),
                if (state.isPlaying) state.playbackRate else 0f
            )
            .build()
        mediaSession.setPlaybackState(playbackState)

        val notification = buildMediaNotification(state)
        if (state.isPlaying) {
            if (!isInForeground) {
                promoteForeground(notification, postNotificationOnFailure = true)
            } else {
                postNotificationSafely(notification)
            }
        } else {
            if (requiresForeground && !isInForeground) {
                promoteForeground(notification, postNotificationOnFailure = false)
            }
            // Keep service in foreground while paused/buffering so background playlist transitions
            // never lose foreground priority or hit Android 12+ background FGS restrictions.
            postNotificationSafely(notification)
        }
    }

    private fun promoteForeground(
        notification: Notification,
        postNotificationOnFailure: Boolean = true
    ) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            setForegroundState(true)
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            ) {
                Log.w(TAG, "startForeground denied from background", e)
            } else if (e is SecurityException || e is IllegalStateException) {
                Log.w(TAG, "startForeground failed", e)
            } else {
                Log.w(TAG, "Unexpected startForeground failure", e)
            }
            setForegroundState(false)
            if (postNotificationOnFailure) {
                postNotificationSafely(notification)
            }
        }
    }

    private fun postNotificationSafely(notification: Notification) {
        runCatching {
            notificationManager.notify(NOTIFICATION_ID, notification)
        }.onFailure { e ->
            Log.w(TAG, "Failed to post media notification", e)
        }
    }

    private fun setForegroundState(inForeground: Boolean) {
        isInForeground = inForeground
        isServiceInForeground = inForeground
    }

    private fun buildMediaNotification(state: BrowserMediaState): Notification {
        val prevAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_media_previous),
            "Previous",
            actionPendingIntent(ACTION_PREV, 1)
        ).build()

        val playPauseAction = if (state.isPlaying) {
            Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_media_pause),
                "Pause",
                actionPendingIntent(ACTION_PAUSE, 2)
            ).build()
        } else {
            Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_media_play),
                "Play",
                actionPendingIntent(ACTION_PLAY, 2)
            ).build()
        }

        val nextAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_media_next),
            "Next",
            actionPendingIntent(ACTION_NEXT, 3)
        ).build()

        val style = Notification.MediaStyle()
            .setMediaSession(mediaSession.sessionToken)
            .setShowActionsInCompactView(0, 1, 2)

        val smallIcon = host.smallNotificationIconRes.takeIf { it != 0 }
            ?: if (state.isPlaying) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(smallIcon)
            .setContentTitle(state.title)
            .setContentText(state.artist)
            .setSubText(state.album.takeIf { it.isNotBlank() })
            .setContentIntent(createLaunchBrowserPendingIntent())
            .setDeleteIntent(actionPendingIntent(ACTION_STOP, 4))
            .setOngoing(state.isPlaying)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setStyle(style)
            .addAction(prevAction)
            .addAction(playPauseAction)
            .addAction(nextAction)

        cachedArtworkBitmap?.let { builder.setLargeIcon(it) }

        return builder.build()
    }

    private fun actionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val useForegroundService = action != ACTION_STOP && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        val intent = Intent(this, BrowserMediaPlaybackService::class.java).apply {
            this.action = action
            if (useForegroundService) {
                putExtra(EXTRA_REQUIRE_FOREGROUND, true)
            }
        }
        return if (useForegroundService) {
            PendingIntent.getForegroundService(
                this,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                this,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    private fun createLaunchBrowserPendingIntent(): PendingIntent? {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            putExtra(EXTRA_OPEN_TAB, TAB_BROWSER)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        } ?: return null
        return PendingIntent.getActivity(
            this,
            100,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun stopPlaybackAndSelf() {
        setForegroundState(false)
        isServiceRunning = false
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        runCatching { notificationManager.cancel(NOTIFICATION_ID) }
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Browser Media Player",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun fetchArtworkBitmap(urlString: String): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4000
                readTimeout = 4000
                instanceFollowRedirects = true
            }
            if (conn.responseCode !in 200..299) return null
            val maxBytes = 5 * 1024 * 1024
            if (conn.contentLengthLong > maxBytes) return null
            val bytes = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) return null
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sampleSize = 1
            while (bounds.outWidth / sampleSize > 512 || bounds.outHeight / sampleSize > 512) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        host.stop()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isServiceRunning = false
        setForegroundState(false)
        if (activeInstance === this) {
            activeInstance = null
        }
        runCatching { unregisterReceiver(noisyReceiver) }
        artworkJob?.cancel()
        scope.cancel()
        cachedArtworkBitmap = null
        cachedArtworkUrl = null
        mediaSession.isActive = false
        mediaSession.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

package com.velocitydm.feature.filemanager.viewer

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

internal data class VideoMediaState(
    val active: Boolean = false,
    val title: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1f,
    val isPlaying: Boolean = false,
    val backgroundPlay: Boolean = false,
    val inPipMode: Boolean = false,
    val thumbnail: Bitmap? = null
)

internal object VideoPlaybackNotificationBridge {
    @Volatile
    var state: VideoMediaState = VideoMediaState()

    @Volatile
    var onPlay: (() -> Unit)? = null

    @Volatile
    var onPause: (() -> Unit)? = null

    @Volatile
    var onRewind10s: (() -> Unit)? = null

    @Volatile
    var onForward10s: (() -> Unit)? = null

    @Volatile
    var onSeekToMs: ((Long) -> Unit)? = null

    @Volatile
    var onStop: (() -> Unit)? = null

    fun updateState(context: Context, newState: VideoMediaState) {
        state = newState
        if (newState.active && (newState.backgroundPlay || newState.inPipMode)) {
            VideoPlaybackService.sync(context)
        } else {
            VideoPlaybackService.stop(context)
        }
    }

    fun clear(context: Context) {
        state = VideoMediaState()
        onPlay = null
        onPause = null
        onRewind10s = null
        onForward10s = null
        onSeekToMs = null
        onStop = null
        VideoPlaybackService.stop(context)
    }
}

class VideoPlaybackService : Service() {

    companion object {
        private const val TAG = "VideoPlaybackService"
        private const val CHANNEL_ID = "velocity_video_playback"
        private const val NOTIFICATION_ID = 3002

        private const val ACTION_SYNC = "com.velocitydm.filemanager.video.SYNC"
        private const val ACTION_PLAY = "com.velocitydm.filemanager.video.PLAY"
        private const val ACTION_PAUSE = "com.velocitydm.filemanager.video.PAUSE"
        private const val ACTION_REW = "com.velocitydm.filemanager.video.REW"
        private const val ACTION_FF = "com.velocitydm.filemanager.video.FF"
        private const val ACTION_STOP = "com.velocitydm.filemanager.video.STOP"
        private const val EXTRA_REQUIRE_FOREGROUND = "extra_require_foreground"

        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        private var isRunning = false

        @Volatile
        private var activeInstance: VideoPlaybackService? = null

        fun sync(context: Context) {
            val state = VideoPlaybackNotificationBridge.state
            if (!state.active || (!state.backgroundPlay && !state.inPipMode)) return
            if (!state.isPlaying && !isRunning) return

            val running = activeInstance
            if (isRunning && running != null) {
                mainHandler.post {
                    activeInstance?.updateMediaSessionAndNotification(
                        requireForeground = state.isPlaying && activeInstance?.isInForeground != true
                    )
                }
                return
            }

            val intent = Intent(context, VideoPlaybackService::class.java).apply {
                action = ACTION_SYNC
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                intent.putExtra(EXTRA_REQUIRE_FOREGROUND, true)
                try {
                    context.startForegroundService(intent)
                } catch (e: Exception) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        e is ForegroundServiceStartNotAllowedException
                    ) {
                        Log.w(TAG, "startForegroundService denied from background", e)
                    } else {
                        Log.w(TAG, "startForegroundService failed", e)
                    }
                }
            } else {
                runCatching { context.startService(intent) }
            }
        }

        fun stop(context: Context) {
            if (!isRunning && activeInstance == null) return
            val running = activeInstance
            if (running != null) {
                mainHandler.post { activeInstance?.stopServiceNow() }
                return
            }
            val intent = Intent(context, VideoPlaybackService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }

    private lateinit var mediaSession: MediaSession
    private lateinit var notificationManager: NotificationManager
    private var isInForeground = false
    private var lastNotifTitle: String? = null
    private var lastNotifSubtitle: String? = null
    private var lastNotifPlaying: Boolean? = null
    private var lastNotifThumb: Bitmap? = null

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                mainHandler.post { VideoPlaybackNotificationBridge.onPause?.invoke() }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        activeInstance = this
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()

        mediaSession = MediaSession(this, "VelocityVideoSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    mainHandler.post { VideoPlaybackNotificationBridge.onPlay?.invoke() }
                }

                override fun onPause() {
                    mainHandler.post { VideoPlaybackNotificationBridge.onPause?.invoke() }
                }

                override fun onRewind() {
                    mainHandler.post { VideoPlaybackNotificationBridge.onRewind10s?.invoke() }
                }

                override fun onFastForward() {
                    mainHandler.post { VideoPlaybackNotificationBridge.onForward10s?.invoke() }
                }

                override fun onSeekTo(pos: Long) {
                    mainHandler.post { VideoPlaybackNotificationBridge.onSeekToMs?.invoke(pos) }
                }

                override fun onStop() {
                    mainHandler.post { VideoPlaybackNotificationBridge.onStop?.invoke() }
                    stopServiceNow()
                }
            })
            isActive = true
        }

        val noisyFilter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(noisyReceiver, noisyFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(noisyReceiver, noisyFilter)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val requireFg = intent?.getBooleanExtra(EXTRA_REQUIRE_FOREGROUND, false) == true
        when (intent?.action) {
            ACTION_PLAY -> VideoPlaybackNotificationBridge.onPlay?.invoke()
            ACTION_PAUSE -> VideoPlaybackNotificationBridge.onPause?.invoke()
            ACTION_REW -> VideoPlaybackNotificationBridge.onRewind10s?.invoke()
            ACTION_FF -> VideoPlaybackNotificationBridge.onForward10s?.invoke()
            ACTION_STOP -> {
                if (requireFg && !isInForeground) {
                    attachForegroundSafe(buildNotification(VideoPlaybackNotificationBridge.state))
                }
                VideoPlaybackNotificationBridge.onStop?.invoke()
                stopServiceNow()
                return START_NOT_STICKY
            }
        }
        updateMediaSessionAndNotification(requireFg)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        activeInstance = null
        mainHandler.removeCallbacksAndMessages(null)
        if (isInForeground) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            isInForeground = false
        }
        runCatching { unregisterReceiver(noisyReceiver) }
        runCatching {
            mediaSession.isActive = false
            mediaSession.release()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun attachForegroundSafe(notification: Notification) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isInForeground = true
        }.onFailure { err ->
            Log.w(TAG, "startForeground failed: ${err.message}")
        }
    }

    private fun stopServiceNow() {
        lastNotifTitle = null
        lastNotifSubtitle = null
        lastNotifPlaying = null
        lastNotifThumb = null
        if (isInForeground) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            isInForeground = false
        }
        runCatching { notificationManager.cancel(NOTIFICATION_ID) }
        stopSelf()
    }

    private fun updateMediaSessionAndNotification(requireForeground: Boolean) {
        val state = VideoPlaybackNotificationBridge.state
        if (!state.active || (!state.backgroundPlay && !state.inPipMode)) {
            if (requireForeground && !isInForeground) {
                attachForegroundSafe(buildNotification(state))
            }
            stopServiceNow()
            return
        }

        val pbState = PlaybackState.Builder()
            .setActions(
                PlaybackState.ACTION_PLAY or
                    PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_REWIND or
                    PlaybackState.ACTION_FAST_FORWARD or
                    PlaybackState.ACTION_SEEK_TO or
                    PlaybackState.ACTION_STOP
            )
            .setState(
                if (state.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                state.positionMs.coerceAtLeast(0L),
                if (state.isPlaying) state.speed else 0f
            )
            .build()
        mediaSession.setPlaybackState(pbState)

        val title = state.title.ifBlank { "Velocity Video" }
        val subtitle = when {
            state.inPipMode -> "Picture-in-Picture • Velocity"
            state.backgroundPlay -> "Background Play • Velocity"
            else -> "Velocity Video"
        }

        val metadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, state.durationMs.coerceAtLeast(0L))
            .apply {
                state.thumbnail?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
            }
            .build()
        mediaSession.setMetadata(metadata)

        val contentChanged = title != lastNotifTitle ||
            subtitle != lastNotifSubtitle ||
            state.isPlaying != lastNotifPlaying ||
            state.thumbnail !== lastNotifThumb

        if (!contentChanged && !requireForeground) {
            return
        }

        lastNotifTitle = title
        lastNotifSubtitle = subtitle
        lastNotifPlaying = state.isPlaying
        lastNotifThumb = state.thumbnail

        val notification = buildNotification(state)
        if (state.isPlaying || requireForeground) {
            attachForegroundSafe(notification)
        } else {
            if (isInForeground) {
                runCatching { stopForeground(STOP_FOREGROUND_DETACH) }
                isInForeground = false
            }
            runCatching { notificationManager.notify(NOTIFICATION_ID, notification) }
        }
    }

    private fun buildNotification(state: VideoMediaState): Notification {
        val reopenIntent = Intent(this, FileViewerActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        }
        val contentPi = PendingIntent.getActivity(
            this,
            10,
            reopenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val rewPi = actionPendingIntent(ACTION_REW, 11)
        val playPausePi = actionPendingIntent(if (state.isPlaying) ACTION_PAUSE else ACTION_PLAY, 12)
        val ffPi = actionPendingIntent(ACTION_FF, 13)
        val stopPi = actionPendingIntent(ACTION_STOP, 14)

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val playPauseIcon = if (state.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playPauseTitle = if (state.isPlaying) "Pause" else "Play"
        val title = state.title.ifBlank { "Velocity Video" }
        val subtitle = when {
            state.inPipMode -> "Picture-in-Picture • Velocity"
            state.backgroundPlay -> "Background Play • Velocity"
            else -> "Velocity Video"
        }

        builder
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(contentPi)
            .setDeleteIntent(stopPi)
            .setOngoing(state.isPlaying)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_media_rew),
                    "Rewind 10s",
                    rewPi
                ).build()
            )
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, playPauseIcon),
                    playPauseTitle,
                    playPausePi
                ).build()
            )
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_media_ff),
                    "Forward 10s",
                    ffPi
                ).build()
            )

        state.thumbnail?.let { builder.setLargeIcon(it) }
        return builder.build()
    }

    private fun actionPendingIntent(action: String, reqCode: Int): PendingIntent {
        val intent = Intent(this, VideoPlaybackService::class.java).apply { this.action = action }
        return PendingIntent.getService(
            this,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Video Playback",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Background and Picture-in-Picture video controls"
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(ch)
        }
    }
}

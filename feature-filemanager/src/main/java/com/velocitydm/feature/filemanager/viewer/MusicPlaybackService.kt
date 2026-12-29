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
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

enum class PlayMode {
    OFF,
    LOOP_ALL,
    LOOP_ONE,
    SHUFFLE
}

data class MusicPlayerState(
    val items: List<ViewerPayloadItem> = emptyList(),
    val currentIndex: Int = 0,
    val isPlaying: Boolean = false,
    val isPrepared: Boolean = false,
    val positionMs: Int = 0,
    val durationMs: Int = 0,
    val trackTitle: String = "",
    val trackArtist: String = "",
    val albumArt: Bitmap? = null,
    val playMode: PlayMode = PlayMode.OFF,
    val sleepTimerRemainingSec: Int? = null,
    val sleepTimerTotalSec: Int? = null,
    val sleepEndOfTrack: Boolean = false,
    val lyrics: ParsedLyrics? = null
) {
    val currentItem: ViewerPayloadItem?
        get() = items.getOrNull(currentIndex)
}

class MusicPlaybackController private constructor(private val appContext: Context) {

    companion object {
        @Volatile
        private var instance: MusicPlaybackController? = null

        fun getInstance(context: Context): MusicPlaybackController {
            return instance ?: synchronized(this) {
                instance ?: MusicPlaybackController(context.applicationContext).also { instance = it }
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(MusicPlayerState())
    val state: StateFlow<MusicPlayerState> = _state.asStateFlow()

    private var player: MediaPlayer? = null
    private var positionJob: Job? = null
    private var sleepJob: Job? = null
    private var metadataJob: Job? = null
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null
    @Volatile
    private var hasAudioFocus = false
    @Volatile
    private var pausedByTransientFocusLoss = false
    private var consecutiveErrors = 0

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                pausedByTransientFocusLoss = false
                hasAudioFocus = false
                pauseInternal(abandonFocus = true)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (_state.value.isPlaying) {
                    pausedByTransientFocusLoss = true
                    pauseInternal(abandonFocus = false)
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                runCatching { player?.setVolume(0.25f, 0.25f) }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                runCatching { player?.setVolume(1.0f, 1.0f) }
                if (pausedByTransientFocusLoss) {
                    pausedByTransientFocusLoss = false
                    play()
                }
            }
        }
    }

    private fun requestAudioFocus(): Boolean {
        if (hasAudioFocus) return true
        val req = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener(audioFocusListener, Handler(Looper.getMainLooper()))
            .build()
            .also { audioFocusRequest = it }
        val granted = runCatching {
            audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }.getOrDefault(false)
        hasAudioFocus = granted
        return granted
    }

    private fun abandonAudioFocus() {
        hasAudioFocus = false
        audioFocusRequest?.let { req ->
            runCatching { audioManager.abandonAudioFocusRequest(req) }
        }
    }

    fun loadQueue(items: List<ViewerPayloadItem>, initialIndex: Int) {
        if (items.isEmpty()) return
        val safeIdx = initialIndex.coerceIn(0, items.lastIndex)
        val requested = items[safeIdx]
        val cur = _state.value
        val curItem = cur.currentItem
        // Keep active playback seamless if reopening the same track across File Manager / Simple List
        if (isSameMediaItem(curItem, requested) && player != null) {
            if (items.size == 1 && cur.items.size > 1) {
                val existingIdx = cur.items.indexOfFirst { isSameMediaItem(it, requested) }
                if (existingIdx >= 0) {
                    val updatedList = cur.items.toMutableList()
                    val merged = mergeRicherMediaItem(updatedList[existingIdx], requested)
                    updatedList[existingIdx] = merged
                    _state.update { it.copy(items = updatedList, currentIndex = existingIdx) }
                    return
                }
            }
            val mergedItems = items.toMutableList()
            if (curItem != null) {
                mergedItems[safeIdx] = mergeRicherMediaItem(curItem, requested)
            }
            _state.update { it.copy(items = mergedItems, currentIndex = safeIdx) }
            return
        }
        _state.update {
            it.copy(
                items = items,
                currentIndex = safeIdx,
                playMode = it.playMode
            )
        }
        prepareAndPlay(safeIdx)
    }

    fun selectTrack(index: Int) {
        val list = _state.value.items
        if (index !in list.indices) return
        prepareAndPlay(index)
    }

    fun removeFromQueue(index: Int) {
        val cur = _state.value
        if (index !in cur.items.indices) return
        val newList = cur.items.toMutableList().apply { removeAt(index) }
        if (newList.isEmpty()) {
            stopAndRelease()
            return
        }
        when {
            index < cur.currentIndex -> {
                _state.update { it.copy(items = newList, currentIndex = cur.currentIndex - 1) }
                MusicPlaybackService.sync(appContext)
            }
            index == cur.currentIndex -> {
                val nextIndex = index.coerceAtMost(newList.lastIndex)
                _state.update { it.copy(items = newList, currentIndex = nextIndex) }
                prepareAndPlay(nextIndex, startPositionMs = 0, autoPlay = cur.isPlaying)
            }
            else -> {
                _state.update { it.copy(items = newList) }
                MusicPlaybackService.sync(appContext)
            }
        }
    }

    fun togglePlayPause() {
        val mp = player ?: run {
            val cur = _state.value
            if (cur.items.isNotEmpty()) prepareAndPlay(cur.currentIndex)
            return
        }
        if (_state.value.isPlaying) {
            pause()
        } else {
            play()
        }
    }

    fun play() {
        val mp = player ?: return
        if (!_state.value.isPrepared) return
        if (!requestAudioFocus()) return
        pausedByTransientFocusLoss = false
        runCatching {
            mp.setVolume(1.0f, 1.0f)
            mp.start()
        }
        _state.update { it.copy(isPlaying = true) }
        startPositionTicker()
        MusicPlaybackService.sync(appContext)
    }

    fun pause() {
        pausedByTransientFocusLoss = false
        pauseInternal(abandonFocus = true)
    }

    private fun pauseInternal(abandonFocus: Boolean) {
        val mp = player ?: return
        runCatching { if (mp.isPlaying) mp.pause() }
        _state.update { it.copy(isPlaying = false) }
        positionJob?.cancel()
        if (abandonFocus) {
            abandonAudioFocus()
        }
        MusicPlaybackService.sync(appContext)
    }

    fun seekTo(ms: Int) {
        val target = ms.coerceIn(0, _state.value.durationMs.coerceAtLeast(0))
        _state.update { it.copy(positionMs = target) }
        runCatching { player?.seekTo(target) }
        MusicPlaybackService.sync(appContext)
    }

    fun previous() {
        val cur = _state.value
        if (cur.items.isEmpty()) return
        if (cur.positionMs > 3000) {
            seekTo(0)
            return
        }
        val prevIdx = when {
            cur.currentIndex > 0 -> cur.currentIndex - 1
            cur.playMode == PlayMode.LOOP_ALL -> cur.items.lastIndex
            else -> 0
        }
        prepareAndPlay(prevIdx)
    }

    fun next() {
        val cur = _state.value
        if (cur.items.isEmpty()) return
        val nextIdx = computeNextIndex(cur, manual = true) ?: return
        prepareAndPlay(nextIdx)
    }

    fun cyclePlayMode() {
        val next = when (_state.value.playMode) {
            PlayMode.OFF -> PlayMode.LOOP_ALL
            PlayMode.LOOP_ALL -> PlayMode.LOOP_ONE
            PlayMode.LOOP_ONE -> PlayMode.SHUFFLE
            PlayMode.SHUFFLE -> PlayMode.OFF
        }
        _state.update { it.copy(playMode = next) }
    }

    fun setSleepTimerMinutes(minutes: Int) {
        sleepJob?.cancel()
        when {
            minutes == 0 -> {
                _state.update {
                    it.copy(
                        sleepTimerRemainingSec = null,
                        sleepTimerTotalSec = null,
                        sleepEndOfTrack = false
                    )
                }
            }
            minutes < 0 -> {
                _state.update {
                    it.copy(
                        sleepTimerRemainingSec = null,
                        sleepTimerTotalSec = null,
                        sleepEndOfTrack = true
                    )
                }
            }
            else -> {
                val totalSec = minutes * 60
                _state.update {
                    it.copy(
                        sleepTimerRemainingSec = totalSec,
                        sleepTimerTotalSec = totalSec,
                        sleepEndOfTrack = false
                    )
                }
                sleepJob = scope.launch {
                    var remaining = totalSec
                    while (remaining > 0) {
                        delay(1000L)
                        remaining--
                        _state.update { it.copy(sleepTimerRemainingSec = remaining) }
                    }
                    pause()
                    _state.update {
                        it.copy(
                            sleepTimerRemainingSec = null,
                            sleepTimerTotalSec = null,
                            sleepEndOfTrack = false
                        )
                    }
                }
            }
        }
    }

    fun stopAndRelease(notifyService: Boolean = true) {
        positionJob?.cancel()
        sleepJob?.cancel()
        metadataJob?.cancel()
        pausedByTransientFocusLoss = false
        consecutiveErrors = 0
        abandonAudioFocus()
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        _state.value = MusicPlayerState()
        if (notifyService) {
            MusicPlaybackService.stop(appContext)
        }
    }

    fun refreshCurrentMetadata() {
        val cur = _state.value
        if (cur.currentItem == null) return
        prepareAndPlay(
            index = cur.currentIndex,
            startPositionMs = cur.positionMs,
            autoPlay = cur.isPlaying
        )
    }

    private fun loadTrackMetadataAsync(index: Int, item: ViewerPayloadItem) {
        metadataJob?.cancel()
        metadataJob = scope.launch(Dispatchers.IO) {
            var title = item.displayName.substringBeforeLast('.')
            var artistLine = ""
            var artBitmap: Bitmap? = null
            runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    val file = item.localPath?.let { File(it) }
                    if (file != null && file.exists()) {
                        retriever.setDataSource(file.absolutePath)
                    } else if (!item.contentUri.isNullOrBlank() &&
                        !item.contentUri.startsWith("http", ignoreCase = true)
                    ) {
                        retriever.setDataSource(appContext, Uri.parse(item.contentUri))
                    }
                    title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                        ?.takeIf { it.isNotBlank() } ?: title
                    val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                    artistLine = listOfNotNull(artist, album)
                        .filter { it.isNotBlank() }
                        .joinToString(" • ")
                    val artBytes = retriever.embeddedPicture
                    artBitmap = artBytes?.let { MusicMetadataHelper.decodeSampledBitmap(it, 512) }
                } finally {
                    runCatching { retriever.release() }
                }
            }
            val parsedLyrics = LyricsParser.findLyricsForItem(appContext, item)
            _state.update {
                if (it.currentIndex == index) {
                    it.copy(
                        trackTitle = title,
                        trackArtist = artistLine,
                        albumArt = artBitmap,
                        lyrics = parsedLyrics
                    )
                } else it
            }
            MusicPlaybackService.sync(appContext)
        }
    }

    private fun prepareAndPlay(
        index: Int,
        startPositionMs: Int = 0,
        autoPlay: Boolean = true
    ) {
        VideoPlaybackNotificationBridge.clear(appContext)
        val item = _state.value.items.getOrNull(index) ?: return
        positionJob?.cancel()
        metadataJob?.cancel()

        _state.update {
            it.copy(
                currentIndex = index,
                isPrepared = false,
                isPlaying = false,
                positionMs = startPositionMs,
                durationMs = 0,
                trackTitle = item.displayName.substringBeforeLast('.'),
                trackArtist = "",
                albumArt = null,
                lyrics = null
            )
        }

        loadTrackMetadataAsync(index, item)

        val mp = player ?: MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            setWakeMode(appContext, PowerManager.PARTIAL_WAKE_LOCK)
            player = this
        }

        val effectiveAutoPlay = autoPlay && requestAudioFocus()

        runCatching {
            mp.reset()
            val file = item.localPath?.let { File(it) }
            if (file != null && file.exists()) {
                mp.setDataSource(file.absolutePath)
            } else {
                val uri = Uri.parse(item.contentUri ?: error("Missing audio URI"))
                val isHttp = uri.scheme.equals("http", ignoreCase = true) ||
                    uri.scheme.equals("https", ignoreCase = true)
                if (isHttp && item.httpHeaders.isNotEmpty()) {
                    mp.setDataSource(appContext, uri, item.httpHeaders)
                } else {
                    mp.setDataSource(appContext, uri)
                }
            }
            mp.setOnPreparedListener { ready ->
                consecutiveErrors = 0
                val dur = ready.duration.coerceAtLeast(0)
                val safeSeek = startPositionMs.coerceIn(0, dur)
                if (safeSeek > 0) {
                    runCatching { ready.seekTo(safeSeek) }
                }
                val startNow = effectiveAutoPlay && hasAudioFocus
                _state.update {
                    it.copy(
                        isPrepared = true,
                        durationMs = dur,
                        positionMs = safeSeek,
                        isPlaying = startNow
                    )
                }
                if (startNow) {
                    runCatching {
                        ready.setVolume(1.0f, 1.0f)
                        ready.start()
                    }
                    startPositionTicker()
                }
                MusicPlaybackService.sync(appContext)
            }
            mp.setOnCompletionListener {
                onTrackCompleted()
            }
            mp.setOnErrorListener { _, what, extra ->
                Log.w("MusicPlayback", "MediaPlayer error what=$what extra=$extra on ${item.displayName}")
                handlePlaybackError()
                true
            }
            mp.prepareAsync()
        }.onFailure { err ->
            Log.w("MusicPlayback", "Failed preparing ${item.displayName}: ${err.message}")
            handlePlaybackError()
        }
    }

    private fun handlePlaybackError() {
        positionJob?.cancel()
        consecutiveErrors++
        val cur = _state.value
        val canAdvance = cur.items.size > 1 &&
            cur.playMode != PlayMode.LOOP_ONE &&
            consecutiveErrors < cur.items.size
        if (canAdvance) {
            val nextIdx = computeNextIndex(cur, manual = false)
            if (nextIdx != null && nextIdx != cur.currentIndex) {
                prepareAndPlay(nextIdx)
                return
            }
        }
        _state.update { it.copy(isPlaying = false, isPrepared = false) }
        abandonAudioFocus()
        MusicPlaybackService.sync(appContext)
    }

    private fun onTrackCompleted() {
        val cur = _state.value
        if (cur.sleepEndOfTrack) {
            _state.update {
                it.copy(
                    isPlaying = false,
                    positionMs = it.durationMs,
                    sleepEndOfTrack = false
                )
            }
            positionJob?.cancel()
            MusicPlaybackService.sync(appContext)
            return
        }
        if (cur.playMode == PlayMode.LOOP_ONE) {
            runCatching {
                player?.seekTo(0)
                player?.start()
            }
            _state.update { it.copy(positionMs = 0, isPlaying = true) }
            MusicPlaybackService.sync(appContext)
            return
        }
        val nextIdx = computeNextIndex(cur, manual = false)
        if (nextIdx != null) {
            prepareAndPlay(nextIdx)
        } else {
            _state.update { it.copy(isPlaying = false, positionMs = it.durationMs) }
            positionJob?.cancel()
            MusicPlaybackService.sync(appContext)
        }
    }

    private fun computeNextIndex(cur: MusicPlayerState, manual: Boolean): Int? {
        if (cur.items.isEmpty()) return null
        return when (cur.playMode) {
            PlayMode.SHUFFLE -> {
                if (cur.items.size == 1) 0
                else (cur.items.indices - cur.currentIndex).random()
            }
            PlayMode.LOOP_ALL -> (cur.currentIndex + 1) % cur.items.size
            PlayMode.LOOP_ONE, PlayMode.OFF -> {
                if (cur.currentIndex < cur.items.lastIndex) cur.currentIndex + 1
                else if (manual && cur.items.size > 1) 0
                else null
            }
        }
    }

    private fun startPositionTicker() {
        positionJob?.cancel()
        positionJob = scope.launch {
            while (_state.value.isPlaying && _state.value.isPrepared) {
                val pos = runCatching { player?.currentPosition ?: _state.value.positionMs }
                    .getOrDefault(_state.value.positionMs)
                _state.update { it.copy(positionMs = pos) }
                delay(200L)
            }
        }
    }
}

class MusicPlaybackService : Service() {

    companion object {
        private const val TAG = "MusicPlaybackService"
        private const val CHANNEL_ID = "velocity_music_playback"
        private const val NOTIFICATION_ID = 3001

        private const val ACTION_SYNC = "com.velocitydm.filemanager.music.SYNC"
        private const val ACTION_PLAY = "com.velocitydm.filemanager.music.PLAY"
        private const val ACTION_PAUSE = "com.velocitydm.filemanager.music.PAUSE"
        private const val ACTION_NEXT = "com.velocitydm.filemanager.music.NEXT"
        private const val ACTION_PREV = "com.velocitydm.filemanager.music.PREV"
        private const val ACTION_STOP = "com.velocitydm.filemanager.music.STOP"
        private const val EXTRA_REQUIRE_FOREGROUND = "extra_require_foreground"

        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        private var isRunning = false

        @Volatile
        private var activeInstance: MusicPlaybackService? = null

        fun sync(context: Context) {
            val controller = MusicPlaybackController.getInstance(context)
            val state = controller.state.value
            if (state.currentItem == null) return
            if (!state.isPlaying && !isRunning) return

            val runningInstance = activeInstance
            if (isRunning && runningInstance != null) {
                mainHandler.post {
                    activeInstance?.updateMediaSessionAndNotification(state.isPlaying && activeInstance?.isInForeground != true)
                }
                return
            }

            val intent = Intent(context, MusicPlaybackService::class.java).apply {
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
            val runningInstance = activeInstance
            if (runningInstance != null) {
                mainHandler.post { activeInstance?.stopServiceNow() }
                return
            }
            val intent = Intent(context, MusicPlaybackService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }

    private lateinit var controller: MusicPlaybackController
    private lateinit var mediaSession: MediaSession
    private lateinit var notificationManager: NotificationManager
    private var isInForeground = false

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                controller.pause()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        activeInstance = this
        controller = MusicPlaybackController.getInstance(this)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()

        mediaSession = MediaSession(this, "VelocityMusicSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = this@MusicPlaybackService.controller.play()
                override fun onPause() = this@MusicPlaybackService.controller.pause()
                override fun onSkipToNext() = this@MusicPlaybackService.controller.next()
                override fun onSkipToPrevious() = this@MusicPlaybackService.controller.previous()
                override fun onSeekTo(pos: Long) = this@MusicPlaybackService.controller.seekTo(pos.toInt())
                override fun onStop() = this@MusicPlaybackService.controller.stopAndRelease()
            })
            isActive = true
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(
                noisyReceiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                Context.RECEIVER_NOT_EXPORTED
            )
        } else {
            registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val requireFg = intent?.getBooleanExtra(EXTRA_REQUIRE_FOREGROUND, false) == true
        when (intent?.action) {
            ACTION_PLAY -> controller.play()
            ACTION_PAUSE -> controller.pause()
            ACTION_NEXT -> controller.next()
            ACTION_PREV -> controller.previous()
            ACTION_STOP -> {
                if (requireFg && !isInForeground) {
                    attachForegroundSafe(buildNotification(controller.state.value))
                }
                controller.stopAndRelease(notifyService = false)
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
        if (isInForeground) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            isInForeground = false
        }
        runCatching { notificationManager.cancel(NOTIFICATION_ID) }
        stopSelf()
    }

    private fun updateMediaSessionAndNotification(requireForeground: Boolean) {
        val state = controller.state.value
        val curItem = state.currentItem
        if (curItem == null) {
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
                    PlaybackState.ACTION_SKIP_TO_NEXT or
                    PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackState.ACTION_SEEK_TO or
                    PlaybackState.ACTION_STOP
            )
            .setState(
                if (state.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                state.positionMs.toLong(),
                if (state.isPlaying) 1f else 0f
            )
            .build()
        mediaSession.setPlaybackState(pbState)

        val metadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, state.trackTitle.ifBlank { curItem.displayName })
            .putString(MediaMetadata.METADATA_KEY_ARTIST, state.trackArtist)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, state.durationMs.toLong())
            .apply {
                state.albumArt?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
            }
            .build()
        mediaSession.setMetadata(metadata)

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

    private fun buildNotification(state: MusicPlayerState): Notification {
        val reopenIntent = Intent(this, FileViewerActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        }
        val contentPi = PendingIntent.getActivity(
            this,
            0,
            reopenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevPi = actionPendingIntent(ACTION_PREV, 1)
        val playPausePi = actionPendingIntent(if (state.isPlaying) ACTION_PAUSE else ACTION_PLAY, 2)
        val nextPi = actionPendingIntent(ACTION_NEXT, 3)
        val stopPi = actionPendingIntent(ACTION_STOP, 4)

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val playPauseIcon = if (state.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playPauseTitle = if (state.isPlaying) "Pause" else "Play"

        builder
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(state.trackTitle.ifBlank { state.currentItem?.displayName ?: "Music" })
            .setContentText(state.trackArtist.ifBlank { "Velocity Music" })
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
                    Icon.createWithResource(this, android.R.drawable.ic_media_previous),
                    "Previous",
                    prevPi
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
                    Icon.createWithResource(this, android.R.drawable.ic_media_next),
                    "Next",
                    nextPi
                ).build()
            )

        state.albumArt?.let { builder.setLargeIcon(it) }
        return builder.build()
    }

    private fun actionPendingIntent(action: String, reqCode: Int): PendingIntent {
        val intent = Intent(this, MusicPlaybackService::class.java).apply { this.action = action }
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
                "Music Playback",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Background audio playback controls"
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(ch)
        }
    }
}

internal fun isSameMediaItem(a: ViewerPayloadItem?, b: ViewerPayloadItem?): Boolean {
    if (a == null || b == null) return false
    val aLocal = a.localPath?.takeIf { it.isNotBlank() }
    val bLocal = b.localPath?.takeIf { it.isNotBlank() }
    if (aLocal != null && bLocal != null) {
        return aLocal == bLocal
    }
    val aUri = a.contentUri?.takeIf { it.isNotBlank() }
    val bUri = b.contentUri?.takeIf { it.isNotBlank() }
    if (aUri != null && bUri != null && aUri == bUri) {
        return true
    }
    if (a.displayName.equals(b.displayName, ignoreCase = true)) {
        val aLocalName = aLocal?.let { File(it).name }
        val bLocalName = bLocal?.let { File(it).name }
        val aIsMedia = aUri?.startsWith("content://media/", ignoreCase = true) == true
        val bIsMedia = bUri?.startsWith("content://media/", ignoreCase = true) == true
        if ((aLocal != null && bIsMedia && aLocalName.equals(b.displayName, ignoreCase = true)) ||
            (bLocal != null && aIsMedia && bLocalName.equals(a.displayName, ignoreCase = true))
        ) {
            return true
        }
    }
    return false
}

internal fun mergeRicherMediaItem(existing: ViewerPayloadItem, incoming: ViewerPayloadItem): ViewerPayloadItem {
    val bestLocal = incoming.localPath?.takeIf { it.isNotBlank() } ?: existing.localPath
    val bestContent = incoming.contentUri?.takeIf { it.isNotBlank() } ?: existing.contentUri
    return incoming.copy(
        localPath = bestLocal,
        contentUri = bestContent,
        isReadOnly = if (!bestLocal.isNullOrBlank()) {
            existing.isReadOnly && incoming.isReadOnly
        } else {
            incoming.isReadOnly
        }
    )
}

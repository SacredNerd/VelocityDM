package com.velocitydm.feature.filemanager.viewer

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.util.LruCache
import android.util.Size
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.Toast
import androidx.media3.common.AudioAttributes as Media3AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ClosedCaptionOff
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.viewinterop.AndroidView
import com.velocitydm.core.ui.components.NeoPopBadge
import com.velocitydm.core.ui.components.NeoPopButton
import com.velocitydm.core.ui.theme.NeoPopTypography
import com.velocitydm.core.ui.theme.ObsidianColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

private enum class VideoFitMode(val label: String) {
    FIT("FIT"),
    FILL("FILL"),
    STRETCH("STRETCH")
}

enum class VideoOrientationMode(val label: String) {
    AUTO("AUTO"),
    LANDSCAPE("LANDSCAPE"),
    PORTRAIT("PORTRAIT")
}

private val sharedStreamingOkHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
}

data class MediaTrackOption(
    val group: Tracks.Group,
    val trackIndex: Int,
    val label: String,
    val isSelected: Boolean
)

class VideoTrackBridge {
    var audioTracks by mutableStateOf<List<MediaTrackOption>>(emptyList())
    var subtitleTracks by mutableStateOf<List<MediaTrackOption>>(emptyList())
    var subtitlesVisible by mutableStateOf(true)
    var orientationMode by mutableStateOf(VideoOrientationMode.AUTO)
    var controlsInteractionTick by mutableIntStateOf(0)
    var selectAudioTrack: ((MediaTrackOption) -> Unit)? = null
    var selectSubtitleTrack: ((MediaTrackOption) -> Unit)? = null
    var disableSubtitles: (() -> Unit)? = null
    var applyExternalSubtitle: ((File) -> Unit)? = null
    var selectOrientationMode: ((VideoOrientationMode) -> Unit)? = null
    var togglePlayPause: (() -> Unit)? = null
    var play: (() -> Unit)? = null
    var pause: (() -> Unit)? = null
    var seekByMs: ((Int) -> Unit)? = null
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun VideoPlayerPane(
    items: List<ViewerPayloadItem>,
    currentIndex: Int,
    onIndexChange: (Int) -> Unit,
    showControls: Boolean,
    isLocked: Boolean = false,
    onLockedChange: (Boolean) -> Unit = {},
    onToggleControls: () -> Unit,
    onHideControls: () -> Unit,
    onOpenWithExternal: () -> Unit,
    trackBridge: VideoTrackBridge? = null,
    isInPictureInPictureMode: Boolean = false,
    isMenuOpen: Boolean = false,
    onPlaybackStateChanged: (isPlaying: Boolean, aspectRatio: Float, backgroundPlay: Boolean) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    val item = items.getOrNull(currentIndex) ?: items.firstOrNull() ?: return
    val hasSiblings = items.size > 1
    val currentVideoKey = remember(item) { VideoPlaybackPrefs.videoKey(item.localPath, item.contentUri) }
    val initialPrefs = remember(context) { VideoPlaybackPrefs.loadState(context, null) }

    var exoPlayer by remember { mutableStateOf<ExoPlayer?>(null) }
    var isPrepared by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var isMuted by remember { mutableStateOf(initialPrefs.isMuted) }
    var backgroundPlay by remember { mutableStateOf(initialPrefs.backgroundPlay) }
    var speed by remember { mutableFloatStateOf(initialPrefs.speed) }
    var durationMs by remember { mutableIntStateOf(0) }
    var positionMs by remember { mutableIntStateOf(0) }
    var videoAspect by remember { mutableFloatStateOf(16f / 9f) }
    var isHorizontalVideo by remember(item) { mutableStateOf(true) }
    var userOverrodeFitMode by remember(item) { mutableStateOf(false) }
    var fitMode by remember(item) {
        mutableStateOf(
            VideoFitMode.entries.firstOrNull {
                it.name == VideoPlaybackPrefs.loadFitMode(context, isHorizontal = true)
            } ?: VideoFitMode.FILL
        )
    }
    var orientationMode by remember { mutableStateOf(VideoOrientationMode.AUTO) }
    var showUnlockOverlay by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var surfaceViewRef by remember { mutableStateOf<SurfaceView?>(null) }
    var lastSeekWallMs by remember { mutableStateOf(0L) }
    var externalSubtitleOverride by remember(item) { mutableStateOf<File?>(null) }

    // Audio & Subtitle tracks
    var audioTracks by remember { mutableStateOf<List<MediaTrackOption>>(emptyList()) }
    var subtitleTracks by remember { mutableStateOf<List<MediaTrackOption>>(emptyList()) }
    var subtitlesVisible by remember { mutableStateOf(initialPrefs.subtitlesVisible) }
    var currentSubtitleText by remember { mutableStateOf<String?>(null) }

    var containerWidthPx by remember { mutableIntStateOf(1) }
    var containerHeightPx by remember { mutableIntStateOf(1) }
    var controlsInteractionTick by remember { mutableIntStateOf(0) }
    var isScrubbingSeekBar by remember { mutableStateOf(false) }
    var previewScrubPositionMs by remember { mutableStateOf<Int?>(null) }
    var scrubDragFraction by remember { mutableStateOf<Float?>(null) }
    var previewScrubBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var notificationThumb by remember(item) { mutableStateOf<Bitmap?>(null) }

    val supportsSeekFramePreview = remember(context, item, isInPictureInPictureMode) {
        if (isInPictureInPictureMode || Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) {
            false
        } else {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val capableHardware = (am?.isLowRamDevice != true) && Runtime.getRuntime().availableProcessors() >= 4
            val hasLocalFile = item.localPath?.let { File(it) }?.let { it.exists() && it.isFile } == true
            val hasLocalUri = !item.contentUri.isNullOrBlank() &&
                !item.contentUri.startsWith("http", ignoreCase = true)
            capableHardware && (hasLocalFile || hasLocalUri)
        }
    }

    val scrubPreviewCache = remember(item) { object : LruCache<Int, Bitmap>(32) {} }
    var scrubRetriever by remember(item) { mutableStateOf<MediaMetadataRetriever?>(null) }
    var scrubDispatcher by remember(item) { mutableStateOf<kotlinx.coroutines.ExecutorCoroutineDispatcher?>(null) }

    DisposableEffect(item, supportsSeekFramePreview) {
        if (!supportsSeekFramePreview) {
            scrubRetriever = null
            scrubDispatcher = null
            return@DisposableEffect onDispose {}
        }
        val dispatcher = Executors.newSingleThreadExecutor { r ->
            Thread(r, "VelocityScrubPreview").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        scrubDispatcher = dispatcher
        val retriever = MediaMetadataRetriever()
        val opened = runCatching {
            val file = item.localPath?.let { File(it) }?.takeIf { it.exists() && it.isFile }
            if (file != null) {
                retriever.setDataSource(file.absolutePath)
                true
            } else if (!item.contentUri.isNullOrBlank()) {
                retriever.setDataSource(context, Uri.parse(item.contentUri))
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (opened) {
            scrubRetriever = retriever
        } else {
            runCatching { retriever.release() }
            scrubRetriever = null
        }
        onDispose {
            scrubRetriever = null
            scrubDispatcher = null
            runCatching {
                Thread {
                    runCatching { retriever.release() }
                    runCatching { dispatcher.close() }
                }.start()
            }
        }
    }

    LaunchedEffect(previewScrubPositionMs, isScrubbingSeekBar, supportsSeekFramePreview, scrubRetriever, durationMs) {
        val targetMs = previewScrubPositionMs
        if (!isScrubbingSeekBar || targetMs == null || !supportsSeekFramePreview || durationMs <= 0) {
            if (!isScrubbingSeekBar) {
                previewScrubBitmap = null
            }
            return@LaunchedEffect
        }
        val stepMs = (durationMs / 180).coerceIn(500, 2500)
        val bucketMs = (targetMs / stepMs) * stepMs
        val cached = synchronized(scrubPreviewCache) { scrubPreviewCache.get(bucketMs) }
        if (cached != null) {
            previewScrubBitmap = cached
            return@LaunchedEffect
        }
        val ret = scrubRetriever ?: return@LaunchedEffect
        val disp = scrubDispatcher ?: return@LaunchedEffect
        delay(35L)
        val bmp = withContext(disp) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                runCatching {
                    ret.getScaledFrameAtTime(
                        bucketMs.toLong() * 1000L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        320,
                        180
                    )
                }.getOrNull()
            } else {
                null
            }
        }
        if (bmp != null) {
            synchronized(scrubPreviewCache) { scrubPreviewCache.put(bucketMs, bmp) }
            previewScrubBitmap = bmp
        }
    }

    // Gesture HUD states
    var seekHudText by remember { mutableStateOf<String?>(null) }
    var seekHudZone by remember { mutableIntStateOf(0) } // -1 left, 0 center play/pause, 1 right
    var gestureHudLabel by remember { mutableStateOf<String?>(null) }
    var gestureHudIsBrightness by remember { mutableStateOf(true) }

    fun applyRequestedOrientation(mode: VideoOrientationMode, aspect: Float = videoAspect) {
        val target = when (mode) {
            VideoOrientationMode.AUTO -> if (aspect > 1f) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }
            VideoOrientationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            VideoOrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
        activity?.requestedOrientation = target
    }

    // Keep screen awake while video is playing so display never dims mid-playback
    DisposableEffect(activity, isPlaying) {
        val win = activity?.window
        if (isPlaying) {
            win?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            win?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        surfaceViewRef?.keepScreenOn = isPlaying
        onDispose {
            win?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            surfaceViewRef?.keepScreenOn = false
        }
    }

    // Restore orientation when leaving video player
    DisposableEffect(activity) {
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // Persist global video player options whenever changed
    LaunchedEffect(speed, subtitlesVisible, isMuted, backgroundPlay) {
        VideoPlaybackPrefs.savePlayerOptions(
            context = context,
            speed = speed,
            subtitlesVisible = subtitlesVisible,
            isMuted = isMuted,
            backgroundPlay = backgroundPlay
        )
    }

    // Load thumbnail once if background play or PiP needs notification artwork
    LaunchedEffect(item, backgroundPlay, isInPictureInPictureMode) {
        if ((backgroundPlay || isInPictureInPictureMode) && notificationThumb == null) {
            notificationThumb = loadVideoThumbnailBitmap(context, item)
        }
    }

    // Notify host Activity of playback, aspect, and background-play state for PiP
    LaunchedEffect(isPlaying, videoAspect, backgroundPlay) {
        onPlaybackStateChanged(isPlaying, videoAspect, backgroundPlay)
    }

    // Save current video position when app is paused/backgrounded, and pause on stop unless background play or PiP is active
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, exoPlayer, currentVideoKey, backgroundPlay, activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                val exo = exoPlayer ?: return@LifecycleEventObserver
                val cur = exo.currentPosition.coerceAtLeast(0L)
                val dur = exo.duration.coerceAtLeast(0L)
                VideoPlaybackPrefs.savePosition(context, currentVideoKey, cur, dur)
                if (event == Lifecycle.Event.ON_STOP &&
                    !backgroundPlay &&
                    activity?.isInPictureInPictureMode != true &&
                    exo.isPlaying
                ) {
                    exo.pause()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(context) {
        val extractorsFactory = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setConstantBitrateSeekingAlwaysEnabled(true)
        val renderersFactory = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 30_000, 250, 500)
            .setTargetBufferBytes(32 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val exo = ExoPlayer.Builder(context, renderersFactory)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(context, extractorsFactory))
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setAudioAttributes(
                Media3AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true
            )
            .build()
        exo.setSeekParameters(SeekParameters.PREVIOUS_SYNC)
        exoPlayer = exo
        onDispose {
            runCatching { exo.release() }
            exoPlayer = null
        }
    }

    // Inspect video resolution early & set landscape/portrait automatically
    LaunchedEffect(item) {
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            runCatching {
                val file = item.localPath?.let { File(it) }
                if (file != null && file.exists()) {
                    retriever.setDataSource(file.absolutePath)
                } else if (!item.contentUri.isNullOrBlank() &&
                    !item.contentUri.startsWith("http", ignoreCase = true)
                ) {
                    retriever.setDataSource(context, Uri.parse(item.contentUri))
                }
                val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                val (effW, effH) = if (rot == 90 || rot == 270) rawH to rawW else rawW to rawH
                if (effW > 0 && effH > 0) {
                    val computedAspect = effW.toFloat() / effH.toFloat()
                    withContext(Dispatchers.Main) {
                        videoAspect = computedAspect
                        if (orientationMode == VideoOrientationMode.AUTO) {
                            applyRequestedOrientation(VideoOrientationMode.AUTO, computedAspect)
                        }
                    }
                }
            }
            runCatching { retriever.release() }
        }
    }

    DisposableEffect(exoPlayer, item, externalSubtitleOverride) {
        val exo = exoPlayer ?: return@DisposableEffect onDispose {}
        errorMessage = null
        isPrepared = false
        isPlaying = false
        positionMs = 0
        durationMs = 0
        audioTracks = emptyList()
        subtitleTracks = emptyList()
        currentSubtitleText = null

        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                val vw = videoSize.width
                val vh = videoSize.height
                if (vw > 0 && vh > 0) {
                    val computedAspect = (vw.toFloat() * videoSize.pixelWidthHeightRatio) / vh.toFloat()
                    videoAspect = computedAspect
                    val horizontal = vw >= vh
                    isHorizontalVideo = horizontal
                    if (!userOverrodeFitMode) {
                        val savedName = VideoPlaybackPrefs.loadFitMode(context, isHorizontal = horizontal)
                        fitMode = VideoFitMode.entries.firstOrNull { it.name == savedName }
                            ?: if (horizontal) VideoFitMode.FILL else VideoFitMode.FIT
                    }
                    if (orientationMode == VideoOrientationMode.AUTO) {
                        applyRequestedOrientation(VideoOrientationMode.AUTO, computedAspect)
                    }
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    isPrepared = true
                    durationMs = exo.duration.coerceAtLeast(0L).toInt()
                    exo.setPlaybackSpeed(speed)
                } else if (playbackState == Player.STATE_ENDED) {
                    VideoPlaybackPrefs.savePosition(context, currentVideoKey, 0L, exo.duration.coerceAtLeast(0L))
                    if (hasSiblings && currentIndex < items.lastIndex) {
                        onIndexChange(currentIndex + 1)
                    } else {
                        isPlaying = false
                        positionMs = durationMs
                    }
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (playing) {
                    MusicPlaybackController.getInstance(context).stopAndRelease()
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                val aud = mutableListOf<MediaTrackOption>()
                val sub = mutableListOf<MediaTrackOption>()
                for (group in tracks.groups) {
                    when (group.type) {
                        C.TRACK_TYPE_AUDIO -> {
                            for (i in 0 until group.length) {
                                val fmt = group.getTrackFormat(i)
                                val rawLang = fmt.language?.takeIf { it.isNotBlank() && it != "und" }?.uppercase()
                                val lbl = fmt.label?.takeIf { it.isNotBlank() }
                                    ?: rawLang?.let { "Audio ($it)" }
                                    ?: "Audio Track ${aud.size + 1}"
                                aud.add(MediaTrackOption(group, i, lbl, group.isTrackSelected(i)))
                            }
                        }
                        C.TRACK_TYPE_TEXT -> {
                            for (i in 0 until group.length) {
                                val fmt = group.getTrackFormat(i)
                                val rawLang = fmt.language?.takeIf { it.isNotBlank() && it != "und" }?.uppercase()
                                val lbl = fmt.label?.takeIf { it.isNotBlank() }
                                    ?: rawLang?.let { "Subtitles ($it)" }
                                    ?: "Subtitle ${sub.size + 1}"
                                sub.add(MediaTrackOption(group, i, lbl, group.isTrackSelected(i)))
                            }
                        }
                    }
                }
                audioTracks = aud
                subtitleTracks = sub
            }

            override fun onCues(cueGroup: CueGroup) {
                val joined = cueGroup.cues
                    .mapNotNull { it.text?.toString()?.trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString("\n")
                currentSubtitleText = joined.ifEmpty { null }
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.e("VelocityVideo", "Playback error: ${error.errorCodeName}", error)
                exo.stop()
                errorMessage = error.localizedMessage ?: "Cannot play video (${error.errorCodeName})"
                isPlaying = false
            }
        }

        exo.addListener(listener)
        surfaceViewRef?.let { exo.setVideoSurfaceView(it) }

        val file = item.localPath?.let { File(it) }
        val mediaUri = if (file != null && file.exists()) {
            Uri.fromFile(file)
        } else {
            Uri.parse(item.contentUri ?: "")
        }

        val subConfigs = mutableListOf<MediaItem.SubtitleConfiguration>()
        val overrideSub = externalSubtitleOverride
        if (overrideSub != null && overrideSub.exists()) {
            subConfigs.add(
                MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(overrideSub))
                    .setMimeType(MimeTypes.APPLICATION_SUBRIP)
                    .setLabel("Downloaded SRT")
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()
            )
        }
        if (file != null && file.exists()) {
            val parent = file.parentFile
            val base = file.nameWithoutExtension
            val candidates = listOf(
                "$base.srt" to MimeTypes.APPLICATION_SUBRIP,
                "$base.vtt" to MimeTypes.TEXT_VTT,
                "$base.ass" to MimeTypes.TEXT_SSA,
                "$base.ssa" to MimeTypes.TEXT_SSA
            )
            candidates.forEach { (name, mime) ->
                val subFile = File(parent, name)
                if (subFile.exists() && subFile.isFile && subFile.absolutePath != overrideSub?.absolutePath) {
                    subConfigs.add(
                        MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(subFile))
                            .setMimeType(mime)
                            .setLabel(name.substringAfterLast('.').uppercase())
                            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            .build()
                    )
                }
            }
        }

        val cleanStreamUrl = mediaUri.toString().substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        val isHlsStream = cleanStreamUrl.endsWith(".m3u8") ||
            item.mimeType.equals(MimeTypes.APPLICATION_M3U8, ignoreCase = true) ||
            item.mimeType.equals("application/x-mpegurl", ignoreCase = true)

        val mediaItemBuilder = MediaItem.Builder()
            .setUri(mediaUri)
            .setSubtitleConfigurations(subConfigs)
        if (isHlsStream) {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }
        val mediaItem = mediaItemBuilder.build()

        val isHttpStream = mediaUri.scheme.equals("http", ignoreCase = true) ||
            mediaUri.scheme.equals("https", ignoreCase = true)
        val uaHeader = item.httpHeaders.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
            ?.value
            ?: "VelocityDM/1.0"
        val defaultHttpHeaders = item.httpHeaders.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
        val httpDataSourceFactory = OkHttpDataSource.Factory(sharedStreamingOkHttpClient)
            .setUserAgent(uaHeader)
            .setDefaultRequestProperties(defaultHttpHeaders)
        val streamCache = if (isHttpStream && !isHlsStream) {
            runCatching { StreamMediaCache.getCache(context) }.getOrNull()
        } else {
            null
        }
        val upstreamFactory = if (streamCache != null) {
            CacheDataSource.Factory()
                .setCache(streamCache)
                .setUpstreamDataSourceFactory(httpDataSourceFactory)
                .setCacheWriteDataSinkFactory(
                    CacheDataSink.Factory()
                        .setCache(streamCache)
                        .setFragmentSize(CacheDataSink.DEFAULT_FRAGMENT_SIZE)
                )
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } else {
            httpDataSourceFactory
        }
        val dataSourceFactory = DefaultDataSource.Factory(context, upstreamFactory)

        val baseExtractors = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setConstantBitrateSeekingAlwaysEnabled(true)
        val mediaSource = DefaultMediaSourceFactory(
            dataSourceFactory,
            SeekableMkvExtractorsFactory(
                delegate = baseExtractors,
                localFile = file,
                streamUrl = mediaUri.toString(),
                httpHeaders = item.httpHeaders,
                okHttpClient = sharedStreamingOkHttpClient
            )
        ).createMediaSource(mediaItem)

        val savedForItem = VideoPlaybackPrefs.loadState(context, currentVideoKey)
        val resumePosMs = savedForItem.positionMs

        exo.trackSelectionParameters = exo.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subtitlesVisible)
            .build()
        exo.volume = if (isMuted) 0f else 1f
        exo.setPlaybackSpeed(speed)
        if (resumePosMs > 2_000L) {
            positionMs = resumePosMs.toInt()
            exo.setMediaSource(mediaSource, resumePosMs)
            seekHudZone = 0
            seekHudText = "RESUMED ${formatDurationMs(resumePosMs.toInt())}"
        } else {
            exo.setMediaSource(mediaSource)
        }
        exo.prepare()
        exo.playWhenReady = true
        MusicPlaybackController.getInstance(context).stopAndRelease()

        onDispose {
            val cur = exo.currentPosition.coerceAtLeast(0L)
            val dur = exo.duration.coerceAtLeast(0L)
            VideoPlaybackPrefs.savePosition(context, currentVideoKey, cur, dur)
            exo.removeListener(listener)
        }
    }

    fun seekVideoTo(targetMs: Int) {
        val clamped = targetMs.coerceIn(0, durationMs.coerceAtLeast(0))
        positionMs = clamped
        lastSeekWallMs = System.currentTimeMillis()
        val exo = exoPlayer ?: return
        exo.seekTo(clamped.toLong())
        VideoPlaybackPrefs.savePosition(context, currentVideoKey, clamped.toLong(), exo.duration.coerceAtLeast(0L))
        if (backgroundPlay || isInPictureInPictureMode) {
            val cur = VideoPlaybackNotificationBridge.state
            if (cur.active) {
                VideoPlaybackNotificationBridge.updateState(
                    context,
                    cur.copy(positionMs = clamped.toLong(), durationMs = exo.duration.coerceAtLeast(0L))
                )
            }
        }
    }

    // Sync track & orientation state/callbacks to triple-dot menu bridge
    LaunchedEffect(trackBridge, audioTracks, subtitleTracks, subtitlesVisible, orientationMode, exoPlayer, currentIndex, hasSiblings) {
        val bridge = trackBridge ?: return@LaunchedEffect
        bridge.audioTracks = audioTracks
        bridge.subtitleTracks = subtitleTracks
        bridge.subtitlesVisible = subtitlesVisible
        bridge.orientationMode = orientationMode
        bridge.selectOrientationMode = { mode ->
            orientationMode = mode
            applyRequestedOrientation(mode)
            seekHudZone = 0
            seekHudText = mode.label
        }
        bridge.selectAudioTrack = { tr ->
            exoPlayer?.let { exo ->
                exo.trackSelectionParameters = exo.trackSelectionParameters
                    .buildUpon()
                    .setOverrideForType(TrackSelectionOverride(tr.group.mediaTrackGroup, tr.trackIndex))
                    .build()
            }
        }
        bridge.selectSubtitleTrack = { tr ->
            subtitlesVisible = true
            exoPlayer?.let { exo ->
                exo.trackSelectionParameters = exo.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(tr.group.mediaTrackGroup, tr.trackIndex))
                    .build()
            }
        }
        bridge.disableSubtitles = {
            subtitlesVisible = false
            currentSubtitleText = null
            exoPlayer?.let { exo ->
                exo.trackSelectionParameters = exo.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
            }
        }
        bridge.applyExternalSubtitle = { srtFile ->
            val curPos = exoPlayer?.currentPosition ?: positionMs.toLong()
            val dur = exoPlayer?.duration?.coerceAtLeast(0L) ?: durationMs.toLong()
            VideoPlaybackPrefs.savePosition(context, currentVideoKey, curPos, dur)
            subtitlesVisible = true
            externalSubtitleOverride = srtFile
        }
        bridge.togglePlayPause = {
            val exo = exoPlayer
            if (exo != null) {
                if (exo.isPlaying) {
                    exo.pause()
                } else {
                    MusicPlaybackController.getInstance(context).stopAndRelease()
                    exo.play()
                }
            }
        }
        bridge.play = {
            exoPlayer?.let { exo ->
                MusicPlaybackController.getInstance(context).stopAndRelease()
                exo.play()
            }
        }
        bridge.pause = {
            exoPlayer?.pause()
        }
        bridge.seekByMs = { deltaMs ->
            val exo = exoPlayer
            if (exo != null) {
                val dur = exo.duration.coerceAtLeast(0L).toInt()
                val cur = exo.currentPosition.coerceAtLeast(0L).toInt()
                val next = if (dur > 0) (cur + deltaMs).coerceIn(0, dur) else (cur + deltaMs).coerceAtLeast(0)
                seekVideoTo(next)
                seekHudZone = if (deltaMs < 0) -1 else 1
                seekHudText = if (deltaMs < 0) "-10s" else "+10s"
            }
        }
    }

    // Bind active VideoPlayerPane callbacks to background/PiP notification service
    DisposableEffect(context, exoPlayer, item, currentVideoKey) {
        VideoPlaybackNotificationBridge.onPlay = {
            exoPlayer?.let { exo ->
                MusicPlaybackController.getInstance(context).stopAndRelease()
                exo.play()
            }
        }
        VideoPlaybackNotificationBridge.onPause = {
            exoPlayer?.pause()
        }
        VideoPlaybackNotificationBridge.onRewind10s = {
            exoPlayer?.let { exo ->
                val dur = exo.duration.coerceAtLeast(0L).toInt()
                val cur = exo.currentPosition.coerceAtLeast(0L).toInt()
                val next = if (dur > 0) (cur - 10_000).coerceIn(0, dur) else (cur - 10_000).coerceAtLeast(0)
                seekVideoTo(next)
            }
        }
        VideoPlaybackNotificationBridge.onForward10s = {
            exoPlayer?.let { exo ->
                val dur = exo.duration.coerceAtLeast(0L).toInt()
                val cur = exo.currentPosition.coerceAtLeast(0L).toInt()
                val next = if (dur > 0) (cur + 10_000).coerceIn(0, dur) else (cur + 10_000).coerceAtLeast(0)
                seekVideoTo(next)
            }
        }
        VideoPlaybackNotificationBridge.onSeekToMs = { targetMs ->
            seekVideoTo(targetMs.toInt())
        }
        VideoPlaybackNotificationBridge.onStop = {
            exoPlayer?.pause()
            backgroundPlay = false
        }
        onDispose {
            VideoPlaybackNotificationBridge.clear(context)
        }
    }

    LaunchedEffect(item, isPrepared, isPlaying, backgroundPlay, isInPictureInPictureMode, speed, notificationThumb) {
        val exo = exoPlayer
        VideoPlaybackNotificationBridge.updateState(
            context,
            VideoMediaState(
                active = true,
                title = item.displayName.substringBeforeLast('.'),
                positionMs = exo?.currentPosition?.coerceAtLeast(0L) ?: positionMs.toLong(),
                durationMs = exo?.duration?.coerceAtLeast(0L) ?: durationMs.toLong(),
                speed = speed,
                isPlaying = isPlaying,
                backgroundPlay = backgroundPlay,
                inPipMode = isInPictureInPictureMode,
                thumbnail = notificationThumb
            )
        )
    }

    LaunchedEffect(isPlaying, isPrepared, currentVideoKey, backgroundPlay, isInPictureInPictureMode) {
        var tick = 0
        while (isPlaying && isPrepared) {
            if (System.currentTimeMillis() - lastSeekWallMs > 1_000L) {
                val curLong = exoPlayer?.currentPosition ?: positionMs.toLong()
                val durLong = exoPlayer?.duration?.coerceAtLeast(0L) ?: durationMs.toInt().toLong()
                positionMs = curLong.toInt()
                durationMs = durLong.toInt()
                tick++
                if (tick % 8 == 0) {
                    VideoPlaybackPrefs.savePosition(context, currentVideoKey, curLong, durLong)
                }
                if ((backgroundPlay || isInPictureInPictureMode) && tick % 4 == 0) {
                    VideoPlaybackNotificationBridge.updateState(
                        context,
                        VideoPlaybackNotificationBridge.state.copy(
                            positionMs = curLong,
                            durationMs = durLong,
                            isPlaying = true
                        )
                    )
                }
            }
            delay(250L)
        }
    }

    // Auto-hide controls while playing; pause timer while user is interacting with controls, scrubbing, or menus
    val externalInteractionTick = trackBridge?.controlsInteractionTick ?: 0
    LaunchedEffect(showControls, isPlaying, isLocked, controlsInteractionTick, externalInteractionTick, isScrubbingSeekBar, isMenuOpen) {
        if (showControls && isPlaying && !isLocked && !isScrubbingSeekBar && !isMenuOpen) {
            delay(4000L)
            onHideControls()
        }
    }

    // Auto-hide unlock pill when locked
    LaunchedEffect(isLocked, showUnlockOverlay) {
        if (isLocked && showUnlockOverlay) {
            delay(2500L)
            showUnlockOverlay = false
        }
    }

    LaunchedEffect(isLocked) {
        if (!isLocked) {
            showUnlockOverlay = false
        }
    }

    LaunchedEffect(seekHudText) {
        if (seekHudText != null) {
            delay(650L)
            seekHudText = null
        }
    }

    LaunchedEffect(gestureHudLabel) {
        if (gestureHudLabel != null) {
            delay(900L)
            gestureHudLabel = null
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianColors.Background)
            .clipToBounds()
            .onSizeChanged {
                containerWidthPx = it.width.coerceAtLeast(1)
                containerHeightPx = it.height.coerceAtLeast(1)
            }
            .pointerInput(currentIndex, durationMs, isPlaying, isLocked, isInPictureInPictureMode) {
                detectTapGestures(
                    onTap = {
                        if (isInPictureInPictureMode) return@detectTapGestures
                        if (isLocked) {
                            showUnlockOverlay = !showUnlockOverlay
                        } else {
                            onToggleControls()
                        }
                    },
                    onDoubleTap = { offset ->
                        if (isInPictureInPictureMode) return@detectTapGestures
                        if (isLocked) {
                            showUnlockOverlay = true
                            return@detectTapGestures
                        }
                        val third = containerWidthPx / 3f
                        when {
                            offset.x < third -> {
                                val next = (positionMs - 10_000).coerceAtLeast(0)
                                seekVideoTo(next)
                                seekHudZone = -1
                                seekHudText = "-10s"
                            }
                            offset.x > third * 2f -> {
                                val next = (positionMs + 10_000).coerceAtMost(durationMs.coerceAtLeast(0))
                                seekVideoTo(next)
                                seekHudZone = 1
                                seekHudText = "+10s"
                            }
                            else -> {
                                val exo = exoPlayer ?: return@detectTapGestures
                                if (isPlaying) {
                                    exo.pause()
                                    seekHudText = "PAUSED"
                                } else {
                                    MusicPlaybackController.getInstance(context).stopAndRelease()
                                    exo.play()
                                    seekHudText = "PLAY"
                                }
                                seekHudZone = 0
                            }
                        }
                    }
                )
            }
            .pointerInput(activity, audioManager, isLocked, isInPictureInPictureMode) {
                var activeSide = 0
                var brightnessAcc = -1f
                var volumeAcc = 0f
                val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

                detectVerticalDragGestures(
                    onDragStart = { startOffset ->
                        if (isInPictureInPictureMode) {
                            activeSide = 0
                            return@detectVerticalDragGestures
                        }
                        if (isLocked) {
                            activeSide = 0
                            showUnlockOverlay = true
                            return@detectVerticalDragGestures
                        }
                        val xFrac = startOffset.x / containerWidthPx.toFloat()
                        activeSide = when {
                            xFrac <= 0.15f -> -1
                            xFrac >= 0.85f -> 1
                            else -> 0
                        }
                        if (activeSide == -1) {
                            val curAttr = activity?.window?.attributes?.screenBrightness ?: -1f
                            brightnessAcc = if (curAttr in 0f..1f) {
                                curAttr
                            } else {
                                runCatching {
                                    Settings.System.getInt(
                                        context.contentResolver,
                                        Settings.System.SCREEN_BRIGHTNESS
                                    ) / 255f
                                }.getOrDefault(0.5f).coerceIn(0.05f, 1f)
                            }
                        } else if (activeSide == 1) {
                            volumeAcc = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                        }
                    },
                    onDragEnd = { activeSide = 0 },
                    onDragCancel = { activeSide = 0 },
                    onVerticalDrag = { _, dragAmount ->
                        if (activeSide == 0) return@detectVerticalDragGestures
                        val normDelta = -dragAmount / (containerHeightPx.toFloat() * 0.65f)
                        if (activeSide == -1) {
                            brightnessAcc = (brightnessAcc + normDelta).coerceIn(0.02f, 1f)
                            activity?.window?.let { win ->
                                val lp = win.attributes
                                lp.screenBrightness = brightnessAcc
                                win.attributes = lp
                            }
                            gestureHudIsBrightness = true
                            gestureHudLabel = "${(brightnessAcc * 100).toInt()}%"
                        } else if (activeSide == 1) {
                            volumeAcc = (volumeAcc + normDelta * maxVol).coerceIn(0f, maxVol.toFloat())
                            val targetVol = volumeAcc.toInt().coerceIn(0, maxVol)
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                            gestureHudIsBrightness = false
                            gestureHudLabel = "${((targetVol.toFloat() / maxVol) * 100).toInt()}%"
                        }
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        if (errorMessage != null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(24.dp)
            ) {
                Text("VIDEO PLAYBACK ERROR", style = NeoPopTypography.HeadlineMedium)
                Text(errorMessage!!, style = NeoPopTypography.BodyMedium, textAlign = TextAlign.Center)
                NeoPopButton(
                    onClick = onOpenWithExternal,
                    faceColor = ObsidianColors.ElectricMint,
                    edgeColor = ObsidianColors.ElectricMintDim,
                    bottomEdgeColor = ObsidianColors.ElectricMintDim,
                    height = 44.dp,
                    modifier = Modifier.width(200.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = ObsidianColors.Background, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        "OPEN WITH...",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.Background)
                    )
                }
            }
        } else {
            val safeAspect = videoAspect.coerceIn(0.25f, 3.5f)
            val surfaceMod = when (fitMode) {
                VideoFitMode.FIT -> {
                    val containerAspect = if (maxHeight > 0.dp) maxWidth / maxHeight else 16f / 9f
                    if (safeAspect > containerAspect) {
                        Modifier.width(maxWidth).height(maxWidth / safeAspect)
                    } else {
                        Modifier.height(maxHeight).width(maxHeight * safeAspect)
                    }
                }
                VideoFitMode.FILL -> {
                    val containerAspect = if (maxHeight > 0.dp) maxWidth / maxHeight else 16f / 9f
                    if (safeAspect > containerAspect) {
                        Modifier.height(maxHeight).width(maxHeight * safeAspect)
                    } else {
                        Modifier.width(maxWidth).height(maxWidth / safeAspect)
                    }
                }
                VideoFitMode.STRETCH -> Modifier.fillMaxSize()
            }

            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        keepScreenOn = isPlaying
                        surfaceViewRef = this
                        exoPlayer?.setVideoSurfaceView(this)
                    }
                },
                update = { sv ->
                    sv.keepScreenOn = isPlaying
                    if (surfaceViewRef !== sv) {
                        surfaceViewRef = sv
                        exoPlayer?.setVideoSurfaceView(sv)
                    }
                },
                modifier = surfaceMod
            )
        }

        // Timed-text / SRT Subtitle Overlay (no background box, larger readable font with shadow)
        if (subtitlesVisible && !currentSubtitleText.isNullOrBlank()) {
            Text(
                text = currentSubtitleText!!,
                style = NeoPopTypography.BodyMedium.copy(
                    color = ObsidianColors.PureWhite,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp,
                    lineHeight = 24.sp,
                    shadow = Shadow(
                        color = Color.Black,
                        offset = Offset(1.5f, 1.5f),
                        blurRadius = 6f
                    )
                ),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(
                        WindowInsets.navigationBars
                            .union(WindowInsets.displayCutout)
                            .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                    )
                    .padding(
                        start = 24.dp,
                        end = 24.dp,
                        bottom = if (showControls) 96.dp else 28.dp
                    )
            )
        }

        // Double-tap / Resume HUD (-10s | Play/Pause/Resume | +10s) — larger icons, no background or border
        seekHudText?.let { txt ->
            val hudAlign = when (seekHudZone) {
                -1 -> Alignment.CenterStart
                1 -> Alignment.CenterEnd
                else -> Alignment.Center
            }
            val hudIcon = when {
                seekHudZone == -1 -> Icons.Default.Replay10
                seekHudZone == 1 -> Icons.Default.Forward10
                txt == "LOCKED" -> Icons.Default.Lock
                txt == "UNLOCKED" -> Icons.Default.LockOpen
                txt == "LANDSCAPE" || txt == "PORTRAIT" || txt == "AUTO" -> Icons.Default.ScreenRotation
                txt == "FIT" || txt == "FILL" || txt == "STRETCH" -> Icons.Default.AspectRatio
                txt.endsWith("x") -> null
                txt == "PAUSED" -> Icons.Default.Pause
                txt == "PLAY" || txt.startsWith("RESUMED") -> Icons.Default.PlayArrow
                isPlaying -> Icons.Default.PlayArrow
                else -> Icons.Default.Pause
            }
            Row(
                modifier = Modifier
                    .align(hudAlign)
                    .padding(horizontal = 32.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (hudIcon != null) {
                    Icon(
                        hudIcon,
                        contentDescription = null,
                        tint = ObsidianColors.ElectricMint,
                        modifier = Modifier.size(34.dp)
                    )
                }
                Text(
                    text = txt,
                    style = NeoPopTypography.LabelUppercase.copy(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = ObsidianColors.PureWhite,
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.85f),
                            offset = Offset(1.5f, 1.5f),
                            blurRadius = 6f
                        )
                    )
                )
            }
        }

        // Swipe Brightness / Volume HUD
        gestureHudLabel?.let { label ->
            val hudShape = RoundedCornerShape(14.dp)
            val accent = if (gestureHudIsBrightness) ObsidianColors.NeoGold else ObsidianColors.CellularCyan
            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(hudShape)
                    .background(ObsidianColors.Background.copy(alpha = 0.75f), hudShape)
                    .border(1.dp, accent.copy(alpha = 0.7f), hudShape)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    if (gestureHudIsBrightness) Icons.Default.Brightness6 else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = label,
                    style = NeoPopTypography.LabelUppercase.copy(fontSize = 13.sp, color = ObsidianColors.PureWhite)
                )
            }
        }

        // Lock screen floating Unlock pill
        androidx.compose.animation.AnimatedVisibility(
            visible = !isInPictureInPictureMode && isLocked && showUnlockOverlay && errorMessage == null,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(220)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(
                    WindowInsets.navigationBars
                        .union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                )
                .padding(bottom = 28.dp)
        ) {
            val unlockShape = RoundedCornerShape(22.dp)
            Row(
                modifier = Modifier
                    .clip(unlockShape)
                    .background(ObsidianColors.Background.copy(alpha = 0.55f), unlockShape)
                    .border(1.dp, ObsidianColors.ElectricMint.copy(alpha = 0.7f), unlockShape)
                    .clickable {
                        onLockedChange(false)
                        showUnlockOverlay = false
                        seekHudZone = 0
                        seekHudText = "UNLOCKED"
                    }
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Default.LockOpen,
                    contentDescription = "Unlock",
                    tint = ObsidianColors.ElectricMint,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "UNLOCK",
                    style = NeoPopTypography.LabelUppercase.copy(
                        fontSize = 12.sp,
                        color = ObsidianColors.PureWhite
                    )
                )
            }
        }

        // Transparent, Non-Invasive Media Controls (centered transport, grouped utilities)
        val controlTextShadow = Shadow(
            color = Color.Black.copy(alpha = 0.85f),
            offset = Offset(1f, 1f),
            blurRadius = 4f
        )
        androidx.compose.animation.AnimatedVisibility(
            visible = !isInPictureInPictureMode && showControls && !isLocked && errorMessage == null,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(240)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(
                    WindowInsets.navigationBars
                        .union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                )
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent(PointerEventPass.Initial)
                                controlsInteractionTick++
                            }
                        }
                    },
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Capable-device frame preview / scrub timestamp popup above SeekBar
                val activePreviewMs = previewScrubPositionMs
                val activeDragFrac = scrubDragFraction
                if (isScrubbingSeekBar && activePreviewMs != null && activeDragFrac != null) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp)
                    ) {
                        val cardWidthDp = if (previewScrubBitmap != null) 136.dp else 72.dp
                        val clampedCenterFraction = activeDragFrac.coerceIn(0f, 1f)
                        val offsetX = ((maxWidth - cardWidthDp) * clampedCenterFraction).coerceAtLeast(0.dp)
                        val thumbBmp = previewScrubBitmap
                        val cardShape = RoundedCornerShape(8.dp)
                        Column(
                            modifier = Modifier
                                .offset(x = offsetX)
                                .width(cardWidthDp)
                                .clip(cardShape)
                                .background(ObsidianColors.ElevatedCard.copy(alpha = 0.92f), cardShape)
                                .border(1.5.dp, ObsidianColors.ElectricMint, cardShape),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            if (thumbBmp != null) {
                                Image(
                                    bitmap = thumbBmp.asImageBitmap(),
                                    contentDescription = formatDurationMs(activePreviewMs),
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(76.dp)
                                )
                            }
                            Text(
                                text = formatDurationMs(activePreviewMs),
                                style = NeoPopTypography.MetricSmall.copy(
                                    fontSize = 11.sp,
                                    color = ObsidianColors.ElectricMint
                                ),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                // Seekbar flanked by current position and total duration
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = formatDurationMs(previewScrubPositionMs ?: positionMs),
                        style = NeoPopTypography.MetricSmall.copy(
                            fontSize = 11.sp,
                            color = if (previewScrubPositionMs != null) ObsidianColors.ElectricMint else ObsidianColors.PureWhite,
                            shadow = controlTextShadow
                        ),
                        maxLines = 1
                    )
                    SlimVideoSeekBar(
                        positionMs = positionMs,
                        durationMs = durationMs,
                        onPreviewPositionMs = { previewScrubPositionMs = it },
                        onDragStateChange = { active, frac ->
                            isScrubbingSeekBar = active
                            scrubDragFraction = frac
                            controlsInteractionTick++
                        },
                        onSeek = { target ->
                            controlsInteractionTick++
                            seekVideoTo(target)
                        },
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = formatDurationMs(durationMs),
                        style = NeoPopTypography.MetricSmall.copy(
                            fontSize = 11.sp,
                            color = ObsidianColors.OffWhite,
                            shadow = controlTextShadow
                        ),
                        maxLines = 1
                    )
                }

                // Centered transport controls + grouped utilities on left & right
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                ) {
                    // Left group: Screen Lock + Audio Mute + Background Play
                    Row(
                        modifier = Modifier.align(Alignment.CenterStart),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        IconButton(
                            onClick = {
                                onLockedChange(true)
                                showUnlockOverlay = true
                                seekHudZone = 0
                                seekHudText = "LOCKED"
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.Default.Lock,
                                "Lock Controls",
                                tint = ObsidianColors.PureWhite,
                                modifier = Modifier.size(19.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                isMuted = !isMuted
                                val vol = if (isMuted) 0f else 1f
                                exoPlayer?.volume = vol
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                "Mute",
                                tint = if (isMuted) ObsidianColors.CoralRed else ObsidianColors.PureWhite,
                                modifier = Modifier.size(19.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                backgroundPlay = !backgroundPlay
                                seekHudZone = 0
                                seekHudText = if (backgroundPlay) "BACKGROUND PLAY ON" else "BACKGROUND PLAY OFF"
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.Default.Headphones,
                                "Background Play",
                                tint = if (backgroundPlay) ObsidianColors.ElectricMint else ObsidianColors.PureWhite,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }

                    // Center group: Prev/-10s, Play/Pause, Next/+10s
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (hasSiblings) {
                            IconButton(
                                onClick = { if (currentIndex > 0) onIndexChange(currentIndex - 1) },
                                enabled = currentIndex > 0,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    Icons.Default.SkipPrevious,
                                    "Previous Video",
                                    tint = if (currentIndex > 0) ObsidianColors.PureWhite else ObsidianColors.MutedText,
                                    modifier = Modifier.size(25.dp)
                                )
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    val next = (positionMs - 10_000).coerceAtLeast(0)
                                    seekVideoTo(next)
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    Icons.Default.Replay10,
                                    "-10s",
                                    tint = ObsidianColors.PureWhite,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(ObsidianColors.ElectricMint)
                                .clickable {
                                    val exo = exoPlayer ?: return@clickable
                                    if (isPlaying) {
                                        exo.pause()
                                    } else {
                                        MusicPlaybackController.getInstance(context).stopAndRelease()
                                        exo.play()
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = ObsidianColors.Background,
                                modifier = Modifier.size(26.dp)
                            )
                        }

                        if (hasSiblings) {
                            IconButton(
                                onClick = { if (currentIndex < items.lastIndex) onIndexChange(currentIndex + 1) },
                                enabled = currentIndex < items.lastIndex,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    Icons.Default.SkipNext,
                                    "Next Video",
                                    tint = if (currentIndex < items.lastIndex) ObsidianColors.PureWhite else ObsidianColors.MutedText,
                                    modifier = Modifier.size(25.dp)
                                )
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    val next = (positionMs + 10_000).coerceAtMost(durationMs)
                                    seekVideoTo(next)
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    Icons.Default.Forward10,
                                    "+10s",
                                    tint = ObsidianColors.PureWhite,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }

                    // Right group: Fit Mode, Manual Orientation, Playback Speed
                    Row(
                        modifier = Modifier.align(Alignment.CenterEnd),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        // Fit / Fill / Stretch Toggle
                        IconButton(
                            onClick = {
                                val next = VideoFitMode.entries[(fitMode.ordinal + 1) % VideoFitMode.entries.size]
                                fitMode = next
                                userOverrodeFitMode = true
                                VideoPlaybackPrefs.saveFitMode(context, isHorizontalVideo, next.name)
                                seekHudZone = 0
                                seekHudText = next.label
                            },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                Icons.Default.AspectRatio,
                                "Fit Mode (${fitMode.label})",
                                tint = if (fitMode == VideoFitMode.FIT) ObsidianColors.PureWhite else ObsidianColors.ElectricMint,
                                modifier = Modifier.size(19.dp)
                            )
                        }

                        // Manual Orientation Toggle (Landscape <-> Portrait)
                        IconButton(
                            onClick = {
                                val isNowLandscape = containerWidthPx >= containerHeightPx
                                val nextMode = if (isNowLandscape) {
                                    VideoOrientationMode.PORTRAIT
                                } else {
                                    VideoOrientationMode.LANDSCAPE
                                }
                                orientationMode = nextMode
                                applyRequestedOrientation(nextMode)
                                seekHudZone = 0
                                seekHudText = nextMode.label
                            },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                Icons.Default.ScreenRotation,
                                "Orientation (${orientationMode.label})",
                                tint = if (orientationMode == VideoOrientationMode.AUTO) ObsidianColors.PureWhite else ObsidianColors.ElectricMint,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        // Persisted Speed Pill
                        val speeds = listOf(1f, 1.25f, 1.5f, 1.75f, 2f, 0.5f, 0.75f)
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .clickable {
                                    val next = speeds[(speeds.indexOf(speed) + 1) % speeds.size]
                                    speed = next
                                    exoPlayer?.setPlaybackSpeed(next)
                                    VideoPlaybackPrefs.savePlayerOptions(
                                        context = context,
                                        speed = next,
                                        subtitlesVisible = subtitlesVisible,
                                        isMuted = isMuted,
                                        backgroundPlay = backgroundPlay
                                    )
                                    seekHudZone = 0
                                    seekHudText = "${next}x"
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        ) {
                            Text(
                                "${speed}x",
                                style = NeoPopTypography.MetricSmall.copy(
                                    fontSize = 11.sp,
                                    color = ObsidianColors.CellularCyan,
                                    shadow = controlTextShadow
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SlimVideoSeekBar(
    positionMs: Int,
    durationMs: Int,
    onPreviewPositionMs: (Int?) -> Unit = {},
    onDragStateChange: (Boolean, Float?) -> Unit = { _, _ -> },
    onSeek: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val liveFraction = if (durationMs > 0) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val fraction = dragFraction ?: liveFraction
    var widthPx by remember { mutableIntStateOf(1) }
    val currentDuration by rememberUpdatedState(durationMs)
    val currentLiveFraction by rememberUpdatedState(liveFraction)
    val currentOnPreview by rememberUpdatedState(onPreviewPositionMs)
    val currentOnDragStateChange by rememberUpdatedState(onDragStateChange)
    val currentOnSeek by rememberUpdatedState(onSeek)

    Box(
        modifier = modifier
            .height(28.dp)
            .onSizeChanged { widthPx = it.width.coerceAtLeast(1) }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val dur = currentDuration
                    val w = widthPx
                    if (dur > 0 && w > 1) {
                        val f = (offset.x / w.toFloat()).coerceIn(0f, 1f)
                        currentOnSeek((f * dur.toDouble()).toInt())
                    }
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { _ ->
                        val dur = currentDuration
                        if (dur > 0 && widthPx > 1) {
                            val startF = currentLiveFraction
                            dragFraction = startF
                            currentOnDragStateChange(true, startF)
                            currentOnPreview((startF * dur.toDouble()).toInt())
                        }
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        val dur = currentDuration
                        val w = widthPx
                        if (dur > 0 && w > 1) {
                            val base = dragFraction ?: currentLiveFraction
                            val next = (base + dragAmount / w.toFloat()).coerceIn(0f, 1f)
                            dragFraction = next
                            currentOnDragStateChange(true, next)
                            currentOnPreview((next * dur.toDouble()).toInt())
                        }
                    },
                    onDragEnd = {
                        val dur = currentDuration
                        val f = dragFraction
                        dragFraction = null
                        currentOnDragStateChange(false, null)
                        currentOnPreview(null)
                        if (dur > 0 && f != null) {
                            currentOnSeek((f * dur.toDouble()).toInt())
                        }
                    },
                    onDragCancel = {
                        dragFraction = null
                        currentOnDragStateChange(false, null)
                        currentOnPreview(null)
                    }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(ObsidianColors.PureWhite.copy(alpha = 0.24f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(ObsidianColors.ElectricMint)
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction)
                .height(10.dp),
            contentAlignment = Alignment.CenterEnd
        ) {
            Box(
                modifier = Modifier
                    .size(if (dragFraction != null) 13.dp else 10.dp)
                    .clip(CircleShape)
                    .background(ObsidianColors.ElectricMint)
            )
        }
    }
}

private object VideoThumbnailCache {
    private val cache = object : LruCache<String, Bitmap>(48) {}

    fun get(key: String): Bitmap? = synchronized(cache) { cache.get(key) }

    fun put(key: String, bmp: Bitmap) {
        synchronized(cache) { cache.put(key, bmp) }
    }
}

private suspend fun loadVideoThumbnailBitmap(
    context: Context,
    item: ViewerPayloadItem
): Bitmap? = withContext(Dispatchers.IO) {
    val key = item.localPath?.takeIf { it.isNotBlank() } ?: item.contentUri?.takeIf { it.isNotBlank() } ?: return@withContext null
    VideoThumbnailCache.get(key)?.let { return@withContext it }

    val bmp = runCatching {
        if (!item.localPath.isNullOrBlank()) {
            val file = File(item.localPath)
            if (file.exists()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ThumbnailUtils.createVideoThumbnail(file, Size(240, 136), null)
                } else {
                    @Suppress("DEPRECATION")
                    ThumbnailUtils.createVideoThumbnail(file.absolutePath, android.provider.MediaStore.Images.Thumbnails.MINI_KIND)
                }
            } else {
                null
            }
        } else if (!item.contentUri.isNullOrBlank() && !item.contentUri.startsWith("http", ignoreCase = true)) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, Uri.parse(item.contentUri))
                retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.frameAtTime
            } finally {
                runCatching { retriever.release() }
            }
        } else {
            null
        }
    }.getOrNull()

    if (bmp != null) {
        VideoThumbnailCache.put(key, bmp)
    }
    bmp
}

@Composable
fun VideoPlaylistBottomSheet(
    items: List<ViewerPayloadItem>,
    currentIndex: Int,
    onSelectVideo: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler(onBack = onDismiss)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dragOffsetX = remember { Animatable(0f) }
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 96.dp.toPx() }
    val drawerShape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianColors.Scrim.copy(alpha = 0.25f))
            .clickable(onClick = onDismiss)
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .fillMaxWidth(0.30f)
                .offset { IntOffset(dragOffsetX.value.roundToInt(), 0) }
                .clip(drawerShape)
                .background(ObsidianColors.ElevatedCard.copy(alpha = 0.72f), drawerShape)
                .border(1.dp, ObsidianColors.HairlineBorder, drawerShape)
                .clickable(enabled = false) {}
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { _, dragAmount ->
                            val next = (dragOffsetX.value + dragAmount).coerceAtLeast(0f)
                            scope.launch { dragOffsetX.snapTo(next) }
                        },
                        onDragEnd = {
                            scope.launch {
                                if (dragOffsetX.value > dismissThresholdPx) {
                                    onDismiss()
                                } else {
                                    dragOffsetX.animateTo(0f, spring())
                                }
                            }
                        },
                        onDragCancel = {
                            scope.launch { dragOffsetX.animateTo(0f, spring()) }
                        }
                    )
                }
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.End
                    )
                )
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "PLAYLIST",
                        style = NeoPopTypography.HeadlineMedium.copy(fontSize = 12.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${items.size} VIDEOS",
                        style = NeoPopTypography.LabelUppercase.copy(
                            fontSize = 9.sp,
                            color = ObsidianColors.ElectricMint
                        )
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(26.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = ObsidianColors.MutedText,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            HorizontalDivider(color = ObsidianColors.HairlineBorder, thickness = 1.dp)

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                itemsIndexed(items) { idx, item ->
                    val isCurrent = idx == currentIndex
                    val rowShape = RoundedCornerShape(8.dp)
                    val thumbKey = item.localPath ?: item.contentUri ?: item.displayName
                    val thumbBitmap by produceState<Bitmap?>(
                        initialValue = VideoThumbnailCache.get(thumbKey),
                        key1 = thumbKey
                    ) {
                        value = loadVideoThumbnailBitmap(context, item)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(rowShape)
                            .background(
                                if (isCurrent) ObsidianColors.ElectricMint.copy(alpha = 0.16f)
                                else ObsidianColors.SubtleSurface.copy(alpha = 0.65f),
                                rowShape
                            )
                            .border(
                                1.dp,
                                if (isCurrent) ObsidianColors.ElectricMint else ObsidianColors.HairlineBorder,
                                rowShape
                            )
                            .clickable {
                                onSelectVideo(idx)
                                onDismiss()
                            }
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(34.dp)
                                .height(24.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(ObsidianColors.Background)
                                .border(
                                    1.dp,
                                    if (isCurrent) ObsidianColors.ElectricMint.copy(alpha = 0.7f)
                                    else ObsidianColors.HairlineBorder,
                                    RoundedCornerShape(5.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (thumbBitmap != null) {
                                Image(
                                    bitmap = thumbBitmap!!.asImageBitmap(),
                                    contentDescription = item.displayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Movie,
                                    contentDescription = null,
                                    tint = if (isCurrent) ObsidianColors.ElectricMint else ObsidianColors.CellularCyan,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = item.displayName.substringBeforeLast('.'),
                                style = NeoPopTypography.TitleMedium.copy(
                                    fontSize = 11.sp,
                                    lineHeight = 13.sp,
                                    color = if (isCurrent) ObsidianColors.ElectricMint else ObsidianColors.PureWhite
                                ),
                                softWrap = true,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "#${idx + 1}",
                                style = NeoPopTypography.MetricSmall.copy(
                                    fontSize = 9.sp,
                                    color = if (isCurrent) ObsidianColors.ElectricMint else ObsidianColors.MutedText
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AudioPlayerPane(
    items: List<ViewerPayloadItem>,
    initialIndex: Int,
    onTitleChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val controller = remember(context) { MusicPlaybackController.getInstance(context) }
    val state by controller.state.collectAsStateWithLifecycle()

    LaunchedEffect(items, initialIndex) {
        controller.loadQueue(items, initialIndex)
    }

    LaunchedEffect(state.currentItem?.displayName) {
        state.currentItem?.displayName?.let(onTitleChange)
    }

    var showLyrics by remember { mutableStateOf(false) }
    var showSleepTimerPopup by remember { mutableStateOf(false) }

    val controlsAlpha = remember { Animatable(1f) }
    LaunchedEffect(showLyrics) {
        if (showLyrics) {
            controlsAlpha.snapTo(0.12f)
            controlsAlpha.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 850, easing = FastOutSlowInEasing)
            )
        } else {
            controlsAlpha.animateTo(1f, animationSpec = tween(250))
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianColors.Background)
    ) {
        // Full-page blurred album art background when lyrics are open
        androidx.compose.animation.AnimatedVisibility(
            visible = showLyrics,
            enter = fadeIn(tween(420)),
            exit = fadeOut(tween(280)),
            modifier = Modifier.matchParentSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (state.albumArt != null) {
                    Image(
                        bitmap = state.albumArt!!.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = 1.15f
                                scaleY = 1.15f
                            }
                            .then(
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                    Modifier.blur(28.dp)
                                } else {
                                    Modifier
                                }
                            )
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to ObsidianColors.Background.copy(alpha = 0.62f),
                                    0.55f to ObsidianColors.Background.copy(alpha = 0.78f),
                                    0.85f to ObsidianColors.Background.copy(alpha = 0.94f),
                                    1.0f to ObsidianColors.Background
                                )
                            )
                        )
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (showLyrics) {
                // Full-page Lyrics taking the entire upper space above controls, with top-right Close button
                val rawLyrics = state.lyrics
                val hasRegionalLyrics = remember(rawLyrics) {
                    rawLyrics != null && LyricsRomanizer.needsRomanization(rawLyrics)
                }
                var showRomanized by remember(rawLyrics) { mutableStateOf(true) }
                val lyrics = remember(rawLyrics, hasRegionalLyrics, showRomanized) {
                    if (rawLyrics != null && hasRegionalLyrics && showRomanized) {
                        LyricsRomanizer.romanizeParsedLyrics(rawLyrics)
                    } else {
                        rawLyrics
                    }
                }
                val activeIdx = remember(lyrics, state.positionMs) {
                    if (lyrics != null) LyricsParser.activeLineIndex(lyrics, state.positionMs) else -1
                }
                val listState = rememberLazyListState()

                LaunchedEffect(activeIdx) {
                    if (activeIdx >= 0 && lyrics?.isSynced == true) {
                        listState.animateScrollToItem((activeIdx - 2).coerceAtLeast(0))
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp)
                    ) {
                        if (hasRegionalLyrics) {
                            val pillShape = RoundedCornerShape(8.dp)
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .clip(pillShape)
                                    .background(
                                        if (showRomanized) ObsidianColors.ElectricMint.copy(alpha = 0.14f)
                                        else ObsidianColors.SubtleSurface,
                                        pillShape
                                    )
                                    .border(
                                        1.dp,
                                        if (showRomanized) ObsidianColors.ElectricMint.copy(alpha = 0.55f)
                                        else ObsidianColors.HairlineBorder,
                                        pillShape
                                    )
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        showRomanized = !showRomanized
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = if (showRomanized) "ROMANIZED (EN)" else "ORIGINAL SCRIPT",
                                    style = NeoPopTypography.LabelUppercase.copy(
                                        fontSize = 10.sp,
                                        color = if (showRomanized) ObsidianColors.ElectricMint else ObsidianColors.OffWhite
                                    )
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                showLyrics = false
                            },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close Lyrics",
                                tint = ObsidianColors.PureWhite.copy(alpha = 0.8f),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    if (lyrics == null || lyrics.lines.isEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                Icons.Default.Lyrics,
                                contentDescription = null,
                                tint = ObsidianColors.MutedText,
                                modifier = Modifier.size(40.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "NO LYRICS FOUND",
                                style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite)
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Use Menu → Fix Metadata to fetch or embed lyrics",
                                style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.MutedText),
                                textAlign = TextAlign.Center
                            )
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(vertical = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            itemsIndexed(lyrics.lines) { idx, line ->
                                val isActive = lyrics.isSynced && idx == activeIdx
                                Text(
                                    text = line.text,
                                    style = NeoPopTypography.BodyMedium.copy(
                                        fontSize = if (isActive) 19.sp else 15.sp,
                                        lineHeight = if (isActive) 26.sp else 21.sp,
                                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                        color = when {
                                            isActive -> ObsidianColors.ElectricMint
                                            !lyrics.isSynced -> ObsidianColors.OffWhite
                                            idx < activeIdx -> ObsidianColors.OffWhite.copy(alpha = 0.45f)
                                            else -> ObsidianColors.OffWhite.copy(alpha = 0.72f)
                                        }
                                    ),
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            if (line.timeMs != null) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                controller.seekTo(line.timeMs)
                                                if (!state.isPlaying) controller.play()
                                            }
                                        }
                                        .padding(vertical = 4.dp, horizontal = 8.dp)
                                )
                            }
                        }
                    }
                }
            } else {
                Spacer(modifier = Modifier.weight(0.35f))

                // Large Album Art (Click to expand full-page blurred lyrics)
                val artShape = RoundedCornerShape(22.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.88f)
                        .sizeIn(maxWidth = 320.dp, maxHeight = 320.dp)
                        .aspectRatio(1f)
                        .clip(artShape)
                        .background(ObsidianColors.ElevatedCard, artShape)
                        .border(1.5.dp, ObsidianColors.ElectricMint.copy(alpha = 0.45f), artShape)
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            showLyrics = true
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (state.albumArt != null) {
                        Image(
                            bitmap = state.albumArt!!.asImageBitmap(),
                            contentDescription = "Album Art",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = ObsidianColors.ElectricMint,
                            modifier = Modifier.size(92.dp)
                        )
                    }

                    if (state.lyrics != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(10.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(ObsidianColors.Background.copy(alpha = 0.72f))
                                .border(1.dp, ObsidianColors.ElectricMint.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Default.Lyrics,
                                    contentDescription = "Lyrics",
                                    tint = ObsidianColors.ElectricMint,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = if (state.lyrics?.isSynced == true) "LYRICS" else "TXT",
                                    style = NeoPopTypography.LabelUppercase.copy(
                                        fontSize = 9.sp,
                                        color = ObsidianColors.ElectricMint
                                    )
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(22.dp))

                Text(
                    text = state.trackTitle.ifBlank { state.currentItem?.displayName ?: "" },
                    style = NeoPopTypography.HeadlineMedium,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (state.trackArtist.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = state.trackArtist,
                        style = NeoPopTypography.BodyMedium,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.weight(0.5f))
            }

            // Bottom Controls (slowly faded in when lyrics open for a seamless blend)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(controlsAlpha.value),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Slider(
                    value = if (state.durationMs > 0) state.positionMs.toFloat() else 0f,
                    onValueChange = { target -> controller.seekTo(target.toInt()) },
                    valueRange = 0f..(state.durationMs.coerceAtLeast(1).toFloat()),
                    colors = SliderDefaults.colors(
                        thumbColor = ObsidianColors.ElectricMint,
                        activeTrackColor = ObsidianColors.ElectricMint,
                        inactiveTrackColor = ObsidianColors.SubtleSurface
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(formatDurationMs(state.positionMs), style = NeoPopTypography.MetricSmall)
                    if (showLyrics) {
                        Text(
                            text = state.trackTitle.ifBlank { state.currentItem?.displayName ?: "" },
                            style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.ElectricMint),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 10.dp)
                        )
                    } else if (state.items.size > 1) {
                        Text(
                            "TRACK ${state.currentIndex + 1} / ${state.items.size}",
                            style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.ElectricMint)
                        )
                    }
                    Text(formatDurationMs(state.durationMs), style = NeoPopTypography.MetricSmall)
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Mode Toggle (Loop / Loop One / Shuffle / Off) + Sleep Timer Popup Row
                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val (modeIcon, modeColor) = when (state.playMode) {
                            PlayMode.OFF -> Icons.Default.Repeat to ObsidianColors.MutedText
                            PlayMode.LOOP_ALL -> Icons.Default.Repeat to ObsidianColors.ElectricMint
                            PlayMode.LOOP_ONE -> Icons.Default.RepeatOne to ObsidianColors.ElectricMint
                            PlayMode.SHUFFLE -> Icons.Default.Shuffle to ObsidianColors.CellularCyan
                        }
                        val modeActive = state.playMode != PlayMode.OFF
                        val chipShape = RoundedCornerShape(12.dp)
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(chipShape)
                                .background(
                                    if (modeActive) modeColor.copy(alpha = 0.14f) else ObsidianColors.SubtleSurface,
                                    chipShape
                                )
                                .border(
                                    1.dp,
                                    if (modeActive) modeColor else ObsidianColors.HairlineBorder,
                                    chipShape
                                )
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    controller.cyclePlayMode()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(modeIcon, contentDescription = "Play mode", tint = modeColor, modifier = Modifier.size(22.dp))
                        }

                        val remainingSec = state.sleepTimerRemainingSec
                        val totalSec = state.sleepTimerTotalSec
                        val timerActive = remainingSec != null || state.sleepEndOfTrack
                        val timerColor = if (timerActive) ObsidianColors.NeoGold else ObsidianColors.MutedText
                        val rawSleepProgress = when {
                            remainingSec != null -> {
                                val rem = remainingSec.coerceAtLeast(0)
                                val total = (totalSec ?: rem).coerceAtLeast(1)
                                (rem.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            }
                            state.sleepEndOfTrack -> {
                                val dur = state.durationMs.toLong()
                                val pos = state.positionMs.toLong()
                                if (dur > 0L) {
                                    ((dur - pos).coerceAtLeast(0L).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    1f
                                }
                            }
                            else -> 0f
                        }
                        val animatedSleepProgress by animateFloatAsState(
                            targetValue = rawSleepProgress,
                            animationSpec = tween(durationMillis = 350),
                            label = "sleepBorderProgress"
                        )

                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(chipShape)
                                .background(
                                    if (timerActive) ObsidianColors.NeoGold.copy(alpha = 0.14f) else ObsidianColors.SubtleSurface,
                                    chipShape
                                )
                                .then(
                                    if (!timerActive) {
                                        Modifier.border(1.dp, ObsidianColors.HairlineBorder, chipShape)
                                    } else {
                                        Modifier
                                    }
                                )
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    showSleepTimerPopup = !showSleepTimerPopup
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (timerActive) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val strokePx = 2.5.dp.toPx()
                                    val inset = strokePx / 2f
                                    val cornerPx = 12.dp.toPx().coerceAtMost((size.minDimension - strokePx) / 2f)
                                    val w = size.width
                                    val h = size.height

                                    // Subtle track behind the countdown progress border
                                    drawRoundRect(
                                        color = ObsidianColors.NeoGold.copy(alpha = 0.24f),
                                        topLeft = Offset(inset, inset),
                                        size = androidx.compose.ui.geometry.Size(w - strokePx, h - strokePx),
                                        cornerRadius = CornerRadius(cornerPx, cornerPx),
                                        style = Stroke(width = 1.5.dp.toPx())
                                    )

                                    if (animatedSleepProgress > 0.005f) {
                                        val borderPath = Path().apply {
                                            moveTo(w / 2f, inset)
                                            lineTo(w - inset - cornerPx, inset)
                                            arcTo(
                                                Rect(w - inset - 2f * cornerPx, inset, w - inset, inset + 2f * cornerPx),
                                                -90f,
                                                90f,
                                                false
                                            )
                                            lineTo(w - inset, h - inset - cornerPx)
                                            arcTo(
                                                Rect(w - inset - 2f * cornerPx, h - inset - 2f * cornerPx, w - inset, h - inset),
                                                0f,
                                                90f,
                                                false
                                            )
                                            lineTo(inset + cornerPx, h - inset)
                                            arcTo(
                                                Rect(inset, h - inset - 2f * cornerPx, inset + 2f * cornerPx, h - inset),
                                                90f,
                                                90f,
                                                false
                                            )
                                            lineTo(inset, inset + cornerPx)
                                            arcTo(
                                                Rect(inset, inset, inset + 2f * cornerPx, inset + 2f * cornerPx),
                                                180f,
                                                90f,
                                                false
                                            )
                                            lineTo(w / 2f, inset)
                                        }
                                        val pathMeasure = PathMeasure()
                                        pathMeasure.setPath(borderPath, false)
                                        val progressPath = Path()
                                        pathMeasure.getSegment(
                                            0f,
                                            pathMeasure.length * animatedSleepProgress,
                                            progressPath,
                                            true
                                        )
                                        drawPath(
                                            path = progressPath,
                                            color = ObsidianColors.NeoGold,
                                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                                        )
                                    }
                                }
                            }
                            Icon(Icons.Default.Bedtime, contentDescription = "Sleep Timer", tint = timerColor, modifier = Modifier.size(22.dp))
                        }
                    }

                    if (showSleepTimerPopup) {
                        SleepTimerHorizontalPopup(
                            isEndOfTrack = state.sleepEndOfTrack,
                            remainingSec = state.sleepTimerRemainingSec,
                            onSelectMinutes = { mins ->
                                controller.setSleepTimerMinutes(mins)
                                showSleepTimerPopup = false
                            },
                            onDismiss = { showSleepTimerPopup = false }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            controller.previous()
                        },
                        enabled = state.items.size > 1 || state.positionMs > 3000
                    ) {
                        Icon(
                            Icons.Default.SkipPrevious,
                            "Previous",
                            tint = if (state.items.size > 1 || state.positionMs > 3000) ObsidianColors.PureWhite else ObsidianColors.SubtleText,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                    NeoPopButton(
                        onClick = { controller.togglePlayPause() },
                        faceColor = ObsidianColors.ElectricMint,
                        edgeColor = ObsidianColors.ElectricMintDim,
                        bottomEdgeColor = ObsidianColors.ElectricMintDim,
                        height = 58.dp,
                        modifier = Modifier.width(96.dp)
                    ) {
                        Icon(
                            if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            null,
                            tint = ObsidianColors.Background,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            controller.next()
                        },
                        enabled = state.items.size > 1
                    ) {
                        Icon(
                            Icons.Default.SkipNext,
                            "Next",
                            tint = if (state.items.size > 1) ObsidianColors.PureWhite else ObsidianColors.SubtleText,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SleepTimerHorizontalPopup(
    isEndOfTrack: Boolean,
    remainingSec: Int?,
    onSelectMinutes: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val maxMinutes = 120
    val tickStepWidth = 10.dp
    val initialMin = remember(remainingSec, isEndOfTrack) {
        when {
            remainingSec != null -> ((remainingSec + 30) / 60).coerceIn(1, maxMinutes)
            isEndOfTrack -> 0
            else -> 15
        }
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialMin)
    val snapBehavior = rememberSnapFlingBehavior(lazyListState = listState)
    val selectedMin by remember {
        derivedStateOf {
            val layout = listState.layoutInfo
            val visible = layout.visibleItemsInfo
            if (visible.isEmpty()) {
                listState.firstVisibleItemIndex.coerceIn(0, maxMinutes)
            } else {
                val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
                visible.minByOrNull { abs((it.offset + it.size / 2) - center) }?.index
                    ?.coerceIn(0, maxMinutes)
                    ?: listState.firstVisibleItemIndex.coerceIn(0, maxMinutes)
            }
        }
    }
    var initialized by remember { mutableStateOf(false) }

    LaunchedEffect(selectedMin) {
        if (initialized) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        } else {
            initialized = true
        }
    }

    val anchorGapPx = with(density) { 8.dp.roundToPx() }
    val screenMarginPx = with(density) { 12.dp.roundToPx() }
    val positionProvider = remember(anchorGapPx, screenMarginPx) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize
            ): IntOffset {
                val desiredX = anchorBounds.right - popupContentSize.width
                val maxX = (windowSize.width - popupContentSize.width - screenMarginPx).coerceAtLeast(screenMarginPx)
                val x = desiredX.coerceIn(screenMarginPx, maxX)
                val y = (anchorBounds.top - popupContentSize.height - anchorGapPx).coerceAtLeast(screenMarginPx)
                return IntOffset(x, y)
            }
        }
    }

    val formattedDuration = remember(selectedMin) {
        when {
            selectedMin <= 0 -> "OFF"
            selectedMin < 60 -> "${selectedMin}m"
            selectedMin % 60 == 0 -> "${selectedMin / 60}h"
            else -> "${selectedMin / 60}h ${selectedMin % 60}m"
        }
    }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss
    ) {
        Column(
            modifier = Modifier.width(248.dp),
            horizontalAlignment = Alignment.End
        ) {
            val bubbleShape = RoundedCornerShape(14.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(bubbleShape)
                    .background(
                        brush = Brush.verticalGradient(
                            colors = listOf(Color(0xFF1C1B18), Color(0xFF111111))
                        ),
                        shape = bubbleShape
                    )
                    .border(
                        width = 1.dp,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                ObsidianColors.NeoGold.copy(alpha = 0.78f),
                                ObsidianColors.NeoGold.copy(alpha = 0.28f)
                            )
                        ),
                        shape = bubbleShape
                    )
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                // Header row: icon + live readout + compact action pill
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bedtime,
                            contentDescription = null,
                            tint = ObsidianColors.NeoGold,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (selectedMin == 0) "SLEEP OFF" else "SLEEP IN $formattedDuration",
                            style = NeoPopTypography.LabelUppercase.copy(
                                fontSize = 11.sp,
                                color = if (selectedMin == 0) ObsidianColors.MutedText else ObsidianColors.NeoGold
                            )
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        val actionShape = RoundedCornerShape(7.dp)
                        if (remainingSec != null || isEndOfTrack) {
                            Box(
                                modifier = Modifier
                                    .clip(actionShape)
                                    .background(ObsidianColors.CoralRed.copy(alpha = 0.16f), actionShape)
                                    .border(0.75.dp, ObsidianColors.CoralRed.copy(alpha = 0.55f), actionShape)
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onSelectMinutes(0)
                                    }
                                    .padding(horizontal = 7.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = "CANCEL",
                                    style = NeoPopTypography.LabelUppercase.copy(
                                        fontSize = 9.sp,
                                        color = ObsidianColors.CoralRed
                                    )
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .clip(actionShape)
                                .background(
                                    if (selectedMin == 0) ObsidianColors.SubtleSurface else ObsidianColors.NeoGold,
                                    actionShape
                                )
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onSelectMinutes(selectedMin)
                                }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (selectedMin == 0) "OFF" else "SET",
                                style = NeoPopTypography.LabelUppercase.copy(
                                    fontSize = 9.sp,
                                    color = if (selectedMin == 0) ObsidianColors.OffWhite else ObsidianColors.Background
                                )
                            )
                        }
                    }
                }

                // Precision scale-style rotary horizontal ruler with edge fade
                val rulerShape = RoundedCornerShape(9.dp)
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .clip(rulerShape)
                        .background(Color(0xFF0A0A0A))
                        .border(0.75.dp, ObsidianColors.HairlineBorder, rulerShape)
                ) {
                    val halfPad = ((maxWidth - tickStepWidth) / 2).coerceAtLeast(0.dp)
                    LazyRow(
                        state = listState,
                        flingBehavior = snapBehavior,
                        contentPadding = PaddingValues(horizontal = halfPad),
                        verticalAlignment = Alignment.Bottom,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(maxMinutes + 1) { minute ->
                            val isMajor = minute % 15 == 0
                            val isMid = minute % 5 == 0
                            val isSelected = minute == selectedMin
                            Column(
                                modifier = Modifier
                                    .width(tickStepWidth)
                                    .height(36.dp)
                                    .clickable {
                                        scope.launch { listState.animateScrollToItem(minute) }
                                    },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Bottom
                            ) {
                                if (isMajor) {
                                    Text(
                                        text = "$minute",
                                        style = NeoPopTypography.MetricSmall.copy(
                                            fontSize = 8.sp,
                                            color = if (isSelected) ObsidianColors.NeoGold else ObsidianColors.MutedText
                                        ),
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                }
                                Box(
                                    modifier = Modifier
                                        .width(if (isSelected) 2.dp else if (isMajor) 1.5.dp else 1.dp)
                                        .height(
                                            when {
                                                isSelected -> 18.dp
                                                isMajor -> 15.dp
                                                isMid -> 10.dp
                                                else -> 6.dp
                                            }
                                        )
                                        .background(
                                            when {
                                                isSelected -> ObsidianColors.NeoGold
                                                isMajor -> ObsidianColors.OffWhite.copy(alpha = 0.65f)
                                                isMid -> ObsidianColors.MutedText.copy(alpha = 0.6f)
                                                else -> ObsidianColors.HairlineBorder
                                            }
                                        )
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                            }
                        }
                    }

                    // Left & right vignette fade so ticks melt cleanly into card edges
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .width(26.dp)
                            .height(38.dp)
                            .background(
                                Brush.horizontalGradient(
                                    listOf(Color(0xFF0A0A0A), Color.Transparent)
                                )
                            )
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(26.dp)
                            .height(38.dp)
                            .background(
                                Brush.horizontalGradient(
                                    listOf(Color.Transparent, Color(0xFF0A0A0A))
                                )
                            )
                    )

                    // Fixed center needle + top indicator notch
                    Column(
                        modifier = Modifier.align(Alignment.TopCenter),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 6.dp, height = 3.dp)
                                .background(ObsidianColors.NeoGold, RoundedCornerShape(bottomStart = 3.dp, bottomEnd = 3.dp))
                        )
                        Box(
                            modifier = Modifier
                                .width(2.dp)
                                .height(33.dp)
                                .background(ObsidianColors.NeoGold.copy(alpha = 0.9f))
                        )
                    }
                }

                // Compact quick-tap preset chips
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    val chipShape = RoundedCornerShape(7.dp)
                    val presets = listOf(15 to "15m", 30 to "30m", 45 to "45m", 60 to "60m")
                    presets.forEach { (mins, label) ->
                        val active = selectedMin == mins
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(chipShape)
                                .background(
                                    if (active) ObsidianColors.NeoGold.copy(alpha = 0.16f) else Color(0xFF1A1A1A),
                                    chipShape
                                )
                                .border(
                                    0.75.dp,
                                    if (active) ObsidianColors.NeoGold.copy(alpha = 0.7f) else ObsidianColors.HairlineBorder,
                                    chipShape
                                )
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onSelectMinutes(mins)
                                }
                                .padding(vertical = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = NeoPopTypography.MetricSmall.copy(
                                    fontSize = 10.sp,
                                    color = if (active) ObsidianColors.NeoGold else ObsidianColors.OffWhite
                                )
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1.15f)
                            .clip(chipShape)
                            .background(
                                if (isEndOfTrack) ObsidianColors.NeoGold.copy(alpha = 0.16f) else Color(0xFF1A1A1A),
                                chipShape
                            )
                            .border(
                                0.75.dp,
                                if (isEndOfTrack) ObsidianColors.NeoGold.copy(alpha = 0.7f) else ObsidianColors.HairlineBorder,
                                chipShape
                            )
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onSelectMinutes(-1)
                            }
                            .padding(vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "END",
                            style = NeoPopTypography.LabelUppercase.copy(
                                fontSize = 9.sp,
                                color = if (isEndOfTrack) ObsidianColors.NeoGold else ObsidianColors.OffWhite
                            )
                        )
                    }
                }
            }

            // Comic speech bubble tail aligned directly over center of 46.dp sleep button
            Canvas(
                modifier = Modifier
                    .padding(end = 15.dp)
                    .size(width = 16.dp, height = 8.dp)
            ) {
                val tailPath = Path().apply {
                    moveTo(0f, 0f)
                    lineTo(size.width * 0.5f, size.height)
                    lineTo(size.width, 0f)
                    close()
                }
                drawPath(tailPath, color = Color(0xFF111111))
                val borderPath = Path().apply {
                    moveTo(0f, 0f)
                    lineTo(size.width * 0.5f, size.height)
                    lineTo(size.width, 0f)
                }
                drawPath(
                    borderPath,
                    color = ObsidianColors.NeoGold.copy(alpha = 0.45f),
                    style = Stroke(width = 1.dp.toPx())
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioPlaylistBottomSheet(
    items: List<ViewerPayloadItem>,
    currentIndex: Int,
    onSelectTrack: (Int) -> Unit,
    onRemoveTrack: (Int) -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val artCache = remember { mutableStateMapOf<String, Bitmap?>() }
    val keyedItems = remember(items) {
        val counts = mutableMapOf<String, Int>()
        items.map { item ->
            val base = item.localPath ?: item.contentUri ?: item.displayName
            val occ = (counts[base] ?: 0) + 1
            counts[base] = occ
            item to "$base#$occ"
        }
    }

    LaunchedEffect(items) {
        withContext(Dispatchers.IO) {
            items.take(64).forEach { item ->
                val key = item.localPath ?: item.contentUri ?: item.displayName
                if (!artCache.containsKey(key)) {
                    var bmp: Bitmap? = null
                    runCatching {
                        val retriever = MediaMetadataRetriever()
                        try {
                            val file = item.localPath?.let { File(it) }
                            if (file != null && file.exists()) {
                                retriever.setDataSource(file.absolutePath)
                            } else if (!item.contentUri.isNullOrBlank() &&
                                !item.contentUri.startsWith("http", ignoreCase = true)
                            ) {
                                retriever.setDataSource(context, Uri.parse(item.contentUri))
                            }
                            val bytes = retriever.embeddedPicture
                            if (bytes != null) {
                                bmp = MusicMetadataHelper.decodeSampledBitmap(bytes, 160)
                            }
                        } finally {
                            runCatching { retriever.release() }
                        }
                    }
                    artCache[key] = bmp
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ObsidianColors.ElevatedCard,
        contentColor = ObsidianColors.PureWhite
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("DIRECTORY PLAYLIST", style = NeoPopTypography.HeadlineMedium)
                Text(
                    "${items.size} TRACKS",
                    style = NeoPopTypography.LabelUppercase.copy(
                        fontSize = 10.sp,
                        color = ObsidianColors.ElectricMint
                    )
                )
            }

            HorizontalDivider(
                thickness = 1.dp,
                color = ObsidianColors.HairlineBorder
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 400.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                itemsIndexed(
                    items = keyedItems,
                    key = { _, pair -> pair.second }
                ) { idx, (item, _) ->
                    val currentIdx by rememberUpdatedState(idx)
                    val isCurrent = idx == currentIndex
                    val key = item.localPath ?: item.contentUri ?: item.displayName
                    val thumb = artCache[key]
                    val thumbShape = RoundedCornerShape(6.dp)
                    val rowBg = when {
                        isCurrent -> Color(0xFF13261C) // Opaque mint-tinted dark surface
                        idx % 2 == 0 -> ObsidianColors.Background
                        else -> ObsidianColors.ElevatedCard
                    }

                    val dismissState = rememberSwipeToDismissBoxState(
                        confirmValueChange = { value ->
                            if (value == SwipeToDismissBoxValue.EndToStart || value == SwipeToDismissBoxValue.StartToEnd) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onRemoveTrack(currentIdx)
                                true
                            } else {
                                false
                            }
                        }
                    )

                    Column(modifier = Modifier.fillMaxWidth()) {
                        SwipeToDismissBox(
                            state = dismissState,
                            enableDismissFromStartToEnd = true,
                            enableDismissFromEndToStart = true,
                            backgroundContent = {
                                val isSwiping =
                                    dismissState.dismissDirection != SwipeToDismissBoxValue.Settled ||
                                        dismissState.targetValue != SwipeToDismissBoxValue.Settled
                                if (!isSwiping) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(rowBg)
                                    )
                                } else {
                                    val alignment = when (dismissState.dismissDirection) {
                                        SwipeToDismissBoxValue.StartToEnd -> Alignment.CenterStart
                                        else -> Alignment.CenterEnd
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(ObsidianColors.CoralRed.copy(alpha = 0.22f))
                                            .padding(horizontal = 16.dp),
                                        contentAlignment = alignment
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Delete,
                                                contentDescription = "Remove from playlist",
                                                tint = ObsidianColors.CoralRed,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = "REMOVE",
                                                style = NeoPopTypography.LabelUppercase.copy(
                                                    fontSize = 10.sp,
                                                    color = ObsidianColors.CoralRed
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(rowBg)
                                    .clickable {
                                        onSelectTrack(currentIdx)
                                        onDismiss()
                                    }
                                    .padding(end = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .height(46.dp)
                                        .background(if (isCurrent) ObsidianColors.ElectricMint else Color.Transparent)
                                )
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 13.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(thumbShape)
                                            .background(ObsidianColors.SubtleSurface, thumbShape)
                                            .border(
                                                0.75.dp,
                                                if (isCurrent) ObsidianColors.ElectricMint else ObsidianColors.HairlineBorder,
                                                thumbShape
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (thumb != null) {
                                            Image(
                                                bitmap = thumb.asImageBitmap(),
                                                contentDescription = null,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Icon(
                                                Icons.Default.MusicNote,
                                                contentDescription = null,
                                                tint = if (isCurrent) ObsidianColors.ElectricMint else ObsidianColors.OffWhite,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = item.displayName.substringBeforeLast('.'),
                                        style = NeoPopTypography.TitleMedium.copy(
                                            fontSize = 13.sp,
                                            color = if (isCurrent) ObsidianColors.ElectricMint else ObsidianColors.PureWhite
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onRemoveTrack(currentIdx)
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Remove from playlist",
                                        tint = ObsidianColors.MutedText,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                        if (idx < keyedItems.lastIndex) {
                            HorizontalDivider(
                                thickness = 0.75.dp,
                                color = ObsidianColors.HairlineBorder
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FixMetadataDialog(
    item: ViewerPayloadItem,
    onSaved: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf(MetadataDraft(title = item.displayName.substringBeforeLast('.'))) }
    var isLoading by remember { mutableStateOf(true) }
    var isFetching by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }

    LaunchedEffect(item) {
        draft = MusicMetadataHelper.loadCurrentDraft(context, item)
        isLoading = false
    }

    val shape = RoundedCornerShape(14.dp)
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = ObsidianColors.PureWhite,
        unfocusedTextColor = ObsidianColors.OffWhite,
        focusedBorderColor = ObsidianColors.ElectricMint,
        unfocusedBorderColor = ObsidianColors.HairlineBorder,
        cursorColor = ObsidianColors.ElectricMint,
        focusedLabelColor = ObsidianColors.ElectricMint,
        unfocusedLabelColor = ObsidianColors.MutedText
    )

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(ObsidianColors.ElevatedCard, shape)
                .border(1.dp, ObsidianColors.HairlineBorder, shape)
                .padding(18.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("FIX METADATA", style = NeoPopTypography.HeadlineMedium)

            // Quick Auto-Fix Chips: From Filename & Auto Fetch Online
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val chipShape = RoundedCornerShape(8.dp)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(chipShape)
                        .background(ObsidianColors.SubtleSurface, chipShape)
                        .border(1.dp, ObsidianColors.HairlineBorder, chipShape)
                        .clickable {
                            val (t, a, al) = MusicMetadataHelper.parseFromFileName(item.displayName)
                            draft = draft.copy(
                                title = t.ifBlank { draft.title },
                                artist = a.ifBlank { draft.artist },
                                album = al.ifBlank { draft.album }
                            )
                        }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "FROM FILENAME",
                        style = NeoPopTypography.LabelUppercase.copy(fontSize = 10.sp, color = ObsidianColors.OffWhite)
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(chipShape)
                        .background(ObsidianColors.CellularCyan.copy(alpha = 0.14f), chipShape)
                        .border(1.dp, ObsidianColors.CellularCyan, chipShape)
                        .clickable(enabled = !isFetching) {
                            isFetching = true
                            scope.launch {
                                val res = MusicMetadataHelper.autoFetchOnline(
                                    fileName = item.displayName,
                                    titleHint = draft.title,
                                    artistHint = draft.artist
                                )
                                isFetching = false
                                res.onSuccess { fetched ->
                                    draft = draft.copy(
                                        title = fetched.title.ifBlank { draft.title },
                                        artist = fetched.artist.ifBlank { draft.artist },
                                        album = fetched.album.ifBlank { draft.album },
                                        lyrics = fetched.lyrics.ifBlank { draft.lyrics },
                                        albumArtBytes = fetched.albumArtBytes ?: draft.albumArtBytes,
                                        albumArtBitmap = fetched.albumArtBitmap ?: draft.albumArtBitmap,
                                        artSourceLabel = fetched.artSourceLabel.ifBlank { draft.artSourceLabel }
                                    )
                                    val msg = when {
                                        fetched.lyricsFound && (fetched.metadataFound || fetched.artFound) ->
                                            "Fetched metadata & lyrics"
                                        !fetched.lyricsFound && (fetched.metadataFound || fetched.artFound) ->
                                            "Metadata updated, but no lyrics found online"
                                        fetched.lyricsFound ->
                                            "Fetched lyrics (no metadata match)"
                                        else ->
                                            "No metadata or lyrics found"
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }.onFailure { err ->
                                    Toast.makeText(context, "Fetch failed: ${err.message}", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (isFetching) {
                        CircularProgressIndicator(
                            color = ObsidianColors.CellularCyan,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(14.dp)
                        )
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.AutoFixHigh, null, tint = ObsidianColors.CellularCyan, modifier = Modifier.size(14.dp))
                            Text(
                                "AUTO FETCH",
                                style = NeoPopTypography.LabelUppercase.copy(fontSize = 10.sp, color = ObsidianColors.CellularCyan)
                            )
                        }
                    }
                }
            }

            if (isLoading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(vertical = 12.dp)
                ) {
                    CircularProgressIndicator(color = ObsidianColors.ElectricMint, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Text("Reading tags...", style = NeoPopTypography.MetricSmall)
                }
            } else {
                // Album art preview
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val artShape = RoundedCornerShape(10.dp)
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(artShape)
                            .background(ObsidianColors.SubtleSurface, artShape)
                            .border(1.dp, ObsidianColors.HairlineBorder, artShape),
                        contentAlignment = Alignment.Center
                    ) {
                        if (draft.albumArtBitmap != null) {
                            Image(
                                bitmap = draft.albumArtBitmap!!.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(Icons.Default.MusicNote, null, tint = ObsidianColors.MutedText)
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.displayName,
                            style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.PureWhite),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (draft.artSourceLabel.isNotBlank()) {
                            Text(
                                text = draft.artSourceLabel,
                                style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.ElectricMint)
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = draft.title,
                    onValueChange = { draft = draft.copy(title = it) },
                    label = { Text("Title") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = draft.artist,
                    onValueChange = { draft = draft.copy(artist = it) },
                    label = { Text("Artist") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = draft.album,
                    onValueChange = { draft = draft.copy(album = it) },
                    label = { Text("Album") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = draft.lyrics,
                    onValueChange = { draft = draft.copy(lyrics = it) },
                    label = { Text("Lyrics (Synced LRC or Plain)") },
                    minLines = 3,
                    maxLines = 5,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                if (LyricsRomanizer.needsRomanization(draft.lyrics)) {
                    val chipShape = RoundedCornerShape(8.dp)
                    Box(
                        modifier = Modifier
                            .clip(chipShape)
                            .background(ObsidianColors.ElectricMint.copy(alpha = 0.14f), chipShape)
                            .border(1.dp, ObsidianColors.ElectricMint.copy(alpha = 0.6f), chipShape)
                            .clickable {
                                draft = draft.copy(lyrics = LyricsRomanizer.romanizeLrcOrText(draft.lyrics))
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "ROMANIZE LYRICS TO ENGLISH",
                            style = NeoPopTypography.LabelUppercase.copy(
                                fontSize = 10.sp,
                                color = ObsidianColors.ElectricMint
                            )
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NeoPopButton(
                    onClick = onDismiss,
                    faceColor = ObsidianColors.SubtleSurface,
                    edgeColor = ObsidianColors.HairlineBorder,
                    bottomEdgeColor = ObsidianColors.Background,
                    height = 44.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("CANCEL", style = NeoPopTypography.LabelUppercase)
                }
                NeoPopButton(
                    onClick = {
                        if (isSaving) return@NeoPopButton
                        isSaving = true
                        scope.launch {
                            val res = MusicMetadataHelper.saveMetadataAndLyrics(context, item, draft)
                            isSaving = false
                            res.onSuccess { msg ->
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                onSaved()
                                onDismiss()
                            }.onFailure { err ->
                                Toast.makeText(context, err.message ?: "Save failed", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    enabled = !isLoading && !isSaving,
                    faceColor = ObsidianColors.ElectricMint,
                    edgeColor = ObsidianColors.ElectricMintDim,
                    bottomEdgeColor = ObsidianColors.ElectricMintDim,
                    height = 44.dp,
                    modifier = Modifier.weight(1.2f)
                ) {
                    Text(
                        if (isSaving) "SAVING..." else "SAVE",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.Background)
                    )
                }
            }
        }
    }
}

private fun formatDurationMs(ms: Int): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val hrs = totalSec / 3600
    val mins = (totalSec % 3600) / 60
    val secs = totalSec % 60
    return if (hrs > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}

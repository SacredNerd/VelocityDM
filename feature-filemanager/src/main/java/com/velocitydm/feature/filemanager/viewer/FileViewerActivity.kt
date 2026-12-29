package com.velocitydm.feature.filemanager.viewer

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Rational
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.annotation.RequiresApi
import kotlin.math.roundToInt
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Brightness4
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import com.velocitydm.core.storage.cache.StreamDownloadHandler
import com.velocitydm.core.storage.export.StorageExporter
import com.velocitydm.core.ui.components.NeoPopBadge
import com.velocitydm.core.ui.components.NeoPopButton
import com.velocitydm.core.ui.theme.NeoPopTypography
import com.velocitydm.core.ui.theme.ObsidianColors
import com.velocitydm.core.ui.theme.VelocityTheme
import com.velocitydm.feature.filemanager.data.FileTypeClassifier
import com.velocitydm.feature.filemanager.data.PreparedViewerTarget
import com.velocitydm.feature.filemanager.model.ViewerType
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import java.io.Serializable
import javax.inject.Inject

data class ViewerPayloadItem(
    val displayName: String,
    val mimeType: String,
    val localPath: String?,
    val contentUri: String?,
    val isTempFile: Boolean,
    val isReadOnly: Boolean,
    val httpHeaders: Map<String, String> = emptyMap()
) : Serializable

@AndroidEntryPoint
class FileViewerActivity : ComponentActivity() {

    @Inject lateinit var storageExporter: StorageExporter
    @Inject lateinit var streamDownloadHandler: StreamDownloadHandler

    private var tempFilesToCleanup: List<File> = emptyList()
    private val launchPayloadState = mutableStateOf<ViewerLaunchState?>(null)
    private val isInPipModeState = mutableStateOf(false)
    private var isVideoPlayingForPip: Boolean = false
    private var videoAspectForPip: Float = 16f / 9f
    private var activeVideoTrackBridge: VideoTrackBridge? = null
    private var pipReceiverRegistered = false

    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val bridge = activeVideoTrackBridge ?: return
            when (intent?.action) {
                ACTION_PIP_REWIND -> bridge.seekByMs?.invoke(-10_000)
                ACTION_PIP_PLAY_PAUSE -> bridge.togglePlayPause?.invoke()
                ACTION_PIP_FORWARD -> bridge.seekByMs?.invoke(10_000)
            }
        }
    }

    private data class ViewerLaunchState(
        val primaryItem: ViewerPayloadItem,
        val allItems: List<ViewerPayloadItem>,
        val initialIndex: Int,
        val initialViewerType: ViewerType
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        if (!applyViewerIntent(intent)) {
            finish()
            return
        }

        val pipFilter = IntentFilter().apply {
            addAction(ACTION_PIP_REWIND)
            addAction(ACTION_PIP_PLAY_PAUSE)
            addAction(ACTION_PIP_FORWARD)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(pipActionReceiver, pipFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(pipActionReceiver, pipFilter)
        }
        pipReceiverRegistered = true

        setContent {
            val current = launchPayloadState.value
            val inPip = isInPipModeState.value
            VelocityTheme {
                if (current != null) {
                    key(current.primaryItem, current.initialViewerType, current.initialIndex) {
                        FileViewerScreen(
                            primaryItem = current.primaryItem,
                            allItems = current.allItems,
                            initialIndex = current.initialIndex,
                            initialViewerType = current.initialViewerType,
                            isInPictureInPictureMode = inPip,
                            onBindVideoTrackBridge = { bridge -> activeVideoTrackBridge = bridge },
                            onVideoPlaybackStateChanged = { playing, aspect, _ ->
                                isVideoPlayingForPip = playing
                                videoAspectForPip = aspect
                                syncPipParams()
                            },
                            onBack = { finish() },
                            onOpenWithExternal = { item -> openExternal(item) },
                            onDownloadStream = { item -> downloadStream(item) }
                        )
                    }
                }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildPipRemoteAction(
        iconRes: Int,
        title: String,
        action: String,
        requestCode: Int
    ): RemoteAction {
        val intent = Intent(action).setPackage(packageName)
        val pi = PendingIntent.getBroadcast(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return RemoteAction(Icon.createWithResource(this, iconRes), title, title, pi)
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildPipParams(autoEnter: Boolean): PictureInPictureParams {
        val clampedAspect = videoAspectForPip.coerceIn(1f / 2.39f, 2.39f)
        val ratio = Rational((clampedAspect * 1000f).roundToInt().coerceAtLeast(1), 1000)
        val playPauseRes = if (isVideoPlayingForPip) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playPauseLabel = if (isVideoPlayingForPip) "Pause" else "Play"
        val actions = listOf(
            buildPipRemoteAction(android.R.drawable.ic_media_rew, "Rewind 10s", ACTION_PIP_REWIND, 201),
            buildPipRemoteAction(playPauseRes, playPauseLabel, ACTION_PIP_PLAY_PAUSE, 202),
            buildPipRemoteAction(android.R.drawable.ic_media_ff, "Forward 10s", ACTION_PIP_FORWARD, 203)
        )
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(ratio)
            .setActions(actions)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnter)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    private fun syncPipParams() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val shouldAutoEnter = launchPayloadState.value?.initialViewerType == ViewerType.VIDEO && isVideoPlayingForPip
        runCatching { setPictureInPictureParams(buildPipParams(shouldAutoEnter)) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            launchPayloadState.value?.initialViewerType == ViewerType.VIDEO &&
            isVideoPlayingForPip &&
            !isInPipModeState.value
        ) {
            val curBridge = VideoPlaybackNotificationBridge.state
            if (curBridge.active) {
                VideoPlaybackNotificationBridge.updateState(this, curBridge.copy(inPipMode = true))
            }
            runCatching { enterPictureInPictureMode(buildPipParams(autoEnter = true)) }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipModeState.value = isInPictureInPictureMode
        val curBridge = VideoPlaybackNotificationBridge.state
        if (curBridge.active) {
            VideoPlaybackNotificationBridge.updateState(
                this,
                curBridge.copy(inPipMode = isInPictureInPictureMode)
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!applyViewerIntent(intent)) {
            finish()
        }
    }

    private fun applyViewerIntent(targetIntent: Intent?): Boolean {
        if (targetIntent == null) return false
        @Suppress("DEPRECATION")
        val primary = targetIntent.getSerializableExtra(EXTRA_PRIMARY_ITEM) as? ViewerPayloadItem
        @Suppress("DEPRECATION")
        val siblings = (targetIntent.getSerializableExtra(EXTRA_SIBLING_ITEMS) as? ArrayList<*>)
            ?.filterIsInstance<ViewerPayloadItem>()
            .orEmpty()
        val initialIndex = targetIntent.getIntExtra(EXTRA_INITIAL_INDEX, 0)
        val initialViewerName = targetIntent.getStringExtra(EXTRA_VIEWER_TYPE)
        val initialViewer = initialViewerName?.let {
            runCatching { ViewerType.valueOf(it) }.getOrNull()
        } ?: ViewerType.TEXT

        if (primary == null) {
            if (applyExternalViewIntent(targetIntent)) {
                return true
            }
            val activeState = MusicPlaybackController.getInstance(this).state.value
            val fallbackItem = activeState.currentItem ?: return false
            launchPayloadState.value = ViewerLaunchState(
                primaryItem = fallbackItem,
                allItems = activeState.items.ifEmpty { listOf(fallbackItem) },
                initialIndex = activeState.currentIndex,
                initialViewerType = ViewerType.AUDIO
            )
            return true
        }

        val allItems = if (siblings.isNotEmpty()) siblings else listOf(primary)
        val previousTemps = tempFilesToCleanup.toSet()
        val nextTemps = allItems
            .filter { it.isTempFile && !it.localPath.isNullOrBlank() }
            .map { File(it.localPath!!) }
        previousTemps.filter { it !in nextTemps }.forEach { old ->
            runCatching { if (old.exists()) old.delete() }
        }
        tempFilesToCleanup = nextTemps

        launchPayloadState.value = ViewerLaunchState(
            primaryItem = primary,
            allItems = allItems,
            initialIndex = initialIndex,
            initialViewerType = initialViewer
        )
        return true
    }

    private fun applyExternalViewIntent(targetIntent: Intent): Boolean {
        if (targetIntent.action != Intent.ACTION_VIEW) return false
        val uri = targetIntent.data
            ?: targetIntent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "content" && scheme != "file") return false

        val resolvedMime = targetIntent.type
            ?.takeIf { it.isNotBlank() && it != "*/*" }
            ?: runCatching { contentResolver.getType(uri) }.getOrNull()
        val rawName = resolveDisplayNameForExternalUri(uri)
        val displayName = ensureExtensionForMime(rawName, resolvedMime)
        val viewerType = FileTypeClassifier.resolveExternalViewerType(
            fileName = displayName,
            mimeHint = resolvedMime,
            isTextualProbe = { probeExternalUriTextual(uri) }
        )
        if (viewerType == null) {
            Toast.makeText(this, "File type not supported in Velocity Viewer", Toast.LENGTH_SHORT).show()
            return false
        }

        val payload = buildPayloadFromUri(
            context = this,
            uriString = uri.toString(),
            fileName = displayName,
            mimeTypeHint = resolvedMime
        )
        tempFilesToCleanup.forEach { old -> runCatching { if (old.exists()) old.delete() } }
        tempFilesToCleanup = emptyList()
        launchPayloadState.value = ViewerLaunchState(
            primaryItem = payload,
            allItems = listOf(payload),
            initialIndex = 0,
            initialViewerType = viewerType
        )
        return true
    }

    private fun resolveDisplayNameForExternalUri(uri: Uri): String {
        if (uri.scheme.equals("content", ignoreCase = true)) {
            val queried = runCatching {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (col >= 0) cursor.getString(col) else null
                    } else {
                        null
                    }
                }
            }.getOrNull()
            if (!queried.isNullOrBlank()) {
                return queried.substringAfterLast('/').ifBlank { "Shared File" }
            }
        }
        val segment = uri.lastPathSegment
            ?.let { runCatching { Uri.decode(it) }.getOrDefault(it) }
            ?.substringAfterLast('/')
            ?.substringAfterLast(':')
            ?.takeIf { it.isNotBlank() }
        return segment ?: "Shared File"
    }

    private fun ensureExtensionForMime(name: String, mimeType: String?): String {
        if (FileTypeClassifier.extensionOf(name).isNotEmpty()) return name
        val cleanMime = mimeType?.substringBefore(';')?.trim()?.lowercase() ?: return name
        val mappedExt = when (cleanMime) {
            "application/pdf" -> "pdf"
            "application/json" -> "json"
            "application/x-subrip" -> "srt"
            "text/vtt" -> "vtt"
            "application/x-sqlite3", "application/vnd.sqlite3" -> "sqlite"
            "font/ttf", "application/font-ttf", "application/x-font-ttf" -> "ttf"
            "font/otf", "application/font-otf", "application/x-font-otf" -> "otf"
            "text/markdown", "text/x-markdown" -> "md"
            else -> MimeTypeMap.getSingleton().getExtensionFromMimeType(cleanMime)
        }?.takeIf { it.isNotBlank() } ?: return name
        return "$name.$mappedExt"
    }

    private fun probeExternalUriTextual(uri: Uri): Boolean {
        return runCatching {
            contentResolver.openInputStream(uri)?.use { stream ->
                val buf = ByteArray(4096)
                val read = stream.read(buf)
                if (read <= 0) true else FileTypeClassifier.looksTextual(buf.copyOf(read))
            } ?: false
        }.getOrDefault(false)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (pipReceiverRegistered) {
            runCatching { unregisterReceiver(pipActionReceiver) }
            pipReceiverRegistered = false
        }
        activeVideoTrackBridge = null
        VideoPlaybackNotificationBridge.clear(this)
        if (isFinishing) {
            tempFilesToCleanup.forEach { runCatching { if (it.exists()) it.delete() } }
        }
    }

    private fun downloadStream(item: ViewerPayloadItem) {
        val streamUrl = item.contentUri?.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        } ?: return
        val cachedBytes = StreamMediaCache.getCachedByteCount(this, streamUrl)
        streamDownloadHandler.launchStreamDownload(
            url = streamUrl,
            fileName = item.displayName.ifBlank { "stream_media" },
            headers = item.httpHeaders
        )
        val msg = if (cachedBytes > 0L) {
            val formatted = android.text.format.Formatter.formatShortFileSize(this, cachedBytes)
            "Downloading ${item.displayName} (reusing $formatted cached)"
        } else {
            "Downloading ${item.displayName}"
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun openExternal(item: ViewerPayloadItem) {
        val uriString = when {
            !item.localPath.isNullOrBlank() -> {
                val f = File(item.localPath)
                runCatching {
                    FileProvider.getUriForFile(this, "${packageName}.fileprovider", f).toString()
                }.getOrElse { Uri.fromFile(f).toString() }
            }
            !item.contentUri.isNullOrBlank() -> item.contentUri
            else -> null
        }
        if (uriString == null) {
            Toast.makeText(this, "File location unavailable", Toast.LENGTH_SHORT).show()
            return
        }
        storageExporter.openWithExternalChooser(
            context = this,
            uriString = uriString,
            fileName = item.displayName,
            mimeOverride = item.mimeType
        ).onFailure {
            Toast.makeText(this, "No app installed to open ${item.displayName}", Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val ACTION_PIP_REWIND = "com.velocitydm.filemanager.video.PIP_REWIND"
        private const val ACTION_PIP_PLAY_PAUSE = "com.velocitydm.filemanager.video.PIP_PLAY_PAUSE"
        private const val ACTION_PIP_FORWARD = "com.velocitydm.filemanager.video.PIP_FORWARD"
        private const val EXTRA_PRIMARY_ITEM = "extra_primary_item"
        private const val EXTRA_SIBLING_ITEMS = "extra_sibling_items"
        private const val EXTRA_INITIAL_INDEX = "extra_initial_index"
        private const val EXTRA_VIEWER_TYPE = "extra_viewer_type"

        fun launch(
            context: Context,
            target: PreparedViewerTarget,
            viewerType: ViewerType,
            siblings: List<PreparedViewerTarget> = emptyList(),
            initialIndex: Int = 0
        ) {
            val primaryPayload = target.toPayload()
            val siblingPayloads = ArrayList(siblings.map { it.toPayload() })
            val intent = Intent(context, FileViewerActivity::class.java).apply {
                putExtra(EXTRA_PRIMARY_ITEM, primaryPayload)
                if (siblingPayloads.isNotEmpty()) {
                    putExtra(EXTRA_SIBLING_ITEMS, siblingPayloads)
                }
                putExtra(EXTRA_INITIAL_INDEX, initialIndex)
                putExtra(EXTRA_VIEWER_TYPE, viewerType.name)
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
        }

        fun resolveLocalFileForUri(context: Context, uriString: String): File? {
            val parsed = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
            if (parsed.scheme == "file" || parsed.scheme.isNullOrBlank()) {
                return parsed.path?.let { File(it) }?.takeIf { it.exists() && it.isFile && it.canRead() }
            }
            if (parsed.scheme == "content" && parsed.authority == MediaStore.AUTHORITY) {
                val path = runCatching {
                    context.contentResolver.query(
                        parsed,
                        arrayOf(MediaStore.MediaColumns.DATA),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val col = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                            if (col >= 0) cursor.getString(col) else null
                        } else {
                            null
                        }
                    }
                }.getOrNull()
                if (!path.isNullOrBlank()) {
                    val file = File(path)
                    if (file.exists() && file.isFile && file.canRead()) {
                        return file
                    }
                }
            }
            return null
        }

        fun buildPayloadFromUri(
            context: Context,
            uriString: String,
            fileName: String,
            httpHeaders: Map<String, String> = emptyMap(),
            mimeTypeHint: String? = null
        ): ViewerPayloadItem {
            val localFile = resolveLocalFileForUri(context, uriString)
            val mime = mimeTypeHint
                ?.takeIf { it.isNotBlank() && it != "*/*" && it != "application/octet-stream" }
                ?: FileTypeClassifier.guessMimeType(fileName)
            return ViewerPayloadItem(
                displayName = fileName,
                mimeType = mime,
                localPath = localFile?.absolutePath,
                contentUri = uriString,
                isTempFile = false,
                isReadOnly = localFile?.canWrite() != true,
                httpHeaders = HashMap(httpHeaders)
            )
        }

        fun launchPayloads(
            context: Context,
            primary: ViewerPayloadItem,
            viewerType: ViewerType,
            siblings: List<ViewerPayloadItem> = emptyList(),
            initialIndex: Int = 0
        ) {
            val intent = Intent(context, FileViewerActivity::class.java).apply {
                putExtra(EXTRA_PRIMARY_ITEM, primary)
                if (siblings.isNotEmpty()) {
                    putExtra(EXTRA_SIBLING_ITEMS, ArrayList(siblings))
                }
                putExtra(EXTRA_INITIAL_INDEX, initialIndex)
                putExtra(EXTRA_VIEWER_TYPE, viewerType.name)
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
        }

        fun reopenActiveAudio(context: Context) {
            val intent = Intent(context, FileViewerActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
        }

        fun launchUri(
            context: Context,
            uriString: String,
            fileName: String,
            forcedViewer: ViewerType? = null,
            httpHeaders: Map<String, String> = emptyMap()
        ) {
            val category = FileTypeClassifier.classify(fileName, isDirectory = false)
            val viewerType = forcedViewer ?: FileTypeClassifier.defaultViewerFor(category)
            val payload = buildPayloadFromUri(context, uriString, fileName, httpHeaders)
            launchPayloads(
                context = context,
                primary = payload,
                viewerType = viewerType
            )
        }

        private fun PreparedViewerTarget.toPayload() = ViewerPayloadItem(
            displayName = displayName,
            mimeType = mimeType,
            localPath = localFile?.absolutePath,
            contentUri = contentUri?.toString(),
            isTempFile = isTempFile,
            isReadOnly = isReadOnly
        )
    }
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

@Composable
private fun FullscreenSystemBarsEffect(isFullscreen: Boolean) {
    val context = LocalContext.current
    val activity = remember(context) { context.findHostActivity() }
    LaunchedEffect(activity, isFullscreen) {
        val window = activity?.window ?: return@LaunchedEffect
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (isFullscreen) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(activity) {
        onDispose {
            val window = activity?.window ?: return@onDispose
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowInsetsControllerCompat(window, window.decorView)
                .show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

private fun ViewerPayloadItem.isRemoteHttpStream(): Boolean {
    if (!localPath.isNullOrBlank()) return false
    val uri = contentUri ?: return false
    return uri.startsWith("http://", ignoreCase = true) || uri.startsWith("https://", ignoreCase = true)
}

@Composable
private fun FileViewerScreen(
    primaryItem: ViewerPayloadItem,
    allItems: List<ViewerPayloadItem>,
    initialIndex: Int,
    initialViewerType: ViewerType,
    isInPictureInPictureMode: Boolean = false,
    onBindVideoTrackBridge: (VideoTrackBridge) -> Unit = {},
    onVideoPlaybackStateChanged: (isPlaying: Boolean, aspectRatio: Float, backgroundPlay: Boolean) -> Unit = { _, _, _ -> },
    onBack: () -> Unit,
    onOpenWithExternal: (ViewerPayloadItem) -> Unit,
    onDownloadStream: (ViewerPayloadItem) -> Unit
) {
    var currentTitle by remember(primaryItem.displayName) { mutableStateOf(primaryItem.displayName) }
    val isAudio = initialViewerType == ViewerType.AUDIO
    val isVideo = initialViewerType == ViewerType.VIDEO
    val isImage = initialViewerType == ViewerType.IMAGE
    val isPdf = initialViewerType == ViewerType.PDF
    val context = LocalContext.current
    var showPlaylistSheet by remember { mutableStateOf(false) }
    var audioMenuExpanded by remember { mutableStateOf(false) }
    var showFixMetadataDialog by remember { mutableStateOf(false) }

    // Video player overlay state
    var videoIndex by remember(allItems, initialIndex) {
        mutableIntStateOf(initialIndex.coerceIn(0, (allItems.size - 1).coerceAtLeast(0)))
    }
    var showVideoControls by remember { mutableStateOf(true) }
    var isVideoLocked by remember { mutableStateOf(false) }
    var showVideoPlaylistSheet by remember { mutableStateOf(false) }
    var videoMenuExpanded by remember { mutableStateOf(false) }
    var showAudioTrackDialog by remember { mutableStateOf(false) }
    var showSubtitleTrackDialog by remember { mutableStateOf(false) }
    var showFetchSubtitlesDialog by remember { mutableStateOf(false) }
    var showOrientationDialog by remember { mutableStateOf(false) }
    val videoTrackBridge = remember { VideoTrackBridge() }
    LaunchedEffect(videoTrackBridge) {
        onBindVideoTrackBridge(videoTrackBridge)
    }

    if (isVideo) {
        val isAnyVideoOverlayOpen = showVideoPlaylistSheet ||
            videoMenuExpanded ||
            showAudioTrackDialog ||
            showSubtitleTrackDialog ||
            showFetchSubtitlesDialog ||
            showOrientationDialog
        FullscreenSystemBarsEffect(isFullscreen = true)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianColors.Background)
        ) {
            val activeVideo = allItems.getOrNull(videoIndex) ?: primaryItem
            VideoPlayerPane(
                items = allItems,
                currentIndex = videoIndex,
                onIndexChange = { videoIndex = it },
                showControls = showVideoControls,
                isLocked = isVideoLocked,
                onLockedChange = { locked ->
                    isVideoLocked = locked
                    showVideoControls = !locked
                },
                onToggleControls = { showVideoControls = !showVideoControls },
                onHideControls = { showVideoControls = false },
                onOpenWithExternal = { onOpenWithExternal(activeVideo) },
                trackBridge = videoTrackBridge,
                isInPictureInPictureMode = isInPictureInPictureMode,
                isMenuOpen = isAnyVideoOverlayOpen,
                onPlaybackStateChanged = onVideoPlaybackStateChanged,
                modifier = Modifier.fillMaxSize()
            )

            // Translucent Hero Top Bar matching Velocity Music (no Fix Metadata)
            AnimatedVisibility(
                visible = !isInPictureInPictureMode && showVideoControls && !isVideoLocked,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(240)),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent(PointerEventPass.Initial)
                                    videoTrackBridge.controlsInteractionTick++
                                }
                            }
                        }
                        .background(ObsidianColors.Background.copy(alpha = 0.64f))
                        .windowInsetsPadding(
                            WindowInsets.statusBars
                                .union(WindowInsets.displayCutout)
                                .union(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))
                        )
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            "Back",
                            tint = ObsidianColors.OffWhite,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Text(
                        text = activeVideo.displayName,
                        style = NeoPopTypography.HeadlineLarge.copy(fontSize = 17.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    if (activeVideo.isRemoteHttpStream()) {
                        IconButton(
                            onClick = { onDownloadStream(activeVideo) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.Default.Download,
                                "Download Stream",
                                tint = ObsidianColors.ElectricMint,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }

                    if (allItems.size > 1) {
                        IconButton(
                            onClick = { showVideoPlaylistSheet = true },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.QueueMusic,
                                "Video Playlist",
                                tint = ObsidianColors.ElectricMint,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }

                    Box {
                        IconButton(
                            onClick = { videoMenuExpanded = true },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.Default.MoreVert,
                                "Menu",
                                tint = ObsidianColors.OffWhite,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                        val menuShape = RoundedCornerShape(10.dp)
                        DropdownMenu(
                            expanded = videoMenuExpanded,
                            onDismissRequest = { videoMenuExpanded = false },
                            shape = menuShape,
                            containerColor = ObsidianColors.ElevatedCard,
                            modifier = Modifier.border(1.dp, ObsidianColors.HairlineBorder, menuShape)
                        ) {
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Audiotrack,
                                        null,
                                        tint = ObsidianColors.CellularCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                text = {
                                    Text(
                                        text = "AUDIO TRACK",
                                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite)
                                    )
                                },
                                onClick = {
                                    videoMenuExpanded = false
                                    showAudioTrackDialog = true
                                }
                            )
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.ClosedCaption,
                                        null,
                                        tint = ObsidianColors.ElectricMint,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                text = {
                                    Text(
                                        text = "SUBTITLES",
                                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite)
                                    )
                                },
                                onClick = {
                                    videoMenuExpanded = false
                                    showSubtitleTrackDialog = true
                                }
                            )
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Search,
                                        null,
                                        tint = ObsidianColors.NeoGold,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                text = {
                                    Text(
                                        text = "FETCH SUBTITLES",
                                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite)
                                    )
                                },
                                onClick = {
                                    videoMenuExpanded = false
                                    showFetchSubtitlesDialog = true
                                }
                            )
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.ScreenRotation,
                                        null,
                                        tint = ObsidianColors.ElectricMint,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                text = {
                                    Text(
                                        text = "ORIENTATION (${videoTrackBridge.orientationMode.label})",
                                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite)
                                    )
                                },
                                onClick = {
                                    videoMenuExpanded = false
                                    showOrientationDialog = true
                                }
                            )
                            if (activeVideo.isRemoteHttpStream()) {
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.Download,
                                            null,
                                            tint = ObsidianColors.ElectricMint,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    text = {
                                        Text(
                                            text = "DOWNLOAD STREAM",
                                            style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.ElectricMint)
                                        )
                                    },
                                    onClick = {
                                        videoMenuExpanded = false
                                        onDownloadStream(activeVideo)
                                    }
                                )
                            }
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        Icons.AutoMirrored.Filled.OpenInNew,
                                        null,
                                        tint = ObsidianColors.CellularCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                text = {
                                    Text(
                                        text = "OPEN WITH...",
                                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite)
                                    )
                                },
                                onClick = {
                                    videoMenuExpanded = false
                                    onOpenWithExternal(activeVideo)
                                }
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = !isInPictureInPictureMode && showVideoPlaylistSheet,
                enter = fadeIn(tween(150)) + slideInHorizontally(tween(200)) { it },
                exit = fadeOut(tween(130)) + slideOutHorizontally(tween(160)) { it },
                modifier = Modifier.fillMaxSize()
            ) {
                VideoPlaylistBottomSheet(
                    items = allItems,
                    currentIndex = videoIndex,
                    onSelectVideo = { videoIndex = it },
                    onDismiss = { showVideoPlaylistSheet = false }
                )
            }

            if (showAudioTrackDialog) {
                VideoAudioTrackDialog(
                    tracks = videoTrackBridge.audioTracks,
                    onSelect = { tr -> videoTrackBridge.selectAudioTrack?.invoke(tr) },
                    onDismiss = { showAudioTrackDialog = false }
                )
            }

            if (showSubtitleTrackDialog) {
                VideoSubtitleTrackDialog(
                    tracks = videoTrackBridge.subtitleTracks,
                    subtitlesVisible = videoTrackBridge.subtitlesVisible,
                    onDisable = { videoTrackBridge.disableSubtitles?.invoke() },
                    onSelect = { tr -> videoTrackBridge.selectSubtitleTrack?.invoke(tr) },
                    onOpenFetchOnline = { showFetchSubtitlesDialog = true },
                    onDismiss = { showSubtitleTrackDialog = false }
                )
            }

            if (showFetchSubtitlesDialog) {
                FetchSubtitlesDialog(
                    initialFileName = activeVideo.displayName,
                    videoLocalPath = activeVideo.localPath,
                    onSubtitleDownloaded = { srtFile -> videoTrackBridge.applyExternalSubtitle?.invoke(srtFile) },
                    onDismiss = { showFetchSubtitlesDialog = false }
                )
            }

            if (showOrientationDialog) {
                Dialog(onDismissRequest = { showOrientationDialog = false }) {
                    val dialogShape = RoundedCornerShape(14.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(dialogShape)
                            .background(ObsidianColors.ElevatedCard, dialogShape)
                            .border(1.dp, ObsidianColors.HairlineBorder, dialogShape)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("SCREEN ORIENTATION", style = NeoPopTypography.HeadlineMedium)
                        VideoOrientationMode.entries.forEach { mode ->
                            val selected = videoTrackBridge.orientationMode == mode
                            NeoPopButton(
                                onClick = {
                                    videoTrackBridge.selectOrientationMode?.invoke(mode)
                                    showOrientationDialog = false
                                },
                                faceColor = if (selected) ObsidianColors.ElectricMint else ObsidianColors.SubtleSurface,
                                edgeColor = if (selected) ObsidianColors.ElectricMintDim else ObsidianColors.HairlineBorder,
                                bottomEdgeColor = if (selected) ObsidianColors.ElectricMintDim else ObsidianColors.Background,
                                height = 40.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    mode.label,
                                    style = NeoPopTypography.LabelUppercase.copy(
                                        color = if (selected) ObsidianColors.Background else ObsidianColors.PureWhite
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
        return
    }

    if (isImage) {
        var showImageControls by remember { mutableStateOf(true) }
        var isImageFullscreen by remember { mutableStateOf(false) }
        var imageMenuExpanded by remember { mutableStateOf(false) }
        val imageBridge = remember { ImageViewerBridge() }
        val activeImage = remember(currentTitle, allItems, primaryItem) {
            allItems.firstOrNull { it.displayName == currentTitle } ?: primaryItem
        }

        FullscreenSystemBarsEffect(isFullscreen = isImageFullscreen)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianColors.Background)
        ) {
            ImageViewerPane(
                items = allItems,
                initialIndex = initialIndex,
                showControls = showImageControls,
                isFullscreen = isImageFullscreen,
                onToggleControls = { showImageControls = !showImageControls },
                onHideControls = { if (!imageMenuExpanded) showImageControls = false },
                onToggleFullscreen = {
                    isImageFullscreen = !isImageFullscreen
                    showImageControls = true
                },
                onTitleChange = { currentTitle = it },
                bridge = imageBridge,
                modifier = Modifier.fillMaxSize()
            )

            // Translucent Music-style Hero Header (auto-hides with bottom carousel)
            AnimatedVisibility(
                visible = showImageControls && !isImageFullscreen,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(240)),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ObsidianColors.Background.copy(alpha = 0.64f))
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                        )
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            "Back",
                            tint = ObsidianColors.OffWhite,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Text(
                        text = currentTitle,
                        style = NeoPopTypography.HeadlineLarge.copy(fontSize = 18.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    IconButton(
                        onClick = {
                            isImageFullscreen = !isImageFullscreen
                            showImageControls = true
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            if (isImageFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                            "Full Screen",
                            tint = ObsidianColors.ElectricMint,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Box {
                        IconButton(
                            onClick = { imageMenuExpanded = true },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.Default.MoreVert,
                                "Menu",
                                tint = ObsidianColors.OffWhite,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                        val menuShape = RoundedCornerShape(10.dp)
                        DropdownMenu(
                            expanded = imageMenuExpanded,
                            onDismissRequest = { imageMenuExpanded = false },
                            shape = menuShape,
                            containerColor = ObsidianColors.ElevatedCard,
                            modifier = Modifier.border(1.dp, ObsidianColors.HairlineBorder, menuShape)
                        ) {
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        Icons.AutoMirrored.Filled.RotateRight,
                                        null,
                                        tint = ObsidianColors.CellularCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                text = {
                                    Text(
                                        text = "ROTATE 90°",
                                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite)
                                    )
                                },
                                onClick = {
                                    imageMenuExpanded = false
                                    imageBridge.rotateClockwise?.invoke()
                                }
                            )
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Fullscreen,
                                        null,
                                        tint = ObsidianColors.ElectricMint,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                text = {
                                    Text(
                                        text = "FULL SCREEN",
                                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite)
                                    )
                                },
                                onClick = {
                                    imageMenuExpanded = false
                                    isImageFullscreen = true
                                    showImageControls = false
                                }
                            )
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        Icons.AutoMirrored.Filled.OpenInNew,
                                        null,
                                        tint = ObsidianColors.CellularCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                text = {
                                    Text(
                                        text = "OPEN WITH...",
                                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite)
                                    )
                                },
                                onClick = {
                                    imageMenuExpanded = false
                                    onOpenWithExternal(activeImage)
                                }
                            )
                        }
                    }
                }
            }
        }
        return
    }

    if (isPdf) {
        var isPdfFullscreen by remember { mutableStateOf(false) }
        var pdfMenuExpanded by remember { mutableStateOf(false) }
        var showGoToPageDialog by remember { mutableStateOf(false) }
        val pdfBridge = remember { PdfViewerBridge() }

        FullscreenSystemBarsEffect(isFullscreen = isPdfFullscreen)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianColors.Background)
        ) {
            if (!isPdfFullscreen) {
                // Music-style Hero Header for PDF reader
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ObsidianColors.ElevatedCard)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                            )
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            "Back",
                            tint = ObsidianColors.OffWhite,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Text(
                        text = currentTitle,
                        style = NeoPopTypography.HeadlineLarge.copy(fontSize = 18.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    Box {
                        IconButton(
                            onClick = { pdfMenuExpanded = true },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.Default.MoreVert,
                                "Menu",
                                tint = ObsidianColors.OffWhite,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                        val menuShape = RoundedCornerShape(10.dp)
                        DropdownMenu(
                            expanded = pdfMenuExpanded,
                            onDismissRequest = { pdfMenuExpanded = false },
                            shape = menuShape,
                            containerColor = ObsidianColors.ElevatedCard,
                            modifier = Modifier.border(1.dp, ObsidianColors.HairlineBorder, menuShape)
                        ) {
                            if (pdfBridge.pageCount > 0) {
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.FormatListNumbered,
                                            null,
                                            tint = ObsidianColors.ElectricMint,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    text = {
                                        Text(
                                            text = "GO TO PAGE...",
                                            style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite)
                                        )
                                    },
                                    onClick = {
                                        pdfMenuExpanded = false
                                        showGoToPageDialog = true
                                    }
                                )
                            }
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Brightness4,
                                        null,
                                        tint = if (pdfBridge.darkInvert) ObsidianColors.ElectricMint else ObsidianColors.OffWhite,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                text = {
                                    Text(
                                        text = if (pdfBridge.darkInvert) "LIGHT READING MODE" else "DARK READING MODE",
                                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite)
                                    )
                                },
                                onClick = {
                                    pdfMenuExpanded = false
                                    pdfBridge.toggleDarkInvert?.invoke()
                                }
                            )
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Fullscreen,
                                        null,
                                        tint = ObsidianColors.CellularCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                text = {
                                    Text(
                                        text = "FULL SCREEN",
                                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite)
                                    )
                                },
                                onClick = {
                                    pdfMenuExpanded = false
                                    isPdfFullscreen = true
                                }
                            )
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        Icons.AutoMirrored.Filled.OpenInNew,
                                        null,
                                        tint = ObsidianColors.CellularCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                text = {
                                    Text(
                                        text = "OPEN WITH...",
                                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite)
                                    )
                                },
                                    onClick = {
                                        pdfMenuExpanded = false
                                        onOpenWithExternal(primaryItem)
                                    }
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = ObsidianColors.HairlineBorder, thickness = 1.dp)
                }
            }

            PdfViewerPane(
                item = primaryItem,
                onOpenWithExternal = { onOpenWithExternal(primaryItem) },
                isFullscreen = isPdfFullscreen,
                onToggleFullscreen = { isPdfFullscreen = !isPdfFullscreen },
                bridge = pdfBridge,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        }

        if (showGoToPageDialog && pdfBridge.pageCount > 0) {
            PdfGoToPageDialog(
                currentPage = pdfBridge.currentPage,
                pageCount = pdfBridge.pageCount,
                onGoToPage = { page -> pdfBridge.jumpToPage?.invoke(page) },
                onDismiss = { showGoToPageDialog = false }
            )
        }
        return
    }

    FullscreenSystemBarsEffect(isFullscreen = false)

    Scaffold(
        containerColor = ObsidianColors.Background,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianColors.ElevatedCard)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                        )
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                // Borderless back button matching Music player hero section
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        "Back",
                        tint = ObsidianColors.OffWhite,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Text(
                    text = if (isAudio) "VELOCITY MUSIC" else currentTitle,
                    style = NeoPopTypography.HeadlineLarge.copy(fontSize = if (isAudio) 20.sp else 18.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (isAudio) {
                    val activeAudio = MusicPlaybackController.getInstance(context).state.collectAsStateWithLifecycle().value.currentItem
                        ?: primaryItem
                    if (activeAudio.isRemoteHttpStream()) {
                        IconButton(
                            onClick = { onDownloadStream(activeAudio) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.Default.Download,
                                "Download Stream",
                                tint = ObsidianColors.ElectricMint,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = { showPlaylistSheet = true },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.QueueMusic,
                            "Playlist",
                            tint = ObsidianColors.ElectricMint,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }

                Box {
                    IconButton(
                        onClick = { audioMenuExpanded = true },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Default.MoreVert,
                            "Menu",
                            tint = ObsidianColors.OffWhite,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    val menuShape = RoundedCornerShape(10.dp)
                    DropdownMenu(
                        expanded = audioMenuExpanded,
                        onDismissRequest = { audioMenuExpanded = false },
                        shape = menuShape,
                        containerColor = ObsidianColors.ElevatedCard,
                        modifier = Modifier.border(1.dp, ObsidianColors.HairlineBorder, menuShape)
                    ) {
                        if (isAudio) {
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.AutoFixHigh,
                                        null,
                                        tint = ObsidianColors.ElectricMint,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                text = {
                                    Text(
                                        text = "FIX METADATA",
                                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite)
                                    )
                                },
                                onClick = {
                                    audioMenuExpanded = false
                                    showFixMetadataDialog = true
                                }
                            )
                            val activeAudioForMenu = MusicPlaybackController.getInstance(context).state.value.currentItem ?: primaryItem
                            if (activeAudioForMenu.isRemoteHttpStream()) {
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.Download,
                                            null,
                                            tint = ObsidianColors.ElectricMint,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    text = {
                                        Text(
                                            text = "DOWNLOAD STREAM",
                                            style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.ElectricMint)
                                        )
                                    },
                                    onClick = {
                                        audioMenuExpanded = false
                                        onDownloadStream(activeAudioForMenu)
                                    }
                                )
                            }
                        }
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    Icons.AutoMirrored.Filled.OpenInNew,
                                    null,
                                    tint = ObsidianColors.CellularCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            text = {
                                Text(
                                    text = "OPEN WITH...",
                                    style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.OffWhite)
                                )
                            },
                            onClick = {
                                audioMenuExpanded = false
                                val activeItem = if (isAudio) {
                                    MusicPlaybackController.getInstance(context).state.value.currentItem ?: primaryItem
                                } else {
                                    primaryItem
                                }
                                onOpenWithExternal(activeItem)
                            }
                        )
                    }
                }
                }
                HorizontalDivider(color = ObsidianColors.HairlineBorder, thickness = 1.dp)
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (initialViewerType) {
                ViewerType.IMAGE -> Unit
                ViewerType.VIDEO -> Unit
                ViewerType.AUDIO -> {
                    val controller = remember(context) { MusicPlaybackController.getInstance(context) }
                    val musicState by controller.state.collectAsStateWithLifecycle()
                    AudioPlayerPane(
                        items = allItems,
                        initialIndex = initialIndex,
                        onTitleChange = { currentTitle = it }
                    )
                    if (showPlaylistSheet) {
                        AudioPlaylistBottomSheet(
                            items = musicState.items.ifEmpty { allItems },
                            currentIndex = musicState.currentIndex,
                            onSelectTrack = { idx -> controller.selectTrack(idx) },
                            onRemoveTrack = { idx ->
                                val remaining = (musicState.items.ifEmpty { allItems }).size - 1
                                controller.removeFromQueue(idx)
                                if (remaining <= 0) showPlaylistSheet = false
                            },
                            onDismiss = { showPlaylistSheet = false }
                        )
                    }
                    if (showFixMetadataDialog) {
                        val activeItem = musicState.currentItem ?: primaryItem
                        FixMetadataDialog(
                            item = activeItem,
                            onSaved = { controller.refreshCurrentMetadata() },
                            onDismiss = { showFixMetadataDialog = false }
                        )
                    }
                }
                ViewerType.PDF -> Unit
                ViewerType.TEXT -> TextAndCodeViewerPane(item = primaryItem)
                ViewerType.HEX -> HexViewerPane(item = primaryItem)
                ViewerType.APK -> ApkInspectorPane(
                    item = primaryItem,
                    onInstallOrOpenWith = { onOpenWithExternal(primaryItem) }
                )
                ViewerType.SQLITE -> SqliteInspectorPane(item = primaryItem)
                ViewerType.FONT -> FontViewerPane(item = primaryItem)
            }
        }
    }
}

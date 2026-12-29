package com.velocitydm.feature.filemanager.viewer

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.WrapText
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Brightness4
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Preview
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.velocitydm.core.ui.components.NeoPopBadge
import com.velocitydm.core.ui.components.NeoPopButton
import com.velocitydm.core.ui.theme.NeoPopTypography
import com.velocitydm.core.ui.theme.ObsidianColors
import com.velocitydm.feature.filemanager.data.FileTypeClassifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import kotlin.coroutines.coroutineContext

internal data class SavedPdfState(
    val pageIndex: Int = 0,
    val scrollOffset: Int = 0,
    val darkInvert: Boolean = false
)

internal object PdfReadingPrefs {
    private const val PREFS_NAME = "velocity_pdf_reading"
    private const val KEY_PAGES = "pdf_pages_json"
    private const val KEY_DARK_INVERT = "pdf_dark_invert"
    private const val MAX_TRACKED_PDFS = 200

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun pdfKey(item: ViewerPayloadItem): String? =
        item.localPath?.takeIf { it.isNotBlank() } ?: item.contentUri?.takeIf { it.isNotBlank() }

    fun loadState(context: Context, key: String?): SavedPdfState {
        val p = prefs(context)
        val dark = p.getBoolean(KEY_DARK_INVERT, false)
        if (key == null) return SavedPdfState(darkInvert = dark)
        return runCatching {
            val json = JSONObject(p.getString(KEY_PAGES, "{}") ?: "{}")
            val entry = json.optJSONObject(key)
            SavedPdfState(
                pageIndex = entry?.optInt("page", 0)?.coerceAtLeast(0) ?: 0,
                scrollOffset = entry?.optInt("offset", 0)?.coerceAtLeast(0) ?: 0,
                darkInvert = dark
            )
        }.getOrDefault(SavedPdfState(darkInvert = dark))
    }

    fun savePage(context: Context, key: String?, pageIndex: Int, scrollOffset: Int) {
        if (key == null) return
        runCatching {
            val p = prefs(context)
            val json = JSONObject(p.getString(KEY_PAGES, "{}") ?: "{}")
            val entry = JSONObject().apply {
                put("page", pageIndex.coerceAtLeast(0))
                put("offset", scrollOffset.coerceAtLeast(0))
            }
            json.put(key, entry)
            while (json.length() > MAX_TRACKED_PDFS) {
                val first = json.keys().asSequence().firstOrNull() ?: break
                json.remove(first)
            }
            p.edit().putString(KEY_PAGES, json.toString()).apply()
        }
    }

    fun saveDarkInvert(context: Context, darkInvert: Boolean) {
        prefs(context).edit().putBoolean(KEY_DARK_INVERT, darkInvert).apply()
    }
}

class PdfViewerBridge {
    var pageCount by mutableIntStateOf(0)
    var currentPage by mutableIntStateOf(1)
    var darkInvert by mutableStateOf(false)
    var jumpToPage: ((Int) -> Unit)? = null
    var toggleDarkInvert: (() -> Unit)? = null
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PdfViewerPane(
    item: ViewerPayloadItem,
    onOpenWithExternal: () -> Unit,
    isFullscreen: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    bridge: PdfViewerBridge? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val pdfKey = remember(item) { PdfReadingPrefs.pdfKey(item) }
    val initialSaved = remember(pdfKey) { PdfReadingPrefs.loadState(context, pdfKey) }

    var renderer by remember { mutableStateOf<PdfRenderer?>(null) }
    var pfd by remember { mutableStateOf<ParcelFileDescriptor?>(null) }
    var tempPdfFile by remember { mutableStateOf<File?>(null) }
    var pageCount by remember { mutableIntStateOf(0) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var darkInvert by remember { mutableStateOf(initialSaved.darkInvert) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var containerWidthPx by remember { mutableIntStateOf(1) }
    var containerHeightPx by remember { mutableIntStateOf(1) }
    var showGoToPageDialog by remember { mutableStateOf(false) }
    var showFullscreenHud by remember { mutableStateOf(true) }
    var hasRestoredSavedPage by remember(pdfKey) { mutableStateOf(false) }
    val pageBitmaps = remember { mutableStateMapOf<Int, Bitmap>() }
    val renderMutex = remember { Mutex() }

    LaunchedEffect(darkInvert) {
        PdfReadingPrefs.saveDarkInvert(context, darkInvert)
    }

    // Restore last reading page once PDF loads
    LaunchedEffect(pageCount, pdfKey) {
        if (pageCount > 0 && !hasRestoredSavedPage) {
            hasRestoredSavedPage = true
            val targetPage = initialSaved.pageIndex.coerceIn(0, pageCount - 1)
            val targetOffset = initialSaved.scrollOffset.coerceAtLeast(0)
            if (targetPage > 0 || targetOffset > 0) {
                listState.scrollToItem(targetPage, targetOffset)
                Toast.makeText(context, "Resumed page ${targetPage + 1}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Persist reading position as user scrolls
    LaunchedEffect(listState, pageCount, pdfKey) {
        if (pageCount <= 0) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collectLatest { (idx, offset) ->
                if (hasRestoredSavedPage) {
                    PdfReadingPrefs.savePage(context, pdfKey, idx, offset)
                }
            }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, pdfKey, pageCount) {
        val observer = LifecycleEventObserver { _, event ->
            if ((event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) && pageCount > 0) {
                PdfReadingPrefs.savePage(
                    context,
                    pdfKey,
                    listState.firstVisibleItemIndex,
                    listState.firstVisibleItemScrollOffset
                )
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(bridge, pageCount, listState.firstVisibleItemIndex, darkInvert) {
        val b = bridge ?: return@LaunchedEffect
        b.pageCount = pageCount
        b.currentPage = (listState.firstVisibleItemIndex + 1).coerceIn(1, pageCount.coerceAtLeast(1))
        b.darkInvert = darkInvert
        b.toggleDarkInvert = { darkInvert = !darkInvert }
        b.jumpToPage = { oneBasedPage ->
            if (pageCount > 0) {
                val target = (oneBasedPage - 1).coerceIn(0, pageCount - 1)
                scope.launch {
                    listState.scrollToItem(target, 0)
                    PdfReadingPrefs.savePage(context, pdfKey, target, 0)
                }
            }
        }
    }

    DisposableEffect(item) {
        onDispose {
            if (pageCount > 0) {
                PdfReadingPrefs.savePage(
                    context,
                    pdfKey,
                    listState.firstVisibleItemIndex,
                    listState.firstVisibleItemScrollOffset
                )
            }
            pageBitmaps.values.forEach { runCatching { it.recycle() } }
            pageBitmaps.clear()
            runCatching { renderer?.close() }
            runCatching { pfd?.close() }
            runCatching { tempPdfFile?.delete() }
            renderer = null
            pfd = null
            tempPdfFile = null
        }
    }

    LaunchedEffect(item) {
        withContext(Dispatchers.IO) {
            runCatching {
                val file = item.localPath?.let { File(it) }
                val descriptor = if (file != null && file.exists()) {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                } else {
                    val uri = Uri.parse(item.contentUri ?: error("Missing PDF URI"))
                    runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
                        ?: run {
                            val tmp = File.createTempFile("pdf_view_", ".pdf", context.cacheDir)
                            tempPdfFile = tmp
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                tmp.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
                            } ?: error("Unable to open PDF stream")
                            ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
                        }
                }
                pfd = descriptor
                val pdf = try {
                    PdfRenderer(descriptor)
                } catch (sec: SecurityException) {
                    runCatching { descriptor.close() }
                    pfd = null
                    throw sec
                } catch (t: Throwable) {
                    runCatching { descriptor.close() }
                    pfd = null
                    val uri = item.contentUri?.let { Uri.parse(it) }
                    if (uri != null && tempPdfFile == null) {
                        val tmp = File.createTempFile("pdf_view_", ".pdf", context.cacheDir)
                        tempPdfFile = tmp
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            tmp.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
                        } ?: throw t
                        val fallbackFd = ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
                        pfd = fallbackFd
                        PdfRenderer(fallbackFd)
                    } else {
                        throw t
                    }
                }
                renderer = pdf
                pageCount = pdf.pageCount
            }.onFailure { err ->
                errorMessage = if (err is SecurityException) {
                    "Encrypted PDF cannot be rendered natively. Use Open With..."
                } else {
                    err.message ?: "Unable to render PDF"
                }
            }
        }
    }

    val invertFilter = remember {
        ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    -1f, 0f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, 0f, -1f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianColors.Background)
            .then(
                if (isFullscreen) Modifier
                else Modifier.windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                )
            )
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Controls strip (hidden in fullscreen mode)
            if (!isFullscreen) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ObsidianColors.ElevatedCard)
                        .border(1.dp, ObsidianColors.HairlineBorder)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val currentVisible = listState.firstVisibleItemIndex + 1
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = pageCount > 0) { showGoToPageDialog = true }
                    ) {
                        NeoPopBadge(
                            text = if (pageCount > 0) "PAGE $currentVisible / $pageCount ▾" else "PDF",
                            accentColor = ObsidianColors.ElectricMint
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IconButton(
                            onClick = { darkInvert = !darkInvert },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                Icons.Default.Brightness4,
                                "Dark reading mode",
                                tint = if (darkInvert) ObsidianColors.ElectricMint else ObsidianColors.MutedText,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        IconButton(
                            onClick = onToggleFullscreen,
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                Icons.Default.Fullscreen,
                                "Full Screen",
                                tint = ObsidianColors.CellularCyan,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            if (errorMessage != null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Text("PDF ERROR", style = NeoPopTypography.HeadlineMedium)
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
                            Text("OPEN WITH...", style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.Background))
                        }
                    }
                }
            } else if (pageCount == 0) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = ObsidianColors.ElectricMint)
                }
            } else {
                val pdfTransformState = rememberTransformableState { zoomChange, panChange, _ ->
                    val nextScale = (zoomScale * zoomChange).coerceIn(1f, 3.5f)
                    zoomScale = nextScale
                    if (nextScale > 1.02f) {
                        val maxX = ((containerWidthPx * (nextScale - 1f)) / 2f).coerceAtLeast(0f)
                        val maxY = ((containerHeightPx * (nextScale - 1f)) / 2f).coerceAtLeast(0f)
                        val nextOffset = panOffset + panChange
                        panOffset = Offset(
                            nextOffset.x.coerceIn(-maxX, maxX),
                            nextOffset.y.coerceIn(-maxY, maxY)
                        )
                    } else {
                        panOffset = Offset.Zero
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clipToBounds()
                        .onSizeChanged {
                            containerWidthPx = it.width.coerceAtLeast(1)
                            containerHeightPx = it.height.coerceAtLeast(1)
                        }
                        .pointerInput(isFullscreen) {
                            detectTapGestures(
                                onTap = {
                                    if (isFullscreen) showFullscreenHud = !showFullscreenHud
                                },
                                onDoubleTap = {
                                    if (zoomScale > 1.2f) {
                                        zoomScale = 1f
                                        panOffset = Offset.Zero
                                    } else {
                                        zoomScale = 2f
                                    }
                                }
                            )
                        }
                        .transformable(
                            state = pdfTransformState,
                            canPan = { zoomScale > 1.02f }
                        )
                ) {
                    LazyColumn(
                        state = listState,
                        userScrollEnabled = zoomScale <= 1.02f,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = zoomScale
                                scaleY = zoomScale
                                translationX = panOffset.x
                                translationY = panOffset.y
                            }
                            .padding(horizontal = if (isFullscreen) 0.dp else 8.dp),
                        contentPadding = if (isFullscreen) {
                            WindowInsets.displayCutout.asPaddingValues()
                        } else {
                            PaddingValues(vertical = 10.dp)
                        },
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(pageCount, key = { it }) { pageIdx ->
                            val bmp = pageBitmaps[pageIdx]
                            LaunchedEffect(pageIdx, renderer) {
                                val pdf = renderer ?: return@LaunchedEffect
                                if (pageBitmaps[pageIdx] == null) {
                                    val rendered = withContext(Dispatchers.IO) {
                                        renderMutex.withLock {
                                            runCatching {
                                                pdf.openPage(pageIdx).use { page ->
                                                    if (page.width <= 0 || page.height <= 0) return@use null
                                                    var targetW = 1440
                                                    var targetH = ((targetW.toFloat() / page.width) * page.height).toInt().coerceAtLeast(1)
                                                    if (targetH > 4096) {
                                                        targetH = 4096
                                                        targetW = ((targetH.toFloat() / page.height) * page.width).toInt().coerceIn(1, 4096)
                                                    }
                                                    val b = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                                                    Canvas(b).drawColor(AndroidColor.WHITE)
                                                    page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                                    b
                                                }
                                            }.getOrNull()
                                        }
                                    }
                                    if (rendered != null) {
                                        pageBitmaps[pageIdx] = rendered
                                        val maxCachedPages = 10
                                        if (pageBitmaps.size > maxCachedPages) {
                                            val anchor = listState.firstVisibleItemIndex
                                            val evictKey = pageBitmaps.keys
                                                .filter { kotlin.math.abs(it - anchor) > 2 }
                                                .maxByOrNull { kotlin.math.abs(it - anchor) }
                                            if (evictKey != null) {
                                                pageBitmaps.remove(evictKey)
                                            }
                                        }
                                    }
                                }
                            }

                            val cardShape = RoundedCornerShape(if (isFullscreen) 0.dp else 8.dp)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(cardShape)
                                    .background(ObsidianColors.ElevatedCard, cardShape)
                                    .then(
                                        if (isFullscreen) Modifier
                                        else Modifier.border(1.dp, ObsidianColors.HairlineBorder, cardShape)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "Page ${pageIdx + 1}",
                                        contentScale = ContentScale.FillWidth,
                                        colorFilter = if (darkInvert) invertFilter else null,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(bmp.width.toFloat() / bmp.height.toFloat())
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(340.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator(
                                            color = ObsidianColors.ElectricMint,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Translucent fullscreen bottom HUD (Go To Page + Exit Fullscreen)
        AnimatedVisibility(
            visible = isFullscreen && showFullscreenHud && pageCount > 0,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(220)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                )
                .padding(14.dp)
        ) {
            val pillShape = RoundedCornerShape(12.dp)
            Row(
                modifier = Modifier
                    .clip(pillShape)
                    .background(ObsidianColors.Background.copy(alpha = 0.72f), pillShape)
                    .border(1.dp, ObsidianColors.HairlineBorder, pillShape)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "PAGE ${listState.firstVisibleItemIndex + 1} / $pageCount",
                    style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.ElectricMint, fontSize = 11.sp),
                    modifier = Modifier.clickable { showGoToPageDialog = true }
                )
                IconButton(onClick = onToggleFullscreen, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.FullscreenExit, "Exit Full Screen", tint = ObsidianColors.PureWhite, modifier = Modifier.size(19.dp))
                }
            }
        }

        if (showGoToPageDialog && pageCount > 0) {
            PdfGoToPageDialog(
                currentPage = (listState.firstVisibleItemIndex + 1).coerceIn(1, pageCount),
                pageCount = pageCount,
                onGoToPage = { page ->
                    val target = (page - 1).coerceIn(0, pageCount - 1)
                    scope.launch {
                        listState.scrollToItem(target, 0)
                        PdfReadingPrefs.savePage(context, pdfKey, target, 0)
                    }
                },
                onDismiss = { showGoToPageDialog = false }
            )
        }
    }
}

@Composable
internal fun PdfGoToPageDialog(
    currentPage: Int,
    pageCount: Int,
    onGoToPage: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var pageInput by remember(currentPage) { mutableStateOf(currentPage.toString()) }
    val parsed = pageInput.trim().toIntOrNull()
    val valid = parsed != null && parsed in 1..pageCount

    Dialog(onDismissRequest = onDismiss) {
        val shape = RoundedCornerShape(14.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(ObsidianColors.ElevatedCard, shape)
                .border(1.dp, ObsidianColors.HairlineBorder, shape)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("GO TO PAGE (1–$pageCount)", style = NeoPopTypography.HeadlineMedium)

            OutlinedTextField(
                value = pageInput,
                onValueChange = { input ->
                    if (input.length <= 6 && input.all { it.isDigit() }) {
                        pageInput = input
                    }
                },
                label = { Text("PAGE NUMBER", style = NeoPopTypography.LabelUppercase.copy(fontSize = 10.sp)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ObsidianColors.ElectricMint,
                    unfocusedBorderColor = ObsidianColors.HairlineBorder,
                    focusedTextColor = ObsidianColors.PureWhite,
                    unfocusedTextColor = ObsidianColors.PureWhite
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NeoPopButton(
                    onClick = {
                        onGoToPage(1)
                        onDismiss()
                    },
                    faceColor = ObsidianColors.SubtleSurface,
                    edgeColor = ObsidianColors.HairlineBorder,
                    bottomEdgeColor = ObsidianColors.Background,
                    height = 38.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("FIRST", style = NeoPopTypography.LabelUppercase.copy(fontSize = 10.sp))
                }
                NeoPopButton(
                    onClick = {
                        onGoToPage(pageCount)
                        onDismiss()
                    },
                    faceColor = ObsidianColors.SubtleSurface,
                    edgeColor = ObsidianColors.HairlineBorder,
                    bottomEdgeColor = ObsidianColors.Background,
                    height = 38.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("LAST ($pageCount)", style = NeoPopTypography.LabelUppercase.copy(fontSize = 10.sp))
                }
            }

            NeoPopButton(
                onClick = {
                    val target = parsed ?: currentPage
                    onGoToPage(target.coerceIn(1, pageCount))
                    onDismiss()
                },
                faceColor = if (valid) ObsidianColors.ElectricMint else ObsidianColors.SubtleSurface,
                edgeColor = if (valid) ObsidianColors.ElectricMintDim else ObsidianColors.HairlineBorder,
                bottomEdgeColor = if (valid) ObsidianColors.ElectricMintDim else ObsidianColors.Background,
                height = 42.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "JUMP TO PAGE",
                    style = NeoPopTypography.LabelUppercase.copy(
                        color = if (valid) ObsidianColors.Background else ObsidianColors.MutedText
                    )
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TextAndCodeViewerPane(
    item: ViewerPayloadItem,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var lines by remember { mutableStateOf<List<String>>(emptyList()) }
    var fullEditableText by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(true) }
    var truncatedNotice by remember { mutableStateOf<String?>(null) }
    var showLineNumbers by remember { mutableStateOf(true) }
    var wordWrap by remember { mutableStateOf(true) }
    var fontSizeSp by remember { mutableIntStateOf(13) }
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var activeMatchPos by remember { mutableIntStateOf(0) }
    var isEditing by remember { mutableStateOf(false) }
    var previewWeb by remember { mutableStateOf(false) }

    val ext = remember(item.displayName) { FileTypeClassifier.extensionOf(item.displayName) }
    val canPreviewHtml = ext in setOf("html", "htm", "xhtml", "md", "markdown")
    val canEdit = remember(item) {
        !item.isReadOnly && (
            (item.localPath != null && File(item.localPath).canWrite()) ||
                !item.contentUri.isNullOrBlank()
            )
    }

    LaunchedEffect(item) {
        isLoading = true
        withContext(Dispatchers.IO) {
            val maxBytes = 1024 * 1024 // 1 MB safe preview cap
            val rawBytes = runCatching {
                val file = item.localPath?.let { File(it) }
                if (file != null && file.exists()) {
                    val total = file.length()
                    if (total > maxBytes) {
                        truncatedNotice = "Showing first 1 MB of ${com.velocitydm.core.ui.util.Formatters.formatBytes(total)}"
                    }
                    file.inputStream().use { input ->
                        val buf = ByteArray(minOf(total, maxBytes.toLong()).toInt())
                        var off = 0
                        while (off < buf.size) {
                            val r = input.read(buf, off, buf.size - off)
                            if (r <= 0) break
                            off += r
                        }
                        buf.copyOf(off)
                    }
                } else {
                    val uri = Uri.parse(item.contentUri ?: "")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val baos = ByteArrayOutputStream()
                        val buf = ByteArray(32 * 1024)
                        var totalRead = 0
                        while (totalRead < maxBytes) {
                            val r = input.read(buf, 0, minOf(buf.size, maxBytes - totalRead))
                            if (r <= 0) break
                            baos.write(buf, 0, r)
                            totalRead += r
                        }
                        if (input.read() >= 0) {
                            truncatedNotice = "Showing first 1 MB"
                        }
                        baos.toByteArray()
                    } ?: ByteArray(0)
                }
            }.getOrDefault(ByteArray(0))

            val decoded = String(rawBytes, Charsets.UTF_8)
            fullEditableText = decoded
            lines = decoded.lines()
            isLoading = false
        }
    }

    val matchingLineIndices = remember(lines, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) emptyList()
        else lines.mapIndexedNotNull { idx, line ->
            if (line.contains(q, ignoreCase = true)) idx else null
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianColors.Background)
    ) {
        // Viewer Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianColors.ElevatedCard)
                .border(1.dp, ObsidianColors.HairlineBorder)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(onClick = { showSearch = !showSearch }, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Default.Search,
                    "Find",
                    tint = if (showSearch) ObsidianColors.CellularCyan else ObsidianColors.OffWhite,
                    modifier = Modifier.size(17.dp)
                )
            }
            IconButton(onClick = { showLineNumbers = !showLineNumbers }, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Default.FormatListNumbered,
                    "Line numbers",
                    tint = if (showLineNumbers) ObsidianColors.ElectricMint else ObsidianColors.MutedText,
                    modifier = Modifier.size(17.dp)
                )
            }
            IconButton(onClick = { wordWrap = !wordWrap }, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.AutoMirrored.Filled.WrapText,
                    "Word wrap",
                    tint = if (wordWrap) ObsidianColors.ElectricMint else ObsidianColors.MutedText,
                    modifier = Modifier.size(17.dp)
                )
            }
            IconButton(onClick = { fontSizeSp = (fontSizeSp - 1).coerceAtLeast(9) }, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.Remove, "Font -", tint = ObsidianColors.OffWhite, modifier = Modifier.size(15.dp))
            }
            Text("${fontSizeSp}sp", style = NeoPopTypography.MetricSmall)
            IconButton(onClick = { fontSizeSp = (fontSizeSp + 1).coerceAtMost(24) }, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.Add, "Font +", tint = ObsidianColors.OffWhite, modifier = Modifier.size(15.dp))
            }
            if (canPreviewHtml) {
                IconButton(onClick = { previewWeb = !previewWeb }, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Default.Preview,
                        "Preview",
                        tint = if (previewWeb) ObsidianColors.NeoGold else ObsidianColors.OffWhite,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
            if (canEdit && truncatedNotice == null) {
                if (isEditing) {
                    IconButton(
                        onClick = {
                            scope.launch(Dispatchers.IO) {
                                runCatching {
                                    val localPath = item.localPath
                                    if (localPath != null && File(localPath).canWrite()) {
                                        File(localPath).writeText(fullEditableText)
                                    } else {
                                        val uri = Uri.parse(requireNotNull(item.contentUri))
                                        context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                                            out.write(fullEditableText.toByteArray(Charsets.UTF_8))
                                            out.flush()
                                        } ?: error("File is read-only")
                                    }
                                }.onSuccess {
                                        withContext(Dispatchers.Main) {
                                            lines = fullEditableText.lines()
                                            isEditing = false
                                            Toast.makeText(context, "Saved ${item.displayName}", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    .onFailure { err ->
                                        withContext(Dispatchers.Main) {
                                            Toast.makeText(context, "Save failed: ${err.message}", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                            }
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.Save, "Save", tint = ObsidianColors.ElectricMint, modifier = Modifier.size(18.dp))
                    }
                } else {
                    IconButton(onClick = { isEditing = true; previewWeb = false }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Edit, "Edit", tint = ObsidianColors.NeoGold, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }

        AnimatedVisibility(visible = showSearch) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianColors.ElevatedCard)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it; activeMatchPos = 0 },
                    placeholder = { Text("Find in text...", style = NeoPopTypography.BodyMedium) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = ObsidianColors.PureWhite,
                        unfocusedTextColor = ObsidianColors.OffWhite,
                        focusedBorderColor = ObsidianColors.CellularCyan,
                        unfocusedBorderColor = ObsidianColors.HairlineBorder
                    ),
                    modifier = Modifier.weight(1f)
                )
                if (matchingLineIndices.isNotEmpty()) {
                    Text(
                        "${activeMatchPos + 1}/${matchingLineIndices.size}",
                        style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.ElectricMint)
                    )
                    IconButton(
                        onClick = {
                            activeMatchPos = if (activeMatchPos > 0) activeMatchPos - 1 else matchingLineIndices.lastIndex
                            scope.launch { listState.animateScrollToItem(matchingLineIndices[activeMatchPos]) }
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(Icons.Default.KeyboardArrowUp, null, tint = ObsidianColors.OffWhite)
                    }
                    IconButton(
                        onClick = {
                            activeMatchPos = (activeMatchPos + 1) % matchingLineIndices.size
                            scope.launch { listState.animateScrollToItem(matchingLineIndices[activeMatchPos]) }
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(Icons.Default.KeyboardArrowDown, null, tint = ObsidianColors.OffWhite)
                    }
                }
                IconButton(onClick = { showSearch = false; searchQuery = "" }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Close, null, tint = ObsidianColors.MutedText)
                }
            }
        }

        if (truncatedNotice != null) {
            Text(
                text = truncatedNotice!!,
                style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.NeoGold),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianColors.SubtleSurface)
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = ObsidianColors.ElectricMint)
            }
        } else if (previewWeb && canPreviewHtml) {
            val htmlContent = remember(fullEditableText, ext) {
                if (ext in setOf("md", "markdown")) {
                    val escaped = fullEditableText
                        .replace("&", "&amp;")
                        .replace("<", "&lt;")
                        .replace(">", "&gt;")
                    "<html><body style='background:#0D0D0D;color:#EAEAEA;font-family:sans-serif;padding:16px;white-space:pre-wrap;line-height:1.5;'>$escaped</body></html>"
                } else {
                    fullEditableText
                }
            }
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(AndroidColor.parseColor("#0D0D0D"))
                        settings.javaScriptEnabled = false
                        settings.allowFileAccess = false
                    }
                },
                update = { wv ->
                    if (wv.tag != htmlContent) {
                        wv.tag = htmlContent
                        wv.loadDataWithBaseURL(null, htmlContent, "text/html", "UTF-8", null)
                    }
                },
                onRelease = { wv ->
                    wv.stopLoading()
                    wv.destroy()
                },
                modifier = Modifier.fillMaxSize()
            )
        } else if (isEditing) {
            BasicTextField(
                value = fullEditableText,
                onValueChange = { fullEditableText = it },
                textStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = fontSizeSp.sp,
                    color = ObsidianColors.PureWhite,
                    lineHeight = (fontSizeSp + 5).sp
                ),
                cursorBrush = SolidColor(ObsidianColors.ElectricMint),
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp)
            )
        } else {
            val hScroll = rememberScrollState()
            var pinchAccum by remember { mutableFloatStateOf(fontSizeSp.toFloat()) }
            val textZoomState = rememberTransformableState { zoomChange, _, _ ->
                pinchAccum = (pinchAccum * zoomChange).coerceIn(10f, 24f)
                fontSizeSp = pinchAccum.toInt()
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .transformable(state = textZoomState, canPan = { false })
                    .then(if (!wordWrap) Modifier.horizontalScroll(hScroll) else Modifier),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                itemsIndexed(lines) { index, lineText ->
                    val highlighted = remember(lineText, searchQuery) {
                        highlightQuery(lineText, searchQuery)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        if (showLineNumbers) {
                            Text(
                                text = (index + 1).toString().padStart(4, ' '),
                                style = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = (fontSizeSp - 2).coerceAtLeast(8).sp,
                                    color = ObsidianColors.SubtleText,
                                    fontFeatureSettings = "tnum"
                                ),
                                modifier = Modifier.padding(end = 10.dp)
                            )
                        }
                        Text(
                            text = highlighted,
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = fontSizeSp.sp,
                                lineHeight = (fontSizeSp + 5).sp,
                                color = ObsidianColors.OffWhite
                            ),
                            softWrap = wordWrap
                        )
                    }
                }
            }
        }
    }
}

private fun highlightQuery(line: String, query: String) = buildAnnotatedString {
    append(line)
    val q = query.trim()
    if (q.isEmpty() || line.length > 16_384) return@buildAnnotatedString
    var start = 0
    var count = 0
    val maxSpansPerLine = 100
    while (count < maxSpansPerLine) {
        val idx = line.indexOf(q, startIndex = start, ignoreCase = true)
        if (idx < 0) break
        addStyle(
            style = SpanStyle(
                background = ObsidianColors.NeoGold,
                color = ObsidianColors.Background,
                fontWeight = FontWeight.Bold
            ),
            start = idx,
            end = idx + q.length
        )
        start = idx + q.length
        count++
    }
}

@Composable
fun HexViewerPane(
    item: ViewerPayloadItem,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var totalBytes by remember { mutableStateOf(0L) }
    var tempFileForUri by remember { mutableStateOf<File?>(null) }
    var backingFile by remember { mutableStateOf<File?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var showSearch by remember { mutableStateOf(false) }
    var hexQuery by remember { mutableStateOf("") }
    var matchByteOffset by remember { mutableStateOf<Long?>(null) }
    var searchJob by remember { mutableStateOf<Job?>(null) }

    val bytesPerRow = 16
    val rowCount = remember(totalBytes) {
        if (totalBytes <= 0L) 0 else ((totalBytes + bytesPerRow - 1) / bytesPerRow).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    DisposableEffect(item) {
        onDispose {
            searchJob?.cancel()
            tempFileForUri?.let { runCatching { it.delete() } }
        }
    }

    LaunchedEffect(item) {
        isLoading = true
        withContext(Dispatchers.IO) {
            val existing = item.localPath?.let { File(it) }?.takeIf { it.exists() }
            if (existing != null) {
                backingFile = existing
                totalBytes = existing.length()
            } else {
                val uri = Uri.parse(item.contentUri ?: "")
                val tmp = File.createTempFile("hex_view_", ".bin", context.cacheDir)
                tempFileForUri = tmp
                runCatching {
                    val maxHexCopyBytes = 64L * 1024L * 1024L // 64 MB cap for content URI staging
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var remaining = maxHexCopyBytes
                            while (remaining > 0L) {
                                val r = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                                if (r <= 0) break
                                out.write(buf, 0, r)
                                remaining -= r
                            }
                        }
                    }
                    backingFile = tmp
                    totalBytes = tmp.length()
                }
            }
            isLoading = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianColors.Background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianColors.ElevatedCard)
                .border(1.dp, ObsidianColors.HairlineBorder)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            NeoPopBadge(
                text = "HEX • ${com.velocitydm.core.ui.util.Formatters.formatBytes(totalBytes)}",
                accentColor = ObsidianColors.NeoGold
            )
            IconButton(onClick = { showSearch = !showSearch }, modifier = Modifier.size(30.dp)) {
                Icon(
                    Icons.Default.Search,
                    "Find ASCII/Hex",
                    tint = if (showSearch) ObsidianColors.CellularCyan else ObsidianColors.OffWhite,
                    modifier = Modifier.size(17.dp)
                )
            }
        }

        AnimatedVisibility(visible = showSearch) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianColors.ElevatedCard)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = hexQuery,
                    onValueChange = { hexQuery = it },
                    placeholder = { Text("Search ASCII text...", style = NeoPopTypography.BodyMedium) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = ObsidianColors.PureWhite,
                        unfocusedTextColor = ObsidianColors.OffWhite,
                        focusedBorderColor = ObsidianColors.CellularCyan,
                        unfocusedBorderColor = ObsidianColors.HairlineBorder
                    ),
                    modifier = Modifier.weight(1f)
                )
                NeoPopButton(
                    onClick = {
                        val file = backingFile ?: return@NeoPopButton
                        val needle = hexQuery.toByteArray(Charsets.UTF_8)
                        if (needle.isEmpty()) return@NeoPopButton
                        searchJob?.cancel()
                        searchJob = scope.launch {
                            val foundAt = withContext(Dispatchers.IO) {
                                searchBytesInFile(file, needle, startFrom = (matchByteOffset ?: -1L) + 1L)
                            }
                            if (foundAt >= 0L) {
                                matchByteOffset = foundAt
                                listState.animateScrollToItem(
                                    (foundAt / bytesPerRow).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                                )
                            } else {
                                matchByteOffset = null
                                Toast.makeText(context, "Pattern not found", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    faceColor = ObsidianColors.CellularCyan,
                    edgeColor = ObsidianColors.StrongBorder,
                    bottomEdgeColor = ObsidianColors.Background,
                    height = 40.dp,
                    modifier = Modifier.width(74.dp)
                ) {
                    Text("FIND", style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.Background, fontSize = 10.sp))
                }
            }
        }

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = ObsidianColors.ElectricMint)
            }
        } else {
            val blockCache = remember(backingFile) { LruCache<Int, ByteArray>(512) }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .horizontalScroll(rememberScrollState()),
                contentPadding = PaddingValues(10.dp)
            ) {
                items(rowCount, key = { it }) { rowIdx ->
                    val offset = rowIdx.toLong() * bytesPerRow
                    var rowBytes by remember(rowIdx, backingFile) {
                        mutableStateOf(blockCache.get(rowIdx))
                    }
                    LaunchedEffect(rowIdx, backingFile) {
                        val f = backingFile ?: return@LaunchedEffect
                        if (rowBytes == null) {
                            val loaded = withContext(Dispatchers.IO) {
                                runCatching {
                                    RandomAccessFile(f, "r").use { raf ->
                                        raf.seek(offset)
                                        val buf = ByteArray(bytesPerRow)
                                        val read = raf.read(buf)
                                        if (read > 0) buf.copyOf(read) else ByteArray(0)
                                    }
                                }.getOrDefault(ByteArray(0))
                            }
                            blockCache.put(rowIdx, loaded)
                            rowBytes = loaded
                        }
                    }

                    val bytes = rowBytes ?: ByteArray(0)
                    val hexPart = buildString {
                        for (i in 0 until bytesPerRow) {
                            if (i < bytes.size) {
                                append("%02X ".format(bytes[i].toInt() and 0xFF))
                            } else {
                                append("   ")
                            }
                            if (i == 7) append(" ")
                        }
                    }
                    val asciiPart = buildString {
                        for (b in bytes) {
                            val c = b.toInt() and 0xFF
                            append(if (c in 32..126) c.toChar() else '.')
                        }
                    }
                    val isMatchedRow = matchByteOffset != null &&
                        matchByteOffset!! >= offset &&
                        matchByteOffset!! < offset + bytesPerRow

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (isMatchedRow) ObsidianColors.NeoGold.copy(alpha = 0.16f) else Color.Transparent)
                            .padding(vertical = 1.5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "%08X  ".format(offset),
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = ObsidianColors.ElectricMint,
                                fontFeatureSettings = "tnum"
                            )
                        )
                        Text(
                            text = hexPart,
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = ObsidianColors.OffWhite,
                                fontFeatureSettings = "tnum"
                            )
                        )
                        Text(
                            text = " |$asciiPart|",
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = ObsidianColors.CellularCyan,
                                fontFeatureSettings = "tnum"
                            )
                        )
                    }
                }
            }
        }
    }
}

private suspend fun searchBytesInFile(file: File, needle: ByteArray, startFrom: Long): Long {
    RandomAccessFile(file, "r").use { raf ->
        val len = raf.length()
        if (startFrom >= len || needle.isEmpty()) return -1L
        val chunkSize = 64 * 1024
        val overlap = needle.size - 1
        var pos = startFrom.coerceAtLeast(0L)
        val buf = ByteArray(chunkSize + overlap)
        while (pos < len) {
            coroutineContext.ensureActive()
            raf.seek(pos)
            val read = raf.read(buf)
            if (read < needle.size) break
            for (i in 0..(read - needle.size)) {
                var match = true
                for (j in needle.indices) {
                    if (buf[i + j] != needle[j]) {
                        match = false
                        break
                    }
                }
                if (match) return pos + i
            }
            if (pos + read >= len) break
            pos += (read - overlap).coerceAtLeast(1)
        }
    }
    return -1L
}

package com.velocitydm.feature.filemanager.viewer

import android.graphics.BitmapFactory
import android.net.Uri
import android.webkit.WebView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.velocitydm.core.ui.theme.NeoPopTypography
import com.velocitydm.core.ui.theme.ObsidianColors
import com.velocitydm.core.ui.util.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class ImageViewerBridge {
    var rotateClockwise: (() -> Unit)? = null
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ImageViewerPane(
    items: List<ViewerPayloadItem>,
    initialIndex: Int,
    showControls: Boolean,
    isFullscreen: Boolean,
    onToggleControls: () -> Unit,
    onHideControls: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onTitleChange: (String) -> Unit,
    bridge: ImageViewerBridge? = null,
    modifier: Modifier = Modifier
) {
    if (items.isEmpty()) return

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val safeInitial = initialIndex.coerceIn(0, items.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInitial) { items.size }
    val thumbListState = rememberLazyListState()

    val currentIndex = pagerState.currentPage
    val current = items.getOrNull(currentIndex) ?: items.first()

    var currentScale by remember { mutableFloatStateOf(1f) }
    var currentRotation by remember(currentIndex) { mutableFloatStateOf(0f) }
    var dimensionsText by remember(currentIndex) { mutableStateOf("") }
    var fileSizeText by remember(currentIndex) { mutableStateOf("") }
    var interactionTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(bridge, currentIndex) {
        bridge?.rotateClockwise = {
            interactionTick++
            currentRotation = (currentRotation + 90f) % 360f
        }
    }

    LaunchedEffect(currentIndex, current) {
        currentScale = 1f
        onTitleChange(current.displayName)
        if (items.size > 1) {
            thumbListState.animateScrollToItem((currentIndex - 3).coerceAtLeast(0))
        }
        withContext(Dispatchers.IO) {
            val file = current.localPath?.let { File(it) }
            val uri = current.contentUri?.let { Uri.parse(it) }
            val isSvg = current.displayName.endsWith(".svg", ignoreCase = true) ||
                current.mimeType.equals("image/svg+xml", ignoreCase = true)
            if (!isSvg) {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                runCatching {
                    when {
                        file != null && file.exists() -> BitmapFactory.decodeFile(file.absolutePath, opts)
                        uri != null -> context.contentResolver.openInputStream(uri)?.use {
                            BitmapFactory.decodeStream(it, null, opts)
                        }
                    }
                }
                if (opts.outWidth > 0 && opts.outHeight > 0) {
                    dimensionsText = "${opts.outWidth} × ${opts.outHeight}"
                }
            }
            val bytes = file?.length() ?: runCatching {
                uri?.let { u ->
                    context.contentResolver.openAssetFileDescriptor(u, "r")?.use { it.length }
                } ?: -1L
            }.getOrDefault(-1L)
            fileSizeText = if (bytes > 0L) Formatters.formatBytes(bytes) else ""
        }
    }

    // Auto-hide controls & thumbnail carousel after inactivity
    LaunchedEffect(
        showControls,
        isFullscreen,
        interactionTick,
        pagerState.isScrollInProgress,
        thumbListState.isScrollInProgress
    ) {
        if (showControls && !isFullscreen && !pagerState.isScrollInProgress && !thumbListState.isScrollInProgress) {
            delay(3500L)
            onHideControls()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianColors.Background)
    ) {
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = currentScale <= 1.02f,
            modifier = Modifier.fillMaxSize()
        ) { pageIdx ->
            val pageItem = items[pageIdx]
            val isActivePage = pageIdx == currentIndex
            var scale by remember(pageIdx) { mutableFloatStateOf(1f) }
            var offset by remember(pageIdx) { mutableStateOf(Offset.Zero) }
            var pageWidthPx by remember { mutableIntStateOf(1) }
            var pageHeightPx by remember { mutableIntStateOf(1) }
            var svgMarkup by remember(pageIdx) { mutableStateOf<String?>(null) }

            val isSvg = remember(pageItem.displayName, pageItem.mimeType) {
                pageItem.displayName.endsWith(".svg", ignoreCase = true) ||
                    pageItem.mimeType.equals("image/svg+xml", ignoreCase = true)
            }

            if (isSvg) {
                LaunchedEffect(pageIdx, pageItem) {
                    withContext(Dispatchers.IO) {
                        val file = pageItem.localPath?.let { File(it) }
                        val uri = pageItem.contentUri?.let { Uri.parse(it) }
                        svgMarkup = runCatching {
                            when {
                                file != null && file.exists() -> file.inputStream().use {
                                    OnlineSubtitleFetcher.readBoundedBytes(it, 2 * 1024 * 1024)
                                        .toString(Charsets.UTF_8)
                                }
                                uri != null -> context.contentResolver.openInputStream(uri)?.use {
                                    OnlineSubtitleFetcher.readBoundedBytes(it, 2 * 1024 * 1024)
                                        .toString(Charsets.UTF_8)
                                }
                                else -> null
                            }
                        }.getOrNull()
                    }
                }
            }

            LaunchedEffect(isActivePage) {
                if (!isActivePage) {
                    scale = 1f
                    offset = Offset.Zero
                }
            }

            val transformState = rememberTransformableState { zoomChange, panChange, _ ->
                val nextScale = (scale * zoomChange).coerceIn(1f, 6f)
                scale = nextScale
                if (isActivePage) currentScale = nextScale
                if (nextScale > 1.02f) {
                    val maxX = ((pageWidthPx * (nextScale - 1f)) / 2f).coerceAtLeast(0f)
                    val maxY = ((pageHeightPx * (nextScale - 1f)) / 2f).coerceAtLeast(0f)
                    val nextOffset = offset + panChange
                    offset = Offset(
                        nextOffset.x.coerceIn(-maxX, maxX),
                        nextOffset.y.coerceIn(-maxY, maxY)
                    )
                } else {
                    offset = Offset.Zero
                }
            }

            if (isSvg && svgMarkup != null) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            setBackgroundColor(android.graphics.Color.parseColor("#0D0D0D"))
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.javaScriptEnabled = false
                            settings.allowFileAccess = false
                        }
                    },
                    update = { webView ->
                        val markup = svgMarkup ?: return@AndroidView
                        if (webView.tag != markup) {
                            webView.tag = markup
                            val html = """
                                <html><body style="margin:0;padding:16px;background:#0D0D0D;display:flex;align-items:center;justify-content:center;min-height:100vh;">
                                $markup
                                </body></html>
                            """.trimIndent()
                            webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                        }
                    },
                    onRelease = { webView ->
                        webView.stopLoading()
                        webView.destroy()
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(pageIdx) {
                            detectTapGestures(onTap = {
                                interactionTick++
                                onToggleControls()
                            })
                        }
                )
            } else {
                val data: Any? = pageItem.localPath?.let { File(it) }
                    ?: pageItem.contentUri?.let { Uri.parse(it) }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged {
                            pageWidthPx = it.width.coerceAtLeast(1)
                            pageHeightPx = it.height.coerceAtLeast(1)
                        }
                        .pointerInput(pageIdx) {
                            detectTapGestures(
                                onTap = {
                                    interactionTick++
                                    onToggleControls()
                                },
                                onDoubleTap = {
                                    interactionTick++
                                    if (scale > 1.2f) {
                                        scale = 1f
                                        offset = Offset.Zero
                                    } else {
                                        scale = 2.5f
                                    }
                                    if (isActivePage) currentScale = scale
                                }
                            )
                        }
                        .transformable(
                            state = transformState,
                            canPan = { scale > 1.02f }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(data)
                            .crossfade(true)
                            .build(),
                        contentDescription = pageItem.displayName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offset.x
                                translationY = offset.y
                                rotationZ = if (isActivePage) currentRotation else 0f
                            }
                    )
                }
            }
        }

        // Translucent iPhone-style Bottom Thumbnail Carousel & Metadata Strip (auto-hides)
        AnimatedVisibility(
            visible = showControls && !isFullscreen,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(240)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianColors.Background.copy(alpha = 0.68f))
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                    )
                    .padding(top = 8.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Metadata + quick Rotate / Fullscreen row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val info = listOfNotNull(
                        if (items.size > 1) "${currentIndex + 1} / ${items.size}" else null,
                        dimensionsText.takeIf { it.isNotEmpty() },
                        fileSizeText.takeIf { it.isNotEmpty() },
                        if (currentScale > 1.05f) "${"%.1f".format(currentScale)}x" else null
                    ).joinToString(" • ")

                    Text(
                        text = info.ifEmpty { current.mimeType },
                        style = NeoPopTypography.MetricSmall.copy(
                            color = ObsidianColors.OffWhite,
                            fontSize = 11.sp
                        ),
                        modifier = Modifier.weight(1f)
                    )

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                interactionTick++
                                currentRotation = (currentRotation + 90f) % 360f
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.RotateRight,
                                "Rotate",
                                tint = ObsidianColors.CellularCyan,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        IconButton(
                            onClick = onToggleFullscreen,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                Icons.Default.Fullscreen,
                                "Full Screen",
                                tint = ObsidianColors.ElectricMint,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                }

                // iPhone Photos-style bottom thumbnail carousel
                if (items.size > 1) {
                    LazyRow(
                        state = thumbListState,
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        itemsIndexed(items, key = { idx, item -> "${idx}_${item.localPath ?: item.contentUri}" }) { idx, thumbItem ->
                            val isSelected = idx == currentIndex
                            val thumbWidth by animateDpAsState(
                                targetValue = if (isSelected) 46.dp else 30.dp,
                                animationSpec = tween(160),
                                label = "thumb_width"
                            )
                            val thumbData: Any? = thumbItem.localPath?.let { File(it) }
                                ?: thumbItem.contentUri?.let { Uri.parse(it) }
                            val thumbShape = RoundedCornerShape(6.dp)

                            Box(
                                modifier = Modifier
                                    .padding(horizontal = if (isSelected) 5.dp else 0.dp)
                                    .width(thumbWidth)
                                    .height(44.dp)
                                    .clip(thumbShape)
                                    .background(ObsidianColors.ElevatedCard)
                                    .border(
                                        width = if (isSelected) 2.dp else 0.5.dp,
                                        color = if (isSelected) ObsidianColors.ElectricMint else ObsidianColors.PureWhite.copy(alpha = 0.22f),
                                        shape = thumbShape
                                    )
                                    .clickable {
                                        interactionTick++
                                        scope.launch {
                                            pagerState.animateScrollToPage(idx)
                                        }
                                    }
                            ) {
                                AsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .data(thumbData)
                                        .size(160)
                                        .crossfade(true)
                                        .build(),
                                    contentDescription = thumbItem.displayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }
            }
        }

        // Subtle floating Exit Fullscreen pill when user taps in fullscreen mode
        AnimatedVisibility(
            visible = isFullscreen && showControls,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(240)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                )
                .padding(16.dp)
        ) {
            val pillShape = RoundedCornerShape(10.dp)
            Row(
                modifier = Modifier
                    .clip(pillShape)
                    .background(ObsidianColors.Background.copy(alpha = 0.72f), pillShape)
                    .border(1.dp, ObsidianColors.ElectricMint.copy(alpha = 0.6f), pillShape)
                    .clickable { onToggleFullscreen() }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    Icons.Default.FullscreenExit,
                    "Exit Full Screen",
                    tint = ObsidianColors.ElectricMint,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    "EXIT FULL SCREEN",
                    style = NeoPopTypography.LabelUppercase.copy(fontSize = 10.sp, color = ObsidianColors.PureWhite)
                )
            }
        }
    }
}

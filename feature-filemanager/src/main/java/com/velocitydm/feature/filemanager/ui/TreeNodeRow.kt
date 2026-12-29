package com.velocitydm.feature.filemanager.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Downloading
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.FontDownload
import androidx.compose.material.icons.filled.Html
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SnippetFolder
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.velocitydm.core.ui.components.NeoPopBadge
import com.velocitydm.core.ui.theme.NeoPopTypography
import com.velocitydm.core.ui.theme.ObsidianColors
import com.velocitydm.core.ui.theme.VelocityIcons
import com.velocitydm.core.ui.util.Formatters
import com.velocitydm.feature.filemanager.data.FileTypeClassifier
import com.velocitydm.feature.filemanager.model.FileCategory
import com.velocitydm.feature.filemanager.model.FileNodeLocation
import com.velocitydm.feature.filemanager.model.TreeNode
import com.velocitydm.feature.filemanager.model.TreeRootKind
import com.velocitydm.feature.filemanager.viewer.ApkIconCache
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val NODE_DATE_FORMAT = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("dd MMM yy HH:mm", Locale.US)
}

data class NodeVisual(
    val icon: ImageVector,
    val accent: Color
)

fun resolveFileCategoryVisual(
    category: FileCategory,
    isExpanded: Boolean = false
): NodeVisual = when (category) {
    FileCategory.FOLDER -> NodeVisual(
        if (isExpanded) Icons.Default.FolderOpen else Icons.Default.Folder,
        ObsidianColors.NeoGold
    )
    FileCategory.ARCHIVE -> NodeVisual(Icons.Default.FolderZip, ObsidianColors.NeoGold)
    FileCategory.IMAGE -> NodeVisual(Icons.Default.Image, ObsidianColors.CellularCyan)
    FileCategory.VIDEO -> NodeVisual(Icons.Default.Movie, ObsidianColors.CellularCyan)
    FileCategory.AUDIO -> NodeVisual(Icons.Default.MusicNote, ObsidianColors.ElectricMint)
    FileCategory.PDF -> NodeVisual(Icons.Default.PictureAsPdf, ObsidianColors.CoralRed)
    FileCategory.CODE -> NodeVisual(Icons.Default.Code, ObsidianColors.ElectricMint)
    FileCategory.MARKDOWN -> NodeVisual(Icons.Default.Description, ObsidianColors.OffWhite)
    FileCategory.HTML -> NodeVisual(Icons.Default.Html, ObsidianColors.CellularCyan)
    FileCategory.TEXT -> NodeVisual(Icons.Default.Description, ObsidianColors.OffWhite)
    FileCategory.APK -> NodeVisual(Icons.Default.Android, ObsidianColors.ElectricMint)
    FileCategory.SQLITE -> NodeVisual(Icons.Default.TableChart, ObsidianColors.NeoGold)
    FileCategory.FONT -> NodeVisual(Icons.Default.FontDownload, ObsidianColors.OffWhite)
    FileCategory.TORRENT -> NodeVisual(VelocityIcons.Torrent, ObsidianColors.NeoGold)
    FileCategory.BINARY -> NodeVisual(Icons.Default.Terminal, ObsidianColors.MutedText)
}

fun getCachedApkIconBitmap(file: java.io.File): Bitmap? = ApkIconCache.getCached(file)

suspend fun loadApkIconBitmap(context: android.content.Context, file: java.io.File): Bitmap? =
    ApkIconCache.loadIcon(context, file)

fun resolveVelocityFolderVisual(folderName: String): NodeVisual {
    return when (folderName.trim().lowercase(Locale.US)) {
        "movies", "movie", "videos", "video", "films" -> NodeVisual(Icons.Default.VideoLibrary, ObsidianColors.CellularCyan)
        "music", "audio", "songs", "mp3" -> NodeVisual(Icons.Default.LibraryMusic, ObsidianColors.ElectricMint)
        "docs", "documents", "doc", "pdfs", "pdf", "books", "ebooks" -> NodeVisual(Icons.Default.SnippetFolder, ObsidianColors.OffWhite)
        "images", "image", "pictures", "photos", "dcim" -> NodeVisual(Icons.Default.PhotoLibrary, ObsidianColors.CellularCyan)
        "apps", "app", "apks", "apk" -> NodeVisual(Icons.Default.Android, ObsidianColors.ElectricMint)
        "archives", "archive", "zip", "zips", "compressed" -> NodeVisual(Icons.Default.FolderZip, ObsidianColors.NeoGold)
        "torrents", "torrent" -> NodeVisual(VelocityIcons.Torrent, ObsidianColors.NeoGold)
        "misc", "other", "others" -> NodeVisual(Icons.Default.FolderSpecial, ObsidianColors.NeoGold)
        else -> NodeVisual(Icons.Default.Folder, ObsidianColors.NeoGold)
    }
}

fun resolveNodeVisual(node: TreeNode): NodeVisual {
    return when (node.location) {
        is FileNodeLocation.PermissionGate -> NodeVisual(Icons.Default.Security, ObsidianColors.NeoGold)
        is FileNodeLocation.EmptyNotice -> NodeVisual(Icons.Default.FolderOpen, ObsidianColors.MutedText)
        else -> {
            if (node.isDirectory && node.rootKind == TreeRootKind.VELOCITY_DOWNLOADS) {
                resolveVelocityFolderVisual(node.name)
            } else {
                resolveFileCategoryVisual(node.category, node.isExpanded)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TreeNodeRow(
    node: TreeNode,
    isSelected: Boolean,
    isActiveFocus: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleExpand: () -> Unit,
    onOpenMenu: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val visual = remember(node.id, node.category, node.isExpanded, node.rootKind, node.name) {
        resolveNodeVisual(node)
    }
    val chevronRotation by animateFloatAsState(
        targetValue = if (node.isExpanded) 90f else 0f,
        animationSpec = spring(stiffness = 700f),
        label = "tree_chevron"
    )

    // Special inline banners inside tree (Permission Gate / Empty Notice)
    if (node.location is FileNodeLocation.PermissionGate || node.location is FileNodeLocation.EmptyNotice) {
        val isPerm = node.location is FileNodeLocation.PermissionGate
        val boxShape = RoundedCornerShape(8.dp)
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .clip(boxShape)
                .background(
                    if (isPerm) ObsidianColors.NeoGold.copy(alpha = 0.1f) else ObsidianColors.SubtleSurface,
                    boxShape
                )
                .border(
                    1.dp,
                    if (isPerm) ObsidianColors.NeoGold.copy(alpha = 0.55f) else ObsidianColors.HairlineBorder,
                    boxShape
                )
                .clickable(enabled = isPerm) { onClick() }
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = visual.icon,
                contentDescription = null,
                tint = visual.accent,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = node.name,
                    style = NeoPopTypography.TitleMedium.copy(
                        fontSize = 12.sp,
                        color = if (isPerm) ObsidianColors.NeoGold else ObsidianColors.OffWhite
                    )
                )
                if (!node.subtitle.isNullOrBlank()) {
                    Text(
                        text = node.subtitle,
                        style = NeoPopTypography.MetricSmall.copy(fontSize = 10.sp)
                    )
                }
            }
            if (isPerm) {
                NeoPopBadge(text = "ALLOW", accentColor = ObsidianColors.NeoGold, filled = true)
            }
        }
        return
    }

    // Standard X-plore hierarchical tree item (folders, files, archives)
    val clampedLevel = minOf(node.depth, 8)
    val indentStepDp = 16.dp
    val indentPxOffset = clampedLevel * 16f
    val rowBg = when {
        isSelected -> ObsidianColors.ElectricMint.copy(alpha = 0.16f)
        isActiveFocus -> ObsidianColors.SubtleSurface.copy(alpha = 0.65f)
        else -> Color.Transparent
    }
    val lineColor = ObsidianColors.HairlineBorder
    val activeLineColor = ObsidianColors.ElectricMint.copy(alpha = 0.45f)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(rowBg)
            .drawBehind {
                val stepPx = indentStepDp.toPx()
                val strokePx = 1.dp.toPx()
                val midY = size.height * 0.5f

                // Selection accent bar on far left edge
                if (isSelected) {
                    drawRect(
                        color = ObsidianColors.ElectricMint,
                        topLeft = Offset.Zero,
                        size = androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height)
                    )
                }

                // Draw ancestor vertical rails matching X-plore's tree lines
                for (level in 0 until clampedLevel) {
                    val x = 12.dp.toPx() + level * stepPx + stepPx * 0.5f
                    val isDirectParentRail = level == clampedLevel - 1
                    val railColor = if (node.isInActiveBranch && isDirectParentRail) activeLineColor else lineColor
                    if (isDirectParentRail) {
                        drawLine(
                            color = railColor,
                            start = Offset(x, 0f),
                            end = Offset(x, midY),
                            strokeWidth = strokePx
                        )
                        drawLine(
                            color = railColor,
                            start = Offset(x, midY),
                            end = Offset(x + stepPx * 0.55f, midY),
                            strokeWidth = strokePx
                        )
                        if (!node.isLastSibling) {
                            drawLine(
                                color = railColor,
                                start = Offset(x, midY),
                                end = Offset(x, size.height),
                                strokeWidth = strokePx
                            )
                        }
                    } else if (level < node.ancestorHasNextSibling.size && node.ancestorHasNextSibling[level]) {
                        drawLine(
                            color = lineColor,
                            start = Offset(x, 0f),
                            end = Offset(x, size.height),
                            strokeWidth = strokePx
                        )
                    }
                }
                // Subtle bottom hairline separator
                drawLine(
                    color = ObsidianColors.HairlineBorder.copy(alpha = 0.35f),
                    start = Offset(12.dp.toPx() + indentPxOffset.dp.toPx(), size.height - strokePx * 0.5f),
                    end = Offset(size.width, size.height - strokePx * 0.5f),
                    strokeWidth = strokePx * 0.6f
                )
            }
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    if (node.isSelectable) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongClick()
                    }
                }
            )
            .padding(
                start = 12.dp + indentStepDp * clampedLevel,
                end = 6.dp,
                top = 7.dp,
                bottom = 7.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Expand chevron / loading indicator
        Box(
            modifier = Modifier
                .size(22.dp)
                .then(if (node.isExpandable) Modifier.clickable { onToggleExpand() } else Modifier),
            contentAlignment = Alignment.Center
        ) {
            when {
                node.isLoading -> {
                    CircularProgressIndicator(
                        color = visual.accent,
                        strokeWidth = 1.8.dp,
                        modifier = Modifier.size(13.dp)
                    )
                }
                node.isExpandable -> {
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = if (node.isExpanded) "Collapse" else "Expand",
                        tint = if (node.isExpanded) visual.accent else ObsidianColors.MutedText,
                        modifier = Modifier
                            .size(16.dp)
                            .graphicsLayer { rotationZ = chevronRotation }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(4.dp))

        // Icon, live image thumbnail, or extracted APK app icon
        val iconShape = RoundedCornerShape(8.dp)
        val rowContext = LocalContext.current
        val thumbModel = remember(node.id, node.category, node.location) {
            if (node.category == FileCategory.IMAGE) {
                when (val loc = node.location) {
                    is FileNodeLocation.LocalFile -> loc.asFile()
                    is FileNodeLocation.MediaStoreItem -> Uri.parse(loc.contentUri)
                    is FileNodeLocation.SafNode -> Uri.parse(loc.documentUri)
                    else -> null
                }
            } else null
        }
        val apkFileForIcon = remember(node.id, node.category, node.location) {
            if (node.category == FileCategory.APK && node.location is FileNodeLocation.LocalFile) {
                node.location.asFile()
            } else null
        }
        val apkIconBitmap by produceState<Bitmap?>(
            initialValue = apkFileForIcon?.let { ApkIconCache.getCached(it) },
            key1 = apkFileForIcon?.absolutePath,
            key2 = apkFileForIcon?.lastModified()
        ) {
            value = apkFileForIcon?.let { ApkIconCache.loadIcon(rowContext, it) }
        }

        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(iconShape)
                .background(
                    if (isSelected) ObsidianColors.ElectricMint.copy(alpha = 0.22f)
                    else visual.accent.copy(alpha = 0.13f),
                    iconShape
                )
                .border(
                    if (isSelected) 1.5.dp else 1.dp,
                    if (isSelected) ObsidianColors.ElectricMint else visual.accent.copy(alpha = 0.4f),
                    iconShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (thumbModel != null) {
                AsyncImage(
                    model = ImageRequest.Builder(rowContext)
                        .data(thumbModel)
                        .crossfade(true)
                        .size(96)
                        .build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize()
                )
            } else if (apkIconBitmap != null) {
                Image(
                    bitmap = apkIconBitmap!!.asImageBitmap(),
                    contentDescription = node.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .matchParentSize()
                        .padding(3.dp)
                        .clip(RoundedCornerShape(6.dp))
                )
            } else {
                Icon(
                    imageVector = visual.icon,
                    contentDescription = null,
                    tint = if (isSelected) ObsidianColors.ElectricMint else visual.accent,
                    modifier = Modifier.size(18.dp)
                )
            }
            if (node.requiresPermission) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(14.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(ObsidianColors.Background)
                        .border(0.8.dp, ObsidianColors.NeoGold.copy(alpha = 0.7f), RoundedCornerShape(4.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = "Permission required",
                        tint = ObsidianColors.NeoGold,
                        modifier = Modifier.size(9.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = node.name,
                style = NeoPopTypography.TitleMedium.copy(
                    fontSize = 13.sp,
                    color = when {
                        isSelected -> ObsidianColors.ElectricMint
                        node.isHidden -> ObsidianColors.MutedText
                        else -> ObsidianColors.PureWhite
                    }
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(1.dp))
            val metaText = remember(
                node.subtitle,
                node.sizeBytes,
                node.childFolderCount,
                node.childFileCount,
                node.lastModifiedMillis,
                node.isDirectory
            ) {
                buildNodeMetadataLine(node)
            }
            Text(
                text = metaText,
                style = NeoPopTypography.MetricSmall.copy(
                    fontSize = 10.sp,
                    color = ObsidianColors.MutedText
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(6.dp))

        // Right-aligned extension badge
        val ext = FileTypeClassifier.extensionOf(node.name).uppercase()
        if (!node.isDirectory && ext.isNotEmpty()) {
            Text(
                text = ext,
                style = NeoPopTypography.MetricSmall.copy(
                    fontSize = 9.sp,
                    color = visual.accent
                ),
                maxLines = 1,
                modifier = Modifier.padding(end = 6.dp)
            )
        }

        IconButton(
            onClick = onOpenMenu,
            modifier = Modifier.size(28.dp)
        ) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = "Options",
                tint = ObsidianColors.MutedText,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

private fun buildNodeMetadataLine(node: TreeNode): String {
    if (!node.subtitle.isNullOrBlank()) return node.subtitle
    val parts = mutableListOf<String>()
    if (node.sizeBytes >= 0L) {
        parts.add(Formatters.formatBytes(node.sizeBytes))
    }
    if (node.isDirectory) {
        node.childFileCount?.let { files ->
            parts.add(if (files == 1) "1 file" else "$files files")
        }
    }
    if (node.lastModifiedMillis > 0L) {
        NODE_DATE_FORMAT.get()?.let { fmt ->
            parts.add(fmt.format(Date(node.lastModifiedMillis)))
        }
    }
    return parts.joinToString(" • ").ifEmpty { if (node.isDirectory) "Folder" else "File" }
}

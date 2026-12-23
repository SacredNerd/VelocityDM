package com.velocitydm.feature.filemanager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.velocitydm.core.storage.export.TrashEntry
import com.velocitydm.core.ui.components.NeoPopButton
import com.velocitydm.core.ui.theme.NeoPopTypography
import com.velocitydm.core.ui.theme.ObsidianColors
import com.velocitydm.core.ui.util.Formatters
import com.velocitydm.feature.filemanager.model.DiskMapSegment
import com.velocitydm.feature.filemanager.model.FileNodeLocation
import com.velocitydm.feature.filemanager.model.TreeNode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
private fun neoPopFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = ObsidianColors.PureWhite,
    unfocusedTextColor = ObsidianColors.OffWhite,
    focusedBorderColor = ObsidianColors.ElectricMint,
    unfocusedBorderColor = ObsidianColors.HairlineBorder,
    cursorColor = ObsidianColors.ElectricMint,
    focusedLabelColor = ObsidianColors.ElectricMint,
    unfocusedLabelColor = ObsidianColors.MutedText
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeContextSheet(
    node: TreeNode,
    isPinned: Boolean = false,
    onDismiss: () -> Unit,
    onOpenWithExternal: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onZip: () -> Unit,
    onRename: () -> Unit,
    onToggleHidden: (() -> Unit)? = null,
    onShare: () -> Unit,
    onProperties: () -> Unit,
    onTogglePin: (() -> Unit)? = null,
    onDiskMap: (() -> Unit)? = null,
    onDelete: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val visual = remember(node.id) { resolveNodeVisual(node) }
    val isHidden = node.name.startsWith('.')

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ObsidianColors.ElevatedCard,
        contentColor = ObsidianColors.PureWhite
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Compact header with Hide/Unhide, Rename, and optional "Open with..." buttons
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                val iconShape = RoundedCornerShape(8.dp)
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(iconShape)
                        .background(visual.accent.copy(alpha = 0.14f), iconShape)
                        .border(1.dp, visual.accent.copy(alpha = 0.45f), iconShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(visual.icon, null, tint = visual.accent, modifier = Modifier.size(18.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = node.name,
                        style = NeoPopTypography.TitleMedium.copy(fontSize = 13.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (node.sizeBytes >= 0L) Formatters.formatBytes(node.sizeBytes) else "Folder",
                        style = NeoPopTypography.MetricSmall.copy(fontSize = 10.sp)
                    )
                }
                if (onToggleHidden != null) {
                    IconButton(
                        onClick = { onDismiss(); onToggleHidden() },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = if (isHidden) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                            contentDescription = if (isHidden) "Unhide" else "Hide (prepend .)",
                            tint = if (isHidden) ObsidianColors.NeoGold else ObsidianColors.OffWhite,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                IconButton(
                    onClick = { onDismiss(); onRename() },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Rename",
                        tint = ObsidianColors.OffWhite,
                        modifier = Modifier.size(18.dp)
                    )
                }
                if (!node.isDirectory) {
                    IconButton(
                        onClick = { onDismiss(); onOpenWithExternal() },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = "Open with...",
                            tint = ObsidianColors.CellularCyan,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Compact 3x2 icon grid with the 6 essential operations
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CompactActionTile(
                        icon = Icons.Default.ContentCopy,
                        label = "COPY",
                        accent = ObsidianColors.OffWhite,
                        onClick = { onDismiss(); onCopy() },
                        modifier = Modifier.weight(1f)
                    )
                    CompactActionTile(
                        icon = Icons.AutoMirrored.Filled.DriveFileMove,
                        label = "MOVE",
                        accent = ObsidianColors.OffWhite,
                        onClick = { onDismiss(); onMove() },
                        modifier = Modifier.weight(1f)
                    )
                    CompactActionTile(
                        icon = Icons.Default.FolderZip,
                        label = "ZIP",
                        accent = ObsidianColors.NeoGold,
                        onClick = { onDismiss(); onZip() },
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CompactActionTile(
                        icon = Icons.Default.Share,
                        label = "SHARE",
                        accent = ObsidianColors.ElectricMint,
                        onClick = { onDismiss(); onShare() },
                        modifier = Modifier.weight(1f)
                    )
                    CompactActionTile(
                        icon = Icons.Default.Info,
                        label = "PROPERTIES",
                        accent = ObsidianColors.CellularCyan,
                        onClick = { onDismiss(); onProperties() },
                        modifier = Modifier.weight(1f)
                    )
                    CompactActionTile(
                        icon = Icons.Default.Delete,
                        label = "DELETE",
                        accent = ObsidianColors.CoralRed,
                        onClick = { onDismiss(); onDelete() },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (onTogglePin != null || onDiskMap != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (onTogglePin != null) {
                            CompactActionTile(
                                icon = Icons.Default.PushPin,
                                label = if (isPinned) "UNPIN" else "PIN",
                                accent = ObsidianColors.NeoGold,
                                onClick = { onDismiss(); onTogglePin() },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (onDiskMap != null) {
                            CompactActionTile(
                                icon = Icons.Default.PieChart,
                                label = "DISK MAP",
                                accent = ObsidianColors.ElectricMint,
                                onClick = { onDismiss(); onDiskMap() },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactActionTile(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(ObsidianColors.SubtleSurface, shape)
            .border(1.dp, ObsidianColors.HairlineBorder, shape)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, contentDescription = label, tint = accent, modifier = Modifier.size(20.dp))
        Text(
            text = label,
            style = NeoPopTypography.LabelUppercase.copy(fontSize = 9.sp, color = accent),
            maxLines = 1,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun PasswordUnlockDialog(
    title: String,
    subtitle: String,
    wrongPassword: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    var pass by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(ObsidianColors.ElevatedCard, shape)
                .border(1.dp, ObsidianColors.HairlineBorder, shape)
                .padding(20.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Lock, null, tint = ObsidianColors.NeoGold)
                Text(title, style = NeoPopTypography.HeadlineMedium)
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = subtitle, style = NeoPopTypography.BodyMedium)
            if (wrongPassword) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Invalid password. Please try again.",
                    style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.CoralRed)
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = pass,
                onValueChange = { pass = it },
                label = { Text("Password") },
                singleLine = true,
                visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showPass = !showPass }) {
                        Icon(
                            if (showPass) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            null,
                            tint = ObsidianColors.MutedText
                        )
                    }
                },
                colors = neoPopFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(16.dp))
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
                    onClick = { if (pass.isNotEmpty()) onSubmit(pass) },
                    enabled = pass.isNotEmpty(),
                    faceColor = ObsidianColors.ElectricMint,
                    edgeColor = ObsidianColors.ElectricMintDim,
                    bottomEdgeColor = ObsidianColors.ElectricMintDim,
                    height = 44.dp,
                    modifier = Modifier.weight(1.2f)
                ) {
                    Text(
                        "UNLOCK",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.Background)
                    )
                }
            }
        }
    }
}

@Composable
fun SingleInputDialog(
    title: String,
    label: String,
    initialValue: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    var text by remember(initialValue) { mutableStateOf(initialValue) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(ObsidianColors.ElevatedCard, shape)
                .border(1.dp, ObsidianColors.HairlineBorder, shape)
                .padding(20.dp)
        ) {
            Text(title, style = NeoPopTypography.HeadlineMedium)
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(label) },
                singleLine = true,
                colors = neoPopFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(16.dp))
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
                    onClick = { if (text.isNotBlank()) onConfirm(text.trim()) },
                    enabled = text.isNotBlank(),
                    faceColor = ObsidianColors.ElectricMint,
                    edgeColor = ObsidianColors.ElectricMintDim,
                    bottomEdgeColor = ObsidianColors.ElectricMintDim,
                    height = 44.dp,
                    modifier = Modifier.weight(1.2f)
                ) {
                    Text(
                        confirmLabel,
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.Background)
                    )
                }
            }
        }
    }
}

@Composable
fun CompressZipDialog(
    defaultName: String,
    itemCount: Int,
    onDismiss: () -> Unit,
    onConfirm: (zipName: String, password: String?) -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    var zipName by remember(defaultName) { mutableStateOf(defaultName) }
    var password by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(ObsidianColors.ElevatedCard, shape)
                .border(1.dp, ObsidianColors.HairlineBorder, shape)
                .padding(20.dp)
        ) {
            Text("CREATE ZIP ARCHIVE", style = NeoPopTypography.HeadlineMedium)
            Spacer(modifier = Modifier.height(4.dp))
            Text("Compressing $itemCount item(s)", style = NeoPopTypography.BodyMedium)
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = zipName,
                onValueChange = { zipName = it },
                label = { Text("Archive Name") },
                singleLine = true,
                colors = neoPopFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password (optional)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                colors = neoPopFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(16.dp))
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
                    onClick = { if (zipName.isNotBlank()) onConfirm(zipName.trim(), password.ifEmpty { null }) },
                    enabled = zipName.isNotBlank(),
                    faceColor = ObsidianColors.NeoGold,
                    edgeColor = ObsidianColors.NeoGoldDim,
                    bottomEdgeColor = ObsidianColors.NeoGoldDim,
                    height = 44.dp,
                    modifier = Modifier.weight(1.2f)
                ) {
                    Text(
                        "COMPRESS",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.Background)
                    )
                }
            }
        }
    }
}

@Composable
fun DeleteNodesConfirmDialog(
    targets: List<TreeNode>,
    onDismiss: () -> Unit,
    onConfirm: (permanent: Boolean) -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    val toggleShape = RoundedCornerShape(8.dp)
    var permanent by remember { mutableStateOf(false) }
    val summary = if (targets.size == 1) {
        "Delete \"${targets.first().name}\"?"
    } else {
        "Delete ${targets.size} selected items?"
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(ObsidianColors.ElevatedCard, shape)
                .border(1.dp, ObsidianColors.HairlineBorder, shape)
                .padding(20.dp)
        ) {
            Text("DELETE ITEMS?", style = NeoPopTypography.HeadlineMedium)
            Spacer(modifier = Modifier.height(6.dp))
            Text(summary, style = NeoPopTypography.BodyMedium)
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(toggleShape)
                    .background(ObsidianColors.Background, toggleShape)
                    .border(
                        1.dp,
                        if (permanent) ObsidianColors.CoralRed.copy(alpha = 0.6f) else ObsidianColors.HairlineBorder,
                        toggleShape
                    )
                    .clickable { permanent = !permanent }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = permanent,
                    onCheckedChange = { permanent = it },
                    colors = CheckboxDefaults.colors(
                        checkedColor = ObsidianColors.CoralRed,
                        checkmarkColor = ObsidianColors.PureWhite,
                        uncheckedColor = ObsidianColors.MutedText
                    )
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Delete permanently (skip Trash)",
                    style = NeoPopTypography.BodyMedium.copy(fontSize = 12.sp, color = ObsidianColors.OffWhite)
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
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
                    onClick = { onConfirm(permanent) },
                    faceColor = ObsidianColors.CoralRed,
                    edgeColor = ObsidianColors.CoralRedDim,
                    bottomEdgeColor = ObsidianColors.CoralRedDim,
                    height = 44.dp,
                    modifier = Modifier.weight(1.2f)
                ) {
                    Text(
                        if (permanent) "DELETE FOREVER" else "MOVE TO TRASH",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.PureWhite, fontSize = 10.sp)
                    )
                }
            }
        }
    }
}

@Composable
fun SafGrantPromptDialog(
    state: SafGrantPromptState,
    onDismiss: () -> Unit,
    onGrantAccess: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(ObsidianColors.ElevatedCard, shape)
                .border(1.dp, ObsidianColors.NeoGold.copy(alpha = 0.6f), shape)
                .padding(20.dp)
        ) {
            Text(state.title, style = NeoPopTypography.HeadlineMedium.copy(color = ObsidianColors.NeoGold))
            Spacer(modifier = Modifier.height(8.dp))
            Text(state.message, style = NeoPopTypography.BodyMedium)
            Spacer(modifier = Modifier.height(18.dp))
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
                    onClick = onGrantAccess,
                    faceColor = ObsidianColors.NeoGold,
                    edgeColor = ObsidianColors.NeoGoldDim,
                    bottomEdgeColor = ObsidianColors.NeoGoldDim,
                    height = 44.dp,
                    modifier = Modifier.weight(1.3f)
                ) {
                    Text(
                        "GRANT ACCESS",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.Background, fontSize = 10.sp)
                    )
                }
            }
        }
    }
}

@Composable
fun PropertiesDialog(
    state: PropertiesSheetState,
    onComputeChecksums: () -> Unit,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val shape = RoundedCornerShape(12.dp)
    val node = state.node
    val pathText = when (val loc = node.location) {
        is FileNodeLocation.LocalFile -> loc.path
        is FileNodeLocation.SafNode -> loc.documentUri
        is FileNodeLocation.MediaStoreItem -> loc.relativePath
        is FileNodeLocation.ArchiveEntry -> "${loc.archiveName}!/${loc.entryPath}"
        else -> node.name
    }
    val modifiedText = if (node.lastModifiedMillis > 0L) {
        SimpleDateFormat("dd MMM yyyy, HH:mm:ss", Locale.US).format(Date(node.lastModifiedMillis))
    } else "—"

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
            Text("PROPERTIES", style = NeoPopTypography.HeadlineMedium)
            PropertyRow("NAME", node.name)
            PropertyRow("PATH", pathText) {
                clipboard.setText(AnnotatedString(pathText))
            }
            PropertyRow("MIME TYPE", node.mimeType)
            if (node.sizeBytes >= 0L) {
                PropertyRow("SIZE", "${Formatters.formatBytes(node.sizeBytes)} (${node.sizeBytes} bytes)")
            }
            PropertyRow("MODIFIED", modifiedText)

            if (!node.isDirectory) {
                Spacer(modifier = Modifier.height(4.dp))
                if (state.checksums != null) {
                    PropertyRow("MD5", state.checksums.md5) {
                        clipboard.setText(AnnotatedString(state.checksums.md5))
                    }
                    PropertyRow("SHA-1", state.checksums.sha1) {
                        clipboard.setText(AnnotatedString(state.checksums.sha1))
                    }
                    PropertyRow("SHA-256", state.checksums.sha256) {
                        clipboard.setText(AnnotatedString(state.checksums.sha256))
                    }
                } else if (state.computingChecksums) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            color = ObsidianColors.ElectricMint,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        Text("Computing MD5 / SHA-1 / SHA-256...", style = NeoPopTypography.MetricSmall)
                    }
                } else {
                    NeoPopButton(
                        onClick = onComputeChecksums,
                        faceColor = ObsidianColors.SubtleSurface,
                        edgeColor = ObsidianColors.HairlineBorder,
                        bottomEdgeColor = ObsidianColors.Background,
                        height = 40.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "COMPUTE MD5 / SHA-1 / SHA-256",
                            style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.ElectricMint)
                        )
                    }
                }
                if (!state.checksumError.isNullOrBlank()) {
                    Text(
                        text = state.checksumError,
                        style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.CoralRed)
                    )
                }
            }

            NeoPopButton(
                onClick = onDismiss,
                faceColor = ObsidianColors.PureWhite,
                height = 42.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("CLOSE", style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.Background))
            }
        }
    }
}

@Composable
private fun PropertyRow(label: String, value: String, onCopy: (() -> Unit)? = null) {
    val boxShape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(boxShape)
            .background(ObsidianColors.SubtleSurface, boxShape)
            .border(1.dp, ObsidianColors.HairlineBorder, boxShape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = NeoPopTypography.LabelUppercase.copy(fontSize = 9.sp))
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                value,
                style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.PureWhite),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (onCopy != null) {
            IconButton(onClick = onCopy, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.ContentCopy, "Copy", tint = ObsidianColors.ElectricMint, modifier = Modifier.size(15.dp))
            }
        }
    }
}

@Composable
fun DiskMapDialog(
    state: DiskMapSheetState,
    onDrillDown: (DiskMapSegment) -> Unit,
    onDismiss: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    val rowShape = RoundedCornerShape(8.dp)
    val totalBytes = remember(state.segments) { state.segments.sumOf { it.sizeBytes } }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.76f)
                .clip(shape)
                .background(ObsidianColors.ElevatedCard, shape)
                .border(1.dp, ObsidianColors.HairlineBorder, shape)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("DISK MAP", style = NeoPopTypography.HeadlineMedium)
                    Text(
                        text = "${state.title} • ${Formatters.formatBytes(totalBytes)}",
                        style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.ElectricMint),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            when {
                state.isLoading -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = ObsidianColors.ElectricMint)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Calculating folder sizes...", style = NeoPopTypography.MetricSmall)
                        }
                    }
                }
                !state.error.isNullOrBlank() -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = state.error,
                            style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.CoralRed)
                        )
                    }
                }
                state.segments.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Empty folder", style = NeoPopTypography.BodyMedium)
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(state.segments, key = { it.path }) { seg ->
                            val pct = (seg.fraction * 100f).coerceIn(0f, 100f)
                            val accent = if (seg.isDirectory) ObsidianColors.NeoGold else ObsidianColors.CellularCyan
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(rowShape)
                                    .background(ObsidianColors.Background, rowShape)
                                    .border(1.dp, ObsidianColors.HairlineBorder, rowShape)
                                    .clickable(enabled = seg.isDirectory) { onDrillDown(seg) }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (seg.isDirectory) {
                                            Icon(
                                                imageVector = Icons.Default.Folder,
                                                contentDescription = null,
                                                tint = accent,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                        Text(
                                            text = seg.name,
                                            style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.PureWhite),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "${Formatters.formatBytes(seg.sizeBytes)} (${String.format(Locale.US, "%.1f", pct)}%)",
                                        style = NeoPopTypography.MetricSmall.copy(color = accent)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(ObsidianColors.SubtleSurface)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(seg.fraction.coerceIn(0.02f, 1f))
                                            .height(6.dp)
                                            .background(accent)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            NeoPopButton(
                onClick = onDismiss,
                faceColor = ObsidianColors.PureWhite,
                height = 42.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("CLOSE", style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.Background))
            }
        }
    }
}

@Composable
fun TrashDialog(
    entries: List<TrashEntry>,
    onRestore: (String) -> Unit,
    onDeleteForever: (String) -> Unit,
    onEmptyTrash: () -> Unit,
    onDismiss: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    val rowShape = RoundedCornerShape(8.dp)
    val nowMs = System.currentTimeMillis()
    val retentionDays = 30

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.76f)
                .clip(shape)
                .background(ObsidianColors.ElevatedCard, shape)
                .border(1.dp, ObsidianColors.HairlineBorder, shape)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("TRASH (${entries.size})", style = NeoPopTypography.HeadlineMedium)
                    Text(
                        text = "Items auto-clean after 30 days",
                        style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.MutedText)
                    )
                }
                if (entries.isNotEmpty()) {
                    Text(
                        text = "EMPTY",
                        style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.CoralRed),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(ObsidianColors.SubtleSurface)
                            .border(1.dp, ObsidianColors.CoralRed.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                            .clickable(onClick = onEmptyTrash)
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }
            }

            if (entries.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Trash is empty", style = NeoPopTypography.BodyMedium)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(entries, key = { it.id }) { entry ->
                        val daysAgo = ((nowMs - entry.deletedAtMillis) / 86_400_000L).toInt().coerceAtLeast(0)
                        val daysLeft = (retentionDays - daysAgo).coerceAtLeast(0)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(rowShape)
                                .background(ObsidianColors.Background, rowShape)
                                .border(1.dp, ObsidianColors.HairlineBorder, rowShape)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.originalName,
                                    style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.PureWhite),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${Formatters.formatBytes(entry.sizeBytes)} • ${daysLeft}d left",
                                    style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.MutedText)
                                )
                            }
                            IconButton(onClick = { onRestore(entry.id) }, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    imageVector = Icons.Default.RestoreFromTrash,
                                    contentDescription = "Restore",
                                    tint = ObsidianColors.ElectricMint,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(onClick = { onDeleteForever(entry.id) }, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    imageVector = Icons.Default.DeleteForever,
                                    contentDescription = "Delete permanently",
                                    tint = ObsidianColors.CoralRed,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            NeoPopButton(
                onClick = onDismiss,
                faceColor = ObsidianColors.PureWhite,
                height = 42.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("CLOSE", style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.Background))
            }
        }
    }
}

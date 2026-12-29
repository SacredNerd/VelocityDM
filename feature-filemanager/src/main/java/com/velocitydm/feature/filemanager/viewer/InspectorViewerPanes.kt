package com.velocitydm.feature.filemanager.viewer

import android.database.sqlite.SQLiteDatabase
import android.graphics.Typeface
import android.net.Uri
import android.widget.Toast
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
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velocitydm.core.ui.components.NeoPopBadge
import com.velocitydm.core.ui.components.NeoPopButton
import com.velocitydm.core.ui.components.NeoPopCard
import com.velocitydm.core.ui.theme.NeoPopTypography
import com.velocitydm.core.ui.theme.ObsidianColors
import com.velocitydm.core.ui.util.Formatters
import com.velocitydm.feature.filemanager.data.FileTypeClassifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ApkInspectorPane(
    item: ViewerPayloadItem,
    onInstallOrOpenWith: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var metadata by remember { mutableStateOf<ParsedApkBundle?>(null) }
    var resolvedFile by remember { mutableStateOf<File?>(null) }
    var tempFile by remember { mutableStateOf<File?>(null) }
    var isInstalling by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    DisposableEffect(item) {
        onDispose { tempFile?.let { runCatching { it.delete() } } }
    }

    LaunchedEffect(item) {
        withContext(Dispatchers.IO) {
            runCatching {
                val apkFile = item.localPath?.let { File(it) }?.takeIf { it.exists() } ?: run {
                    val uri = Uri.parse(item.contentUri ?: error("Missing APK source"))
                    val ext = FileTypeClassifier.extensionOf(item.displayName).ifBlank { "apk" }
                    val tmp = File.createTempFile("apk_inspect_", ".$ext", context.cacheDir)
                    tempFile = tmp
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
                    } ?: error("Unable to open APK stream")
                    tmp
                }
                resolvedFile = apkFile
                metadata = ApkSplitInstaller.parseApkBundle(context, apkFile, item.displayName)
            }.onFailure { err ->
                error = err.message ?: "Unable to parse APK"
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianColors.Background)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val meta = metadata
        if (error != null) {
            NeoPopCard {
                Text(error!!, style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.CoralRed))
            }
        } else if (meta == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = ObsidianColors.ElectricMint)
            }
        } else {
            NeoPopCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(ObsidianColors.ElectricMint.copy(alpha = 0.14f))
                            .border(1.dp, ObsidianColors.ElectricMint, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (meta.iconBitmap != null) {
                            Image(
                                bitmap = meta.iconBitmap.asImageBitmap(),
                                contentDescription = meta.appName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(4.dp)
                                    .clip(RoundedCornerShape(9.dp))
                            )
                        } else {
                            Icon(Icons.Default.Android, null, tint = ObsidianColors.ElectricMint, modifier = Modifier.size(28.dp))
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(meta.appName, style = NeoPopTypography.HeadlineMedium)
                        Text(meta.packageName, style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.CellularCyan))
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            NeoPopBadge("v${meta.versionName} (${meta.versionCode})", accentColor = ObsidianColors.ElectricMint)
                            NeoPopBadge("SDK ${meta.minSdk}-${meta.targetSdk}", accentColor = ObsidianColors.NeoGold)
                        }
                        if (meta.isSplitBundle) {
                            Spacer(modifier = Modifier.height(4.dp))
                            NeoPopBadge("SPLIT BUNDLE • ${meta.entries.size} APKS", accentColor = ObsidianColors.CellularCyan)
                        }
                    }
                }
            }

            NeoPopButton(
                onClick = {
                    val target = resolvedFile
                    if (target == null) {
                        onInstallOrOpenWith()
                        return@NeoPopButton
                    }
                    if (isInstalling) return@NeoPopButton
                    isInstalling = true
                    scope.launch {
                        val res = ApkSplitInstaller.installApkOrBundle(context, target)
                        isInstalling = false
                        res.onFailure { err ->
                            Toast.makeText(
                                context,
                                err.localizedMessage ?: "Install failed",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                },
                faceColor = ObsidianColors.ElectricMint,
                edgeColor = ObsidianColors.ElectricMintDim,
                bottomEdgeColor = ObsidianColors.ElectricMintDim,
                height = 46.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isInstalling) {
                    CircularProgressIndicator(
                        color = ObsidianColors.Background,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                } else {
                    Icon(Icons.Default.Android, null, tint = ObsidianColors.Background, modifier = Modifier.size(18.dp))
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    when {
                        isInstalling -> "PREPARING INSTALL..."
                        meta.isSplitBundle -> "INSTALL SPLIT APK (${meta.entries.size})"
                        else -> "INSTALL APK"
                    },
                    style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.Background)
                )
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (meta.isSplitBundle || meta.entries.isNotEmpty()) {
                    val baseEntries = meta.entries.filter { it.isBase }
                    val splitEntries = meta.entries.filter { !it.isBase }
                    if (baseEntries.isNotEmpty()) {
                        item {
                            Text("BASE APK", style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.ElectricMint))
                        }
                        items(baseEntries) { entry ->
                            SplitApkEntryRow(entry = entry, iconBitmap = meta.iconBitmap)
                        }
                    }
                    if (splitEntries.isNotEmpty()) {
                        item {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text("SPLIT APKS (${splitEntries.size})", style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.CellularCyan))
                        }
                        items(splitEntries) { entry ->
                            SplitApkEntryRow(entry = entry, iconBitmap = meta.iconBitmap)
                        }
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("PERMISSIONS (${meta.permissions.size})", style = NeoPopTypography.LabelUppercase)
                }
                items(meta.permissions) { perm ->
                    val shape = RoundedCornerShape(8.dp)
                    Text(
                        text = perm,
                        style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.OffWhite),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(ObsidianColors.ElevatedCard, shape)
                            .border(1.dp, ObsidianColors.HairlineBorder, shape)
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SplitApkEntryRow(
    entry: SplitApkEntry,
    iconBitmap: android.graphics.Bitmap?
) {
    val shape = RoundedCornerShape(10.dp)
    val accent = if (entry.isBase) ObsidianColors.ElectricMint else ObsidianColors.CellularCyan
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(ObsidianColors.ElevatedCard, shape)
            .border(1.dp, accent.copy(alpha = if (entry.isBase) 0.55f else 0.25f), shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            if (iconBitmap != null && entry.isBase) {
                Image(
                    bitmap = iconBitmap.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().padding(2.dp).clip(RoundedCornerShape(5.dp))
                )
            } else {
                Icon(Icons.Default.Android, null, tint = accent, modifier = Modifier.size(16.dp))
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.displayName,
                style = NeoPopTypography.BodyMedium.copy(fontSize = 12.sp, color = ObsidianColors.PureWhite),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (entry.sizeBytes > 0L) {
                Text(
                    text = Formatters.formatBytes(entry.sizeBytes),
                    style = NeoPopTypography.MetricSmall.copy(fontSize = 10.sp, color = ObsidianColors.MutedText)
                )
            }
        }
        NeoPopBadge(text = entry.tag, accentColor = accent)
    }
}

@Composable
fun SqliteInspectorPane(
    item: ViewerPayloadItem,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var tables by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedTable by remember { mutableStateOf<String?>(null) }
    var columns by remember { mutableStateOf<List<String>>(emptyList()) }
    var rows by remember { mutableStateOf<List<List<String>>>(emptyList()) }
    var dbFile by remember { mutableStateOf<File?>(null) }
    var tempFile by remember { mutableStateOf<File?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    DisposableEffect(item) {
        onDispose { tempFile?.let { runCatching { it.delete() } } }
    }

    LaunchedEffect(item) {
        withContext(Dispatchers.IO) {
            runCatching {
                val file = item.localPath?.let { File(it) }?.takeIf { it.exists() } ?: run {
                    val uri = Uri.parse(item.contentUri ?: error("Missing DB URI"))
                    val tmp = File.createTempFile("db_inspect_", ".db", context.cacheDir)
                    tempFile = tmp
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
                    } ?: error("Unable to open SQLite stream")
                    tmp
                }
                dbFile = file
                SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    val list = mutableListOf<String>()
                    db.rawQuery(
                        "SELECT name FROM sqlite_master WHERE type='table' ORDER BY name",
                        null
                    ).use { c ->
                        while (c.moveToNext()) list.add(c.getString(0))
                    }
                    tables = list
                    selectedTable = list.firstOrNull { !it.startsWith("sqlite_") } ?: list.firstOrNull()
                }
            }.onFailure { err ->
                error = err.message ?: "Unable to open SQLite database"
            }
        }
    }

    LaunchedEffect(selectedTable, dbFile) {
        val tbl = selectedTable ?: return@LaunchedEffect
        val file = dbFile ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching {
                SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    val escaped = tbl.replace("\"", "\"\"")
                    db.rawQuery("SELECT * FROM \"$escaped\" LIMIT 200", null).use { c ->
                        columns = c.columnNames.toList()
                        val data = mutableListOf<List<String>>()
                        while (c.moveToNext()) {
                            val row = (0 until c.columnCount).map { col ->
                                when (c.getType(col)) {
                                    android.database.Cursor.FIELD_TYPE_NULL -> "NULL"
                                    android.database.Cursor.FIELD_TYPE_BLOB -> "<BLOB ${c.getBlob(col)?.size ?: 0}B>"
                                    else -> c.getString(col) ?: ""
                                }
                            }
                            data.add(row)
                        }
                        rows = data
                    }
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianColors.Background)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (error != null) {
            NeoPopCard {
                Text(error!!, style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.CoralRed))
            }
            return@Column
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            tables.forEach { tbl ->
                val selected = tbl == selectedTable
                val shape = RoundedCornerShape(8.dp)
                Row(
                    modifier = Modifier
                        .clip(shape)
                        .background(if (selected) ObsidianColors.ElectricMint else ObsidianColors.ElevatedCard, shape)
                        .border(1.dp, if (selected) ObsidianColors.ElectricMint else ObsidianColors.HairlineBorder, shape)
                        .clickable { selectedTable = tbl }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        Icons.Default.TableChart,
                        null,
                        tint = if (selected) ObsidianColors.Background else ObsidianColors.NeoGold,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        tbl,
                        style = NeoPopTypography.LabelUppercase.copy(
                            color = if (selected) ObsidianColors.Background else ObsidianColors.OffWhite,
                            fontSize = 10.sp
                        )
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (columns.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier
                            .background(ObsidianColors.ElevatedCard)
                            .border(1.dp, ObsidianColors.HairlineBorder)
                            .padding(vertical = 8.dp, horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        columns.forEach { col ->
                            Text(
                                col,
                                style = NeoPopTypography.LabelUppercase.copy(color = ObsidianColors.ElectricMint),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.width(130.dp)
                            )
                        }
                    }
                }
            }
            items(rows) { row ->
                Row(
                    modifier = Modifier
                        .background(ObsidianColors.SubtleSurface)
                        .padding(vertical = 6.dp, horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    row.forEach { cell ->
                        Text(
                            cell,
                            style = NeoPopTypography.MetricSmall.copy(color = ObsidianColors.OffWhite),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.width(130.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FontViewerPane(
    item: ViewerPayloadItem,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var typeface by remember { mutableStateOf<Typeface?>(null) }
    var tempFile by remember { mutableStateOf<File?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    DisposableEffect(item) {
        onDispose { tempFile?.let { runCatching { it.delete() } } }
    }

    LaunchedEffect(item) {
        withContext(Dispatchers.IO) {
            runCatching {
                val file = item.localPath?.let { File(it) }?.takeIf { it.exists() } ?: run {
                    val uri = Uri.parse(item.contentUri ?: error("Missing font URI"))
                    val tmp = File.createTempFile("font_view_", ".ttf", context.cacheDir)
                    tempFile = tmp
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
                    } ?: error("Unable to open font stream")
                    tmp
                }
                typeface = Typeface.createFromFile(file)
            }.onFailure { err ->
                error = err.message ?: "Unable to load font"
            }
        }
    }

    val sample = "The quick brown fox jumps over the lazy dog.\n0123456789 !@#$%^&*()\nABCDEFGHIJKLMNOPQRSTUVWXYZ\nabcdefghijklmnopqrstuvwxyz"
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianColors.Background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (error != null) {
            NeoPopCard {
                Text(error!!, style = NeoPopTypography.BodyMedium.copy(color = ObsidianColors.CoralRed))
            }
        } else if (typeface == null) {
            CircularProgressIndicator(color = ObsidianColors.ElectricMint)
        } else {
            val composeFamily = FontFamily(typeface!!)
            listOf(14, 20, 28, 36).forEach { sz ->
                NeoPopCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        NeoPopBadge("${sz}SP", accentColor = ObsidianColors.ElectricMint)
                        Text(
                            text = sample,
                            style = TextStyle(
                                fontFamily = composeFamily,
                                fontSize = sz.sp,
                                color = ObsidianColors.PureWhite
                            )
                        )
                    }
                }
            }
        }
    }
}

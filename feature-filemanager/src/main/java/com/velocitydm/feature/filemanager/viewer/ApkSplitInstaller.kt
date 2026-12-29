package com.velocitydm.feature.filemanager.viewer

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.LruCache
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.velocitydm.feature.filemanager.data.FileTypeClassifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

internal data class SplitApkEntry(
    val zipEntryPath: String,
    val displayName: String,
    val isBase: Boolean,
    val tag: String,
    val sizeBytes: Long
)

internal data class ParsedApkBundle(
    val appName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val permissions: List<String>,
    val iconBitmap: Bitmap?,
    val isSplitBundle: Boolean,
    val entries: List<SplitApkEntry>
)

internal object ApkIconCache {
    private val cache = LruCache<String, Bitmap>(64)

    fun getCached(file: File): Bitmap? =
        cache.get("${file.absolutePath}:${file.lastModified()}:${file.length()}")

    suspend fun loadIcon(context: Context, file: File): Bitmap? {
        val key = "${file.absolutePath}:${file.lastModified()}:${file.length()}"
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val bmp = extractIconBitmap(context, file)
                if (bmp != null) cache.put(key, bmp)
                bmp
            }.getOrNull()
        }
    }

    private fun extractIconBitmap(context: Context, file: File): Bitmap? {
        if (!file.exists() || !file.isFile) return null
        val ext = FileTypeClassifier.extensionOf(file.name)
        val pm = context.packageManager
        if (ext == "apk") {
            return extractFromSingleApk(pm, file.absolutePath)
        }
        if (ext in setOf("apks", "xapk", "apkm")) {
            ZipFile(file).use { zip ->
                val entries = zip.entries().asSequence()
                    .filter { ApkSplitInstaller.isSafeApkEntryPath(it.name) }
                    .toList()
                // Prefer XAPK icon.png if available
                val iconEntry = entries.firstOrNull {
                    !it.isDirectory && it.name.equals("icon.png", ignoreCase = true)
                }
                if (iconEntry != null) {
                    zip.getInputStream(iconEntry).use { input ->
                        val bytes = OnlineSubtitleFetcher.readBoundedBytes(input, 4 * 1024 * 1024)
                        MusicMetadataHelper.decodeSampledBitmap(bytes, 256)?.let { return it }
                    }
                }
                val baseEntry = ApkSplitInstaller.pickBaseApkZipEntry(entries) ?: return null
                val tmp = File.createTempFile("apk_icon_", ".apk", context.cacheDir)
                return try {
                    zip.getInputStream(baseEntry).use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out, 32 * 1024) }
                    }
                    extractFromSingleApk(pm, tmp.absolutePath)
                } finally {
                    runCatching { tmp.delete() }
                }
            }
        }
        return null
    }

    private fun extractFromSingleApk(pm: PackageManager, apkPath: String): Bitmap? {
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apkPath, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkPath, 0)
        } ?: return null
        val ai = pkgInfo.applicationInfo ?: return null
        ai.sourceDir = apkPath
        ai.publicSourceDir = apkPath
        val drawable = runCatching { pm.getApplicationIcon(ai) }.getOrNull() ?: return null
        return drawableToBitmap(drawable)
    }

    private fun drawableToBitmap(drawable: Drawable): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap
        }
        val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: 128
        val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: 128
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, w, h)
        drawable.draw(canvas)
        return bmp
    }
}

object ApkSplitInstaller {

    internal fun isSafeApkEntryPath(entryName: String): Boolean {
        if (entryName.isBlank() || entryName.contains('\u0000')) return false
        if (entryName.contains('\\')) return false
        if (entryName.startsWith('/')) return false
        if (entryName.length >= 2 && entryName[1] == ':' && entryName[0].isLetter()) return false
        val trimmed = entryName.trim('/')
        if (trimmed.isEmpty()) return false
        return trimmed.split('/').none { it == ".." || it == "." || it.isEmpty() }
    }

    internal fun uniqueStagedApkNames(entryPaths: List<String>): List<String> {
        val used = HashSet<String>()
        return entryPaths.mapIndexed { index, raw ->
            val cleanBase = raw.replace('\\', '/').substringAfterLast('/')
                .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_")
                .trim()
                .ifBlank { "split_$index.apk" }
            val stem = cleanBase.substringBeforeLast('.', cleanBase)
            val ext = if (cleanBase.contains('.')) ".${cleanBase.substringAfterLast('.')}" else ".apk"
            var candidate = cleanBase
            var suffix = 1
            while (!used.add(candidate.lowercase())) {
                candidate = "${stem}_${suffix}$ext"
                suffix++
            }
            candidate
        }
    }

    internal fun pickBaseApkZipEntry(entries: List<java.util.zip.ZipEntry>): java.util.zip.ZipEntry? {
        val apkEntries = entries.filter { !it.isDirectory && it.name.endsWith(".apk", ignoreCase = true) }
        if (apkEntries.isEmpty()) return null
        return apkEntries.firstOrNull {
            val shortName = it.name.substringAfterLast('/').lowercase()
            shortName == "base.apk" || shortName == "base-master.apk"
        } ?: apkEntries.firstOrNull {
            val shortName = it.name.substringAfterLast('/').lowercase()
            !shortName.startsWith("split_config.") && !shortName.startsWith("config.")
        } ?: apkEntries.maxByOrNull { it.size }
    }

    private fun classifySplitTag(fileName: String, isBase: Boolean): String {
        if (isBase) return "BASE"
        val lower = fileName.lowercase()
        return when {
            lower.contains("arm64") || lower.contains("armeabi") || lower.contains("x86") -> "ABI"
            lower.contains("dpi") || lower.contains("tvdpi") -> "DPI"
            lower.contains("split_config.") -> {
                val part = lower.substringAfter("split_config.").substringBefore(".apk")
                if (part.length in 2..5) "LANG" else "SPLIT"
            }
            lower.contains("config.") -> {
                val part = lower.substringAfter("config.").substringBefore(".apk")
                if (part.length in 2..5) "LANG" else "SPLIT"
            }
            else -> "SPLIT"
        }
    }

    internal suspend fun parseApkBundle(context: Context, file: File, fallbackName: String): ParsedApkBundle =
        withContext(Dispatchers.IO) {
            val ext = FileTypeClassifier.extensionOf(file.name)
            val pm = context.packageManager

            if (ext == "apk") {
                val meta = parseSingleApkFile(context, pm, file, fallbackName)
                val entry = SplitApkEntry(
                    zipEntryPath = "",
                    displayName = file.name,
                    isBase = true,
                    tag = "APK",
                    sizeBytes = file.length()
                )
                return@withContext meta.copy(isSplitBundle = false, entries = listOf(entry))
            }

            // Split APK container (.apks, .xapk, .apkm)
            ZipFile(file).use { zip ->
                val allEntries = zip.entries().asSequence()
                    .filter { isSafeApkEntryPath(it.name) }
                    .toList()
                val apkZipEntries = allEntries.filter {
                    !it.isDirectory && it.name.endsWith(".apk", ignoreCase = true)
                }
                if (apkZipEntries.isEmpty()) {
                    error("No APK entries found inside ${file.name}")
                }

                // Read optional XAPK manifest.json or APKM info.json for extra label hints
                var jsonLabel: String? = null
                var jsonPkg: String? = null
                var jsonVerName: String? = null
                val metaJsonEntry = allEntries.firstOrNull {
                    val n = it.name.substringAfterLast('/').lowercase()
                    n == "manifest.json" || n == "info.json"
                }
                if (metaJsonEntry != null) {
                    runCatching {
                        val txt = zip.getInputStream(metaJsonEntry).use { input ->
                            OnlineSubtitleFetcher.readBoundedBytes(input, 1024 * 1024).toString(Charsets.UTF_8)
                        }
                        val obj = JSONObject(txt)
                        jsonLabel = obj.optString("name").ifBlank { obj.optString("app_name") }.ifBlank { null }
                        jsonPkg = obj.optString("package_name").ifBlank { obj.optString("pname") }.ifBlank { null }
                        jsonVerName = obj.optString("version_name").ifBlank { obj.optString("release_version") }.ifBlank { null }
                    }
                }

                val baseEntry = pickBaseApkZipEntry(apkZipEntries) ?: apkZipEntries.first()
                val splitEntries = apkZipEntries
                    .map { ze ->
                        val shortName = ze.name.substringAfterLast('/')
                        val isBase = ze.name == baseEntry.name
                        SplitApkEntry(
                            zipEntryPath = ze.name,
                            displayName = shortName,
                            isBase = isBase,
                            tag = classifySplitTag(shortName, isBase),
                            sizeBytes = ze.size
                        )
                    }
                    .sortedWith(compareByDescending<SplitApkEntry> { it.isBase }.thenBy { it.displayName })

                val tmpBase = File.createTempFile("split_base_", ".apk", context.cacheDir)
                try {
                    zip.getInputStream(baseEntry).use { input ->
                        tmpBase.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
                    }
                    val parsedBase = parseSingleApkFile(context, pm, tmpBase, jsonLabel ?: fallbackName)
                    val bundleIcon = parsedBase.iconBitmap ?: ApkIconCache.loadIcon(context, file)
                    parsedBase.copy(
                        appName = jsonLabel ?: parsedBase.appName,
                        packageName = parsedBase.packageName.ifBlank { jsonPkg ?: "—" },
                        versionName = parsedBase.versionName.takeIf { it != "—" } ?: (jsonVerName ?: "—"),
                        iconBitmap = bundleIcon,
                        isSplitBundle = true,
                        entries = splitEntries
                    )
                } finally {
                    runCatching { tmpBase.delete() }
                }
            }
        }

    private fun parseSingleApkFile(
        context: Context,
        pm: PackageManager,
        apkFile: File,
        fallbackName: String
    ): ParsedApkBundle {
        val flags = PackageManager.GET_PERMISSIONS
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
        } ?: error("Invalid or corrupted APK package")

        val ai = pkgInfo.applicationInfo
        ai?.sourceDir = apkFile.absolutePath
        ai?.publicSourceDir = apkFile.absolutePath
        val label = ai?.let { runCatching { pm.getApplicationLabel(it).toString() }.getOrNull() }
            ?: fallbackName
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.versionCode.toLong()
        }
        val iconBmp = runCatching {
            ai?.let { pm.getApplicationIcon(it) }?.let { d ->
                if (d is BitmapDrawable && d.bitmap != null) d.bitmap
                else {
                    val w = d.intrinsicWidth.takeIf { it > 0 } ?: 128
                    val h = d.intrinsicHeight.takeIf { it > 0 } ?: 128
                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
                        val c = Canvas(b)
                        d.setBounds(0, 0, w, h)
                        d.draw(c)
                    }
                }
            }
        }.getOrNull()

        return ParsedApkBundle(
            appName = label,
            packageName = pkgInfo.packageName,
            versionName = pkgInfo.versionName ?: "—",
            versionCode = versionCode,
            minSdk = ai?.minSdkVersion ?: 0,
            targetSdk = ai?.targetSdkVersion ?: 0,
            permissions = pkgInfo.requestedPermissions?.toList().orEmpty(),
            iconBitmap = iconBmp,
            isSplitBundle = false,
            entries = emptyList()
        )
    }

    /**
     * Launches Android's system package installer directly for a single `.apk` URI
     * (`file://`, bare path, or SAF/MediaStore `content://`), prompting unknown-sources
     * permission first if needed.
     */
    suspend fun installSingleApkFromUri(
        context: Context,
        uriString: String,
        fileName: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!ensureUnknownSourcesAllowed(context)) return@runCatching
            val parsed = Uri.parse(uriString)
            if (parsed.scheme == "file" || parsed.scheme.isNullOrBlank()) {
                val file = File(parsed.path ?: uriString)
                val launchUri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(launchUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (context !is android.app.Activity) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                withContext(Dispatchers.Main) {
                    context.startActivity(intent)
                }
                return@runCatching
            }

            commitPackageInstallerSession(context) { session ->
                context.contentResolver.openInputStream(parsed)?.use { input ->
                    session.openWrite("base.apk", 0L, -1L).use { out ->
                        input.copyTo(out, 64 * 1024)
                        session.fsync(out)
                    }
                } ?: error("Unable to open APK stream for $fileName")
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** Installs a single `.apk` or split bundle (`.apks` / `.xapk` / `.apkm`) via system PackageInstaller. */
    suspend fun installApkOrBundle(context: Context, file: File): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!ensureUnknownSourcesAllowed(context)) return@runCatching
            val ext = FileTypeClassifier.extensionOf(file.name)
            commitPackageInstallerSession(context) { session ->
                if (ext == "apk") {
                    val len = file.length().takeIf { it > 0L } ?: -1L
                    session.openWrite("base.apk", 0L, len).use { out ->
                        file.inputStream().use { input -> input.copyTo(out, 64 * 1024) }
                        session.fsync(out)
                    }
                } else {
                    ZipFile(file).use { zip ->
                        val allEntries = zip.entries().asSequence().toList()
                        for (entry in allEntries) {
                            if (!entry.isDirectory && !isSafeApkEntryPath(entry.name)) {
                                throw SecurityException("Unsafe APK bundle entry path: ${entry.name}")
                            }
                        }
                        val apkEntries = allEntries
                            .filter { !it.isDirectory && it.name.endsWith(".apk", ignoreCase = true) }
                        if (apkEntries.isEmpty()) error("No APK files found in ${file.name}")
                        val stagedNames = uniqueStagedApkNames(apkEntries.map { it.name })
                        apkEntries.forEachIndexed { index, ze ->
                            val writeName = stagedNames[index]
                            val len = ze.size.takeIf { it > 0L } ?: -1L
                            session.openWrite(writeName, 0L, len).use { out ->
                                zip.getInputStream(ze).use { input -> input.copyTo(out, 64 * 1024) }
                                session.fsync(out)
                            }
                        }
                    }
                }
            }
        }.onFailure { if (it is CancellationException) throw it }
    }

    private suspend fun ensureUnknownSourcesAllowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    context,
                    "Allow installing unknown apps, then tap Install again",
                    Toast.LENGTH_LONG
                ).show()
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }
            return false
        }
        return true
    }

    private fun commitPackageInstallerSession(
        context: Context,
        writeSessionEntries: (PackageInstaller.Session) -> Unit
    ) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        val appCtx = context.applicationContext
        var receiver: BroadcastReceiver? = null
        var committed = false

        try {
            writeSessionEntries(session)

            val action = "${context.packageName}.ACTION_APK_INSTALL_$sessionId"
            val installReceiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)
                    if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                        @Suppress("DEPRECATION")
                        val confirmIntent = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                        if (confirmIntent != null) {
                            confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { appCtx.startActivity(confirmIntent) }.onFailure { err ->
                                runCatching { appCtx.unregisterReceiver(this) }
                                runCatching { appCtx.packageManager.packageInstaller.abandonSession(sessionId) }
                                Toast.makeText(
                                    appCtx,
                                    err.localizedMessage ?: "Unable to launch installer",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    } else {
                        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                        if (status == PackageInstaller.STATUS_SUCCESS) {
                            Toast.makeText(appCtx, "Installed successfully", Toast.LENGTH_SHORT).show()
                        } else if (status != PackageInstaller.STATUS_FAILURE_ABORTED) {
                            Toast.makeText(appCtx, msg ?: "Install failed ($status)", Toast.LENGTH_SHORT).show()
                        }
                        runCatching { appCtx.unregisterReceiver(this) }
                    }
                }
            }
            ContextCompat.registerReceiver(
                appCtx,
                installReceiver,
                IntentFilter(action),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiver = installReceiver

            val callbackIntent = Intent(action).setPackage(appCtx.packageName)
            val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pendingIntent = PendingIntent.getBroadcast(appCtx, sessionId, callbackIntent, piFlags)
            session.commit(pendingIntent.intentSender)
            committed = true
        } catch (t: Throwable) {
            receiver?.let { runCatching { appCtx.unregisterReceiver(it) } }
            if (!committed) {
                runCatching { session.abandon() }
            }
            throw t
        } finally {
            runCatching { session.close() }
        }
    }
}

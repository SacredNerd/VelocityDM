package com.velocitydm.app

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.lifecycleScope
import com.velocitydm.core.storage.db.DownloadDao
import com.velocitydm.core.storage.export.StorageExporter
import com.velocitydm.core.storage.prefs.SettingsRepository
import com.velocitydm.engine.aria2.DownloadNotificationContract
import com.velocitydm.engine.aria2.DownloadNotificationManager
import com.velocitydm.feature.filemanager.viewer.FileViewerActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

@AndroidEntryPoint
class NotificationOpenActivity : ComponentActivity() {

    @Inject lateinit var downloadDao: DownloadDao
    @Inject lateinit var storageExporter: StorageExporter
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var notificationManager: DownloadNotificationManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val action = intent?.action
        val downloadId = intent?.getStringExtra(DownloadNotificationContract.EXTRA_DOWNLOAD_ID)
        if (action.isNullOrBlank() || downloadId.isNullOrBlank()) {
            finish()
            return
        }

        lifecycleScope.launch {
            val resolved = try {
                withContext(Dispatchers.IO) {
                    val entity = downloadDao.getById(downloadId)
                    val safTreeUri = settingsRepository.settings.first().safTreeUri
                    val isDir = entity?.finalUri?.let { uri ->
                        isDirectoryUriWithContext(this@NotificationOpenActivity, uri, entity.fileName)
                    } ?: false
                    Triple(entity, safTreeUri, isDir)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                Triple(null, null, false)
            }

            if (isFinishing || isDestroyed) return@launch

            val (entity, safTreeUri, looksLikeDir) = resolved
            when (action) {
                DownloadNotificationContract.ACTION_OPEN_FILE -> {
                    val uri = entity?.finalUri
                    if (entity == null || uri.isNullOrBlank()) {
                        Toast.makeText(
                            this@NotificationOpenActivity,
                            "File location unavailable",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else if (!storageExporter.doesUriExist(uri)) {
                        Toast.makeText(
                            this@NotificationOpenActivity,
                            "${entity.fileName} was deleted from storage",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        openPresentDownloadLikeFileManager(
                            context = this@NotificationOpenActivity,
                            entity = entity,
                            uri = uri,
                            looksLikeDir = looksLikeDir,
                            safTreeUri = entity.customSafTreeUri ?: safTreeUri,
                            storageExporter = storageExporter,
                            onError = { msg ->
                                if (!isFinishing && !isDestroyed) {
                                    Toast.makeText(this@NotificationOpenActivity, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                        notificationManager.dismissForDownload(downloadId)
                    }
                }
                DownloadNotificationContract.ACTION_OPEN_FOLDER -> {
                    storageExporter.openDownloadedFolder(
                        this@NotificationOpenActivity,
                        entity?.finalUri,
                        entity?.customSafTreeUri ?: safTreeUri
                    ).onFailure {
                        if (!isFinishing && !isDestroyed) {
                            Toast.makeText(
                                this@NotificationOpenActivity,
                                "Unable to open downloads folder",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                DownloadNotificationContract.ACTION_OPEN_IN_BROWSER -> {
                    val targetUrl = entity?.url
                    if (!targetUrl.isNullOrBlank() &&
                        (targetUrl.startsWith("http://", ignoreCase = true) ||
                            targetUrl.startsWith("https://", ignoreCase = true))
                    ) {
                        MainActivity.openUrlInBrowser(this@NotificationOpenActivity, targetUrl)
                        notificationManager.dismissForDownload(downloadId)
                    } else {
                        Toast.makeText(
                            this@NotificationOpenActivity,
                            "Browser URL unavailable",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            if (!isFinishing && !isDestroyed) {
                finish()
            }
        }
    }
}

internal fun isDirectoryUriWithContext(context: Context, uriString: String, fileName: String): Boolean {
    val parsed = runCatching { Uri.parse(uriString) }.getOrNull() ?: return false
    if (parsed.scheme == "file") {
        val path = parsed.path
        if (!path.isNullOrBlank()) {
            val f = File(path)
            if (f.exists()) return f.isDirectory
        }
        return isLikelyDirectoryUri(fileName, uriString)
    }
    val resolvedMime = runCatching { context.contentResolver.getType(parsed) }.getOrNull()
    if (resolvedMime == DocumentsContract.Document.MIME_TYPE_DIR) {
        return true
    }
    if (resolvedMime != null && resolvedMime != "application/octet-stream") {
        return false
    }
    val singleIsDir = runCatching {
        DocumentFile.fromSingleUri(context, parsed)?.isDirectory
    }.getOrNull()
    if (singleIsDir != null) {
        return singleIsDir
    }
    return isLikelyDirectoryUri(fileName, uriString)
}

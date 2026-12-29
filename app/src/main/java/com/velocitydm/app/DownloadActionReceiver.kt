package com.velocitydm.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.velocitydm.core.storage.db.DownloadDao
import com.velocitydm.core.storage.model.DownloadSourceType
import com.velocitydm.engine.aria2.DownloadCoordinator
import com.velocitydm.engine.aria2.DownloadNotificationContract
import com.velocitydm.engine.aria2.DownloadNotificationManager
import com.velocitydm.engine.aria2.HlsStreamDownloader
import com.velocitydm.engine.ytdlp.YtDlpExtractor
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class DownloadActionReceiver : BroadcastReceiver() {

    @Inject lateinit var downloadDao: DownloadDao
    @Inject lateinit var downloadCoordinator: DownloadCoordinator
    @Inject lateinit var ytDlpExtractor: YtDlpExtractor
    @Inject lateinit var hlsStreamDownloader: HlsStreamDownloader
    @Inject lateinit var notificationManager: DownloadNotificationManager

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val downloadId = intent.getStringExtra(DownloadNotificationContract.EXTRA_DOWNLOAD_ID)
            ?.takeIf { it.isNotBlank() } ?: return
        val pendingResult = goAsync()

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val entity = downloadDao.getById(downloadId)
                when (action) {
                    DownloadNotificationContract.ACTION_PAUSE -> {
                        if (entity != null) {
                            downloadCoordinator.pause(entity)
                        }
                    }
                    DownloadNotificationContract.ACTION_RESUME -> {
                        notificationManager.clearErrorMarker(downloadId)
                        if (entity != null) {
                            val cleanUrl = entity.url.substringBefore('#').substringBefore('?').lowercase()
                            when {
                                cleanUrl.endsWith(".m3u8") -> hlsStreamDownloader.resumeEntity(entity)
                                entity.sourceType == DownloadSourceType.SOCIAL_MEDIA || cleanUrl.endsWith(".mpd") ->
                                    ytDlpExtractor.retryEntity(entity)
                                else -> downloadCoordinator.resume(entity)
                            }
                        }
                    }
                    DownloadNotificationContract.ACTION_CANCEL -> {
                        if (entity != null) {
                            val cleanUrl = entity.url.substringBefore('#').substringBefore('?').lowercase()
                            when {
                                hlsStreamDownloader.isSessionActive(entity.id) || cleanUrl.endsWith(".m3u8") ->
                                    hlsStreamDownloader.cancel(entity.id)
                                entity.sourceType == DownloadSourceType.SOCIAL_MEDIA || cleanUrl.endsWith(".mpd") ->
                                    ytDlpExtractor.cancel(entity.id)
                                else -> downloadCoordinator.delete(entity)
                            }
                        }
                        notificationManager.dismissForDownload(downloadId)
                    }
                    DownloadNotificationContract.ACTION_DELETE_FILE -> {
                        if (entity != null) {
                            downloadCoordinator.deleteWithFile(entity)
                        }
                        notificationManager.dismissForDownload(downloadId)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                android.util.Log.w("DownloadActionReceiver", "Action $action failed for $downloadId", t)
            } finally {
                pendingResult.finish()
            }
        }
    }
}

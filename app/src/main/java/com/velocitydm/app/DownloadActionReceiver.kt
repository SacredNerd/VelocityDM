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
                        if (entity != null) {
                            if (entity.sourceType == DownloadSourceType.SOCIAL_MEDIA) {
                                hlsStreamDownloader.resumeEntity(entity)
                            } else {
                                downloadCoordinator.resume(entity)
                            }
                        }
                    }
                    DownloadNotificationContract.ACTION_CANCEL -> {
                        if (entity != null) {
                            if (entity.sourceType == DownloadSourceType.SOCIAL_MEDIA) {
                                hlsStreamDownloader.cancel(entity.id)
                            } else {
                                downloadCoordinator.delete(entity)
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

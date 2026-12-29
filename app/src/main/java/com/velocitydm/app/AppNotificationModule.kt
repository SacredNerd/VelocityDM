package com.velocitydm.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.velocitydm.core.storage.cache.StreamDownloadHandler
import com.velocitydm.core.storage.db.DownloadEntity
import com.velocitydm.core.storage.model.DownloadSourceType
import com.velocitydm.engine.aria2.DownloadActionIntentFactory
import com.velocitydm.engine.aria2.DownloadCoordinator
import com.velocitydm.engine.aria2.DownloadNotificationContract
import com.velocitydm.engine.aria2.HlsStreamDownloader
import com.velocitydm.engine.aria2.SocialDownloadControl
import com.velocitydm.engine.ytdlp.YtDlpExtractor
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AppDownloadActionIntentFactory @Inject constructor() : DownloadActionIntentFactory {

    override val smallNotificationIconRes: Int
        get() = R.drawable.ic_stat_velocity

    override val errorNotificationIconRes: Int
        get() = R.drawable.ic_stat_velocity_error

    override fun createActionPendingIntent(
        context: Context,
        action: String,
        downloadId: String,
        requestCode: Int
    ): PendingIntent {
        return when (action) {
            DownloadNotificationContract.ACTION_OPEN_FILE,
            DownloadNotificationContract.ACTION_OPEN_FOLDER,
            DownloadNotificationContract.ACTION_OPEN_IN_BROWSER -> {
                val intent = Intent(context, NotificationOpenActivity::class.java).apply {
                    this.action = action
                    putExtra(DownloadNotificationContract.EXTRA_DOWNLOAD_ID, downloadId)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                PendingIntent.getActivity(
                    context,
                    requestCode,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            else -> {
                val intent = Intent(context, DownloadActionReceiver::class.java).apply {
                    this.action = action
                    putExtra(DownloadNotificationContract.EXTRA_DOWNLOAD_ID, downloadId)
                }
                PendingIntent.getBroadcast(
                    context,
                    requestCode,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
        }
    }

    override fun createLaunchAppPendingIntent(context: Context): PendingIntent? {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: return null
        return PendingIntent.getActivity(
            context,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

@Singleton
class AppStreamDownloadHandler @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val downloadCoordinator: DownloadCoordinator
) : StreamDownloadHandler {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun launchStreamDownload(
        url: String,
        fileName: String,
        headers: Map<String, String>,
        totalBytes: Long
    ) {
        scope.launch {
            try {
                downloadCoordinator.enqueueDirectDownload(
                    url = url,
                    fileName = fileName,
                    totalBytes = totalBytes,
                    sourceType = DownloadSourceType.HTTP,
                    headers = headers
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            }
        }
    }
}

@Singleton
class AppSocialDownloadControl @Inject constructor(
    private val ytDlpExtractor: YtDlpExtractor,
    private val hlsStreamDownloader: HlsStreamDownloader
) : SocialDownloadControl {
    override fun resumeSocial(entity: DownloadEntity) {
        val isHls = entity.url.substringBefore('#').substringBefore('?').lowercase().endsWith(".m3u8")
        if (isHls) {
            hlsStreamDownloader.resumeEntity(entity)
        } else {
            ytDlpExtractor.retryEntity(entity)
        }
    }

    override suspend fun cancelSocial(id: String) {
        if (hlsStreamDownloader.isSessionActive(id)) {
            hlsStreamDownloader.cancel(id)
        } else {
            ytDlpExtractor.cancel(id)
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AppNotificationModule {
    @Binds
    abstract fun bindDownloadActionIntentFactory(
        impl: AppDownloadActionIntentFactory
    ): DownloadActionIntentFactory

    @Binds
    abstract fun bindStreamDownloadHandler(
        impl: AppStreamDownloadHandler
    ): StreamDownloadHandler

    @Binds
    abstract fun bindSocialDownloadControl(
        impl: AppSocialDownloadControl
    ): SocialDownloadControl
}

package com.velocitydm.engine.aria2

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import com.velocitydm.core.storage.db.DownloadEntity
import com.velocitydm.core.storage.model.DownloadSourceType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DownloadNotificationManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val intentFactory: DownloadActionIntentFactory
) {
    companion object {
        const val CHANNEL_PROGRESS = "velocity_downloads"
        const val CHANNEL_COMPLETED = "velocity_downloads_completed"
        const val CHANNEL_FAILED = "velocity_downloads_failed"
        const val FOREGROUND_NOTIFICATION_ID = 1001
        private const val GROUP_ACTIVE = "com.velocitydm.GROUP_ACTIVE_DOWNLOADS"
        private const val ERROR_ACCENT_COLOR = 0xFFFF5252.toInt()
    }

    private val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val stateLock = Any()
    private val refreshChannel = Channel<Unit>(Channel.CONFLATED)
    private val notifiedCompletedIds = ConcurrentHashMap.newKeySet<String>()
    private val notifiedErrorIds = ConcurrentHashMap.newKeySet<String>()
    private val activeChildIds = ConcurrentHashMap.newKeySet<String>()
    private val pausedChildIds = ConcurrentHashMap.newKeySet<String>()

    fun requestImmediateRefresh() {
        refreshChannel.trySend(Unit)
    }

    suspend fun awaitRefreshSignal(timeoutMs: Long) {
        withTimeoutOrNull(timeoutMs) {
            refreshChannel.receive()
        }
    }

    fun ensureChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val progressChannel = NotificationChannel(
                CHANNEL_PROGRESS,
                "Active Downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
            }
            val completedChannel = NotificationChannel(
                CHANNEL_COMPLETED,
                "Downloaded Files",
                NotificationManager.IMPORTANCE_DEFAULT
            )
            val failedChannel = NotificationChannel(
                CHANNEL_FAILED,
                "Failed Downloads",
                NotificationManager.IMPORTANCE_DEFAULT
            )
            nm.createNotificationChannel(progressChannel)
            nm.createNotificationChannel(completedChannel)
            nm.createNotificationChannel(failedChannel)
        }
    }

    fun buildWaitingNotification(): Notification {
        ensureChannels()
        return NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(intentFactory.smallNotificationIconRes)
            .setContentTitle("Preparing download...")
            .setContentText("Starting engine")
            .setContentIntent(intentFactory.createLaunchAppPendingIntent(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    fun updateActiveNotifications(
        activeEntities: List<DownloadEntity>,
        pausedEntities: List<DownloadEntity>,
        turboMergeEnabled: Boolean,
        queuedEntities: List<DownloadEntity> = emptyList()
    ): Notification = synchronized(stateLock) {
        ensureChannels()

        val displayActive = if (activeEntities.isNotEmpty()) activeEntities else queuedEntities
        val activeIds = displayActive.map { it.id }.toSet()
        val pausedIds = pausedEntities.map { it.id }.toSet()
        val keepChildIds = activeIds + pausedIds
        activeIds.forEach { id ->
            if (notifiedErrorIds.remove(id)) {
                nm.cancel(errorNotificationId(id))
            }
        }

        if (displayActive.isEmpty() && pausedEntities.isEmpty()) {
            (activeChildIds + pausedChildIds).forEach { id ->
                nm.cancel(progressNotificationId(id))
            }
            activeChildIds.clear()
            pausedChildIds.clear()
            cancelStaleProgressNotifications(emptySet())
            val waiting = buildWaitingNotification()
            nm.notify(FOREGROUND_NOTIFICATION_ID, waiting)
            return@synchronized waiting
        }

        if (displayActive.size == 1 && pausedEntities.isEmpty()) {
            val single = displayActive.first()
            // Ensure strictly ONE notification on 1001 when transitioning from multi, paused, or prior process
            (activeChildIds + pausedChildIds).forEach { id ->
                nm.cancel(progressNotificationId(id))
            }
            activeChildIds.clear()
            pausedChildIds.clear()
            nm.cancel(progressNotificationId(single.id))
            cancelStaleProgressNotifications(emptySet())

            val notification = buildSingleActiveNotification(single, turboMergeEnabled, grouped = false)
            nm.notify(FOREGROUND_NOTIFICATION_ID, notification)
            return@synchronized notification
        }

        // Clean up any child notifications no longer active or paused
        (activeChildIds + pausedChildIds).forEach { id ->
            if (id !in keepChildIds) {
                nm.cancel(progressNotificationId(id))
                activeChildIds.remove(id)
                pausedChildIds.remove(id)
            }
        }
        val keepNotificationIds = keepChildIds.mapTo(mutableSetOf()) { progressNotificationId(it) }
        cancelStaleProgressNotifications(keepNotificationIds)

        displayActive.forEach { entity ->
            val childNotif = buildSingleActiveNotification(entity, turboMergeEnabled, grouped = true)
            nm.notify(progressNotificationId(entity.id), childNotif)
            activeChildIds.add(entity.id)
            pausedChildIds.remove(entity.id)
        }

        pausedEntities.forEach { entity ->
            val pausedNotif = buildPausedNotification(entity, grouped = true)
            nm.notify(progressNotificationId(entity.id), pausedNotif)
            pausedChildIds.add(entity.id)
            activeChildIds.remove(entity.id)
        }

        val totalSpeed = displayActive.sumOf { it.speedBytesPerSec }
        val totalBytes = displayActive.sumOf { it.totalBytes.coerceAtLeast(0L) }
        val downloadedBytes = displayActive.sumOf { it.downloadedBytes.coerceAtLeast(0L) }
        val pct = if (totalBytes > 0L) {
            ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
        } else -1

        val summaryTitle = when {
            displayActive.isNotEmpty() && pausedEntities.isNotEmpty() ->
                "${displayActive.size} downloading • ${pausedEntities.size} paused"
            displayActive.isNotEmpty() ->
                if (pct >= 0) "Downloading ${displayActive.size} files • $pct%"
                else "Downloading ${displayActive.size} files"
            else -> "${pausedEntities.size} downloads paused"
        }
        val summaryText = "${formatSpeed(totalSpeed)} • Turbo Merge ${if (turboMergeEnabled) "ON" else "OFF"}"

        val summary = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(intentFactory.smallNotificationIconRes)
            .setContentTitle(summaryTitle)
            .setContentText(summaryText)
            .setContentIntent(intentFactory.createLaunchAppPendingIntent(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setGroup(GROUP_ACTIVE)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
            .apply {
                if (pct >= 0) setProgress(100, pct, false)
            }
            .build()

        nm.notify(FOREGROUND_NOTIFICATION_ID, summary)
        summary
    }

    fun showPausedNotificationsOnServiceStop(pausedEntities: List<DownloadEntity>) {
        synchronized(stateLock) {
            ensureChannels()
            val pausedIds = pausedEntities.map { it.id }.toSet()

            (activeChildIds + pausedChildIds).forEach { id ->
                if (id !in pausedIds) {
                    nm.cancel(progressNotificationId(id))
                    activeChildIds.remove(id)
                    pausedChildIds.remove(id)
                }
            }
            val keepNotificationIds = pausedIds.mapTo(mutableSetOf()) { progressNotificationId(it) }
            cancelStaleProgressNotifications(keepNotificationIds)

            pausedEntities.forEach { entity ->
                nm.notify(
                    progressNotificationId(entity.id),
                    buildPausedNotification(entity, grouped = false)
                )
                pausedChildIds.add(entity.id)
                activeChildIds.remove(entity.id)
            }
        }
    }

    fun showCompletedNotification(entity: DownloadEntity) {
        synchronized(stateLock) {
            ensureChannels()

            activeChildIds.remove(entity.id)
            pausedChildIds.remove(entity.id)
            nm.cancel(progressNotificationId(entity.id))

            if (!notifiedCompletedIds.add(entity.id)) return@synchronized

            val finalSize = maxOf(entity.totalBytes, entity.downloadedBytes).coerceAtLeast(0L)
            val sizeText = if (finalSize > 0L) formatBytes(finalSize) else "Ready"

            val openFileIntent = intentFactory.createActionPendingIntent(
                context = context,
                action = DownloadNotificationContract.ACTION_OPEN_FILE,
                downloadId = entity.id,
                requestCode = requestCodeFor(entity.id, 1)
            )
            val openFolderIntent = intentFactory.createActionPendingIntent(
                context = context,
                action = DownloadNotificationContract.ACTION_OPEN_FOLDER,
                downloadId = entity.id,
                requestCode = requestCodeFor(entity.id, 2)
            )
            val deleteFileIntent = intentFactory.createActionPendingIntent(
                context = context,
                action = DownloadNotificationContract.ACTION_DELETE_FILE,
                downloadId = entity.id,
                requestCode = requestCodeFor(entity.id, 3)
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_COMPLETED)
                .setSmallIcon(intentFactory.smallNotificationIconRes)
                .setContentTitle(entity.fileName)
                .setContentText("Downloaded • $sizeText")
                .setContentIntent(openFileIntent)
                .setOngoing(false)
                .setAutoCancel(true)
                .addAction(
                    android.R.drawable.ic_menu_view,
                    "Open",
                    openFileIntent
                )
                .addAction(
                    android.R.drawable.ic_menu_agenda,
                    "Folder",
                    openFolderIntent
                )
                .addAction(
                    android.R.drawable.ic_menu_delete,
                    "Delete",
                    deleteFileIntent
                )
                .build()

            nm.notify(completedNotificationId(entity.id), notification)
        }
        requestImmediateRefresh()
    }

    fun clearCompletedMarker(downloadId: String) {
        notifiedCompletedIds.remove(downloadId)
    }

    fun clearErrorMarker(downloadId: String) {
        synchronized(stateLock) {
            notifiedErrorIds.remove(downloadId)
            nm.cancel(errorNotificationId(downloadId))
        }
    }

    /** Displays a persistent failure/webpage notification using a distinct error icon and quick actions. */
    fun showErrorNotification(entity: DownloadEntity) {
        synchronized(stateLock) {
            ensureChannels()

            activeChildIds.remove(entity.id)
            pausedChildIds.remove(entity.id)
            nm.cancel(progressNotificationId(entity.id))

            if (!notifiedErrorIds.add(entity.id)) return@synchronized

            val isWebpage = isWebpageErrorMessage(entity.errorMessage)
            val isHttpUrl = entity.url.startsWith("http://", ignoreCase = true) ||
                entity.url.startsWith("https://", ignoreCase = true)
            val reason = entity.errorMessage?.takeIf { it.isNotBlank() } ?: "Download failed"
            val title = if (isWebpage) {
                "Webpage returned • ${entity.fileName}"
            } else {
                "Download failed • ${entity.fileName}"
            }
            val summaryText = if (isWebpage && isHttpUrl) {
                "Tap to open in Browser and download from page"
            } else {
                reason
            }

            val openInBrowserIntent = if (isHttpUrl) {
                intentFactory.createActionPendingIntent(
                    context = context,
                    action = DownloadNotificationContract.ACTION_OPEN_IN_BROWSER,
                    downloadId = entity.id,
                    requestCode = requestCodeFor(entity.id, 21)
                )
            } else null

            val retryIntent = intentFactory.createActionPendingIntent(
                context = context,
                action = DownloadNotificationContract.ACTION_RESUME,
                downloadId = entity.id,
                requestCode = requestCodeFor(entity.id, 22)
            )

            val contentIntent = if (isWebpage && openInBrowserIntent != null) {
                openInBrowserIntent
            } else {
                intentFactory.createLaunchAppPendingIntent(context)
            }

            val builder = NotificationCompat.Builder(context, CHANNEL_FAILED)
                .setSmallIcon(intentFactory.errorNotificationIconRes)
                .setColor(ERROR_ACCENT_COLOR)
                .setContentTitle(title)
                .setContentText(summaryText)
                .setStyle(NotificationCompat.BigTextStyle().bigText(summaryText))
                .setContentIntent(contentIntent)
                .setOngoing(false)
                .setAutoCancel(true)

            if (isWebpage && openInBrowserIntent != null) {
                builder.addAction(
                    android.R.drawable.ic_menu_compass,
                    "Open in Browser",
                    openInBrowserIntent
                )
                builder.addAction(
                    android.R.drawable.ic_popup_sync,
                    "Retry",
                    retryIntent
                )
            } else {
                builder.addAction(
                    android.R.drawable.ic_popup_sync,
                    "Retry",
                    retryIntent
                )
                if (openInBrowserIntent != null) {
                    builder.addAction(
                        android.R.drawable.ic_menu_compass,
                        "Open in Browser",
                        openInBrowserIntent
                    )
                }
            }

            nm.notify(errorNotificationId(entity.id), builder.build())
        }
        requestImmediateRefresh()
    }

    fun dismissProgressNotification(downloadId: String) {
        synchronized(stateLock) {
            activeChildIds.remove(downloadId)
            pausedChildIds.remove(downloadId)
            nm.cancel(progressNotificationId(downloadId))
        }
        requestImmediateRefresh()
    }

    fun dismissForDownload(downloadId: String) {
        synchronized(stateLock) {
            activeChildIds.remove(downloadId)
            pausedChildIds.remove(downloadId)
            notifiedCompletedIds.remove(downloadId)
            notifiedErrorIds.remove(downloadId)
            nm.cancel(progressNotificationId(downloadId))
            nm.cancel(completedNotificationId(downloadId))
            nm.cancel(errorNotificationId(downloadId))
        }
        requestImmediateRefresh()
    }

    fun cancelForegroundNotification() {
        synchronized(stateLock) {
            nm.cancel(FOREGROUND_NOTIFICATION_ID)
        }
    }

    private fun cancelStaleProgressNotifications(keepNotificationIds: Set<Int>) {
        runCatching {
            nm.activeNotifications
                .filter { sbn ->
                    sbn.id != FOREGROUND_NOTIFICATION_ID &&
                        sbn.notification.channelId == CHANNEL_PROGRESS &&
                        sbn.id !in keepNotificationIds
                }
                .forEach { sbn ->
                    nm.cancel(sbn.tag, sbn.id)
                }
        }
    }

    private fun buildSingleActiveNotification(
        entity: DownloadEntity,
        turboMergeEnabled: Boolean,
        grouped: Boolean
    ): Notification {
        val total = entity.totalBytes
        val downloaded = entity.downloadedBytes.coerceAtLeast(0L)
        val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else -1
        val speedStr = formatSpeed(entity.speedBytesPerSec)

        val body = buildString {
            if (pct >= 0) {
                append("$pct% • ${formatBytes(downloaded)} / ${formatBytes(total)}")
            } else if (downloaded > 0L) {
                append(formatBytes(downloaded))
            } else {
                append("Starting")
            }
            if (entity.speedBytesPerSec > 0L) {
                append(" • $speedStr")
            }
            if (!grouped && turboMergeEnabled) {
                append(" • Turbo")
            }
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(intentFactory.smallNotificationIconRes)
            .setContentTitle(entity.fileName)
            .setContentText(body)
            .setContentIntent(intentFactory.createLaunchAppPendingIntent(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setProgress(100, pct.coerceAtLeast(0), pct < 0)

        if (grouped) {
            builder.setGroup(GROUP_ACTIVE)
            builder.setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
        }

        if (entity.sourceType != DownloadSourceType.SOCIAL_MEDIA) {
            val pauseIntent = intentFactory.createActionPendingIntent(
                context = context,
                action = DownloadNotificationContract.ACTION_PAUSE,
                downloadId = entity.id,
                requestCode = requestCodeFor(entity.id, 11)
            )
            builder.addAction(android.R.drawable.ic_media_pause, "Pause", pauseIntent)
        }

        val cancelIntent = intentFactory.createActionPendingIntent(
            context = context,
            action = DownloadNotificationContract.ACTION_CANCEL,
            downloadId = entity.id,
            requestCode = requestCodeFor(entity.id, 12)
        )
        builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelIntent)

        return builder.build()
    }

    private fun buildPausedNotification(
        entity: DownloadEntity,
        grouped: Boolean
    ): Notification {
        val total = entity.totalBytes
        val downloaded = entity.downloadedBytes.coerceAtLeast(0L)
        val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else -1
        val body = if (total > 0L) {
            "Paused • $pct% (${formatBytes(downloaded)} / ${formatBytes(total)})"
        } else {
            "Paused • ${formatBytes(downloaded)}"
        }

        val resumeIntent = intentFactory.createActionPendingIntent(
            context = context,
            action = DownloadNotificationContract.ACTION_RESUME,
            downloadId = entity.id,
            requestCode = requestCodeFor(entity.id, 13)
        )
        val cancelIntent = intentFactory.createActionPendingIntent(
            context = context,
            action = DownloadNotificationContract.ACTION_CANCEL,
            downloadId = entity.id,
            requestCode = requestCodeFor(entity.id, 14)
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(intentFactory.smallNotificationIconRes)
            .setContentTitle(entity.fileName)
            .setContentText(body)
            .setContentIntent(intentFactory.createLaunchAppPendingIntent(context))
            .setOngoing(false)
            .setOnlyAlertOnce(true)
            .apply {
                if (pct >= 0) setProgress(100, pct, false)
            }
            .addAction(android.R.drawable.ic_media_play, "Resume", resumeIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelIntent)

        if (grouped) {
            builder.setGroup(GROUP_ACTIVE)
            builder.setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
        }

        return builder.build()
    }

    private fun progressNotificationId(downloadId: String): Int {
        return 10_000 + (downloadId.hashCode() and 0x0FFFFFFF)
    }

    private fun completedNotificationId(downloadId: String): Int {
        return 1_100_000_000 + (downloadId.hashCode() and 0x0FFFFFFF)
    }

    private fun errorNotificationId(downloadId: String): Int {
        return 1_200_000_000 + (downloadId.hashCode() and 0x0FFFFFFF)
    }

    private fun requestCodeFor(downloadId: String, salt: Int): Int {
        return ((downloadId.hashCode() * 31 + salt) and 0x7FFFFFFF)
    }

    private fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0 B/s"
        val kb = bytesPerSec / 1024.0
        val mb = kb / 1024.0
        return when {
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB/s", mb)
            kb >= 1.0 -> String.format(Locale.US, "%.1f KB/s", kb)
            else -> "$bytesPerSec B/s"
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
            else -> "$bytes B"
        }
    }
}

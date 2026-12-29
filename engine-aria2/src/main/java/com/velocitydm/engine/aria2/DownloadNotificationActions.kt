package com.velocitydm.engine.aria2

import android.app.PendingIntent
import android.content.Context

object DownloadNotificationContract {
    const val ACTION_PAUSE = "com.velocitydm.action.NOTIFICATION_PAUSE"
    const val ACTION_RESUME = "com.velocitydm.action.NOTIFICATION_RESUME"
    const val ACTION_CANCEL = "com.velocitydm.action.NOTIFICATION_CANCEL"
    const val ACTION_OPEN_FILE = "com.velocitydm.action.NOTIFICATION_OPEN_FILE"
    const val ACTION_OPEN_FOLDER = "com.velocitydm.action.NOTIFICATION_OPEN_FOLDER"
    const val ACTION_DELETE_FILE = "com.velocitydm.action.NOTIFICATION_DELETE_FILE"
    const val ACTION_OPEN_IN_BROWSER = "com.velocitydm.action.NOTIFICATION_OPEN_IN_BROWSER"
    const val EXTRA_DOWNLOAD_ID = "extra_download_id"
}

/** Returns true when a failed download's error indicates the server returned an HTML webpage instead of a file. */
fun isWebpageErrorMessage(errorMessage: String?): Boolean {
    if (errorMessage.isNullOrBlank()) return false
    return errorMessage.contains("HTML page", ignoreCase = true) ||
        errorMessage.contains("text/html", ignoreCase = true) ||
        errorMessage.contains("returned a webpage", ignoreCase = true) ||
        errorMessage.contains("instead of the file", ignoreCase = true)
}

interface DownloadActionIntentFactory {
    val smallNotificationIconRes: Int
    val errorNotificationIconRes: Int

    fun createActionPendingIntent(
        context: Context,
        action: String,
        downloadId: String,
        requestCode: Int
    ): PendingIntent

    fun createLaunchAppPendingIntent(context: Context): PendingIntent?
}

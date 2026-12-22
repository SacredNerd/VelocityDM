package com.velocitydm.engine.aria2

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.velocitydm.core.storage.db.DownloadEntity
import com.velocitydm.core.storage.model.DownloadScheduleHelper
import com.velocitydm.core.storage.prefs.VelocitySettings

/**
 * Bridge implemented by `:app` so `:engine-aria2` can trigger/cancel yt-dlp tasks in schedules & bulk actions.
 */
interface SocialDownloadControl {
    fun resumeSocial(entity: DownloadEntity)
    suspend fun cancelSocial(id: String)
}

/**
 * Schedules a non-exact wakeup at the next configured download window boundary.
 */
object DownloadScheduleManager {
    private const val REQUEST_CODE_BOUNDARY = 7041

    fun syncAlarm(context: Context, settings: VelocitySettings) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, DownloadScheduleReceiver::class.java)
        val pending = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_BOUNDARY,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pending)

        if (!settings.scheduleEnabled) return
        val nextAt = DownloadScheduleHelper.nextTransitionTimeMillis(
            nowMillis = System.currentTimeMillis(),
            startMinute = settings.scheduleStartMinuteOfDay,
            endMinute = settings.scheduleEndMinuteOfDay
        ) ?: return

        runCatching {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextAt, pending)
        }.onFailure {
            runCatching { alarmManager.set(AlarmManager.RTC_WAKEUP, nextAt, pending) }
        }
    }
}

class DownloadScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        DownloadForegroundService.start(context)
    }
}

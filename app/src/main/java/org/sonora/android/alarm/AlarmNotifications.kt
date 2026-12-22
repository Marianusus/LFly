package org.sonora.android.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.sonora.android.AppLanguage
import org.sonora.android.R
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The hour as the phone shows it, 24 hours or AM/PM. */
internal fun formatTime(context: Context, time: LocalTime): String {
    val pattern = if (android.text.format.DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
    return DateTimeFormatter.ofPattern(pattern, context.resources.configuration.locales[0]).format(time)
}

internal fun formatTime(context: Context, atMs: Long): String =
    formatTime(context, Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault()).toLocalTime())

/** The ringing alarm's notification, which opens its screen, and the snoozed one's. */
internal object AlarmNotifications {
    const val RINGING_ID = 7301
    private const val SNOOZED_ID = 7302
    const val CHANNEL_RINGING = "lfly_alarm"
    private const val CHANNEL_SNOOZED = "lfly_alarm_snoozed"

    fun createChannels(context: Context) {
        val words = AppLanguage.wrap(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_RINGING, words.getString(R.string.alarm_channel_ringing), NotificationManager.IMPORTANCE_HIGH).apply {
                // The sound is the music, or the phone's alarm: not the notification's.
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_SNOOZED, words.getString(R.string.alarm_channel_snoozed), NotificationManager.IMPORTANCE_LOW).apply {
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
    }

    /** Whether the ringing alarm can be shown (and stopped) from a notification. */
    fun canShow(context: Context): Boolean {
        val manager = NotificationManagerCompat.from(context)
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL_RINGING)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** From Android 14 opening the alarm's screen over the lock screen can need a grant. */
    fun canOverLockScreen(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    fun ringing(context: Context, alarmId: String, text: String?, screenStartsIt: Boolean = false): Notification {
        createChannels(context)
        val words = AppLanguage.wrap(context)
        val screen = PendingIntent.getActivity(
            context, 1, AlarmActivity.intent(context, alarmId, screenStartsIt), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        fun button(code: Int, action: String) = PendingIntent.getService(
            context, code, Intent(context, AlarmService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(context, CHANNEL_RINGING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(words.getString(R.string.alarm_title))
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(screen)
            .setFullScreenIntent(screen, true)
            // Android 14 lets it be swiped away: without it there would be no Stop, so it comes back.
            .setDeleteIntent(button(4, AlarmService.ACTION_SHOW))
            .addAction(0, words.getString(R.string.alarm_snooze), button(2, AlarmService.ACTION_SNOOZE))
            .addAction(0, words.getString(R.string.alarm_stop), button(3, AlarmService.ACTION_STOP))
            .build()
    }

    /** Last resort, when the system refuses the service: the screen it opens starts the ringing. */
    fun showWithoutService(context: Context, alarmId: String) =
        post(context, RINGING_ID, ringing(context, alarmId, null, screenStartsIt = true))

    fun showSnoozed(context: Context, atMs: Long) {
        createChannels(context)
        val words = AppLanguage.wrap(context)
        val cancel = PendingIntent.getBroadcast(
            context, 5, Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.CANCEL_SNOOZE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        post(
            context, SNOOZED_ID,
            NotificationCompat.Builder(context, CHANNEL_SNOOZED)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(words.getString(R.string.alarm_title))
                .setContentText(words.getString(R.string.alarm_snoozed_until, formatTime(words, atMs)))
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .addAction(0, words.getString(R.string.alarm_snooze_cancel), cancel)
                .build()
        )
    }

    fun cancelSnoozed(context: Context) = NotificationManagerCompat.from(context).cancel(SNOOZED_ID)

    @Suppress("MissingPermission")
    fun post(context: Context, id: Int, notification: Notification) {
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (e: Exception) {
            Log.w("LFlyAlarm", "Notification not shown: ${e.message}")
        }
    }
}

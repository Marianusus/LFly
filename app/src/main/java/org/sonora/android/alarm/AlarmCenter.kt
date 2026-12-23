package org.sonora.android.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.sonora.android.MainActivity
import org.sonora.android.data.DurableJsonFile
import java.io.File
import java.time.ZonedDateTime

/**
 * The alarms: their file, and the one the system is asked to ring next.
 *
 * Only the soonest ring is set, with [AlarmManager.setAlarmClock]: it is exact, wakes the phone
 * from Doze, shows the alarm icon and lets the app start its foreground service from the
 * background. Everything else is worked out again from the file each time one rings or the phone
 * restarts, changes clock or zone, or updates LFly.
 */
object AlarmCenter {
    private const val TAG = "LFlyAlarm"
    private const val FILE = "alarms.json"

    /** Not 0: the media notification's PendingIntent is that one, and would lose its launch flags. */
    private const val SHOW_REQUEST = 7303

    private val gson = Gson()
    private val lock = Any()

    /** One at a time, so quick taps are applied in order. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private val _book = MutableStateFlow<AlarmBook?>(null)

    /** The alarms as saved; null until [load]. */
    val book: StateFlow<AlarmBook?> = _book.asStateFlow()

    fun load(context: Context): AlarmBook = synchronized(lock) {
        _book.value ?: (DurableJsonFile.read(file(context)) { gson.fromJson(it, AlarmBook::class.java)?.repaired() } ?: AlarmBook())
            .also { _book.value = it }
    }

    /** At every start of LFly: a forced stop makes the system forget the alarms. */
    fun start(context: Context) {
        val app = context.applicationContext
        scope.launch {
            // Left up by an alarm whose process was killed.
            if (AlarmService.ringing.value == null) AlarmMusicVolume(app).restore()
            // Nothing was ever set: nothing to do. An empty file still counts: restored from a
            // backup, it has to cancel the ring the system was given before.
            if (load(app) != AlarmBook() || file(app).exists()) reschedule(app)
        }
    }

    /** Sets the next ring again: at every start of LFly and after a restart, an update or a clock change. */
    fun reschedule(context: Context) = change(context) { book, now -> book.recovered(now) }

    // From the screen: off the main thread, always on the alarm as it is by then.
    fun add(context: Context, alarm: Alarm) = edit(context) { book, now -> book.with(alarm, now) }

    fun update(context: Context, id: String, transform: (Alarm) -> Alarm) = edit(context) { book, now ->
        book.alarms.firstOrNull { it.id == id }?.let { book.with(transform(it), now) } ?: book
    }

    fun delete(context: Context, id: String) = edit(context) { book, now -> book.without(id, now) }

    internal fun fired(context: Context, id: String) = change(context) { book, now -> book.fired(id, now) }

    internal fun snooze(context: Context, id: String) = change(context) { book, now -> book.snoozed(id, now) }

    fun cancelSnooze(context: Context) {
        change(context) { book, now -> book.copy(snooze = null).replanned(now) }
    }

    /** Before Android 13 the listener can take the exact alarm permission away. */
    fun canRingOnTime(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager(context).canScheduleExactAlarms()

    private fun edit(context: Context, transform: (AlarmBook, ZonedDateTime) -> AlarmBook) {
        val app = context.applicationContext
        scope.launch {
            change(app, transform)
        }
    }

    private fun change(context: Context, transform: (AlarmBook, ZonedDateTime) -> AlarmBook) = synchronized(lock) {
        val app = context.applicationContext
        val old = load(app)
        val new = transform(old, ZonedDateTime.now())
        if (new != old) {
            _book.value = new
            try {
                DurableJsonFile.write(file(app), gson.toJson(new))
            } catch (e: Exception) {
                Log.e(TAG, "Unable to save the alarms", e)
            }
        }
        if (old.snooze != null && new.snooze == null) AlarmNotifications.cancelSnoozed(app)
        schedule(app, new.planned)
    }

    private fun schedule(app: Context, next: PlannedRing?) {
        val manager = alarmManager(app)
        val fire = PendingIntent.getBroadcast(
            app, 0,
            Intent(app, AlarmReceiver::class.java).setAction(AlarmReceiver.FIRE).putExtra(AlarmReceiver.EXTRA_ALARM, next?.alarmId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            if (next == null) {
                manager.cancel(fire)
            } else if (canRingOnTime(app)) {
                val show = PendingIntent.getActivity(
                    app, SHOW_REQUEST,
                    Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                manager.setAlarmClock(AlarmManager.AlarmClockInfo(next.atMs, show), fire)
            } else {
                // A little late is better than never; the alarms page says what to turn on.
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.atMs, fire)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unable to set the next alarm", e)
        }
        listenToRestarts(app, next != null)
    }

    /** LFly is only woken at every restart of the phone when there is an alarm to set. */
    private fun listenToRestarts(app: Context, on: Boolean) {
        val receiver = ComponentName(app, AlarmRescheduleReceiver::class.java)
        val wanted = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        runCatching {
            if (app.packageManager.getComponentEnabledSetting(receiver) != wanted) {
                app.packageManager.setComponentEnabledSetting(receiver, wanted, PackageManager.DONT_KILL_APP)
            }
        }.onFailure { Log.w(TAG, "Restart receiver: ${it.message}") }
    }

    private fun alarmManager(context: Context) = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private fun file(context: Context) = File(context.applicationContext.filesDir, FILE)
}

/** The moment of an alarm, and the button that cancels a snooze. Not exported: only LFly's own PendingIntents reach it. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            FIRE -> {
                val id = intent.getStringExtra(EXTRA_ALARM) ?: return
                // Ringing comes first: nothing that follows may stop it.
                AlarmService.ring(context, id)
                AlarmCenter.fired(context, id)
            }
            CANCEL_SNOOZE -> AlarmCenter.cancelSnooze(context)
        }
    }

    companion object {
        const val FIRE = "org.sonora.android.alarm.FIRE"
        const val CANCEL_SNOOZE = "org.sonora.android.alarm.CANCEL_SNOOZE"
        const val EXTRA_ALARM = "alarm"
    }
}

/**
 * The system forgets alarms on a restart and on an update of the app, and a new clock or time zone
 * moves them. Off in the manifest, on while an alarm is set.
 */
class AlarmRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> AlarmCenter.reschedule(context)
        }
    }
}

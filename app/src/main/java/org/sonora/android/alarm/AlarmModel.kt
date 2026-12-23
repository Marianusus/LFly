package org.sonora.android.alarm

import org.sonora.android.api.Track
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import kotlin.random.Random

enum class AlarmSoundKind { FAVORITES, PLAYLIST, SONG }

/** What an alarm plays. [name] is the playlist's name, kept to show it if the playlist goes away. */
data class AlarmSound(
    val kind: AlarmSoundKind = AlarmSoundKind.FAVORITES,
    val playlistId: String? = null,
    val name: String? = null,
    val track: Track? = null,
)

/**
 * One alarm. [days] are ISO weekdays (1 Monday … 7 Sunday); empty means once, on [onceDate]
 * ("2026-12-23"), which is fixed when the alarm is turned on.
 *
 * Every field has a default: Gson then keeps it when an older file does not have the field.
 */
data class Alarm(
    val id: String = "",
    val hour: Int = 7,
    val minute: Int = 0,
    val days: Set<Int> = emptySet(),
    val onceDate: String? = null,
    val enabled: Boolean = true,
    val sound: AlarmSound = AlarmSound(),
    /** The volume rises gently instead of starting full. */
    val gentle: Boolean = true,
) {
    val time: LocalTime get() = LocalTime.of(hour, minute)

    companion object {
        fun new(hour: Int, minute: Int) = Alarm(id = UUID.randomUUID().toString(), hour = hour, minute = minute)
    }
}

/** A ring at a precise instant: the next one set in the system, or a snooze. */
data class PlannedRing(val alarmId: String = "", val atMs: Long = 0L)

/** Everything the alarm file holds. */
data class AlarmBook(
    val alarms: List<Alarm> = emptyList(),
    /** What the system was asked to ring next. Cleared when it rings, so a missed one can be told. */
    val planned: PlannedRing? = null,
    val snooze: PlannedRing? = null,
)

internal const val SNOOZE_MINUTES = 9L

/** A ring missed by less than this (LFly was updating, the clock jumped over it) still rings. */
internal const val MISSED_GRACE_MS = 5 * 60_000L

/**
 * When [time] happens on [date]. In the hour skipped by daylight saving it moves on by the length
 * of the gap (02:30 becomes 03:30, the same instant); in the repeated hour it is the first of the
 * two. Null when the whole day does not exist (a country that moved across the date line).
 */
private fun ringOn(date: LocalDate, time: LocalTime, zone: ZoneId): ZonedDateTime? {
    val local = date.atTime(time)
    val change = zone.rules.getTransition(local)
    if (change != null && change.isGap && change.duration >= Duration.ofDays(1)) return null
    return local.atZone(zone)
}

/** The first time [alarm] rings strictly after [after], or null if it never does. */
internal fun nextRing(alarm: Alarm, after: ZonedDateTime): ZonedDateTime? {
    if (alarm.days.isEmpty()) {
        val date = alarm.onceDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
        return ringOn(date, alarm.time, after.zone)?.takeIf { it.isAfter(after) }
    }
    // Two weeks: the only day chosen can be today, already past, with next week's skipped.
    return (0L..14L).asSequence()
        .map { after.toLocalDate().plusDays(it) }
        .filter { it.dayOfWeek.value in alarm.days }
        .mapNotNull { ringOn(it, alarm.time, after.zone) }
        .firstOrNull { it.isAfter(after) }
}

/** The date of the first [time] after [now]: today, or tomorrow when it already passed. */
internal fun onceDateFor(time: LocalTime, now: ZonedDateTime): LocalDate =
    (0L..2L).map { now.toLocalDate().plusDays(it) }
        .firstOrNull { ringOn(it, time, now.zone)?.isAfter(now) == true }
        ?: now.toLocalDate().plusDays(1)

/** Turns [alarm] on or saves its change: an alarm without days gets the date it rings on. */
internal fun Alarm.dated(now: ZonedDateTime): Alarm =
    copy(onceDate = if (enabled && days.isEmpty()) onceDateFor(time, now).toString() else null)

/** Works out what rings next, turning off the one-time alarms whose moment has passed. */
internal fun AlarmBook.replanned(now: ZonedDateTime): AlarmBook {
    val nowMs = now.toInstant().toEpochMilli()
    val kept = alarms.map { if (it.enabled && nextRing(it, now) == null) it.copy(enabled = false) else it }
    val pendingSnooze = snooze?.takeIf { s -> s.atMs > nowMs && alarms.any { it.id == s.alarmId } }
    val next = kept.filter { it.enabled }
        .mapNotNull { alarm -> nextRing(alarm, now)?.let { PlannedRing(alarm.id, it.toInstant().toEpochMilli()) } }
        .plus(listOfNotNull(pendingSnooze))
        .minByOrNull { it.atMs }
    return copy(alarms = kept, planned = next, snooze = pendingSnooze)
}

/**
 * As [replanned], for when nothing was changed by hand (restart, update, clock or zone change): a
 * ring that should have happened moments ago and did not is kept, and rings at once.
 */
internal fun AlarmBook.recovered(now: ZonedDateTime): AlarmBook {
    val late = planned?.let { now.toInstant().toEpochMilli() - it.atMs } ?: return replanned(now)
    return if (late in 0..MISSED_GRACE_MS && alarms.any { it.id == planned.alarmId }) this else replanned(now)
}

/** [id] is ringing: what comes after it. */
internal fun AlarmBook.fired(id: String, now: ZonedDateTime): AlarmBook {
    // Never the same ring again, even if the clock reads a moment before it.
    val rang = planned?.takeIf { it.alarmId == id }?.let { Instant.ofEpochMilli(it.atMs).atZone(now.zone) }
    val after = if (rang != null && rang.isAfter(now) && Duration.between(now, rang) < Duration.ofMinutes(1)) rang else now
    return copy(planned = null, snooze = snooze?.takeIf { it.alarmId != id }).replanned(after)
}

internal fun AlarmBook.snoozed(id: String, now: ZonedDateTime): AlarmBook =
    copy(snooze = PlannedRing(id, now.plusMinutes(SNOOZE_MINUTES).toInstant().toEpochMilli())).replanned(now)

/**
 * Adds or replaces an alarm. Turning one off also drops its snooze; changing one that is already
 * off does not (a one-time alarm is off as soon as it rings, and may be snoozed).
 */
internal fun AlarmBook.with(alarm: Alarm, now: ZonedDateTime): AlarmBook {
    val dated = alarm.dated(now)
    val old = alarms.firstOrNull { it.id == alarm.id }
    val known = old != null
    val turnedOff = old?.enabled == true && !alarm.enabled
    return copy(
        alarms = (if (known) alarms.map { if (it.id == alarm.id) dated else it } else alarms + dated)
            .sortedWith(compareBy({ it.hour }, { it.minute })),
        snooze = snooze?.takeUnless { it.alarmId == alarm.id && turnedOff },
    ).replanned(now)
}

internal fun AlarmBook.without(id: String, now: ZonedDateTime): AlarmBook =
    copy(alarms = alarms.filter { it.id != id }).replanned(now)

/** Drops what a damaged or hand-edited file cannot mean: Gson does not check Kotlin's nulls. */
@Suppress("SENSELESS_COMPARISON", "USELESS_ELVIS")
internal fun AlarmBook.repaired(): AlarmBook = copy(
    alarms = (alarms ?: emptyList()).filter { it != null && !it.id.isNullOrEmpty() && it.hour in 0..23 && it.minute in 0..59 }
        .distinctBy { it.id }
        .map { alarm ->
            val sound = alarm.sound ?: AlarmSound()
            val track = sound.track?.takeIf { it.id != null && it.title != null && it.artist != null && it.provider != null }
            alarm.copy(
                days = (alarm.days ?: emptySet()).filter { it in 1..7 }.toSet(),
                sound = when {
                    sound.kind == AlarmSoundKind.SONG && track != null -> sound.copy(track = track)
                    sound.kind == AlarmSoundKind.PLAYLIST && sound.playlistId != null -> sound.copy(track = null)
                    else -> AlarmSound()
                },
            )
        },
    planned = planned?.takeIf { it.alarmId != null },
    snooze = snooze?.takeIf { it.alarmId != null },
)

private const val QUEUE_LIMIT = 100

/**
 * The songs [sound] starts, in order. A single song is followed by favourites, so the music goes on
 * after it. A playlist that is gone or empty, or no favourites, falls back to what was listened to.
 * Links to streams are dropped: they expire overnight, and a fresh one is found when it plays.
 */
internal fun alarmQueue(
    sound: AlarmSound,
    favorites: List<Track>,
    history: List<Track>,
    playlist: List<Track>?,
    random: Random = Random.Default,
): List<Track> {
    val mixed = favorites.ifEmpty { history }.shuffled(random)
    val wanted = when (sound.kind) {
        AlarmSoundKind.SONG -> listOfNotNull(sound.track) + mixed
        AlarmSoundKind.PLAYLIST -> playlist.orEmpty().ifEmpty { mixed }
        AlarmSoundKind.FAVORITES -> mixed
    }
    return wanted.distinctBy { it.id }.take(QUEUE_LIMIT).map(::withoutExpiringStream)
}

/** Only files on the phone keep their address. */
internal fun withoutExpiringStream(track: Track): Track {
    val url = track.streamUrl ?: return track
    return if (url.startsWith("/") || url.startsWith("file://")) track else track.copy(streamUrl = null)
}

/** How long the music has to be heard before the phone's own alarm sound takes over. */
internal const val SILENCE_LIMIT_MS = 15_000L

/** On headphones nobody may be wearing, the music alone gets this long to wake someone. */
internal const val HEADPHONES_LIMIT_MS = 60_000L

/**
 * Whether the phone's alarm sound must take over from the music: it was not heard for
 * [SILENCE_LIMIT_MS], or it only plays in headphones and was not answered.
 */
internal fun needsTone(elapsedMs: Long, lastHeardMs: Long, onHeadphones: Boolean): Boolean =
    elapsedMs - lastHeardMs >= SILENCE_LIMIT_MS || (onHeadphones && elapsedMs >= HEADPHONES_LIMIT_MS)

/** The volume from 0.1 to 1 over [riseMs], [elapsedMs] after the start. */
internal fun riseLevel(elapsedMs: Long, riseMs: Long): Float =
    if (riseMs <= 0L) 1f else (0.1f + 0.9f * elapsedMs.coerceAtLeast(0L) / riseMs).coerceAtMost(1f)

internal val WORKDAYS = setOf(1, 2, 3, 4, 5)
internal val WEEKEND = setOf(DayOfWeek.SATURDAY.value, DayOfWeek.SUNDAY.value)

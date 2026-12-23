package org.sonora.android.data

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.sonora.android.api.ArtistCredit
import org.sonora.android.api.ArtistCredits
import org.sonora.android.api.Track
import java.io.File
import java.text.Normalizer
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** One song in a month: how long it was really listened, and how many times. */
data class MonthSong(val track: Track, val listenedMs: Long = 0L, val plays: Int = 0)

/**
 * What was listened in one month ([month] as "2026-12"). [since] is when its first listening was
 * recorded; [days] holds the time listened on each day of the month.
 */
data class MonthListening(
    val month: String,
    val since: Long,
    val songs: List<MonthSong> = emptyList(),
    val days: Map<Int, Long> = emptyMap(),
) {
    val listenedMs: Long get() = days.values.sum()
}

/** An artist in a month's recap; [coverUrl] is the cover of their most listened song. */
data class MonthArtist(val name: String, val listenedMs: Long, val coverUrl: String?)

/** A month's figures, as its page and its picture show them. */
data class MonthRecap(
    val month: YearMonth,
    val minutes: Long,
    val songCount: Int,
    val artistCount: Int,
    val topSongs: List<MonthSong>,
    val topArtists: List<MonthArtist>,
    val busiestDay: Int?,
    /** The day the count began, when LFly started counting with the month already under way. */
    val countedFromDay: Int?,
)

/** What is playing, as the log follows it. */
internal data class Listening(val track: Track?, val playing: Boolean)

/**
 * How many plays [listenedMs] of a song are: the first after 30 seconds (or half of a shorter
 * song), then one more for every further whole length, as when a song is on repeat.
 */
internal fun playsFor(listenedMs: Long, durationMs: Long): Int {
    val threshold = if (durationMs > 0L) minOf(PLAY_AFTER_MS, durationMs / 2) else PLAY_AFTER_MS
    if (listenedMs <= 0L || listenedMs < threshold) return 0
    return if (durationMs <= 0L) 1 else 1 + ((listenedMs - threshold) / durationMs).toInt()
}

private const val PLAY_AFTER_MS = 30_000L

/** The recap of this month; null when too little was listened to say anything. */
fun MonthListening.recap(top: Int = 5, zone: ZoneId = ZoneId.systemDefault()): MonthRecap? {
    val yearMonth = runCatching { YearMonth.parse(month) }.getOrNull() ?: return null
    // The same song from two sources counts once.
    val merged = songs.groupBy { songIdentity(it.track) }.values.map { same ->
        MonthSong(same.maxBy { it.listenedMs }.track, same.sumOf { it.listenedMs }, same.sumOf { it.plays })
    }.filter { it.plays > 0 }
    if (merged.isEmpty()) return null
    val ranked = merged.sortedWith(compareByDescending<MonthSong> { it.plays }.thenByDescending { it.listenedMs })

    val artists = LinkedHashMap<String, MonthArtist>()
    for (song in ranked) {
        for (name in song.track.artistNames().distinctBy { artistIdentity(it) }) {
            val key = artistIdentity(name)
            if (key.isBlank()) continue
            val known = artists[key]
            artists[key] = known?.copy(listenedMs = known.listenedMs + song.listenedMs, coverUrl = known.coverUrl ?: song.track.coverUrl)
                ?: MonthArtist(name, song.listenedMs, song.track.coverUrl)
        }
    }
    return MonthRecap(
        month = yearMonth,
        minutes = listenedMs / 60_000L,
        songCount = merged.size,
        artistCount = artists.size,
        topSongs = ranked.take(top),
        topArtists = artists.values.sortedByDescending { it.listenedMs }.take(top),
        busiestDay = days.filterValues { it > 0L }.maxByOrNull { it.value }?.key,
        countedFromDay = countedFromDay(zone),
    )
}

/** The day the first listening of this month was recorded, when that was not its first day. */
internal fun MonthListening.countedFromDay(zone: ZoneId = ZoneId.systemDefault()): Int? {
    val firstDay = Instant.ofEpochMilli(since).atZone(zone).toLocalDate()
    return firstDay.dayOfMonth.takeIf { YearMonth.from(firstDay).toString() == month && it > 1 }
}

/** Placeholder artist assigned by [MusicRepository] to untagged local files. */
internal const val UNKNOWN_LOCAL_ARTIST = "Scaricato (yt-dlp)"

private fun hasDroppedScript(text: String): Boolean {
    val lowered = text.lowercase()
        .replace("ș", "s")
        .replace("ț", "t")
        .replace("ă", "a")
        .replace("â", "a")
        .replace("î", "i")
    val nfd = Normalizer.normalize(lowered, Normalizer.Form.NFD)
    for (c in nfd) {
        if (Character.isLetter(c) && c !in 'a'..'z') return true
    }
    return false
}

/**
 * [songKey] keeps only Latin letters: when title or artist contains letters in another script
 * (even mixed with Latin letters or digits), keep them distinct by their lowercased text.
 */
internal fun songIdentity(track: Track): String {
    if (hasDroppedScript(track.title) || hasDroppedScript(track.artist)) {
        val title = track.title.trim().lowercase()
        val artist = track.artist.trim().lowercase()
        return if (title.isNotEmpty()) "raw:$title|$artist" else track.id
    }
    return songKey(track).takeUnless { it.startsWith("|") } ?: track.id
}

/** The artist's name for comparisons, whatever script it is in. */
internal fun artistIdentity(name: String): String =
    ArtistCredits.normalize(name).ifBlank { name.trim().lowercase() }

/** Every valid artist credit on the song, resilient to null fields from Gson. */
@Suppress("SENSELESS_COMPARISON")
internal fun Track.artistCredits(): List<ArtistCredit> {
    val valid = artists?.filter { it != null && it.name != null && it.name.isNotBlank() }
    if (!valid.isNullOrEmpty()) return valid
    val rawArtist = artist ?: return emptyList()
    return ArtistCredits.fromText(rawArtist).ifEmpty {
        rawArtist.trim().takeIf { it.isNotEmpty() }?.let { listOf(ArtistCredit(it)) }.orEmpty()
    }
}

/** Every artist credited on the song. */
internal fun Track.artistNames(): List<String> = artistCredits().map { it.displayName }

/**
 * The listening of each month, one small file per month (`listening_2026-12.json`) next to the
 * library, so the backup takes them too. [PlayStat] only has lifetime totals.
 *
 * Time is counted while music really plays, not from the songs' lengths: a skipped song weighs
 * only what was heard of it.
 */
class ListeningLog internal constructor(
    private val dir: File,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val now: () -> Long = { System.currentTimeMillis() },
    private val ticks: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private val gson = Gson()
    private val _current = MutableStateFlow<MonthListening?>(null)

    /** The month under way, as it fills up; null until something was listened in it. */
    val current: StateFlow<MonthListening?> = _current.asStateFlow()

    /** The months with something in them, newest first. */
    fun months(): List<String> = dir.list().orEmpty()
        .mapNotNull { FILE_NAME.matchEntire(it)?.groupValues?.get(1) }
        .distinct()
        .sortedDescending()

    // One at a time with [record]: a reader must not take a file being replaced for a broken one.
    @Synchronized
    fun load(month: String): MonthListening? =
        _current.value?.takeIf { it.month == month }
            ?: DurableJsonFile.read(fileOf(month)) { text -> gson.fromJson(text, MonthListening::class.java)?.takeIf { it.isWhole(month) } }

    /** Gson leaves null what the text lacks, whatever the types say: such a file counts as unreadable. */
    @Suppress("SENSELESS_COMPARISON")
    private fun MonthListening.isWhole(expected: String): Boolean =
        month == expected && days != null && songs != null && songs.all { it != null && it.track != null && it.track.id != null && it.track.title != null && it.track.artist != null && it.track.provider != null }

    /** Reads the month under way from disk. Call before [follow]. */
    internal fun open() {
        _current.value = load(monthAt(now()))
    }

    /** Follows [listening] until cancelled, adding what is heard. */
    internal suspend fun follow(listening: Flow<Listening>) {
        var sessionId: String? = null
        var sessionMs = 0L
        listening
            .distinctUntilChanged { a, b -> a.playing == b.playing && a.track?.id == b.track?.id }
            .collectLatest { (track, playing) ->
                if (track == null || !playing) return@collectLatest
                if (track.id != sessionId) {
                    sessionId = track.id
                    sessionMs = 0L
                }
                var mark = ticks()
                fun flush() {
                    val at = ticks()
                    // While the music plays elsewhere (Cast, Connect) Android can suspend LFly for
                    // hours: with the song still the same, no more than all of it was heard.
                    val heard = (at - mark).coerceAtMost(maxOf(track.durationMs, 2 * FLUSH_EVERY_MS))
                    mark = at
                    if (heard <= 0L) return
                    record(track, sessionMs, sessionMs + heard)
                    sessionMs += heard
                }
                try {
                    while (true) {
                        delay(FLUSH_EVERY_MS)
                        flush()
                    }
                } finally {
                    flush()
                }
            }
    }

    /** Adds the part of a session on [track] between [fromMs] and [toMs] of listening. */
    @Synchronized
    internal fun record(track: Track, fromMs: Long, toMs: Long) {
        val at = now()
        val month = monthAt(at)
        val day = Instant.ofEpochMilli(at).atZone(zone()).dayOfMonth
        val heard = toMs - fromMs
        val plays = playsFor(toMs, track.durationMs) - playsFor(fromMs, track.durationMs)
        val before = _current.value?.takeIf { it.month == month } ?: load(month) ?: MonthListening(month, at)
        val songs = before.songs.toMutableList()
        val index = songs.indexOfFirst { it.track.id == track.id }
        // Catalog stream addresses expire; a local song's is where its file is.
        val kept = if (track.provider.equals("Local", ignoreCase = true)) track else track.copy(streamUrl = null)
        if (index >= 0) {
            val old = songs[index]
            songs[index] = old.copy(track = kept, listenedMs = old.listenedMs + heard, plays = old.plays + plays)
        } else {
            songs += MonthSong(kept, heard, plays)
        }
        val after = before.copy(songs = songs, days = before.days + (day to (before.days[day] ?: 0L) + heard))
        _current.value = after
        try {
            dir.mkdirs()
            DurableJsonFile.write(fileOf(month), gson.toJson(after))
        } catch (e: Exception) {
            Log.e(TAG, "Unable to save the listening of $month", e)
        }
    }

    private fun monthAt(epochMs: Long): String = YearMonth.from(Instant.ofEpochMilli(epochMs).atZone(zone())).toString()

    private fun fileOf(month: String) = File(dir, "listening_$month.json")

    companion object {
        private const val TAG = "ListeningLog"
        private val FILE_NAME = Regex("listening_(\\d{4}-(?:0[1-9]|1[0-2]))\\.json(?:\\.bak)?")

        /** A long song is written down this often, so little is lost if Android ends the app. */
        private const val FLUSH_EVERY_MS = 60_000L

        @Volatile private var instance: ListeningLog? = null
        private var following: Job? = null

        fun getInstance(context: Context): ListeningLog = instance ?: synchronized(this) {
            instance ?: ListeningLog(context.applicationContext.filesDir).also { instance = it }
        }

        /** Starts following the player. Called once from Application.onCreate. */
        internal fun start(context: Context, listening: Flow<Listening>) = synchronized(this) {
            if (following != null) return@synchronized
            val log = getInstance(context)
            following = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1)).launch {
                log.open()
                log.follow(listening)
            }
        }
    }
}

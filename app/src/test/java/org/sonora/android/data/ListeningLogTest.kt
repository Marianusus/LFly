package org.sonora.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.sonora.android.api.Track
import java.io.File
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class ListeningLogTest {
    private lateinit var dir: File
    private var wall = at(2026, 12, 22)

    private fun at(y: Int, m: Int, d: Int) = LocalDateTime.of(y, m, d, 12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun track(id: String, title: String = "Song $id", artist: String = "Artist $id", ms: Long = 200_000L) =
        Track(id = "yt_$id", title = title, artist = artist, album = null, durationMs = ms, coverUrl = "http://c/$id", streamUrl = "http://expires")

    private fun log(ticks: () -> Long = { 0L }) = ListeningLog(dir, { ZoneOffset.UTC }, { wall }, ticks)

    @Before fun setUp() { dir = File.createTempFile("listening", "").apply { delete(); mkdir() } }
    @After fun tearDown() { dir.deleteRecursively() }

    @Test fun aSkippedSongIsNotAPlay() {
        assertEquals(0, playsFor(29_000, 200_000))
        assertEquals(1, playsFor(30_000, 200_000))
        assertEquals(1, playsFor(200_000, 200_000))
        assertEquals(2, playsFor(230_000, 200_000))
        assertEquals(1, playsFor(10_000, 20_000))
        assertEquals(1, playsFor(9_000_000, 0))
        assertEquals(0, playsFor(0, 0))
        assertEquals(0, playsFor(0, 1))
    }

    @Test fun countsOnlyWhilePlaying() = runTest {
        val log = log { currentTime }
        val state = MutableStateFlow(Listening(track("a"), true))
        val job = backgroundScope.launch { log.follow(state) }
        runCurrent()
        advanceTimeBy(20_000)
        state.value = Listening(track("a"), false)
        runCurrent()
        advanceTimeBy(500_000)
        assertEquals(20_000L, log.current.value!!.listenedMs)
        assertEquals(0, log.current.value!!.songs.single().plays)
        // Back from a pause it is still the same listening: 20 + 15 seconds make a play.
        state.value = Listening(track("a"), true)
        runCurrent()
        advanceTimeBy(15_000)
        state.value = Listening(track("b"), true)
        runCurrent()
        assertEquals(1, log.current.value!!.songs.single().plays)
        advanceTimeBy(100_000)
        job.cancel()
        runCurrent()
        val month = log.current.value!!
        assertEquals(135_000L, month.listenedMs)
        assertEquals(listOf(1, 1), month.songs.map { it.plays })
        assertNull(month.songs.first().track.streamUrl)
    }

    @Test fun eachMonthHasItsFileAndIsReadBack() {
        val first = log()
        first.record(track("a"), 0, 60_000)
        wall = at(2027, 1, 3)
        first.record(track("b"), 0, 90_000)
        val again = log()
        again.open()
        assertEquals(listOf("2027-01", "2026-12"), again.months())
        assertEquals("Song b", again.current.value!!.songs.single().track.title)
        val december = again.load("2026-12")!!
        assertEquals(60_000L, december.days[22])
        assertEquals(1, december.recap(zone = ZoneOffset.UTC)!!.songCount)
    }

    @Test fun aSuspendedPhoneDoesNotCountTheNight() = runTest {
        var skipped = 0L
        val log = log { currentTime + skipped }
        val state = MutableStateFlow(Listening(track("a"), true))
        backgroundScope.launch { log.follow(state) }
        runCurrent()
        advanceTimeBy(30_000)
        // Eight hours in which LFly did not run, the song on another device still the same.
        skipped = 8 * 3_600_000L
        state.value = Listening(track("a"), false)
        runCurrent()
        assertEquals(200_000L, log.current.value!!.listenedMs)
    }

    @Test fun aDamagedMonthStartsAgainInsteadOfCrashing() {
        for (text in listOf("{", "{}", "null", "{\"month\":\"2026-12\",\"since\":1,\"songs\":[{\"plays\":1}],\"days\":{}}")) {
            File(dir, "listening_2026-12.json").writeText(text)
            File(dir, "listening_2026-12.json.bak").delete()
            val log = log()
            log.open()
            assertNull(text, log.current.value)
            log.record(track("a"), 0, 40_000)
            assertEquals(text, 1, log().load("2026-12")!!.songs.size)
        }
    }

    @Test fun aClockMovedBackAddsToTheMonthsAlreadyThere() {
        val log = log()
        log.record(track("a"), 0, 60_000)
        wall = at(2027, 1, 3)
        log.record(track("b"), 0, 60_000)
        wall = at(2026, 12, 30)
        log.record(track("c"), 0, 60_000)
        wall = at(2027, 1, 4)
        log.record(track("d"), 0, 60_000)
        assertEquals(120_000L, log.load("2026-12")!!.listenedMs)
        assertEquals(120_000L, log.load("2027-01")!!.listenedMs)
    }

    @Test fun recapRanksSongsAndArtists() {
        val log = log()
        repeat(3) { log.record(track("a", artist = "Uno"), 0, 40_000) }
        // The same song from another source.
        log.record(track("a2", title = "Song a", artist = "Uno"), 0, 40_000)
        log.record(track("b", artist = "Due"), 0, 200_000)
        log.record(track("c", artist = "Tre"), 0, 5_000)
        val recap = log.current.value!!.recap(zone = ZoneOffset.UTC)!!
        assertEquals(YearMonth.of(2026, 12), recap.month)
        assertEquals(listOf("Song a", "Song b"), recap.topSongs.map { it.track.title })
        assertEquals(4, recap.topSongs.first().plays)
        assertEquals(listOf("Due", "Uno"), recap.topArtists.map { it.name })
        assertEquals(2, recap.songCount)
        assertEquals(6L, recap.minutes)
        assertEquals(22, recap.busiestDay)
        assertEquals(22, recap.countedFromDay)
    }

    @Test fun titlesInOtherScriptsStayApart() {
        val log = log()
        log.record(track("a", title = "Группа крови", artist = "Кино"), 0, 40_000)
        log.record(track("b", title = "Звезда", artist = "Кино"), 0, 40_000)
        val recap = log.current.value!!.recap(zone = ZoneOffset.UTC)!!
        assertEquals(2, recap.songCount)
        assertEquals(1, recap.artistCount)
    }

    @Test fun nothingHeardEnoughHasNoRecap() {
        val log = log()
        log.record(track("a"), 0, 5_000)
        assertNull(log.current.value!!.recap(zone = ZoneOffset.UTC))
    }
}

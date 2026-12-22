package org.sonora.android.alarm

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonora.android.api.Track
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random

class AlarmModelTest {
    private val rome = ZoneId.of("Europe/Rome")

    private fun at(text: String, zone: ZoneId = rome): ZonedDateTime = LocalDateTime.parse(text).atZone(zone)
    private fun ms(text: String, zone: ZoneId = rome) = at(text, zone).toInstant().toEpochMilli()
    private fun alarm(hour: Int, minute: Int = 0, vararg days: Int, id: String = "a") =
        Alarm(id = id, hour = hour, minute = minute, days = days.toSet())

    private fun track(id: String, url: String? = null) =
        Track(id = id, title = "T$id", artist = "A", album = null, durationMs = 1000, coverUrl = null, streamUrl = url)

    // 2026-12-22 is a Tuesday.

    @Test fun repeatsOnTheChosenDays() {
        assertEquals(at("2026-12-22T07:00"), nextRing(alarm(7, 0, 2), at("2026-12-22T06:59")))
        // Exactly at the time, and after it, it is next week's.
        assertEquals(at("2026-12-29T07:00"), nextRing(alarm(7, 0, 2), at("2026-12-22T07:00")))
        assertEquals(at("2026-12-28T07:00"), nextRing(alarm(7, 0, 1, 2), at("2026-12-22T07:01")))
        assertEquals(at("2027-01-01T07:00"), nextRing(alarm(7, 0, 5), at("2026-12-25T08:00")))
    }

    @Test fun withoutDaysItRingsOnce() {
        val today = alarm(7).dated(at("2026-12-22T06:00"))
        assertEquals("2026-12-22", today.onceDate)
        assertEquals("2026-12-23", alarm(7).dated(at("2026-12-22T07:00")).onceDate)
        assertEquals(at("2026-12-22T07:00"), nextRing(today, at("2026-12-22T06:00")))
        assertNull(nextRing(today, at("2026-12-22T07:00")))
        // Never turned on, or an unreadable date.
        assertNull(nextRing(alarm(7), at("2026-12-22T06:00")))
        assertNull(nextRing(alarm(7).copy(onceDate = "soon"), at("2026-12-22T06:00")))
    }

    @Test fun theSkippedHourMovesOn() {
        // Rome, 28 March 2027: 02:00 becomes 03:00.
        val next = nextRing(alarm(2, 30, 7), at("2027-03-27T12:00"))!!
        assertEquals(LocalDateTime.parse("2027-03-28T03:30"), next.toLocalDateTime())
        assertEquals(at("2027-04-04T02:30"), nextRing(alarm(2, 30, 7), next))
        assertEquals("2027-03-28", alarm(2, 30).dated(at("2027-03-28T01:00")).onceDate)
    }

    @Test fun theRepeatedHourRingsOnce() {
        // Rome, 25 October 2026: 03:00 becomes 02:00, 02:30 happens twice.
        val every = alarm(2, 30, 1, 2, 3, 4, 5, 6, 7)
        val first = nextRing(every, at("2026-10-24T12:00"))!!
        assertEquals(at("2026-10-25T02:30").withEarlierOffsetAtOverlap(), first)
        assertEquals(at("2026-10-26T02:30"), nextRing(every, first))
    }

    @Test fun keepsTheWallClockAcrossDaylightSaving() {
        val next = nextRing(alarm(7, 0, 7), at("2027-03-27T12:00"))!!
        assertEquals(LocalDateTime.parse("2027-03-28T07:00"), next.toLocalDateTime())
    }

    @Test fun aDayThatDoesNotExistIsSkipped() {
        // Samoa had no Friday 30 December 2011.
        val apia = ZoneId.of("Pacific/Apia")
        assertEquals(at("2012-01-06T07:00", apia), nextRing(alarm(7, 0, 5), at("2011-12-28T12:00", apia)))
        assertEquals("2011-12-31", alarm(7).dated(at("2011-12-29T08:00", apia)).onceDate)
    }

    @Test fun plansTheSoonestAndTurnsOffWhatPassed() {
        val book = AlarmBook()
            .with(alarm(9, 0, 3, id = "wed"), at("2026-12-22T06:00"))
            .with(alarm(7, 0, id = "once"), at("2026-12-22T06:00"))
        assertEquals(PlannedRing("once", ms("2026-12-22T07:00")), book.planned)

        // The phone was off at 7: hours later the one-time alarm is over, it does not move to tomorrow.
        val later = book.recovered(at("2026-12-22T12:00"))
        assertFalse(later.alarms.first { it.id == "once" }.enabled)
        assertEquals(PlannedRing("wed", ms("2026-12-23T09:00")), later.planned)
    }

    @Test fun aRingMissedMomentsAgoIsKept() {
        val book = AlarmBook().with(alarm(7), at("2026-12-22T06:00"))
        assertEquals(book, book.recovered(at("2026-12-22T07:02")))
        assertNull(book.recovered(at("2026-12-22T07:06")).planned)
        // Once it rang there is nothing to recover.
        assertNull(book.fired("a", at("2026-12-22T07:00")).recovered(at("2026-12-22T07:01")).planned)
    }

    @Test fun firingMovesOn() {
        val repeating = AlarmBook().with(alarm(7, 0, 2, 3), at("2026-12-22T06:00"))
        assertEquals(ms("2026-12-23T07:00"), repeating.fired("a", at("2026-12-22T07:00")).planned?.atMs)
        // A clock a second behind does not ring it twice.
        assertEquals(ms("2026-12-23T07:00"), repeating.fired("a", at("2026-12-22T06:59:59")).planned?.atMs)

        val once = AlarmBook().with(alarm(7), at("2026-12-22T06:00")).fired("a", at("2026-12-22T07:00"))
        assertFalse(once.alarms.single().enabled)
        assertNull(once.planned)
    }

    @Test fun snoozeRingsAgainEvenAfterAOneTimeAlarm() {
        val now = at("2026-12-22T07:00")
        val rung = AlarmBook().with(alarm(7), at("2026-12-22T06:00")).fired("a", now).snoozed("a", now)
        assertEquals(PlannedRing("a", ms("2026-12-22T07:09")), rung.planned)
        // Another alarm in between rings first and the snooze stays.
        val between = rung.with(alarm(7, 5, id = "b"), now)
        assertEquals("b", between.planned?.alarmId)
        assertEquals("a", between.fired("b", at("2026-12-22T07:05")).planned?.alarmId)
        // It ends when it rings, when the alarm is turned off, and when it is deleted.
        assertNull(rung.fired("a", at("2026-12-22T07:09")).planned)
        val daily = AlarmBook().with(alarm(7, 0, 2, 3), at("2026-12-22T06:00")).fired("a", now).snoozed("a", now)
        assertNull(daily.with(daily.alarms.single().copy(enabled = false), now).planned)
        assertNull(rung.without("a", now).planned)
    }

    @Test fun changingASnoozedOneTimeAlarmKeepsItsSnooze() {
        val now = at("2026-12-22T07:00")
        val rung = AlarmBook().with(alarm(7), at("2026-12-22T06:00")).fired("a", now).snoozed("a", now)
        // It turned itself off when it rang: choosing another song or volume must not cancel the snooze.
        val changed = rung.with(rung.alarms.single().copy(gentle = false), now)
        assertFalse(changed.alarms.single().enabled)
        assertEquals(PlannedRing("a", ms("2026-12-22T07:09")), changed.planned)
    }

    @Test fun followsTheTimeZone() {
        val book = AlarmBook().with(alarm(7, 0, 3), at("2026-12-22T20:00"))
        val london = ZoneId.of("Europe/London")
        val moved = book.recovered(at("2026-12-22T19:00", london))
        assertEquals(ms("2026-12-23T07:00", london), moved.planned?.atMs)
    }

    @Test fun survivesAnOldOrDamagedFile() {
        val gson = Gson()
        val book = AlarmBook().with(
            alarm(7, 15, 1).copy(sound = AlarmSound(AlarmSoundKind.SONG, track = track("x"))), at("2026-12-22T06:00")
        )
        assertEquals(book, gson.fromJson(gson.toJson(book), AlarmBook::class.java).repaired())

        val odd = gson.fromJson(
            """{"alarms":[{"id":"a","hour":8,"days":[0,3,9],"sound":{"kind":"RADIO"}},{"hour":7},{"id":"b","hour":31},null]}""",
            AlarmBook::class.java
        ).repaired()
        val only = odd.alarms.single()
        assertEquals(setOf(3), only.days)
        assertEquals(AlarmSoundKind.FAVORITES, only.sound.kind)
        assertTrue(only.enabled && only.gentle)
        assertEquals(emptyList<Alarm>(), gson.fromJson("""{"alarms":null}""", AlarmBook::class.java).repaired().alarms)
    }

    @Test fun queueStartsWithTheChosenSongAndGoesOn() {
        val favorites = listOf(track("1"), track("2", "https://expired"), track("3", "/music/3.mp3"))
        val song = alarmQueue(AlarmSound(AlarmSoundKind.SONG, track = track("2")), favorites, emptyList(), null, Random(1))
        assertEquals("2", song.first().id)
        assertEquals(setOf("1", "2", "3"), song.map { it.id }.toSet())
        assertEquals(3, song.size)

        val mixed = alarmQueue(AlarmSound(), favorites, emptyList(), null, Random(1))
        assertNull(mixed.first { it.id == "2" }.streamUrl)
        assertEquals("/music/3.mp3", mixed.first { it.id == "3" }.streamUrl)
    }

    @Test fun queueFallsBack() {
        val history = listOf(track("h"))
        val playlist = AlarmSound(AlarmSoundKind.PLAYLIST, playlistId = "p")
        assertEquals(listOf("b", "a"), alarmQueue(playlist, history, history, listOf(track("b"), track("a"))).map { it.id })
        assertEquals(listOf("h"), alarmQueue(playlist, emptyList(), history, null).map { it.id })
        assertEquals(emptyList<Track>(), alarmQueue(AlarmSound(), emptyList(), emptyList(), null))
    }

    @Test fun theToneTakesOverFromSilence() {
        assertFalse(needsTone(14_999, 0, false))
        assertTrue(needsTone(15_000, 0, false))
        assertFalse(needsTone(100_000, 90_000, false))
        // Music that stops halfway counts too, and so do headphones nobody answers.
        assertTrue(needsTone(105_000, 90_000, false))
        assertFalse(needsTone(59_000, 59_000, true))
        assertTrue(needsTone(60_000, 60_000, true))
    }

    @Test fun volumeRisesToFull() {
        assertEquals(0.1f, riseLevel(0, 60_000), 0.001f)
        assertEquals(0.55f, riseLevel(30_000, 60_000), 0.001f)
        assertEquals(1f, riseLevel(90_000, 60_000), 0f)
        assertEquals(1f, riseLevel(0, 0), 0f)
    }
}

package org.sonora.android.api

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/** How a song is searched across the sources, in virtual time and with no network. */
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("UNCHECKED_CAST")
class StreamSearchTest {

    /** A resolver whose sources do what the test says; [asked] lists every request, with its time. */
    private class Phone(private val test: TestScope) {
        val asked = mutableListOf<Pair<String, Long>>()
        val cancelled = mutableListOf<String>()

        var youTube: suspend () -> StreamSource? = { null }
        var monochrome: suspend () -> Result<StreamSource> = { noMatch() }
        var jioSaavn: suspend () -> Result<StreamSource> = { noMatch() }
        var invidious: suspend () -> Result<StreamSource> = { noMatch() }
        var cobalt: suspend () -> Result<StreamSource> = { noMatch() }
        var piped: suspend () -> Result<StreamSource> = { noMatch() }

        private val clock = { 1_000_000L + test.currentTime }
        val health = ApiHealthManager(scope = noHealthSweep(), clock = clock)

        private suspend fun <T> request(name: String, answer: suspend () -> T): T {
            asked += name to test.currentTime
            try {
                return answer()
            } catch (e: kotlinx.coroutines.CancellationException) {
                cancelled += name
                throw e
            }
        }

        val monochromeClient = object : MonochromeApiClient() {
            override suspend fun resolveStream(title: String, artist: String, preferredQuality: AudioQuality, durationMs: Long?, isrc: String?) =
                request("monochrome") { monochrome() }
        }

        val resolver = StreamResolver(
            apiHealthManager = health,
            monochromeApiClient = monochromeClient,
            jioSaavnFallbackClient = object : JioSaavnFallbackClient() {
                override suspend fun resolveStream(title: String, artist: String, preferredQuality: AudioQuality, durationMs: Long?) =
                    request("jiosaavn") { jioSaavn() }
            },
            cobaltAudioResolver = object : CobaltAudioResolver() {
                override suspend fun resolveStream(title: String, artist: String, preferredQuality: AudioQuality, durationMs: Long?) =
                    request("cobalt") { cobalt() }

                override suspend fun resolveByVideoId(videoId: String, preferredQuality: AudioQuality) =
                    request("cobalt") { cobalt() }
            },
            invidiousStreamResolver = object : InvidiousStreamResolver() {
                override suspend fun resolveStream(title: String, artist: String, preferredQuality: AudioQuality, durationMs: Long?) =
                    request("invidious") { invidious() }

                override suspend fun resolveByVideoId(videoId: String, preferredQuality: AudioQuality) =
                    request("invidious") { invidious() }
            },
            pipedInvidiousClient = object : PipedInvidiousClient() {
                override suspend fun searchAndResolve(title: String, artist: String, durationMs: Long?) =
                    request("piped") { piped() }
            },
            dispatcher = StandardTestDispatcher(test.testScheduler),
            clock = clock
        ).apply {
            youTubeMusicResolverOverride = { request("youtube") { youTube() } }
            youTubeSearchOverride = { _, _ -> emptyList() }
        }

        fun times(name: String) = asked.count { it.first == name }

        suspend fun play(number: Int, source: PlaybackSource = PlaybackSource.YOUTUBE_MUSIC) =
            resolver.resolveStream(song(number), source)

        /** The sources as the phone's log of 22 December shows them: YouTube refuses, nobody has the song. */
        fun asInTheLog() {
            youTube = { delay(1_650); null }
            monochrome = { delay(4_260); noMatch() }
            jioSaavn = { delay(5_620); noMatch() }
            invidious = { delay(900); refused() }
            cobalt = { delay(2_140); refused() }
            piped = { awaitCancellation() }
        }

        /** Monochrome finds every song on the first of its instances; those of [locked] refuse to serve it. */
        fun monochromeLockedOn(locked: (instance: String) -> Boolean) {
            youTube = { delay(1_000); stream("yt") }
            monochrome = {
                delay(1_900)
                Result.success(stream("mono").copy(url = monochromeClient.getInstances().first() + "/track/7"))
            }
            resolver.streamCheckOverride = { url ->
                val refused = "/track/" in url && locked(url.substringBefore("/track/"))
                if (refused) StreamResolver.StreamCheck.LOCKED else StreamResolver.StreamCheck.PLAYABLE
            }
        }

        /** How long each of [songs] takes to start. */
        suspend fun waits(songs: IntRange, source: PlaybackSource): List<Long> = songs.map {
            val start = test.currentTime
            assertNotNull(play(it, source))
            test.currentTime - start
        }

        /**
         * Every source on pause. The first song asked them all; the second and the third found
         * nothing left and asked Monochrome with JioSaavn, then Invidious with Cobalt: now Piped and
         * JioSaavn are the ones paused longest.
         */
        suspend fun pauseEverything() {
            youTube = { null }
            monochrome = { delay(400); Result.failure(MonochromeUnreachableException("down")) }
            jioSaavn = { delay(100); refused() }
            invidious = { delay(200); refused() }
            cobalt = { delay(300); refused() }
            piped = { delay(400); refused() }
            repeat(3) { play(900 + it) }
            asked.clear()
        }
    }

    private companion object {
        fun song(number: Int, id: String = "yt_" + "Song%07d".format(number)) = Track(
            id = id, title = "Song $number", artist = "Singer", album = "", durationMs = 200_000L,
            coverUrl = null, streamUrl = null, provider = if (id.startsWith("yt_")) "YouTube" else "Deezer"
        )

        fun noMatch(): Result<StreamSource> = Result.failure(NoMatchException("no match"))
        fun refused(): Result<StreamSource> = Result.failure(IOException("HTTP 403"))
        fun stream(name: String, bitrate: Int = 128) = StreamSource(
            url = "https://example.com/$name", format = "audio/mp4", quality = AudioQuality.HIGH, provider = name, bitrate = bitrate
        )
        fun found(name: String) = Result.success(stream(name))
    }

    // ---- the phone's log

    /**
     * The song that took 28 s to fail (18:16:56 to 18:17:24). The same delays, run on the code as it
     * was, took 28.2 s and 10 requests: YouTube 1.65 + Monochrome 4.26 + JioSaavn 5.62 + Invidious
     * 0.9 + 0.67, then again Monochrome 3.43 + JioSaavn 2.05, Cobalt 2.14, Invidious 1.43, Piped 6.
     */
    @Test
    fun `the log's song fails in under 12 seconds, and the next ones sooner`() = runTest {
        val phone = Phone(this).apply { asInTheLog() }

        assertNull(phone.play(1))
        assertEquals("before: 28_176", 1_650L + 4_260 + StreamResolver.TIER_TIMEOUT_MS, currentTime)
        assertEquals(listOf("youtube", "monochrome", "jiosaavn", "invidious", "cobalt", "piped"), phone.asked.map { it.first })

        // Invidious, Cobalt and Piped are now on pause: only JioSaavn is still worth asking.
        phone.jioSaavn = { delay(2_050); noMatch() }
        phone.asked.clear()
        val second = currentTime
        assertNull(phone.play(2))
        assertEquals(1_650L + 4_260 + 2_050, currentTime - second)
        assertEquals(listOf("youtube", "monochrome", "jiosaavn"), phone.asked.map { it.first })
    }

    /** Prefetch, tap and restart of one song: 54 s and 30 requests on the code as it was. */
    @Test
    fun `prefetch, tap and restart of the same song make one search`() = runTest {
        val phone = Phone(this).apply { asInTheLog() }

        val prefetch = async { phone.play(1) }
        delay(3_000)
        phone.resolver.onListenerRequest(song(1))
        val tap = async { phone.play(1) }
        delay(3_000)
        phone.resolver.onListenerRequest(song(1))
        val restart = async { phone.play(1) }

        assertEquals(listOf(null, null, null), awaitAll(prefetch, tap, restart))
        assertEquals(6, phone.asked.size)
        assertTrue("took ${currentTime}ms", currentTime <= StreamResolver.SEARCH_LIMIT_MS)
    }

    // ---- order and race

    @Test
    fun `the chosen order of the primary sources stays, and they win over the fallbacks`() = runTest {
        for ((source, order) in mapOf(
            PlaybackSource.YOUTUBE_MUSIC to listOf("youtube", "monochrome"),
            PlaybackSource.MONOCHROME to listOf("monochrome", "youtube")
        )) {
            val phone = Phone(this)
            phone.youTube = { delay(1_000); if (source == PlaybackSource.MONOCHROME) stream("yt") else null }
            phone.monochrome = { delay(1_000); if (source == PlaybackSource.YOUTUBE_MUSIC) found("mono") else noMatch() }
            val start = currentTime

            assertNotNull(phone.play(1, source))

            assertEquals(listOf(order[0] to start, order[1] to start + 1_000), phone.asked)
        }
    }

    @Test
    fun `fallbacks run together, the first stream wins and the losers are cancelled`() = runTest {
        val phone = Phone(this)
        phone.jioSaavn = { delay(500); noMatch() }
        phone.invidious = { delay(1_000); found("invidious") }
        phone.cobalt = { delay(5_000); found("cobalt") }
        phone.piped = { awaitCancellation() }

        assertEquals("invidious", phone.play(1)?.provider)

        assertEquals("nothing better is left to wait for", 1_000L, currentTime)
        runCurrent()
        assertEquals(setOf("cobalt", "piped"), phone.cancelled.toSet())
    }

    @Test
    fun `a better fallback still wins within the grace, and not after it`() = runTest {
        val phone = Phone(this)
        phone.invidious = { delay(500); found("invidious") }

        phone.jioSaavn = { delay(1_400); found("jiosaavn") }
        assertEquals("jiosaavn", phone.play(1)?.provider)
        assertEquals(1_400L, currentTime)

        phone.jioSaavn = { delay(5_000); found("jiosaavn") }
        val second = currentTime
        assertEquals("invidious", phone.play(2)?.provider)
        assertEquals(500 + StreamResolver.FALLBACK_GRACE_MS, currentTime - second)
    }

    @Test
    fun `a first result by name does not beat a source that checks the song`() = runTest {
        val phone = Phone(this)
        phone.piped = { delay(200); found("piped") }
        phone.jioSaavn = { delay(3_000); found("jiosaavn") }
        assertEquals("jiosaavn", phone.play(1)?.provider)

        phone.jioSaavn = { delay(3_000); noMatch() }
        val second = currentTime
        assertEquals("piped", phone.play(2)?.provider)
        assertEquals(3_000L, currentTime - second)
    }

    /** By name Invidious takes a video up to 20 s longer or shorter, JioSaavn 8: the surer one is waited for. */
    @Test
    fun `a looser match by name does not beat JioSaavn by being faster`() = runTest {
        val phone = Phone(this)
        phone.invidious = { delay(500); found("invidious") }
        phone.piped = { delay(100); found("piped") }
        phone.jioSaavn = { delay(2_500); found("jiosaavn") }
        assertEquals("jiosaavn", phone.resolver.resolveStream(song(1, id = "deezer_1"), PlaybackSource.AUTO)?.provider)

        phone.jioSaavn = { delay(2_500); noMatch() }
        assertEquals("invidious", phone.resolver.resolveStream(song(2, id = "deezer_2"), PlaybackSource.AUTO)?.provider)
    }

    @Test
    fun `a preview is never the answer`() = runTest {
        val phone = Phone(this)
        phone.jioSaavn = { Result.success(stream("preview").copy(url = "https://cdns-preview-d.dzcdn.net/stream/sample.mp3")) }

        assertNull(phone.play(1))
    }

    @Test
    fun `a search ends at its limit whatever hangs`() = runTest {
        val phone = Phone(this)
        phone.youTube = { awaitCancellation() }
        phone.monochrome = { awaitCancellation() }
        phone.jioSaavn = { awaitCancellation() }

        assertNull(phone.play(1))

        assertEquals(StreamResolver.SEARCH_LIMIT_MS, currentTime)
        assertEquals("the fallbacks had their chance", 1, phone.times("jiosaavn"))
    }

    // ---- pauses

    @Test
    fun `a source that refused is skipped until its pause ends, then one request tries it`() = runTest {
        val phone = Phone(this)
        phone.cobalt = { delay(300); refused() }
        phone.play(1)
        phone.play(2)
        assertEquals(1, phone.times("cobalt"))

        delay(StreamResolver.REFUSED_PAUSE_MS)
        (3..5).map { async { phone.play(it) } }.awaitAll()
        assertEquals("one of the three tries it", 2, phone.times("cobalt"))

        phone.cobalt = { found("cobalt") }
        delay(StreamResolver.REFUSED_PAUSE_MS)
        assertEquals("cobalt", phone.play(6)?.provider)
        assertEquals("cobalt", phone.play(7)?.provider)
    }

    @Test
    fun `a source that only lacks the song is not paused`() = runTest {
        val phone = Phone(this)
        phone.play(1)
        phone.play(2)
        listOf("monochrome", "jiosaavn", "invidious", "cobalt", "piped").forEach { assertEquals(it, 2, phone.times(it)) }
    }

    @Test
    fun `a cancelled try gives the turn back`() = runTest {
        val phone = Phone(this)
        phone.cobalt = { refused() }
        phone.play(1)
        delay(StreamResolver.REFUSED_PAUSE_MS)

        phone.cobalt = { awaitCancellation() }
        val left = launch { phone.play(2) }
        runCurrent()
        left.cancel()
        runCurrent()
        phone.cobalt = { found("cobalt") }

        assertEquals("cobalt", phone.play(3)?.provider)
    }

    @Test
    fun `with every source paused the two paused longest get one quick attempt, never YouTube`() = runTest {
        val phone = Phone(this).apply { pauseEverything() }
        phone.piped = { awaitCancellation() }
        phone.jioSaavn = { awaitCancellation() }
        val start = currentTime

        assertNull(phone.play(1))

        assertEquals(StreamResolver.BLACKOUT_THRESHOLD_MS, currentTime - start)
        assertEquals(setOf("piped", "jiosaavn"), phone.asked.map { it.first }.toSet())

        // Those two have just failed: the next song goes to the others, and one that is back is used again.
        phone.asked.clear()
        phone.invidious = { found("invidious") }
        assertEquals("invidious", phone.play(2)?.provider)
        assertEquals(setOf("monochrome", "invidious"), phone.asked.map { it.first }.toSet())
    }

    @Test
    fun `another network clears the pauses and the failures`() = runTest {
        val phone = Phone(this).apply { pauseEverything() }
        phone.play(1)
        phone.asked.clear()

        phone.resolver.onNetworkChanged()
        assertNull(phone.play(1))

        assertEquals(setOf("youtube", "monochrome", "jiosaavn", "invidious", "cobalt", "piped"), phone.asked.map { it.first }.toSet())
        assertEquals("YouTube gets one attempt, not three", 1, phone.times("youtube"))
        phone.play(2)
        assertEquals(1, phone.times("youtube"))
    }

    @Test
    fun `a failure on the network just left is not held against the new one`() = runTest {
        val phone = Phone(this)
        phone.cobalt = { delay(1_000); refused() }
        val search = async { phone.play(1) }
        delay(500)
        phone.resolver.onNetworkChanged()
        assertNull(search.await())

        phone.cobalt = { found("cobalt") }
        assertEquals("cobalt", phone.play(1)?.provider)
    }

    // ---- YouTube Music

    private fun youTubeStatus(phone: Phone) = phone.health.getEndpointHealth(YouTubeMusicClient.BASE_URL)!!.status

    @Test
    fun `YouTube gets one attempt after each pause, and each refusal makes the pause longer`() = runTest {
        val phone = Phone(this)
        var song = 0
        repeat(4) { phone.play(++song) }
        assertEquals("the third refusal opens the breaker", 3, phone.times("youtube"))
        assertEquals(HealthStatus.OFFLINE, youTubeStatus(phone))

        for (pause in listOf(60_000L, 120_000L, 240_000L, 300_000L, 300_000L)) {
            val before = phone.times("youtube")
            delay(pause - 1)
            phone.play(++song)
            assertEquals("still paused after ${pause - 1}ms", before, phone.times("youtube"))
            delay(1)
            listOf(++song, ++song).map { async { phone.play(it) } }.awaitAll()
            assertEquals("one attempt after $pause ms", before + 1, phone.times("youtube"))
        }

        phone.youTube = { stream("yt") }
        delay(300_000)
        assertNotNull(phone.play(++song))
        assertNotNull(phone.play(++song))
        assertEquals(HealthStatus.ONLINE, youTubeStatus(phone))
    }

    @Test
    fun `a home page that answers does not hide a player that refuses`() = runTest {
        val phone = Phone(this)
        repeat(3) { phone.play(it) }
        val endpoint = phone.health.getActiveEndpoint(EndpointType.YOUTUBE_MUSIC)!!

        phone.health.recordPing(endpoint, reachable = true, latencyMs = 80)

        val shown = phone.health.healthState.value.single { it.endpointUrl == endpoint.baseUrl }
        assertEquals(HealthStatus.OFFLINE, shown.status)
        assertEquals(80L, shown.latencyMs)
        assertEquals(3, shown.consecutiveFailures)
        phone.play(10)
        assertEquals("the breaker is still open", 3, phone.times("youtube"))
    }

    @Test
    fun `a ping that fails is undone by one that answers`() = runTest {
        val phone = Phone(this)
        val endpoint = phone.health.getActiveEndpoint(EndpointType.YOUTUBE_MUSIC)!!
        repeat(3) { phone.health.recordPing(endpoint, reachable = false, latencyMs = 3_500) }
        assertEquals(HealthStatus.OFFLINE, youTubeStatus(phone))

        phone.health.recordPing(endpoint, reachable = true, latencyMs = 80)
        assertEquals(HealthStatus.ONLINE, youTubeStatus(phone))
    }

    @Test
    fun `a paused YouTube is not searched for the song's id either`() = runTest {
        val phone = Phone(this)
        var searches = 0
        phone.resolver.youTubeSearchOverride = { _, _ -> searches++; emptyList() }
        repeat(3) { phone.play(it) }

        phone.resolver.resolveStream(song(20, id = "deezer_20"), PlaybackSource.YOUTUBE_MUSIC)

        assertEquals(0, searches)
    }

    // ---- sharing and memory

    @Test
    fun `cancelling one of two requests leaves the other its answer, cancelling both stops the search`() = runTest {
        val phone = Phone(this)
        val answer = CompletableDeferred<StreamSource?>()
        phone.youTube = { answer.await() }

        val first = async { phone.play(1) }
        val second = async { phone.play(1) }
        runCurrent()
        first.cancel()
        runCurrent()
        answer.complete(stream("yt"))
        assertEquals("https://example.com/yt", second.await()?.url)
        assertEquals(1, phone.times("youtube"))
        assertTrue(phone.cancelled.isEmpty())

        phone.youTube = { awaitCancellation() }
        val both = List(2) { async { phone.play(2) } }
        runCurrent()
        both.forEach { it.cancel() }
        runCurrent()
        assertEquals(listOf("youtube"), phone.cancelled)
    }

    @Test
    fun `the same song from another source is another search`() = runTest {
        val phone = Phone(this)
        phone.youTube = { delay(1_000); stream("yt") }
        listOf(PlaybackSource.YOUTUBE_MUSIC, PlaybackSource.AUTO).map { async { phone.play(1, it) } }.awaitAll()
        assertEquals(2, phone.times("youtube"))
    }

    @Test
    fun `a failed search is remembered for prefetch and retries, a tap repeats it after 5 seconds`() = runTest {
        val phone = Phone(this)
        phone.play(1)
        delay(3_000)
        phone.resolver.onListenerRequest(song(1))
        phone.play(1)
        assertEquals("a tap too soon", 1, phone.times("jiosaavn"))

        delay(2_000)
        phone.resolver.invalidateCache(song(1).id, song(1).title, song(1).artist)
        phone.play(1)
        assertEquals("a retry by itself", 1, phone.times("jiosaavn"))
        phone.resolver.onListenerRequest(song(1))
        phone.play(1)
        assertEquals("a tap", 2, phone.times("jiosaavn"))

        delay(StreamResolver.FAILURE_MEMORY_MS - 1)
        phone.play(1)
        assertEquals(2, phone.times("jiosaavn"))
        delay(1)
        phone.play(1)
        assertEquals("the memory has run out", 3, phone.times("jiosaavn"))
    }

    // ---- when things go wrong together

    @Test
    fun `a song asked while another tries the paused sources is not given up unasked`() = runTest {
        val phone = Phone(this).apply { pauseEverything() }
        val start = currentTime

        val ended = (1..3).map { number -> async { delay(number * 10L); phone.play(number); currentTime - start - number * 10L } }.awaitAll()

        assertTrue("given up at once: $ended", ended.all { it > 0 })
        assertEquals(setOf("monochrome", "jiosaavn", "invidious", "cobalt", "piped"), phone.asked.map { it.first }.toSet())
    }

    @Test
    fun `a song waits for the outcome when another is trying a source again`() = runTest {
        val phone = Phone(this)
        phone.jioSaavn = { delay(100); refused() }
        phone.play(1)
        delay(StreamResolver.REFUSED_PAUSE_MS)

        phone.jioSaavn = { delay(800); found("jiosaavn") }
        val both = listOf(async { phone.play(2) }, async { delay(100); phone.play(3) }).awaitAll()

        assertEquals(listOf("jiosaavn", "jiosaavn"), both.map { it?.provider })
    }

    /** The player stops after four songs in a row without a stream: a short blackout must not get there. */
    @Test
    fun `after a moment without connection the music does not stop while YouTube refuses`() = runTest {
        val phone = Phone(this)
        phone.monochrome = { delay(50); Result.failure(MonochromeUnreachableException("no connection")) }
        phone.jioSaavn = { delay(300); refused() }
        phone.invidious = { delay(100); refused() }
        phone.cobalt = { delay(100); refused() }
        phone.piped = { delay(100); refused() }
        assertNull(phone.play(1))

        phone.monochrome = { delay(400); noMatch() }
        phone.jioSaavn = { delay(400); found("jiosaavn") }
        assertTrue((2..3).any { phone.play(it) != null })
    }

    @Test
    fun `with only the fallbacks paused the song still gets a quick attempt`() = runTest {
        val phone = Phone(this)
        phone.jioSaavn = { delay(100); refused() }
        phone.invidious = { delay(200); refused() }
        phone.cobalt = { delay(300); refused() }
        phone.piped = { delay(400); refused() }
        assertNull(phone.play(1))

        phone.jioSaavn = { delay(400); found("jiosaavn") }
        assertEquals("Monochrome works but lacks the song", "jiosaavn", phone.play(2)?.provider)
    }

    @Test
    fun `a download that did not want lossless does not get it from the quick attempt`() = runTest {
        val phone = Phone(this).apply { pauseEverything() }
        phone.play(1) // now Monochrome and Invidious are the ones paused longest, then Cobalt
        phone.monochrome = { found("mono") }
        phone.cobalt = { found("cobalt") }

        assertEquals("cobalt", phone.resolver.resolveStreamForDownload(song(2), AudioQuality.HIGH)?.provider)
    }

    @Test
    fun `a stalled Monochrome stays paused when a search under way finds a song on it`() = runTest {
        val phone = Phone(this)
        phone.monochrome = { delay(1_000); found("mono") }
        val prefetch = async { phone.play(1, PlaybackSource.MONOCHROME) }
        delay(500)
        phone.resolver.pauseMonochrome("stalled")
        prefetch.await()

        phone.play(2, PlaybackSource.MONOCHROME)

        assertEquals(1, phone.times("monochrome"))
    }

    // ---- a Monochrome that finds songs and serves none

    /** Since its instances ask for a session every song waited for a search that could not help it. */
    @Test
    fun `a Monochrome that wants a session does not delay every song`() = runTest {
        for ((source, slow) in mapOf(PlaybackSource.AUTO to 1_900L, PlaybackSource.MONOCHROME to 2_900L)) {
            val phone = Phone(this).apply { monochromeLockedOn { true } }

            assertEquals("one song for each instance, then none", listOf(slow, slow, slow, 1_000L, 1_000L), phone.waits(1..5, source))
            assertEquals(3, phone.times("monochrome"))

            // It works again ten minutes later: the songs come from it as before.
            delay(StreamResolver.MONOCHROME_PAUSE_MS)
            phone.monochromeLockedOn { false }
            assertEquals("mono", phone.play(6, source)?.provider)
        }
    }

    @Test
    fun `an instance that serves its songs is used in place of the locked one`() = runTest {
        val phone = Phone(this)
        val locked = phone.health.getActiveMirrors(EndpointType.MONOCHROME).first()
        phone.monochromeLockedOn { it == locked }

        assertEquals("YouTube Music", phone.play(1, PlaybackSource.AUTO)?.provider)
        assertEquals(listOf("mono", "mono"), (2..3).map { phone.play(it, PlaybackSource.AUTO)?.provider })
    }

    @Test
    fun `a locked Monochrome is asked again on another network`() = runTest {
        val phone = Phone(this).apply { monochromeLockedOn { true } }
        phone.waits(1..4, PlaybackSource.AUTO)
        assertEquals(3, phone.times("monochrome"))

        phone.resolver.onNetworkChanged()
        phone.waits(5..5, PlaybackSource.AUTO)
        assertEquals(4, phone.times("monochrome"))
    }

    // ---- never more requests to YouTube than before

    /** Before, a request cancelled because Monochrome had won counted as a failure: 3, then silence. */
    @Test
    fun `YouTube requests cancelled by a faster Monochrome do not go on without end`() = runTest {
        val phone = Phone(this)
        phone.youTube = { delay(1_650); null }
        phone.monochrome = { delay(500); found("mono") }

        repeat(10) { phone.play(it, PlaybackSource.AUTO) }
        assertEquals(3, phone.times("youtube"))
        assertEquals("nothing was refused", HealthStatus.ONLINE, youTubeStatus(phone))

        delay(60_000)
        repeat(10) { phone.play(20 + it, PlaybackSource.AUTO) }
        assertEquals("one more after the pause, though cancelled", 4, phone.times("youtube"))

        phone.youTube = { delay(100); stream("yt") }
        phone.monochrome = { delay(500); noMatch() }
        delay(60_000)
        assertEquals("YouTube Music", phone.play(40, PlaybackSource.AUTO)?.provider)
    }

    @Test
    fun `a YouTube cut off by the limit after a long silence counts as silent`() = runTest {
        val phone = Phone(this)
        phone.youTube = { awaitCancellation() }
        phone.resolver.youTubeSearchOverride = { _, _ -> delay(500); listOf(song(1).copy(title = "Song 1")) }

        repeat(5) { phone.resolver.resolveStream(song(1, id = "deezer_$it"), PlaybackSource.YOUTUBE_MUSIC) }

        assertEquals(3, phone.times("youtube"))
        assertEquals(HealthStatus.OFFLINE, youTubeStatus(phone))
    }

    @Test
    fun `a home page that cannot be reached does not keep YouTube paused for ever`() = runTest {
        val phone = Phone(this)
        repeat(3) { phone.play(it) }
        val endpoint = phone.health.getActiveEndpoint(EndpointType.YOUTUBE_MUSIC)!!
        repeat(2) {
            delay(29_000)
            phone.health.recordPing(endpoint, reachable = false, latencyMs = 3_500)
        }
        delay(2_000)

        phone.play(10)
        assertEquals("one attempt after the 60 s", 4, phone.times("youtube"))
    }

    @Test
    fun `a YouTube failure on the network just left does not pause it on the new one`() = runTest {
        val phone = Phone(this)
        repeat(2) { phone.play(it) }
        phone.youTube = { delay(1_000); null }
        val search = async { phone.play(3) }
        delay(500)
        phone.resolver.onNetworkChanged()
        search.await()

        phone.youTube = { stream("yt") }
        assertEquals("YouTube Music", phone.play(4)?.provider)
    }

    /** On real threads, with songs left halfway and the network changing: nothing stays behind. */
    @Test
    fun `many searches at once leave nothing running and no source stuck`() {
        val busy = AtomicInteger()
        suspend fun answer(maxMs: Long): Result<StreamSource> {
            busy.incrementAndGet()
            try {
                delay(Random.nextLong(maxMs))
                return when (Random.nextInt(3)) { 0 -> refused(); 1 -> noMatch(); else -> found("any") }
            } finally {
                busy.decrementAndGet()
            }
        }
        val now = AtomicLong(1_000_000L)
        val health = ApiHealthManager(scope = noHealthSweep(), clock = { now.get() })
        val resolver = StreamResolver(
            apiHealthManager = health,
            monochromeApiClient = object : MonochromeApiClient() {
                override suspend fun resolveStream(title: String, artist: String, preferredQuality: AudioQuality, durationMs: Long?, isrc: String?) = answer(20)
            },
            jioSaavnFallbackClient = object : JioSaavnFallbackClient() {
                override suspend fun resolveStream(title: String, artist: String, preferredQuality: AudioQuality, durationMs: Long?) = answer(30)
            },
            cobaltAudioResolver = object : CobaltAudioResolver() {
                override suspend fun resolveByVideoId(videoId: String, preferredQuality: AudioQuality) = answer(30)
            },
            invidiousStreamResolver = object : InvidiousStreamResolver() {
                override suspend fun resolveByVideoId(videoId: String, preferredQuality: AudioQuality) = answer(30)
            },
            pipedInvidiousClient = object : PipedInvidiousClient() {
                override suspend fun searchAndResolve(title: String, artist: String, durationMs: Long?) = answer(30)
            },
            clock = { now.get() }
        ).apply { youTubeMusicResolverOverride = { answer(20).getOrNull() } }

        runBlocking(Dispatchers.Default) {
            repeat(600) { round ->
                launch {
                    delay(Random.nextLong(1_500))
                    now.addAndGet(5_000)
                    val search = async { resolver.resolveStream(song(round % 40), PlaybackSource.entries[round % PlaybackSource.entries.size]) }
                    if (round % 3 == 0) { delay(Random.nextLong(25)); search.cancel() } else search.await()
                    if (round % 50 == 0) resolver.onNetworkChanged()
                }
            }
        }

        fun field(name: String) = StreamResolver::class.java.getDeclaredField(name).apply { isAccessible = true }.get(resolver)
        val scope = field("searchScope") as CoroutineScope
        val end = System.currentTimeMillis() + 3_000
        while (scope.coroutineContext[Job]!!.children.any { it.isActive } && System.currentTimeMillis() < end) Thread.sleep(10)
        assertEquals("coroutines left", 0, scope.coroutineContext[Job]!!.children.count { it.isActive })
        assertEquals("requests left", 0, busy.get())
        assertTrue("searches left", (field("searches") as Map<*, *>).isEmpty())
        val sources = field("sourcePauses") as Pauses<EndpointType>
        assertEquals("turns never given back", emptyList<EndpointType>(), EndpointType.entries.filter { sources.isBeingTried(it) })
        now.addAndGet(StreamResolver.MONOCHROME_PAUSE_MS)
        assertTrue("YouTube may be asked", health.takeTurn(YouTubeMusicClient.BASE_URL))
    }

    // ---- downloads

    @Test
    fun `a download asks the fallbacks together and respects their pauses`() = runTest {
        val phone = Phone(this)
        phone.cobalt = { delay(500); refused() }
        phone.invidious = { delay(800); found("invidious") }
        phone.piped = { awaitCancellation() }

        assertEquals("invidious", phone.resolver.resolveStreamForDownload(song(1), AudioQuality.HIGH)?.provider)
        assertEquals(800L, currentTime)
        assertEquals("invidious", phone.resolver.resolveStreamForDownload(song(2), AudioQuality.HIGH)?.provider)
        assertEquals(1, phone.times("cobalt"))
        assertFalse(phone.asked.any { it.first == "youtube" || it.first == "monochrome" })
    }
}

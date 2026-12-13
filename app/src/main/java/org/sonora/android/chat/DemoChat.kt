package org.sonora.android.chat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.sonora.android.api.Track
import org.sonora.android.data.MusicRepository
import java.util.UUID

/**
 * Development builds only: a chat with made-up friends, to see the screens without an account.
 * `adb shell am broadcast -a org.sonora.android.debug.CHAT_DEMO --ez on true` (false to leave).
 * Nothing goes to the server; the songs are the ones already played on this phone.
 */
class DemoChat private constructor(private val songs: List<Track>) : ChatBackend {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var typingJob: Job? = null
    private val _threads = MutableStateFlow(seed(songs))
    override val threads: StateFlow<List<ChatThread>> = _threads.asStateFlow()
    override val myCode: StateFlow<String> = MutableStateFlow("K7M2-QX9P")
    override val connected: Boolean = true

    private val _profile = MutableStateFlow(
        LFlyProfile(
            "demo-me", "Alex", "alex.lfly", "🎧 indie, house e tutto ciò che fa ballare", null, "K7M2-QX9P",
            artists = listOf(TaggedArtist("UCdemo1", "Dua Lipa", null), TaggedArtist("UCdemo2", "The Weeknd", null)),
        )
    )
    val profile: StateFlow<LFlyProfile> = _profile.asStateFlow()

    val cards: Map<String, ProfileCard> = mapOf(
        "u-giulia" to ProfileCard(songs.shuffled().take(9), 4, 48, 37),
        "u-luca" to ProfileCard(songs.take(6), 3, 9, 11),
    )
    val profiles: Map<String, LFlyProfile> = _threads.value.associate { t ->
        val f = t.friend
        f.uid!! to LFlyProfile(
            f.uid, f.name, f.username.orEmpty(), if (f.name == "Giulia") "vivo di concerti ✨" else "", null, f.code,
            artists = if (f.name == "Giulia") listOf(TaggedArtist("UCdemo3", "Coldplay", null), TaggedArtist("UCdemo4", "Elodie", null)) else emptyList(),
        )
    } + mapOf(
        "u-anna" to LFlyProfile("u-anna", "Anna", "anna.b", "", null, ""),
        "u-paolo" to LFlyProfile("u-paolo", "Paolo", "paolo_92", "chitarra e caffè", null, ""),
    )
    val friendLists: Map<String, List<FriendEntry>> = mapOf(
        "u-giulia" to listOf(
            FriendEntry("demo-me", "Alex", "alex.lfly"),
            FriendEntry("u-anna", "Anna", "anna.b"),
            FriendEntry("u-paolo", "Paolo", "paolo_92"),
            FriendEntry("u-sara", "Sara", "sara.v"),
        ),
    )

    private val _myNote = MutableStateFlow<FriendNote?>(null)
    val myNote: StateFlow<FriendNote?> = _myNote.asStateFlow()

    internal fun setMyNote(note: FriendNote?) {
        _myNote.value = note
    }

    private val _myMoments = MutableStateFlow<List<Moment>?>(emptyList())
    val myMoments: StateFlow<List<Moment>?> = _myMoments.asStateFlow()

    /** Giulia's moments: the covers of songs stand in for photos. */
    val moments: Map<String, List<Moment>> = run {
        val now = System.currentTimeMillis()
        val captions = listOf("concerto stasera 🎤", "in macchina con questa a palla", "domenica lenta ☕", "")
        mapOf(
            "u-giulia" to songs.filter { it.artworkUrl != null }.distinctBy { it.artworkUrl }.take(4).mapIndexed { i, t ->
                Moment("gm$i", t.artworkUrl!!, t, captions[i % captions.size], now - (i * 26 + 2) * 3_600_000L)
            },
        )
    }

    internal fun addMoment(image: String, track: Track?, caption: String) {
        _myMoments.update { listOf(Moment(UUID.randomUUID().toString(), image, track, caption, System.currentTimeMillis())) + it.orEmpty() }
    }

    internal fun deleteMoment(id: String) {
        _myMoments.update { list -> list?.filterNot { it.id == id } }
    }

    internal fun saveProfile(name: String, username: String, bio: String, artists: List<TaggedArtist>, photo: PhotoChange) {
        _profile.update { p ->
            p.copy(
                name = name, username = username, bio = bio, artists = artists,
                photoUrl = when (photo) {
                    PhotoChange.Keep -> p.photoUrl
                    PhotoChange.Remove -> null
                    is PhotoChange.Set -> photo.dataUri
                },
                ownPhoto = when (photo) {
                    PhotoChange.Keep -> p.ownPhoto
                    PhotoChange.Remove -> false
                    is PhotoChange.Set -> true
                },
            )
        }
    }

    override fun setNickname(friendId: String, name: String) {
        _threads.update { list ->
            list.map { t ->
                if (t.friend.id != friendId) t
                else t.copy(friend = t.friend.copy(name = name.trim().ifEmpty { t.friend.ownName ?: t.friend.name }))
            }
        }
    }

    init {
        // Luca keeps typing.
        typingJob = scope.launch {
            while (true) {
                _threads.update { list -> list.map { if (it.friend.name == "Luca") it.copy(friendTypingAt = System.currentTimeMillis()) else it } }
                delay(3_000)
            }
        }
    }

    fun stop() {
        typingJob?.cancel()
    }

    override suspend fun addFriend(name: String, code: String): Result<ChatFriend> =
        Result.failure(IllegalArgumentException("demo"))

    override fun removeFriend(friendId: String) {
        _threads.update { list -> list.filterNot { it.friend.id == friendId } }
    }

    override fun send(
        friendId: String,
        text: String,
        track: Track?,
        replyTo: ChatReply?,
        image: String?,
        playlist: SharedPlaylist?,
        audio: String?,
        audioDurationMs: Long,
    ) {
        val words = text.trim()
        if (words.isEmpty() && track == null && image == null && playlist == null && audio == null) return
        val m = ChatMessage(
            id = UUID.randomUUID().toString(),
            friendId = friendId,
            fromMe = true,
            text = words,
            track = track,
            sentAt = System.currentTimeMillis(),
            delivery = ChatDelivery.SENT,
            replyTo = replyTo,
            image = image,
            playlist = playlist,
            audio = audio,
            audioDurationMs = if (audio != null) audioDurationMs else 0L,
        )
        _threads.update { list ->
            list.map { if (it.friend.id == friendId) it.copy(messages = it.messages + m) else it }.sortedByDescending { it.lastActivity }
        }
        // The friend answers a moment later, so the notifications can be seen without a second phone.
        scope.launch {
            delay(5_000)
            val answer = ChatMessage(UUID.randomUUID().toString(), friendId, false, if (replyTo?.id?.startsWith("note") == true) "ahah sì 😄" else "👀 dimmi tutto", null, System.currentTimeMillis(), ChatDelivery.SENT)
            _threads.update { list ->
                list.map { if (it.friend.id == friendId) it.copy(messages = it.messages + answer) else it }.sortedByDescending { it.lastActivity }
            }
            ChatHub.unread.value = _threads.value.count { it.unread }
        }
    }

    override fun markRead(friendId: String) {
        _threads.update { list -> list.map { if (it.friend.id == friendId) it.copy(myReadAt = System.currentTimeMillis()) else it } }
        ChatHub.unread.value = _threads.value.count { it.unread }
    }

    override fun toggleHeart(friendId: String, messageId: String) {
        val current = _threads.value.firstOrNull { it.friend.id == friendId }?.messages?.firstOrNull { it.id == messageId } ?: return
        setReaction(friendId, messageId, if (current.effectiveMyReaction == "❤️") null else "❤️")
    }

    override fun setReaction(friendId: String, messageId: String, emoji: String?) {
        val clean = emoji?.trim()?.takeIf { it.isNotEmpty() }
        _threads.update { list ->
            list.map { t ->
                if (t.friend.id != friendId) t
                else t.copy(messages = t.messages.map { m ->
                    if (m.id != messageId) m
                    else {
                        val next = if (clean != null && m.effectiveMyReaction == clean) null else clean
                        m.copy(myReaction = next, heartByMe = next == "❤️")
                    }
                })
            }
        }
    }

    override fun deleteMessage(friendId: String, messageId: String) {
        _threads.update { list ->
            list.map { t ->
                if (t.friend.id != friendId) t
                else t.copy(messages = t.messages.filterNot { it.id == messageId && it.fromMe })
            }
        }
    }

    companion object {
        private val _active = MutableStateFlow<DemoChat?>(null)
        val active: StateFlow<DemoChat?> = _active.asStateFlow()

        private var registered = false

        fun register(context: Context) {
            val app = context.applicationContext
            if (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0 || registered) return
            registered = true
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    _active.value?.stop()
                    _active.value = if (intent.getBooleanExtra("on", true)) {
                        val songs = MusicRepository.getInstance(app).topPlayedTracks(12)
                        DemoChat(songs).also { demo ->
                            ChatHub.unread.value = demo.threads.value.count { it.unread }
                            ChatNotifier.watch(app, demo.threads)
                        }
                    } else null
                    if (_active.value == null) ChatHub.watchOnline(app)
                }
            }
            val filter = IntentFilter("org.sonora.android.debug.CHAT_DEMO")
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            else @Suppress("UnspecifiedRegisterReceiverFlag") app.registerReceiver(receiver, filter)
        }

        private fun seed(songs: List<Track>): List<ChatThread> {
            val now = System.currentTimeMillis()
            val min = 60_000L
            val hour = 60 * min
            fun song(i: Int) = songs.getOrNull(i % songs.size.coerceAtLeast(1))
            fun friend(id: String, name: String, username: String) =
                ChatFriend("c-$id", name, "AAAA-${id.take(4).uppercase().padEnd(4, 'X')}", now - 30 * 24 * hour, uid = "u-$id", username = username, ownName = name)
            var n = 0
            fun m(f: String, mine: Boolean, text: String, at: Long, track: Track? = null, reply: ChatReply? = null, heartMe: Boolean = false, heartFriend: Boolean = false) =
                ChatMessage("m${n++}", "c-$f", mine, text, track, at, ChatDelivery.SENT, reply, heartMe, heartFriend)

            val giulia = friend("giulia", "Giulia", "giuli.music")
            val g = listOf(
                m("giulia", false, "ehi! hai sentito il nuovo album?", now - 26 * hour),
                m("giulia", true, "non ancora, com'è?", now - 26 * hour + 2 * min),
                m("giulia", false, "", now - 3 * hour, track = song(0)),
                m("giulia", false, "questa è pazzesca 🔥", now - 3 * hour + 20_000, heartMe = true),
                m("giulia", true, "la sto ascoltando ora", now - 2 * hour, reply = ChatReply("m3", "questa è pazzesca 🔥", false)),
                m("giulia", true, "ricambio con questa", now - 2 * hour + 30_000),
                m("giulia", true, "", now - 2 * hour + 40_000, track = song(1), heartFriend = true),
                m("giulia", false, "😍", now - 20 * min),
            )
            val luca = friend("luca", "Luca", "luca_beats")
            val l = listOf(
                m("luca", true, "stasera playlist per la festa?", now - 5 * hour),
                m("luca", false, "sì, ci penso io ai primi pezzi", now - 4 * min),
            )
            val sara = friend("sara", "Sara", "sara.v")
            val s = listOf(
                m("sara", false, "grazie per il consiglio!", now - 2 * 24 * hour),
                m("sara", true, "figurati, poi dimmi se ti piace", now - 50 * min),
            )
            val marco = friend("marco", "Marco", "marcodj")
            val k = listOf(
                m("marco", false, "", now - 9 * 24 * hour, track = song(2)),
            )
            return listOf(
                ChatThread(giulia, g, myReadAt = now - 30 * min, friendReadAt = now - 25 * min,
                    listening = song(3)?.let { NowListening(it, true, now - min) },
                    note = FriendNote("in loop da stamattina", song(6), now - 3 * hour),
                    presence = Presence(Presence.APP, now)),
                ChatThread(luca, l, myReadAt = now - 4 * hour, friendReadAt = now - 4 * hour, friendTypingAt = now,
                    listening = song(4)?.let { NowListening(it, false, now - 2 * hour) }),
                ChatThread(sara, s, myReadAt = now, friendReadAt = now - 10 * min,
                    note = FriendNote("chi viene al concerto sabato? 🎸", null, now - 40 * min, listOf(NoteTag("demo-me", "Alex"), NoteTag("u-giulia", "Giulia"))),
                    presence = Presence(Presence.AWAY, now - 15 * min)),
                ChatThread(marco, k, myReadAt = now, friendReadAt = now - 9 * 24 * hour,
                    listening = song(5)?.let { NowListening(it, true, now - 3 * min) },
                    presence = Presence(Presence.MUSIC, now)),
            ).sortedByDescending { it.lastActivity }
        }
    }
}

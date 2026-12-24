package org.sonora.android.chat

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.sonora.android.api.Track
import java.io.File
import java.security.SecureRandom
import java.util.UUID

/**
 * A friend to chat with. [code] is their LFly friend code, as they read it from their phone.
 * Online, [uid], [photoUrl] and [username] come from their profile; on this phone they stay null.
 */
data class ChatFriend(
    val id: String,
    val name: String,
    val code: String,
    val addedAt: Long,
    val uid: String? = null,
    val photoUrl: String? = null,
    val username: String? = null,
    /** The name the friend chose on their profile ([name] may be this listener's nickname). */
    val ownName: String? = null,
    /** Their LFly account no longer exists: what they wrote before is all there is. */
    val deleted: Boolean = false,
)

/** The message a reply answers, as the reply shows it. */
data class ChatReply(
    val id: String,
    val text: String,
    val fromMe: Boolean,
)

/** What a friend shares they are listening to: the song, and when they last played it. */
data class NowListening(
    val track: Track,
    val playing: Boolean,
    val at: Long,
)

/**
 * A note a listener leaves for their friends, as on Instagram: a few words, maybe the song they
 * are playing. It lasts [LIFE_MS] after [at], then it is gone.
 */
data class FriendNote(
    val text: String,
    val track: Track?,
    val at: Long,
    /** Friends tagged in the note. Nullable: Gson leaves a missing list at null. */
    val tags: List<NoteTag>? = null,
) {
    fun fresh(now: Long): Boolean = now - at in -LIFE_MS..LIFE_MS

    val tagged: List<NoteTag> get() = tags.orEmpty()

    fun tags(uid: String?): Boolean = uid != null && tagged.any { it.uid == uid }

    companion object {
        const val LIFE_MS = 24 * 60 * 60_000L
        const val MAX_CHARS = 60
        const val MAX_TAGS = 5
    }
}

/** A friend tagged in a note: their account and the name they go by, as the author saw it. */
data class NoteTag(val uid: String, val name: String)

/**
 * Whether a friend is around: LFly open on their phone ([APP]), playing music in the background
 * ([MUSIC]), or closed ([AWAY]) since [at]. A phone that stopped answering for [STALE_MS] counts
 * as away since its last word.
 */
data class Presence(val state: String, val at: Long) {
    fun online(now: Long): Boolean = state == APP && now - at < STALE_MS
    fun listening(now: Long): Boolean = state == MUSIC && now - at < STALE_MS

    companion object {
        const val APP = "app"
        const val MUSIC = "music"
        const val AWAY = "away"
        /** Two heartbeats missed. */
        const val STALE_MS = 5 * 60_000L
        /** How often an open LFly says it is still there. */
        const val BEAT_MS = 2 * 60_000L
    }
}

/** Where a message stands. Without a server every message waits on this phone. */
enum class ChatDelivery { WAITING, SENT, DELIVERED }

/** A message: words, a shared song, or both. */
data class ChatMessage(
    val id: String,
    val friendId: String,
    val fromMe: Boolean,
    val text: String,
    val track: Track? = null,
    val sentAt: Long,
    val delivery: ChatDelivery = ChatDelivery.WAITING,
    val replyTo: ChatReply? = null,
    // Plain booleans: Gson leaves a missing field at its JVM default, never at a Kotlin one.
    val heartByMe: Boolean = false,
    val heartByFriend: Boolean = false,
    /** A photo sent in the chat: a small JPEG as a data URI. */
    val image: String? = null,
    /** A playlist sent in the chat, with its songs. */
    val playlist: SharedPlaylist? = null,
    /** Emoji reaction chosen by this listener (null falls back to legacy [heartByMe]). */
    val myReaction: String? = null,
    /** Emoji reaction chosen by the friend (null falls back to legacy [heartByFriend]). */
    val friendReaction: String? = null,
    /** A short voice note sent in the chat: compact M4A/AAC audio as a data URI. */
    val audio: String? = null,
    /** Duration of [audio] in milliseconds. */
    val audioDurationMs: Long = 0L,
    /** Sent end-to-end encrypted (the server only saw ciphertext). */
    val encrypted: Boolean = false,
) {
    val effectiveMyReaction: String?
        get() = myReaction?.takeIf { it.isNotBlank() } ?: if (heartByMe) "❤️" else null

    val effectiveFriendReaction: String?
        get() = friendReaction?.takeIf { it.isNotBlank() } ?: if (heartByFriend) "❤️" else null

    val reactions: List<Pair<String, Int>>
        get() {
            val a = effectiveMyReaction
            val b = effectiveFriendReaction
            return when {
                a == null && b == null -> emptyList()
                a != null && b == null -> listOf(a to 1)
                a == null && b != null -> listOf(b to 1)
                a == b -> listOf(a!! to 2)
                else -> listOf(a!! to 1, b!! to 1)
            }
        }
}

/** A playlist as it travels in a message: its name, cover and songs (at most [MAX_TRACKS]). */
data class SharedPlaylist(val name: String, val cover: String?, val tracks: List<Track>) {
    /** The cover, or the first song's. */
    val shownCover: String? get() = cover?.takeIf { it.startsWith("http") } ?: tracks.firstNotNullOfOrNull { it.coverUrl?.takeIf { c -> c.startsWith("http") } }

    companion object {
        const val MAX_TRACKS = 200

        fun of(name: String, cover: String?, tracks: List<Track>) = SharedPlaylist(
            name = name.trim().upTo(100),
            cover = cover?.takeIf { it.startsWith("http") },
            // Only what a friend needs to find the songs again, not this phone's local files.
            tracks = tracks.take(MAX_TRACKS).map { it.copy(streamUrl = null) },
        )
    }
}

/**
 * One conversation, newest message last. [myReadAt] and [friendReadAt] are when each side last
 * looked at it, [friendTypingAt] when the friend last typed in it (0: never, or not known).
 */
data class ChatThread(
    val friend: ChatFriend,
    val messages: List<ChatMessage>,
    val myReadAt: Long = 0L,
    val friendReadAt: Long = 0L,
    val friendTypingAt: Long = 0L,
    val listening: NowListening? = null,
    val note: FriendNote? = null,
    val presence: Presence? = null,
) {
    /** The friend's note, while it lasts. */
    fun noteNow(now: Long): FriendNote? = note?.takeIf { it.fresh(now) }

    val lastActivity: Long get() = messages.lastOrNull()?.sentAt ?: friend.addedAt

    /** How many messages from the friend arrived after this listener last opened the conversation. */
    val unreadCount: Int get() = messages.count { !it.fromMe && it.sentAt > myReadAt }

    /** A message from the friend arrived after this listener last opened the conversation. */
    val unread: Boolean get() = unreadCount > 0

    /** The friend has seen this listener's last message (shown as "Seen" under it). */
    val lastSeen: ChatMessage?
        get() = messages.lastOrNull()?.takeIf { it.fromMe && it.delivery != ChatDelivery.WAITING && friendReadAt >= it.sentAt }

    /** The friend is typing right now: they typed in the last [TYPING_MS]. */
    fun typing(now: Long): Boolean = friendTypingAt > 0 && now - friendTypingAt in -TYPING_MS..TYPING_MS

    companion object {
        const val TYPING_MS = 7_000L
    }
}

/**
 * What the Chat tab needs from a chat service. Today only [LocalChatStore] exists: friends and
 * messages live on this phone and wait there. A server-backed implementation will send the
 * waiting messages and receive the friends' ones, with the same surface.
 */
interface ChatBackend {
    val threads: StateFlow<List<ChatThread>>
    /** This listener's friend code, to give to friends (empty while it is being made). */
    val myCode: StateFlow<String>
    /** False while no server is connected: the UI says that messages wait. */
    val connected: Boolean
    /** Adds the friend with [code]; online it fails when no LFly account has that code. */
    suspend fun addFriend(name: String, code: String): Result<ChatFriend>
    fun removeFriend(friendId: String)
    fun send(
        friendId: String,
        text: String,
        track: Track? = null,
        replyTo: ChatReply? = null,
        image: String? = null,
        playlist: SharedPlaylist? = null,
        audio: String? = null,
        audioDurationMs: Long = 0L,
    )

    /** This listener has seen the conversation up to now. */
    fun markRead(friendId: String) {}

    /** This listener is typing in the conversation (true), or stopped (false). */
    fun setTyping(friendId: String, typing: Boolean) {}

    /** Puts this listener's heart on [messageId], or takes it off. */
    fun toggleHeart(friendId: String, messageId: String)

    /** Sets or clears this listener's emoji reaction on [messageId] (tapping the same emoji clears it). */
    fun setReaction(friendId: String, messageId: String, emoji: String?) {
        if (emoji == null || emoji == "❤️") toggleHeart(friendId, messageId)
    }

    /** Deletes (unsends) one of this listener's own messages. */
    fun deleteMessage(friendId: String, messageId: String) {}

    /** The name this listener calls the friend by, in the list and the conversation. */
    fun setNickname(friendId: String, name: String) {}

    /** Waits until everything sent so far has arrived, however long that takes. */
    suspend fun settle() {}
}

/** Friends and messages kept in the app's private files (chat.json), until a server is chosen. */
class LocalChatStore private constructor(private val file: File) : ChatBackend {

    private data class Saved(
        val code: String = "",
        val friends: List<ChatFriend> = emptyList(),
        val messages: List<ChatMessage> = emptyList(),
    )

    private val gson = Gson()
    private var saved: Saved = load()
    private val _threads = MutableStateFlow(threadsOf(saved))

    override val threads: StateFlow<List<ChatThread>> = _threads.asStateFlow()
    override val connected: Boolean = false

    init {
        if (saved.code.isBlank()) commit(saved.copy(code = newFriendCode()))
    }

    private val _myCode = MutableStateFlow(saved.code)
    override val myCode: StateFlow<String> = _myCode.asStateFlow()

    /** Forgets friends and messages, and takes a new friend code (the account was deleted). */
    @Synchronized
    fun reset() {
        commit(Saved(code = newFriendCode()))
        _myCode.value = saved.code
    }

    override suspend fun addFriend(name: String, code: String): Result<ChatFriend> = Result.success(addLocal(name, code))

    /** Friends and their waiting messages, handed over once an account is signed in. */
    @Synchronized
    internal fun pending(): List<Pair<ChatFriend, List<ChatMessage>>> =
        saved.friends.map { f -> f to saved.messages.filter { it.friendId == f.id && it.fromMe } }

    /**
     * Hands friends and messages over to the server, each friend leaving this phone as soon as they
     * are there: one whose code nobody has stays, and must not send the others' messages again at
     * every start. [add] gives the friend on the server, or null when that failed.
     */
    internal suspend fun handOver(
        add: suspend (ChatFriend) -> ChatFriend?,
        send: suspend (chatId: String, waiting: List<ChatMessage>) -> Unit,
    ) {
        for ((friend, waiting) in pending()) {
            val there = add(friend) ?: continue
            send(there.id, waiting)
            removeFriend(friend.id)
        }
    }

    @Synchronized
    internal fun addLocal(name: String, code: String): ChatFriend {
        val normalized = normalizeFriendCode(code)
        saved.friends.firstOrNull { it.code == normalized && normalized.isNotEmpty() }?.let { return it }
        val friend = ChatFriend(UUID.randomUUID().toString(), name.trim(), normalized, System.currentTimeMillis())
        commit(saved.copy(friends = saved.friends + friend))
        return friend
    }

    @Synchronized
    override fun removeFriend(friendId: String) {
        commit(
            saved.copy(
                friends = saved.friends.filterNot { it.id == friendId },
                messages = saved.messages.filterNot { it.friendId == friendId },
            )
        )
    }

    @Synchronized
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
        if (saved.friends.none { it.id == friendId }) return
        val message = ChatMessage(
            id = UUID.randomUUID().toString(),
            friendId = friendId,
            fromMe = true,
            text = words,
            // Only what a friend needs to find the song again, not this phone's local file path.
            track = track?.copy(streamUrl = null),
            sentAt = System.currentTimeMillis(),
            replyTo = replyTo,
            image = image,
            playlist = playlist,
            audio = audio,
            audioDurationMs = if (audio != null) audioDurationMs.coerceAtLeast(0L) else 0L,
        )
        commit(saved.copy(messages = saved.messages + message))
    }

    @Synchronized
    override fun setNickname(friendId: String, name: String) {
        val clean = name.trim().takeIf { it.isNotEmpty() } ?: return
        commit(saved.copy(friends = saved.friends.map { if (it.id == friendId) it.copy(name = clean) else it }))
    }

    @Synchronized
    override fun toggleHeart(friendId: String, messageId: String) {
        val current = saved.messages.firstOrNull { it.id == messageId } ?: return
        val next = if (current.effectiveMyReaction == "❤️") null else "❤️"
        setReaction(friendId, messageId, next)
    }

    @Synchronized
    override fun setReaction(friendId: String, messageId: String, emoji: String?) {
        val clean = emoji?.trim()?.takeIf { it.isNotEmpty() }
        commit(
            saved.copy(
                messages = saved.messages.map { m ->
                    if (m.id != messageId) m
                    else {
                        val next = if (clean != null && m.effectiveMyReaction == clean) null else clean
                        m.copy(myReaction = next, heartByMe = next == "❤️")
                    }
                }
            )
        )
    }

    @Synchronized
    override fun deleteMessage(friendId: String, messageId: String) {
        commit(
            saved.copy(
                messages = saved.messages.filterNot { it.id == messageId && it.friendId == friendId && it.fromMe }
            )
        )
    }

    private fun commit(next: Saved) {
        saved = next
        _threads.value = threadsOf(next)
        runCatching {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(gson.toJson(next))
            tmp.renameTo(file)
        }
    }

    private fun load(): Saved = runCatching {
        if (!file.exists()) return Saved()
        gson.fromJson<Saved>(file.readText(), object : TypeToken<Saved>() {}.type) ?: Saved()
    }.getOrDefault(Saved())

    companion object {
        @Volatile
        private var instance: LocalChatStore? = null

        fun getInstance(context: Context): LocalChatStore =
            instance ?: synchronized(this) {
                instance ?: LocalChatStore(File(context.applicationContext.filesDir, "chat.json")).also { instance = it }
            }

        /** A test store at [file]. */
        internal fun at(file: File) = LocalChatStore(file)

        private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

        /** "K7M2-QX9P": eight characters without look-alikes (no 0/O, 1/I). */
        internal fun newFriendCode(random: SecureRandom = SecureRandom()): String {
            val chars = (1..8).map { CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)] }.joinToString("")
            return chars.take(4) + "-" + chars.drop(4)
        }

        /** What a typed code means: case, spaces and dashes do not matter. */
        internal fun normalizeFriendCode(code: String): String {
            val clean = code.uppercase().filter { it.isLetterOrDigit() }
            return if (clean.length == 8) clean.take(4) + "-" + clean.drop(4) else clean
        }

        private fun threadsOf(s: Saved): List<ChatThread> {
            val byFriend = s.messages.groupBy { it.friendId }
            return s.friends
                .map { ChatThread(it, byFriend[it.id].orEmpty().sortedBy { m -> m.sentAt }) }
                .sortedByDescending { it.lastActivity }
        }
    }
}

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

/** A friend to chat with. [code] is their LFly friend code, as they read it from their phone. */
data class ChatFriend(
    val id: String,
    val name: String,
    val code: String,
    val addedAt: Long,
)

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
)

/** One conversation, newest message last. */
data class ChatThread(val friend: ChatFriend, val messages: List<ChatMessage>) {
    val lastActivity: Long get() = messages.lastOrNull()?.sentAt ?: friend.addedAt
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
    fun send(friendId: String, text: String, track: Track? = null)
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

    override val myCode: StateFlow<String> = MutableStateFlow(saved.code)

    override suspend fun addFriend(name: String, code: String): Result<ChatFriend> = Result.success(addLocal(name, code))

    /** Friends and their waiting messages, handed over once an account is signed in. */
    @Synchronized
    fun pending(): List<Pair<ChatFriend, List<ChatMessage>>> =
        saved.friends.map { f -> f to saved.messages.filter { it.friendId == f.id && it.fromMe } }

    /** Forgets everything handed over to the server. */
    @Synchronized
    fun clearHandedOver() {
        commit(saved.copy(friends = emptyList(), messages = emptyList()))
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
    override fun send(friendId: String, text: String, track: Track?) {
        val words = text.trim()
        if (words.isEmpty() && track == null) return
        if (saved.friends.none { it.id == friendId }) return
        val message = ChatMessage(
            id = UUID.randomUUID().toString(),
            friendId = friendId,
            fromMe = true,
            text = words,
            // Only what a friend needs to find the song again, not this phone's local file path.
            track = track?.copy(streamUrl = null),
            sentAt = System.currentTimeMillis(),
        )
        commit(saved.copy(messages = saved.messages + message))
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

package org.sonora.android.chat

import android.content.Context
import android.util.Log
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.sonora.android.account.LFlyUser
import org.sonora.android.api.Track

/**
 * The friends chat on Firebase (Firestore), for a signed-in [me].
 *
 * users/{uid} {name, photo, code} · codes/{code} {uid} · chats/{uidA_uidB} {members, names, last}
 * · chats/{id}/messages/{auto} {from, text, track, sentAt}. The security rules (firebase/firestore.rules)
 * let only the two members read and write a conversation. Messages written offline wait in
 * Firestore's own cache and go out by themselves; until then they show as waiting.
 */
class FirestoreChatBackend(
    private val context: Context,
    private val me: LFlyUser,
) : ChatBackend {
    private val db = FirebaseFirestore.getInstance()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val hiddenPrefs = context.getSharedPreferences("lfly_chat", Context.MODE_PRIVATE)

    private val _threads = MutableStateFlow<List<ChatThread>>(emptyList())
    override val threads: StateFlow<List<ChatThread>> = _threads.asStateFlow()
    private val _myCode = MutableStateFlow("")
    override val myCode: StateFlow<String> = _myCode.asStateFlow()
    override val connected: Boolean = true

    private var chatsListener: ListenerRegistration? = null
    private val messageListeners = mutableMapOf<String, ListenerRegistration>()
    private val friends = mutableMapOf<String, ChatFriend>()
    private val messages = mutableMapOf<String, List<ChatMessage>>()

    fun start() {
        scope.launch {
            runCatching { ensureProfile() }.onFailure { Log.w(TAG, "profile: ${it.message}") }
            handOverLocal()
        }
        chatsListener = db.collection("chats")
            .whereArrayContains("members", me.uid)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w(TAG, "chats: ${error.message}")
                    return@addSnapshotListener
                }
                snapshot?.documents?.forEach { onChat(it) }
                publish()
            }
    }

    fun stop() {
        chatsListener?.remove()
        messageListeners.values.forEach { it.remove() }
        messageListeners.clear()
    }

    /** The profile and a friend code of our own, kept from the local one when it is still free. */
    private suspend fun ensureProfile() {
        val userRef = db.collection("users").document(me.uid)
        val existing = userRef.get().await().getString("code")
        if (!existing.isNullOrBlank()) {
            _myCode.value = existing
            userRef.set(mapOf("name" to me.name, "photo" to me.photoUrl), SetOptions.merge()).await()
            return
        }
        val wanted = LocalChatStore.getInstance(context).myCode.value
        var code = wanted.takeIf { it.isNotBlank() } ?: LocalChatStore.newFriendCode()
        repeat(5) {
            val codeRef = db.collection("codes").document(code)
            val taken = runCatching { codeRef.get().await().exists() }.getOrDefault(true)
            if (!taken) {
                codeRef.set(mapOf("uid" to me.uid)).await()
                userRef.set(mapOf("name" to me.name, "photo" to me.photoUrl, "code" to code), SetOptions.merge()).await()
                _myCode.value = code
                return
            }
            code = LocalChatStore.newFriendCode()
        }
        error("No free friend code")
    }

    /** Friends added and messages written before signing in go to the server, then leave the phone. */
    private suspend fun handOverLocal() {
        val local = LocalChatStore.getInstance(context)
        val pending = local.pending()
        if (pending.isEmpty()) return
        var all = true
        for ((friend, waiting) in pending) {
            val added = addFriend(friend.name, friend.code).getOrNull()
            if (added == null) {
                all = false
                continue
            }
            waiting.forEach { send(added.id, it.text, it.track) }
        }
        if (all) local.clearHandedOver()
    }

    override suspend fun addFriend(name: String, code: String): Result<ChatFriend> = runCatching {
        val normalized = LocalChatStore.normalizeFriendCode(code)
        val uid = db.collection("codes").document(normalized).get().await().getString("uid")
            ?: throw IllegalArgumentException("unknown code")
        require(uid != me.uid) { "own code" }
        val chatId = listOf(me.uid, uid).sorted().joinToString("_")
        val ref = db.collection("chats").document(chatId)
        val exists = runCatching { ref.get().await().exists() }.getOrDefault(false)
        if (!exists) {
            ref.set(
                mapOf(
                    "members" to listOf(me.uid, uid).sorted(),
                    "names" to mapOf(me.uid to me.name, uid to name.trim()),
                    "createdAt" to FieldValue.serverTimestamp(),
                )
            ).await()
        }
        unhide(chatId)
        ChatFriend(chatId, name.trim(), normalized, System.currentTimeMillis())
    }

    override fun removeFriend(friendId: String) {
        // The conversation stays on the server for the friend; here it is hidden.
        hiddenPrefs.edit().putStringSet(KEY_HIDDEN, hidden() + friendId).apply()
        publish()
    }

    override fun send(friendId: String, text: String, track: Track?) {
        val words = text.trim()
        if (words.isEmpty() && track == null) return
        val chat = db.collection("chats").document(friendId)
        val message = mutableMapOf<String, Any?>(
            "from" to me.uid,
            "text" to words.take(4000),
            "sentAt" to FieldValue.serverTimestamp(),
        )
        track?.let { message["track"] = trackToMap(it) }
        chat.collection("messages").add(message)
        chat.update("last", mapOf("text" to (words.ifBlank { "♪ " + (track?.title ?: "") }), "at" to FieldValue.serverTimestamp()))
    }

    private fun onChat(doc: DocumentSnapshot) {
        val id = doc.id
        @Suppress("UNCHECKED_CAST")
        val members = doc.get("members") as? List<String> ?: return
        val other = members.firstOrNull { it != me.uid } ?: return
        @Suppress("UNCHECKED_CAST")
        val names = doc.get("names") as? Map<String, String> ?: emptyMap()
        val created = doc.getTimestamp("createdAt")?.toDate()?.time ?: 0L
        friends[id] = ChatFriend(id, names[other] ?: "…", "", created)
        // The friend's own name and code, from their profile.
        db.collection("users").document(other).get().addOnSuccessListener { user ->
            val current = friends[id] ?: return@addOnSuccessListener
            friends[id] = current.copy(
                name = names[other]?.takeIf { it.isNotBlank() } ?: user.getString("name") ?: current.name,
                code = user.getString("code").orEmpty(),
            )
            publish()
        }
        if (id !in messageListeners) {
            messageListeners[id] = doc.reference.collection("messages")
                .orderBy("sentAt", Query.Direction.ASCENDING)
                .limitToLast(300)
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null) return@addSnapshotListener
                    messages[id] = snapshot.documents.mapNotNull { m -> toMessage(id, m) }
                    publish()
                }
        }
    }

    private fun toMessage(chatId: String, doc: DocumentSnapshot): ChatMessage? {
        val from = doc.getString("from") ?: return null
        val pending = doc.metadata.hasPendingWrites()
        @Suppress("UNCHECKED_CAST")
        val track = (doc.get("track") as? Map<String, Any?>)?.let { mapToTrack(it) }
        return ChatMessage(
            id = doc.id,
            friendId = chatId,
            fromMe = from == me.uid,
            text = doc.getString("text").orEmpty(),
            track = track,
            sentAt = doc.getTimestamp("sentAt")?.toDate()?.time ?: System.currentTimeMillis(),
            delivery = if (pending) ChatDelivery.WAITING else ChatDelivery.SENT,
        )
    }

    private fun publish() {
        val hidden = hidden()
        _threads.value = friends.values
            .filter { it.id !in hidden }
            .map { ChatThread(it, messages[it.id].orEmpty()) }
            .sortedByDescending { it.lastActivity }
    }

    private fun hidden(): Set<String> = hiddenPrefs.getStringSet(KEY_HIDDEN, emptySet()).orEmpty()

    private fun unhide(id: String) {
        val now = hidden()
        if (id in now) hiddenPrefs.edit().putStringSet(KEY_HIDDEN, now - id).apply()
    }

    companion object {
        private const val TAG = "FirestoreChat"
        private const val KEY_HIDDEN = "hidden_chats"

        /** Only what a friend needs to find the song: never a local file path. */
        internal fun trackToMap(t: Track): Map<String, Any?> = mapOf(
            "id" to t.id,
            "title" to t.title,
            "artist" to t.artist,
            "album" to t.album,
            "durationMs" to t.durationMs,
            "coverUrl" to t.coverUrl?.takeIf { it.startsWith("http") },
            "provider" to t.provider,
            "artistId" to t.artistId,
            "isVideo" to t.isVideo,
        )

        internal fun mapToTrack(m: Map<String, Any?>): Track? {
            val id = m["id"] as? String ?: return null
            return Track(
                id = id,
                title = m["title"] as? String ?: return null,
                artist = m["artist"] as? String ?: "",
                album = m["album"] as? String,
                durationMs = (m["durationMs"] as? Number)?.toLong() ?: 0L,
                coverUrl = m["coverUrl"] as? String,
                provider = m["provider"] as? String ?: "YouTube",
                artistId = m["artistId"] as? String,
                isVideo = m["isVideo"] as? Boolean ?: false,
            )
        }
    }
}

/** The chat the UI talks to: on the server when signed in to LFly, on this phone otherwise. */
object ChatHub {
    private var online: FirestoreChatBackend? = null
    private var onlineUid: String? = null

    fun backend(context: Context, user: LFlyUser?): ChatBackend {
        val app = context.applicationContext
        if (user == null) {
            online?.stop()
            online = null
            onlineUid = null
            return LocalChatStore.getInstance(app)
        }
        if (onlineUid != user.uid) {
            online?.stop()
            online = FirestoreChatBackend(app, user).also { it.start() }
            onlineUid = user.uid
        }
        return online!!
    }
}

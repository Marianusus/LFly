package org.sonora.android.chat

import android.content.Context
import android.util.Log
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
 * users/{uid} {name, photo, code, username, bio} · users/{uid}/shared/{now|card} (friends only)
 * · codes/{code} {uid} · usernames/{name} {uid}
 * · chats/{uidA_uidB} {members, names, last, read.{uid}, typing.{uid}}
 * · chats/{id}/messages/{auto} {from, text, track, sentAt, replyTo, hearts}.
 * The security rules (firebase/firestore.rules) let only the two members read and write a
 * conversation. Messages written offline wait in Firestore's own cache and go out by themselves;
 * until then they show as waiting.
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

    val uid: String get() = me.uid

    private var chatsListener: ListenerRegistration? = null
    private val chatListeners = mutableMapOf<String, MutableList<ListenerRegistration>>()

    /** Per conversation: the chat document's own fields, the friend's profile, what they play. */
    private data class ChatDoc(
        val other: String,
        val nickname: String?,
        val createdAt: Long,
        val myReadAt: Long,
        val friendReadAt: Long,
        val friendTypingAt: Long,
    )

    private val chats = mutableMapOf<String, ChatDoc>()
    private val profiles = mutableMapOf<String, DocumentSnapshot>()
    private val listening = mutableMapOf<String, NowListening?>()
    private val notes = mutableMapOf<String, FriendNote?>()
    private val presences = mutableMapOf<String, Presence?>()
    private val messages = mutableMapOf<String, List<ChatMessage>>()

    /** When this listener last said they are typing, per conversation (for throttling). */
    private val typingSent = mutableMapOf<String, Long>()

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
        chatListeners.values.flatten().forEach { it.remove() }
        chatListeners.clear()
        scope.cancel()
    }

    /**
     * The profile and a friend code of our own, kept from the local one when it is still free.
     * The name is Google's only the first time: after that it is the one the listener chose.
     */
    private suspend fun ensureProfile() {
        val userRef = db.collection("users").document(me.uid)
        val privateMetaRef = userRef.collection("private").document("meta")
        val doc = userRef.get().await()
        val privateDoc = runCatching { privateMetaRef.get().await() }.getOrNull()
        val existingPrivate = privateDoc?.getString("code")
        val legacyPublic = doc.getString("code")
        val existing = existingPrivate?.takeIf { it.isNotBlank() } ?: legacyPublic?.takeIf { it.isNotBlank() }
        val base = buildMap<String, Any?> {
            put("photo", me.photoUrl)
            if (doc.getString("name").isNullOrBlank()) put("name", me.name.take(60))
            if (legacyPublic != null) put("code", FieldValue.delete())
        }
        if (!existing.isNullOrBlank()) {
            _myCode.value = existing
            if (existingPrivate.isNullOrBlank()) {
                privateMetaRef.set(mapOf("code" to existing), SetOptions.merge()).await()
            }
            userRef.set(base, SetOptions.merge()).await()
            return
        }
        val wanted = LocalChatStore.getInstance(context).myCode.value
        var code = wanted.takeIf { it.isNotBlank() } ?: LocalChatStore.newFriendCode()
        repeat(5) {
            val codeRef = db.collection("codes").document(code)
            val taken = runCatching { codeRef.get().await().exists() }.getOrDefault(true)
            if (!taken) {
                codeRef.set(mapOf("uid" to me.uid)).await()
                privateMetaRef.set(mapOf("code" to code), SetOptions.merge()).await()
                userRef.set(base, SetOptions.merge()).await()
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
            waiting.forEach { send(added.id, it.text, it.track, it.replyTo, it.image, it.playlist, it.audio, it.audioDurationMs) }
        }
        if (all) local.clearHandedOver()
    }

    override suspend fun addFriend(name: String, code: String): Result<ChatFriend> = runCatching {
        val normalized = LocalChatStore.normalizeFriendCode(code)
        val uid = db.collection("codes").document(normalized).get().await().getString("uid")
            ?: throw IllegalArgumentException("unknown code")
        require(uid != me.uid) { "own code" }
        val chatId = chatIdWith(me.uid, uid)
        val ref = db.collection("chats").document(chatId)
        val exists = runCatching { ref.get().await().exists() }.getOrDefault(false)
        if (!exists) {
            ref.set(
                mapOf(
                    "members" to listOf(me.uid, uid).sorted(),
                    "names" to mapOf(me.uid to me.name.take(60), uid to name.trim().take(40)),
                    "inviteCode" to normalized,
                    "createdAt" to FieldValue.serverTimestamp(),
                )
            ).await()
        }
        unhide(chatId)
        ChatFriend(chatId, name.trim(), normalized, System.currentTimeMillis(), uid = uid)
    }

    override fun removeFriend(friendId: String) {
        // The conversation stays on the server for the friend; here it is hidden.
        hiddenPrefs.edit().putStringSet(KEY_HIDDEN, hidden() + friendId).apply()
        publish()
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
        val chat = db.collection("chats").document(friendId)
        val message = mutableMapOf<String, Any?>(
            "from" to me.uid,
            "text" to words.take(4000),
            "sentAt" to FieldValue.serverTimestamp(),
        )
        track?.let { message["track"] = trackToMap(it) }
        image?.takeIf { it.startsWith("data:image/") }?.let { message["image"] = it }
        playlist?.let { message["playlist"] = playlistToMap(it) }
        audio?.takeIf { it.startsWith("data:audio/") }?.let {
            message["audio"] = it
            message["audioMs"] = audioDurationMs.coerceIn(0L, 60_000L)
        }
        replyTo?.let { r ->
            val other = chats[friendId]?.other.orEmpty()
            message["replyTo"] = mapOf("id" to r.id, "text" to r.text.take(200), "from" to if (r.fromMe) me.uid else other)
        }
        chat.collection("messages").add(message)
        val updates = mutableMapOf<FieldPath, Any>(
            FieldPath.of("last") to mapOf("text" to (words.ifBlank {
                when {
                    audio != null -> "🎤"
                    image != null -> "📷"
                    playlist != null -> "🎵 " + playlist.name
                    else -> "♪ " + (track?.title ?: "")
                }
            }), "at" to FieldValue.serverTimestamp()),
        )
        // Sending is reading too, and ends the typing.
        updates[FieldPath.of("read", me.uid)] = FieldValue.serverTimestamp()
        if (typingSent.remove(friendId) != null) updates[FieldPath.of("typing", me.uid)] = FieldValue.delete()
        updateChat(friendId, updates)
    }

    override fun markRead(friendId: String) {
        val thread = _threads.value.firstOrNull { it.friend.id == friendId } ?: return
        if (!thread.unread) return
        updateChat(friendId, mapOf(FieldPath.of("read", me.uid) to FieldValue.serverTimestamp()))
    }

    override fun setTyping(friendId: String, typing: Boolean) {
        val now = System.currentTimeMillis()
        if (typing) {
            val last = typingSent[friendId] ?: 0L
            if (now - last < TYPING_EVERY_MS) return
            typingSent[friendId] = now
            updateChat(friendId, mapOf(FieldPath.of("typing", me.uid) to FieldValue.serverTimestamp()))
        } else if (typingSent.remove(friendId) != null) {
            updateChat(friendId, mapOf(FieldPath.of("typing", me.uid) to FieldValue.delete()))
        }
    }

    override fun setNickname(friendId: String, name: String) {
        val other = chats[friendId]?.other ?: return
        val clean = name.trim().take(40)
        // Empty: back to the name the friend chose.
        updateChat(friendId, mapOf(FieldPath.of("names", other) to clean))
    }

    override fun toggleHeart(friendId: String, messageId: String) {
        val message = messages[friendId]?.firstOrNull { it.id == messageId } ?: return
        val next = if (message.effectiveMyReaction == "❤️") null else "❤️"
        setReaction(friendId, messageId, next)
    }

    override fun setReaction(friendId: String, messageId: String, emoji: String?) {
        val message = messages[friendId]?.firstOrNull { it.id == messageId } ?: return
        val clean = emoji?.trim()?.take(16)?.takeIf { it.isNotEmpty() }
        val next = if (clean != null && message.effectiveMyReaction == clean) null else clean
        val ref = db.collection("chats").document(friendId).collection("messages").document(messageId)
        // Keep legacy `hearts` array in sync for ❤️ so older clients and pre-migration rules stay compatible.
        val heartOp = if (next == "❤️") FieldValue.arrayUnion(me.uid) else FieldValue.arrayRemove(me.uid)
        val reactionOp: Any = next ?: FieldValue.delete()
        if ((next == "❤️" || next == null) && message.myReaction == null) {
            // Legacy heart-only path works even before deploying the extended reactions rule.
            ref.update("hearts", heartOp)
                .addOnFailureListener { Log.w(TAG, "heart: ${it.message}") }
        } else {
            ref.update(FieldPath.of("hearts"), heartOp, FieldPath.of("reactions", me.uid), reactionOp)
                .addOnFailureListener { err ->
                    Log.w(TAG, "reaction: ${err.message}")
                    if (next == "❤️" || next == null) {
                        ref.update("hearts", heartOp)
                            .addOnFailureListener { Log.w(TAG, "heart fallback: ${it.message}") }
                    }
                }
        }
    }

    override fun deleteMessage(friendId: String, messageId: String) {
        val list = messages[friendId] ?: return
        val message = list.firstOrNull { it.id == messageId } ?: return
        if (!message.fromMe) return
        val ref = db.collection("chats").document(friendId).collection("messages").document(messageId)
        ref.delete().addOnFailureListener { Log.w(TAG, "deleteMessage: ${it.message}") }
    }

    private fun updateChat(chatId: String, fields: Map<FieldPath, Any>) {
        val list = fields.entries.toList().ifEmpty { return }
        val rest = list.drop(1).flatMap { listOf(it.key, it.value) }.toTypedArray()
        db.collection("chats").document(chatId)
            .update(list[0].key, list[0].value, *rest)
            .addOnFailureListener { Log.w(TAG, "chat update: ${it.message}") }
    }

    private fun onChat(doc: DocumentSnapshot) {
        val id = doc.id
        @Suppress("UNCHECKED_CAST")
        val members = doc.get("members") as? List<String> ?: return
        val other = members.firstOrNull { it != me.uid } ?: return
        @Suppress("UNCHECKED_CAST")
        val names = doc.get("names") as? Map<String, String> ?: emptyMap()
        chats[id] = ChatDoc(
            other = other,
            nickname = names[other]?.takeIf { it.isNotBlank() },
            createdAt = doc.getTimestamp("createdAt")?.toDate()?.time ?: 0L,
            myReadAt = doc.millis(FieldPath.of("read", me.uid)),
            friendReadAt = doc.millis(FieldPath.of("read", other)),
            friendTypingAt = doc.millis(FieldPath.of("typing", other)),
        )
        if (id in chatListeners) return
        val listeners = mutableListOf<ListenerRegistration>()
        chatListeners[id] = listeners
        // The friend's own name, photo and @username, as they change them.
        listeners += db.collection("users").document(other).addSnapshotListener { user, _ ->
            if (user != null) {
                profiles[other] = user
                publish()
            }
        }
        // What the friend is listening to, when they share it (refused, or absent, otherwise).
        listeners += db.collection("users").document(other).collection("shared").document("now")
            .addSnapshotListener { now, error ->
                listening[other] = if (error != null) null else now?.let { toListening(it) }
                publish()
            }
        // Whether they are online, or listening in the background (when they show it).
        listeners += db.collection("users").document(other).collection("shared").document("presence")
            .addSnapshotListener { p, error ->
                presences[other] = if (error != null) null else p?.takeIf { it.exists() }?.let {
                    Presence(it.getString("state") ?: Presence.AWAY, it.millis(FieldPath.of("at")))
                }
                publish()
            }
        // Their note, while it lasts (refused, or absent, otherwise).
        listeners += db.collection("users").document(other).collection("shared").document("note")
            .addSnapshotListener { note, error ->
                notes[other] = if (error != null) null else note?.let { toNote(it) }
                publish()
            }
        listeners += doc.reference.collection("messages")
            .orderBy("sentAt", Query.Direction.ASCENDING)
            .limitToLast(300)
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) return@addSnapshotListener
                messages[id] = snapshot.documents.mapNotNull { m -> toMessage(id, other, m) }
                publish()
            }
    }

    private fun toMessage(chatId: String, other: String, doc: DocumentSnapshot): ChatMessage? {
        val from = doc.getString("from") ?: return null
        val pending = doc.metadata.hasPendingWrites()
        @Suppress("UNCHECKED_CAST")
        val track = (doc.get("track") as? Map<String, Any?>)?.let { mapToTrack(it) }
        @Suppress("UNCHECKED_CAST")
        val reply = (doc.get("replyTo") as? Map<String, Any?>)?.let { r ->
            val rid = r["id"] as? String ?: return@let null
            ChatReply(rid, r["text"] as? String ?: "", fromMe = r["from"] == me.uid)
        }
        @Suppress("UNCHECKED_CAST")
        val hearts = doc.get("hearts") as? List<String> ?: emptyList()
        @Suppress("UNCHECKED_CAST")
        val reactions = doc.get("reactions") as? Map<String, Any?> ?: emptyMap()
        val myReaction = (reactions[me.uid] as? String)?.takeIf { it.isNotBlank() }
        val friendReaction = (reactions[other] as? String)?.takeIf { it.isNotBlank() }
        return ChatMessage(
            id = doc.id,
            friendId = chatId,
            fromMe = from == me.uid,
            text = doc.getString("text").orEmpty(),
            track = track,
            sentAt = doc.millis(FieldPath.of("sentAt")).takeIf { it > 0 } ?: System.currentTimeMillis(),
            delivery = if (pending) ChatDelivery.WAITING else ChatDelivery.SENT,
            replyTo = reply,
            heartByMe = me.uid in hearts,
            heartByFriend = other in hearts,
            image = doc.getString("image")?.takeIf { it.startsWith("data:image/") },
            playlist = (doc.get("playlist") as? Map<String, Any?>)?.let { mapToPlaylist(it) },
            myReaction = myReaction,
            friendReaction = friendReaction,
            audio = doc.getString("audio")?.takeIf { it.startsWith("data:audio/") },
            audioDurationMs = doc.getLong("audioMs")?.coerceAtLeast(0L) ?: 0L,
        )
    }

    private fun publish() {
        val hidden = hidden()
        _threads.value = chats.entries
            .filter { it.key !in hidden }
            .map { (id, chat) ->
                val profile = profiles[chat.other]
                val friend = ChatFriend(
                    id = id,
                    name = chat.nickname ?: profile?.getString("name")?.takeIf { it.isNotBlank() } ?: "…",
                    code = profile?.getString("code").orEmpty(),
                    addedAt = chat.createdAt,
                    uid = chat.other,
                    photoUrl = profile?.let { ProfileStore.photoOf(it) },
                    username = profile?.getString("username")?.takeIf { it.isNotBlank() },
                    ownName = profile?.getString("name")?.takeIf { it.isNotBlank() },
                )
                ChatThread(
                    friend = friend,
                    messages = messages[id].orEmpty(),
                    myReadAt = chat.myReadAt,
                    friendReadAt = chat.friendReadAt,
                    friendTypingAt = chat.friendTypingAt,
                    listening = listening[chat.other],
                    note = notes[chat.other],
                    presence = presences[chat.other],
                )
            }
            .sortedByDescending { it.lastActivity }
        ChatHub.unread.value = _threads.value.count { it.unread }
        val displayName = ProfileStore.me.value?.name?.takeIf { it.isNotBlank() } ?: me.name
        val myPhoto = ProfileStore.me.value?.photoUrl ?: me.photoUrl
        ChatJamManager.watchChats(context, me.uid, displayName, _threads.value)
        ChatCallManager.watchChats(context, me.uid, displayName, myPhoto, _threads.value)
    }

    private fun hidden(): Set<String> = hiddenPrefs.getStringSet(KEY_HIDDEN, emptySet()).orEmpty()

    private fun unhide(id: String) {
        val now = hidden()
        if (id in now) hiddenPrefs.edit().putStringSet(KEY_HIDDEN, now - id).apply()
    }

    companion object {
        private const val TAG = "FirestoreChat"
        private const val KEY_HIDDEN = "hidden_chats"

        /** "Typing" goes out at most this often while the listener keeps typing. */
        private const val TYPING_EVERY_MS = 4_000L

        /** The conversation of two listeners: both uids, sorted, so either finds the same one. */
        fun chatIdWith(a: String, b: String): String = listOf(a, b).sorted().joinToString("_")

        /** A time field in ms, estimated by this phone while the server has not set it yet. */
        private fun DocumentSnapshot.millis(path: FieldPath): Long {
            val value = runCatching { get(path, ServerTimestampBehavior.ESTIMATE) }.getOrNull()
            return (value as? Timestamp)?.toDate()?.time ?: 0L
        }

        internal fun toListening(doc: DocumentSnapshot): NowListening? {
            if (!doc.exists()) return null
            @Suppress("UNCHECKED_CAST")
            val track = (doc.get("track") as? Map<String, Any?>)?.let { mapToTrack(it) } ?: return null
            return NowListening(track, doc.getBoolean("playing") ?: false, doc.millis(FieldPath.of("at")))
        }

        internal fun toNote(doc: DocumentSnapshot): FriendNote? {
            if (!doc.exists()) return null
            val text = doc.getString("text").orEmpty().take(FriendNote.MAX_CHARS)
            @Suppress("UNCHECKED_CAST")
            val track = (doc.get("track") as? Map<String, Any?>)?.let { mapToTrack(it) }
            if (text.isBlank() && track == null) return null
            @Suppress("UNCHECKED_CAST")
            val tags = (doc.get("tags") as? List<Any?>).orEmpty().mapNotNull { t ->
                val m = t as? Map<String, Any?> ?: return@mapNotNull null
                val uid = m["uid"] as? String ?: return@mapNotNull null
                NoteTag(uid, (m["name"] as? String).orEmpty().take(40))
            }.take(FriendNote.MAX_TAGS)
            return FriendNote(text, track, doc.millis(FieldPath.of("at")), tags)
        }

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

        internal fun playlistToMap(p: SharedPlaylist): Map<String, Any?> = mapOf(
            "name" to p.name,
            "cover" to p.cover,
            "tracks" to p.tracks.take(SharedPlaylist.MAX_TRACKS).map { trackToMap(it) },
        )

        @Suppress("UNCHECKED_CAST")
        internal fun mapToPlaylist(m: Map<String, Any?>): SharedPlaylist? {
            val name = m["name"] as? String ?: return null
            val tracks = (m["tracks"] as? List<Any?>).orEmpty().mapNotNull { (it as? Map<String, Any?>)?.let(::mapToTrack) }
            return SharedPlaylist(name, m["cover"] as? String, tracks)
        }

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
    /** Conversations with a message not seen yet: the badge on the Chat tab. */
    val unread = MutableStateFlow(0)

    private var online: FirestoreChatBackend? = null
    private var onlineUid: String? = null

    /** Notifications follow the account's conversations again (the demo was left). */
    fun watchOnline(context: Context) {
        online?.let { ChatNotifier.watch(context, it.threads) } ?: ChatNotifier.stop(context.applicationContext)
    }

    /** Currently active backend (demo, signed-in Firestore, or local fallback) for background actions like notification direct-reply. */
    fun activeBackend(context: Context): ChatBackend =
        DemoChat.active.value ?: online ?: LocalChatStore.getInstance(context.applicationContext)

    fun backend(context: Context, user: LFlyUser?): ChatBackend {
        val app = context.applicationContext
        if (user == null) {
            // Signing out: the server's conversations and their badge go away.
            if (online != null) {
                online?.stop()
                online = null
                onlineUid = null
                ProfileStore.stop()
                ChatJamManager.stopWatching()
                ChatCallManager.stopWatching()
                unread.value = 0
                ChatNotifier.stop(app)
            }
            return LocalChatStore.getInstance(app)
        }
        if (onlineUid != user.uid) {
            online?.stop()
            val backend = FirestoreChatBackend(app, user).also { it.start() }
            online = backend
            onlineUid = user.uid
            ProfileStore.start(app, user.uid, backend)
            if (DemoChat.active.value == null) ChatNotifier.watch(app, backend.threads)
        }
        return online!!
    }
}

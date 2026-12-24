package org.sonora.android.chat

import android.content.Context
import android.util.Log
import android.widget.Toast
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import org.sonora.android.account.AccountDeletions
import org.sonora.android.account.LFlyAccount
import org.sonora.android.account.LFlyUser
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.chat.crypto.DeviceRegistry
import org.sonora.android.chat.crypto.E2eCodec
import com.google.gson.Gson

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

    /** Raw message documents per conversation, decoded again when someone's device keys change. */
    private val rawMessages = mutableMapOf<String, Pair<String, List<DocumentSnapshot>>>()

    /** End-to-end keys of this phone and the devices of everyone in the chats. */
    private val e2e = DeviceRegistry(context, me.uid)

    /**
     * Decrypted payloads by "chat/message" (documents never change content); an empty map marks
     * a message that can never be read on this phone. Bounded, least recently used out first.
     */
    private val opened = object : LinkedHashMap<String, Map<String, Any?>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<String, Any?>>?) = size > 400
    }

    /** Sends one at a time, in order (each may first wait for device keys). */
    private val sendLock = kotlinx.coroutines.sync.Mutex()

    /** The newest message on its way: it ends after all those before it. */
    private var lastSend: Job? = null

    /** When this listener last said they are typing, per conversation (for throttling). */
    private val typingSent = mutableMapOf<String, Long>()

    /** Closed for good: Firestore itself may be closed too, and would throw. */
    private var stopped = false

    private class ProfileMissing(message: String, cause: Throwable? = null) : Exception(message, cause)

    fun start() {
        e2e.onChange = {
            rawMessages.forEach { (id, raw) -> messages[id] = raw.second.mapNotNull { m -> toMessage(id, raw.first, m) } }
            publish()
        }
        e2e.watch(me.uid)
        scope.launch {
            e2e.load()
            val profile = runCatching { ensureProfile() }.onFailure { Log.w(TAG, "profile: ${it.message}") }
            // Without a profile there is nothing to add keys or friends to (nor once stopped, which
            // runCatching above does not let through).
            if (stopped || profile.exceptionOrNull() is ProfileMissing) return@launch
            e2e.ensurePublished()
            handOverLocal()
        }
        chatsListener = db.collection("chats")
            .whereArrayContains("members", me.uid)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w(TAG, "chats: ${error.message}")
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                // One this phone had just made, and the server refused.
                (chats.keys - snapshot.documents.mapTo(HashSet()) { it.id }).forEach { forgetChat(it) }
                snapshot.documents.forEach { onChat(it) }
                publish()
            }
    }

    fun stop() {
        stopped = true
        chatsListener?.remove()
        e2e.stop()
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
        if (!doc.exists()) {
            if (doc.metadata.isFromCache) throw ProfileMissing("offline, and no profile here yet")
            val may = try {
                AccountDeletions.mayCreateProfile(context, me.uid)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                throw ProfileMissing("account not checked", e)
            }
            if (!may) throw ProfileMissing("the account was deleted")
        }
        val privateDoc = runCatching { privateMetaRef.get().await() }.getOrNull()
        val existingPrivate = privateDoc?.getString("code")
        val legacyPublic = doc.getString("code")
        val existing = existingPrivate?.takeIf { it.isNotBlank() } ?: legacyPublic?.takeIf { it.isNotBlank() }
        val base = buildMap<String, Any?> {
            put("photo", me.photoUrl)
            if (doc.getString("name").isNullOrBlank()) put("name", me.name.upTo(60))
            if (legacyPublic != null) put("code", FieldValue.delete())
        }
        if (!existing.isNullOrBlank()) {
            _myCode.value = existing
            if (existingPrivate.isNullOrBlank()) {
                privateMetaRef.set(mapOf("code" to existing), SetOptions.merge()).await()
            }
            saveBase(userRef, doc.exists(), base)
            AccountDeletions.profileSeen(context, me.uid)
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
                saveBase(userRef, doc.exists(), base)
                AccountDeletions.profileSeen(context, me.uid)
                _myCode.value = code
                return
            }
            code = LocalChatStore.newFriendCode()
        }
        error("No free friend code")
    }

    /**
     * A profile that exists is only updated: [exists] may be this phone's old copy, and writing it
     * whole would bring back an account deleted from another device while this phone was offline.
     */
    private suspend fun saveBase(ref: com.google.firebase.firestore.DocumentReference, exists: Boolean, base: Map<String, Any?>) {
        if (!exists) {
            ref.set(base, SetOptions.merge()).await()
            return
        }
        try {
            ref.update(base).await()
        } catch (e: FirebaseFirestoreException) {
            if (e.code != FirebaseFirestoreException.Code.NOT_FOUND) throw e
            AccountDeletions.goneElsewhere(context, me.uid)
            throw ProfileMissing("the account was deleted", e)
        }
    }

    /** Friends added and messages written before signing in go to the server, then leave the phone. */
    private suspend fun handOverLocal() = LocalChatStore.getInstance(context).handOver(
        add = { addFriend(it.name, it.code).getOrNull() },
        send = { chatId, waiting ->
            waiting.forEach { send(chatId, it.text, it.track, it.replyTo, it.image, it.playlist, it.audio, it.audioDurationMs) }
            // In Firestore's own queue before they leave this phone's.
            lastSend?.join()
        }
    )

    override suspend fun addFriend(name: String, code: String): Result<ChatFriend> = runCatching {
        check(!stopped) { "signed out" }
        val normalized = LocalChatStore.normalizeFriendCode(code)
        val uid = db.collection("codes").document(normalized).get().await().getString("uid")
            ?: throw IllegalArgumentException("unknown code")
        require(uid != me.uid) { "own code" }
        val chatId = chatIdWith(me.uid, uid)
        val ref = db.collection("chats").document(chatId)
        val exists = runCatching { ref.get().await().exists() }.getOrDefault(false)
        check(!stopped) { "signed out" }
        if (!exists) {
            ref.set(
                mapOf(
                    "members" to listOf(me.uid, uid).sorted(),
                    "names" to mapOf(me.uid to me.name.upTo(60), uid to name.trim().upTo(40)),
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
        if (stopped) return
        val chat = db.collection("chats").document(friendId)
        val message = mutableMapOf<String, Any?>(
            "from" to me.uid,
            "text" to words.upTo(4000),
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
            message["replyTo"] = mapOf("id" to r.id, "text" to r.text.upTo(200), "from" to if (r.fromMe) me.uid else other)
        }
        lastSend = scope.launch {
            sendLock.withLock { deliver(friendId, chat, message, words, track, image, playlist, audio) }
        }
    }

    /**
     * Encrypts end-to-end when the friend has device keys and writes the message. Once a friend
     * has been seen with keys, a failure never sends in clear: the message is not sent, and said so.
     */
    private suspend fun deliver(
        friendId: String,
        chat: com.google.firebase.firestore.DocumentReference,
        message: MutableMap<String, Any?>,
        words: String,
        track: Track?,
        image: String?,
        playlist: SharedPlaylist?,
        audio: String?,
    ) {
        // From the id when the conversations are not here yet (a reply from a notification that
        // started LFly): not knowing who the friend is would send the message in clear.
        val other = chats[friendId]?.other ?: otherIn(friendId, me.uid)
        // The id is chosen here so the encryption can be bound to it.
        val ref = chat.collection("messages").document()
        var envelope: E2eCodec.Envelope? = null
        if (other != null) {
            val knownE2e = other in e2eFriends()
            try {
                e2e.load()
                e2e.ensureLoaded(other)
                e2e.ensureLoaded(me.uid)
                val secret = message.filterKeys { it in SECRET_FIELDS && message[it] != null }
                envelope = e2e.seal(E2eCodec.messageContext(chat.id, me.uid, ref.id), other, gson.toJson(secret).toByteArray())
                if (envelope == null && knownE2e) error("friend's device keys missing")
                if (envelope != null && !e2e.ensurePublished()) error("own device keys not published")
            } catch (e: Exception) {
                if (knownE2e || envelope != null || e2e.devicesOf(other).isNotEmpty()) {
                    notSent("e2e: ${e.message}")
                    return
                }
                // Friend without keys and unreachable device list: send as older LFly does.
                envelope = null
            }
            if (envelope != null && !knownE2e) {
                hiddenPrefs.edit().putStringSet(KEY_E2E_FRIENDS, e2eFriends() + other).apply()
            }
        }
        if (envelope != null) {
            SECRET_FIELDS.forEach { message.remove(it) }
            message["text"] = LOCKED_TEXT
            message["e2e"] = envelope.toMap()
        }
        ref.set(message).addOnFailureListener { notSent(it.message) }
        val updates = mutableMapOf<FieldPath, Any>(
            FieldPath.of("last") to mapOf("text" to (if (envelope != null) LOCKED_PREVIEW else words.ifBlank {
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

    /** A message that will never arrive is said, not only logged: it is no longer in the text field. */
    private fun notSent(why: String?) {
        Log.w(TAG, "message not sent: $why")
        if (!stopped) Toast.makeText(context, R.string.chat_not_sent, Toast.LENGTH_LONG).show()
    }

    override suspend fun settle() {
        lastSend?.join()
        if (!stopped) db.waitForPendingWrites().await()
    }

    private fun e2eFriends(): Set<String> = hiddenPrefs.getStringSet(KEY_E2E_FRIENDS, emptySet()).orEmpty()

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
        val clean = name.trim().upTo(40)
        // Empty: back to the name the friend chose.
        updateChat(friendId, mapOf(FieldPath.of("names", other) to clean))
    }

    override fun toggleHeart(friendId: String, messageId: String) {
        val message = messages[friendId]?.firstOrNull { it.id == messageId } ?: return
        val next = if (message.effectiveMyReaction == "❤️") null else "❤️"
        setReaction(friendId, messageId, next)
    }

    override fun setReaction(friendId: String, messageId: String, emoji: String?) {
        if (stopped) return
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
        if (stopped) return
        val list = messages[friendId] ?: return
        val message = list.firstOrNull { it.id == messageId } ?: return
        if (!message.fromMe) return
        val ref = db.collection("chats").document(friendId).collection("messages").document(messageId)
        ref.delete().addOnFailureListener { Log.w(TAG, "deleteMessage: ${it.message}") }
    }

    private fun updateChat(chatId: String, fields: Map<FieldPath, Any>) {
        if (stopped) return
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
        if (id in chatListeners || onItsWay(doc)) return
        val listeners = mutableListOf<ListenerRegistration>()
        chatListeners[id] = listeners
        // The friend's own name, photo and @username, as they change them.
        e2e.watch(other)
        listeners += db.collection("users").document(other).addSnapshotListener(MetadataChanges.INCLUDE) { user, _ ->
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
                rawMessages[id] = other to snapshot.documents
                messages[id] = snapshot.documents.mapNotNull { m -> toMessage(id, other, m) }
                publish()
            }
    }

    private fun forgetChat(id: String) {
        chatListeners.remove(id)?.forEach { it.remove() }
        chats.remove(id)
        messages.remove(id)
        rawMessages.remove(id)
    }

    private fun toMessage(chatId: String, other: String, doc: DocumentSnapshot): ChatMessage? {
        val from = doc.getString("from") ?: return null
        val pending = doc.metadata.hasPendingWrites()
        val sealed = doc.get("e2e") as? Map<*, *>
        val secret: Map<String, Any?>? = sealed?.let { openPayload(chatId, doc.id, from, it) }
        // Encrypted fields come from the payload; plain (older) messages keep reading the document.
        fun field(name: String): Any? = if (sealed != null) secret?.get(name) else doc.get(name)
        @Suppress("UNCHECKED_CAST")
        val track = (field("track") as? Map<String, Any?>)?.let { mapToTrack(it) }
        @Suppress("UNCHECKED_CAST")
        val reply = (field("replyTo") as? Map<String, Any?>)?.let { r ->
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
            text = if (sealed != null) (secret?.get("text") as? String) ?: if (secret == null) context.getString(R.string.chat_unreadable) else ""
                else doc.getString("text").orEmpty(),
            encrypted = sealed != null,
            track = track,
            sentAt = doc.millis(FieldPath.of("sentAt")).takeIf { it > 0 } ?: System.currentTimeMillis(),
            delivery = if (pending) ChatDelivery.WAITING else ChatDelivery.SENT,
            replyTo = reply,
            heartByMe = me.uid in hearts,
            heartByFriend = other in hearts,
            image = (field("image") as? String)?.takeIf { it.startsWith("data:image/jpeg;base64,") },
            playlist = (field("playlist") as? Map<String, Any?>)?.let { mapToPlaylist(it) },
            myReaction = myReaction,
            friendReaction = friendReaction,
            audio = (field("audio") as? String)?.takeIf { it.startsWith("data:audio/") },
            audioDurationMs = (field("audioMs") as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L,
        )
    }

    /** The decrypted fields of an end-to-end message, or null while it cannot be read here. */
    private fun openPayload(chatId: String, id: String, from: String, sealed: Map<*, *>): Map<String, Any?>? {
        val key = "$chatId/$id"
        opened[key]?.let { return it.takeIf { m -> m.isNotEmpty() } }
        val env = E2eCodec.Envelope.fromMap(sealed)
        val result = if (env == null) DeviceRegistry.Opened.Never else e2e.open(E2eCodec.messageContext(chatId, from, id), from, env)
        return when (result) {
            is DeviceRegistry.Opened.Ok -> {
                @Suppress("UNCHECKED_CAST")
                val map = runCatching { gson.fromJson(String(result.bytes), Map::class.java) as Map<String, Any?> }
                    .getOrNull()?.filterKeys { it in SECRET_FIELDS }
                opened[key] = map?.takeIf { it.isNotEmpty() } ?: emptyMap()
                if (from != me.uid && from !in e2eFriends()) {
                    hiddenPrefs.edit().putStringSet(KEY_E2E_FRIENDS, e2eFriends() + from).apply()
                }
                map?.takeIf { it.isNotEmpty() }
            }
            DeviceRegistry.Opened.Never -> {
                opened[key] = emptyMap()
                null
            }
            DeviceRegistry.Opened.Later -> null
        }
    }

    /** The safety code of a conversation (same on both phones), or null before the friend has keys. */
    fun safetyCode(friendId: String): String? = chats[friendId]?.other?.let { e2e.safetyCode(it) }

    private fun publish() {
        val hidden = hidden()
        _threads.value = chats.entries
            .filter { it.key !in hidden }
            .map { (id, chat) ->
                val profile = profiles[chat.other]
                val deleted = profile != null && missing(profile)
                val friend = ChatFriend(
                    id = id,
                    name = if (deleted) context.getString(R.string.delete_account_deleted_friend)
                        else chat.nickname ?: profile?.getString("name")?.takeIf { it.isNotBlank() } ?: "…",
                    code = profile?.getString("code").orEmpty(),
                    addedAt = chat.createdAt,
                    uid = chat.other,
                    photoUrl = profile?.let { ProfileStore.photoOf(it) },
                    username = profile?.getString("username")?.takeIf { it.isNotBlank() },
                    ownName = profile?.getString("name")?.takeIf { it.isNotBlank() },
                    deleted = deleted,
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
        // Not the ones still on their way to the server: their jams and calls would be refused too.
        val open = _threads.value.filter { it.friend.id in chatListeners }
        ChatJamManager.watchChats(context, me.uid, displayName, open)
        ChatCallManager.watchChats(context, me.uid, displayName, myPhoto, open)
    }

    private fun hidden(): Set<String> = hiddenPrefs.getStringSet(KEY_HIDDEN, emptySet()).orEmpty()

    private fun unhide(id: String) {
        val now = hidden()
        if (id in now) hiddenPrefs.edit().putStringSet(KEY_HIDDEN, now - id).apply()
    }

    companion object {
        private const val TAG = "FirestoreChat"
        private const val KEY_HIDDEN = "hidden_chats"

        /** Friends seen with device keys: never sent to in clear again. */
        private const val KEY_E2E_FRIENDS = "e2e_friends"

        private val gson = Gson()

        /** Message fields that travel only inside the end-to-end envelope. */
        private val SECRET_FIELDS = setOf("text", "track", "image", "playlist", "audio", "audioMs", "replyTo")

        /** What older LFly versions (and the server) see in place of an encrypted message. */
        private const val LOCKED_TEXT = "🔒 Messaggio cifrato end-to-end: aggiorna LFly per leggerlo"
        private const val LOCKED_PREVIEW = "🔒"

        /** "Typing" goes out at most this often while the listener keeps typing. */
        private const val TYPING_EVERY_MS = 4_000L

        /**
         * The server says there is no such document, not only this phone's copy. Listeners need
         * [MetadataChanges.INCLUDE] to be told when the one becomes the other.
         */
        internal fun missing(doc: DocumentSnapshot): Boolean = !doc.exists() && !doc.metadata.isFromCache

        /**
         * A conversation made on this phone that the server has not saved yet. The rules look the
         * conversation up before letting a member read anything of it: asked too early they refuse,
         * and a refused listener never starts again (the messages stayed hidden until a restart).
         */
        internal fun onItsWay(doc: DocumentSnapshot): Boolean =
            doc.metadata.hasPendingWrites() && doc.contains("createdAt") && doc.get("createdAt") == null

        /** The conversation of two listeners: both uids, sorted, so either finds the same one. */
        fun chatIdWith(a: String, b: String): String = listOf(a, b).sorted().joinToString("_")

        /** The other member of a conversation, read from its id. */
        internal fun otherIn(chatId: String, me: String): String? = when {
            chatId.startsWith(me + "_") -> chatId.substring(me.length + 1)
            chatId.endsWith("_$me") -> chatId.dropLast(me.length + 1)
            else -> ""
        }.ifEmpty { null }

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
            val text = doc.getString("text").orEmpty().upTo(FriendNote.MAX_CHARS)
            @Suppress("UNCHECKED_CAST")
            val track = (doc.get("track") as? Map<String, Any?>)?.let { mapToTrack(it) }
            if (text.isBlank() && track == null) return null
            @Suppress("UNCHECKED_CAST")
            val tags = (doc.get("tags") as? List<Any?>).orEmpty().mapNotNull { t ->
                val m = t as? Map<String, Any?> ?: return@mapNotNull null
                val uid = m["uid"] as? String ?: return@mapNotNull null
                NoteTag(uid, (m["name"] as? String).orEmpty().upTo(40))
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
            return SharedPlaylist(name, (m["cover"] as? String)?.takeIf { MediaGuard.isAcceptablePhoto(it) }, tracks)
        }

        internal fun mapToTrack(m: Map<String, Any?>): Track? {
            val id = m["id"] as? String ?: return null
            return Track(
                id = id,
                title = m["title"] as? String ?: return null,
                artist = m["artist"] as? String ?: "",
                album = m["album"] as? String,
                durationMs = (m["durationMs"] as? Number)?.toLong() ?: 0L,
                coverUrl = (m["coverUrl"] as? String)?.takeIf { MediaGuard.isAllowedImageUrl(it) },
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
        // An account being deleted counts as signed out, even for a screen that has not noticed yet.
        if (user == null || user.uid == LFlyAccount.leaving.value?.uid) {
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

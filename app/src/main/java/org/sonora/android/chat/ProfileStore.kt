package org.sonora.android.chat

import android.content.Context
import android.util.Log
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.sonora.android.api.Track
import org.sonora.android.data.MusicRepository
import org.sonora.android.data.PlayStat
import org.sonora.android.playback.PlaybackManager

/** An artist tagged on a profile: a YouTube Music artist page, its name and picture. */
data class TaggedArtist(
    val id: String,
    val name: String,
    val image: String?,
)

/**
 * A listener's LFly profile: what anyone with an LFly account sees, given their id.
 * [photoUrl] is the photo to show: the one they chose (a small JPEG data URI) or Google's.
 */
data class LFlyProfile(
    val uid: String,
    val name: String,
    val username: String,
    val bio: String,
    val photoUrl: String?,
    val code: String,
    val artists: List<TaggedArtist> = emptyList(),
    /** True when [photoUrl] is one the listener chose, not Google's. */
    val ownPhoto: Boolean = false,
)

/** What a listener shows their friends on the profile, when they share their listening. */
data class ProfileCard(
    val top: List<Track>,
    val friends: Int,
    val shared: Int,
    val hours: Int,
)

/** One of a listener's friends, as their friends list shows them. */
data class FriendEntry(
    val uid: String,
    val name: String,
    val username: String,
)

/**
 * A moment: a photo taken while listening, with the song that was playing, kept on the profile
 * for friends to see. [image] is a JPEG data URI (or an address, in the demo).
 */
data class Moment(
    val id: String,
    val image: String,
    val track: Track?,
    val caption: String,
    val at: Long,
)

/** A profile photo change, as the edit screen saves it. */
sealed interface PhotoChange {
    data object Keep : PhotoChange
    data object Remove : PhotoChange
    data class Set(val dataUri: String) : PhotoChange
}

/**
 * The signed-in listener's profile, and the friends' ones.
 *
 * What is played is shared only when the listener turns it on ([sharing], off by default): then
 * users/{uid}/shared/now follows the song playing and users/{uid}/shared/card holds the most played
 * songs and the numbers. Their friends list (users/{uid}/shared/friends) is shared only with
 * [showFriends], off by default too. The rules let only friends read any of them, and turning an
 * option off deletes what it shared.
 */
object ProfileStore {
    private const val TAG = "LFlyProfile"
    private const val PREFS = "lfly_chat"
    private const val KEY_SHARING = "share_listening"
    private const val KEY_FRIENDS = "share_friends"
    private const val KEY_PRESENCE = "share_presence"

    /** The card is rewritten at most this often, so a long session does not write on every song. */
    private const val CARD_EVERY_MS = 10 * 60_000L

    /** Tagged artists on a profile, at most. */
    const val MAX_ARTISTS = 10

    val USERNAME = Regex("^[a-z0-9._]{3,24}$")

    /** Asked for each time: deleting the account closes the old one to erase its offline copy. */
    private val db get() = FirebaseFirestore.getInstance()
    private var scope: CoroutineScope? = null
    private var uid: String? = null
    private var meListener: ListenerRegistration? = null
    private var privateMetaListener: ListenerRegistration? = null
    private var myPrivateCode: String = ""
    private var lastCardAt = 0L

    private val _me = MutableStateFlow<LFlyProfile?>(null)
    val me: StateFlow<LFlyProfile?> = _me.asStateFlow()

    private val _sharing = MutableStateFlow(false)
    val sharing: StateFlow<Boolean> = _sharing.asStateFlow()

    private val _showFriends = MutableStateFlow(false)
    val showFriends: StateFlow<Boolean> = _showFriends.asStateFlow()

    /** Friends see when this listener is online or listening in the background (on unless turned off). */
    private val _showPresence = MutableStateFlow(true)
    val showPresence: StateFlow<Boolean> = _showPresence.asStateFlow()

    /** LFly is on screen (MainActivity started). */
    private val foreground = MutableStateFlow(false)

    fun setForeground(on: Boolean) {
        foreground.value = on
    }

    fun start(context: Context, uid: String, backend: FirestoreChatBackend) {
        stop()
        this.uid = uid
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _sharing.value = prefs.getBoolean(KEY_SHARING, false)
        _showFriends.value = prefs.getBoolean(KEY_FRIENDS, false)
        _showPresence.value = prefs.getBoolean(KEY_PRESENCE, true)
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        scope = s
        meListener = db.collection("users").document(uid).addSnapshotListener(MetadataChanges.INCLUDE) { doc, _ ->
            if (doc != null && _me.value != null && FirestoreChatBackend.missing(doc)) {
                // It was there a moment ago: the account was deleted from another device.
                org.sonora.android.account.AccountDeletions.goneElsewhere(app, uid)
                return@addSnapshotListener
            }
            if (doc != null && doc.exists()) {
                val profile = toProfile(doc)
                _me.value = if (myPrivateCode.isNotBlank()) profile.copy(code = myPrivateCode) else profile
            }
        }
        privateMetaListener = db.collection("users").document(uid)
            .collection("private").document("meta")
            .addSnapshotListener { doc, _ ->
                val code = doc?.getString("code").orEmpty()
                if (code.isNotBlank()) {
                    myPrivateCode = code
                    _me.value?.let { current ->
                        if (current.code != code) _me.value = current.copy(code = code)
                    }
                }
            }
        s.launch { shareWhileOn(app, uid, backend) }
        s.launch { shareFriendsWhileOn(uid, backend) }
        s.launch { sharePresence(app, uid) }
        s.launch { keepPrivateCard(app, uid, backend) }
    }

    /**
     * users/{uid}/private/card: the same figures as the profile card (top songs from real play
     * counts, listening hours), readable only by the listener, so their computer shows the same
     * profile as the phone even when sharing with friends is off. Written soon after start, then
     * at most every [CARD_EVERY_MS] as the play counts change.
     */
    @OptIn(FlowPreview::class)
    private suspend fun keepPrivateCard(context: Context, uid: String, backend: FirestoreChatBackend) {
        var lastAt = 0L
        MusicRepository.getInstance(context).playStats
            .debounce(5_000)
            .collect {
                val clock = System.currentTimeMillis()
                if (lastAt != 0L && clock - lastAt < CARD_EVERY_MS) return@collect
                lastAt = clock
                val card = ownCard(context, backend.threads.value)
                db.collection("users").document(uid).collection("private").document("card").set(
                    mapOf(
                        "top" to card.top.map { FirestoreChatBackend.trackToMap(it) },
                        "friends" to card.friends,
                        "shared" to card.shared,
                        "hours" to card.hours,
                        "at" to FieldValue.serverTimestamp(),
                    )
                ).addOnFailureListener { Log.w(TAG, "private card: ${it.message}") }
            }
    }

    fun stop() {
        meListener?.remove()
        meListener = null
        privateMetaListener?.remove()
        privateMetaListener = null
        myPrivateCode = ""
        scope?.cancel()
        scope = null
        uid = null
        _me.value = null
        org.sonora.android.data.FriendMixes.clear()
        lastCardAt = 0L
    }

    /** Turns sharing on or off; off deletes what was shared. */
    fun setSharing(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_SHARING, on).apply()
        _sharing.value = on
        lastCardAt = 0L
        val id = uid ?: return
        if (!on) {
            val shared = db.collection("users").document(id).collection("shared")
            shared.document("now").delete()
            shared.document("card").delete()
        }
    }

    /** Shows friends when this listener is online, or stops; off deletes it. */
    fun setShowPresence(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_PRESENCE, on).apply()
        _showPresence.value = on
    }

    /** Shows the friends list to friends, or stops; off deletes it. */
    fun setShowFriends(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_FRIENDS, on).apply()
        _showFriends.value = on
        val id = uid ?: return
        if (!on) db.collection("users").document(id).collection("shared").document("friends").delete()
    }

    /**
     * Saves name, @username, bio, tagged artists and photo. The @username is claimed in
     * usernames/ in the same transaction, so two listeners can never hold the same one.
     */
    suspend fun save(
        name: String,
        username: String,
        bio: String,
        artists: List<TaggedArtist> = _me.value?.artists.orEmpty(),
        photo: PhotoChange = PhotoChange.Keep,
    ): Result<Unit> = runCatching {
        val wanted = username.trim().removePrefix("@").lowercase()
        require(wanted.isEmpty() || USERNAME.matches(wanted)) { "username" }
        DemoChat.active.value?.let { demo ->
            demo.saveProfile(name.trim(), wanted, bio.trim(), artists.take(MAX_ARTISTS), photo)
            return@runCatching
        }
        val id = uid ?: error("signed out")
        val old = _me.value?.username.orEmpty()
        val userRef = db.collection("users").document(id)
        val fields = mutableMapOf<String, Any?>(
            "name" to name.trim().upTo(40),
            "username" to wanted,
            "bio" to bio.trim().upTo(150),
            "artists" to artists.take(MAX_ARTISTS).map { mapOf("id" to it.id, "name" to it.name, "image" to it.image) },
        )
        when (photo) {
            PhotoChange.Keep -> Unit
            PhotoChange.Remove -> fields["photoCustom"] = FieldValue.delete()
            is PhotoChange.Set -> fields["photoCustom"] = photo.dataUri
        }
        db.runTransaction { tx ->
            if (wanted.isNotEmpty() && wanted != old) {
                val ref = db.collection("usernames").document(wanted)
                val owner = tx.get(ref).getString("uid")
                if (owner != null && owner != id) throw UsernameTaken()
                if (owner == null) tx.set(ref, mapOf("uid" to id))
            }
            if (old.isNotEmpty() && old != wanted) tx.delete(db.collection("usernames").document(old))
            tx.set(userRef, fields, SetOptions.merge())
        }.await()
    }

    class UsernameTaken : Exception("username taken")

    /** A profile, as it changes. */
    fun profile(friendUid: String): Flow<LFlyProfile?> {
        DemoChat.active.value?.let { return flowOf(it.profiles[friendUid]) }
        return callbackFlow {
            val reg = db.collection("users").document(friendUid).addSnapshotListener(MetadataChanges.INCLUDE) { doc, _ ->
                trySend(
                    when {
                        doc == null -> null
                        doc.exists() -> toProfile(doc)
                        FirestoreChatBackend.missing(doc) -> LFlyProfile(
                            uid = friendUid,
                            name = org.sonora.android.SonoraApp.instance.getString(org.sonora.android.R.string.delete_account_deleted_friend),
                            username = "", bio = "", photoUrl = null, code = "",
                        )
                        else -> null
                    }
                )
            }
            awaitClose { reg.remove() }
        }
    }

    /** A friend's card; null when they do not share their listening. */
    fun card(friendUid: String): Flow<ProfileCard?> {
        DemoChat.active.value?.let { return flowOf(it.cards[friendUid]) }
        return sharedDoc(friendUid, "card") { toCard(it) }
    }

    /** A friend's friends; null when they do not show them. */
    fun friendsOf(friendUid: String): Flow<List<FriendEntry>?> {
        DemoChat.active.value?.let { return flowOf(it.friendLists[friendUid]) }
        return sharedDoc(friendUid, "friends") { doc ->
            @Suppress("UNCHECKED_CAST")
            (doc.get("list") as? List<Map<String, Any?>>)?.mapNotNull { m ->
                val id = m["uid"] as? String ?: return@mapNotNull null
                FriendEntry(id, m["name"] as? String ?: "", m["username"] as? String ?: "")
            }?.distinctBy { it.uid }
        }
    }

    /** Someone's moments, newest first; null when they cannot be seen (not a friend). */
    fun moments(ownerUid: String): Flow<List<Moment>?> {
        DemoChat.active.value?.let { demo ->
            return when {
                ownerUid == demo.profile.value.uid -> demo.myMoments
                demo.threads.value.any { it.friend.uid == ownerUid } -> flowOf(demo.moments[ownerUid].orEmpty())
                else -> flowOf(null)
            }
        }
        return callbackFlow {
            val reg = db.collection("users").document(ownerUid).collection("moments")
                .orderBy("at", com.google.firebase.firestore.Query.Direction.DESCENDING)
                .limit(60)
                .addSnapshotListener { snap, error ->
                    if (error != null || snap == null) {
                        trySend(null)
                        return@addSnapshotListener
                    }
                    trySend(snap.documents.mapNotNull { toMoment(it) })
                }
            awaitClose { reg.remove() }
        }
    }

    /** Puts a moment on this listener's profile. */
    suspend fun postMoment(image: String, track: Track?, caption: String): Result<Unit> = runCatching {
        DemoChat.active.value?.let { demo ->
            demo.addMoment(image, track, caption.trim().upTo(MOMENT_CAPTION))
            return@runCatching
        }
        val id = uid ?: error("signed out")
        val fields = mutableMapOf<String, Any>(
            "image" to image,
            "caption" to caption.trim().upTo(MOMENT_CAPTION),
            "at" to FieldValue.serverTimestamp(),
        )
        track?.let { fields["track"] = FirestoreChatBackend.trackToMap(it) }
        db.collection("users").document(id).collection("moments").add(fields).await()
    }

    /**
     * This listener's note, while it lasts. A note past its 24 hours is deleted from the server
     * here, the first time it is seen expired.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun myNote(): Flow<FriendNote?> = DemoChat.active.flatMapLatest { demo ->
        if (demo != null) return@flatMapLatest demo.myNote
        val id = uid ?: return@flatMapLatest flowOf(null)
        callbackFlow {
            val ref = db.collection("users").document(id).collection("shared").document("note")
            val reg = ref.addSnapshotListener { doc, _ ->
                val note = doc?.let { FirestoreChatBackend.toNote(it) }
                if (note != null && !note.fresh(System.currentTimeMillis()) && doc.metadata.hasPendingWrites().not()) {
                    ref.delete()
                    trySend(null)
                } else trySend(note)
            }
            awaitClose { reg.remove() }
        }
    }

    /** Leaves a note for the friends: a few words, and the song playing if chosen. */
    suspend fun postNote(text: String, track: Track?, tags: List<NoteTag> = emptyList()): Result<Unit> = runCatching {
        val words = text.trim().upTo(FriendNote.MAX_CHARS)
        require(words.isNotEmpty() || track != null) { "empty" }
        val tagged = tags.distinctBy { it.uid }.take(FriendNote.MAX_TAGS)
        DemoChat.active.value?.let { demo ->
            demo.setMyNote(FriendNote(words, track, System.currentTimeMillis(), tagged))
            return@runCatching
        }
        val id = uid ?: error("signed out")
        val fields = mutableMapOf<String, Any>("text" to words, "at" to FieldValue.serverTimestamp())
        track?.let { fields["track"] = FirestoreChatBackend.trackToMap(it) }
        if (tagged.isNotEmpty()) fields["tags"] = tagged.map { mapOf("uid" to it.uid, "name" to it.name.upTo(40)) }
        db.collection("users").document(id).collection("shared").document("note").set(fields).await()
    }

    fun deleteNote() {
        DemoChat.active.value?.let { it.setMyNote(null); return }
        val id = uid ?: return
        db.collection("users").document(id).collection("shared").document("note").delete()
    }

    fun deleteMoment(momentId: String) {
        DemoChat.active.value?.let { it.deleteMoment(momentId); return }
        val id = uid ?: return
        db.collection("users").document(id).collection("moments").document(momentId).delete()
    }

    /** Captions on moments, at most. */
    const val MOMENT_CAPTION = 120

    private fun toMoment(doc: DocumentSnapshot): Moment? {
        val image = doc.getString("image")?.takeIf { it.startsWith("data:image/jpeg;base64,") } ?: return null
        @Suppress("UNCHECKED_CAST")
        val track = (doc.get("track") as? Map<String, Any?>)?.let { FirestoreChatBackend.mapToTrack(it) }
        val at = (doc.get("at", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) as? com.google.firebase.Timestamp)
            ?.toDate()?.time ?: System.currentTimeMillis()
        return Moment(doc.id, image, track, doc.getString("caption").orEmpty(), at)
    }

    private fun <T> sharedDoc(friendUid: String, name: String, read: (DocumentSnapshot) -> T?): Flow<T?> = callbackFlow {
        val reg = db.collection("users").document(friendUid).collection("shared").document(name)
            .addSnapshotListener { doc, error ->
                trySend(if (error != null || doc == null || !doc.exists()) null else read(doc))
            }
        awaitClose { reg.remove() }
    }

    /** This listener's own card, from this phone: what the profile shows them. */
    fun ownCard(context: Context, threads: List<ChatThread>): ProfileCard {
        val repo = MusicRepository.getInstance(context)
        return ProfileCard(
            top = repo.topPlayedTracks(9),
            friends = threads.size,
            shared = threads.sumOf { t -> t.messages.count { it.fromMe && it.track != null } },
            hours = listeningHours(repo.playStats.value),
        )
    }

    /** About how many hours were listened: whole plays at full length, the others at half. */
    internal fun listeningHours(stats: List<PlayStat>): Int {
        val ms = stats.sumOf { s ->
            val whole = minOf(s.completionCount, s.playCount.coerceAtLeast(s.completionCount))
            val partial = (s.playCount - whole).coerceAtLeast(0)
            s.track.durationMs.coerceAtLeast(0L) * (whole * 2 + partial) / 2
        }
        return (ms / 3_600_000L).toInt()
    }

    /** The photo a profile shows: the one its owner chose, or their Google one. */
    fun photoOf(doc: DocumentSnapshot): String? =
        doc.getString("photoCustom")?.takeIf { it.startsWith("data:image/jpeg;base64,") }
            ?: doc.getString("photo")?.takeIf { MediaGuard.isAllowedImageUrl(it) }

    @OptIn(FlowPreview::class)
    private suspend fun shareWhileOn(context: Context, uid: String, backend: FirestoreChatBackend) {
        val playback = PlaybackManager.getInstance(context).playbackState
            .map { it.currentTrack to it.isPlaying }
            .distinctUntilChanged { a, b -> a.first?.id == b.first?.id && a.second == b.second }
        combine(sharing, playback) { on, now -> on to now }
            .debounce(1_500)
            .collect { (on, now) ->
                if (!on) return@collect
                val shared = db.collection("users").document(uid).collection("shared")
                val track = now.first
                if (track != null) {
                    shared.document("now").set(
                        mapOf(
                            "track" to FirestoreChatBackend.trackToMap(track),
                            "playing" to now.second,
                            "at" to FieldValue.serverTimestamp(),
                        )
                    ).addOnFailureListener { Log.w(TAG, "now: ${it.message}") }
                }
                val clock = System.currentTimeMillis()
                if (clock - lastCardAt >= CARD_EVERY_MS) {
                    lastCardAt = clock
                    val card = ownCard(context, backend.threads.value)
                    shared.document("card").set(
                        mapOf(
                            "top" to card.top.map { FirestoreChatBackend.trackToMap(it) },
                            "friends" to card.friends,
                            "shared" to card.shared,
                            "hours" to card.hours,
                            "at" to FieldValue.serverTimestamp(),
                        )
                    ).addOnFailureListener { Log.w(TAG, "card: ${it.message}") }
                }
            }
    }

    /**
     * users/{uid}/shared/presence: "app" while LFly is on screen, "music" while it plays in the
     * background, "away" otherwise, with a heartbeat every [Presence.BEAT_MS] so a phone that died
     * reads as away. Turned off, the document is deleted.
     */
    @OptIn(FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private suspend fun sharePresence(context: Context, uid: String) {
        val playing = PlaybackManager.getInstance(context).playbackState.map { it.isPlaying }.distinctUntilChanged()
        combine(showPresence, foreground, playing) { on, front, play ->
            when {
                !on -> null
                front -> Presence.APP
                play -> Presence.MUSIC
                else -> Presence.AWAY
            }
        }
            .debounce(1_500)
            .distinctUntilChanged()
            .collectLatest { state ->
                val ref = db.collection("users").document(uid).collection("shared").document("presence")
                if (state == null) {
                    ref.delete()
                    return@collectLatest
                }
                while (true) {
                    ref.set(mapOf("state" to state, "at" to FieldValue.serverTimestamp()))
                        .addOnFailureListener { Log.w(TAG, "presence: ${it.message}") }
                    if (state == Presence.AWAY) break
                    kotlinx.coroutines.delay(Presence.BEAT_MS)
                }
            }
    }

    /** Keeps users/{uid}/shared/friends in step with the conversations, while shown. */
    @OptIn(FlowPreview::class)
    private suspend fun shareFriendsWhileOn(uid: String, backend: FirestoreChatBackend) {
        val friends = backend.threads
            .map { list -> list.mapNotNull { t -> t.friend.uid?.takeUnless { t.friend.deleted }?.let { FriendEntry(it, t.friend.ownName ?: t.friend.name, t.friend.username.orEmpty()) } } }
            .distinctUntilChanged()
        combine(showFriends, friends) { on, list -> on to list }
            .debounce(3_000)
            .collect { (on, list) ->
                if (!on) return@collect
                db.collection("users").document(uid).collection("shared").document("friends").set(
                    mapOf(
                        "list" to list.take(500).map { mapOf("uid" to it.uid, "name" to it.name, "username" to it.username) },
                        "at" to FieldValue.serverTimestamp(),
                    )
                ).addOnFailureListener { Log.w(TAG, "friends: ${it.message}") }
            }
    }

    private fun toProfile(doc: DocumentSnapshot): LFlyProfile {
        @Suppress("UNCHECKED_CAST")
        val artists = (doc.get("artists") as? List<Map<String, Any?>>).orEmpty().mapNotNull { m ->
            val id = m["id"] as? String ?: return@mapNotNull null
            TaggedArtist(id, m["name"] as? String ?: return@mapNotNull null, (m["image"] as? String)?.takeIf { MediaGuard.isAllowedImageUrl(it) })
        }.distinctBy { it.id }
        return LFlyProfile(
            uid = doc.id,
            name = doc.getString("name").orEmpty(),
            username = doc.getString("username").orEmpty(),
            bio = doc.getString("bio").orEmpty(),
            photoUrl = photoOf(doc),
            code = doc.getString("code").orEmpty(),
            artists = artists,
            ownPhoto = doc.getString("photoCustom")?.startsWith("data:image/") == true,
        )
    }

    private fun toCard(doc: DocumentSnapshot): ProfileCard {
        @Suppress("UNCHECKED_CAST")
        val top = (doc.get("top") as? List<Map<String, Any?>>).orEmpty().mapNotNull { FirestoreChatBackend.mapToTrack(it) }
        return ProfileCard(
            top = top,
            friends = doc.getLong("friends")?.toInt() ?: 0,
            shared = doc.getLong("shared")?.toInt() ?: 0,
            hours = doc.getLong("hours")?.toInt() ?: 0,
        )
    }
}

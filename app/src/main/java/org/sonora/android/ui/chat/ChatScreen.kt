package org.sonora.android.ui.chat

import org.sonora.android.ui.components.DarkSheet
import org.sonora.android.ui.haptics.rememberLFlyHaptics
import org.sonora.android.ui.haptics.Haptic
import org.sonora.android.ui.theme.LFlyFont
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import org.sonora.android.chat.ChatNotifier
import org.sonora.android.chat.TaggedArtist
import org.sonora.android.chat.VoiceNotePlayer
import org.sonora.android.ui.theme.LocalMotionPreferences
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.launch
import org.sonora.android.R
import org.sonora.android.account.LFlyAccount
import org.sonora.android.api.Track
import org.sonora.android.chat.ChatBackend
import org.sonora.android.chat.ChatHub
import org.sonora.android.chat.ChatThread
import org.sonora.android.chat.FriendLink
import org.sonora.android.chat.NowListening
import org.sonora.android.chat.ProfileStore
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.OnDarkSurface
import org.sonora.android.ui.theme.pressScale

/** Where the Chat tab was left, while the app runs. */
private object ChatNavMemory {
    val stack = mutableStateOf("")
}

/**
 * An open conversation fills the screen, as on Instagram and WhatsApp: no mini player or tab bar
 * over its composer, whether the keyboard is up or not.
 */
object ChatChrome {
    val conversationOpen: Boolean
        get() = ChatNavMemory.stack.value.substringAfterLast('\n').startsWith("c:")

    /** Back to the inbox (a note that tagged this listener lives there). */
    fun inbox() {
        ChatNavMemory.stack.value = ""
    }

    /** Opens the conversation [friendId] (from its notification): the inbox below it. */
    fun open(friendId: String) {
        ChatNavMemory.stack.value = ChatPlace.Conversation(friendId).key()
    }
}

/** Where the Chat tab is: the inbox, a conversation and its details, a profile, a friends list. */
private sealed interface ChatPlace {
    data object Inbox : ChatPlace
    /** [focus]: a message to bring into view, found by searching the conversation. */
    data class Conversation(val id: String, val focus: String? = null) : ChatPlace
    data class Info(val id: String) : ChatPlace
    /** A friend's profile by conversation id; null: this listener's own. */
    data class Profile(val id: String?) : ChatPlace
    /** Anyone's profile by uid, as reached from a friends list. */
    data class Person(val uid: String) : ChatPlace
    /** A friends list: of the listener with [uid], or this listener's own (null). */
    data class Friends(val uid: String?) : ChatPlace
    data object Edit : ChatPlace

    fun key(): String = when (this) {
        Inbox -> ""
        is Conversation -> "c:$id" + (focus?.let { "|$it" } ?: "")
        is Info -> "i:$id"
        is Profile -> "p:${id.orEmpty()}"
        is Person -> "u:$uid"
        is Friends -> "f:${uid.orEmpty()}"
        Edit -> "e"
    }

    companion object {
        fun of(key: String): ChatPlace = when {
            key.startsWith("c:") -> key.drop(2).split('|').let { Conversation(it[0], it.getOrNull(1)) }
            key.startsWith("i:") -> Info(key.drop(2))
            key.startsWith("p:") -> Profile(key.drop(2).ifEmpty { null })
            key.startsWith("u:") -> Person(key.drop(2))
            key.startsWith("f:") -> Friends(key.drop(2).ifEmpty { null })
            key == "e" -> Edit
            else -> Inbox
        }
    }
}

/**
 * The Chat tab, laid out like Instagram's messages: the inbox with search and the friends'
 * notes (what they are listening to), conversations and their details, profiles and friends
 * lists. Signed out, friends and messages wait on this phone, which the screen says plainly.
 */
@Composable
fun ChatScreen(
    currentTrack: Track?,
    onPlayTrack: (Track) -> Unit,
    onPlayAll: (List<Track>) -> Unit,
    onOpenArtist: (TaggedArtist) -> Unit,
    modifier: Modifier = Modifier,
    onPlayList: (List<Track>, Int) -> Unit = { list, _ -> onPlayAll(list) },
    onSavePlaylist: (org.sonora.android.chat.SharedPlaylist) -> Unit = {},
    myPlaylists: List<org.sonora.android.data.Playlist> = emptyList(),
) {
    val context = LocalContext.current
    val user by LFlyAccount.user.collectAsState()
    // On the server when signed in to LFly, on this phone otherwise; made up in the demo.
    val demo by org.sonora.android.chat.DemoChat.active.collectAsState()
    val signedBackend = remember(user?.uid) { ChatHub.backend(context, user) }
    val backend = demo ?: signedBackend
    val threads by backend.threads.collectAsState()
    val myCode by backend.myCode.collectAsState()
    val signedMe by ProfileStore.me.collectAsState()
    val demoMe = demo?.profile?.collectAsState()?.value
    val me = demoMe ?: signedMe
    val myUid = user?.uid ?: me?.uid.orEmpty()
    val scope = rememberCoroutineScope()
    val unknownCode = stringResource(R.string.chat_unknown_code)
    val searchFailed = stringResource(R.string.profile_search_failed)
    val reduceMotion = LocalMotionPreferences.current.reduceMotion

    // A small back stack: a profile opened from a conversation goes back to it. Kept outside
    // the screen, so coming back from an artist opened on a profile lands on that profile.
    var stack by ChatNavMemory.stack
    val places = stack.split('\n').filter { it.isNotEmpty() }.map { ChatPlace.of(it) }
    val place = places.lastOrNull() ?: ChatPlace.Inbox
    fun go(to: ChatPlace) { stack = (places + to).joinToString("\n") { it.key() } }
    fun back() { stack = places.dropLast(1).joinToString("\n") { it.key() } }
    fun reset(to: ChatPlace) { stack = to.key() }

    // Opens the new conversation; or says why the friend was not added, and the form stays.
    val addFriend: suspend (String, String) -> String? = { name, code ->
        backend.addFriend(name, code).fold(
            onSuccess = {
                reset(ChatPlace.Conversation(it.id))
                null
            },
            // "Nobody has this code" only when the server said so.
            onFailure = { if (it is IllegalArgumentException) unknownCode else searchFailed },
        )
    }
    var signInError by remember { mutableStateOf<String?>(null) }
    val signIn: () -> Unit = {
        signInError = null
        (context as? android.app.Activity)?.let { activity ->
            scope.launch { LFlyAccount.signIn(activity).onFailure { signInError = LFlyAccount.signInProblem(activity, it) } }
        }
    }
    val openPerson: (String) -> Unit = { uid ->
        when {
            uid == myUid -> go(ChatPlace.Profile(null))
            else -> threads.firstOrNull { it.friend.uid == uid }
                ?.let { go(ChatPlace.Profile(it.friend.id)) }
                ?: go(ChatPlace.Person(uid))
        }
    }

    // What each page was showing (the inbox's search and filter, how far a conversation was read)
    // is found again on the way back to it, and forgotten once the page is left for good.
    val pages = rememberSaveableStateHolder()
    val keys = places.mapIndexed { i, p -> pageKey(i + 1, p) }
    var kept by remember { mutableStateOf(keys) }
    LaunchedEffect(stack) {
        (kept - keys.toSet()).forEach { pages.removeState(it) }
        kept = keys
        if (ChatPlace.Edit !in places) ProfileEdits.forget()
    }

    if (place != ChatPlace.Inbox) BackHandler { back() }
    // Deeper places are pushed like any page of the app; going back pops them.
    val depth = places.size
    androidx.compose.animation.AnimatedContent(
        targetState = place to depth,
        transitionSpec = {
            org.sonora.android.ui.theme.pushTransition(
                back = targetState.second < initialState.second,
                reduceMotion = reduceMotion
            )
        },
        contentKey = { it.first.key() },
        label = "chatPlace",
        modifier = modifier
    ) { (shown, level) ->
        pages.SaveableStateProvider(pageKey(level, shown)) {
        when (shown) {
            is ChatPlace.Conversation -> {
                val open = threads.firstOrNull { it.friend.id == shown.id }
                if (open == null) {
                    // A conversation that is gone (hidden, or never arrived): back to the inbox.
                    LaunchedEffect(shown.id) {
                        kotlinx.coroutines.delay(2_000)
                        reset(ChatPlace.Inbox)
                    }
                } else {
                    ChatConversation(
                        thread = open,
                        backend = backend,
                        currentTrack = currentTrack,
                        focus = shown.focus,
                        onBack = ::back,
                        onOpenInfo = { go(ChatPlace.Info(open.friend.id)) },
                        onPlayTrack = onPlayTrack,
                        onPlayList = onPlayList,
                        onSavePlaylist = onSavePlaylist,
                        myPlaylists = myPlaylists,
                    )
                }
            }

            is ChatPlace.Info -> {
                val open = threads.firstOrNull { it.friend.id == shown.id }
                if (open != null) {
                    ChatInfoScreen(
                        thread = open,
                        backend = backend,
                        onBack = ::back,
                        onOpenProfile = { go(ChatPlace.Profile(open.friend.id)) },
                        onOpenMessage = { msgId ->
                            // Back to the conversation, on the message found.
                            val trimmed = places.dropLast(1).dropLastWhile { it is ChatPlace.Conversation && it.id == open.friend.id }
                            stack = (trimmed + ChatPlace.Conversation(open.friend.id, msgId)).joinToString("\n") { it.key() }
                        },
                        onPlayTrack = onPlayTrack,
                        onPlayAll = onPlayAll,
                        onPlayList = onPlayList,
                        onSavePlaylist = onSavePlaylist,
                        onDeleted = { reset(ChatPlace.Inbox) },
                    )
                }
            }

            is ChatPlace.Profile -> ChatProfileScreen(
                thread = shown.id?.let { id -> threads.firstOrNull { it.friend.id == id } },
                uid = null,
                own = shown.id == null,
                me = me,
                threads = threads,
                currentTrack = currentTrack,
                onBack = ::back,
                onMessage = { id -> go(ChatPlace.Conversation(id)) },
                onPlayTrack = onPlayTrack,
                onAddFriend = addFriend,
                onOpenFriends = { uid -> go(ChatPlace.Friends(uid)) },
                onOpenArtist = onOpenArtist,
                onEdit = { go(ChatPlace.Edit) },
                onPlayList = onPlayList,
                onSavePlaylist = onSavePlaylist,
                onSendPlaylist = { id, playlist ->
                    backend.send(id, "", playlist = playlist)
                    go(ChatPlace.Conversation(id))
                },
            )

            is ChatPlace.Person -> ChatProfileScreen(
                thread = null,
                uid = shown.uid,
                own = false,
                me = me,
                threads = threads,
                currentTrack = currentTrack,
                onBack = ::back,
                onMessage = {},
                onPlayTrack = onPlayTrack,
                onAddFriend = addFriend,
                onOpenFriends = { uid -> go(ChatPlace.Friends(uid)) },
                onOpenArtist = onOpenArtist,
                onEdit = {},
            )

            is ChatPlace.Friends -> ChatFriendsScreen(
                uid = shown.uid,
                ownerName = shown.uid?.let { uid -> threads.firstOrNull { it.friend.uid == uid }?.friend?.name },
                threads = threads,
                myUid = myUid,
                onBack = ::back,
                onOpenPerson = openPerson,
            )

            ChatPlace.Edit -> OnDarkSurface {
                org.sonora.android.ui.theme.WhiteSystemBars()
                ChatEditProfileScreen(
                    profile = me,
                    fallbackName = me?.name?.takeIf { it.isNotBlank() } ?: user?.name.orEmpty(),
                    fallbackPhoto = me?.photoUrl ?: user?.photoUrl,
                    seed = myUid,
                    onDone = ::back,
                )
            }

            ChatPlace.Inbox -> Inbox(
                threads = threads,
                backend = backend,
                myCode = myCode,
                signedIn = user != null || demo != null,
                myName = me?.name?.takeIf { it.isNotBlank() } ?: user?.name.orEmpty(),
                myUsername = me?.username.orEmpty(),
                myPhoto = me?.photoUrl ?: user?.photoUrl,
                myUid = myUid,
                currentTrack = currentTrack,
                onOpen = { id, focus -> go(ChatPlace.Conversation(id, focus)) },
                onOpenInfo = { go(ChatPlace.Info(it)) },
                onOpenProfile = { go(ChatPlace.Profile(it)) },
                onAddFriend = addFriend,
                onSignIn = signIn,
                signInError = signInError,
                onPlayTrack = onPlayTrack,
            )
        }
        }
    }
}

/** The page [place] as the [level]-th one opened: the same person's page can be open twice. */
private fun pageKey(level: Int, place: ChatPlace): String = "$level ${place.key()}"

private enum class InboxFilter { ALL, UNREAD, LISTENING }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Inbox(
    threads: List<ChatThread>,
    backend: ChatBackend,
    myCode: String,
    signedIn: Boolean,
    myName: String,
    myUsername: String,
    myPhoto: String?,
    myUid: String,
    currentTrack: Track?,
    onOpen: (String, String?) -> Unit,
    onOpenInfo: (String) -> Unit,
    onOpenProfile: (String?) -> Unit,
    onAddFriend: suspend (String, String) -> String?,
    onSignIn: () -> Unit,
    signInError: String?,
    onPlayTrack: (Track) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scheme = LocalBackgroundScheme.current
    var adding by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(InboxFilter.ALL) }
    var note by remember { mutableStateOf<ChatThread?>(null) }
    var writingNote by remember { mutableStateOf(false) }
    val sharing by ProfileStore.sharing.collectAsState()
    val myNote by remember(myUid) { ProfileStore.myNote() }.collectAsState(initial = null)
    val mutedIds by ChatNotifier.muted.collectAsState()
    LaunchedEffect(Unit) { ChatNotifier.loadMuted(context) }
    val now = rememberNow()

    val unreadThreadsCount = remember(threads) { threads.count { it.unread } }
    val liveThreadsCount = remember(threads, now) {
        threads.count { it.presence?.online(now) == true || it.presence?.listening(now) == true || it.listening?.live(now) == true }
    }

    // Search matches friend names/@usernames OR messages inside the conversation.
    val shown: List<Pair<ChatThread, org.sonora.android.chat.ChatMessage?>> = remember(threads, query, filter, now) {
        val q = query.trim().removePrefix("@")
        if (q.isNotEmpty()) {
            threads.mapNotNull { t ->
                val nameHit = t.friend.name.contains(q, ignoreCase = true) || t.friend.username?.contains(q, ignoreCase = true) == true
                val msgHit = t.messages.lastOrNull { m ->
                    m.text.contains(q, ignoreCase = true) ||
                        m.track?.let { it.title.contains(q, ignoreCase = true) || it.artist.contains(q, ignoreCase = true) } == true ||
                        m.playlist?.name?.contains(q, ignoreCase = true) == true
                }
                if (nameHit) t to null
                else if (msgHit != null) t to msgHit
                else null
            }
        } else {
            val base = when (filter) {
                InboxFilter.ALL -> threads
                InboxFilter.UNREAD -> threads.filter { it.unread }
                InboxFilter.LISTENING -> threads.filter {
                    it.presence?.online(now) == true || it.presence?.listening(now) == true || it.listening?.live(now) == true
                }
            }
            base.map { it to null }
        }
    }
    // Friends with a note (24 hours) or a song they play right now, newest first.
    val notes = remember(threads, now) {
        threads.filter { noteLine(it, now) != null }.sortedByDescending { noteAt(it, now) }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LocalBottomChromeInset.current + 8.dp)
    ) {
        item(key = "title") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = myUsername.takeIf { signedIn && it.isNotEmpty() } ?: stringResource(R.string.chat_title),
                    style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold, fontSize = 28.sp, letterSpacing = (-0.3).sp),
                    color = scheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() }
                )
                IconButton(onClick = { adding = true }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.PersonAdd, contentDescription = stringResource(R.string.chat_add_friend), tint = scheme.onBackground)
                }
                if (signedIn) {
                    val mine = stringResource(R.string.chat_my_profile)
                    IconButton(
                        onClick = { onOpenProfile(null) },
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { contentDescription = mine }
                    ) {
                        ProfileAvatar(myName, myPhoto, myUid, 30.dp)
                    }
                }
            }
        }
        item(key = "search") {
            SearchField(query, { query = it })
        }
        if (signedIn && query.isBlank()) {
            item(key = "notes") {
                NotesRow(
                    myName = myName,
                    myPhoto = myPhoto,
                    myUid = myUid,
                    myNote = myNote?.takeIf { it.fresh(now) },
                    myTrack = currentTrack.takeIf { sharing },
                    notes = notes,
                    now = now,
                    onMine = { writingNote = true },
                    onNote = { note = it }
                )
            }
        }
        if (!signedIn) {
            item(key = "sign_in") { SignInCard(onSignIn, signInError) }
            item(key = "code") { MyCodeCard(myCode) }
        }
        item(key = "messages_label") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)
            ) {
                Text(
                    text = stringResource(R.string.chat_messages),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp),
                    color = scheme.onBackground,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        if (threads.isNotEmpty() && query.isBlank()) {
            item(key = "filters") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(bottom = 8.dp)
                ) {
                    item {
                        FilterPill(
                            label = stringResource(R.string.chat_filter_all),
                            selected = filter == InboxFilter.ALL,
                            onClick = { filter = InboxFilter.ALL }
                        )
                    }
                    item {
                        FilterPill(
                            label = if (unreadThreadsCount > 0) "${stringResource(R.string.chat_filter_unread)} ($unreadThreadsCount)" else stringResource(R.string.chat_filter_unread),
                            selected = filter == InboxFilter.UNREAD,
                            onClick = { filter = InboxFilter.UNREAD }
                        )
                    }
                    item {
                        FilterPill(
                            label = if (liveThreadsCount > 0) "${stringResource(R.string.chat_filter_live)} ($liveThreadsCount)" else stringResource(R.string.chat_filter_live),
                            selected = filter == InboxFilter.LISTENING,
                            dot = liveThreadsCount > 0,
                            onClick = { filter = InboxFilter.LISTENING }
                        )
                    }
                }
            }
        }
        if (threads.isEmpty()) {
            item(key = "empty") { EmptyInbox(onAdd = { adding = true }) }
        } else if (shown.isEmpty()) {
            item(key = "empty_filter") {
                Text(
                    text = stringResource(if (query.isNotBlank()) R.string.chat_info_search_none else R.string.chat_filter_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onBackgroundSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 32.dp, vertical = 28.dp)
                )
            }
        }
        items(shown, key = { it.first.friend.id }) { (thread, matchedMessage) ->
            ThreadRow(
                thread = thread,
                now = now,
                muted = thread.friend.id in mutedIds,
                matchedMessage = matchedMessage,
                onClick = { onOpen(thread.friend.id, matchedMessage?.id) },
                onLongClick = { onOpenInfo(thread.friend.id) },
                modifier = Modifier.animateItem()
            )
        }
    }

    if (adding) {
        AddFriendDialog(
            onDismiss = { adding = false },
            onAdd = onAddFriend,
            myCode = myCode,
            myName = myName,
            myPhoto = myPhoto,
            myUid = myUid,
        )
    }
    note?.let { open ->
        // The friend's note as it is now (it may change, or end, while the sheet is open).
        val live = threads.firstOrNull { it.friend.id == open.friend.id } ?: open
        FriendNoteSheet(
            thread = live,
            now = now,
            onDismiss = { note = null },
            onPlay = { track ->
                note = null
                onPlayTrack(track)
            },
            onReply = { text, quote ->
                val at = live.noteNow(now)?.at ?: live.listening?.at ?: 0L
                backend.send(live.friend.id, text, null, org.sonora.android.chat.ChatReply("note-$at", quote, fromMe = false))
            },
            onOpenChat = {
                note = null
                onOpen(open.friend.id, null)
            },
            onOpenProfile = {
                note = null
                onOpenProfile(open.friend.id)
            },
            myUid = myUid,
        )
    }
    if (writingNote) {
        MyNoteSheet(
            current = myNote?.takeIf { it.fresh(System.currentTimeMillis()) },
            playing = currentTrack,
            onDismiss = { writingNote = false },
            friends = threads.map { it.friend },
        )
    }
}

@Composable
private fun FilterPill(label: String, selected: Boolean, dot: Boolean = false, onClick: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) ChatPink.copy(alpha = 0.22f) else scheme.onBackground.copy(alpha = 0.08f))
            .then(
                if (selected) Modifier.border(1.dp, ChatPink.copy(alpha = 0.7f), RoundedCornerShape(50))
                else Modifier
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp)
    ) {
        if (dot) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF34C759))
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium),
            color = if (selected) ChatPink else scheme.onBackground,
            maxLines = 1
        )
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    val scheme = LocalBackgroundScheme.current
    val hint = stringResource(R.string.chat_search)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(scheme.onBackground.copy(alpha = 0.08f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Search, contentDescription = null, tint = scheme.onBackgroundSecondary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text(hint, color = scheme.onBackgroundSecondary, style = MaterialTheme.typography.bodyLarge)
            }
            BasicTextField(
                value = query,
                onValueChange = onChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onBackground),
                cursorBrush = SolidColor(ChatPink),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = hint }
            )
        }
        if (query.isNotEmpty()) {
            Icon(
                Icons.Default.Close,
                contentDescription = stringResource(R.string.search_clear_query),
                tint = scheme.onBackgroundSecondary,
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .clickable { onChange("") }
            )
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun ThreadRow(
    thread: ChatThread,
    now: Long,
    muted: Boolean,
    matchedMessage: org.sonora.android.chat.ChatMessage?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = LocalBackgroundScheme.current
    val haptics = rememberLFlyHaptics()
    val interaction = remember { MutableInteractionSource() }
    val infoLabel = stringResource(R.string.chat_info)
    val last = matchedMessage ?: thread.messages.lastOrNull()
    val unread = thread.unread
    val unreadCount = thread.unreadCount
    val typing = thread.typing(now)
    val noteOn = thread.listening.fresh(now) != null
    Row(
        modifier = modifier
            .fillMaxWidth()
            .pressScale(interaction)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = {
                    haptics.play(Haptic.LongPress)
                    onLongClick()
                },
                onLongClickLabel = infoLabel
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            ProfileAvatar(thread.friend.name, thread.friend.photoUrl, thread.friend.id, 58.dp, ring = noteOn)
            PresenceBadge(thread.presence, now, 18.dp, Modifier.align(Alignment.BottomEnd))
        }
        Spacer(Modifier.size(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = thread.friend.name,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 15.sp
                    ),
                    color = scheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (muted) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        Icons.Default.NotificationsOff,
                        contentDescription = stringResource(R.string.chat_muted_label),
                        tint = scheme.onBackgroundTertiary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
            val preview = when {
                matchedMessage != null -> {
                    val body = matchedMessage.text.ifBlank {
                        when {
                            matchedMessage.playlist != null -> stringResource(R.string.chat_sent_playlist, matchedMessage.playlist.name)
                            matchedMessage.track != null -> stringResource(R.string.chat_sent_song, matchedMessage.track.title)
                            else -> ""
                        }
                    }
                    val who = if (matchedMessage.fromMe) stringResource(R.string.chat_you_prefix, body) else body
                    "$who · ${ago(matchedMessage.sentAt, now)}"
                }
                typing -> stringResource(R.string.chat_typing)
                last == null -> stringResource(R.string.chat_say_hi)
                thread.lastSeen != null -> stringResource(R.string.chat_seen_ago, ago(thread.friendReadAt, now))
                else -> {
                    val body = when {
                        last.audio != null && last.text.isBlank() ->
                            stringResource(R.string.chat_voice_preview, VoiceNotePlayer.formatDuration(last.audioDurationMs))
                        last.image != null && last.text.isBlank() -> stringResource(R.string.chat_photo)
                        last.playlist != null && last.text.isBlank() -> stringResource(R.string.chat_sent_playlist, last.playlist.name)
                        last.track != null && last.text.isBlank() -> stringResource(R.string.chat_sent_song, last.track.title)
                        else -> last.text
                    }
                    val who = if (last.fromMe) stringResource(R.string.chat_you_prefix, body) else body
                    "$who · ${ago(last.sentAt, now)}"
                }
            }
            Text(
                text = preview,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (unread || typing) FontWeight.SemiBold else FontWeight.Normal,
                    fontSize = 14.sp
                ),
                color = when {
                    matchedMessage != null -> ChatPink
                    typing || unread -> scheme.onBackground
                    else -> scheme.onBackgroundSecondary
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = unread,
            enter = androidx.compose.animation.scaleIn(androidx.compose.animation.core.spring(dampingRatio = 0.45f)),
            exit = androidx.compose.animation.scaleOut()
        ) {
            Box(
                contentAlignment = Alignment.Center,
                // It grows with large text: a fixed height cut the number.
                modifier = Modifier
                    .padding(start = 10.dp)
                    .defaultMinSize(minWidth = 22.dp, minHeight = 22.dp)
                    .clip(CircleShape)
                    .background(if (muted) scheme.onBackgroundTertiary else ChatPink)
                    .padding(horizontal = 6.dp)
            ) {
                Text(
                    text = if (unreadCount > 9) "9+" else unreadCount.coerceAtLeast(1).toString(),
                    color = Color.White,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun EmptyInbox(onAdd: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = stringResource(R.string.chat_empty_title),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = scheme.onBackground
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.chat_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onBackgroundSecondary,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = onAdd) {
            Text(stringResource(R.string.chat_add_friend), color = ChatPink, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun SignInCard(onSignIn: () -> Unit, error: String?) {
    val scheme = LocalBackgroundScheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(ChatPink.copy(alpha = 0.16f))
            .padding(16.dp)
    ) {
        Text(
            text = stringResource(R.string.chat_sign_in_title),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = scheme.onBackground
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.chat_sign_in_body),
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onBackgroundSecondary
        )
        Spacer(Modifier.height(10.dp))
        Button(onClick = onSignIn) { Text(stringResource(R.string.account_sign_in_google)) }
        error?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun MyCodeCard(code: String) {
    val scheme = LocalBackgroundScheme.current
    val clipboard = LocalClipboardManager.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(scheme.glassTint)
            .padding(16.dp)
    ) {
        Text(stringResource(R.string.chat_my_code), style = MaterialTheme.typography.labelMedium, color = scheme.onBackgroundSecondary)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = code.ifBlank { "…" },
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 2.sp),
                color = scheme.onBackground,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { clipboard.setText(AnnotatedString(code)) }) {
                Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.chat_copy_code), tint = scheme.onBackgroundSecondary)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.chat_offline_note), style = MaterialTheme.typography.bodySmall, color = scheme.onBackgroundTertiary)
    }
}

/**
 * Unified sheet for adding a friend (scan QR / enter code) AND showing your own QR & friend code
 * right there so two friends together can connect in seconds. It stays open until [onAdd] is done:
 * what [onAdd] says went wrong shows under the code, with the name and the code still there.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddFriendDialog(
    onDismiss: () -> Unit,
    onAdd: suspend (String, String) -> String?,
    myCode: String = "",
    myName: String = "",
    myPhoto: String? = null,
    myUid: String = "",
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    // Kept if the phone turns, as it often does for the scanner.
    var tab by rememberSaveable { mutableStateOf(0) } // 0 = Add friend, 1 = My code/QR
    var name by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scanPrompt = stringResource(R.string.chat_scan_prompt)
    val notAFriend = stringResource(R.string.chat_scan_not_a_friend)
    val copiedMsg = stringResource(R.string.chat_copied)
    val shareText = stringResource(R.string.profile_share_text, myCode)
    val scan = rememberLauncherForActivityResult(ScanContract()) { result ->
        // Null contents: the scanner was closed without reading anything.
        if (result.contents == null) return@rememberLauncherForActivityResult
        val found = FriendLink.parse(result.contents)
        problem = if (found == null) notAFriend else null
        found?.let { (c, n) ->
            code = c
            if (name.isBlank() && n != null) name = n
        }
        tab = 0
    }
    val valid = name.isNotBlank() && code.count { it.isLetterOrDigit() } == 8
    val qr = remember(myCode, myName) { if (myCode.isBlank()) null else qrBitmap(FriendLink.toUri(myCode, myName)) }

    DarkSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF1A1A1E),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.chat_add_friend),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = Color.White,
            )
            if (myCode.isNotBlank()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .padding(4.dp)
                ) {
                    listOf(
                        stringResource(R.string.chat_add_friend_tab_add),
                        stringResource(R.string.chat_add_friend_tab_mine)
                    ).forEachIndexed { idx, label ->
                        val selected = tab == idx
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) ChatPink else Color.Transparent)
                                .clickable { tab = idx }
                                .padding(vertical = 9.dp)
                        ) {
                            Text(
                                text = label,
                                color = if (selected) Color.White else Color.White.copy(alpha = 0.7f),
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 14.sp,
                            )
                        }
                    }
                }
            }

            if (tab == 0) {
                Text(
                    stringResource(R.string.chat_add_friend_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.7f)
                )
                OutlinedButton(
                    onClick = {
                        scan.launch(
                            ScanOptions()
                                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                .setPrompt(scanPrompt)
                                .setBeepEnabled(false)
                                .setOrientationLocked(false)
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.chat_scan_qr))
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.chat_friend_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = {
                        code = it.uppercase().take(9)
                        problem = null
                    },
                    label = { Text(stringResource(R.string.chat_friend_code)) },
                    placeholder = { Text("K7M2-QX9P") },
                    singleLine = true,
                    textStyle = TextStyle(fontFamily = LFlyFont, letterSpacing = 1.sp),
                    isError = problem != null,
                    modifier = Modifier.fillMaxWidth()
                )
                problem?.let {
                    Text(it, color = Color(0xFFFF6B6B), style = MaterialTheme.typography.bodySmall)
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                ) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.tiktok_close))
                    }
                    Button(
                        onClick = {
                            busy = true
                            problem = null
                            scope.launch {
                                val wrong = onAdd(name, code)
                                busy = false
                                if (wrong == null) onDismiss() else problem = wrong
                            }
                        },
                        enabled = valid && !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = ChatPink, contentColor = Color.White),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (busy) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        else Text(stringResource(R.string.chat_add), fontWeight = FontWeight.Bold)
                    }
                }
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color.White)
                            .padding(18.dp)
                    ) {
                        if (qr != null) {
                            Image(qr, contentDescription = stringResource(R.string.profile_qr), modifier = Modifier.size(196.dp))
                        }
                        if (myName.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ProfileAvatar(myName, myPhoto, myUid, 26.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(myName, color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        myCode,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = 2.sp),
                        color = Color.White,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(myCode))
                                Toast.makeText(context, copiedMsg, Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.chat_copy_code))
                        }
                        Button(
                            onClick = {
                                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareText)
                                context.startActivity(Intent.createChooser(send, null))
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ChatPink, contentColor = Color.White),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.profile_share_link))
                        }
                    }
                }
            }
        }
    }
}

/** The QR icon, for the share-profile button. */
internal val QrIcon = Icons.Default.QrCode2

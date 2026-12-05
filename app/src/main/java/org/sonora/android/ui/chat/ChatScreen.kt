package org.sonora.android.ui.chat

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import org.sonora.android.chat.TaggedArtist
import org.sonora.android.ui.theme.LocalMotionPreferences
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
import org.sonora.android.ui.theme.pressScale

/** Where the Chat tab was left, while the app runs. */
private object ChatNavMemory {
    val stack = mutableStateOf("")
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
    var addError by remember { mutableStateOf<String?>(null) }
    val unknownCode = stringResource(R.string.chat_unknown_code)
    val reduceMotion = LocalMotionPreferences.current.reduceMotion

    // A small back stack: a profile opened from a conversation goes back to it. Kept outside
    // the screen, so coming back from an artist opened on a profile lands on that profile.
    var stack by ChatNavMemory.stack
    val places = stack.split('\n').filter { it.isNotEmpty() }.map { ChatPlace.of(it) }
    val place = places.lastOrNull() ?: ChatPlace.Inbox
    fun go(to: ChatPlace) { stack = (places + to).joinToString("\n") { it.key() } }
    fun back() { stack = places.dropLast(1).joinToString("\n") { it.key() } }
    fun reset(to: ChatPlace) { stack = to.key() }

    val addFriend: (String, String) -> Unit = { name, code ->
        addError = null
        scope.launch {
            backend.addFriend(name, code)
                .onSuccess { reset(ChatPlace.Conversation(it.id)) }
                .onFailure { addError = unknownCode }
        }
    }
    val signIn: () -> Unit = {
        (context as? android.app.Activity)?.let { activity -> scope.launch { LFlyAccount.signIn(activity) } }
    }
    val openPerson: (String) -> Unit = { uid ->
        when {
            uid == myUid -> go(ChatPlace.Profile(null))
            else -> threads.firstOrNull { it.friend.uid == uid }
                ?.let { go(ChatPlace.Profile(it.friend.id)) }
                ?: go(ChatPlace.Person(uid))
        }
    }

    if (place != ChatPlace.Inbox) BackHandler { back() }
    // Deeper places slide in from the side, as on Instagram; going back slides them out.
    val depth = places.size
    androidx.compose.animation.AnimatedContent(
        targetState = place to depth,
        transitionSpec = {
            if (reduceMotion) {
                androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(0)) togetherWith
                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(0))
            } else {
                val forward = targetState.second >= initialState.second
                val spec = androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(320, easing = androidx.compose.animation.core.FastOutSlowInEasing)
                if (forward) {
                    (androidx.compose.animation.slideInHorizontally(spec) { it } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220))) togetherWith
                        (androidx.compose.animation.slideOutHorizontally(spec) { -it / 4 } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(220)))
                } else {
                    (androidx.compose.animation.slideInHorizontally(spec) { -it / 4 } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220))) togetherWith
                        (androidx.compose.animation.slideOutHorizontally(spec) { it } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(220)))
                }
            }
        },
        contentKey = { it.first.key() },
        label = "chatPlace",
        modifier = modifier
    ) { (shown, _) ->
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

            ChatPlace.Edit -> ChatEditProfileScreen(
                profile = me,
                fallbackName = me?.name?.takeIf { it.isNotBlank() } ?: user?.name.orEmpty(),
                fallbackPhoto = me?.photoUrl ?: user?.photoUrl,
                seed = myUid,
                onDone = ::back,
            )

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
                addError = addError,
                onOpen = { go(ChatPlace.Conversation(it)) },
                onOpenInfo = { go(ChatPlace.Info(it)) },
                onOpenProfile = { go(ChatPlace.Profile(it)) },
                onAddFriend = addFriend,
                onSignIn = signIn,
                onPlayTrack = onPlayTrack,
            )
        }
    }
}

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
    addError: String?,
    onOpen: (String) -> Unit,
    onOpenInfo: (String) -> Unit,
    onOpenProfile: (String?) -> Unit,
    onAddFriend: (String, String) -> Unit,
    onSignIn: () -> Unit,
    onPlayTrack: (Track) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = LocalBackgroundScheme.current
    var adding by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var note by remember { mutableStateOf<ChatThread?>(null) }
    val sharing by ProfileStore.sharing.collectAsState()
    val now = rememberNow()
    val shown = remember(threads, query) {
        val q = query.trim().removePrefix("@")
        if (q.isEmpty()) threads
        else threads.filter { t ->
            t.friend.name.contains(q, ignoreCase = true) || t.friend.username?.contains(q, ignoreCase = true) == true
        }
    }
    val notes = remember(threads, now) {
        threads.filter { it.listening.fresh(now) != null }.sortedByDescending { it.listening!!.at }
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
                    style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold, fontSize = 26.sp, letterSpacing = (-0.3).sp),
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
                    IconButton(onClick = { onOpenProfile(null) }, modifier = Modifier.size(48.dp)) {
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
                    myTrack = currentTrack.takeIf { sharing },
                    notes = notes,
                    now = now,
                    onMine = { onOpenProfile(null) },
                    onNote = { note = it }
                )
            }
        }
        if (!signedIn) {
            item(key = "sign_in") { SignInCard(onSignIn) }
            item(key = "code") { MyCodeCard(myCode) }
        }
        if (addError != null) {
            item(key = "add_error") {
                Text(
                    text = addError,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                )
            }
        }
        item(key = "messages_label") {
            Text(
                text = stringResource(R.string.chat_messages),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp),
                color = scheme.onBackground,
                modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 6.dp)
            )
        }
        if (threads.isEmpty()) {
            item(key = "empty") { EmptyInbox(onAdd = { adding = true }) }
        }
        items(shown, key = { it.friend.id }) { thread ->
            ThreadRow(
                thread, now,
                onClick = { onOpen(thread.friend.id) },
                onLongClick = { onOpenInfo(thread.friend.id) },
                modifier = Modifier.animateItem()
            )
        }
    }

    if (adding) {
        AddFriendDialog(
            onDismiss = { adding = false },
            onAdd = { name, code ->
                adding = false
                onAddFriend(name, code)
            }
        )
    }
    note?.let { open ->
        NoteSheet(
            thread = open,
            onDismiss = { note = null },
            onPlay = { track ->
                note = null
                onPlayTrack(track)
            },
            onMessage = {
                note = null
                onOpen(open.friend.id)
            }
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
            .clip(RoundedCornerShape(12.dp))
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
    }
}

/** The friends' notes: the song each one is listening to, above their photo. Ours comes first. */
@Composable
private fun NotesRow(
    myName: String,
    myPhoto: String?,
    myUid: String,
    myTrack: Track?,
    notes: List<ChatThread>,
    now: Long,
    onMine: () -> Unit,
    onNote: (ChatThread) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(top = 6.dp)
    ) {
        item(key = "me") {
            NoteItem(
                note = myTrack?.let { "♪ " + it.title } ?: stringResource(R.string.chat_note_share),
                faint = myTrack == null,
                label = stringResource(R.string.chat_note_yours),
                avatar = { ProfileAvatar(myName, myPhoto, myUid, 64.dp) },
                badge = myTrack == null,
                onClick = onMine
            )
        }
        items(notes, key = { it.friend.id }) { thread ->
            val listening = thread.listening!!
            NoteItem(
                note = "♪ " + listening.track.title,
                faint = false,
                label = thread.friend.name,
                sub = if (listening.live(now)) stringResource(R.string.chat_time_now) else ago(listening.at, now),
                avatar = { ProfileAvatar(thread.friend.name, thread.friend.photoUrl, thread.friend.id, 64.dp, ring = true) },
                onClick = { onNote(thread) }
            )
        }
    }
}

@Composable
private fun NoteItem(
    note: String,
    faint: Boolean,
    label: String,
    avatar: @Composable () -> Unit,
    onClick: () -> Unit,
    sub: String? = null,
    badge: Boolean = false,
) {
    val scheme = LocalBackgroundScheme.current
    val interaction = remember { MutableInteractionSource() }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(84.dp)
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(vertical = 4.dp)
    ) {
        // The note: a small bubble above the photo, as on Instagram.
        Box(
            modifier = Modifier
                .widthIn(max = 84.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(scheme.onBackground.copy(alpha = if (faint) 0.06f else 0.12f))
                .padding(horizontal = 8.dp, vertical = 5.dp)
        ) {
            Text(
                text = note,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 13.sp),
                color = if (faint) scheme.onBackgroundSecondary else scheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
        Spacer(Modifier.height(4.dp))
        Box {
            avatar()
            if (badge) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(scheme.gradient.last())
                        .padding(2.dp)
                        .clip(CircleShape)
                        .background(scheme.onBackground),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = scheme.gradient.last(), modifier = Modifier.size(14.dp))
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onBackgroundSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (sub != null) {
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = scheme.onBackgroundTertiary,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoteSheet(
    thread: ChatThread,
    onDismiss: () -> Unit,
    onPlay: (Track) -> Unit,
    onMessage: () -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    val listening: NowListening = thread.listening ?: return
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF151517),
        contentColor = Color.White,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 36.dp)
        ) {
            ProfileAvatar(thread.friend.name, thread.friend.photoUrl, thread.friend.id, 44.dp)
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(if (listening.live(System.currentTimeMillis())) R.string.chat_note_listening_now else R.string.chat_note_listened, thread.friend.name),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.75f)
            )
            Spacer(Modifier.height(16.dp))
            AsyncImage(
                model = listening.track.artworkUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(200.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White.copy(alpha = 0.08f))
            )
            Spacer(Modifier.height(14.dp))
            Text(listening.track.title, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
            Text(listening.track.artist, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.7f), maxLines = 1)
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { onPlay(listening.track) },
                    colors = ButtonDefaults.buttonColors(containerColor = ChatPink, contentColor = Color.White),
                    modifier = Modifier.weight(1f)
                ) { Text(stringResource(R.string.chat_note_play), fontWeight = FontWeight.SemiBold) }
                OutlinedButton(onClick = onMessage, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.chat_note_reply), color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun ThreadRow(thread: ChatThread, now: Long, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = LocalBackgroundScheme.current
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val infoLabel = stringResource(R.string.chat_info)
    val last = thread.messages.lastOrNull()
    val unread = thread.unread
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
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                },
                onLongClickLabel = infoLabel
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ProfileAvatar(thread.friend.name, thread.friend.photoUrl, thread.friend.id, 58.dp, ring = noteOn)
        Spacer(Modifier.size(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = thread.friend.name,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 15.sp
                ),
                color = scheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val preview = when {
                typing -> stringResource(R.string.chat_typing)
                last == null -> stringResource(R.string.chat_say_hi)
                thread.lastSeen != null -> stringResource(R.string.chat_seen_ago, ago(thread.friendReadAt, now))
                else -> {
                    val body = if (last.track != null && last.text.isBlank()) {
                        stringResource(R.string.chat_sent_song, last.track.title)
                    } else last.text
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
                modifier = Modifier
                    .padding(start = 10.dp)
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(ChatPink)
            )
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
private fun SignInCard(onSignIn: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(18.dp))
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
            .clip(RoundedCornerShape(18.dp))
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

/** Adds a friend by their code, typed or scanned from their profile's QR code. */
@Composable
internal fun AddFriendDialog(onDismiss: () -> Unit, onAdd: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    val scanPrompt = stringResource(R.string.chat_scan_prompt)
    val scan = rememberLauncherForActivityResult(ScanContract()) { result ->
        FriendLink.parse(result.contents)?.let { (c, n) ->
            code = c
            if (name.isBlank() && n != null) name = n
        }
    }
    val valid = name.isNotBlank() && code.count { it.isLetterOrDigit() } == 8
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_add_friend)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.chat_add_friend_hint), style = MaterialTheme.typography.bodyMedium)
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
                    onValueChange = { code = it.uppercase().take(9) },
                    label = { Text(stringResource(R.string.chat_friend_code)) },
                    placeholder = { Text("K7M2-QX9P") },
                    singleLine = true,
                    textStyle = TextStyle(letterSpacing = 1.sp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(name, code) }, enabled = valid) { Text(stringResource(R.string.chat_add)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.tiktok_close)) }
        }
    )
}

/** The QR icon, for the share-profile button. */
internal val QrIcon = Icons.Default.QrCode2

package org.sonora.android.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.runtime.mutableIntStateOf
import org.sonora.android.ui.theme.LocalMotionPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.chat.ChatBackend
import org.sonora.android.chat.ChatDelivery
import org.sonora.android.chat.ChatMessage
import org.sonora.android.chat.ChatReply
import org.sonora.android.chat.SharedPlaylist
import org.sonora.android.chat.ChatThread
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.theme.LocalBackgroundScheme
import kotlin.math.roundToInt

/** Messages from one side this close together share a group: one photo, tight corners. */
private const val GROUP_MS = 3 * 60_000L

/** A gap this long between two messages puts the time between them. */
private const val SEPARATOR_MS = 60 * 60_000L

/** One line of the conversation: a time between messages, or a message in its group. */
private sealed interface ConvRow {
    val key: String

    data class Time(val at: Long) : ConvRow {
        override val key get() = "t$at"
    }

    data class Msg(val message: ChatMessage, val first: Boolean, val last: Boolean) : ConvRow {
        override val key get() = message.id
    }
}

/** The conversation's lines: messages grouped by sender, a time wherever an hour went by. */
private fun rowsOf(messages: List<ChatMessage>): List<ConvRow> {
    val rows = ArrayList<ConvRow>(messages.size + 8)
    messages.forEachIndexed { i, m ->
        val prev = messages.getOrNull(i - 1)
        val next = messages.getOrNull(i + 1)
        if (prev == null || m.sentAt - prev.sentAt > SEPARATOR_MS) rows += ConvRow.Time(m.sentAt)
        val first = prev == null || prev.fromMe != m.fromMe || m.sentAt - prev.sentAt > GROUP_MS
        val last = next == null || next.fromMe != m.fromMe || next.sentAt - m.sentAt > GROUP_MS
        rows += ConvRow.Msg(m, first, last)
    }
    return rows
}

@Composable
internal fun ChatConversation(
    thread: ChatThread,
    backend: ChatBackend,
    currentTrack: Track?,
    focus: String?,
    onBack: () -> Unit,
    onOpenInfo: () -> Unit,
    onPlayTrack: (Track) -> Unit,
    onPlayList: (List<Track>, Int) -> Unit = { list, i -> list.getOrNull(i)?.let(onPlayTrack) },
    onSavePlaylist: (SharedPlaylist) -> Unit = {},
    myPlaylists: List<org.sonora.android.data.Playlist> = emptyList(),
    modifier: Modifier = Modifier
) {
    val scheme = LocalBackgroundScheme.current
    val reduceMotion = LocalMotionPreferences.current.reduceMotion
    val friendId = thread.friend.id
    // Messages already here when the conversation opened stay still; new ones pop in.
    val initialIds = remember(friendId) { thread.messages.mapTo(HashSet()) { it.id } }
    var highlight by remember(friendId, focus) { mutableStateOf(focus) }
    var draft by rememberSaveable(friendId) { mutableStateOf("") }
    var attach by remember(friendId) { mutableStateOf<Track?>(null) }
    var replyTo by remember(friendId) { mutableStateOf<ChatReply?>(null) }
    var photo by remember(friendId) { mutableStateOf<String?>(null) }
    var attachList by remember(friendId) { mutableStateOf<SharedPlaylist?>(null) }
    var picking by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<Pair<SharedPlaylist, Boolean>?>(null) }
    val photoLabel = stringResource(R.string.chat_photo)
    val photoFailed = stringResource(R.string.profile_photo_failed)
    val toastContext = androidx.compose.ui.platform.LocalContext.current
    val picker = rememberPhotoPicker(
        onPhoto = { photo = it },
        onFailed = { android.widget.Toast.makeText(toastContext, photoFailed, android.widget.Toast.LENGTH_SHORT).show() }
    )
    val listState = rememberLazyListState()
    val rows = remember(thread.messages) { rowsOf(thread.messages) }
    val typingAt = thread.friendTypingAt
    val now = rememberNow(if (typingAt > 0) 1_000L else 30_000L)
    val typing = thread.typing(now)
    val currentBackend by rememberUpdatedState(backend)

    // Seen: the conversation is read while it is open, and every message arriving in it.
    LaunchedEffect(friendId, thread.messages.lastOrNull()?.id, thread.myReadAt) { backend.markRead(friendId) }
    DisposableEffect(friendId) { onDispose { currentBackend.setTyping(friendId, false) } }
    // While this conversation is on screen its messages need no notification.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(friendId, lifecycle) {
        val watcher = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> org.sonora.android.chat.ChatNotifier.onScreen = friendId
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> if (org.sonora.android.chat.ChatNotifier.onScreen == friendId) org.sonora.android.chat.ChatNotifier.onScreen = null
                else -> Unit
            }
        }
        lifecycle.addObserver(watcher)
        onDispose {
            lifecycle.removeObserver(watcher)
            if (org.sonora.android.chat.ChatNotifier.onScreen == friendId) org.sonora.android.chat.ChatNotifier.onScreen = null
        }
    }
    // A message found by searching: brought into view and lit for a moment.
    LaunchedEffect(friendId, focus) {
        if (focus == null) return@LaunchedEffect
        val index = rows.indexOfFirst { it.key == focus }
        if (index >= 0) listState.scrollToItem(index, scrollOffset = -200)
        kotlinx.coroutines.delay(1_600)
        highlight = null
    }
    LaunchedEffect(rows.size, typing) {
        if (focus != null && highlight != null) return@LaunchedEffect
        val count = listState.layoutInfo.totalItemsCount
        if (count > 0) {
            if (reduceMotion) listState.scrollToItem(count - 1) else listState.animateScrollToItem(count - 1)
        }
    }

    // Above the bar while typing nothing, above the keyboard while typing: never both stacked.
    val imeBottom = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val chromeBottom = LocalBottomChromeInset.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(bottom = maxOf(imeBottom, chromeBottom))
    ) {
        ConversationHeader(thread, typing, onBack, onOpenInfo)
        if (!backend.connected) {
            Text(
                text = stringResource(R.string.chat_waiting_banner),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onBackgroundSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(scheme.glassTint)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
        val seen = thread.lastSeen
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp)
        ) {
            if (thread.messages.isEmpty()) {
                item(key = "intro") { ConversationIntro(thread, onOpenInfo) }
            }
            items(rows, key = { it.key }) { row ->
                when (row) {
                    is ConvRow.Time -> Text(
                        text = separatorTime(row.at),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = scheme.onBackgroundSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .animateItem(fadeInSpec = null, fadeOutSpec = null)
                            .fillMaxWidth()
                            .padding(top = 14.dp, bottom = 8.dp)
                    )

                    is ConvRow.Msg -> MessageRow(
                        row = row,
                        thread = thread,
                        seen = seen?.id == row.message.id,
                        isNew = row.message.id !in initialIds && !reduceMotion,
                        highlight = highlight == row.message.id,
                        reduceMotion = reduceMotion,
                        modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                        onHeart = { backend.toggleHeart(friendId, row.message.id) },
                        onReply = {
                            replyTo = ChatReply(
                                id = row.message.id,
                                text = row.message.text.ifBlank {
                                    when {
                                        row.message.image != null -> photoLabel
                                        row.message.playlist != null -> "🎵 " + row.message.playlist.name
                                        else -> row.message.track?.let { "♪ " + it.title }.orEmpty()
                                    }
                                },
                                fromMe = row.message.fromMe
                            )
                        },
                        onPlayTrack = onPlayTrack,
                        onOpenPlaylist = { opened = it to row.message.fromMe },
                        onPlayPlaylist = { onPlayList(it.tracks, 0) },
                    )
                }
            }
            if (typing) {
                item(key = "typing") { TypingRow(thread, Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)) }
            }
        }
        // The strips above the composer slide up from it, and back down.
        var lastReply by remember { mutableStateOf<ChatReply?>(null) }
        if (replyTo != null) lastReply = replyTo
        AnimatedVisibility(visible = replyTo != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            lastReply?.let { r ->
                ComposerStrip(
                    title = if (r.fromMe) stringResource(R.string.chat_replying_yourself) else stringResource(R.string.chat_replying_to, thread.friend.name),
                    body = r.text,
                    onClose = { replyTo = null }
                )
            }
        }
        var lastAttach by remember { mutableStateOf<Track?>(null) }
        if (attach != null) lastAttach = attach
        AnimatedVisibility(visible = attach != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            lastAttach?.let { track ->
                ComposerStrip(
                    title = stringResource(R.string.chat_share_playing),
                    body = track.title + " · " + track.artist,
                    cover = track.artworkUrl,
                    onClose = { attach = null }
                )
            }
        }
        var lastPhoto by remember { mutableStateOf<String?>(null) }
        if (photo != null) lastPhoto = photo
        AnimatedVisibility(visible = photo != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            lastPhoto?.let { p ->
                ComposerStrip(
                    title = photoLabel,
                    body = stringResource(R.string.chat_photo_ready),
                    cover = remember(p) { photoModel(p) },
                    onClose = { photo = null }
                )
            }
        }
        var lastList by remember { mutableStateOf<SharedPlaylist?>(null) }
        if (attachList != null) lastList = attachList
        AnimatedVisibility(visible = attachList != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            lastList?.let { p ->
                ComposerStrip(
                    title = "🎵 " + p.name,
                    body = stringResource(R.string.chat_photo_ready),
                    cover = p.shownCover,
                    onClose = { attachList = null }
                )
            }
        }
        Composer(
            draft = draft,
            onDraft = {
                draft = it
                backend.setTyping(friendId, it.isNotBlank())
            },
            canAttach = currentTrack != null,
            onAttach = { attach = currentTrack },
            onPickPlaylist = { picking = true },
            onSend = { text ->
                backend.send(friendId, text, attach, replyTo, photo, attachList)
                draft = ""
                attach = null
                replyTo = null
                photo = null
                attachList = null
            },
            hasAttachment = attach != null || photo != null || attachList != null,
            onCamera = picker.takePhoto,
            onGallery = picker.pickGallery,
        )
    }
    if (picking) {
        PlaylistPickerSheet(myPlaylists, onDismiss = { picking = false }) { p ->
            attachList = SharedPlaylist.of(p.name, p.coverUrl, p.tracks)
            picking = false
        }
    }
    opened?.let { (p, mine) ->
        SharedPlaylistSheet(
            playlist = p,
            from = if (mine) null else thread.friend.name,
            onDismiss = { opened = null },
            onPlay = { i -> onPlayList(p.tracks, i) },
            onSave = { onSavePlaylist(p) },
        )
    }
}

@Composable
private fun ConversationHeader(thread: ChatThread, typing: Boolean, onBack: () -> Unit, onOpenInfo: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    val friend = thread.friend
    val now = rememberNow()
    val listening = thread.listening.fresh(now)
    val presence = presenceText(thread.presence, now)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.chat_back), tint = scheme.onBackground)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onOpenInfo)
                .padding(vertical = 4.dp)
        ) {
            Box {
                ProfileAvatar(friend.name, friend.photoUrl, friend.id, 38.dp, ring = listening != null)
                PresenceBadge(thread.presence, now, 14.dp, Modifier.align(Alignment.BottomEnd))
            }
            Spacer(Modifier.size(10.dp))
            Column {
                Text(
                    text = friend.name,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp),
                    color = scheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val live = listening?.takeIf { it.live(now) }
                val sub = when {
                    typing -> stringResource(R.string.chat_typing)
                    thread.presence?.listening(now) == true && live != null ->
                        stringResource(R.string.chat_presence_music_track, live.track.title + " · " + live.track.artist)
                    live != null && presence != null -> presence + " · ♪ " + live.track.title
                    live != null -> "♪ " + live.track.title + " · " + live.track.artist
                    presence != null -> presence
                    friend.username != null -> "@" + friend.username
                    else -> friend.code
                }
                Text(
                    text = sub,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (typing) scheme.onBackground else scheme.onBackgroundSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        IconButton(onClick = onOpenInfo) {
            Icon(Icons.Default.Info, contentDescription = stringResource(R.string.chat_info), tint = scheme.onBackground)
        }
    }
}

/** Before the first message: the friend's photo and name, big, as on Instagram. */
@Composable
private fun ConversationIntro(thread: ChatThread, onOpenInfo: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 28.dp)
    ) {
        ProfileAvatar(thread.friend.name, thread.friend.photoUrl, thread.friend.id, 96.dp)
        Spacer(Modifier.height(10.dp))
        Text(thread.friend.name, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = scheme.onBackground)
        thread.friend.username?.let {
            Text("@$it · LFly", style = MaterialTheme.typography.bodyMedium, color = scheme.onBackgroundSecondary)
        }
        run {
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.chat_info),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = scheme.onBackground,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(scheme.onBackground.copy(alpha = 0.1f))
                    .clickable(onClick = onOpenInfo)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
    }
}

@Composable
private fun MessageRow(
    row: ConvRow.Msg,
    thread: ChatThread,
    seen: Boolean,
    isNew: Boolean,
    highlight: Boolean,
    reduceMotion: Boolean,
    onHeart: () -> Unit,
    onReply: () -> Unit,
    onPlayTrack: (Track) -> Unit,
    onOpenPlaylist: (SharedPlaylist) -> Unit,
    onPlayPlaylist: (SharedPlaylist) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = LocalBackgroundScheme.current
    val message = row.message
    // A new message springs up from its side; one found by search glows for a moment.
    val pop = remember(message.id) { Animatable(if (isNew) 0f else 1f) }
    LaunchedEffect(message.id) { if (pop.value < 1f) pop.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 380f)) }
    val glow by androidx.compose.animation.core.animateFloatAsState(if (highlight) 1f else 0f, tween(450), label = "found")
    // The big heart over the bubble, each time a heart is put on it.
    var burst by remember(message.id) { mutableIntStateOf(0) }
    val heart: () -> Unit = {
        if (!message.heartByMe && !reduceMotion) burst++
        onHeart()
    }
    val mine = message.fromMe
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val drag = remember { Animatable(0f) }
    val trigger = with(density) { 64.dp.toPx() }
    val max = with(density) { 96.dp.toPx() }
    val replyLabel = stringResource(R.string.chat_reply)
    val heartLabel = stringResource(R.string.chat_heart)
    var armed by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = if (row.first) 8.dp else 2.dp)
            .graphicsLayer {
                val p = pop.value
                alpha = p.coerceIn(0f, 1f)
                scaleX = 0.8f + 0.2f * p
                scaleY = 0.8f + 0.2f * p
                translationY = (1f - p) * 24.dp.toPx()
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(if (mine) 1f else 0f, 1f)
            }
            .background(ChatPink.copy(alpha = 0.18f * glow), RoundedCornerShape(16.dp))
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(replyLabel) { onReply(); true },
                    CustomAccessibilityAction(heartLabel) { heart(); true },
                )
            }
            // Swipe right to reply, as on Instagram.
            .pointerInput(message.id) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        if (drag.value >= trigger) onReply()
                        armed = false
                        scope.launch { drag.animateTo(0f, spring(dampingRatio = 0.7f)) }
                    },
                    onDragCancel = {
                        armed = false
                        scope.launch { drag.animateTo(0f) }
                    },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        val next = (drag.value + amount * 0.6f).coerceIn(0f, max)
                        if (!armed && next >= trigger) {
                            armed = true
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        } else if (armed && next < trigger) armed = false
                        scope.launch { drag.snapTo(next) }
                    }
                )
            }
    ) {
        message.replyTo?.let { r ->
            QuotedReply(r, mine, thread.friend.name)
        }
        Box(modifier = Modifier.fillMaxWidth()) {
            Icon(
                Icons.AutoMirrored.Filled.Reply,
                contentDescription = null,
                tint = scheme.onBackgroundSecondary,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 8.dp)
                    .size(20.dp)
                    .graphicsLayer { alpha = (drag.value / trigger).coerceIn(0f, 1f) }
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset { IntOffset(drag.value.roundToInt(), 0) },
                horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
                verticalAlignment = Alignment.Bottom
            ) {
                if (!mine) {
                    if (row.last) ProfileAvatar(thread.friend.name, thread.friend.photoUrl, thread.friend.id, 28.dp)
                    else Spacer(Modifier.width(28.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Box(contentAlignment = Alignment.Center) {
                    MessageBody(message, row.first, row.last, heart, onPlayTrack, onOpenPlaylist, onPlayPlaylist)
                    HeartBurst(burst)
                }
            }
        }
        val hearts = (if (message.heartByMe) 1 else 0) + (if (message.heartByFriend) 1 else 0)
        var lastHearts by remember(message.id) { mutableIntStateOf(hearts) }
        if (hearts > 0) lastHearts = hearts
        AnimatedVisibility(
            visible = hearts > 0,
            enter = scaleIn(spring(dampingRatio = 0.4f, stiffness = 500f), initialScale = 0.2f) + fadeIn(),
            exit = scaleOut(targetScale = 0.4f) + fadeOut(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = if (mine) 0.dp else 44.dp, end = 8.dp)
                    .offset(y = (-6).dp),
                horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
            ) {
                Text(
                    text = if (lastHearts > 1) "❤️ 2" else "❤️",
                    fontSize = 12.sp,
                    color = scheme.onBackground,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(scheme.gradient.last())
                        .border(1.5.dp, scheme.gradient.first().copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                        .clickable(onClick = onHeart)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
        if (mine && (seen || message.delivery == ChatDelivery.WAITING)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 6.dp, top = 2.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (message.delivery == ChatDelivery.WAITING) {
                    Icon(Icons.Default.Schedule, contentDescription = null, tint = scheme.onBackgroundTertiary, modifier = Modifier.size(11.dp))
                    Spacer(Modifier.width(3.dp))
                    Text(stringResource(R.string.chat_waiting), style = MaterialTheme.typography.labelSmall, color = scheme.onBackgroundTertiary)
                } else {
                    Text(stringResource(R.string.chat_seen), style = MaterialTheme.typography.labelSmall, color = scheme.onBackgroundSecondary)
                }
            }
        }
    }
}

/** The message a reply answers, small and faint above it. */
@Composable
private fun QuotedReply(reply: ChatReply, mine: Boolean, friendName: String) {
    val scheme = LocalBackgroundScheme.current
    val note = reply.id.startsWith("note-")
    val label = when {
        note && mine -> stringResource(R.string.chat_you_replied_note, friendName)
        note -> stringResource(R.string.chat_replied_your_note, friendName)
        mine && reply.fromMe -> stringResource(R.string.chat_you_replied_yourself)
        mine -> stringResource(R.string.chat_you_replied, friendName)
        reply.fromMe -> stringResource(R.string.chat_replied_you, friendName)
        else -> stringResource(R.string.chat_replied_themselves, friendName)
    }
    Column(
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (mine) 60.dp else 44.dp, end = if (mine) 4.dp else 60.dp, bottom = 2.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = scheme.onBackgroundTertiary)
        Text(
            text = reply.text,
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onBackgroundSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(top = 2.dp)
                .clip(RoundedCornerShape(14.dp))
                .border(1.dp, scheme.onBackground.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

/** A bubble, a song, or a song then a bubble. A double tap puts a heart on it. */
@Composable
private fun MessageBody(
    message: ChatMessage,
    first: Boolean,
    last: Boolean,
    onHeart: () -> Unit,
    onPlayTrack: (Track) -> Unit,
    onOpenPlaylist: (SharedPlaylist) -> Unit,
    onPlayPlaylist: (SharedPlaylist) -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    val mine = message.fromMe
    val big = 20.dp
    val small = 5.dp
    val shape = RoundedCornerShape(
        topStart = if (!mine && !first) small else big,
        bottomStart = if (!mine && !last) small else big,
        topEnd = if (mine && !first) small else big,
        bottomEnd = if (mine && !last) small else big,
    )
    val bubble: Brush = if (mine) mineBrush()
    else SolidColor(scheme.onBackground.copy(alpha = 0.1f))
    val ink = if (mine) Color.White else scheme.onBackground
    val track = message.track
    var viewing by remember { mutableStateOf(false) }
    Column(
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        modifier = Modifier.widthIn(max = 280.dp)
    ) {
        message.image?.let { image ->
            PhotoBubble(image, onTap = { viewing = true }, onDoubleTap = onHeart)
            if (track != null || message.text.isNotBlank()) Spacer(Modifier.height(3.dp))
            if (viewing) PhotoViewer(image, onClose = { viewing = false })
        }
        message.playlist?.let { p ->
            PlaylistBubble(p, mine, onOpen = { onOpenPlaylist(p) }, onPlay = { onPlayPlaylist(p) }, onDoubleTap = onHeart)
            if (track != null || message.text.isNotBlank()) Spacer(Modifier.height(3.dp))
        }
        if (track != null) {
            SongCard(track, mine, onTap = { onPlayTrack(track) }, onDoubleTap = onHeart)
            if (message.text.isNotBlank()) Spacer(Modifier.height(3.dp))
        }
        if (message.text.isNotBlank()) {
            val onlyEmoji = message.text.length <= 8 && message.text.none { it.isLetterOrDigit() } && message.text.any { Character.isSurrogate(it) || it.code > 0x2000 }
            if (onlyEmoji) {
                Text(
                    text = message.text,
                    fontSize = 40.sp,
                    lineHeight = 46.sp,
                    modifier = Modifier.pointerInput(message.id) { detectTapGestures(onDoubleTap = { onHeart() }) }
                )
            } else {
                Text(
                    text = message.text,
                    color = ink,
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 20.sp),
                    modifier = Modifier
                        .clip(shape)
                        .background(bubble)
                        .pointerInput(message.id) { detectTapGestures(onDoubleTap = { onHeart() }) }
                        .padding(horizontal = 14.dp, vertical = 9.dp)
                )
            }
        }
    }
}

/** A photo in the conversation, in its own proportions: a tap opens it full screen. */
@Composable
private fun PhotoBubble(image: String, onTap: () -> Unit, onDoubleTap: () -> Unit) {
    val model = remember(image) { photoModel(image) }
    val ratio = remember(image) { photoRatio(image) }
    AsyncImage(
        model = model,
        contentDescription = stringResource(R.string.chat_photo),
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .width(230.dp)
            .aspectRatio(ratio)
            .clip(RoundedCornerShape(20.dp))
            .background(LocalBackgroundScheme.current.onBackground.copy(alpha = 0.08f))
            .pointerInput(image.length) { detectTapGestures(onTap = { onTap() }, onDoubleTap = { onDoubleTap() }) }
    )
}

/** Width over height of a data-URI photo, kept between tall and wide limits. */
private fun photoRatio(image: String): Float = runCatching {
    val bytes = android.util.Base64.decode(image.substringAfter(','), android.util.Base64.DEFAULT)
    val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
    (o.outWidth.toFloat() / o.outHeight.coerceAtLeast(1)).coerceIn(0.6f, 1.6f)
}.getOrDefault(0.8f)

/** A chat photo, full screen on black; a tap or back closes it. */
@Composable
private fun PhotoViewer(image: String, onClose: () -> Unit) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        FullScreenDialogWindow()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = remember(image) { photoModel(image) },
                contentDescription = stringResource(R.string.chat_photo),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/** A shared song, as a card with its cover: a tap plays it. */
@Composable
private fun SongCard(track: Track, mine: Boolean, onTap: () -> Unit, onDoubleTap: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    Column(
        modifier = Modifier
            .width(230.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(scheme.onBackground.copy(alpha = if (mine) 0.14f else 0.1f))
            .pointerInput(track.id) { detectTapGestures(onTap = { onTap() }, onDoubleTap = { onDoubleTap() }) }
    ) {
        Box {
            AsyncImage(
                model = track.artworkUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(230.dp)
                    .background(Color.Black.copy(alpha = 0.25f))
            )
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.chat_note_play), tint = Color.White, modifier = Modifier.size(32.dp))
            }
        }
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                track.title,
                color = scheme.onBackground,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                track.artist,
                color = scheme.onBackgroundSecondary,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** A big heart that swells over the bubble and fades, each time [trigger] goes up. */
@Composable
private fun HeartBurst(trigger: Int) {
    if (trigger == 0) return
    val scale = remember { Animatable(0f) }
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(trigger) {
        alpha.snapTo(1f)
        scale.snapTo(0.2f)
        scale.animateTo(1.25f, spring(dampingRatio = 0.38f, stiffness = 420f))
        alpha.animateTo(0f, tween(260))
    }
    Text(
        text = "❤️",
        fontSize = 56.sp,
        modifier = Modifier.graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
            this.alpha = alpha.value
        }
    )
}

/** The friend is typing: three dots that rise in turn, in a bubble of theirs. */
@Composable
private fun TypingRow(thread: ChatThread, modifier: Modifier = Modifier) {
    val scheme = LocalBackgroundScheme.current
    val transition = rememberInfiniteTransition(label = "typing")
    Row(
        verticalAlignment = Alignment.Bottom,
        modifier = modifier.padding(top = 8.dp)
    ) {
        ProfileAvatar(thread.friend.name, thread.friend.photoUrl, thread.friend.id, 28.dp)
        Spacer(Modifier.width(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(scheme.onBackground.copy(alpha = 0.1f))
                .padding(horizontal = 14.dp, vertical = 13.dp)
        ) {
            repeat(3) { i ->
                val lift by transition.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(420, delayMillis = i * 140), RepeatMode.Reverse),
                    label = "dot$i"
                )
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .graphicsLayer { translationY = -lift * 4.dp.toPx() }
                        .clip(CircleShape)
                        .background(scheme.onBackgroundSecondary.copy(alpha = 0.5f + 0.5f * lift))
                )
            }
        }
    }
}

/** Above the composer: what the next message replies to, or the song it carries. */
@Composable
private fun ComposerStrip(title: String, body: String, onClose: () -> Unit, cover: Any? = null) {
    val scheme = LocalBackgroundScheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(scheme.onBackground.copy(alpha = 0.07f))
            .padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (cover != null) {
            AsyncImage(
                model = cover,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp))
            )
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = scheme.onBackground, maxLines = 1)
            Text(body, style = MaterialTheme.typography.bodySmall, color = scheme.onBackgroundSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onClose) {
            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.chat_remove_song), tint = scheme.onBackgroundSecondary, modifier = Modifier.size(18.dp))
        }
    }
}

/**
 * The composer, a pill: the song button, the text, and "Send" once there is something to send.
 * Empty, a heart goes out with one tap, as on Instagram.
 */
@Composable
private fun Composer(
    draft: String,
    onDraft: (String) -> Unit,
    canAttach: Boolean,
    onAttach: () -> Unit,
    onPickPlaylist: () -> Unit,
    onSend: (String) -> Unit,
    hasAttachment: Boolean,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    val hint = stringResource(R.string.chat_message_hint)
    var photoMenu by remember { mutableStateOf(false) }
    var musicMenu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(scheme.onBackground.copy(alpha = 0.08f))
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Music: the song playing now, or one of this listener's playlists.
        Box {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(mineBrush())
                    .clickable { musicMenu = true },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.MusicNote,
                    contentDescription = stringResource(R.string.chat_share_music),
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
            androidx.compose.material3.DropdownMenu(expanded = musicMenu, onDismissRequest = { musicMenu = false }) {
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_share_menu_song)) },
                    leadingIcon = { Icon(Icons.Default.MusicNote, contentDescription = null) },
                    enabled = canAttach,
                    onClick = { musicMenu = false; onAttach() }
                )
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_share_menu_playlist)) },
                    leadingIcon = { Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null) },
                    onClick = { musicMenu = false; onPickPlaylist() }
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 40.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (draft.isEmpty()) Text(hint, color = scheme.onBackgroundSecondary, style = MaterialTheme.typography.bodyLarge)
            BasicTextField(
                value = draft,
                onValueChange = onDraft,
                maxLines = 5,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onBackground),
                cursorBrush = SolidColor(ChatPink),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
            )
        }
        val canSend = draft.isNotBlank() || hasAttachment
        // A photo: taken now, or from the gallery.
        Box {
            Icon(
                androidx.compose.material.icons.Icons.Default.Image,
                contentDescription = stringResource(R.string.chat_photo_add),
                tint = scheme.onBackground,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { photoMenu = true }
                    .padding(8.dp)
                    .size(24.dp)
            )
            androidx.compose.material3.DropdownMenu(expanded = photoMenu, onDismissRequest = { photoMenu = false }) {
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(stringResource(R.string.moment_take)) },
                    leadingIcon = { Icon(androidx.compose.material.icons.Icons.Default.PhotoCamera, contentDescription = null) },
                    onClick = { photoMenu = false; onCamera() }
                )
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(stringResource(R.string.moment_pick)) },
                    leadingIcon = { Icon(androidx.compose.material.icons.Icons.Default.PhotoLibrary, contentDescription = null) },
                    onClick = { photoMenu = false; onGallery() }
                )
            }
        }
        AnimatedVisibility(visible = canSend, enter = fadeIn(), exit = fadeOut()) {
            Text(
                text = stringResource(R.string.chat_send),
                color = ChatPink,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onSend(draft) }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            )
        }
        AnimatedVisibility(visible = !canSend, enter = fadeIn(), exit = fadeOut()) {
            Text(
                text = "❤️",
                fontSize = 22.sp,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onSend("❤️") }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    }
}

internal fun bubbleInk(background: Color): Color {
    val luminance = 0.2126f * background.red + 0.7152f * background.green + 0.0722f * background.blue
    return if (luminance > 0.55f) Color(0xFF101012) else Color.White
}

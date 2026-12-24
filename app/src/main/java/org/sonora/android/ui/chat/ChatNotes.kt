package org.sonora.android.ui.chat

import org.sonora.android.ui.theme.LocalMotionPreferences
import org.sonora.android.ui.theme.motionItem
import org.sonora.android.ui.haptics.rememberLFlyHaptics
import org.sonora.android.ui.haptics.Haptic
import org.sonora.android.ui.theme.LFlyFont
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.chat.ChatFriend
import org.sonora.android.chat.ChatThread
import org.sonora.android.chat.FriendNote
import org.sonora.android.chat.NoteTag
import org.sonora.android.chat.ProfileStore
import org.sonora.android.chat.upTo
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.pressScale

private val SheetBg = Color(0xFF1A1A1E)
private val SheetField = Color(0xFF28282E)
private val SheetDim = Color(0xFFB3B3BC)
private val NoteMoodEmojis = listOf("🎧", "🔥", "✨", "☕", "🌙", "🎸", "💀", "❤️")
private val NoteQuickReplies = listOf("❤️", "😂", "🔥", "😮", "👏")

/** What a friend's bubble in the notes row says: their note, or else the song they play. */
internal fun noteLine(thread: ChatThread, now: Long): String? {
    val note = thread.noteNow(now)
    if (note != null) return note.text.ifBlank { note.track?.title }
    return thread.listening?.fresh(now)?.track?.title
}

/** The song carried by a friend's note or live listening status. */
internal fun noteTrack(thread: ChatThread, now: Long): Track? =
    thread.noteNow(now)?.track ?: thread.listening?.fresh(now)?.track

/** When the friend's bubble is from: their note when they left one, else the song. */
internal fun noteAt(thread: ChatThread, now: Long): Long =
    thread.noteNow(now)?.at ?: thread.listening?.fresh(now)?.at ?: 0L

/** The notes above the conversations: this listener's first, then the friends', newest first. */
@Composable
internal fun NotesRow(
    myName: String,
    myPhoto: String?,
    myUid: String,
    myNote: FriendNote?,
    myTrack: Track?,
    notes: List<ChatThread>,
    now: Long,
    onMine: () -> Unit,
    onNote: (ChatThread) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
    ) {
        item(key = "me") {
            val myActiveTrack = myNote?.track ?: myTrack
            val mineText = myNote?.text?.takeIf { it.isNotBlank() }
                ?: myActiveTrack?.title
                ?: stringResource(R.string.chat_note_new)
            val isFaint = myNote == null && myTrack == null
            NoteItem(
                note = mineText,
                trackCover = myActiveTrack?.artworkUrl,
                isLive = myNote == null && myTrack != null,
                taggedMe = false,
                faint = isFaint,
                label = stringResource(R.string.chat_note_yours),
                avatar = { ProfileAvatar(myName, myPhoto, myUid, 66.dp, ring = myNote != null) },
                badge = myNote == null,
                onClick = onMine
            )
        }
        items(notes, key = { it.friend.id }) { thread ->
            val friendNote = thread.noteNow(now)
            val activeTrack = noteTrack(thread, now)
            val live = friendNote == null && thread.listening?.live(now) == true
            val taggedMe = friendNote?.tags(myUid) == true
            // Notes arriving or expiring slide the rail instead of cutting.
            Box(motionItem(LocalMotionPreferences.current.reduceMotion)) {
            NoteItem(
                note = noteLine(thread, now).orEmpty(),
                trackCover = activeTrack?.artworkUrl,
                isLive = live,
                taggedMe = taggedMe,
                faint = false,
                label = thread.friend.name,
                sub = if (live) stringResource(R.string.chat_time_now) else ago(noteAt(thread, now), now),
                avatar = {
                    Box {
                        ProfileAvatar(thread.friend.name, thread.friend.photoUrl, thread.friend.id, 66.dp, ring = true)
                        PresenceBadge(thread.presence, now, 18.dp, Modifier.align(Alignment.BottomEnd))
                    }
                },
                onClick = { onNote(thread) }
            )
            }
        }
    }
}

@Composable
private fun NoteItem(
    note: String,
    trackCover: String?,
    isLive: Boolean,
    taggedMe: Boolean,
    faint: Boolean,
    label: String,
    avatar: @Composable () -> Unit,
    onClick: () -> Unit,
    sub: String? = null,
    badge: Boolean = false,
) {
    val scheme = LocalBackgroundScheme.current
    val interaction = remember { MutableInteractionSource() }
    val bubbleBg = when {
        taggedMe -> ChatPink.copy(alpha = 0.22f)
        faint -> scheme.onBackground.copy(alpha = 0.06f)
        else -> scheme.onBackground.copy(alpha = 0.13f)
    }
    val bubbleBorder = when {
        taggedMe -> ChatPink.copy(alpha = 0.7f)
        faint -> scheme.onBackground.copy(alpha = 0.08f)
        else -> scheme.onBackground.copy(alpha = 0.16f)
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(88.dp)
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(vertical = 2.dp)
    ) {
        // Instagram-style floating thought bubble with music cover thumbnail & thought tail dots.
        Box(
            contentAlignment = Alignment.BottomCenter,
            modifier = Modifier.height(46.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .widthIn(min = 56.dp, max = 88.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(bubbleBg)
                        .border(1.dp, bubbleBorder, RoundedCornerShape(16.dp))
                        .padding(horizontal = 7.dp, vertical = 5.dp)
                ) {
                    if (trackCover != null) {
                        AsyncImage(
                            model = trackCover,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(16.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color.Black.copy(alpha = 0.25f))
                        )
                        Spacer(Modifier.width(4.dp))
                    } else if (isLive) {
                        Icon(
                            Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = ChatPink,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                    } else if (taggedMe) {
                        Text("@", color = ChatPink, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp)
                        Spacer(Modifier.width(2.dp))
                    }
                    Text(
                        text = note,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                            fontWeight = if (faint) FontWeight.Normal else FontWeight.Medium
                        ),
                        color = if (faint) scheme.onBackgroundSecondary else scheme.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
                // Descending thought-bubble tail dots
                Box(
                    modifier = Modifier
                        .offset(x = (-10).dp, y = (-1).dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (taggedMe) ChatPink.copy(alpha = 0.65f) else scheme.onBackground.copy(alpha = if (faint) 0.08f else 0.18f))
                )
                Box(
                    modifier = Modifier
                        .offset(x = (-6).dp, y = 0.dp)
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(if (taggedMe) ChatPink.copy(alpha = 0.5f) else scheme.onBackground.copy(alpha = if (faint) 0.06f else 0.14f))
                )
            }
        }
        Spacer(Modifier.height(2.dp))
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
                        .background(ChatPink),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = if (taggedMe) FontWeight.Bold else FontWeight.Medium),
            color = if (taggedMe) ChatPink else scheme.onBackgroundSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (sub != null) {
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = if (isLive) ChatPink else scheme.onBackgroundTertiary,
                maxLines = 1
            )
        }
    }
}

/**
 * A friend's note, opened: who (tapping opens profile), when, the words, the song (to play),
 * quick 1-tap emoji reactions, and a field to answer right there.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FriendNoteSheet(
    thread: ChatThread,
    now: Long,
    onDismiss: () -> Unit,
    onPlay: (Track) -> Unit,
    onReply: (text: String, quote: String) -> Unit,
    onOpenChat: () -> Unit,
    onOpenProfile: () -> Unit = {},
    myUid: String? = null,
) {
    val context = LocalContext.current
    val haptics = rememberLFlyHaptics()
    val note = thread.noteNow(now)
    val listening = thread.listening?.fresh(now)
    val track = note?.track ?: listening?.track
    val isLive = note == null && listening?.live(now) == true
    val at = noteAt(thread, now)
    val quote = when {
        note != null && note.text.isNotBlank() -> stringResource(R.string.chat_note_quote, note.text)
        track != null -> "♪ " + track.title + " · " + track.artist
        else -> ""
    }
    var answer by remember { mutableStateOf("") }
    val sent = stringResource(R.string.chat_note_sent)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetBg,
        contentColor = Color.White,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(onClick = onOpenProfile)
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                ProfileAvatar(thread.friend.name, thread.friend.photoUrl, thread.friend.id, 68.dp, ring = true)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = thread.friend.name + " · " + if (isLive) stringResource(R.string.chat_time_now) else ago(at, now),
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = SheetDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (note != null && note.text.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = note.text,
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold, lineHeight = 30.sp),
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(24.dp))
                        .background(SheetField)
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(24.dp))
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                )
            }
            if (note != null && note.tagged.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                val others = note.tagged.filter { it.uid != myUid }.joinToString(", ") { "@" + it.name }
                Text(
                    when {
                        !note.tags(myUid) -> stringResource(R.string.chat_note_with, others)
                        others.isEmpty() -> stringResource(R.string.chat_note_tagged_you_only)
                        else -> stringResource(R.string.chat_note_tagged_you, others)
                    },
                    color = if (note.tags(myUid)) ChatPink else SheetDim,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center
                )
            }
            if (listening != null && note == null) {
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isLive) {
                        Icon(Icons.Default.GraphicEq, contentDescription = null, tint = ChatPink, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(
                        stringResource(if (isLive) R.string.chat_note_listening_now else R.string.chat_note_listened, thread.friend.name),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isLive) ChatPink else SheetDim
                    )
                }
            }
            if (track != null) {
                Spacer(Modifier.height(14.dp))
                SongRow(track, isLive = isLive, onPlay = { onPlay(track) })
            }
            Spacer(Modifier.height(16.dp))
            // Quick 1-tap emoji reactions straight to the conversation quoting the note
            Row(
                horizontalArrangement = Arrangement.SpaceEvenly,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            ) {
                NoteQuickReplies.forEach { emoji ->
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(SheetField)
                            .clickable {
                                haptics.play(Haptic.LongPress)
                                onReply(emoji, quote)
                                Toast.makeText(context, sent, Toast.LENGTH_SHORT).show()
                                onDismiss()
                            }
                    ) {
                        Text(emoji, fontSize = 22.sp)
                    }
                }
            }
            // Text answer right here
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(SheetField)
                    .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
            ) {
                Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
                    if (answer.isEmpty()) {
                        Text(stringResource(R.string.chat_note_reply_hint, thread.friend.name), color = SheetDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    BasicTextField(
                        value = answer,
                        onValueChange = { answer = it.upTo(4000) },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White),
                        cursorBrush = SolidColor(ChatPink),
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                val canSend = answer.isNotBlank()
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (canSend) Brush.linearGradient(listOf(ChatPurple, ChatPink)) else Brush.linearGradient(listOf(SheetField, SheetField)))
                        .clickable(enabled = canSend) {
                            onReply(answer.trim(), quote)
                            answer = ""
                            Toast.makeText(context, sent, Toast.LENGTH_SHORT).show()
                            onDismiss()
                        }
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = stringResource(R.string.chat_send),
                        tint = if (canSend) Color.White else SheetDim,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.chat_note_open_chat),
                color = SheetDim,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onOpenChat)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            )
        }
    }
}

@Composable
private fun SongRow(track: Track, isLive: Boolean = false, onPlay: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(SheetField)
            .then(
                if (isLive) Modifier.border(1.dp, ChatPink.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                else Modifier
            )
            .clickable(onClick = onPlay)
            .padding(10.dp)
    ) {
        AsyncImage(
            model = track.artworkUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = 0.08f))
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, color = SheetDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(42.dp).clip(CircleShape).background(mineBrush())
        ) {
            Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.chat_note_play), tint = Color.White)
        }
    }
}

/**
 * Writing this listener's note: a few words in a bubble, quick mood emojis, ANY chosen song
 * (playing now or searched via YouTube Music / favorites), and friend tags. Lasts 24 hours.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MyNoteSheet(
    current: FriendNote?,
    playing: Track?,
    onDismiss: () -> Unit,
    friends: List<ChatFriend> = emptyList(),
) {
    val tagged = remember { mutableStateListOf<NoteTag>().apply { addAll(current?.tagged.orEmpty()) } }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var text by remember { mutableStateOf(current?.text.orEmpty()) }
    var chosenSong by remember { mutableStateOf<Track?>(current?.track) }
    var pickingSong by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val failed = stringResource(R.string.chat_note_failed)
    val remainingHours = remember(current?.at) {
        current?.let {
            val leftMs = (FriendNote.LIFE_MS - (System.currentTimeMillis() - it.at)).coerceAtLeast(0L)
            ((leftMs + 3_599_999L) / 3_600_000L).toInt().coerceAtLeast(1)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetBg,
        contentColor = Color.White,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            Text(stringResource(R.string.chat_note_yours), fontWeight = FontWeight.Bold, fontSize = 20.sp)
            if (remainingHours != null) {
                Text(
                    stringResource(R.string.chat_note_expires_in, remainingHours),
                    color = ChatPink,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            Spacer(Modifier.height(14.dp))
            // The bubble itself is the field.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .widthIn(min = 210.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(SheetField)
                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(24.dp))
                    .padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                if (text.isEmpty()) {
                    Text(stringResource(R.string.chat_note_hint), color = SheetDim, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                }
                BasicTextField(
                    value = text,
                    onValueChange = { text = it.replace('\n', ' ').upTo(FriendNote.MAX_CHARS) },
                    textStyle = TextStyle(fontFamily = LFlyFont, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                    cursorBrush = SolidColor(ChatPink),
                    maxLines = 3,
                    modifier = Modifier.widthIn(min = 170.dp)
                )
            }
            Text(
                "${text.length}/${FriendNote.MAX_CHARS}",
                color = if (text.length >= FriendNote.MAX_CHARS - 5) ChatPink else SheetDim,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 6.dp)
            )
            Spacer(Modifier.height(10.dp))
            // Quick mood emoji chips
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(NoteMoodEmojis) { emoji ->
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(SheetField)
                            .clickable {
                                val next = (if (text.isBlank()) emoji else "$text $emoji").upTo(FriendNote.MAX_CHARS)
                                text = next
                            }
                    ) {
                        Text(emoji, fontSize = 18.sp)
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            // Music section: selected song preview OR quick buttons (Currently playing / Search any song)
            val attached = chosenSong
            if (attached != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(SheetField)
                        .border(1.dp, ChatPink.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
                        .clickable { pickingSong = true }
                        .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)
                ) {
                    AsyncImage(
                        model = attached.artworkUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.08f))
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(attached.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(attached.artist, color = SheetDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { chosenSong = null }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.chat_remove_song), tint = SheetDim, modifier = Modifier.size(18.dp))
                    }
                }
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (playing != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(SheetField)
                                .clickable { chosenSong = playing }
                                .padding(horizontal = 12.dp, vertical = 11.dp)
                        ) {
                            Icon(Icons.Default.MusicNote, contentDescription = null, tint = ChatPink, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                playing.title,
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(SheetField)
                            .clickable { pickingSong = true }
                            .padding(horizontal = 12.dp, vertical = 11.dp)
                    ) {
                        Icon(Icons.Default.Search, contentDescription = null, tint = ChatPink, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(R.string.chat_note_pick_song),
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (friends.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Text(
                    stringResource(R.string.chat_note_tag_title) + if (tagged.isNotEmpty()) " · ${tagged.size}/${FriendNote.MAX_TAGS}" else "",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(friends.size, key = { friends[it].id }) { i ->
                        val f = friends[i]
                        val uid = f.uid ?: f.id
                        val on = tagged.any { it.uid == uid }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .width(64.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    if (on) tagged.removeAll { it.uid == uid }
                                    else if (tagged.size < FriendNote.MAX_TAGS) tagged += NoteTag(uid, f.ownName ?: f.name)
                                }
                                .padding(vertical = 4.dp)
                        ) {
                            Box {
                                ProfileAvatar(f.name, f.photoUrl, f.id, 52.dp, ring = on)
                                if (on) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .background(ChatPink)
                                    ) {
                                        Icon(Icons.Default.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(f.name, fontSize = 12.sp, color = if (on) Color.White else SheetDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.chat_note_footer),
                color = SheetDim,
                fontSize = 13.sp,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            val canShare = (text.isNotBlank() || chosenSong != null) && !busy
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(50))
                    .background(if (canShare) Brush.horizontalGradient(listOf(ChatPurple, ChatPink)) else Brush.horizontalGradient(listOf(SheetField, SheetField)))
                    .clickable(enabled = canShare) {
                        busy = true
                        scope.launch {
                            ProfileStore.postNote(text, chosenSong, tagged.toList())
                                .onSuccess { onDismiss() }
                                .onFailure { Toast.makeText(context, failed, Toast.LENGTH_SHORT).show() }
                            busy = false
                        }
                    }
                    .padding(vertical = 14.dp)
            ) {
                Text(stringResource(R.string.chat_note_post), color = if (canShare) Color.White else SheetDim, fontWeight = FontWeight.Bold)
            }
            if (current != null) {
                Text(
                    stringResource(R.string.chat_note_delete),
                    color = Color(0xFFFF6B6B),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(50))
                        .clickable {
                            ProfileStore.deleteNote()
                            onDismiss()
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
        }
    }

    if (pickingSong) {
        ChatSongPickerSheet(
            currentTrack = playing,
            onDismiss = { pickingSong = false },
            onPick = { track ->
                chosenSong = track
                pickingSong = false
            }
        )
    }
}

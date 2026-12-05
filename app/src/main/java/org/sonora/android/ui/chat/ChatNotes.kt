package org.sonora.android.ui.chat

import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Check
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
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import org.sonora.android.chat.ChatThread
import org.sonora.android.chat.FriendNote
import org.sonora.android.chat.ProfileStore
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.pressScale

private val SheetBg = Color(0xFF1C1C1E)
private val SheetField = Color(0xFF2C2C2E)
private val SheetDim = Color(0xFFB3B3B3)

/** What a friend's bubble in the notes row says: their note, or else the song they play. */
internal fun noteLine(thread: ChatThread, now: Long): String? {
    val note = thread.noteNow(now)
    if (note != null) return note.text.ifBlank { note.track?.let { "♪ " + it.title } }
    return thread.listening?.fresh(now)?.let { "♪ " + it.track.title }
}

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
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(top = 6.dp)
    ) {
        item(key = "me") {
            val mine = myNote?.let { it.text.ifBlank { it.track?.let { t -> "♪ " + t.title } } }
            NoteItem(
                note = mine ?: myTrack?.let { "♪ " + it.title } ?: stringResource(R.string.chat_note_new),
                faint = mine == null && myTrack == null,
                label = stringResource(R.string.chat_note_yours),
                avatar = { ProfileAvatar(myName, myPhoto, myUid, 64.dp) },
                badge = myNote == null,
                onClick = onMine
            )
        }
        items(notes, key = { it.friend.id }) { thread ->
            val live = thread.noteNow(now) == null && thread.listening?.live(now) == true
            NoteItem(
                note = noteLine(thread, now).orEmpty(),
                faint = false,
                label = thread.friend.name,
                sub = if (live) stringResource(R.string.chat_time_now) else ago(noteAt(thread, now), now),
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

/**
 * A friend's note, opened: who, when, the words, the song (to play), and a field to answer
 * right there, as on Instagram. The answer goes to the conversation, quoting the note.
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
    myUid: String? = null,
) {
    val context = LocalContext.current
    val note = thread.noteNow(now)
    val listening = thread.listening?.fresh(now)
    val track = note?.track ?: listening?.track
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
            ProfileAvatar(thread.friend.name, thread.friend.photoUrl, thread.friend.id, 64.dp, ring = true)
            Spacer(Modifier.height(8.dp))
            Text(
                text = thread.friend.name + " · " + if (note == null && listening?.live(now) == true) stringResource(R.string.chat_time_now) else ago(at, now),
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = SheetDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (note != null && note.text.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = note.text,
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold, lineHeight = 30.sp),
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .background(SheetField)
                        .padding(horizontal = 18.dp, vertical = 12.dp)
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
                Text(
                    stringResource(if (listening.live(now)) R.string.chat_note_listening_now else R.string.chat_note_listened, thread.friend.name),
                    style = MaterialTheme.typography.bodyMedium,
                    color = SheetDim
                )
            }
            if (track != null) {
                Spacer(Modifier.height(16.dp))
                SongRow(track, onPlay = { onPlay(track) })
            }
            Spacer(Modifier.height(18.dp))
            // The answer, right here.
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
                        onValueChange = { answer = it.take(4000) },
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
private fun SongRow(track: Track, onPlay: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(SheetField)
            .clickable(onClick = onPlay)
            .padding(10.dp)
    ) {
        AsyncImage(
            model = track.artworkUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.08f))
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, color = SheetDim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(44.dp).clip(CircleShape).background(ChatPink)
        ) {
            Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.chat_note_play), tint = Color.White)
        }
    }
}

/**
 * Writing this listener's note: a few words in a bubble, the song playing if wanted. It lasts 24
 * hours; an existing one can be changed or deleted.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MyNoteSheet(
    current: FriendNote?,
    playing: Track?,
    onDismiss: () -> Unit,
    friends: List<org.sonora.android.chat.ChatFriend> = emptyList(),
) {
    val tagged = remember { androidx.compose.runtime.mutableStateListOf<org.sonora.android.chat.NoteTag>().apply { addAll(current?.tagged.orEmpty()) } }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var text by remember { mutableStateOf(current?.text.orEmpty()) }
    val song = playing ?: current?.track
    var withSong by remember { mutableStateOf(current?.track != null) }
    var busy by remember { mutableStateOf(false) }
    val failed = stringResource(R.string.chat_note_failed)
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
            Text(stringResource(R.string.chat_note_yours), fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.height(16.dp))
            // The bubble itself is the field.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .widthIn(min = 200.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(SheetField)
                    .padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                if (text.isEmpty()) {
                    Text(stringResource(R.string.chat_note_hint), color = SheetDim, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                }
                BasicTextField(
                    value = text,
                    onValueChange = { text = it.replace('\n', ' ').take(FriendNote.MAX_CHARS) },
                    textStyle = TextStyle(color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                    cursorBrush = SolidColor(ChatPink),
                    maxLines = 3,
                    modifier = Modifier.widthIn(min = 160.dp)
                )
            }
            Text(
                "${text.length}/${FriendNote.MAX_CHARS}",
                color = SheetDim,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 6.dp)
            )
            if (song != null) {
                Spacer(Modifier.height(14.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(SheetField)
                        .clickable { withSong = !withSong }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    AsyncImage(
                        model = song.artworkUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.08f))
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.chat_note_add_song), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(song.title + " · " + song.artist, color = SheetDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Switch(
                        checked = withSong,
                        onCheckedChange = { withSong = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = ChatPink, checkedThumbColor = Color.White)
                    )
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
                androidx.compose.foundation.lazy.LazyRow(
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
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
                                    else if (tagged.size < FriendNote.MAX_TAGS) tagged += org.sonora.android.chat.NoteTag(uid, f.ownName ?: f.name)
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
            val canShare = (text.isNotBlank() || (withSong && song != null)) && !busy
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(50))
                    .background(if (canShare) Brush.horizontalGradient(listOf(ChatPurple, ChatPink)) else Brush.horizontalGradient(listOf(SheetField, SheetField)))
                    .clickable(enabled = canShare) {
                        busy = true
                        scope.launch {
                            ProfileStore.postNote(text, song.takeIf { withSong }, tagged.toList())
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
}

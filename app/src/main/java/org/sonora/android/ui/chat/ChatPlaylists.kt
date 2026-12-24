package org.sonora.android.ui.chat

import org.sonora.android.ui.theme.rememberMotionTransitions
import org.sonora.android.ui.haptics.rememberLFlyHaptics
import org.sonora.android.ui.haptics.Haptic
import androidx.compose.animation.AnimatedContent
import org.sonora.android.ui.theme.LFlyFont
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import org.sonora.android.R
import org.sonora.android.account.LFlyAccount
import org.sonora.android.api.Track
import org.sonora.android.chat.ChatHub
import org.sonora.android.chat.SharedPlaylist
import org.sonora.android.chat.upTo
import org.sonora.android.data.Playlist

private val SheetBg = Color(0xFF1C1C1E)
private val Secondary = Color(0xFFB3B3B3)

/** The playlist's cover; without one, the first four songs' covers in a square, as on Spotify. */
@Composable
internal fun PlaylistArt(cover: String?, tracks: List<Track>, size: Dp, corner: Dp, modifier: Modifier = Modifier) {
    val covers = remember(tracks) { tracks.mapNotNull { it.artworkUrl?.takeIf { c -> c.startsWith("http") } }.distinct() }
    val shape = RoundedCornerShape(corner)
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(Brush.linearGradient(listOf(ChatPurple.copy(alpha = 0.6f), ChatPink.copy(alpha = 0.6f))))
    ) {
        when {
            cover?.startsWith("http") == true -> AsyncImage(cover, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            covers.size >= 4 -> Column {
                for (r in 0..1) Row {
                    for (c in 0..1) AsyncImage(covers[r * 2 + c], null, contentScale = ContentScale.Crop, modifier = Modifier.size(size / 2))
                }
            }
            covers.isNotEmpty() -> AsyncImage(covers.first(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else -> Icon(
                Icons.AutoMirrored.Filled.QueueMusic, null, tint = Color.White,
                modifier = Modifier.align(Alignment.Center).size(size * 0.4f)
            )
        }
    }
}

/** A playlist in the conversation: its cover, name and size. A tap opens it, ▶ plays it. */
@Composable
internal fun PlaylistBubble(
    playlist: SharedPlaylist,
    mine: Boolean,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onDoubleTap: () -> Unit,
    onLongPress: () -> Unit = {},
) {
    val scheme = org.sonora.android.ui.theme.LocalBackgroundScheme.current
    Column(
        modifier = Modifier
            .width(230.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(scheme.onBackground.copy(alpha = if (mine) 0.14f else 0.1f))
            .pointerInput(playlist) {
                detectTapGestures(
                    onTap = { onOpen() },
                    onDoubleTap = { onDoubleTap() },
                    onLongPress = { onLongPress() }
                )
            }
    ) {
        PlaylistArt(playlist.cover, playlist.tracks, 230.dp, 0.dp)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(
                    playlist.name,
                    color = scheme.onBackground,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    stringResource(R.string.chat_playlist_label) + " · " + pluralStringResource(R.plurals.chat_playlist_songs, playlist.tracks.size, playlist.tracks.size),
                    color = scheme.onBackgroundSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(mineBrush())
                    .clickable(enabled = playlist.tracks.isNotEmpty(), onClick = onPlay),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.chat_playlist_play), tint = Color.White, modifier = Modifier.size(24.dp))
            }
        }
    }
}

/** A playlist received (or sent): its songs, Play from any of them, and Save it in the library. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SharedPlaylistSheet(
    playlist: SharedPlaylist,
    from: String?,
    onDismiss: () -> Unit,
    onPlay: (Int) -> Unit,
    onSave: () -> Unit,
    /** Said under the name in place of who sent it. */
    subtitle: String? = null,
    /** Sends it in the conversation; null: no such button. */
    onSend: (() -> Unit)? = null,
) {
    var saved by remember(playlist) { mutableStateOf(false) }
    val savedTx = rememberMotionTransitions()
    val savedHaptics = rememberLFlyHaptics()
    val context = LocalContext.current
    val savedText = stringResource(R.string.chat_playlist_saved)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetBg,
        contentColor = Color.White,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 20.dp)) {
                PlaylistArt(playlist.cover, playlist.tracks, 84.dp, 10.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(playlist.name, fontWeight = FontWeight.Bold, fontSize = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val count = pluralStringResource(R.plurals.chat_playlist_songs, playlist.tracks.size, playlist.tracks.size)
                    Text(
                        when {
                            subtitle != null -> "$subtitle · $count"
                            from != null -> stringResource(R.string.chat_playlist_from, from) + " · " + count
                            else -> count
                        },
                        color = Secondary,
                        fontSize = 13.sp
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 20.dp)) {
                SheetButton(
                    text = stringResource(R.string.chat_playlist_play),
                    icon = { Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(20.dp)) },
                    filled = true,
                    enabled = playlist.tracks.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                    onClick = { onPlay(0); onDismiss() }
                )
                SheetButton(
                    text = if (saved) savedText else stringResource(R.string.chat_playlist_save),
                    icon = {
                        // Saved: the add glyph pops into a check.
                        AnimatedContent(
                            targetState = saved,
                            transitionSpec = { savedTx.glyph() },
                            label = "chatPlaylistSaved"
                        ) { isSaved ->
                            Icon(if (isSaved) Icons.Default.Check else Icons.Default.LibraryAdd, null, tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                    },
                    filled = false,
                    enabled = !saved && playlist.tracks.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onSave()
                        savedHaptics.play(Haptic.Confirm)
                        saved = true
                        Toast.makeText(context, savedText, Toast.LENGTH_SHORT).show()
                    }
                )
            }
            if (onSend != null) {
                Spacer(Modifier.height(10.dp))
                SheetButton(
                    text = stringResource(R.string.friend_mix_send),
                    icon = { Icon(Icons.AutoMirrored.Filled.Send, null, tint = Color.White, modifier = Modifier.size(18.dp)) },
                    filled = false,
                    enabled = playlist.tracks.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    onClick = { onSend(); onDismiss() }
                )
            }
            Spacer(Modifier.height(10.dp))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
                itemsIndexed(playlist.tracks, key = { i, t -> "$i-${t.id}" }) { i, t ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPlay(i); onDismiss() }
                            .padding(horizontal = 20.dp, vertical = 7.dp)
                    ) {
                        AsyncImage(
                            t.artworkUrl, null, contentScale = ContentScale.Crop,
                            modifier = Modifier.size(46.dp).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.08f))
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.title, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(t.artist, color = Secondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SheetButton(text: String, icon: @Composable () -> Unit, filled: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .then(
                if (filled) Modifier.background(Brush.horizontalGradient(listOf(ChatPurple, ChatPink)))
                else Modifier.border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(50))
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 14.dp)
    ) {
        icon()
        Spacer(Modifier.width(6.dp))
        Text(text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** This listener's playlists, to send one in the conversation. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaylistPickerSheet(playlists: List<Playlist>, onDismiss: () -> Unit, onPick: (Playlist) -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = SheetBg,
        contentColor = Color.White,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
            Text(
                stringResource(R.string.chat_pick_playlist_title),
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
            )
            val shown = playlists.filter { it.tracks.isNotEmpty() }
            if (shown.isEmpty()) {
                Text(stringResource(R.string.chat_no_playlists), color = Secondary, modifier = Modifier.padding(20.dp))
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
                itemsIndexed(shown, key = { _, p -> p.id }) { _, p ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(p) }
                            .padding(horizontal = 20.dp, vertical = 8.dp)
                    ) {
                        PlaylistArt(p.coverUrl, p.tracks, 52.dp, 6.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.name, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(pluralStringResource(R.plurals.chat_playlist_songs, p.tracks.size, p.tracks.size), color = Secondary, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

/**
 * From a playlist's page: send it to friends, as Instagram's share sheet. A message can go with
 * it; each friend's button turns into "Sent".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SendPlaylistToChatSheet(playlist: Playlist, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val user by LFlyAccount.user.collectAsState()
    val demo by org.sonora.android.chat.DemoChat.active.collectAsState()
    val signed = remember(user?.uid) { ChatHub.backend(context, user) }
    val backend = demo ?: signed
    val all by backend.threads.collectAsState()
    val live = all.filterNot { it.friend.deleted }
    // The order when the sheet opened: sending moves a conversation to the top of the inbox,
    // the list under the finger must not jump.
    var order by remember { mutableStateOf<List<String>?>(null) }
    if (order == null && live.isNotEmpty()) order = live.map { it.friend.id }
    val threads = live.sortedBy { t -> order?.indexOf(t.friend.id)?.takeIf { it >= 0 } ?: Int.MAX_VALUE }
    val sent = remember { mutableStateListOf<String>() }
    var words by remember { mutableStateOf("") }
    val shared = remember(playlist) { SharedPlaylist.of(playlist.name, playlist.coverUrl, playlist.tracks) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetBg,
        contentColor = Color.White,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 20.dp)) {
                PlaylistArt(playlist.coverUrl, playlist.tracks, 56.dp, 8.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.chat_send_to_title), color = Secondary, fontSize = 13.sp)
                    Text(playlist.name, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Box(
                Modifier
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                if (words.isEmpty()) Text(stringResource(R.string.chat_message_hint), color = Secondary, fontSize = 15.sp)
                BasicTextField(
                    value = words,
                    onValueChange = { words = it.upTo(500) },
                    textStyle = TextStyle(fontFamily = LFlyFont, color = Color.White, fontSize = 15.sp),
                    cursorBrush = SolidColor(Color.White),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (threads.isEmpty()) {
                Text(stringResource(R.string.chat_send_need_friend), color = Secondary, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                itemsIndexed(threads, key = { _, t -> t.friend.id }) { _, t ->
                    val done = t.friend.id in sent
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
                    ) {
                        ProfileAvatar(t.friend.name, t.friend.photoUrl, t.friend.id, 46.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(t.friend.name, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(
                            if (done) stringResource(R.string.chat_sent_done) else stringResource(R.string.chat_send),
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (done) SolidColor(Color.White.copy(alpha = 0.14f)) else Brush.horizontalGradient(listOf(ChatPurple, ChatPink)))
                                .clickable(enabled = !done) {
                                    backend.send(t.friend.id, words, null, null, null, shared)
                                    sent += t.friend.id
                                }
                                .padding(horizontal = 18.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }
}

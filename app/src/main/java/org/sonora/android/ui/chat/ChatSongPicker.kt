package org.sonora.android.ui.chat

import org.sonora.android.ui.theme.LFlyFont
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import org.sonora.android.R
import org.sonora.android.account.LFlyAccount
import org.sonora.android.api.Track
import org.sonora.android.api.YouTubeMusicClient
import org.sonora.android.chat.ChatHub
import org.sonora.android.chat.VoiceNotePlayer
import org.sonora.android.chat.upTo
import org.sonora.android.data.MusicRepository

private val PickerBg = Color(0xFF1A1A1E)
private val PickerSurface = Color(0xFF28282E)
private val PickerSecondary = Color(0xFFB3B3BC)

/**
 * Search any song on YouTube Music (or pick from currently playing / top played / favorites)
 * to attach and send directly inside a chat conversation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatSongPickerSheet(
    currentTrack: Track?,
    onDismiss: () -> Unit,
    onPick: (Track) -> Unit,
) {
    val context = LocalContext.current
    val repo = remember { MusicRepository.getInstance(context) }
    val favorites by repo.favorites.collectAsState()
    val client = remember { YouTubeMusicClient() }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Track>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }

    val suggestions = remember(currentTrack, favorites) {
        buildList {
            if (currentTrack != null) add(currentTrack)
            addAll(repo.topPlayedTracks(12))
            addAll(favorites.take(12))
        }.distinctBy { it.id }.take(20)
    }

    LaunchedEffect(Unit) {
        delay(220)
        runCatching { focus.requestFocus() }
    }

    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) {
            results = emptyList()
            loading = false
            failed = false
            return@LaunchedEffect
        }
        loading = true
        failed = false
        delay(320)
        client.searchTracks(q, limit = 20)
            .onSuccess { list -> results = list.distinctBy { it.id } }
            .onFailure { failed = true }
        loading = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = PickerBg,
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 12.dp)
        ) {
            Text(
                text = stringResource(R.string.chat_pick_song_title),
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(PickerSurface)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Icon(Icons.Default.Search, contentDescription = null, tint = PickerSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(stringResource(R.string.chat_search_song_hint), color = PickerSecondary, fontSize = 15.sp)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(fontFamily = LFlyFont, color = Color.White, fontSize = 15.sp),
                        cursorBrush = SolidColor(ChatPink),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focus)
                    )
                }
                if (loading) {
                    CircularProgressIndicator(color = ChatPink, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                } else if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Default.Close, contentDescription = null, tint = PickerSecondary, modifier = Modifier.size(18.dp))
                    }
                }
            }

            val shown = if (query.trim().length >= 2) results else suggestions
            if (query.trim().length < 2 && suggestions.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.chat_song_suggestions),
                    color = PickerSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                )
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 200.dp, max = 440.dp)
            ) {
                if (failed && query.trim().length >= 2) {
                    item {
                        Text(
                            stringResource(R.string.profile_search_failed),
                            color = PickerSecondary,
                            modifier = Modifier.padding(20.dp)
                        )
                    }
                } else if (!loading && shown.isEmpty() && query.trim().length >= 2) {
                    item {
                        Text(
                            stringResource(R.string.search_empty_results_title),
                            color = PickerSecondary,
                            modifier = Modifier.padding(20.dp)
                        )
                    }
                }
                itemsIndexed(shown, key = { idx, t -> "$idx-${t.id}" }) { _, track ->
                    val isPlayingNow = currentTrack?.id == track.id
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(track) }
                            .padding(horizontal = 20.dp, vertical = 8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(PickerSurface),
                            contentAlignment = Alignment.Center
                        ) {
                            if (!track.artworkUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = track.artworkUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(Icons.Default.MusicNote, contentDescription = null, tint = PickerSecondary)
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = track.title,
                                color = if (isPlayingNow) ChatPink else Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = buildString {
                                    if (isPlayingNow) {
                                        append(stringResource(R.string.chat_now_playing_tag))
                                        append(" · ")
                                    }
                                    append(track.artist)
                                },
                                color = PickerSecondary,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (track.durationMs > 0L) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = VoiceNotePlayer.formatDuration(track.durationMs),
                                color = PickerSecondary,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Send any song directly to one or more LFly friends (launched from the Player or Track menu).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SendTrackToChatSheet(track: Track, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val user by LFlyAccount.user.collectAsState()
    val demo by org.sonora.android.chat.DemoChat.active.collectAsState()
    val signed = remember(user?.uid) { ChatHub.backend(context, user) }
    val backend = demo ?: signed
    val all by backend.threads.collectAsState()
    val live = all.filterNot { it.friend.deleted }
    var order by remember { mutableStateOf<List<String>?>(null) }
    if (order == null && live.isNotEmpty()) order = live.map { it.friend.id }
    val threads = live.sortedBy { t -> order?.indexOf(t.friend.id)?.takeIf { it >= 0 } ?: Int.MAX_VALUE }
    val sent = remember { mutableStateListOf<String>() }
    var words by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = PickerBg,
        contentColor = Color.White,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 20.dp)) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(PickerSurface),
                    contentAlignment = Alignment.Center
                ) {
                    if (!track.artworkUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = track.artworkUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(Icons.Default.MusicNote, contentDescription = null, tint = PickerSecondary)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.chat_send_to_title), color = PickerSecondary, fontSize = 13.sp)
                    Text(track.title, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, color = PickerSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                if (words.isEmpty()) Text(stringResource(R.string.chat_message_hint), color = PickerSecondary, fontSize = 15.sp)
                BasicTextField(
                    value = words,
                    onValueChange = { words = it.upTo(500) },
                    textStyle = TextStyle(fontFamily = LFlyFont, color = Color.White, fontSize = 15.sp),
                    cursorBrush = SolidColor(ChatPink),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (threads.isEmpty()) {
                Text(
                    stringResource(R.string.chat_send_song_need_friend),
                    color = PickerSecondary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                )
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                itemsIndexed(threads, key = { _, t -> t.friend.id }) { _, t ->
                    val done = t.friend.id in sent
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp)
                    ) {
                        ProfileAvatar(t.friend.name, t.friend.photoUrl, t.friend.id, 46.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            t.friend.name,
                            fontSize = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            if (done) stringResource(R.string.chat_sent_done_song) else stringResource(R.string.chat_send),
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (done) SolidColor(Color.White.copy(alpha = 0.14f))
                                    else Brush.horizontalGradient(listOf(ChatPurple, ChatPink))
                                )
                                .clickable(enabled = !done) {
                                    backend.send(t.friend.id, words, track = track)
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

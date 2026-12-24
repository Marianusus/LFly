package org.sonora.android.ui.chat

import org.sonora.android.ui.theme.dialogEnter

import org.sonora.android.ui.theme.Springs
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.chat.ChatBackend
import org.sonora.android.chat.ChatMessage
import org.sonora.android.chat.ChatNotifier
import org.sonora.android.chat.ChatThread
import org.sonora.android.chat.SharedPlaylist
import org.sonora.android.chat.upTo
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.LocalMotionPreferences
import java.text.DateFormat
import java.util.Date

/**
 * A conversation's details, as Instagram shows them when the name is tapped: who it is with,
 * the songs shared in it (to play them all), a search through its messages, the nickname, its
 * numbers, and deleting it.
 */
@Composable
internal fun ChatInfoScreen(
    thread: ChatThread,
    backend: ChatBackend,
    onBack: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenMessage: (String) -> Unit,
    onPlayTrack: (Track) -> Unit,
    onPlayAll: (List<Track>) -> Unit,
    onPlayList: (List<Track>, Int) -> Unit = { list, _ -> onPlayAll(list) },
    onSavePlaylist: (SharedPlaylist) -> Unit = {},
    onDeleted: () -> Unit,
) {
    val context = LocalContext.current
    val scheme = LocalBackgroundScheme.current
    val friend = thread.friend
    val now = rememberNow()
    val mutedIds by ChatNotifier.muted.collectAsState()
    LaunchedEffect(Unit) { ChatNotifier.loadMuted(context) }
    val isMuted = friend.id in mutedIds
    var query by rememberSaveable(friend.id) { mutableStateOf("") }
    var searching by rememberSaveable(friend.id) { mutableStateOf(false) }
    var mediaTab by rememberSaveable(friend.id) { mutableIntStateOf(0) } // 0 = songs, 1 = photos, 2 = playlists
    var viewingPhoto by remember { mutableStateOf<String?>(null) }
    var openedPlaylist by remember { mutableStateOf<Pair<SharedPlaylist, Boolean>?>(null) }
    var naming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }

    // Newest first, each song once.
    val songs = remember(thread.messages) {
        thread.messages.asReversed().mapNotNull { it.track }.distinctBy { it.id }
    }
    val photos = remember(thread.messages) {
        thread.messages.asReversed().mapNotNull { it.image }
    }
    val sharedPlaylists = remember(thread.messages) {
        thread.messages.asReversed().mapNotNull { m -> m.playlist?.let { it to m.fromMe } }
    }
    val found = remember(thread.messages, query) {
        val q = query.trim()
        if (q.length < 2) emptyList()
        else thread.messages.asReversed().filter { m ->
            m.text.contains(q, ignoreCase = true) ||
                m.track?.let { it.title.contains(q, ignoreCase = true) || it.artist.contains(q, ignoreCase = true) } == true ||
                m.playlist?.name?.contains(q, ignoreCase = true) == true
        }.take(50)
    }
    val reactionsTotal = remember(thread.messages) {
        thread.messages.sumOf { m -> m.reactions.sumOf { (_, c) -> c } }
    }

    LaunchedEffect(searching) { if (searching) runCatching { searchFocus.requestFocus() } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LocalBottomChromeInset.current + 16.dp)
    ) {
        item(key = "bar") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.chat_back), tint = scheme.onBackground)
                }
                Text(
                    stringResource(R.string.chat_info),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, fontSize = 20.sp),
                    color = scheme.onBackground,
                    modifier = Modifier.semantics { heading() }
                )
            }
        }
        item(key = "who") {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 18.dp)
            ) {
                PoppingAvatar {
                    ProfileAvatar(friend.name, friend.photoUrl, friend.id, 96.dp, ring = thread.listening.fresh(now) != null)
                }
                Spacer(Modifier.height(10.dp))
                Text(friend.name, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = scheme.onBackground)
                val sub = listOfNotNull(
                    friend.username?.let { "@$it" },
                    friend.ownName?.takeIf { it != friend.name },
                ).joinToString(" · ")
                if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodyMedium, color = scheme.onBackgroundSecondary)
                if (friend.addedAt > 0) {
                    Text(
                        stringResource(R.string.chat_info_since, DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(friend.addedAt))),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onBackgroundTertiary
                    )
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (friend.uid != null) InfoAction(Icons.Default.Person, stringResource(R.string.chat_info_profile), onClick = onOpenProfile)
                    InfoAction(Icons.Default.Search, stringResource(R.string.chat_info_search)) { searching = !searching }
                    InfoAction(Icons.Default.Edit, stringResource(R.string.chat_info_nickname)) { naming = true }
                    InfoAction(
                        icon = if (isMuted) Icons.Default.NotificationsOff else Icons.Default.Notifications,
                        label = stringResource(if (isMuted) R.string.chat_unmute else R.string.chat_mute),
                        active = isMuted,
                    ) { ChatNotifier.setMuted(context, friend.id, !isMuted) }
                }
            }
        }
        item(key = "search") {
            AnimatedVisibility(visible = searching, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Column {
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
                            if (query.isEmpty()) Text(stringResource(R.string.chat_info_search_hint), color = scheme.onBackgroundSecondary)
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onBackground),
                                cursorBrush = SolidColor(ChatPink),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(searchFocus)
                            )
                        }
                        if (query.isNotEmpty()) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = null,
                                tint = scheme.onBackgroundSecondary,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .clickable { query = "" }
                            )
                        }
                    }
                    if (query.trim().length >= 2 && found.isEmpty()) {
                        Text(
                            stringResource(R.string.chat_info_search_none),
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onBackgroundSecondary,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                        )
                    }
                    found.forEach { m -> FoundRow(m, friend.name) { onOpenMessage(m.id) } }
                }
            }
        }
        item(key = "stats") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(scheme.onBackground.copy(alpha = 0.06f))
                    .padding(vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                InfoStat(thread.messages.size, stringResource(R.string.chat_info_messages))
                InfoStat(thread.messages.count { it.track != null }, stringResource(R.string.chat_info_songs))
                InfoStat(reactionsTotal, "❤️")
            }
        }
        item(key = "media_tabs") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(scheme.onBackground.copy(alpha = 0.06f))
                    .padding(4.dp)
            ) {
                listOf(
                    "${stringResource(R.string.chat_info_tab_songs)} (${songs.size})",
                    "${stringResource(R.string.chat_info_tab_photos)} (${photos.size})",
                    "${stringResource(R.string.chat_info_tab_playlists)} (${sharedPlaylists.size})",
                ).forEachIndexed { idx, label ->
                    val on = mediaTab == idx
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (on) ChatPink else Color.Transparent)
                            .clickable { mediaTab = idx }
                            .padding(vertical = 8.dp, horizontal = 4.dp)
                    ) {
                        Text(
                            text = label,
                            color = if (on) Color.White else scheme.onBackgroundSecondary,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        if (mediaTab == 0) {
            item(key = "songs_title") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.chat_info_shared_songs),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = scheme.onBackground,
                        modifier = Modifier.weight(1f)
                    )
                    if (songs.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(ChatPink)
                                .clickable { onPlayAll(songs) }
                                .padding(start = 10.dp, end = 14.dp, top = 6.dp, bottom = 6.dp)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.chat_info_play_all), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                    }
                }
            }
            item(key = "songs") {
                if (songs.isEmpty()) {
                    Text(
                        stringResource(R.string.chat_info_no_songs),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onBackgroundSecondary,
                        modifier = Modifier.padding(horizontal = 20.dp)
                    )
                } else {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(songs, key = { it.id }) { track ->
                            Column(
                                modifier = Modifier
                                    .width(140.dp)
                                    .clickable { onPlayTrack(track) }
                            ) {
                                AsyncImage(
                                    model = track.artworkUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(140.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(scheme.glassTint)
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(track.title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), color = scheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(track.artist, style = MaterialTheme.typography.bodySmall, color = scheme.onBackgroundSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        } else if (mediaTab == 1) {
            if (photos.isEmpty()) {
                item(key = "no_photos") {
                    Text(
                        stringResource(R.string.chat_info_no_photos),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onBackgroundSecondary,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                    )
                }
            } else {
                val rowsOfThree = photos.chunked(3)
                items(rowsOfThree.size, key = { "photo_row_$it" }) { rowIdx ->
                    val chunk = rowsOfThree[rowIdx]
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 3.dp)
                    ) {
                        chunk.forEach { img ->
                            AsyncImage(
                                model = remember(img) { photoModel(img) },
                                contentDescription = stringResource(R.string.chat_photo),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(scheme.glassTint)
                                    .clickable { viewingPhoto = img }
                            )
                        }
                        repeat(3 - chunk.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        } else {
            if (sharedPlaylists.isEmpty()) {
                item(key = "no_playlists") {
                    Text(
                        stringResource(R.string.chat_info_no_playlists),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onBackgroundSecondary,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                    )
                }
            } else {
                items(sharedPlaylists.size, key = { "pl_$it" }) { idx ->
                    val (pl, mine) = sharedPlaylists[idx]
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { openedPlaylist = pl to mine }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        PlaylistArt(pl.cover, pl.tracks, 56.dp, 10.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                pl.name,
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = scheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                pluralStringResource(R.plurals.chat_playlist_songs, pl.tracks.size, pl.tracks.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onBackgroundSecondary,
                            )
                        }
                        IconButton(onClick = { if (pl.tracks.isNotEmpty()) onPlayList(pl.tracks, 0) }) {
                            Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.chat_playlist_play), tint = ChatPink)
                        }
                    }
                }
            }
        }
        item(key = "delete") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 28.dp)
                    .clickable { deleting = true }
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                Icon(Icons.Default.Delete, contentDescription = null, tint = Color(0xFFFF4D5E))
                Spacer(Modifier.width(14.dp))
                Text(stringResource(R.string.chat_info_delete), color = Color(0xFFFF4D5E), fontWeight = FontWeight.SemiBold)
            }
        }
    }

    if (naming) {
        var nick by remember { mutableStateOf(friend.name) }
        AlertDialog(
            modifier = Modifier.dialogEnter(),
            onDismissRequest = { naming = false },
            title = { Text(stringResource(R.string.chat_info_nickname)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.chat_info_nickname_hint, friend.ownName ?: friend.name), style = MaterialTheme.typography.bodyMedium)
                    OutlinedTextField(value = nick, onValueChange = { nick = it.upTo(40) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    // Saving the name as it is would keep it for ever, even when the friend changes theirs.
                    if (nick.trim() != friend.name) backend.setNickname(friend.id, nick)
                    naming = false
                }) { Text(stringResource(R.string.profile_save)) }
            },
            dismissButton = { TextButton(onClick = { naming = false }) { Text(stringResource(R.string.profile_cancel)) } }
        )
    }
    if (deleting) {
        AlertDialog(
            modifier = Modifier.dialogEnter(),
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(R.string.chat_info_delete_title, friend.name)) },
            text = { Text(stringResource(R.string.chat_info_delete_body)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    backend.removeFriend(friend.id)
                    onDeleted()
                }) { Text(stringResource(R.string.chat_info_delete), color = Color(0xFFFF4D5E)) }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.profile_cancel)) } }
        )
    }
    viewingPhoto?.let { img ->
        ZoomablePhotoViewer(img, onClose = { viewingPhoto = null })
    }
    openedPlaylist?.let { (pl, mine) ->
        SharedPlaylistSheet(
            playlist = pl,
            from = if (mine) null else friend.name,
            onDismiss = { openedPlaylist = null },
            onPlay = { i -> onPlayList(pl.tracks, i) },
            onSave = { onSavePlaylist(pl) },
        )
    }
}

/** The photo grows in with a small bounce when the page opens. */
@Composable
internal fun PoppingAvatar(content: @Composable () -> Unit) {
    val reduce = LocalMotionPreferences.current.reduceMotion
    val scale = remember { Animatable(if (reduce) 1f else 0.7f) }
    LaunchedEffect(Unit) { scale.animateTo(1f, Springs.bouncy()) }
    Box(Modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value }) { content() }
}

@Composable
private fun InfoAction(icon: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(if (active) ChatPink.copy(alpha = 0.22f) else scheme.onBackground.copy(alpha = 0.1f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = if (active) ChatPink else scheme.onBackground, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (active) ChatPink else scheme.onBackground)
    }
}

@Composable
private fun InfoStat(value: Int, label: String) {
    val scheme = LocalBackgroundScheme.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value.toString(), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = scheme.onBackground)
        Text(label, style = MaterialTheme.typography.bodySmall, color = scheme.onBackgroundSecondary, textAlign = TextAlign.Center)
    }
}

@Composable
private fun FoundRow(message: ChatMessage, friendName: String, onClick: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                if (message.fromMe) stringResource(R.string.chat_you) else friendName,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = scheme.onBackgroundSecondary
            )
            Text(
                message.text.ifBlank {
                    message.playlist?.let { stringResource(R.string.chat_sent_playlist, it.name) }
                        ?: message.track?.let { "♪ ${it.title} · ${it.artist}" }.orEmpty()
                },
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(separatorTime(message.sentAt), style = MaterialTheme.typography.labelSmall, color = scheme.onBackgroundTertiary)
    }
}

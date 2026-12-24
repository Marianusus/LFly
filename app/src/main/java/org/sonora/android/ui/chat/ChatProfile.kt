package org.sonora.android.ui.chat

import androidx.compose.animation.core.tween
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import org.sonora.android.chat.TaggedArtist
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import org.sonora.android.R
import org.sonora.android.account.LFlyAccount
import org.sonora.android.api.Track
import org.sonora.android.chat.ChatThread
import org.sonora.android.chat.FriendLink
import org.sonora.android.chat.LFlyProfile
import org.sonora.android.chat.ProfileCard
import org.sonora.android.chat.ProfileStore
import org.sonora.android.chat.SharedPlaylist
import org.sonora.android.data.FriendMix
import org.sonora.android.data.FriendMixes
import org.sonora.android.data.MusicRepository
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.theme.LocalBackgroundScheme

/**
 * A profile, laid out like Instagram's: photo and numbers, name and bio, the buttons, then the
 * most played songs in a grid. [own]: this listener's, which they can edit and share; otherwise
 * the friend's of [thread], whose songs show only when they share their listening.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatProfileScreen(
    thread: ChatThread?,
    /** Someone reached from a friends list, with no conversation here. */
    uid: String?,
    own: Boolean,
    me: LFlyProfile?,
    threads: List<ChatThread>,
    currentTrack: Track?,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
    onPlayTrack: (Track) -> Unit,
    onAddFriend: suspend (String, String) -> String?,
    onOpenFriends: (String?) -> Unit,
    onOpenArtist: (TaggedArtist) -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
    onPlayList: (List<Track>, Int) -> Unit = { _, _ -> },
    onSavePlaylist: (SharedPlaylist) -> Unit = {},
    onSendPlaylist: (String, SharedPlaylist) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val scheme = LocalBackgroundScheme.current
    val user by LFlyAccount.user.collectAsState()
    val otherUid = thread?.friend?.uid ?: uid
    val friendProfile by remember(otherUid) { otherUid?.let { ProfileStore.profile(it) } ?: kotlinx.coroutines.flow.flowOf(null) }
        .collectAsState(initial = null)
    val friendAnswer = rememberAnswer(otherUid) { otherUid?.let { ProfileStore.card(it) } }
    val friendCard = friendAnswer.value
    val friendFriends by remember(otherUid) { otherUid?.let { ProfileStore.friendsOf(it) } ?: kotlinx.coroutines.flow.flowOf(null) }
        .collectAsState(initial = null)
    val sharing by ProfileStore.sharing.collectAsState()
    val stats by MusicRepository.getInstance(context).playStats.collectAsState()
    val ownCard = remember(threads, stats) { ProfileStore.ownCard(context, threads) }
    val now = rememberNow()

    val profile: LFlyProfile? = if (own) me else friendProfile
    val card: ProfileCard? = if (own) ownCard else friendCard
    val name = when {
        own -> profile?.name?.takeIf { it.isNotBlank() } ?: user?.name.orEmpty()
        else -> thread?.friend?.name ?: profile?.name.orEmpty()
    }
    val photo = profile?.photoUrl ?: if (own) user?.photoUrl else thread?.friend?.photoUrl
    val seed = if (own) user?.uid ?: me?.uid.orEmpty() else thread?.friend?.id ?: uid.orEmpty()
    val listeningTrack: Track? = if (own) currentTrack.takeIf { sharing } else thread?.listening.fresh(now)?.track
    val listeningNow = if (own) sharing && currentTrack != null else thread?.listening?.live(now) == true
    val friendsCount = if (own) threads.size else friendFriends?.size ?: card?.friends
    val artists = profile?.artists.orEmpty()

    var sharingSheet by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var monthOpen by remember { mutableStateOf(false) }
    var mixing by remember { mutableStateOf(false) }
    var mix by remember { mutableStateOf<FriendMix?>(null) }
    val scope = rememberCoroutineScope()
    val mixFailed = stringResource(R.string.friend_mix_failed)
    // 0: most played, 1: moments.
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(0) }
    // The phone is often turned to take the photo: the page is made again and must go on.
    var takingMoment by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<Int?>(null) }
    val momentsOwner = if (own) user?.uid ?: me?.uid else otherUid
    val momentsAnswer = rememberAnswer(momentsOwner) { momentsOwner?.let { ProfileStore.moments(it) } }
    val moments = momentsAnswer.value

    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        contentPadding = PaddingValues(bottom = LocalBottomChromeInset.current + 8.dp),
        modifier = modifier.fillMaxSize()
    ) {
        item(key = "bar", span = { GridItemSpan(maxLineSpan) }) {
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
                    text = profile?.username?.takeIf { it.isNotEmpty() } ?: name,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, fontSize = 20.sp),
                    color = scheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() }
                )
                if (own) {
                    IconButton(onClick = { sharingSheet = true }) {
                        Icon(QrIcon, contentDescription = stringResource(R.string.profile_share), tint = scheme.onBackground)
                    }
                }
            }
        }
        item(key = "head", span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PoppingAvatar { ProfileAvatar(name, photo, seed, 88.dp, ring = listeningTrack != null) }
                    Spacer(Modifier.width(18.dp))
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceEvenly) {
                        // The friends number opens the list, when there is one to see.
                        val canOpen = own || friendFriends != null
                        Stat(friendsCount, stringResource(R.string.profile_friends), onClick = if (canOpen) ({ onOpenFriends(if (own) null else otherUid) }) else null)
                        Stat(card?.shared, stringResource(R.string.profile_shared))
                        Stat(card?.hours, stringResource(R.string.profile_hours))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(name, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, fontSize = 15.sp), color = scheme.onBackground)
                val bio = profile?.bio.orEmpty()
                if (bio.isNotBlank()) {
                    Text(bio, style = MaterialTheme.typography.bodyMedium, color = scheme.onBackground)
                } else if (own) {
                    Text(
                        stringResource(R.string.profile_add_bio),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onBackgroundSecondary,
                        modifier = Modifier.clickable(onClick = onEdit)
                    )
                }
                if (artists.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    TaggedArtistsRow(artists, onOpenArtist)
                }
                listeningTrack?.let { track ->
                    Spacer(Modifier.height(12.dp))
                    ListeningCard(track, listeningNow, onClick = { onPlayTrack(track) })
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (own) {
                        ProfileButton(stringResource(R.string.profile_edit), Modifier.weight(1f), onClick = onEdit)
                        ProfileButton(stringResource(R.string.profile_share), Modifier.weight(1f)) { sharingSheet = true }
                    } else if (thread != null) {
                        ProfileButton(stringResource(R.string.profile_message), Modifier.weight(1f), strong = true) { onMessage(thread.friend.id) }
                        // Made from the songs they already share here.
                        val theirs = friendCard?.top.orEmpty()
                        if (theirs.isNotEmpty() && otherUid != null) {
                            ProfileButton(stringResource(if (mixing) R.string.friend_mix_making else R.string.friend_mix_button), Modifier.weight(1f)) {
                                if (!mixing) {
                                    mixing = true
                                    scope.launch {
                                        val made = try {
                                            FriendMixes.get(MusicRepository.getInstance(context), otherUid, theirs) { seed ->
                                                mixClient.getYouTubeRadio(seed.id, limit = 25).getOrNull().orEmpty()
                                            }
                                        } finally {
                                            mixing = false
                                        }
                                        if (made.tracks.isNotEmpty()) mix = made
                                        else android.widget.Toast.makeText(context, mixFailed, android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }
                    }
                }
                if (own) {
                    Spacer(Modifier.height(6.dp))
                    ProfileButton(stringResource(R.string.month_button), Modifier.fillMaxWidth()) { monthOpen = true }
                }
                if (!own && thread == null) {
                    Text(
                        stringResource(R.string.profile_not_friend, name),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onBackgroundSecondary,
                    )
                }
                Spacer(Modifier.height(14.dp))
                ProfileTabs(tab) { tab = it }
                Spacer(Modifier.height(2.dp))
            }
        }
        if (tab == 1) {
            val list = moments
            if (own) {
                item(key = "new_moment") { NewMomentCell(onClick = { takingMoment = true }) }
            }
            if (!momentsAnswer.known) {
                // Still asking: neither "none" nor "only for friends" yet.
            } else if (list == null && !own) {
                item(key = "moments_locked", span = { GridItemSpan(maxLineSpan) }) {
                    EmptyGrid(locked = true, text = stringResource(R.string.moment_locked, name))
                }
            } else if (list.isNullOrEmpty()) {
                item(key = "moments_empty", span = { GridItemSpan(maxLineSpan) }) {
                    EmptyGrid(locked = false, text = if (own) stringResource(R.string.moment_empty_own) else stringResource(R.string.moment_empty, name))
                }
            } else {
                itemsIndexed(list, key = { _, m -> "m-" + m.id }) { i, m ->
                    MomentCell(m, onClick = { viewing = i }, modifier = Modifier.animateItem())
                }
            }
            return@LazyVerticalGrid
        }
        val top = card?.top.orEmpty()
        if (!own && !friendAnswer.known) {
            // Still asking what they share.
        } else if (top.isEmpty()) {
            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                EmptyGrid(
                    locked = !own && card == null,
                    text = when {
                        own -> stringResource(R.string.profile_top_empty_own)
                        card == null -> stringResource(R.string.profile_not_sharing, name)
                        else -> stringResource(R.string.profile_top_empty)
                    }
                )
            }
        } else {
            itemsIndexed(top, key = { i, t -> "top$i-${t.id}" }) { _, track ->
                Box(
                    modifier = Modifier
                        .animateItem()
                        .aspectRatio(1f)
                        .clickable { onPlayTrack(track) }
                ) {
                    AsyncImage(
                        model = track.artworkUrl,
                        contentDescription = track.title + ", " + track.artist,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .background(scheme.glassTint)
                    )
                }
            }
        }
    }

    MomentFlow(open = takingMoment && own, currentTrack = currentTrack, onDone = { takingMoment = false })
    viewing?.let { start ->
        MomentViewer(
            moments = moments.orEmpty(),
            start = start,
            ownerName = name,
            ownerPhoto = photo,
            ownerSeed = seed,
            own = own,
            onPlayTrack = onPlayTrack,
            onClose = { viewing = null },
        )
    }
    if (monthOpen) org.sonora.android.ui.recap.MonthRecapDialog(onDismiss = { monthOpen = false }, onPlayList = onPlayList)
    mix?.let { made ->
        val title = stringResource(R.string.friend_mix_title, name)
        val myName = me?.name?.takeIf { it.isNotBlank() } ?: user?.name.orEmpty()
        val sentTitle = if (myName.isBlank()) stringResource(R.string.friend_mix_button) else stringResource(R.string.friend_mix_sent, myName, name)
        val playlist = remember(made, title) { SharedPlaylist.of(title, null, made.tracks) }
        SharedPlaylistSheet(
            playlist = playlist,
            from = null,
            subtitle = when {
                made.sharedSongs > 0 -> pluralStringResource(R.plurals.friend_mix_shared_songs, made.sharedSongs, made.sharedSongs)
                made.sharedArtists > 0 -> pluralStringResource(R.plurals.friend_mix_shared_artists, made.sharedArtists, made.sharedArtists)
                else -> stringResource(R.string.friend_mix_daily)
            },
            onDismiss = { mix = null },
            onPlay = { i -> onPlayList(playlist.tracks, i) },
            onSave = { onSavePlaylist(playlist) },
            // In the chat it carries both names: "Mix with Giulia" would greet Giulia with their own.
            onSend = thread?.let { t -> { onSendPlaylist(t.friend.id, playlist.copy(name = sentTitle)) } },
        )
    }
    if (sharingSheet && own) {
        ShareProfileSheet(
            name = name,
            username = profile?.username.orEmpty(),
            code = profile?.code.orEmpty(),
            photo = photo,
            seed = seed,
            onDismiss = { sharingSheet = false },
            onAddFriend = onAddFriend,
        )
    }
}

/** Finds the new songs of a mix with a friend. */
private val mixClient by lazy { org.sonora.android.api.YouTubeMusicClient() }

/** The two grids of a profile, as Instagram's tabs: most played songs, and moments. */
@Composable
private fun ProfileTabs(selected: Int, onSelect: (Int) -> Unit) {
    val scheme = LocalBackgroundScheme.current
    val tabs = listOf(
        Icons.Default.GridOn to stringResource(R.string.profile_top),
        Icons.Default.PhotoCamera to stringResource(R.string.moment_tab),
    )
    Row(Modifier.fillMaxWidth()) {
        tabs.forEachIndexed { i, (icon, label) ->
            val on = i == selected
            val alpha by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0.45f, tween(160), label = "tab")
            val line by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, tween(240), label = "tabLine")
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelect(i) }
                    .padding(top = 10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, contentDescription = null, tint = scheme.onBackground.copy(alpha = alpha), modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(label, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = scheme.onBackground.copy(alpha = alpha))
                }
                Spacer(Modifier.height(9.dp))
                Box(
                    Modifier
                        .fillMaxWidth(line.coerceAtLeast(0.001f))
                        .height(2.dp)
                        .background(scheme.onBackground)
                )
            }
        }
    }
    HorizontalDivider(thickness = 0.5.dp, color = scheme.onBackground.copy(alpha = 0.2f))
}

/** The artists tagged on a profile, round as on Spotify; a tap opens the artist. */
@Composable
private fun TaggedArtistsRow(artists: List<TaggedArtist>, onOpen: (TaggedArtist) -> Unit) {
    val scheme = LocalBackgroundScheme.current
    Column {
        Text(
            stringResource(R.string.profile_artists),
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp),
            color = scheme.onBackgroundSecondary
        )
        Spacer(Modifier.height(8.dp))
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(artists.size, key = { artists[it].id }) { i ->
                val artist = artists[i]
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(72.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onOpen(artist) }
                ) {
                    ArtistPicture(artist, 64.dp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        artist.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

/**
 * An artist's round picture. One saved without it (or with a broken one) is looked up on
 * YouTube Music by name; their initial shows meanwhile, and if nothing is found.
 */
@Composable
internal fun ArtistPicture(artist: TaggedArtist, size: androidx.compose.ui.unit.Dp) {
    var url by remember(artist.id, artist.image) { mutableStateOf(artist.image?.let { ArtistPhotos.sharp(it) }) }
    var tried by remember(artist.id) { mutableStateOf(false) }
    LaunchedEffect(artist.id, artist.image) {
        if (url == null && !tried) {
            tried = true
            url = ArtistPhotos.find(artist.name)
        }
    }
    Box(Modifier.size(size).clip(CircleShape)) {
        ProfileAvatar(artist.name, null, artist.id, size)
        url?.let { u ->
            AsyncImage(
                model = u,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onError = { if (!tried) url = null },
                modifier = Modifier.size(size).clip(CircleShape)
            )
        }
    }
}

/** Artist pictures found by name, kept while the app runs. */
internal object ArtistPhotos {
    private val found = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val client by lazy { org.sonora.android.api.YouTubeMusicClient() }

    /** A YouTube picture at a size that stays sharp in a big circle. */
    fun sharp(url: String): String = url.replace(Regex("=w\\d+-h\\d+"), "=w400-h400")

    suspend fun find(name: String): String? {
        val key = name.trim().lowercase()
        if (key.isEmpty()) return null
        found[key]?.let { return it }
        val list = client.searchArtists(name, limit = 5).getOrNull().orEmpty()
        val match = list.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: list.firstOrNull()
        return match?.thumbnailUrl?.takeIf { it.startsWith("http") }?.let { sharp(it) }?.also { found[key] = it }
    }
}

@Composable
private fun Stat(value: Int?, label: String, onClick: (() -> Unit)? = null) {
    val scheme = LocalBackgroundScheme.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        androidx.compose.animation.AnimatedContent(
            targetState = value,
            transitionSpec = {
                (androidx.compose.animation.slideInVertically(tween(240)) { it / 2 } + androidx.compose.animation.fadeIn(tween(240))) togetherWith
                    (androidx.compose.animation.slideOutVertically(tween(160)) { -it / 2 } + androidx.compose.animation.fadeOut(tween(160)))
            },
            label = "stat"
        ) { v ->
            Text(
                text = v?.toString() ?: "–",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = 18.sp),
                color = scheme.onBackground
            )
        }
        Text(label, style = MaterialTheme.typography.bodySmall, color = scheme.onBackground)
    }
}

@Composable
private fun ProfileButton(text: String, modifier: Modifier = Modifier, strong: Boolean = false, onClick: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (strong) ChatPink else scheme.onBackground.copy(alpha = 0.1f))
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = if (strong) Color.White else scheme.onBackground
        )
    }
}

/** What is playing, on the profile: a tap plays it here too. */
@Composable
private fun ListeningCard(track: Track, now: Boolean, onClick: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(scheme.onBackground.copy(alpha = 0.07f))
            .clickable(onClick = onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = track.artworkUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(scheme.glassTint)
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(if (now) R.string.profile_listening_now else R.string.profile_listened_last),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp),
                color = scheme.onBackgroundSecondary
            )
            Text(track.title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), color = scheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, style = MaterialTheme.typography.bodySmall, color = scheme.onBackgroundSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun EmptyGrid(locked: Boolean, text: String) {
    val scheme = LocalBackgroundScheme.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 40.dp, vertical = 36.dp)
    ) {
        if (locked) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(scheme.onBackground.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = scheme.onBackground, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.height(12.dp))
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = scheme.onBackgroundSecondary, textAlign = TextAlign.Center)
    }
}

/** The profile's QR code and friend code, to share; and the scanner, to add a friend's. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareProfileSheet(
    name: String,
    username: String,
    code: String,
    photo: String?,
    seed: String,
    onDismiss: () -> Unit,
    onAddFriend: suspend (String, String) -> String?,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val qr = remember(code, name) { if (code.isBlank()) null else qrBitmap(FriendLink.toUri(code, name)) }
    var adding by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val shareText = stringResource(R.string.profile_share_text, code)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF151517),
        contentColor = Color.White,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 20.dp)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.White)
                    .padding(20.dp)
            ) {
                if (qr != null) {
                    Image(qr, contentDescription = stringResource(R.string.profile_qr), modifier = Modifier.size(220.dp))
                } else {
                    Box(Modifier.size(220.dp), contentAlignment = Alignment.Center) { Text("…", color = Color.Black) }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProfileAvatar(name, photo, seed, 28.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = username.takeIf { it.isNotEmpty() }?.let { "@$it" } ?: name,
                        color = Color.Black,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    code.ifBlank { "…" },
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                )
                IconButton(onClick = { clipboard.setText(AnnotatedString(code)) }, enabled = code.isNotBlank()) {
                    Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.chat_copy_code), tint = Color.White.copy(alpha = 0.7f))
                }
            }
            Text(
                stringResource(R.string.profile_qr_hint),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.65f),
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                SheetAction(Icons.Default.Share, stringResource(R.string.profile_share_link), Modifier.weight(1f), enabled = code.isNotBlank()) {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareText)
                    context.startActivity(Intent.createChooser(send, null))
                }
                SheetAction(Icons.Default.QrCodeScanner, stringResource(R.string.chat_scan_qr), Modifier.weight(1f)) { adding = true }
            }
        }
    }
    if (adding) {
        AddFriendDialog(
            onDismiss = { adding = false },
            onAdd = onAddFriend,
        )
    }
}

@Composable
private fun SheetAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 14.dp)
    ) {
        Icon(icon, contentDescription = null, tint = Color.White)
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = Color.White)
    }
}

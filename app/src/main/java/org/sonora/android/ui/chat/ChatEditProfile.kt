package org.sonora.android.ui.chat

import org.sonora.android.ui.theme.LFlyFont
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.sonora.android.R
import org.sonora.android.api.YouTubeMusicClient
import org.sonora.android.chat.LFlyProfile
import org.sonora.android.chat.PhotoChange
import org.sonora.android.chat.ProfileStore
import org.sonora.android.chat.TaggedArtist
import org.sonora.android.chat.upTo
import org.sonora.android.ui.components.LocalBottomChromeInset

private val EditBackground = Color(0xFF121212)
private val EditLine = Color(0xFF3E3E3E)
private val EditMuted = Color(0xFFB3B3B3)

/**
 * What is being changed on the profile. It stays until the page is closed, so turning the phone
 * does not throw it away.
 */
internal class ProfileEdits private constructor(profile: LFlyProfile, fallbackName: String) {
    private val uid = profile.uid
    var name by mutableStateOf(profile.name.ifBlank { fallbackName })
    var username by mutableStateOf(profile.username)
    var bio by mutableStateOf(profile.bio)
    val artists = mutableStateListOf<TaggedArtist>().apply { addAll(profile.artists) }
    var photo by mutableStateOf<PhotoChange>(PhotoChange.Keep)

    companion object {
        private var open: ProfileEdits? = null

        fun of(profile: LFlyProfile, fallbackName: String): ProfileEdits =
            open?.takeIf { it.uid == profile.uid } ?: ProfileEdits(profile, fallbackName).also { open = it }

        /** The page was closed, saved or not. */
        fun forget() {
            open = null
        }
    }
}

/**
 * Editing the profile, laid out like Spotify's: a dark page with Cancel and Save at the top, the
 * photo big in the middle with "Change photo", then name, @username and bio on underlined fields,
 * and the artists the listener tags on their profile.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatEditProfileScreen(
    profile: LFlyProfile?,
    fallbackName: String,
    fallbackPhoto: String?,
    seed: String,
    onDone: () -> Unit,
) {
    BackHandler(onBack = onDone)
    if (profile == null) {
        // Not here yet (a phone just signed in): an empty form, once saved, would clear the bio
        // and the artists that are on the server.
        Column(Modifier.fillMaxSize().background(EditBackground).statusBarsPadding()) {
            TextButton(onClick = onDone, modifier = Modifier.padding(4.dp)) {
                Text(stringResource(R.string.profile_cancel), color = Color.White, fontSize = 15.sp)
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White)
            }
        }
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val edits = remember { ProfileEdits.of(profile, fallbackName) }
    val name = edits.name
    val username = edits.username
    val bio = edits.bio
    val artists = edits.artists
    val photo = edits.photo
    var photoMenu by remember { mutableStateOf(false) }
    var tagging by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val taken = stringResource(R.string.profile_username_taken)
    val invalid = stringResource(R.string.profile_username_rules)
    val failed = stringResource(R.string.profile_save_failed)
    val photoFailed = stringResource(R.string.profile_photo_failed)
    val usernameOk = username.isEmpty() || ProfileStore.USERNAME.matches(username)

    val shownPhoto: String? = when (val p = photo) {
        PhotoChange.Keep -> profile.photoUrl ?: fallbackPhoto
        PhotoChange.Remove -> fallbackPhoto?.takeIf { !it.startsWith("data:") && !profile.ownPhoto }
        is PhotoChange.Set -> p.dataUri
    }
    val hasOwnPhoto = when (photo) {
        PhotoChange.Keep -> profile.ownPhoto
        PhotoChange.Remove -> false
        is PhotoChange.Set -> true
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) ChatWork.scope.launch {
            val encoded = withContext(Dispatchers.Default) { encodeProfilePhoto(context, uri) }
            if (encoded != null) edits.photo = PhotoChange.Set(encoded) else error = photoFailed
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(EditBackground)
            .statusBarsPadding()
            .padding(bottom = maxOf(WindowInsets.ime.asPaddingValues().calculateBottomPadding(), LocalBottomChromeInset.current))
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp)
        ) {
            TextButton(onClick = onDone) { Text(stringResource(R.string.profile_cancel), color = Color.White, fontSize = 15.sp) }
            Text(
                stringResource(R.string.profile_edit),
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() }
            )
            Box(Modifier.width(88.dp), contentAlignment = Alignment.CenterEnd) {
                if (saving) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.padding(end = 16.dp).size(20.dp))
                } else {
                    TextButton(
                        enabled = name.isNotBlank() && usernameOk,
                        onClick = {
                            saving = true
                            error = null
                            scope.launch {
                                ProfileStore.save(name, username, bio, artists.toList(), photo)
                                    .onSuccess { onDone() }
                                    .onFailure {
                                        error = when {
                                            it is ProfileStore.UsernameTaken || it.cause is ProfileStore.UsernameTaken -> taken
                                            it is IllegalArgumentException -> invalid
                                            else -> failed
                                        }
                                    }
                                saving = false
                            }
                        }
                    ) {
                        Text(
                            stringResource(R.string.profile_save),
                            color = if (name.isNotBlank() && usernameOk) Color.White else EditMuted.copy(alpha = 0.5f),
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                    }
                }
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
        ) {
            Spacer(Modifier.height(20.dp))
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { photoMenu = true }
            ) {
                PoppingAvatar { ProfileAvatar(name.ifBlank { "?" }, shownPhoto, seed, 148.dp) }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.profile_change_photo),
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable { photoMenu = true }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
            Spacer(Modifier.height(28.dp))

            UnderlinedField(stringResource(R.string.profile_name), name, { edits.name = it.upTo(40) })
            UnderlinedField(
                label = stringResource(R.string.profile_username),
                value = username,
                onValue = { v ->
                    edits.username = v.lowercase().removePrefix("@").filter { it.isLetterOrDigit() || it == '.' || it == '_' }.take(24)
                    error = null
                },
                prefix = "@",
                note = if (!usernameOk) invalid else stringResource(R.string.profile_username_hint),
                noteError = !usernameOk,
            )
            UnderlinedField(
                label = stringResource(R.string.profile_bio),
                value = bio,
                onValue = { edits.bio = it.upTo(150) },
                singleLine = false,
                note = "${bio.length}/150",
            )
            error?.let {
                Text(it, color = Color(0xFFFF6B6B), fontSize = 13.sp, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }

            Spacer(Modifier.height(26.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.profile_artists).lowercase().replaceFirstChar { it.titlecase() }, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(
                        stringResource(R.string.profile_artists_hint, ProfileStore.MAX_ARTISTS),
                        color = EditMuted,
                        fontSize = 13.sp
                    )
                }
                Text(
                    "${artists.size}/${ProfileStore.MAX_ARTISTS}",
                    color = EditMuted,
                    fontSize = 13.sp
                )
            }
            Spacer(Modifier.height(12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                artists.forEach { a ->
                    ArtistChip(a, onRemove = { artists.remove(a) })
                }
                if (artists.size < ProfileStore.MAX_ARTISTS) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White)
                            .clickable { tagging = true }
                            .padding(start = 10.dp, end = 14.dp, top = 8.dp, bottom = 8.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.profile_tag_artists), color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
            Spacer(Modifier.height(40.dp))
        }
    }

    if (photoMenu) {
        PhotoMenu(
            canRemove = hasOwnPhoto,
            onPick = {
                photoMenu = false
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onRemove = {
                photoMenu = false
                edits.photo = PhotoChange.Remove
            },
            onDismiss = { photoMenu = false }
        )
    }
    if (tagging) {
        TagArtistsSheet(
            tagged = artists,
            onToggle = { a ->
                val i = artists.indexOfFirst { it.id == a.id }
                if (i >= 0) artists.removeAt(i)
                else if (artists.size < ProfileStore.MAX_ARTISTS) artists.add(a)
            },
            onDismiss = { tagging = false }
        )
    }
}

/** A Spotify-style field: a small grey label, white text, a thin line under it. */
@Composable
private fun UnderlinedField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    prefix: String? = null,
    singleLine: Boolean = true,
    note: String? = null,
    noteError: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(label, color = EditMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (prefix != null) Text(prefix, color = EditMuted, fontSize = 17.sp)
            BasicTextField(
                value = value,
                onValueChange = onValue,
                singleLine = singleLine,
                maxLines = if (singleLine) 1 else 4,
                textStyle = TextStyle(fontFamily = LFlyFont, color = Color.White, fontSize = 17.sp),
                cursorBrush = SolidColor(ChatPink),
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 6.dp)
                    .onFocusChanged { focused = it.isFocused }
            )
        }
        HorizontalDivider(thickness = if (focused) 2.dp else 1.dp, color = if (focused) Color.White else EditLine)
        if (note != null) {
            Text(note, color = if (noteError) Color(0xFFFF6B6B) else EditMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun ArtistChip(artist: TaggedArtist, onRemove: () -> Unit) {
    val removeLabel = stringResource(R.string.profile_untag, artist.name)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0xFF2A2A2A))
            .padding(start = 4.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
    ) {
        ArtistPicture(artist, 28.dp)
        Spacer(Modifier.width(8.dp))
        Text(artist.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp))
        Spacer(Modifier.width(4.dp))
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .clickable(onClickLabel = removeLabel, onClick = onRemove),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Close, contentDescription = removeLabel, tint = EditMuted, modifier = Modifier.size(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhotoMenu(canRemove: Boolean, onPick: () -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF242424),
        contentColor = Color.White,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 24.dp)) {
            MenuRow(stringResource(R.string.profile_choose_photo), Color.White, onPick)
            if (canRemove) MenuRow(stringResource(R.string.profile_remove_photo), Color(0xFFFF6B6B), onRemove)
        }
    }
}

@Composable
private fun MenuRow(text: String, color: Color, onClick: () -> Unit) {
    Text(
        text,
        color = color,
        fontSize = 16.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 16.dp)
    )
}

/** Searching YouTube Music's artists, to tag them: a tap tags or untags. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TagArtistsSheet(tagged: List<TaggedArtist>, onToggle: (TaggedArtist) -> Unit, onDismiss: () -> Unit) {
    val client = remember { YouTubeMusicClient() }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<TaggedArtist>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    // The answer for these words is here: only then "none found".
    var asked by remember { mutableStateOf(false) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) {
        delay(300)
        runCatching { focus.requestFocus() }
    }

    LaunchedEffect(query) {
        val q = query.trim()
        failed = false
        asked = false
        if (q.length < 2) {
            results = emptyList()
            loading = false
            return@LaunchedEffect
        }
        loading = true
        delay(350)
        client.searchArtists(q, limit = 12)
            .onSuccess { list ->
                asked = true
                results = list.mapNotNull { a ->
                    val id = a.browseId ?: a.channelId ?: return@mapNotNull null
                    TaggedArtist(id, a.name, a.thumbnailUrl?.takeIf { it.startsWith("http") }?.let { ArtistPhotos.sharp(it) })
                }.distinctBy { it.id }
            }
            .onFailure {
                failed = true
                results = emptyList()
            }
        loading = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF181818),
        contentColor = Color.White,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                Text(stringResource(R.string.profile_tag_artists), fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.profile_done), color = ChatPink, fontWeight = FontWeight.Bold) }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF2A2A2A))
                    .padding(horizontal = 12.dp, vertical = 12.dp)
            ) {
                Icon(Icons.Default.Search, contentDescription = null, tint = EditMuted, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(stringResource(R.string.profile_search_artists), color = EditMuted, fontSize = 15.sp)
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
                if (loading) CircularProgressIndicator(color = EditMuted, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
            }
            // What is already tagged stays on top, so it can be untagged here too.
            val shown = (if (query.isBlank()) tagged else results)
            LazyColumn(Modifier.fillMaxWidth().height(440.dp)) {
                if (failed && query.isNotBlank()) {
                    item { Text(stringResource(R.string.profile_search_failed), color = EditMuted, modifier = Modifier.padding(20.dp)) }
                } else if (asked && results.isEmpty() && query.isNotBlank()) {
                    item { Text(stringResource(R.string.profile_no_artist, query.trim()), color = EditMuted, modifier = Modifier.padding(20.dp)) }
                }
                items(shown, key = { it.id }) { a ->
                    val on = tagged.any { it.id == a.id }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .animateItem()
                            .fillMaxWidth()
                            .clickable { onToggle(a) }
                            .padding(horizontal = 20.dp, vertical = 8.dp)
                    ) {
                        ArtistPicture(a, 52.dp)
                        Spacer(Modifier.width(14.dp))
                        Text(a.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        AnimatedVisibility(visible = on, enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(ChatPink),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Check, contentDescription = stringResource(R.string.profile_tagged), tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

package org.sonora.android.ui.chat

import org.sonora.android.ui.components.DarkSheet
import org.sonora.android.ui.theme.LFlyFont
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.chat.Moment
import org.sonora.android.chat.ProfileStore
import org.sonora.android.chat.upTo
import org.sonora.android.ui.theme.LocalBackgroundScheme
import java.io.File

/** A moment in the profile grid: the photo, with the song's cover in the corner. */
@Composable
internal fun MomentCell(moment: Moment, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .aspectRatio(3f / 4f)
            .background(Color(0xFF1C1C1E))
            .clickable(onClick = onClick)
    ) {
        AsyncImage(
            model = remember(moment.image) { photoModel(moment.image) },
            contentDescription = moment.caption.ifBlank { null },
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        moment.track?.artworkUrl?.let { cover ->
            AsyncImage(
                model = cover,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
                    .size(26.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .border(1.5.dp, Color.White, RoundedCornerShape(6.dp))
            )
        }
    }
}

/** The first cell of this listener's moments: take a new one. */
@Composable
internal fun NewMomentCell(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .aspectRatio(3f / 4f)
            .background(Brush.linearGradient(listOf(ChatPink.copy(alpha = 0.35f), ChatPurple.copy(alpha = 0.35f))))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(Color.White),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.PhotoCamera, contentDescription = null, tint = Color.Black)
        }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.moment_new), color = LocalBackgroundScheme.current.onBackground, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

/**
 * The moment being made. It stays while LFly runs: the camera is often held on its side, and each
 * turn of the phone makes the screen again, which must not lose the photo or post it twice.
 */
private object MomentDraft {
    var image by mutableStateOf<String?>(null)
    var caption by mutableStateOf("")
    var withSong by mutableStateOf(true)
    var reading by mutableStateOf(false)
    var posting by mutableStateOf(false)
    /** What went wrong with the photo, or with posting it. */
    var problem by mutableStateOf<String?>(null)
    /** Set once posted, until the page has closed its sheet. */
    var posted by mutableStateOf(false)

    fun clear() {
        image = null
        caption = ""
        withSong = true
        problem = null
    }
}

/**
 * Taking a moment, from the camera or the gallery, then the Snap-like screen to post it with the
 * song playing. Shown while [open]; [onDone] closes it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MomentFlow(open: Boolean, currentTrack: Track?, onDone: () -> Unit) {
    val draft = MomentDraft
    val picker = rememberPhotoPicker(
        onPhoto = {
            draft.clear()
            draft.image = it
        },
        onFailed = { draft.problem = it },
        onReading = {
            draft.reading = it
            if (it) draft.problem = null
        },
    )
    if (draft.posted) {
        LaunchedEffect(Unit) {
            draft.posted = false
            onDone()
        }
    }

    if (open && draft.image == null && !draft.reading) {
        DarkSheet(
            onDismissRequest = {
                draft.problem = null
                onDone()
            },
            containerColor = Color(0xFF1C1C1E),
        ) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 24.dp)) {
                Text(
                    stringResource(R.string.moment_new_title),
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    modifier = Modifier.padding(horizontal = 24.dp)
                )
                Text(
                    currentTrack?.let { stringResource(R.string.moment_with_song, it.title) } ?: stringResource(R.string.moment_without_song),
                    color = Color(0xFFB3B3B3),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp)
                )
                draft.problem?.let {
                    Text(it, color = Color(0xFFFF6B6B), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 24.dp))
                }
                Spacer(Modifier.height(8.dp))
                SourceRow(Icons.Default.PhotoCamera, stringResource(R.string.moment_take)) {
                    draft.problem = null
                    picker.takePhoto()
                }
                SourceRow(Icons.Default.PhotoLibrary, stringResource(R.string.moment_pick)) {
                    draft.problem = null
                    picker.pickGallery()
                }
            }
        }
    }
    if (open && draft.reading) {
        Dialog(onDismissRequest = {}) { CircularProgressIndicator(color = Color.White) }
    }
    draft.image?.let { photo ->
        MomentComposer(
            image = photo,
            track = currentTrack,
            onRetake = { draft.clear() },
            onClose = {
                draft.clear()
                onDone()
            },
        )
    }
}

@Composable
private fun SourceRow(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp)
    ) {
        Icon(icon, contentDescription = null, tint = Color.White)
        Spacer(Modifier.width(16.dp))
        Text(text, fontSize = 16.sp, color = Color.White)
    }
}

/** The photo big, the song as a sticker, a caption band across it: then Post. */
@Composable
private fun MomentComposer(image: String, track: Track?, onRetake: () -> Unit, onClose: () -> Unit) {
    val draft = MomentDraft
    val failed = stringResource(R.string.moment_failed)
    val context = LocalContext.current
    val stamp = remember { momentStamp(context) }
    val filters = rememberPagerState { MomentFilter.entries.size }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        FullScreenDialogWindow()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(4.dp)) {
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = stringResource(R.string.moment_close), tint = Color.White) }
                Spacer(Modifier.weight(1f))
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xFF111111))
            ) {
                MomentFilterPager(image, stamp, filters, Modifier.fillMaxSize())
                // The caption band, across the middle as on Snapchat.
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (draft.caption.isEmpty()) Text(stringResource(R.string.moment_caption_hint), color = Color.White.copy(alpha = 0.6f), fontSize = 17.sp)
                    BasicTextField(
                        value = draft.caption,
                        onValueChange = { draft.caption = it.upTo(ProfileStore.MOMENT_CAPTION) },
                        textStyle = TextStyle(fontFamily = LFlyFont, color = Color.White, fontSize = 17.sp, textAlign = TextAlign.Center),
                        cursorBrush = SolidColor(Color.White),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (track != null) {
                    Box(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
                        RemovableSticker(draft.withSong, track) { draft.withSong = false }
                    }
                }
            }
            draft.problem?.let {
                Text(it, color = Color(0xFFFF6B6B), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Text(
                    stringResource(R.string.moment_retake),
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable(onClick = onRetake)
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                )
                Spacer(Modifier.weight(1f))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Brush.horizontalGradient(listOf(ChatPurple, ChatPink)))
                        .clickable(enabled = !draft.posting) {
                            draft.posting = true
                            draft.problem = null
                            ChatWork.scope.launch {
                                val filter = MomentFilter.entries[filters.currentPage]
                                val photo = if (filter == MomentFilter.ORIGINAL) image else withContext(Dispatchers.Default) {
                                    decodePhoto(image)?.let { encodeJpeg(applyMomentFilter(it, filter, stamp)) }
                                } ?: image
                                ProfileStore.postMoment(photo, track.takeIf { draft.withSong }, draft.caption)
                                    .onSuccess {
                                        // Closed meanwhile, and another photo taken: that one stays.
                                        if (draft.image == image) {
                                            draft.clear()
                                            draft.posted = true
                                        }
                                    }
                                    .onFailure { if (draft.image == image) draft.problem = failed }
                                draft.posting = false
                            }
                        }
                        .padding(horizontal = 24.dp, vertical = 12.dp)
                ) {
                    if (draft.posting) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    else Text(stringResource(R.string.moment_post), color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun RemovableSticker(visible: Boolean, track: Track, onRemove: () -> Unit) {
    AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
        SongSticker(track, onRemove = onRemove)
    }
}

/** The song of a moment, as a sticker on the photo. */
@Composable
private fun SongSticker(track: Track, onRemove: (() -> Unit)? = null, onPlay: (() -> Unit)? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .then(if (onPlay != null) Modifier.clickable(onClick = onPlay) else Modifier)
            .padding(start = 6.dp, end = 10.dp, top = 6.dp, bottom = 6.dp)
    ) {
        AsyncImage(
            model = track.artworkUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFDDDDDD))
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.width(150.dp)) {
            Text(track.title, color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, color = Color(0xFF555555), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        when {
            onRemove != null -> Icon(
                Icons.Default.Close,
                contentDescription = stringResource(R.string.moment_remove_song),
                tint = Color(0xFF555555),
                modifier = Modifier.size(28.dp).clip(CircleShape).clickable(onClick = onRemove).padding(4.dp)
            )
            onPlay != null -> Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.moment_play), tint = Color.Black)
            else -> Icon(Icons.Default.MusicNote, contentDescription = null, tint = Color.Black)
        }
    }
}

/**
 * The moments full screen, one after the other like stories: tap the right side for the next,
 * the left for the one before, or swipe. The song can be played from its sticker.
 */
@Composable
internal fun MomentViewer(
    moments: List<Moment>,
    start: Int,
    ownerName: String,
    ownerPhoto: String?,
    ownerSeed: String,
    own: Boolean,
    onPlayTrack: (Track) -> Unit,
    onClose: () -> Unit,
) {
    if (moments.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val pager = rememberPagerState(initialPage = start.coerceIn(0, moments.size - 1)) { moments.size }
    val safePage = pager.currentPage.coerceIn(0, moments.lastIndex)
    val latestCount by androidx.compose.runtime.rememberUpdatedState(moments.size)
    val scope = rememberCoroutineScope()
    val now = rememberNow()
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        FullScreenDialogWindow()
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
                val m = moments.getOrNull(page) ?: return@HorizontalPager
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(page) {
                            detectTapGestures { offset ->
                                scope.launch {
                                    if (offset.x > size.width / 3f) {
                                        if (page < latestCount - 1) pager.animateScrollToPage(page + 1) else onClose()
                                    } else if (page > 0) pager.animateScrollToPage(page - 1)
                                }
                            }
                        }
                ) {
                    AsyncImage(
                        model = remember(m.image) { photoModel(m.image) },
                        contentDescription = m.caption.ifBlank { null },
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (m.caption.isNotBlank()) {
                        Text(
                            m.caption,
                            color = Color.White,
                            fontSize = 17.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .fillMaxWidth()
                                .background(Color.Black.copy(alpha = 0.55f))
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        )
                    }
                    m.track?.let { t ->
                        Box(Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(18.dp)) {
                            SongSticker(t, onPlay = { onPlayTrack(t) })
                        }
                    }
                }
            }
            // Top: one bar per moment, who and when, close and delete.
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent)))
                    .statusBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                    moments.indices.forEach { i ->
                        val fill by animateFloatAsState(if (i <= safePage) 1f else 0.35f, tween(240), label = "bar")
                        Box(
                            Modifier
                                .weight(1f)
                                .height(3.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color.White.copy(alpha = fill))
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProfileAvatar(ownerName, ownerPhoto, ownerSeed, 34.dp)
                    Spacer(Modifier.width(10.dp))
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            ownerName,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(ago(moments[safePage].at, now), color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp, maxLines = 1)
                    }
                    if (own) {
                        IconButton(onClick = {
                            val current = moments.getOrNull(pager.currentPage.coerceIn(0, moments.lastIndex)) ?: return@IconButton
                            ProfileStore.deleteMoment(current.id)
                            if (moments.size <= 1) onClose()
                        }) { Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.moment_delete), tint = Color.White) }
                    }
                    IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = stringResource(R.string.moment_close), tint = Color.White) }
                }
            }
        }
    }
}

/** Where the camera app puts the photo: always the same file, the next photo takes its place. */
private fun shotFile(context: Context): File = File(File(context.cacheDir, "moments").apply { mkdirs() }, "shot.jpg")

private fun shotUri(context: Context): Uri =
    FileProvider.getUriForFile(context, context.packageName + ".moments", shotFile(context))

private fun declaresCamera(context: Context): Boolean = runCatching {
    @Suppress("DEPRECATION")
    context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        .requestedPermissions.orEmpty().contains(Manifest.permission.CAMERA)
}.getOrDefault(false)


/** Taking a photo or choosing one, for the chat and for moments. */
internal class PhotoPicker(val takePhoto: () -> Unit, val pickGallery: () -> Unit)

/**
 * [onPhoto] gets the photo as a small JPEG data URI, [onFailed] why there is none, [onReading]
 * whether one is being read. All three may be called after the screen was made again (the phone is
 * often turned to take a photo): they must keep what they get outside it.
 */
@Composable
internal fun rememberPhotoPicker(
    onPhoto: (String) -> Unit,
    onFailed: (String) -> Unit,
    onReading: (Boolean) -> Unit = {},
): PhotoPicker {
    val context = LocalContext.current
    val unreadable = stringResource(R.string.profile_photo_failed)
    val noCamera = stringResource(R.string.chat_camera_permission_needed)
    fun read(uri: Uri) {
        val app = context.applicationContext
        onReading(true)
        ChatWork.scope.launch {
            val encoded = withContext(Dispatchers.Default) { encodeMomentPhoto(app, uri) }
            if (encoded != null) onPhoto(encoded) else onFailed(unreadable)
            onReading(false)
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) read(shotUri(context))
    }
    fun openCamera() {
        // The photo before this one must not come back if the camera app leaves none.
        shotFile(context).delete()
        runCatching { camera.launch(shotUri(context)) }.onFailure { onFailed(unreadable) }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openCamera() else onFailed(noCamera)
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) read(uri)
    }
    return remember(context, unreadable) {
        PhotoPicker(
            takePhoto = {
                // The camera app may only be called once the camera is allowed, when LFly declares it.
                if (declaresCamera(context) && ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    permission.launch(Manifest.permission.CAMERA)
                } else openCamera()
            },
            pickGallery = {
                runCatching { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                    .onFailure { onFailed(unreadable) }
            },
        )
    }
}

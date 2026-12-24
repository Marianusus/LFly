package org.sonora.android.ui.chat

import org.sonora.android.ui.theme.rememberContinuousFloat
import org.sonora.android.ui.haptics.rememberLFlyHaptics
import org.sonora.android.ui.haptics.Haptic
import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.chat.ChatMessage
import org.sonora.android.chat.VoiceNotePlayer
import org.sonora.android.chat.VoiceNoteRecorder
import org.sonora.android.ui.theme.LocalBackgroundScheme
import java.io.File
import java.io.FileOutputStream

internal val QUICK_REACTIONS = listOf("❤️", "😂", "😮", "😢", "🔥", "👍")

/**
 * Instagram-style long-press sheet for a message: quick emoji reaction picker + Reply, Copy, Save Photo, Unsend.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MessageActionsSheet(
    message: ChatMessage,
    onDismiss: () -> Unit,
    onReact: (String) -> Unit,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onSavePhoto: () -> Unit,
    onDelete: () -> Unit,
) {
    val haptics = rememberLFlyHaptics()
    val activeReaction = message.effectiveMyReaction

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF1A1A1E),
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp)
        ) {
            // Quick emoji reaction bar
            Row(
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .padding(vertical = 8.dp, horizontal = 8.dp)
            ) {
                QUICK_REACTIONS.forEach { emoji ->
                    val selected = activeReaction == emoji
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(if (selected) ChatPink.copy(alpha = 0.25f) else Color.Transparent)
                            .then(
                                if (selected) Modifier.border(1.5.dp, ChatPink, CircleShape)
                                else Modifier
                            )
                            .clickable {
                                haptics.play(Haptic.LongPress)
                                onReact(emoji)
                                onDismiss()
                            }
                    ) {
                        Text(emoji, fontSize = 24.sp)
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            Spacer(Modifier.height(4.dp))

            ActionSheetRow(
                icon = Icons.AutoMirrored.Filled.Reply,
                label = stringResource(R.string.chat_reply),
                tint = Color.White,
                onClick = { onDismiss(); onReply() }
            )
            if (message.text.isNotBlank()) {
                ActionSheetRow(
                    icon = Icons.Default.ContentCopy,
                    label = stringResource(R.string.chat_action_copy),
                    tint = Color.White,
                    onClick = { onDismiss(); onCopy() }
                )
            }
            if (message.image != null) {
                ActionSheetRow(
                    icon = Icons.Default.Download,
                    label = stringResource(R.string.chat_action_save_photo),
                    tint = Color.White,
                    onClick = { onDismiss(); onSavePhoto() }
                )
            }
            if (message.fromMe) {
                ActionSheetRow(
                    icon = Icons.Default.Delete,
                    label = stringResource(R.string.chat_action_unsend),
                    tint = Color(0xFFFF5A68),
                    onClick = { onDismiss(); onDelete() }
                )
            }
        }
    }
}

@Composable
private fun ActionSheetRow(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp)
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Text(label, color = tint, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    }
}

/**
 * Full-screen photo viewer with pinch-to-zoom, pan, double-tap zoom, close button and save-to-gallery.
 */
@Composable
internal fun ZoomablePhotoViewer(image: String, onClose: () -> Unit) {
    val save = rememberPhotoSaver()
    var scale by remember(image) { mutableFloatStateOf(1f) }
    var offset by remember(image) { mutableStateOf(Offset.Zero) }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        FullScreenDialogWindow()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = remember(image) { photoModel(image) },
                contentDescription = stringResource(R.string.chat_photo),
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(image) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (scale * zoom).coerceIn(1f, 4f)
                            scale = newScale
                            offset = if (newScale > 1.02f) {
                                val maxX = size.width * (newScale - 1f) / 2f
                                val maxY = size.height * (newScale - 1f) / 2f
                                Offset(
                                    (offset.x + pan.x).coerceIn(-maxX, maxX),
                                    (offset.y + pan.y).coerceIn(-maxY, maxY),
                                )
                            } else Offset.Zero
                        }
                    }
                    .pointerInput(image) {
                        detectTapGestures(
                            onTap = { if (scale <= 1.05f) onClose() },
                            onDoubleTap = {
                                if (scale > 1.2f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    scale = 2.5f
                                }
                            }
                        )
                    }
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    }
            )
            // Top bar with Close & Save
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent)))
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.moment_close), tint = Color.White)
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { save(image) }) {
                    Icon(Icons.Default.Download, contentDescription = stringResource(R.string.chat_action_save_photo), tint = Color.White)
                }
            }
        }
    }
}

/**
 * Saves a photo of the chat in the gallery and says how it went. Android 8 and 9 want the
 * listener's permission first.
 */
@Composable
internal fun rememberPhotoSaver(): (String) -> Unit {
    val context = LocalContext.current
    val savedMsg = stringResource(R.string.chat_photo_saved)
    val failedMsg = stringResource(R.string.chat_photo_save_failed)
    var waiting by remember { mutableStateOf<String?>(null) }
    fun save(image: String) {
        // The photo may be closed meanwhile: it is saved, and said, all the same.
        val app = context.applicationContext
        ChatWork.scope.launch {
            val ok = withContext(Dispatchers.IO) { saveChatPhotoToGallery(app, image) }
            Toast.makeText(app, if (ok) savedMsg else failedMsg, Toast.LENGTH_SHORT).show()
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val image = waiting
        waiting = null
        if (granted && image != null) save(image)
        else if (!granted) Toast.makeText(context, failedMsg, Toast.LENGTH_SHORT).show()
    }
    return { image ->
        val mayWrite = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        if (mayWrite) save(image)
        else {
            waiting = image
            permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }
}

/** Saves a chat data-URI JPEG photo into Pictures/LFly. */
private fun saveChatPhotoToGallery(context: Context, dataUri: String): Boolean = runCatching {
    // Decoded and compressed again: only pixels reach the gallery, nothing hidden in the file.
    val safe = org.sonora.android.chat.MediaGuard.safeJpeg(dataUri) ?: return false
    val bitmap = android.graphics.BitmapFactory.decodeByteArray(safe, 0, safe.size) ?: return false
    val bytes = java.io.ByteArrayOutputStream().use { out ->
        bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, out)
        out.toByteArray()
    }
    val fileName = "LFly_chat_${System.currentTimeMillis()}.jpg"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/LFly")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        val written = runCatching { resolver.openOutputStream(uri)?.use { it.write(bytes) } }.getOrNull()
        if (written == null) {
            // A full phone: no empty photo is left in the gallery's list.
            resolver.delete(uri, null, null)
            return false
        }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        true
    } else {
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "LFly").apply { mkdirs() }
        val file = File(dir, fileName)
        FileOutputStream(file).use { it.write(bytes) }
        // The gallery finds it now, not at the next restart of the phone.
        MediaScannerConnection.scanFile(context, arrayOf(file.path), arrayOf("image/jpeg"), null)
        true
    }
}.getOrDefault(false)

/**
 * Interactive voice-note bubble with play/pause, tappable progress waveform, and duration.
 */
@Composable
internal fun VoiceMessageBubble(
    message: ChatMessage,
    mine: Boolean,
    shape: RoundedCornerShape,
    onDoubleTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val context = LocalContext.current
    val scheme = LocalBackgroundScheme.current
    val audio = message.audio ?: return
    val playState by VoiceNotePlayer.state.collectAsState()
    val isThis = playState.messageId == message.id
    val isPlaying = isThis && playState.isPlaying
    val totalMs = when {
        isThis && playState.durationMs > 0L -> playState.durationMs
        message.audioDurationMs > 0L -> message.audioDurationMs
        else -> 1_000L
    }
    val progress = if (isThis && totalMs > 0L) (playState.positionMs.toFloat() / totalMs).coerceIn(0f, 1f) else 0f
    val bars = remember(message.id, audio.length) { VoiceNotePlayer.waveformBars(audio, 24) }
    val bg: Brush = if (mine) mineBrush() else SolidColor(scheme.onBackground.copy(alpha = 0.1f))
    val ink = if (mine) Color.White else scheme.onBackground
    val dimInk = if (mine) Color.White.copy(alpha = 0.45f) else scheme.onBackgroundSecondary.copy(alpha = 0.45f)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .width(236.dp)
            .clip(shape)
            .background(bg)
            .pointerInput(message.id) {
                detectTapGestures(
                    onDoubleTap = { onDoubleTap() },
                    onLongPress = { onLongPress() }
                )
            }
            .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(if (mine) Color.White.copy(alpha = 0.22f) else ChatPink)
                .clickable { VoiceNotePlayer.toggle(context, message.id, audio, message.audioDurationMs) }
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = stringResource(if (isPlaying) R.string.player_pause else R.string.player_play),
                tint = Color.White,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .pointerInput(message.id, isThis) {
                        detectTapGestures { offset ->
                            val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            if (isThis) {
                                VoiceNotePlayer.seekTo(message.id, frac)
                            } else {
                                VoiceNotePlayer.toggle(context, message.id, audio, message.audioDurationMs)
                            }
                        }
                    }
            ) {
                bars.forEachIndexed { idx, h ->
                    val filled = (idx.toFloat() / bars.size) <= progress && isThis
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height((22f * h).dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (filled) ink else dimInk)
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = VoiceNotePlayer.formatDuration(if (isThis) playState.positionMs else totalMs),
                color = if (mine) Color.White.copy(alpha = 0.85f) else scheme.onBackgroundSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/**
 * Live voice recording bar shown inside the chat composer while recording a short voice note.
 */
@Composable
internal fun VoiceRecordingBar(
    elapsedMs: Long,
    amplitudes: List<Float>,
    onCancel: () -> Unit,
    onSend: () -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    val dotAlpha by rememberContinuousFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(400), RepeatMode.Reverse),
        still = 1f,
        label = "recDot"
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(Color(0xFFFF3B5C).copy(alpha = 0.14f))
            .border(1.dp, Color(0xFFFF3B5C).copy(alpha = 0.35f), RoundedCornerShape(28.dp))
            .padding(4.dp)
    ) {
        IconButton(onClick = onCancel, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.profile_cancel), tint = Color(0xFFFF5A68))
        }
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(Color(0xFFFF3B5C).copy(alpha = dotAlpha))
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "${VoiceNotePlayer.formatDuration(elapsedMs)} / ${VoiceNotePlayer.formatDuration(VoiceNoteRecorder.MAX_DURATION_MS)}",
            color = scheme.onBackground,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
        )
        Spacer(Modifier.width(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier
                .weight(1f)
                .height(26.dp)
        ) {
            amplitudes.takeLast(20).forEach { amp ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height((22f * amp.coerceIn(0.15f, 1f)).dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(ChatPink)
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(mineBrush())
                .clickable(onClick = onSend)
        ) {
            Icon(
                Icons.AutoMirrored.Filled.Send,
                contentDescription = stringResource(R.string.chat_send),
                tint = Color.White,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/**
 * Slim interactive bar under the conversation header when the friend is live-listening to a song:
 * one tap starts playing that exact track on this phone.
 */
@Composable
internal fun LiveListeningBanner(
    track: Track,
    isCurrentTrack: Boolean,
    onPlay: () -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(
                        ChatPurple.copy(alpha = 0.18f),
                        ChatPink.copy(alpha = 0.16f),
                    )
                )
            )
            .border(1.dp, ChatPink.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
            .clickable(onClick = onPlay)
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        AsyncImage(
            model = track.artworkUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(scheme.glassTint)
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.GraphicEq,
                    contentDescription = null,
                    tint = ChatPink,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(if (isCurrentTrack) R.string.chat_listening_together else R.string.chat_join_listening),
                    color = ChatPink,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
            Text(
                text = "${track.title} · ${track.artist}",
                color = scheme.onBackground,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(mineBrush())
        ) {
            Icon(
                Icons.Default.PlayArrow,
                contentDescription = stringResource(R.string.chat_note_play),
                tint = Color.White,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

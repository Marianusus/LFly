package org.sonora.android.ui.chat

import org.sonora.android.ui.theme.rememberMotionTransitions
import androidx.compose.animation.AnimatedContent
import android.content.Context
import androidx.compose.material.icons.filled.MusicNote
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.sonora.android.R
import org.sonora.android.chat.ChatHub
import org.sonora.android.chat.NowListening
import org.sonora.android.chat.initial
import org.sonora.android.ui.NavigationTab
import org.sonora.android.ui.theme.LocalBackgroundScheme

/** A song shared this recently still shows as a note above the friend's photo. */
internal const val NOTE_FRESH_MS = 12 * 60 * 60_000L

/**
 * Playing right now: the friend's phone said so in the last few minutes. A phone that went
 * quiet without saying it stopped (the app was closed) does not stay "now" for ever.
 */
internal fun NowListening.live(now: Long): Boolean = playing && now - at < 15 * 60_000L

/** The note is fresh enough to show. */
internal fun NowListening?.fresh(now: Long): NowListening? =
    this?.takeIf { now - it.at < NOTE_FRESH_MS }

/** What a page asked the server for: [known] once it answered, even "nothing to see" (null). */
internal class Answer<T>(val value: T?, val known: Boolean)

/**
 * The latest answer of [source], for what [key] names. "They do not share this" is only said once
 * the server has said so, not while the page is still waiting for it.
 */
@Composable
internal fun <T> rememberAnswer(key: Any?, source: () -> Flow<T?>?): Answer<T> {
    val answers: Flow<Answer<T>> = remember(key) { (source() ?: flowOf(null)).map { Answer<T>(it, known = true) } }
    return answers.collectAsState(initial = Answer<T>(null, known = false)).value
}

/** The clock, ticking every [everyMs]: for "2 min" labels and the typing dots. */
@Composable
internal fun rememberNow(everyMs: Long = 30_000L): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(everyMs) {
        while (true) {
            delay(everyMs)
            now = System.currentTimeMillis()
        }
    }
    return now
}

/** LFly's own colours, as on the website: the chat keeps them whatever the theme. */
internal val ChatPink = Color(0xFFFF6B9A)
internal val ChatPurple = Color(0xFFA66BFF)
internal val ChatMint = Color(0xFF6BFFD8)

/** The ring around a photo with a note. */
internal fun ringBrush(): Brush = Brush.linearGradient(listOf(ChatPink, ChatPurple, ChatMint))

/** Our own bubbles. */
internal fun mineBrush(): Brush = Brush.linearGradient(listOf(ChatPurple, ChatPink))

/**
 * A listener's photo, or their initial on a colour of its own. With [ring], a gradient ring around
 * it, as for a friend who shares what they are listening to.
 */
@Composable
internal fun ProfileAvatar(
    name: String,
    photoUrl: String?,
    seed: String,
    size: Dp,
    modifier: Modifier = Modifier,
    ring: Boolean = false,
) {
    val scheme = LocalBackgroundScheme.current
    val ringWidth = if (size >= 60.dp) 3.dp else 2.dp
    Box(
        modifier = modifier
            .size(size)
            .then(
                if (ring) Modifier
                    .border(ringWidth, ringBrush(), CircleShape)
                    .padding(ringWidth + 2.dp)
                else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        val hue = (seed.hashCode() and 0x7fffffff) % 360
        val letter: @Composable () -> Unit = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(Color.hsl(hue.toFloat(), 0.45f, 0.42f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = name.initial().ifBlank { "?" },
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = (size.value / 2.5f).sp
                    ),
                    color = Color.White
                )
            }
        }
        if (photoUrl.isNullOrBlank()) {
            letter()
        } else {
            val model = remember(photoUrl) { photoModel(photoUrl) }
            SubcomposeAsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                loading = { letter() },
                error = { letter() },
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(scheme.glassTint)
            )
        }
    }
}

/**
 * What the image loader gets for a profile photo: the address of a Google photo, or the bytes of
 * one the listener chose (kept in the profile as a JPEG data URI).
 */
internal fun photoModel(photo: String): Any {
    // Anything else (other formats, oversized, unknown hosts) loads nothing: the placeholder shows.
    if (!photo.startsWith("data:image/")) return if (org.sonora.android.chat.MediaGuard.isAllowedImageUrl(photo)) photo else ""
    val bytes = org.sonora.android.chat.MediaGuard.safeJpeg(photo) ?: return ""
    return ByteBuffer.wrap(bytes)
}

/** How far a photo must be turned to stand upright, as the camera held it. */
private fun turnedBy(context: Context, uri: Uri): Float = runCatching {
    val held = context.contentResolver.openInputStream(uri)?.use {
        android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)
    }
    when (held) {
        android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
}.getOrDefault(0f)

/**
 * A photo picked for the profile, made small enough to live in it: upright (as the camera held
 * it), the centre square, 320 px, JPEG. Null when the picture cannot be read.
 */
internal fun encodeProfilePhoto(context: Context, uri: Uri): String? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val side = minOf(bounds.outWidth, bounds.outHeight).takeIf { it > 0 } ?: return null
    var sample = 1
    while (side / (sample * 2) >= PHOTO_PX) sample *= 2
    val decoded = context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: return null
    val crop = minOf(decoded.width, decoded.height)
    val scale = PHOTO_PX.toFloat() / crop
    val matrix = android.graphics.Matrix().apply {
        postScale(scale, scale)
        postRotate(turnedBy(context, uri))
    }
    val small = Bitmap.createBitmap(decoded, (decoded.width - crop) / 2, (decoded.height - crop) / 2, crop, crop, matrix, true)
    var quality = 82
    var bytes: ByteArray
    do {
        bytes = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
        quality -= 10
    } while (bytes.size > 60_000 && quality > 30)
    "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
}.getOrNull()

private const val PHOTO_PX = 320

/**
 * A photo for a moment, made small enough to keep in the profile: upright (as the camera held
 * it), at most 1080 px on the long side, JPEG under about 250 KB. Null when it cannot be read.
 */
internal fun encodeMomentPhoto(context: Context, uri: Uri): String? = runCatching {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val long = maxOf(bounds.outWidth, bounds.outHeight).takeIf { it > 0 } ?: return null
    var sample = 1
    while (long / (sample * 2) >= MOMENT_PX) sample *= 2
    val decoded = resolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: return null
    val scale = minOf(1f, MOMENT_PX.toFloat() / maxOf(decoded.width, decoded.height))
    val matrix = android.graphics.Matrix().apply {
        postScale(scale, scale)
        postRotate(turnedBy(context, uri))
    }
    val upright = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    var quality = 85
    var bytes: ByteArray
    do {
        bytes = ByteArrayOutputStream().also { upright.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
        quality -= 10
    } while (bytes.size > 250_000 && quality > 25)
    "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
}.getOrNull()

private const val MOMENT_PX = 1080

/** "now", "5 min", "2 h", "3 d", "2 w": how long ago, Instagram-short. */
@Composable
internal fun ago(ms: Long, now: Long): String {
    val d = (now - ms).coerceAtLeast(0L)
    return when {
        d < 60_000L -> stringResource(R.string.chat_time_now)
        d < 3_600_000L -> stringResource(R.string.chat_time_min, (d / 60_000L).toInt())
        d < 86_400_000L -> stringResource(R.string.chat_time_hours, (d / 3_600_000L).toInt())
        d < 7 * 86_400_000L -> stringResource(R.string.chat_time_days, (d / 86_400_000L).toInt())
        else -> stringResource(R.string.chat_time_weeks, (d / (7 * 86_400_000L)).toInt())
    }
}

/** The time between two parts of a conversation: the hour today, the day and hour before. */
@Composable
internal fun separatorTime(ms: Long): String {
    val context = LocalContext.current
    val flags = if (DateUtils.isToday(ms)) DateUtils.FORMAT_SHOW_TIME
    else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY
    return DateUtils.formatDateTime(context, ms, flags)
}

/** A QR code of [text], black on white. */
internal fun qrBitmap(text: String, size: Int = 640): ImageBitmap? = runCatching {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
    val pixels = IntArray(size * size) { i ->
        if (matrix.get(i % size, i / size)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
}.getOrNull()

/** The number of unread conversations on the Chat tab's icon, as on Instagram. */
@Composable
fun ChatTabBadge(tab: NavigationTab, modifier: Modifier = Modifier) {
    if (tab != NavigationTab.CHAT) return
    val unread by ChatHub.unread.collectAsState()
    val tx = rememberMotionTransitions()
    // While the badge pops out it keeps its last count rather than showing 0.
    val lastCount = remember { intArrayOf(1) }
    if (unread > 0) lastCount[0] = unread
    androidx.compose.animation.AnimatedVisibility(
        visible = unread > 0,
        enter = tx.popIn(),
        exit = tx.popOut(),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                .clip(CircleShape)
                .background(Color(0xFFFF3040))
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            // The count rolls like an odometer: up when more arrive, down as they are read.
            AnimatedContent(
                targetState = lastCount[0],
                transitionSpec = { tx.roll(up = targetState > initialState) },
                contentKey = { if (it > 9) 10 else it },
                label = "chatUnreadCount"
            ) { count ->
                Text(
                    text = if (count > 9) "9+" else count.toString(),
                    color = Color.White,
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}


private val OnlineGreen = Color(0xFF34C759)

/** "Online", "Listening to music", "Active 5 min ago": what a friend's presence says, or null. */
@Composable
internal fun presenceText(p: org.sonora.android.chat.Presence?, now: Long): String? = when {
    p == null -> null
    p.online(now) -> stringResource(R.string.chat_presence_online)
    p.listening(now) -> stringResource(R.string.chat_presence_music)
    now - p.at > 7 * 86_400_000L -> null
    now - p.at < 60_000L -> stringResource(R.string.chat_presence_away_now)
    else -> stringResource(R.string.chat_presence_away, ago(p.at, now))
}

/** The green dot on a friend's photo while they are online; with a note while they listen in the background. */
@Composable
internal fun PresenceBadge(p: org.sonora.android.chat.Presence?, now: Long, size: Dp, modifier: Modifier = Modifier) {
    val online = p?.online(now) == true
    val music = p?.listening(now) == true
    val scheme = LocalBackgroundScheme.current
    // The dot pops in when a friend comes online (and out when they leave).
    androidx.compose.animation.AnimatedVisibility(
        visible = online || music,
        enter = rememberMotionTransitions().popIn(),
        exit = rememberMotionTransitions().popOut(),
        modifier = modifier
    ) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(scheme.gradient.last())
            .padding(size / 7)
            .clip(CircleShape)
            .background(OnlineGreen),
        contentAlignment = Alignment.Center
    ) {
        if (music) {
            androidx.compose.material3.Icon(
                androidx.compose.material.icons.Icons.Default.MusicNote,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(size * 0.55f)
            )
        }
    }
    }
}


/**
 * Call first inside a full-screen Dialog: its window covers the whole screen, under the bars, so
 * statusBarsPadding / navigationBarsPadding place the content. Android 15+ otherwise lays the
 * window out between the bars while Compose sizes it to the screen, and its bottom is cut off.
 */
@Composable
internal fun FullScreenDialogWindow() {
    val window = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window ?: return
    androidx.compose.runtime.SideEffect {
        window.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        val attrs = window.attributes
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            attrs.fitInsetsTypes = 0
            attrs.fitInsetsSides = 0
            attrs.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        // Before Android 15 the window stops at the bars: what shows around it is black.
        attrs.dimAmount = 1f
        window.attributes = attrs
        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
        }
    }
}

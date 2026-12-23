package org.sonora.android.ui.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.BatteryManager
import android.util.Base64
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.sonora.android.R
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date

/**
 * The filters of a moment, Snap-style: a swipe across the photo slides the next one in. Colour
 * filters, then stamps of the moment itself (the time, the date, the battery). The chosen filter
 * is drawn into the photo that is posted.
 */
internal enum class MomentFilter(@StringRes val label: Int) {
    ORIGINAL(R.string.moment_filter_original),
    VIVID(R.string.moment_filter_vivid),
    MONO(R.string.moment_filter_mono),
    VINTAGE(R.string.moment_filter_vintage),
    COOL(R.string.moment_filter_cool),
    GOLDEN(R.string.moment_filter_golden),
    NEON(R.string.moment_filter_neon),
    FILM(R.string.moment_filter_film),
    TIME(R.string.moment_filter_time),
    DATE(R.string.moment_filter_date),
    BATTERY(R.string.moment_filter_battery),
}

/** What the stamp filters show, read once when the composer opens. */
internal data class MomentStamp(val time: String, val day: String, val date: String, val battery: Int, val charging: Boolean)

internal fun momentStamp(context: Context): MomentStamp {
    val now = Date()
    val locale = context.resources.configuration.locales[0]
    val battery = context.getSystemService(BatteryManager::class.java)
    return MomentStamp(
        time = android.text.format.DateFormat.getTimeFormat(context).format(now),
        day = SimpleDateFormat("EEEE", locale).format(now).replaceFirstChar { it.titlecase(locale) },
        date = SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMMM"), locale).format(now),
        battery = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.coerceIn(0, 100) ?: 100,
        charging = battery?.isCharging == true,
    )
}

/** The bitmap of a data-URI photo. */
internal fun decodePhoto(image: String): Bitmap? = runCatching {
    val bytes = org.sonora.android.chat.MediaGuard.safeJpeg(image) ?: return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}.getOrNull()

/** A JPEG data URI of [bitmap], small enough for a Firestore document. */
internal fun encodeJpeg(bitmap: Bitmap): String {
    var quality = 85
    var bytes: ByteArray
    do {
        bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
        quality -= 10
    } while (bytes.size > 250_000 && quality > 25)
    return "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
}

/** [source] with [filter] drawn on it ([source] itself for the original). */
internal fun applyMomentFilter(source: Bitmap, filter: MomentFilter, stamp: MomentStamp): Bitmap {
    if (filter == MomentFilter.ORIGINAL) return source
    val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    colours(filter)?.let { paint.colorFilter = ColorMatrixColorFilter(it) }
    canvas.drawBitmap(source, 0f, 0f, paint)
    val w = out.width.toFloat()
    val h = out.height.toFloat()
    // The stamps are sized on the part of the photo a tall phone screen shows (it crops the sides).
    val sw = minOf(w, h * 0.52f)
    when (filter) {
        MomentFilter.NEON -> {
            val glow = Paint().apply {
                shader = LinearGradient(0f, 0f, w, h, 0xFFA66BFF.toInt(), 0xFFFF6B9A.toInt(), Shader.TileMode.CLAMP)
                alpha = 105
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
            }
            canvas.drawRect(0f, 0f, w, h, glow)
        }
        MomentFilter.VINTAGE, MomentFilter.FILM -> vignette(canvas, w, h, if (filter == MomentFilter.FILM) 0xB0 else 0x80)
        MomentFilter.TIME -> stamp(canvas, stamp.time, w / 2f, h * 0.30f, sw * 0.24f, Typeface.create("sans-serif-black", Typeface.NORMAL))
        MomentFilter.DATE -> {
            stamp(canvas, stamp.day, w / 2f, h * 0.20f, sw * 0.08f, Typeface.create("sans-serif-medium", Typeface.NORMAL))
            stamp(canvas, stamp.date, w / 2f, h * 0.20f + sw * 0.15f, sw * 0.13f, Typeface.create("sans-serif-black", Typeface.NORMAL))
        }
        MomentFilter.BATTERY -> battery(canvas, w, h, sw, stamp)
        else -> Unit
    }
    return out
}

private fun colours(filter: MomentFilter): ColorMatrix? = when (filter) {
    MomentFilter.VIVID -> saturation(1.45f).then(contrast(1.12f))
    MomentFilter.MONO -> saturation(0f).then(contrast(1.18f))
    MomentFilter.VINTAGE -> saturation(0.4f).then(scale(1.08f, 1f, 0.82f, 14f, 8f, 0f)).then(contrast(0.9f, 10f))
    MomentFilter.COOL -> scale(0.9f, 1f, 1.12f, 0f, 4f, 16f).then(saturation(1.05f))
    MomentFilter.GOLDEN -> scale(1.12f, 1.04f, 0.84f, 16f, 6f, 0f).then(saturation(1.15f))
    MomentFilter.NEON -> saturation(1.25f).then(contrast(1.15f))
    MomentFilter.FILM -> saturation(0.78f).then(contrast(0.86f, 18f))
    else -> null
}

private fun saturation(s: Float) = ColorMatrix().apply { setSaturation(s) }

/** Contrast around mid-grey, then [lift] added to every channel. */
private fun contrast(c: Float, lift: Float = 0f): ColorMatrix {
    val t = (1f - c) * 128f + lift
    return ColorMatrix(floatArrayOf(c, 0f, 0f, 0f, t, 0f, c, 0f, 0f, t, 0f, 0f, c, 0f, t, 0f, 0f, 0f, 1f, 0f))
}

private fun scale(r: Float, g: Float, b: Float, dr: Float, dg: Float, db: Float) =
    ColorMatrix(floatArrayOf(r, 0f, 0f, 0f, dr, 0f, g, 0f, 0f, dg, 0f, 0f, b, 0f, db, 0f, 0f, 0f, 1f, 0f))

private fun ColorMatrix.then(next: ColorMatrix) = apply { postConcat(next) }

private fun vignette(canvas: Canvas, w: Float, h: Float, edgeAlpha: Int) {
    val paint = Paint().apply {
        shader = RadialGradient(
            w / 2f, h / 2f, maxOf(w, h) * 0.72f,
            intArrayOf(0, 0, edgeAlpha shl 24),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawRect(0f, 0f, w, h, paint)
}

private fun stampPaint(size: Float, face: Typeface) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.WHITE
    textSize = size
    typeface = face
    textAlign = Paint.Align.CENTER
    setShadowLayer(size * 0.07f, 0f, size * 0.025f, 0x88000000.toInt())
}

private fun stamp(canvas: Canvas, text: String, x: Float, y: Float, size: Float, face: Typeface) {
    canvas.drawText(text, x, y, stampPaint(size, face))
}

/** A battery drawn as one, filled to the charge, with the percentage beside it. */
private fun battery(canvas: Canvas, w: Float, h: Float, sw: Float, s: MomentStamp) {
    val bodyW = sw * 0.30f
    val bodyH = bodyW * 0.48f
    val text = "${s.battery}%"
    val textPaint = stampPaint(bodyH * 0.95f, Typeface.create("sans-serif-black", Typeface.NORMAL)).apply { textAlign = Paint.Align.LEFT }
    val gap = bodyW * 0.12f
    val total = bodyW + bodyW * 0.07f + gap + textPaint.measureText(text)
    val left = (w - total) / 2f
    val top = h * 0.25f
    val stroke = bodyH * 0.09f
    val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        color = android.graphics.Color.WHITE
        setShadowLayer(stroke, 0f, 0f, 0x66000000)
    }
    val body = RectF(left, top, left + bodyW, top + bodyH)
    canvas.drawRoundRect(body, bodyH * 0.22f, bodyH * 0.22f, outline)
    val cap = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
    canvas.drawRoundRect(RectF(body.right + stroke * 0.6f, top + bodyH * 0.3f, body.right + bodyW * 0.07f, top + bodyH * 0.7f), stroke, stroke, cap)
    val inset = stroke * 1.6f
    val level = when {
        s.charging -> 0xFF34C759.toInt()
        s.battery <= 20 -> 0xFFFF3B30.toInt()
        else -> android.graphics.Color.WHITE
    }
    val fillW = (bodyW - 2 * inset) * s.battery / 100f
    if (fillW > 0f) {
        canvas.drawRoundRect(
            RectF(body.left + inset, body.top + inset, body.left + inset + fillW, body.bottom - inset),
            bodyH * 0.12f, bodyH * 0.12f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = level }
        )
    }
    val baseline = top + bodyH / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
    canvas.drawText(text, body.right + bodyW * 0.07f + gap, baseline, textPaint)
}

/**
 * The photo with its filters: swiping slides the next filter over the photo like a curtain, the
 * photo itself stays still. The filter's name shows for a moment after each swipe.
 */
@Composable
internal fun MomentFilterPager(image: String, stamp: MomentStamp, pager: PagerState, modifier: Modifier = Modifier) {
    val source by produceState<Bitmap?>(null, image) { value = withContext(Dispatchers.Default) { decodePhoto(image) } }
    Box(modifier) {
        HorizontalPager(state = pager, beyondViewportPageCount = 1, modifier = Modifier.fillMaxSize()) { page ->
            val filter = MomentFilter.entries[page]
            val shown by produceState<ImageBitmap?>(null, source, filter) {
                val s = source ?: return@produceState
                value = withContext(Dispatchers.Default) { applyMomentFilter(s, filter, stamp).asImageBitmap() }
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .clipToBounds()
            ) {
                shown?.let {
                    Image(
                        bitmap = it,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                // Keeps the photo still while the page window moves: a curtain.
                                translationX = ((pager.currentPage - page) + pager.currentPageOffsetFraction) * size.width
                            }
                    )
                }
            }
        }
        // Which filter, after a swipe; a hint the first time.
        var label by remember { mutableStateOf<Int?>(R.string.moment_filter_hint) }
        var first by remember { mutableStateOf(true) }
        LaunchedEffect(pager.settledPage) {
            if (first) first = false else label = MomentFilter.entries[pager.settledPage].label
            delay(1_400)
            label = null
        }
        var lastLabel by remember { mutableStateOf(R.string.moment_filter_hint) }
        label?.let { lastLabel = it }
        AnimatedVisibility(
            visible = label != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 44.dp)
        ) {
            Text(
                stringResource(lastLabel),
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 12.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.Black.copy(alpha = 0.35f))
                .padding(horizontal = 8.dp, vertical = 5.dp)
        ) {
            MomentFilter.entries.indices.forEach { i ->
                Box(
                    Modifier
                        .size(if (i == pager.currentPage) 7.dp else 5.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = if (i == pager.currentPage) 1f else 0.45f))
                        .align(Alignment.CenterVertically)
                )
            }
        }
    }
}

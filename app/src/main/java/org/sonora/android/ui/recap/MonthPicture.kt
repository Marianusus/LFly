package org.sonora.android.ui.recap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.sonora.android.R
import org.sonora.android.data.MonthRecap
import java.text.NumberFormat

/** The month as a picture to share, tall as a story. */
internal object MonthPicture {
    private const val W = 1080
    private const val H = 1920
    private const val MARGIN = 84f

    suspend fun draw(context: Context, recap: MonthRecap): Bitmap = withContext(Dispatchers.Default) {
        val songs = recap.topSongs.take(5)
        val covers = coroutineScope {
            songs.mapIndexed { i, s -> async { cover(context, s.track.coverUrl, if (i == 0) 560 else 128) } }.awaitAll()
        }
        val bold = font(context, R.font.inter_bold)
        val medium = font(context, R.font.inter_medium)
        val locale = context.resources.configuration.locales[0]
        val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(0xFF0D0D0F.toInt())
        canvas.drawRect(0f, 0f, W.toFloat(), H.toFloat(), Paint().apply {
            shader = LinearGradient(
                0f, 0f, W * 0.4f, H.toFloat(),
                intArrayOf(0xFF7A45D9.toInt(), 0xFFB8477A.toInt(), 0xFF17121C.toInt()), floatArrayOf(0f, 0.42f, 0.85f), Shader.TileMode.CLAMP
            )
        })

        fun text(value: String, x: Float, baseline: Float, size: Float, face: Typeface, alpha: Int = 255, width: Float = W - x - MARGIN) {
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                this.alpha = alpha
                textSize = size
                typeface = face
            }
            canvas.drawText(TextUtils.ellipsize(value, paint, width, TextUtils.TruncateAt.END).toString(), x, baseline, paint)
        }

        // Clear of the top band where story apps draw the author's name.
        text(monthName(recap.month, locale) + " " + recap.month.year, MARGIN, 300f, 50f, medium, 210)
        text(NumberFormat.getIntegerInstance(locale).format(recap.minutes), MARGIN, 455f, 160f, bold)
        text(context.getString(R.string.month_minutes_label), MARGIN, 520f, 44f, medium)

        val hero = RectF(MARGIN, 580f, MARGIN + 470f, 1050f)
        drawCover(canvas, covers.firstOrNull(), hero, 36f)
        val side = hero.right + 44f
        text(context.getString(R.string.month_top_artists), side, 625f, 36f, medium, 190)
        recap.topArtists.take(5).forEachIndexed { i, artist -> text(artist.name, side, 700f + i * 76f, 46f, bold) }

        songs.forEachIndexed { i, song ->
            val top = 1110f + i * 128f
            text("${i + 1}", MARGIN, top + 66f, 44f, bold, 200)
            drawCover(canvas, covers[i], RectF(MARGIN + 62f, top, MARGIN + 166f, top + 104f), 14f)
            text(song.track.title, MARGIN + 196f, top + 46f, 42f, bold)
            text(song.track.artist, MARGIN + 196f, top + 92f, 34f, medium, 190)
        }
        text("LFly", MARGIN, 1830f, 46f, bold)
        out
    }

    private fun font(context: Context, id: Int): Typeface =
        runCatching { ResourcesCompat.getFont(context, id) }.getOrNull() ?: Typeface.DEFAULT_BOLD

    private suspend fun cover(context: Context, url: String?, px: Int): Bitmap? {
        if (url.isNullOrBlank()) return null
        val app = context.applicationContext
        val result = app.imageLoader.execute(ImageRequest.Builder(app).data(url).size(px).allowHardware(false).build())
        return (result as? SuccessResult)?.drawable?.toBitmap()
    }

    private fun drawCover(canvas: Canvas, cover: Bitmap?, to: RectF, corner: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (cover == null) {
            paint.color = 0x33FFFFFF
        } else {
            // Fills the square, cropping what is wider (a video's still) from the middle.
            val scale = maxOf(to.width() / cover.width, to.height() / cover.height)
            paint.shader = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(to.centerX() - cover.width * scale / 2, to.centerY() - cover.height * scale / 2)
                })
            }
        }
        canvas.drawRoundRect(to, corner, corner, paint)
    }
}

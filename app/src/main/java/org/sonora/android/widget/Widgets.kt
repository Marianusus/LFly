package org.sonora.android.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.LruCache
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import coil.transform.RoundedCornersTransformation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.sonora.android.AppLanguage
import org.sonora.android.MainActivity
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.data.MusicRepository
import org.sonora.android.playback.PlaybackManager
import kotlin.math.ceil

/** The song playing, with its controls. Resizes from a cover with a play button to a wide card. */
class PlayerWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = redraw(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = redraw(context)
}

/** The last songs played: a tap plays one. */
class RecentWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = redraw(context)
}

private fun BroadcastReceiver.redraw(context: Context) = finishing { Widgets.draw(context) }

/** Keeps the receiver alive while [block] works, within what Android allows it. */
private fun BroadcastReceiver.finishing(block: suspend () -> Unit) {
    val pending = goAsync()
    Widgets.scope.launch {
        try {
            withTimeoutOrNull(8_000L) { block() }
        } catch (e: Exception) {
            Log.w("LFlyWidget", "widget: ${e.message}")
        } finally {
            pending.finish()
        }
    }
}

/** The widgets' buttons. Not exported: only their own PendingIntents reach it. */
class WidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val trackId = intent.getStringExtra(EXTRA_TRACK)
        finishing { Widgets.act(context.applicationContext, action, trackId) }
    }

    companion object {
        const val TOGGLE = "org.sonora.android.widget.TOGGLE"
        const val NEXT = "org.sonora.android.widget.NEXT"
        const val PREVIOUS = "org.sonora.android.widget.PREVIOUS"
        const val LIKE = "org.sonora.android.widget.LIKE"
        const val PLAY_RECENT = "org.sonora.android.widget.PLAY_RECENT"
        const val EXTRA_TRACK = "track"
    }
}

object Widgets {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val drawing = Mutex()
    private var following: Job? = null

    private const val COVER_PX = 320
    private const val COVER_WAIT_MS = 700L
    private const val RECENT_SHOWN = 4
    private const val RECENT_QUEUE = 50
    private val covers = object : LruCache<String, Bitmap>(8) {}

    private data class Shown(val trackId: String?, val title: String?, val cover: String?, val playing: Boolean, val liked: Boolean, val recent: List<String>)

    /** Redraws the widgets whenever what they show changes. Called once from Application.onCreate. */
    @OptIn(FlowPreview::class)
    fun start(context: Context) {
        if (following != null) return
        val app = context.applicationContext
        val repository = MusicRepository.getInstance(app)
        following = scope.launch {
            repository.awaitLibraryLoaded()
            combine(
                PlaybackManager.getInstance(app).playbackState.map { it.currentTrack to it.isPlaying }.distinctUntilChanged(),
                repository.favorites,
                repository.history,
            ) { (track, playing), favorites, history ->
                Shown(track?.id, track?.title, track?.coverUrl, playing, favorites.any { it.id == track?.id }, history.take(RECENT_SHOWN).map { it.id })
            }
                .distinctUntilChanged()
                .debounce(150)
                // A cover slow to arrive does not hold back what changed since.
                .collectLatest {
                    try {
                        draw(app)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("LFlyWidget", "draw: ${e.message}")
                    }
                }
        }
    }

    /** The language has changed. */
    fun redraw(context: Context) {
        scope.launch { runCatching { draw(context) }.onFailure { Log.w("LFlyWidget", "redraw: ${it.message}") } }
    }

    internal suspend fun act(app: Context, action: String, trackId: String?) {
        val player = PlaybackManager.getInstance(app)
        val repository = MusicRepository.getInstance(app)
        repository.awaitLibraryLoaded()
        val history = repository.history.value.take(RECENT_QUEUE)
        // A Party guest never starts music of its own: the buttons go to the host.
        val idle = player.playbackState.value.currentTrack == null && !player.partyGuestMode
        // Android ended LFly since: the widget still shows the last song, so start from there.
        suspend fun playHistory(id: String?) {
            if (history.isEmpty()) return
            val index = history.indexOfFirst { it.id == id }.coerceAtLeast(0)
            player.playQueue(history, index, AppLanguage.wrap(app).getString(R.string.widget_recent))
            // Once the receiver ends, Android 12+ may freeze LFly or refuse it the foreground service:
            // it stays until the music plays, within the limit of [finishing].
            if (idle) player.playbackState.first { it.isPlaying || it.error != null }
        }
        when (action) {
            WidgetActionReceiver.TOGGLE -> if (idle) playHistory(null) else player.togglePlayPause()
            WidgetActionReceiver.NEXT -> if (idle) playHistory(history.getOrNull(1)?.id) else player.playNext()
            WidgetActionReceiver.PREVIOUS -> if (idle) playHistory(null) else player.playPrevious()
            WidgetActionReceiver.LIKE -> player.toggleFavorite(player.playbackState.value.currentTrack ?: history.firstOrNull())
            WidgetActionReceiver.PLAY_RECENT -> playHistory(trackId)
        }
    }

    internal suspend fun draw(context: Context) = drawing.withLock {
        val app = context.applicationContext
        val manager = AppWidgetManager.getInstance(app) ?: return@withLock
        val players = manager.getAppWidgetIds(ComponentName(app, PlayerWidget::class.java))
        val recents = manager.getAppWidgetIds(ComponentName(app, RecentWidget::class.java))
        if (players.isEmpty() && recents.isEmpty()) return@withLock
        val repository = MusicRepository.getInstance(app)
        repository.awaitLibraryLoaded()
        // The language chosen in LFly, not the phone's.
        val words = AppLanguage.wrap(app)
        if (players.isNotEmpty()) {
            val state = PlaybackManager.getInstance(app).playbackState.value
            val track = state.currentTrack ?: repository.history.value.firstOrNull()
            val liked = track != null && repository.isFavorite(track.id)
            val large = largeHeight(Resources.getSystem().configuration.fontScale)
            fun show(cover: Bitmap?) {
                fun views(layout: Int) = playerViews(words, layout, track, state.isPlaying, liked, cover)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val sizes = RemoteViews(
                        mapOf(
                            SizeF(50f, 50f) to views(R.layout.widget_player_small),
                            SizeF(230f, 50f) to views(R.layout.widget_player_wide),
                            SizeF(230f, large.toFloat()) to views(R.layout.widget_player_large),
                        )
                    )
                    manager.updateAppWidget(players, sizes)
                } else {
                    for (id in players) {
                        val options = manager.getAppWidgetOptions(id)
                        val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
                        val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
                        manager.updateAppWidget(id, views(layoutFor(width, height, large)))
                    }
                }
            }
            // On a slow network the song and its buttons do not wait for the cover.
            coroutineScope {
                val cover = async { cover(app, track?.coverUrl) }
                val ready = withTimeoutOrNull(COVER_WAIT_MS) { cover.await(); true } == true
                show(if (ready) cover.await() else null)
                if (!ready) cover.await()?.let { show(it) }
            }
        }
        if (recents.isNotEmpty()) manager.updateAppWidget(recents, recentViews(app, words, repository.history.value.take(RECENT_SHOWN)))
    }

    /** Which player layout fits [width] x [height] dp; 0 is a launcher that does not say. */
    internal fun layoutFor(width: Int, height: Int, large: Int = largeHeight(1f)): Int = when {
        width in 1 until 230 -> R.layout.widget_player_small
        height >= large -> R.layout.widget_player_large
        else -> R.layout.widget_player_wide
    }

    /** The height the large layout needs: with big fonts its two lines outgrow the heart beside them. */
    internal fun largeHeight(fontScale: Float): Int = 76 + maxOf(44, ceil(40 * fontScale).toInt())

    private fun playerViews(context: Context, layout: Int, track: Track?, playing: Boolean, liked: Boolean, cover: Bitmap?): RemoteViews {
        val views = RemoteViews(context.packageName, layout)
        views.setOnClickPendingIntent(R.id.widget_root, openApp(context))
        if (cover != null) views.setImageViewBitmap(R.id.widget_cover, cover)
        else views.setImageViewResource(R.id.widget_cover, R.drawable.widget_no_cover)
        views.setImageViewResource(R.id.widget_play, if (playing) R.drawable.flamingo_pause else R.drawable.flamingo_play)
        views.setContentDescription(R.id.widget_play, context.getString(if (playing) R.string.widget_pause else R.string.widget_play))
        views.setOnClickPendingIntent(R.id.widget_play, action(context, WidgetActionReceiver.TOGGLE))
        views.setViewVisibility(R.id.widget_play, if (track == null) View.GONE else View.VISIBLE)
        if (layout == R.layout.widget_player_small) {
            // Only a cover: a screen reader still says the song.
            views.setContentDescription(R.id.widget_cover, track?.let { "${it.title}, ${it.artist}" } ?: context.getString(R.string.widget_empty))
            return views
        }
        views.setTextViewText(R.id.widget_title, track?.title ?: context.getString(R.string.app_name))
        views.setTextViewText(R.id.widget_artist, track?.artist ?: context.getString(R.string.widget_empty))
        views.setViewVisibility(R.id.widget_controls, if (track == null) View.GONE else View.VISIBLE)
        views.setContentDescription(R.id.widget_previous, context.getString(R.string.widget_previous))
        views.setContentDescription(R.id.widget_next, context.getString(R.string.widget_next))
        views.setOnClickPendingIntent(R.id.widget_previous, action(context, WidgetActionReceiver.PREVIOUS))
        views.setOnClickPendingIntent(R.id.widget_next, action(context, WidgetActionReceiver.NEXT))
        if (layout == R.layout.widget_player_large) {
            views.setImageViewResource(R.id.widget_like, if (liked) R.drawable.ic_heart_filled else R.drawable.ic_heart_outline)
            views.setInt(R.id.widget_like, "setColorFilter", if (liked) 0xFFFF6B9A.toInt() else 0xFFFFFFFF.toInt())
            views.setContentDescription(R.id.widget_like, context.getString(if (liked) R.string.action_unlike else R.string.action_like))
            views.setOnClickPendingIntent(R.id.widget_like, action(context, WidgetActionReceiver.LIKE))
        }
        return views
    }

    private suspend fun recentViews(app: Context, words: Context, tracks: List<Track>): RemoteViews {
        val covers = coroutineScope { tracks.map { async { cover(app, it.coverUrl) } }.awaitAll() }
        val views = RemoteViews(app.packageName, R.layout.widget_recent)
        views.setOnClickPendingIntent(R.id.widget_root, openApp(app))
        views.setTextViewText(R.id.widget_title, words.getString(if (tracks.isEmpty()) R.string.widget_empty else R.string.widget_recent))
        val slots = intArrayOf(R.id.widget_recent_1, R.id.widget_recent_2, R.id.widget_recent_3, R.id.widget_recent_4)
        slots.forEachIndexed { i, slot ->
            val track = tracks.getOrNull(i)
            views.setViewVisibility(slot, if (track == null) View.INVISIBLE else View.VISIBLE)
            if (track == null) return@forEachIndexed
            val cover = covers[i]
            if (cover != null) views.setImageViewBitmap(slot, cover) else views.setImageViewResource(slot, R.drawable.widget_no_cover)
            views.setContentDescription(slot, words.getString(R.string.widget_play_song, track.title))
            views.setOnClickPendingIntent(slot, action(app, WidgetActionReceiver.PLAY_RECENT, i + 1, track.id))
        }
        return views
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    /** [slot] tells the recent songs apart: extras alone do not make a PendingIntent another one. */
    private fun action(context: Context, name: String, slot: Int = 0, trackId: String? = null): PendingIntent = PendingIntent.getBroadcast(
        context, slot,
        Intent(context, WidgetActionReceiver::class.java).setAction(name).putExtra(WidgetActionReceiver.EXTRA_TRACK, trackId),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    /** The cover, square with round corners; null without one or without a connection. */
    private suspend fun cover(app: Context, url: String?): Bitmap? {
        if (url.isNullOrBlank()) return null
        covers.get(url)?.let { return it }
        val request = ImageRequest.Builder(app)
            .data(url)
            .size(COVER_PX, COVER_PX)
            .scale(Scale.FILL)
            .transformations(RoundedCornersTransformation(COVER_PX * 0.12f))
            .allowHardware(false)
            .build()
        val result = withTimeoutOrNull(5_000L) { app.imageLoader.execute(request) } as? SuccessResult ?: return null
        return result.drawable.toBitmap().also { covers.put(url, it) }
    }
}

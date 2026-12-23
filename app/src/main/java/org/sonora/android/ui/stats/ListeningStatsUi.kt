package org.sonora.android.ui.stats

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import org.sonora.android.R
import org.sonora.android.api.ArtistCredit
import org.sonora.android.api.Track
import org.sonora.android.chat.TaggedArtist
import org.sonora.android.data.ListeningLog
import org.sonora.android.data.ListeningStats
import org.sonora.android.data.MusicRepository
import org.sonora.android.data.StatsArtist
import org.sonora.android.data.StatsSong
import org.sonora.android.data.countedFromDay
import org.sonora.android.data.lifetimePlays
import org.sonora.android.data.listeningStats
import org.sonora.android.data.monthPlays
import org.sonora.android.ui.chat.ArtistPicture
import org.sonora.android.ui.collection.CollectionEmptyState
import org.sonora.android.ui.collection.CollectionTopBar
import org.sonora.android.ui.collection.formatCollectionDuration
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.components.LocalTrackContextMenu
import org.sonora.android.ui.components.TrackAnchor
import org.sonora.android.ui.components.TrackThumb
import org.sonora.android.ui.home.HomeDimens
import org.sonora.android.ui.home.homeLiquidGlass
import org.sonora.android.ui.recap.dayName
import org.sonora.android.ui.recap.monthName
import org.sonora.android.ui.recap.number
import org.sonora.android.ui.theme.GlassChip
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.LocalMotionPreferences
import org.sonora.android.ui.theme.Spacing
import org.sonora.android.ui.theme.onColorFor
import org.sonora.android.ui.theme.pressScale
import java.time.YearMonth
import java.util.Locale

private const val CARD_SONGS = 5
private const val ALWAYS = ""

/** What a period shows: [stats] is null when nothing was played in it. */
private data class PeriodStats(
    val stats: ListeningStats?,
    /** Only the months have it: the lifetime totals never measured the time. */
    val listenedMs: Long? = null,
    val countedFrom: Pair<YearMonth, Int>? = null,
)

/** The last figures made, so that coming back to the bottom of the Library finds the card at once. */
@Volatile
private var lastLifetime: ListeningStats? = null

/** The lifetime figures, made off the main thread again at each play; null while nothing was played. */
@Composable
internal fun rememberLifetimeStats(): State<ListeningStats?> {
    val context = LocalContext.current
    return remember(context) {
        MusicRepository.getInstance(context).playStats
            .map { listeningStats(it.lifetimePlays()) }
            .onEach { lastLifetime = it }
            .flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(lastLifetime)
}

private fun monthStats(log: ListeningLog, month: String, underWay: Boolean): Flow<PeriodStats> =
    (if (underWay) log.current.map { } else flowOf(Unit)).map {
        val listening = log.load(month)
        val counted = listening?.takeIf { log.months().lastOrNull() == month }?.countedFromDay()
        PeriodStats(
            stats = listening?.let { listeningStats(it.monthPlays()) },
            listenedMs = listening?.listenedMs,
            countedFrom = counted?.let { YearMonth.parse(month) to it },
        )
    }.flowOn(Dispatchers.IO)

@Composable
private fun locale(): Locale = LocalConfiguration.current.locales[0]

/** The bottom of the Library: three figures, and the songs played most. */
@Composable
internal fun LibraryStatsCard(
    lifetime: State<ListeningStats?>,
    currentTrackId: String?,
    onOpen: () -> Unit,
    onPlaySongs: (name: String, songs: List<Track>, index: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val stats = lifetime.value ?: return
    val scheme = LocalBackgroundScheme.current
    val queueName = stringResource(R.string.stats_top_songs)
    val top = stats.songs.take(CARD_SONGS)
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = HomeDimens.Gutter)
            .homeLiquidGlass(RoundedCornerShape(HomeDimens.CardRadius))
            .padding(vertical = 6.dp)
    ) {
        Figures(
            stats,
            Modifier
                .clickable(onClickLabel = stringResource(R.string.stats_title), role = Role.Button, onClick = onOpen)
                .padding(horizontal = 8.dp, vertical = 10.dp)
        )
        HorizontalDivider(
            thickness = 0.5.dp,
            color = scheme.onBackground.copy(alpha = 0.12f),
            modifier = Modifier.padding(horizontal = 14.dp),
        )
        Spacer(Modifier.height(4.dp))
        top.forEachIndexed { index, song ->
            SongRow(
                rank = index + 1,
                song = song,
                isCurrent = song.track.id == currentTrackId,
                onPlay = { onPlaySongs(queueName, stats.songs.map { it.track }, index) },
                modifier = Modifier.padding(horizontal = 14.dp),
            )
        }
    }
}

/** The whole page: a period, its figures, its artists and its songs. */
@Composable
internal fun StatsPage(
    lifetime: State<ListeningStats?>,
    currentTrackId: String?,
    onBack: () -> Unit,
    onPlaySongs: (name: String, songs: List<Track>, index: Int) -> Unit,
    onOpenArtist: (ArtistCredit) -> Unit,
) {
    val log = ListeningLog.getInstance(LocalContext.current)
    val motion = LocalMotionPreferences.current
    val locale = locale()
    // Asked again when a month begins; carries the live month alongside disk files so rollover
    // never drops behind DurableJsonFile.write(), and refreshes when the page resumes.
    val logMonths by remember(log) {
        log.current.map { it?.month }.distinctUntilChanged().map { currentMonth ->
            currentMonth to (log.months() + listOfNotNull(currentMonth)).distinct().sortedDescending()
        }.flowOn(Dispatchers.IO)
    }.collectAsStateWithLifecycle(null to emptyList())
    val lifecycleOwner = LocalLifecycleOwner.current
    var clockMonth by remember { mutableStateOf(YearMonth.now()) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) clockMonth = YearMonth.now()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val logCurrentMonth = remember(logMonths.first) { logMonths.first?.let { runCatching { YearMonth.parse(it) }.getOrNull() } }
    val thisMonth = if (logCurrentMonth != null && logCurrentMonth > clockMonth) logCurrentMonth else clockMonth
    val months = logMonths.second
    val earlier = remember(months, thisMonth) { months.filter { it < thisMonth.toString() } }

    var period by rememberSaveable { mutableStateOf(ALWAYS) }
    var lastThisMonth by remember { mutableStateOf(thisMonth.toString()) }
    LaunchedEffect(thisMonth) {
        val nowTag = thisMonth.toString()
        if (period == lastThisMonth && nowTag != lastThisMonth) period = nowTag
        lastThisMonth = nowTag
    }
    val month by remember(log, period, thisMonth) {
        if (period == ALWAYS) flowOf(null) else monthStats(log, period, underWay = period == thisMonth.toString())
    }.collectAsStateWithLifecycle(null)
    // Null only for the moment a month is being read.
    val shown = if (period == ALWAYS) PeriodStats(lifetime.value) else month
    val stats = shown?.stats
    val queueName = stringResource(R.string.stats_top_songs)

    Column(Modifier.fillMaxSize()) {
        CollectionTopBar(title = stringResource(R.string.stats_title), collapsed = true, onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(top = 8.dp, bottom = LocalBottomChromeInset.current + Spacing.xl),
        ) {
            item(key = "stats_periods", contentType = "periods") {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .selectableGroup()
                        .padding(horizontal = HomeDimens.Gutter, vertical = 4.dp),
                ) {
                    PeriodChip(stringResource(R.string.stats_always), period == ALWAYS) { period = ALWAYS }
                    PeriodChip(stringResource(R.string.stats_this_month), period == thisMonth.toString()) { period = thisMonth.toString() }
                    earlier.forEach { name ->
                        val at = YearMonth.parse(name)
                        val label = monthName(at, locale) + if (at.year != thisMonth.year) " ${at.year}" else ""
                        PeriodChip(label, period == name) { period = name }
                    }
                }
            }
            if (shown != null && stats == null) {
                item(key = "stats_empty", contentType = "empty") {
                    CollectionEmptyState(
                        icon = Icons.Default.Equalizer,
                        title = stringResource(R.string.stats_empty_title),
                        message = stringResource(
                            when (period) {
                                ALWAYS -> R.string.stats_empty_always
                                thisMonth.toString() -> R.string.stats_empty_month
                                else -> R.string.stats_empty_past_month
                            }
                        ),
                    )
                }
            }
            if (stats != null) {
                item(key = "stats_figures", contentType = "figures") {
                    FiguresCard(stats, shown.listenedMs, shown.countedFrom, locale)
                }
                // Before the songs: after a hundred of them nobody would find the artists.
                if (stats.artists.isNotEmpty()) {
                    item(key = "stats_artists_title", contentType = "title") { Heading(stringResource(R.string.stats_top_artists)) }
                    item(key = "stats_artists", contentType = "artists") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = HomeDimens.Gutter),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            itemsIndexed(stats.artists, key = { _, artist -> artist.credit.displayName }) { _, artist ->
                                ArtistTile(artist, locale) { onOpenArtist(artist.credit) }
                            }
                        }
                    }
                }
                item(key = "stats_songs_title", contentType = "title") {
                    Heading(stringResource(R.string.stats_top_songs))
                    PlayButtons(
                        onPlay = { onPlaySongs(queueName, stats.songs.map { it.track }, 0) },
                        onShuffle = { onPlaySongs(queueName, stats.songs.map { it.track }.shuffled(), 0) },
                    )
                }
                itemsIndexed(stats.songs, key = { _, song -> "song_${song.key}" }, contentType = { _, _ -> "song" }) { index, song ->
                    SongRow(
                        rank = index + 1,
                        song = song,
                        isCurrent = song.track.id == currentTrackId,
                        onPlay = { onPlaySongs(queueName, stats.songs.map { it.track }, index) },
                        modifier = Modifier
                            .then(if (motion.reduceMotion) Modifier else Modifier.animateItem())
                            .padding(horizontal = HomeDimens.Gutter),
                    )
                }
            }
        }
    }
}

@Composable
private fun PeriodChip(label: String, on: Boolean, onClick: () -> Unit) {
    GlassChip(label, selected = on, onClick = onClick, modifier = Modifier.heightIn(min = HomeDimens.Target).semantics { selected = on })
}

@Composable
private fun Heading(text: String) {
    Text(
        text = text,
        fontSize = 22.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.2).sp,
        color = LocalBackgroundScheme.current.onBackground,
        modifier = Modifier
            .padding(start = HomeDimens.Gutter, end = HomeDimens.Gutter, top = 26.dp, bottom = 12.dp)
            .semantics { heading() },
    )
}

@Composable
private fun Figures(stats: ListeningStats, modifier: Modifier = Modifier) {
    val locale = locale()
    Row(modifier.fillMaxWidth()) {
        Figure(number(stats.plays.toLong(), locale), pluralStringResource(R.plurals.stats_plays_label, stats.plays), Modifier.weight(1f))
        Figure(number(stats.songCount.toLong(), locale), pluralStringResource(R.plurals.stats_songs_label, stats.songCount), Modifier.weight(1f))
        Figure(number(stats.artistCount.toLong(), locale), pluralStringResource(R.plurals.stats_artists_label, stats.artistCount), Modifier.weight(1f))
    }
}

@Composable
private fun Figure(value: String, label: String, modifier: Modifier) {
    val scheme = LocalBackgroundScheme.current
    Column(modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = scheme.onBackground, fontWeight = FontWeight.Bold, fontSize = 22.sp, letterSpacing = (-0.4).sp, maxLines = 1)
        Text(label, color = scheme.onBackgroundSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The figures of the page, with the time listened where it was measured. */
@Composable
private fun FiguresCard(stats: ListeningStats, listenedMs: Long?, countedFrom: Pair<YearMonth, Int>?, locale: Locale) {
    val scheme = LocalBackgroundScheme.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = HomeDimens.Gutter)
            .padding(top = 12.dp)
            .homeLiquidGlass(RoundedCornerShape(HomeDimens.CardRadius))
            .padding(horizontal = 8.dp, vertical = 16.dp)
    ) {
        Figures(stats)
        if (listenedMs != null && listenedMs > 0L) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = scheme.onBackground.copy(alpha = 0.12f),
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 14.dp),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).semantics(mergeDescendants = true) {},
            ) {
                Text(stringResource(R.string.stats_listened_time), color = scheme.onBackgroundSecondary, fontSize = 15.sp, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                Text(formatCollectionDuration(listenedMs), color = scheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            }
        }
        countedFrom?.let { (month, day) ->
            Text(
                stringResource(R.string.month_counted_from, dayName(month, day, locale)),
                color = scheme.onBackgroundSecondary,
                fontSize = 13.sp,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp),
            )
        }
    }
}

@Composable
private fun PlayButtons(onPlay: () -> Unit, onShuffle: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        modifier = Modifier.fillMaxWidth().padding(horizontal = HomeDimens.Gutter).padding(bottom = 8.dp),
    ) {
        val each = Modifier.weight(1f).heightIn(min = HomeDimens.Target)
        val padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        Button(
            onClick = onPlay,
            colors = ButtonDefaults.buttonColors(containerColor = scheme.accent, contentColor = onColorFor(scheme.accent)),
            contentPadding = padding,
            modifier = each,
        ) { ButtonLabel(Icons.Default.PlayArrow, stringResource(R.string.collection_play_action)) }
        Button(
            onClick = onShuffle,
            colors = ButtonDefaults.buttonColors(containerColor = scheme.onBackground.copy(alpha = 0.08f), contentColor = scheme.onBackground),
            contentPadding = padding,
            modifier = each,
        ) { ButtonLabel(Icons.Default.Shuffle, stringResource(R.string.collection_shuffle_action)) }
    }
}

@Composable
private fun ButtonLabel(icon: ImageVector, text: String) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
    Spacer(Modifier.width(6.dp))
    Text(text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun ArtistTile(artist: StatsArtist, locale: Locale, onClick: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    val interaction = remember { MutableInteractionSource() }
    val name = artist.credit.displayName
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(96.dp)
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick),
    ) {
        // The initial under the picture is not for TalkBack: the name follows.
        Box(Modifier.clearAndSetSemantics {}) { ArtistPicture(TaggedArtist(name, name, null), 84.dp) }
        Spacer(Modifier.height(7.dp))
        Text(name, color = scheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Text(
            pluralStringResource(R.plurals.stats_plays, artist.plays, number(artist.plays.toLong(), locale)),
            color = scheme.onBackgroundSecondary, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 2, textAlign = TextAlign.Center,
        )
    }
}

/** Rank, cover, title, artist and plays. Held, it opens the song's menu like every other row. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SongRow(rank: Int, song: StatsSong, isCurrent: Boolean, onPlay: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = LocalBackgroundScheme.current
    val density = LocalDensity.current
    val contextMenu = LocalTrackContextMenu.current
    val anchor = remember { TrackAnchor() }
    val interaction = remember { MutableInteractionSource() }
    val plays = pluralStringResource(R.plurals.stats_plays, song.plays, number(song.plays.toLong(), locale()))
    // With large text the plays go under the artist, leaving the title its room.
    val largeText = density.fontScale >= 1.25f
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .pressScale(interaction)
            .clip(RoundedCornerShape(12.dp))
            .onGloballyPositioned { if (it.isAttached) anchor.rect = it.boundsInWindow() }
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClickLabel = stringResource(R.string.collection_play_action),
                onLongClickLabel = stringResource(R.string.collection_more_options),
                onClick = onPlay,
                onLongClick = { if (contextMenu != null && anchor.rect != Rect.Zero) contextMenu.open(song.track, anchor.rect) },
            )
            .heightIn(min = 60.dp)
            .padding(vertical = 6.dp),
    ) {
        Text(
            text = rank.toString(),
            color = if (isCurrent) scheme.accent else scheme.onBackgroundSecondary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            // Wide enough for "100" at any text size.
            modifier = Modifier.width(with(density) { 28.sp.toDp() }),
        )
        Spacer(Modifier.width(8.dp))
        TrackThumb(url = song.track.artworkUrl, size = 48.dp, shape = RoundedCornerShape(8.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                song.track.title,
                color = if (isCurrent) scheme.accent else scheme.onBackground,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                fontSize = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(song.track.artist, color = scheme.onBackgroundSecondary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (largeText) Text(plays, color = scheme.onBackgroundSecondary, fontSize = 13.sp, maxLines = 1)
        }
        if (!largeText) {
            Spacer(Modifier.width(10.dp))
            Text(plays, color = scheme.onBackgroundSecondary, fontSize = 13.sp, maxLines = 1)
        }
    }
}

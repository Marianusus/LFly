package org.sonora.android.wear.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Earbuds
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.SpeakerGroup
import androidx.compose.material.icons.filled.Tablet
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Watch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.ExperimentalWearFoundationApi
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.foundation.rememberActiveFocusRequester
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.ToggleButton
import androidx.wear.compose.material.ToggleButtonDefaults
import com.google.android.gms.wearable.Asset
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.sonora.android.wear.PhoneLink
import org.sonora.android.wear.R
import org.sonora.android.wear.speaker.Speaker
import org.sonora.android.wear.WearProtocol as P

private val RowColor = Color(0xFF1C1C1E)
private val Secondary = Color.White.copy(alpha = 0.6f)
/** The grey of a skeleton row's cover and lines. */
private val Bone = Color.White.copy(alpha = 0.12f)

/** Liked songs get a tile of their own, as the phone's library draws them: violet into the accent. */
private val LikedTile = Brush.linearGradient(listOf(Color(0xFF7B5CFF), Accent))
private val AccentTile = Brush.linearGradient(listOf(Accent, Accent))

// ---------- Building blocks ----------

/**
 * A curved list; it takes the crown itself while on screen. [content] gets the list's first-load
 * stagger: rows ask it for their delay once, so the list comes in once, not on every scroll.
 */
@Composable
private fun WatchList(
    header: String,
    subtitle: String? = null,
    withTime: Boolean = true,
    content: ScalingLazyListScope.(ListEntrance) -> Unit
) {
    val listState = rememberScalingLazyListState()
    val reduce = reduceMotion()
    val staggered = rememberSaveable { booleanArrayOf(false) }
    val entrance = remember { ListEntrance(staggered) }
    Scaffold(
        timeText = if (withTime) ({ TimeText() }) else null,
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) }
    ) {
        ScalingLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(bottom = 4.dp)) {
                    // The title settles (a collection's name replacing "Your library") with a crossfade.
                    AnimatedContent(targetState = header, transitionSpec = { contentFade() }, contentAlignment = Alignment.TopCenter, label = "header") { text ->
                        Text(
                            text,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val lastSubtitle = remember { arrayOf("") }
                    if (!subtitle.isNullOrBlank()) lastSubtitle[0] = subtitle
                    AnimatedVisibility(
                        visible = !subtitle.isNullOrBlank(),
                        enter = if (reduce) fadeIn(fadeSpec()) else fadeIn(fadeSpec()) + expandVertically(WearMotion.enter()),
                        exit = fadeOut(WearMotion.exit<Float>())
                    ) {
                        Text(lastSubtitle[0], fontSize = 12.sp, color = Secondary)
                    }
                }
            }
            content(entrance)
        }
    }
}

/** While a list loads: a few rows' outline, breathing softly, where the rows will come in. */
private fun ScalingLazyListScope.loading() = items(WearMotion.SkeletonRows) { index -> SkeletonRow(index) }

@Composable
private fun SkeletonRow(index: Int) {
    // Breathes only while the list loads (the row goes when it does); still with reduce motion.
    val breath: State<Float>? = if (reduceMotion()) {
        null
    } else {
        rememberInfiniteTransition(label = "skeleton").animateFloat(
            initialValue = 1f,
            targetValue = WearMotion.SkeletonDim,
            animationSpec = infiniteRepeatable(
                tween(WearMotion.SkeletonPulse, easing = WearMotion.EaseInOut),
                RepeatMode.Reverse,
                StartOffset(index * WearMotion.StaggerStep * 3)
            ),
            label = "breath"
        )
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .graphicsLayer { alpha = breath?.value ?: 1f }
            .clip(RoundedCornerShape(26.dp))
            .background(RowColor)
            .padding(horizontal = 14.dp)
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(6.dp)).background(Bone))
        Spacer(Modifier.width(8.dp))
        Column {
            Box(Modifier.fillMaxWidth(0.75f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(Bone))
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth(0.45f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(Bone))
        }
    }
}

private fun ScalingLazyListScope.note(text: String) = item {
    Text(
        text,
        fontSize = 13.sp,
        textAlign = TextAlign.Center,
        color = Secondary,
        modifier = Modifier.enterOnce(WearMotion.NoteDelay).padding(12.dp)
    )
}

private fun ScalingLazyListScope.section(text: String) = item {
    ListHeader(modifier = Modifier.height(28.dp)) { Text(text, fontSize = 12.sp, color = Secondary) }
}

/**
 * A row's cover from the phone, decoded once; [fallback] until it arrives, or on [tile] when there is
 * none. A cover that has to be fetched fades in over the fallback; one already in memory is just there.
 */
@Composable
private fun Cover(link: PhoneLink, art: Asset?, fallback: ImageVector, tile: Brush? = null) {
    val asked = remember { SystemClock.uptimeMillis() }
    val image by produceState<ImageBitmap?>(null, art) { value = art?.let { link.art(it) } }
    val shown = remember { Animatable(0f) }
    val bitmap = image
    LaunchedEffect(bitmap) {
        if (bitmap == null || shown.value >= 1f) return@LaunchedEffect
        if (SystemClock.uptimeMillis() - asked <= WearMotion.CacheHitMs) shown.snapTo(1f) else shown.animateTo(1f, WearMotion.enter())
    }
    Box(
        Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(tile ?: Brush.linearGradient(listOf(Bone, Bone))),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Icon(fallback, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp).graphicsLayer { alpha = 1f - shown.value })
            Image(
                bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }
            )
        } else {
            Icon(fallback, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
        }
    }
}

/** The playing song's cover, dimmed, with three bars that move while it plays. */
@Composable
private fun PlayingCover(cover: @Composable () -> Unit, playing: Boolean) {
    Box(contentAlignment = Alignment.Center) {
        cover()
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.5f)))
        PlayingBars(playing)
    }
}

@Composable
private fun PlayingBars(playing: Boolean) {
    // Moving only while the song plays, the queue is on screen and motion is welcome.
    val moving = playing && !reduceMotion()
    val levels: List<State<Float>>? = if (moving) {
        val bars = rememberInfiniteTransition(label = "bars")
        WearMotion.EqualizerPeriods.mapIndexed { i, period ->
            bars.animateFloat(
                initialValue = WearMotion.EqualizerRest[i],
                targetValue = WearMotion.EqualizerLow,
                animationSpec = infiniteRepeatable(tween(period, easing = WearMotion.EaseInOut), RepeatMode.Reverse),
                label = "bar$i"
            )
        }
    } else {
        null
    }
    Canvas(Modifier.size(16.dp)) {
        val bar = 3.dp.toPx()
        val gap = (size.width - bar * 3) / 2f
        for (i in 0 until 3) {
            val h = size.height * (levels?.get(i)?.value ?: WearMotion.EqualizerRest[i])
            drawRoundRect(
                color = Accent,
                topLeft = Offset(i * (bar + gap), size.height - h),
                size = Size(bar, h),
                cornerRadius = CornerRadius(bar / 2f)
            )
        }
    }
}

/** One line of a list: cover, title, a grey line under it. The current one is in the accent. */
@Composable
private fun ListRow(
    title: String,
    subtitle: String?,
    cover: @Composable () -> Unit,
    current: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val titleColor by animateColorAsState(if (current) Accent else Color.White, WearMotion.enter(), label = "rowTitle")
    Chip(
        onClick = onClick,
        label = {
            Text(
                title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = titleColor,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal
            )
        },
        secondaryLabel = if (subtitle.isNullOrBlank()) {
            null
        } else {
            { Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Secondary) }
        },
        icon = { cover() },
        colors = ChipDefaults.chipColors(backgroundColor = RowColor),
        interactionSource = source,
        modifier = modifier.fillMaxWidth().pressFeedback(source)
    )
}

// ---------- Library: the page right of the player ----------

@Composable
internal fun LibraryPage(link: PhoneLink, onQueue: () -> Unit, onOpen: (String) -> Unit) {
    val library by link.library.collectAsState()
    LaunchedEffect(Unit) { link.requestLibrary() }
    val empty = stringResource(R.string.wear_library_empty)
    val upNext = stringResource(R.string.wear_up_next)
    WatchList(stringResource(R.string.wear_your_library), withTime = false) { entrance ->
        item { ListRow(upNext, null, cover = { Cover(link, null, Icons.AutoMirrored.Filled.QueueMusic, tile = AccentTile) }, onClick = onQueue) }
        val list = library ?: return@WatchList loading()
        if (list.isEmpty()) note(empty)
        items(list.size) { index ->
            val collection = list[index]
            val enter = remember { entrance.delayFor(index) }
            ListRow(
                collection.title,
                collection.subtitle,
                cover = {
                    when (collection.kind) {
                        P.COLLECTION_KIND_LIKED -> Cover(link, null, Icons.Default.Favorite, tile = LikedTile)
                        P.COLLECTION_KIND_DOWNLOADS -> Cover(link, null, Icons.Default.DownloadDone, tile = AccentTile)
                        P.COLLECTION_KIND_RECENT -> Cover(link, collection.art, Icons.Default.History)
                        else -> Cover(link, collection.art, Icons.AutoMirrored.Filled.PlaylistPlay)
                    }
                },
                modifier = Modifier.enterOnce(enter)
            ) { onOpen(collection.id) }
        }
    }
}

@Composable
internal fun CollectionScreen(link: PhoneLink, id: String, onPlayed: () -> Unit) {
    val opened by link.collection.collectAsState()
    val library by link.library.collectAsState()
    LaunchedEffect(id) { link.openCollection(id) }
    val info = library?.firstOrNull { it.id == id }
    val empty = stringResource(R.string.wear_collection_empty)
    val shufflePlay = stringResource(R.string.wear_shuffle_play)
    WatchList(info?.title ?: stringResource(R.string.wear_your_library), subtitle = info?.subtitle) { entrance ->
        val tracks = opened?.takeIf { it.id == id } ?: return@WatchList loading()
        if (tracks.rows.isEmpty()) return@WatchList note(empty)
        item {
            // The big round shuffle button under the title, where music apps put it: first in, then the songs.
            val source = remember { MutableInteractionSource() }
            val enter = remember { entrance.delayFor(0) }
            Box(
                Modifier
                    .padding(vertical = 4.dp)
                    .enterOnce(enter)
                    .size(48.dp)
                    .pressFeedback(source)
                    .clip(CircleShape)
                    .background(Accent)
                    .clickable(interactionSource = source, indication = LocalIndication.current) {
                        link.playCollection(id, -1)
                        onPlayed()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Shuffle, contentDescription = shufflePlay, tint = Color.White, modifier = Modifier.size(24.dp))
            }
        }
        items(tracks.rows.size) { index ->
            val row = tracks.rows[index]
            val enter = remember { entrance.delayFor(index + 1) }
            ListRow(row.title, row.artist, cover = { Cover(link, row.art, Icons.Default.MusicNote) }, modifier = Modifier.enterOnce(enter)) {
                link.playCollection(id, row.index)
                onPlayed()
            }
        }
    }
}

// ---------- Queue ----------

@Composable
internal fun QueueScreen(link: PhoneLink, onPicked: () -> Unit) {
    val queue by link.queue.collectAsState()
    val np by link.nowPlaying.collectAsState()
    val empty = stringResource(R.string.wear_queue_empty)
    val nowPlaying = stringResource(R.string.wear_playing_now)
    val nextUp = stringResource(R.string.wear_next_up)
    val shuffle = stringResource(R.string.wear_shuffle)
    val repeat = stringResource(R.string.wear_repeat)
    WatchList(stringResource(R.string.wear_up_next)) { entrance ->
        np?.let { current ->
            item {
                val reduce = reduceMotion()
                val shuffleSource = remember { MutableInteractionSource() }
                val repeatSource = remember { MutableInteractionSource() }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 4.dp)) {
                    ToggleButton(
                        checked = current.shuffle,
                        onCheckedChange = { link.toggleShuffle() },
                        colors = ToggleButtonDefaults.toggleButtonColors(checkedBackgroundColor = Accent),
                        interactionSource = shuffleSource,
                        modifier = Modifier.size(ToggleButtonDefaults.SmallToggleButtonSize).pressFeedback(shuffleSource)
                    ) {
                        // Keyed on the state, so a toggle the phone takes back just swaps again.
                        AnimatedContent(targetState = current.shuffle, transitionSpec = { iconSwap(reduce) }, label = "shuffle") {
                            Icon(Icons.Default.Shuffle, contentDescription = shuffle, modifier = Modifier.size(18.dp))
                        }
                    }
                    ToggleButton(
                        checked = current.repeat != P.REPEAT_OFF,
                        onCheckedChange = { link.cycleRepeat() },
                        colors = ToggleButtonDefaults.toggleButtonColors(checkedBackgroundColor = Accent),
                        interactionSource = repeatSource,
                        modifier = Modifier.size(ToggleButtonDefaults.SmallToggleButtonSize).pressFeedback(repeatSource)
                    ) {
                        AnimatedContent(targetState = current.repeat, transitionSpec = { iconSwap(reduce) }, label = "repeat") { mode ->
                            Icon(
                                if (mode == P.REPEAT_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                                contentDescription = repeat,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
        val current = queue ?: return@WatchList loading()
        if (current.rows.isEmpty()) return@WatchList note(empty)
        current.rows.firstOrNull { it.index == current.currentIndex }?.let { playing ->
            section(nowPlaying)
            item {
                val enter = remember { entrance.delayFor(0) }
                ListRow(
                    playing.title,
                    playing.artist,
                    cover = { PlayingCover({ Cover(link, playing.art, Icons.Default.MusicNote) }, playing = np?.playing == true) },
                    current = true,
                    modifier = Modifier.enterOnce(enter),
                    onClick = onPicked
                )
            }
        }
        val upcoming = current.rows.filter { it.index != current.currentIndex }
        if (upcoming.isNotEmpty()) section(nextUp)
        items(upcoming.size) { index ->
            val row = upcoming[index]
            val enter = remember { entrance.delayFor(index + 1) }
            ListRow(row.title, row.artist, cover = { Cover(link, row.art, Icons.Default.MusicNote) }, modifier = Modifier.enterOnce(enter)) {
                link.skipTo(row.index)
                onPicked()
            }
        }
    }
}

// ---------- Devices ----------

/**
 * The devices seen when the screen opened; one found by a later poll comes in with an entrance of its
 * own, once, wherever it lands in the list.
 */
private class Arrivals {
    private var known: MutableSet<String>? = null

    fun prime(ids: List<String>) {
        if (known == null) known = ids.toMutableSet()
    }

    fun isNew(id: String): Boolean = known?.add(id) == true
}

/**
 * Where to play: the device playing now at the top, then everything else the phone can reach (its
 * outputs, LFly devices on the network, this watch). Asked again every few seconds while open,
 * since devices on the network turn up one by one.
 */
@Composable
internal fun OutputsScreen(link: PhoneLink, onPicked: () -> Unit) {
    val outputs by link.outputs.collectAsState()
    // True while the phone is still being asked: a small spinner under the list says so.
    var searching by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        repeat(6) {
            link.requestOutputs()
            delay(5_000)
        }
        searching = false
    }
    val arrivals = remember { Arrivals() }
    outputs?.let { list -> arrivals.prime(list.map { it.id }) }
    val none = stringResource(R.string.wear_no_outputs)
    val listening = stringResource(R.string.wear_now_playing_on)
    val select = stringResource(R.string.wear_select_device)
    val thisWatch = stringResource(R.string.wear_output_this_watch)
    WatchList(stringResource(R.string.wear_devices)) { entrance ->
        val list = outputs ?: return@WatchList loading()
        if (list.isEmpty()) return@WatchList note(none)
        fun name(id: String, name: String) = if (id == P.OUTPUT_WATCH) thisWatch else name
        list.firstOrNull { it.active }?.let { active ->
            section(listening)
            item {
                val enter = remember(active.id) { entrance.delayFor(0) ?: if (arrivals.isNew(active.id)) 0 else null }
                ListRow(
                    name(active.id, active.name),
                    null,
                    cover = { DeviceIcon(active.kind, active = true) },
                    current = true,
                    modifier = Modifier.enterOnce(enter, key = active.id),
                    onClick = onPicked
                )
            }
        }
        val others = list.filter { !it.active }
        if (others.isNotEmpty()) section(select)
        items(others.size) { index ->
            val output = others[index]
            val enter = remember(output.id) { entrance.delayFor(index + 1) ?: if (arrivals.isNew(output.id)) 0 else null }
            ListRow(
                name(output.id, output.name),
                null,
                cover = { DeviceIcon(output.kind, active = false) },
                modifier = Modifier.enterOnce(enter, key = output.id)
            ) {
                link.selectOutput(output.id)
                onPicked()
            }
        }
        item { StillSearching(searching) }
    }
}

/** A small spinner at the end of the devices while the phone is still looking; it fades when the search ends. */
@Composable
private fun StillSearching(searching: Boolean) {
    AnimatedVisibility(
        visible = searching && !reduceMotion(),
        enter = fadeIn(fadeSpec()),
        exit = fadeOut(WearMotion.exit<Float>()) + shrinkVertically(WearMotion.exit())
    ) {
        Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), indicatorColor = Secondary, strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun DeviceIcon(kind: String, active: Boolean) {
    val fill by animateColorAsState(if (active) Accent.copy(alpha = 0.25f) else Bone, WearMotion.enter(), label = "deviceFill")
    val tint by animateColorAsState(if (active) Accent else Color.White, WearMotion.enter(), label = "deviceTint")
    Box(
        Modifier.size(36.dp).clip(CircleShape).drawBehind { drawRect(fill) },
        contentAlignment = Alignment.Center
    ) {
        Icon(outputIcon(kind), contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

// ---------- Volume ----------

/**
 * The volume on a screen of its own: a big arc, the level, where it plays, and - / + for those who
 * would rather tap than turn the crown.
 */
@OptIn(ExperimentalWearFoundationApi::class)
@Composable
internal fun VolumeScreen(link: PhoneLink) {
    val np by link.nowPlaying.collectAsState()
    val active = rememberActiveVolume(link, np)
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val reduce = reduceMotion()
    val focus = rememberActiveFocusRequester()
    var crown by remember { mutableFloatStateOf(0f) }
    val nudge: (Int) -> Unit = { steps -> if (active.onWatch) Speaker.nudgeVolume(context, steps) else link.nudgeVolume(steps) }
    val volume = active.volume
    val fraction = if (volume != null && volume.max > 0) volume.level.toFloat() / volume.max else 0f
    // The arc glides to each new level; pushing past 0% or 100% thickens it for a moment.
    val level by animateFloatAsState(fraction, WearMotion.smooth(), label = "volumeArc")
    val bump = remember { Animatable(0f) }
    val feedback: (Int, Boolean) -> Unit = { steps, fromCrown ->
        val atEdge = volume != null && ((steps > 0 && volume.level >= volume.max) || (steps < 0 && volume.level <= 0))
        if (atEdge) {
            if (fromCrown) view.edgeReached()
            if (!reduce) {
                scope.launch {
                    bump.animateTo(1f, WearMotion.snappy())
                    bump.animateTo(0f, WearMotion.smooth())
                }
            }
        } else if (fromCrown) {
            view.crownTick()
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onRotaryScrollEvent { event ->
                crown += event.verticalScrollPixels
                val steps = (crown / CROWN_PX_PER_STEP).toInt()
                if (steps != 0) {
                    crown -= steps * CROWN_PX_PER_STEP
                    feedback(steps, true)
                    nudge(steps)
                }
                true
            }
            .focusRequester(focus)
            .focusable(),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize().padding(6.dp)) {
            val stroke = 8.dp.toPx() * (1f + WearMotion.EdgeBump * bump.value)
            rimArc(Color.White.copy(alpha = 0.15f), VOLUME_START, VOLUME_SWEEP, stroke)
            rimArc(Accent, VOLUME_START, VOLUME_SWEEP * level, stroke)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.wear_volume), fontSize = 13.sp, color = Secondary)
            // The number rolls: up from below when it rises, down from above when it falls.
            val percent = if (volume == null) null else (fraction * 100).toInt()
            AnimatedContent(
                targetState = percent,
                transitionSpec = {
                    if (reduce) {
                        contentFade()
                    } else {
                        val up = (targetState ?: 0) >= (initialState ?: 0)
                        val sign = if (up) 1 else -1
                        (slideInVertically(WearMotion.enter(WearMotion.Micro)) { h -> sign * h / 2 } + fadeIn(fadeSpec(WearMotion.Micro))) togetherWith
                            (slideOutVertically(WearMotion.exit(WearMotion.Micro)) { h -> -sign * h / 2 } + fadeOut(WearMotion.exit<Float>(WearMotion.Micro))) using
                            SizeTransform(clip = false)
                    }
                },
                label = "volumePercent"
            ) { value ->
                Text(
                    if (value == null) "–" else "$value%",
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
            val where = if (active.onWatch) {
                stringResource(R.string.wear_output_this_watch)
            } else {
                np?.outputName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.wear_output_phone)
            }
            Text(
                where,
                fontSize = 12.sp,
                color = Accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 36.dp)
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                VolumeButton(Icons.AutoMirrored.Filled.VolumeDown) { feedback(-1, false); nudge(-1) }
                VolumeButton(Icons.AutoMirrored.Filled.VolumeUp) { feedback(1, false); nudge(1) }
            }
        }
    }
}

@Composable
private fun VolumeButton(icon: ImageVector, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    // It gives under the finger and lights up a little.
    val fill by animateColorAsState(
        Color.White.copy(alpha = if (pressed) 0.24f else 0.14f),
        WearMotion.enter(WearMotion.Micro),
        label = "volumeButton"
    )
    Box(
        Modifier
            .size(44.dp)
            .pressFeedback(source)
            .clip(CircleShape)
            .drawBehind { drawRect(fill) }
            .clickable(interactionSource = source, indication = LocalIndication.current, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}

internal fun outputIcon(kind: String): ImageVector = when (kind) {
    P.KIND_EARBUDS -> Icons.Default.Earbuds
    P.KIND_HEADPHONES -> Icons.Default.Headphones
    P.KIND_SPEAKER -> Icons.Default.Speaker
    P.KIND_CAR -> Icons.Default.DirectionsCar
    P.KIND_WATCH -> Icons.Default.Watch
    P.KIND_TV -> Icons.Default.Tv
    P.KIND_DESKTOP -> Icons.Default.Computer
    P.KIND_TABLET -> Icons.Default.Tablet
    P.KIND_CAST -> Icons.Default.Cast
    P.KIND_PHONE, "" -> Icons.Default.Smartphone
    else -> Icons.Default.SpeakerGroup
}

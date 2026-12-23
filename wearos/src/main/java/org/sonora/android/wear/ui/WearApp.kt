package org.sonora.android.wear.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.ExperimentalWearFoundationApi
import androidx.wear.compose.foundation.HierarchicalFocusCoordinator
import androidx.wear.compose.foundation.rememberActiveFocusRequester
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.HorizontalPageIndicator
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PageIndicatorState
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.sonora.android.wear.Link
import org.sonora.android.wear.NowPlaying
import org.sonora.android.wear.PhoneLink
import org.sonora.android.wear.R
import org.sonora.android.wear.Volume
import org.sonora.android.wear.speaker.Speaker
import kotlin.math.abs
import kotlin.math.absoluteValue
import org.sonora.android.wear.WearProtocol as P

internal val Accent = Color(0xFF4F8DFF)

/**
 * The watch app, laid out the way music players on Wear OS are: the player first, the library one
 * swipe to the left, and volume and devices as screens of their own from the player's bottom row.
 */
@Composable
fun WearApp(link: PhoneLink, ambient: Ambient = Ambient()) {
    MaterialTheme(colors = Colors(primary = Accent, background = Color.Black)) {
        // In always-on nothing may move, even in the live tree it shows when there is no song: the
        // same switch as reduce motion turns every added animation into a still frame there.
        CompositionLocalProvider(LocalReducedMotion provides (systemReduceMotion() || ambient.active)) {
            // Always-on: the dimmed player, nothing to tap; the live one comes back on wake.
            val playing by link.nowPlaying.collectAsState()
            val current = playing
            // Set while the always-on player shows, so the live one fades in on wake (not into ambient).
            val wokeFromAmbient = remember { booleanArrayOf(false) }
            if (ambient.active && current != null) {
                wokeFromAmbient[0] = true
                AmbientPlayer(current, ambient)
                return@CompositionLocalProvider
            }
            WakeFade(wokeFromAmbient, animate = !ambient.active) {
                val nav = rememberSwipeDismissableNavController()
                val backToPlayer: () -> Unit = { nav.popBackStack("home", inclusive = false) }
                SwipeDismissableNavHost(navController = nav, startDestination = "home") {
                    composable("home") {
                        Home(
                            link,
                            onVolume = { nav.navigate("volume") },
                            onDevices = { nav.navigate("devices") },
                            onQueue = { link.requestQueue(); nav.navigate("queue") },
                            onOpen = { id -> nav.navigate("collection/" + android.net.Uri.encode(id)) }
                        )
                    }
                    composable("volume") { VolumeScreen(link) }
                    composable("devices") { OutputsScreen(link, onPicked = backToPlayer) }
                    composable("queue") { QueueScreen(link, onPicked = backToPlayer) }
                    composable("collection/{id}") { entry ->
                        CollectionScreen(link, entry.arguments?.getString("id").orEmpty(), onPlayed = backToPlayer)
                    }
                }
            }
        }
    }
}

/**
 * Waking from always-on: the live app fades in, alpha only (the wrist is still settling, nothing
 * moves). Going into always-on stays an instant cut, as Wear asks.
 */
@Composable
private fun WakeFade(woke: BooleanArray, animate: Boolean, content: @Composable () -> Unit) {
    val alpha = remember { Animatable(if (woke[0] && animate) 0f else 1f) }
    LaunchedEffect(Unit) {
        woke[0] = false
        if (alpha.value < 1f) alpha.animateTo(1f, WearMotion.enter())
    }
    Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value }) { content() }
}

/** Player and library side by side; the dots at the bottom say which one is showing. */
@OptIn(ExperimentalWearFoundationApi::class)
@Composable
private fun Home(link: PhoneLink, onVolume: () -> Unit, onDevices: () -> Unit, onQueue: () -> Unit, onOpen: (String) -> Unit) {
    val pager = rememberPagerState(pageCount = { 2 })
    val reduce = reduceMotion()
    Scaffold(
        timeText = { TimeText() },
        pageIndicator = { HorizontalPageIndicator(pageIndicatorState = remember(pager) { PagerDots(pager) }) }
    ) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            // The page leaving recedes a little and dims, as Wear's own carousels do; read in the
            // layer, so swiping redraws without recomposing.
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    val away = ((pager.currentPage - page) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                    alpha = 1f - (1f - WearMotion.PageRecedeAlpha) * away
                    if (!reduce) {
                        val s = 1f - (1f - WearMotion.PageRecedeScale) * away
                        scaleX = s
                        scaleY = s
                    }
                }
            ) {
                // Only the page on screen takes the crown: volume on the player, scrolling in the library.
                HierarchicalFocusCoordinator(requiresFocus = { pager.currentPage == page }) {
                    when (page) {
                        0 -> PlayerPage(link, onVolume, onDevices)
                        else -> LibraryPage(link, onQueue = onQueue, onOpen = onOpen)
                    }
                }
            }
        }
    }
}

private class PagerDots(private val pager: PagerState) : PageIndicatorState {
    override val pageOffset: Float get() = pager.currentPageOffsetFraction
    override val selectedPage: Int get() = pager.currentPage
    override val pageCount: Int get() = pager.pageCount
}

/** What the player page shows; changing it crossfades the page, a new song does not. */
private enum class Scene { NoPhone, Connecting, Idle, Playing }

private data class PlayerScene(val scene: Scene, val np: NowPlaying?)

@OptIn(ExperimentalWearFoundationApi::class)
@Composable
private fun PlayerPage(link: PhoneLink, onVolume: () -> Unit, onDevices: () -> Unit) {
    val state by link.link.collectAsState()
    val heard by link.heard.collectAsState()
    val np by link.nowPlaying.collectAsState()
    val art by link.artwork.collectAsState()
    val tint by link.tint.collectAsState()
    val volume = rememberActiveVolume(link, np)
    val context = LocalContext.current
    val view = LocalView.current
    val reduce = reduceMotion()

    // The crown turns the volume of whatever plays, a step every so many pixels.
    var crown by remember { mutableFloatStateOf(0f) }
    val focus = rememberActiveFocusRequester()
    // Each step shows the volume arc for a moment; it counts the steps so the arc stays while turning.
    var crownSteps by remember { mutableIntStateOf(0) }
    var showVolume by remember { mutableStateOf(false) }
    LaunchedEffect(crownSteps) {
        if (crownSteps > 0) {
            showVolume = true
            delay(WearMotion.VolumeOverlayHoldMs)
            showVolume = false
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
                    if (volume.onWatch) Speaker.nudgeVolume(context, steps) else link.nudgeVolume(steps)
                    view.crownTick()
                    crownSteps++
                }
                true
            }
            .focusRequester(focus)
            .focusable(),
        contentAlignment = Alignment.Center
    ) {
        CoverBackdrop(art, tint)
        val current = np
        val scene = when {
            state == Link.NO_PHONE && current == null -> Scene.NoPhone
            current == null && !heard -> Scene.Connecting
            current == null -> Scene.Idle
            else -> Scene.Playing
        }
        // The focus modifiers stay on the Box above: only what is drawn changes here.
        AnimatedContent(
            targetState = PlayerScene(scene, current),
            contentKey = { it.scene },
            transitionSpec = {
                val fade = fadeIn(WearMotion.enter<Float>(WearMotion.Standard, delay = WearMotion.exitOf(WearMotion.Micro) / 2))
                val enter = if (reduce) fade else fade + scaleIn(WearMotion.enter(), initialScale = WearMotion.EnterScale)
                (enter togetherWith fadeOut(WearMotion.exit<Float>(WearMotion.Micro))).using(SizeTransform(clip = false))
            },
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxSize(),
            label = "playerScene"
        ) { shown ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                when (shown.scene) {
                    Scene.NoPhone -> Message(stringResource(R.string.wear_no_phone), retry = link::retry)
                    Scene.Connecting -> Connecting()
                    Scene.Idle -> Message(stringResource(R.string.wear_nothing_playing), hint = stringResource(R.string.wear_swipe_library))
                    Scene.Playing -> shown.np?.let { PlayerControls(link, it, onVolume, onDevices, ringHidden = showVolume) }
                }
            }
        }
        CrownVolume(visible = showVolume, volume = volume.volume)
    }
}

/**
 * The volume the crown is setting, on the player itself: an arc along the rim and the level in the
 * gap at the bottom, there while the crown turns and gone a moment after.
 */
@Composable
private fun CrownVolume(visible: Boolean, volume: Volume?) {
    val fraction = if (volume != null && volume.max > 0) volume.level.toFloat() / volume.max else 0f
    val level by animateFloatAsState(fraction, WearMotion.smooth(), label = "crownVolume")
    AnimatedVisibility(
        visible = visible && volume != null,
        enter = fadeIn(WearMotion.enter<Float>(WearMotion.Micro)),
        exit = fadeOut(WearMotion.exit<Float>(WearMotion.Standard)),
        modifier = Modifier.fillMaxSize()
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Canvas(Modifier.fillMaxSize().padding(2.dp)) {
                val stroke = 6.dp.toPx()
                rimArc(Color.White.copy(alpha = 0.15f), VOLUME_START, VOLUME_SWEEP, stroke)
                rimArc(Accent, VOLUME_START, VOLUME_SWEEP * level, stroke)
            }
            Text(
                "${(fraction * 100).toInt()}%",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                modifier = Modifier
                    .padding(bottom = 14.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.7f))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
}

/** Waiting for the phone: the rim searching where the song's ring will be; the words only if it takes a while. */
@Composable
private fun Connecting() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (!reduceMotion()) {
            CircularProgressIndicator(
                modifier = Modifier.fillMaxSize().padding(2.dp),
                indicatorColor = Accent,
                trackColor = Color.Transparent,
                strokeWidth = 3.dp
            )
        }
        Message(stringResource(R.string.wear_connecting), modifier = Modifier.enterOnce(WearMotion.ConnectingLabelDelay))
    }
}

/** The cover blurred and dimmed behind everything, over its colour for watches that cannot blur. */
@Composable
private fun CoverBackdrop(art: ImageBitmap?, tint: Color?) {
    // The colour bleeds from song to song instead of switching; drawn, not recomposed.
    // No tint is the same as a black one here: black into black on the black page.
    val wash by animateColorAsState(tint ?: Color.Black, WearMotion.move(WearMotion.Emphasized), label = "tint")
    Box(
        Modifier.fillMaxSize().drawBehind {
            drawRect(Brush.verticalGradient(listOf(wash.copy(alpha = 0.7f), Color.Black)))
        }
    )
    // A new cover crossfades in over the old one (the blur radius itself never animates).
    Crossfade(targetState = art, animationSpec = WearMotion.enter(WearMotion.Emphasized), label = "backdrop") { cover ->
        if (cover != null) {
            Box(Modifier.fillMaxSize()) {
                Image(
                    bitmap = cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().blur(24.dp).alpha(0.45f)
                )
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.2f), Color.Black.copy(alpha = 0.85f)))
                    )
                )
            }
        }
    }
}

/** The bits of a song the title block shows; a new [trackId] slides the block, the rest updates in place. */
private data class Song(val trackId: String, val title: String, val artist: String)

/**
 * The song's progress along the rim, extrapolated between the phone's words. The playhead is read
 * in the draw phase only, so playing redraws the ring every frame without recomposing the player.
 * A jump (seek, next song) glides instead of snapping.
 */
@Composable
private fun ProgressRing(current: NowPlaying, hidden: Boolean) {
    val reduce = reduceMotion()
    val ring = remember { Animatable(progressAt(current, System.currentTimeMillis())) }
    LaunchedEffect(current, reduce) {
        val glide = if (current.playing) WearMotion.Emphasized else 0
        val target = progressAt(current, System.currentTimeMillis() + glide)
        if (!reduce && abs(target - ring.value) > WearMotion.ProgressJump) {
            ring.animateTo(target, WearMotion.move(WearMotion.Emphasized))
        } else {
            ring.snapTo(progressAt(current, System.currentTimeMillis()))
        }
        while (current.playing) {
            withFrameMillis { }
            ring.snapTo(progressAt(current, System.currentTimeMillis()))
        }
    }
    // While the crown's volume arc shows, the song's ring steps aside so the two never overlap.
    val shown by animateFloatAsState(if (hidden) 0f else 1f, WearMotion.enter(WearMotion.Micro), label = "ringAlpha")
    Canvas(Modifier.fillMaxSize().padding(2.dp)) {
        val a = shown
        if (a <= 0f) return@Canvas
        val stroke = 3.dp.toPx()
        rimArc(Color.White.copy(alpha = 0.12f * a), 0f, 360f, stroke)
        rimArc(Accent.copy(alpha = a), 0f, 360f * ring.value, stroke)
    }
}

private fun progressAt(np: NowPlaying, now: Long): Float =
    if (np.durationMs > 0) (np.positionAt(now).toFloat() / np.durationMs).coerceIn(0f, 1f) else 0f

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlayerControls(link: PhoneLink, current: NowPlaying, onVolume: () -> Unit, onDevices: () -> Unit, ringHidden: Boolean) {
    val reduce = reduceMotion()
    ProgressRing(current, hidden = ringHidden)
    // Which way the last skip went, so the next title slides in from that side (forward by default).
    var direction by remember { mutableIntStateOf(1) }
    val elsewhere = current.outputKind.isNotEmpty() && current.outputKind != P.KIND_PHONE
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        AnimatedContent(
            targetState = Song(current.trackId, current.title, current.artist),
            contentKey = { it.trackId },
            transitionSpec = {
                val fadeIn = fadeIn(WearMotion.enter<Float>())
                val fadeOut = fadeOut(WearMotion.exit<Float>())
                val swap = if (reduce) {
                    fadeIn togetherWith fadeOut
                } else {
                    val dir = direction
                    (slideInHorizontally(WearMotion.enter()) { w -> dir * w / 6 } + fadeIn) togetherWith
                        (slideOutHorizontally(WearMotion.exit()) { w -> -dir * w / 6 } + fadeOut)
                }
                swap.using(SizeTransform(clip = false))
            },
            contentAlignment = Alignment.TopCenter,
            label = "song"
        ) { song ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = song.title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 18.dp).basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1_500)
                )
                Text(
                    text = song.artist,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    color = Color.White.copy(alpha = 0.65f),
                    modifier = Modifier.padding(horizontal = 24.dp)
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTap(
                Icons.Default.SkipPrevious, stringResource(R.string.wear_previous), size = 34.dp, enabled = current.hasPrevious, nudge = -1,
                onClick = { direction = -1; link.previous() }
            )
            Spacer(Modifier.width(10.dp))
            PlayPause(current.playing, onClick = link::togglePlay)
            Spacer(Modifier.width(10.dp))
            IconTap(
                Icons.Default.SkipNext, stringResource(R.string.wear_next), size = 34.dp, enabled = current.hasNext, nudge = 1,
                onClick = { direction = 1; link.next() }
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val like = stringResource(R.string.wear_like)
            IconTap(Icons.Default.FavoriteBorder, like, onClick = link::toggleLike) { LikeGlyph(current.liked, like) }
            IconTap(Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.wear_volume), onClick = onVolume)
            val devices = stringResource(R.string.wear_devices)
            IconTap(Icons.Default.Devices, devices, onClick = onDevices) {
                val tint by animateColorAsState(if (elsewhere) Accent else Color.White, WearMotion.enter(WearMotion.Micro), label = "devicesTint")
                Crossfade(
                    targetState = if (elsewhere) outputIcon(current.outputKind) else Icons.Default.Devices,
                    animationSpec = WearMotion.enter(WearMotion.Micro),
                    label = "devicesIcon"
                ) { icon -> Icon(icon, contentDescription = devices, tint = tint, modifier = Modifier.size(22.dp)) }
            }
        }
        // Where the music comes out, when it is not this phone: in the accent, under the buttons.
        val output = if (current.outputKind == P.KIND_WATCH && current.watchSpeaker) {
            stringResource(R.string.wear_output_this_watch)
        } else {
            current.outputName
        }
        // The last name shown, so the label fades out with its words rather than empty.
        val lastOutput = remember { arrayOf("") }
        if (output.isNotBlank()) lastOutput[0] = output
        AnimatedVisibility(
            visible = elsewhere && current.outputName.isNotBlank(),
            enter = if (reduce) fadeIn(WearMotion.enter<Float>()) else fadeIn(WearMotion.enter<Float>()) + expandVertically(WearMotion.enter()),
            exit = if (reduce) fadeOut(WearMotion.exit<Float>()) else fadeOut(WearMotion.exit<Float>()) + shrinkVertically(WearMotion.exit())
        ) {
            AnimatedContent(targetState = lastOutput[0], transitionSpec = { contentFade() }, label = "outputName") { name ->
                Text(
                    text = name,
                    fontSize = 11.sp,
                    color = Accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 40.dp).clickable(onClick = onDevices)
                )
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}

/** The white disc: it gives under the finger, and play and pause swap with a little scale. */
@Composable
private fun PlayPause(playing: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val reduce = reduceMotion()
    Box(
        Modifier
            .size(58.dp)
            .pressFeedback(source)
            .clip(CircleShape)
            .background(Color.White)
            .clickable(interactionSource = source, indication = LocalIndication.current, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        // Keyed on the state itself, so an optimistic flip the phone takes back simply retargets.
        AnimatedContent(targetState = playing, transitionSpec = { iconSwap(reduce) }, label = "playPause") { isPlaying ->
            Icon(
                if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = stringResource(if (isPlaying) R.string.wear_pause else R.string.wear_play),
                tint = Color.Black,
                modifier = Modifier.size(32.dp)
            )
        }
    }
}

/** The heart: outline and filled crossfade, the accent bleeds in, and liking pops it once. */
@Composable
private fun LikeGlyph(liked: Boolean, description: String) {
    val reduce = reduceMotion()
    val tint by animateColorAsState(if (liked) Accent else Color.White, WearMotion.enter(WearMotion.Micro), label = "likeTint")
    val pop = remember { Animatable(1f) }
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(liked) {
        if (first[0]) {
            first[0] = false
            return@LaunchedEffect
        }
        // A quick reversal (the phone saying no) cancels this and settles back to 1.
        if (liked && !reduce) {
            pop.animateTo(WearMotion.LikePopScale, WearMotion.snappy())
            pop.animateTo(1f, WearMotion.bouncy())
        } else {
            pop.animateTo(1f, WearMotion.snappy())
        }
    }
    Box(Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value }) {
        Crossfade(targetState = liked, animationSpec = WearMotion.enter(WearMotion.Micro), label = "likeIcon") { isLiked ->
            Icon(
                if (isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = description,
                tint = tint,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

/**
 * A bare icon button, as players draw the secondary controls: no disc, just a generous touch area.
 * The glyph gives under the finger; [nudge] (-1 or 1) leans it that way on a tap, for previous/next.
 * [glyph] replaces the plain icon when the button draws its own (the heart, the output).
 */
@Composable
private fun IconTap(
    icon: ImageVector,
    description: String,
    size: Dp = 22.dp,
    enabled: Boolean = true,
    tint: Color = Color.White,
    nudge: Int = 0,
    onClick: () -> Unit,
    glyph: (@Composable () -> Unit)? = null
) {
    val source = remember { MutableInteractionSource() }
    val reduce = reduceMotion()
    val scope = rememberCoroutineScope()
    val lean = remember { Animatable(0f) }
    val leanPx = with(LocalDensity.current) { WearMotion.NudgeOffset.toPx() }
    val alpha by animateFloatAsState(if (enabled) 1f else WearMotion.DisabledAlpha, WearMotion.enter(), label = "enabled")
    Box(
        Modifier
            .size(size + 14.dp)
            .clip(CircleShape)
            .clickable(interactionSource = source, indication = LocalIndication.current, enabled = enabled) {
                if (nudge != 0 && !reduce) {
                    scope.launch {
                        lean.animateTo(nudge * leanPx, WearMotion.snappy())
                        lean.animateTo(0f, WearMotion.smooth())
                    }
                }
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .pressFeedback(source, WearMotion.PressScaleGlyph)
                .graphicsLayer {
                    this.alpha = alpha
                    translationX = lean.value
                },
            contentAlignment = Alignment.Center
        ) {
            if (glyph != null) glyph() else Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(size))
        }
    }
}

/** The volume the crown and the volume screen move: the watch's own while it plays, else the phone's. */
internal class ActiveVolume(val volume: Volume?, val onWatch: Boolean)

@Composable
internal fun rememberActiveVolume(link: PhoneLink, np: NowPlaying?): ActiveVolume {
    val phone by link.volume.collectAsState()
    val watch by Speaker.volume.collectAsState()
    val speaking by Speaker.active.collectAsState()
    val onWatch = speaking || np?.watchSpeaker == true
    return ActiveVolume(if (onWatch) watch else phone, onWatch)
}

@Composable
private fun Message(text: String, retry: (() -> Unit)? = null, hint: String? = null, modifier: Modifier = Modifier) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier.padding(26.dp)) {
        Text(text, textAlign = TextAlign.Center, fontSize = 14.sp, color = Color.White)
        if (hint != null) {
            Spacer(Modifier.height(8.dp))
            Text(hint, textAlign = TextAlign.Center, fontSize = 12.sp, color = Accent)
        }
        if (retry != null) {
            Spacer(Modifier.height(10.dp))
            val source = remember { MutableInteractionSource() }
            Chip(
                onClick = retry,
                label = { Text(stringResource(R.string.wear_retry)) },
                colors = ChipDefaults.primaryChipColors(),
                interactionSource = source,
                // A beat after the words, from just below.
                modifier = Modifier.enterOnce(WearMotion.StaggerStep * 2).pressFeedback(source)
            )
        }
    }
}

/** Crown travel per volume step: about a notch on a Galaxy Watch bezel or a Pixel Watch crown. */
internal const val CROWN_PX_PER_STEP = 40f

/** The volume arc's shape, shared by the volume screen and the crown's arc on the player: open at the bottom. */
internal const val VOLUME_START = 135f
internal const val VOLUME_SWEEP = 270f

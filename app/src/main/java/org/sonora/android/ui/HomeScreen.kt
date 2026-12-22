package org.sonora.android.ui

import org.sonora.android.ui.theme.pressScale
import org.sonora.android.ui.theme.staggeredEnter
import org.sonora.android.ui.theme.rememberStaggerClockOnce
import org.sonora.android.ui.theme.motionItem
import org.sonora.android.ui.theme.enterOnce
import org.sonora.android.ui.theme.MotionTokens
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import org.sonora.android.api.HomeFeed
import org.sonora.android.api.HomeMood
import org.sonora.android.api.YouTubeAlbum
import org.sonora.android.api.YouTubeArtist
import org.sonora.android.api.YouTubePlaylist
import org.sonora.android.ui.home.HomeMoodChips
import org.sonora.android.ui.home.HomeLargeTitle
import org.sonora.android.ui.home.HomeCompactTitle
import org.sonora.android.ui.home.HomeMadeForYou
import org.sonora.android.ui.home.HomeRecent
import org.sonora.android.ui.home.HomeSectionHeader
import org.sonora.android.ui.home.HomeSongList
import org.sonora.android.ui.home.HomeTopPicks
import org.sonora.android.ui.home.TopPick
import org.sonora.android.api.YouTubeItem
import org.sonora.android.auth.GoogleAccountStore
import org.sonora.android.data.MIX_KIND_ON_REPEAT
import org.sonora.android.data.songKey
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.data.Mix
import org.sonora.android.data.Playlist
import org.sonora.android.data.RankedPlaylist
import org.sonora.android.data.RankedTrack
import org.sonora.android.playback.PlaybackState
import org.sonora.android.playback.dj.DjState
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.components.TrackSourceActions
import org.sonora.android.ui.home.HomeCharts
import org.sonora.android.ui.home.HomeChartsSkeleton
import org.sonora.android.ui.home.HomeDimens
import org.sonora.android.ui.home.HomeDj
import org.sonora.android.ui.home.HomeRailSkeleton
import org.sonora.android.ui.home.HomeShelf
import org.sonora.android.ui.home.HomeShelfSkeleton
import org.sonora.android.ui.home.homeLiquidGlass
import org.sonora.android.ui.home.homeOnColor
import org.sonora.android.ui.home.homeShelfColumns
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.LocalMotionPreferences
import org.sonora.android.ui.theme.SonoraAmoledBlack
import org.sonora.android.ui.theme.SonoraTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    charts: List<Track>,
    recentlyPlayed: List<Track>,
    topTracks: List<RankedTrack> = emptyList(),
    topPlaylists: List<RankedPlaylist> = emptyList(),
    mixes: List<Mix> = emptyList(),
    djState: DjState = DjState(),
    onDjClick: () -> Unit = {},
    playbackState: PlaybackState,
    isFavorite: (String) -> Boolean,
    isDisliked: (String) -> Boolean = { false },
    recommendedTracks: List<Track> = emptyList(),
    isLoadingRecommendations: Boolean = false,
    countryTopTracks: List<org.sonora.android.api.CountryTopTrack> = emptyList(),
    isLoadingCountryTopTracks: Boolean = false,
    countryTrendingTracks: List<Track> = emptyList(),
    isLoadingCountryTrending: Boolean = false,
    homeCountryName: String = "",
    isLoadingCharts: Boolean = false,
    onTrackClick: (Track) -> Unit,
    onPlaylistClick: (Playlist) -> Unit = {},
    onMixClick: (Mix) -> Unit = {},
    onMixSaveToggle: (Mix) -> Unit = {},
    onFavoriteToggle: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit = {},
    onPlayNextTrack: (Track) -> Unit = {},
    onShareTrack: (Track) -> Unit = {},
    onDislikeTrack: (Track) -> Unit = {},
    onAddToPlaylist: (Track) -> Unit = {},
    sourceActions: TrackSourceActions? = null,
    onOpenPlayer: () -> Unit = {},
    onOpenQueue: () -> Unit = {},
    onTogglePlayPause: () -> Unit = {},
    onOpenSearch: () -> Unit = {},
    homeFeed: HomeFeed? = null,
    homeMoods: List<HomeMood> = emptyList(),
    homeMood: HomeMood? = null,
    onSelectMood: (HomeMood?) -> Unit = {},
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    onYouTubeArtistClick: (YouTubeArtist) -> Unit = {},
    onYouTubeAlbumClick: (YouTubeAlbum) -> Unit = {},
    onYouTubePlaylistClick: (YouTubePlaylist) -> Unit = {},
    onOpenAccount: () -> Unit = {},
    onPlayList: (List<Track>, Int) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val motion = LocalMotionPreferences.current
    val context = LocalContext.current
    val accounts by remember(context) { GoogleAccountStore.getInstance(context).state }.collectAsState()
    val currentTrackId = playbackState.currentTrack?.id
    val nothingPlaying = playbackState.currentTrack == null

    // Every song appears once on the page: "Recenti" first, then what is left for "Brani per te".
    val recent = remember(recentlyPlayed) {
        recentlyPlayed.filter { it.durationMs > 0 && !isDisliked(it.id) }.distinctBy { songKey(it) }.take(RECENT_MAX)
    }
    val ytShelves = homeFeed?.shelves.orEmpty()
    val ytCollections = remember(homeFeed) {
        ytShelves.flatMap { shelf ->
            shelf.items.filter { it is YouTubeItem.PlaylistItem || it is YouTubeItem.AlbumItem }
        }.distinctBy { TopPick.YtPick(it).key }
    }
    val onRepeat = mixes.firstOrNull { it.kind == MIX_KIND_ON_REPEAT && it.displayTrackCount > 0 }
    val picks = remember(onRepeat, ytCollections, mixes, homeMood) {
        buildList<TopPick> {
            if (homeMood != null) {
                // A mood fills the carousel with what YouTube Music has for it.
                ytCollections.take(TOP_PICKS_MOOD).forEach { add(TopPick.YtPick(it)) }
            } else {
                onRepeat?.let { add(TopPick.MixPick(it)) }
                ytCollections.take(TOP_PICKS_YT).forEach { add(TopPick.YtPick(it)) }
                if (size < TOP_PICKS_MIN) {
                    mixes.filter { it != onRepeat && it.displayTrackCount > 0 }
                        .take(TOP_PICKS_MIN - size)
                        .forEach { add(TopPick.MixPick(it)) }
                }
            }
        }
    }
    val pickedMixIds = picks.mapNotNull { (it as? TopPick.MixPick)?.mix?.id }.toSet()
    val madeForYou = remember(mixes, pickedMixIds) {
        mixes.filter { it.id !in pickedMixIds && it.displayTrackCount > 0 }
    }
    val songsForYou = remember(recommendedTracks, recent, homeFeed) {
        val seen = recent.map { songKey(it) }.toHashSet()
        val fromTaste = recommendedTracks.filter { it.durationMs > 0 && !isDisliked(it.id) }
        // A new listener has no taste yet: YouTube Music's own song list stands in.
        val source = fromTaste.ifEmpty {
            ytShelves.firstOrNull { it.isSongList }?.items.orEmpty().mapNotNull { (it as? YouTubeItem.Song)?.track }
        }
        source.filter { seen.add(songKey(it)) }.take(SONGS_FOR_YOU_MAX)
    }
    val showCharts = countryTrendingTracks.isNotEmpty() || countryTopTracks.isNotEmpty() ||
        isLoadingCountryTrending || isLoadingCountryTopTracks
    val isLoadingInitial = picks.isEmpty() && recent.isEmpty() && songsForYou.isEmpty() &&
        (isLoadingCharts || isLoadingRecommendations)
    val hasAnyContent = picks.isNotEmpty() || recent.isNotEmpty() || madeForYou.isNotEmpty() ||
        songsForYou.isNotEmpty() || showCharts
    val moodLabel = homeMood?.title

    val monthRecap = org.sonora.android.ui.recap.rememberHomeRecap()
    val listState = rememberLazyListState()
    val reduceMotion = motion.reduceMotion
    val homeStagger = rememberStaggerClockOnce("home")
    val rawCollapse by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / 150f).coerceIn(0f, 1f)
        }
    }
    val collapse = if (motion.reduceMotion) {
        if (rawCollapse > 0.35f) 1f else 0f
    } else {
        rawCollapse
    }

    // The playing-bars badges in Recenti, the song rows and the charts share one clock.
    org.sonora.android.ui.components.ProvideSharedPlayingBarsClock {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = if (SonoraTheme.colors.isLiquidGlass) Color.Transparent else SonoraAmoledBlack
    ) {
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize()
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = 4.dp,
                    bottom = LocalBottomChromeInset.current + 8.dp
                ),
                verticalArrangement = Arrangement.spacedBy(HomeDimens.SectionGap)
            ) {
                // Sections cascade in on the first reveal; later ones fade in and push the rest
                // down smoothly instead of cutting.
                var order = 0
                item(key = "home_title") {
                    HomeLargeTitle(
                        collapse = collapse,
                        avatarUrl = accounts.active?.avatarUrl,
                        onAccountClick = onOpenAccount
                    )
                }

                if (picks.isNotEmpty() || homeMoods.isNotEmpty()) {
                    val index = order++
                    item(key = "home_top_picks") {
                        Column(motionItem(reduceMotion).staggeredEnter(homeStagger, index)) {
                            HomeSectionHeader(title = stringResource(R.string.home_top_picks_title), subtitle = null)
                            if (homeMoods.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                HomeMoodChips(moods = homeMoods, selected = homeMood, onSelect = onSelectMood)
                            }
                            Spacer(modifier = Modifier.height(HomeDimens.HeaderGap))
                            HomeTopPicks(
                                picks = picks,
                                moodLabel = moodLabel,
                                onOpen = { pick ->
                                    when (pick) {
                                        is TopPick.MixPick -> onMixClick(pick.mix)
                                        is TopPick.YtPick -> when (val item = pick.item) {
                                            is YouTubeItem.AlbumItem -> onYouTubeAlbumClick(item.album)
                                            is YouTubeItem.PlaylistItem -> onYouTubePlaylistClick(item.playlist)
                                            is YouTubeItem.ArtistItem -> onYouTubeArtistClick(item.artist)
                                            is YouTubeItem.Song -> onTrackClick(item.track)
                                        }
                                    }
                                }
                            )
                        }
                    }
                } else if (isLoadingInitial) {
                    item(key = "home_top_picks_skeleton") { HomeRailSkeleton(modifier = motionItem(reduceMotion)) }
                }

                if (recent.isNotEmpty()) {
                    val index = order++
                    item(key = "home_recent") {
                        Column(motionItem(reduceMotion).staggeredEnter(homeStagger, index)) {
                            HomeSectionHeader(title = stringResource(R.string.home_recent_title), subtitle = null)
                            Spacer(modifier = Modifier.height(HomeDimens.HeaderGap))
                            HomeRecent(
                                tracks = recent,
                                showResume = nothingPlaying,
                                currentTrackId = currentTrackId,
                                isPlaying = playbackState.isPlaying,
                                onTrackClick = onTrackClick
                            )
                        }
                    }
                }

                if (madeForYou.isNotEmpty()) {
                    val index = order++
                    item(key = "home_made_for_you") {
                        Column(motionItem(reduceMotion).staggeredEnter(homeStagger, index)) {
                            HomeSectionHeader(title = stringResource(R.string.home_made_for_you_title), subtitle = null)
                            Spacer(modifier = Modifier.height(HomeDimens.HeaderGap))
                            HomeMadeForYou(mixes = madeForYou, onMixClick = onMixClick)
                        }
                    }
                }

                // The DJ keeps its wide card: its live line and the stop button need the room.
                val djIndex = order++
                item(key = "home_dj") {
                    Box(motionItem(reduceMotion).staggeredEnter(homeStagger, djIndex)) {
                        HomeDj(state = djState, onClick = onDjClick)
                    }
                }

                if (monthRecap != null) {
                    val index = order++
                    item(key = "home_month") {
                        Box(motionItem(reduceMotion).staggeredEnter(homeStagger, index)) {
                            org.sonora.android.ui.recap.HomeMonthCard(monthRecap, onPlayList = onPlayList)
                        }
                    }
                }

                if (songsForYou.isNotEmpty()) {
                    val index = order++
                    item(key = "home_songs_for_you") {
                        Column(motionItem(reduceMotion).staggeredEnter(homeStagger, index)) {
                            HomeSectionHeader(title = stringResource(R.string.home_songs_for_you_title), subtitle = null)
                            Spacer(modifier = Modifier.height(4.dp))
                            HomeSongList(
                                tracks = songsForYou,
                                currentTrackId = currentTrackId,
                                isPlaying = playbackState.isPlaying,
                                onTrackClick = onTrackClick
                            )
                        }
                    }
                } else if (isLoadingRecommendations) {
                    item(key = "home_songs_skeleton") { HomeChartsSkeleton(modifier = motionItem(reduceMotion)) }
                }

                if (showCharts) {
                    val index = order++
                    item(key = "home_charts") {
                        Box(motionItem(reduceMotion).staggeredEnter(homeStagger, index)) {
                        HomeCharts(
                            countryName = homeCountryName,
                            countryTracks = countryTrendingTracks,
                            europeTracks = countryTopTracks,
                            isLoadingCountry = isLoadingCountryTrending,
                            isLoadingEurope = isLoadingCountryTopTracks,
                            currentTrackId = currentTrackId,
                            isPlaying = playbackState.isPlaying,
                            onTrackClick = onTrackClick
                        )
                        }
                    }
                }

                if (!hasAnyContent && !isLoadingInitial && !isLoadingRecommendations &&
                    !isLoadingCountryTrending && !isLoadingCountryTopTracks
                ) {
                    item(key = "home_empty") {
                        Box(motionItem(reduceMotion)) { HomeEmpty(onOpenSearch = onOpenSearch) }
                    }
                }
            }
            HomeCompactTitle(collapse = collapse, modifier = Modifier.align(Alignment.TopCenter))
        }
    }
    }
}

private const val RECENT_MAX = 12
private const val TOP_PICKS_YT = 3
private const val TOP_PICKS_MIN = 3
private const val TOP_PICKS_MOOD = 10
private const val SONGS_FOR_YOU_MAX = 10

@Composable
private fun HomeEmpty(onOpenSearch: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = HomeDimens.Gutter)
            .homeLiquidGlass(
                androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                scheme.glassTint
            )
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Default.MusicNote,
            contentDescription = null,
            tint = scheme.onBackgroundSecondary,
            modifier = Modifier
                .enterOnce(delayMs = MotionTokens.FOLLOW_DELAY_MS, fromScale = MotionTokens.POP_SCALE)
                .size(30.dp)
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.home_empty_title),
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            ),
            color = scheme.onBackground,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.home_empty_body),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            color = scheme.onBackgroundSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(14.dp))
        Button(
            onClick = onOpenSearch,
            modifier = Modifier
                .heightIn(min = HomeDimens.Target)
                .pressScale(),
            colors = ButtonDefaults.buttonColors(
                containerColor = scheme.accent,
                contentColor = homeOnColor(scheme.accent)
            ),
            shape = CircleShape
        ) {
            Text(
                text = stringResource(R.string.home_empty_action),
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

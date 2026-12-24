package org.sonora.android.ui

import org.sonora.android.ui.theme.pushTransition
import androidx.compose.animation.AnimatedContent
import org.sonora.android.ui.components.SongMenuItems
import org.sonora.android.ui.components.LFlyMenuItem
import org.sonora.android.ui.components.LFlyDropdownMenu
import org.sonora.android.ui.haptics.rememberLFlyHaptics
import org.sonora.android.ui.haptics.Haptic
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import org.sonora.android.R
import org.sonora.android.api.ArtistCredit
import org.sonora.android.api.SpotifyPlaylistImporter
import org.sonora.android.api.Track
import org.sonora.android.api.YouTubePlaylistImporter
import org.sonora.android.data.FollowedArtist
import org.sonora.android.data.Mix
import org.sonora.android.data.MusicRepository
import org.sonora.android.data.Playlist
import org.sonora.android.playback.DownloadProgress
import org.sonora.android.ui.collection.CollectionEmptyState
import org.sonora.android.ui.collection.CollectionHero
import org.sonora.android.ui.collection.CollectionMetrics
import org.sonora.android.ui.collection.CollectionNowPlayingThread
import org.sonora.android.ui.collection.CollectionSectionHeader
import org.sonora.android.ui.collection.CollectionTopBar
import org.sonora.android.ui.collection.CollectionTrackRow
import org.sonora.android.ui.collection.formatCollectionDuration
import org.sonora.android.ui.collection.joinCollectionMeta
import org.sonora.android.ui.components.DownloadMenuEntry
import org.sonora.android.ui.components.ImportDialog
import org.sonora.android.ui.components.PhrasePlaylistSheet
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.components.SourceSwitchMenuItems
import org.sonora.android.ui.components.TrackSourceActions
import org.sonora.android.ui.components.mapQueueReorderByKey
import org.sonora.android.ui.components.stableTrackKeys
import org.sonora.android.ui.home.HomeDimens
import org.sonora.android.ui.home.homeLiquidGlass
import org.sonora.android.ui.player.v2.rememberArtworkGradient
import org.sonora.android.ui.stats.LibraryStatsCard
import org.sonora.android.ui.stats.StatsPage
import org.sonora.android.ui.stats.rememberLifetimeStats
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.LocalMotionPreferences
import org.sonora.android.ui.theme.SonoraAmoledBlack
import org.sonora.android.ui.theme.SonoraBackground
import org.sonora.android.ui.theme.SonoraOpaqueSurfaceCard
import org.sonora.android.ui.theme.SonoraTheme
import org.sonora.android.ui.theme.Spacing
import org.sonora.android.ui.theme.pressScale
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

private const val COLLECTION_TRACKS_BASE_INDEX = 0
private const val UI_PREFS = "lfly_ui"
private const val KEY_LIBRARY_GRID = "library_grid_view"

/** Fixed collections inside the Library. */
private enum class LibraryCollection(val titleRes: Int, val subtitleRes: Int) {
    FAVORITES(R.string.library_favorites_title, R.string.library_favorites_subtitle),
    HISTORY(R.string.library_history_title, R.string.library_history_subtitle),
    DOWNLOADS(R.string.library_downloads_title, R.string.library_downloads_subtitle)
}

private sealed interface LibrarySubPage {
    val key: String

    data class Tracks(val collection: LibraryCollection) : LibrarySubPage {
        override val key get() = collection.name
    }
    data object Artists : LibrarySubPage {
        override val key get() = "ARTISTS"
    }
    data object Stats : LibrarySubPage {
        override val key get() = "STATS"
    }

    companion object {
        fun of(key: String): LibrarySubPage? = when (key) {
            Artists.key -> Artists
            Stats.key -> Stats
            else -> LibraryCollection.entries.firstOrNull { it.name == key }?.let(::Tracks)
        }

        /** The page is found again on the way back from an artist, or when the phone turns, not at the next [visit]. */
        fun saver(visit: Int) = Saver<LibrarySubPage?, String>(
            save = { page -> page?.let { "$visit:${it.key}" } },
            restore = { saved -> saved.takeIf { it.startsWith("$visit:") }?.let { of(it.substringAfter(':')) } },
        )
    }
}

private enum class LibrarySort(val labelRes: Int) {
    RECENT(R.string.library_sort_recent),
    NAME(R.string.library_sort_az),
    MOST_TRACKS(R.string.library_sort_tracks),
}

private sealed interface LibraryShelfItem {
    val key: String
    val name: String
    val trackCount: Int
    val updatedAt: Long
    val playlist: Playlist
    val isMix: Boolean

    data class UserPlaylist(override val playlist: Playlist) : LibraryShelfItem {
        override val key: String get() = "pl_${playlist.id}"
        override val name: String get() = playlist.name
        override val trackCount: Int get() = playlist.trackCount
        override val updatedAt: Long get() = playlist.updatedAt
        override val isMix: Boolean get() = false
    }

    data class SavedMix(val mix: Mix, override val playlist: Playlist) : LibraryShelfItem {
        override val key: String get() = "mix_${mix.id}"
        override val name: String get() = playlist.name
        override val trackCount: Int get() = playlist.trackCount
        override val updatedAt: Long get() = playlist.updatedAt
        override val isMix: Boolean get() = true
    }
}


/**
 * Apple Music / iOS 26 Liquid Glass Library:
 * - Atmospheric ambient glow tinted dynamically from the user's latest music artwork
 * - Floating specular Liquid Glass action capsules & collapsing large title
 * - Snapping Spotlight Carousel with real album-color gradients, fanned artwork stacks & frosted glass docks
 * - Refracting Liquid Glass quick-access pills for instant jumps
 * - Full-bleed album-tinted Liquid Glass gallery cards for Playlists & Mixes (Grid or Glass List)
 * - Searchable root + searchable Favorites / History / Downloads / Artists sub-pages.
 */
@Composable
fun LibraryScreen(
    favorites: List<Track>,
    playlists: List<Playlist>,
    history: List<Track>,
    currentTrackId: String?,
    isPlaying: Boolean,
    isFavorite: (String) -> Boolean,
    /** Each plays the songs given, from the one at the index: a song tapped goes on with those under it. */
    onPlayFavorites: (songs: List<Track>, index: Int) -> Unit,
    onPlayHistory: (songs: List<Track>, index: Int) -> Unit,
    onPlayDownloads: (songs: List<Track>, index: Int) -> Unit,
    onFavoriteToggle: (Track) -> Unit,
    onToggleFavoritesDownload: (() -> Unit)? = null,
    favoritesDownloadProgress: DownloadProgress = DownloadProgress(),
    onCreatePlaylist: (String) -> Unit,
    onAddToQueue: (Track) -> Unit = {},
    onPlayNextTrack: (Track) -> Unit = {},
    onPlaylistClick: (Playlist) -> Unit = {},
    onAddToPlaylist: ((Track) -> Unit)? = null,
    onPlayPlaylist: ((Playlist) -> Unit)? = null,
    spotifyPlaylistImporter: SpotifyPlaylistImporter? = null,
    youTubePlaylistImporter: YouTubePlaylistImporter? = null,
    followedArtists: List<FollowedArtist> = emptyList(),
    onFollowedArtistClick: (FollowedArtist) -> Unit = {},
    onReorderFavorites: ((Int, Int) -> Unit)? = null,
    sourceActions: TrackSourceActions? = null,
    isOnline: Boolean = true,
    downloadedTracks: List<Track> = emptyList(),
    savedMixes: List<Mix> = emptyList(),
    onMixClick: (Mix) -> Unit = {},
    /** The playlist made from a phrase: played from a song, or saved. */
    onPlaySongs: (name: String, songs: List<Track>, index: Int) -> Unit = { _, _, _ -> },
    onSaveSongs: (name: String, songs: List<Track>) -> Unit = { _, _ -> },
    onOpenArtist: (ArtistCredit) -> Unit = {},
    /** The account button: opens Settings, which are no longer a tab of the bar. */
    onOpenAccount: (() -> Unit)? = null,
    /** How many times the Library was asked for in the bar: each opens it on its first page. */
    visit: Int = 0,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scheme = LocalBackgroundScheme.current
    val motion = LocalMotionPreferences.current
    val uiPrefs = remember(context) { context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE) }

    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var newPlaylistName by rememberSaveable { mutableStateOf("") }
    var showImportDialog by rememberSaveable { mutableStateOf(false) }
    var showPhraseSheet by rememberSaveable { mutableStateOf(false) }
    var addMenuOpen by remember { mutableStateOf(false) }
    var subPage by rememberSaveable(stateSaver = LibrarySubPage.saver(visit)) { mutableStateOf<LibrarySubPage?>(null) }
    val arrivedAt = remember { mutableIntStateOf(visit) }
    LaunchedEffect(visit) {
        if (visit != arrivedAt.intValue) subPage = null
        arrivedAt.intValue = visit
    }

    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var sortMode by rememberSaveable { mutableStateOf(LibrarySort.RECENT) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var gridMode by remember { mutableStateOf(uiPrefs.getBoolean(KEY_LIBRARY_GRID, true)) }
    val searchFocus = remember { FocusRequester() }

    val listState = rememberLazyListState()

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

    val visiblePlaylists = remember(playlists) {
        playlists.filterNot { it.id == MusicRepository.PLAYLIST_DOWNLOADED_ID }
    }
    val mixItems = remember(savedMixes) {
        savedMixes.mapNotNull { mix -> mix.asSavedPlaylist()?.let { LibraryShelfItem.SavedMix(mix, it) } }
    }
    val showDownloads = !isOnline || downloadedTracks.isNotEmpty()
    val trimmedQuery = searchQuery.trim()
    val isSearching = trimmedQuery.isNotEmpty()

    val allShelf = remember(visiblePlaylists, mixItems) {
        mixItems + visiblePlaylists.map { LibraryShelfItem.UserPlaylist(it) }
    }

    val shelfItems = remember(allShelf, sortMode, trimmedQuery) {
        val filtered = if (trimmedQuery.isEmpty()) allShelf
        else allShelf.filter { item ->
            item.name.contains(trimmedQuery, ignoreCase = true) ||
                item.playlist.tracks.any { t ->
                    t.title.contains(trimmedQuery, ignoreCase = true) || t.artist.contains(trimmedQuery, ignoreCase = true)
                }
        }
        when (sortMode) {
            LibrarySort.RECENT -> filtered.sortedByDescending { it.updatedAt }
            LibrarySort.NAME -> filtered.sortedBy { it.name.lowercase() }
            LibrarySort.MOST_TRACKS -> filtered.sortedByDescending { it.trackCount }
        }
    }


    val matchingArtists = remember(followedArtists, trimmedQuery) {
        if (trimmedQuery.isEmpty()) emptyList()
        else followedArtists.filter { it.name.contains(trimmedQuery, ignoreCase = true) }
    }

    // Read only by the last items of the list, so a new play never recomposes the whole Library.
    val lifetimeStats = rememberLifetimeStats()
    val hasStats by remember { derivedStateOf { lifetimeStats.value != null } }

    // Soft ambient top glow extracted from the user's most recent song or playlist cover.
    val ambientArtwork = remember(favorites, history, allShelf) {
        favorites.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
            ?: history.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
            ?: allShelf.firstNotNullOfOrNull { item ->
                item.playlist.coverUrl?.takeIf { it.isNotBlank() }
                    ?: item.playlist.tracks.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
            }
    }
    val ambientGradient = rememberArtworkGradient(ambientArtwork, scheme.accent)

    BackHandler(enabled = subPage != null || searchOpen) {
        if (subPage != null) subPage = null
        else {
            searchOpen = false
            searchQuery = ""
        }
    }
    FocusWhenOpened(searchOpen, searchFocus)

    Surface(
        modifier = modifier.fillMaxSize(),
        color = if (SonoraTheme.colors.isLiquidGlass) Color.Transparent else SonoraAmoledBlack
    ) {
        val libraryMotion = LocalMotionPreferences.current
        // Favourites, History, Downloads and Artists are pushed over the Library like any page.
        AnimatedContent(
            targetState = subPage,
            transitionSpec = { pushTransition(back = targetState == null, reduceMotion = libraryMotion.reduceMotion) },
            contentKey = { it?.key },
            label = "librarySubPage",
            modifier = Modifier.fillMaxSize()
        ) { shownPage ->
        when (val open = shownPage) {
            is LibrarySubPage.Tracks -> {
                val collection = open.collection
                val tracks = when (collection) {
                    LibraryCollection.FAVORITES -> favorites
                    LibraryCollection.HISTORY -> history
                    LibraryCollection.DOWNLOADS -> downloadedTracks
                }
                CollectionDetail(
                    collection = collection,
                    tracks = tracks,
                    currentTrackId = currentTrackId,
                    isPlaying = isPlaying,
                    isFavorite = isFavorite,
                    onBack = { subPage = null },
                    onPlay = when (collection) {
                        LibraryCollection.FAVORITES -> onPlayFavorites
                        LibraryCollection.HISTORY -> onPlayHistory
                        LibraryCollection.DOWNLOADS -> onPlayDownloads
                    },
                    onFavoriteToggle = onFavoriteToggle,
                    onAddToQueue = onAddToQueue,
                    onPlayNextTrack = onPlayNextTrack,
                    onAddToPlaylist = onAddToPlaylist,
                    onReorderFavorites = onReorderFavorites,
                    onToggleDownload = if (collection == LibraryCollection.FAVORITES) onToggleFavoritesDownload else null,
                    downloadProgress = favoritesDownloadProgress,
                    sourceActions = sourceActions
                )
            }

            LibrarySubPage.Artists -> {
                FollowedArtistsDetail(
                    artists = followedArtists,
                    onBack = { subPage = null },
                    onArtistClick = onFollowedArtistClick,
                )
            }

            LibrarySubPage.Stats -> {
                StatsPage(
                    lifetime = lifetimeStats,
                    currentTrackId = currentTrackId,
                    onBack = { subPage = null },
                    onPlaySongs = onPlaySongs,
                    onOpenArtist = onOpenArtist,
                )
            }

            null -> {
                val accounts by remember(context) {
                    org.sonora.android.auth.GoogleAccountStore.getInstance(context).state
                }.collectAsState()
                val avatarUrl = accounts.active?.avatarUrl

                Box(modifier = Modifier.fillMaxSize()) {
                    // Subtle atmospheric color wash from the user's own music artwork at the top
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp)
                            .background(
                                Brush.verticalGradient(
                                    0f to ambientGradient.top.copy(alpha = if (scheme.isLight) 0.16f else 0.36f),
                                    0.55f to ambientGradient.bottom.copy(alpha = if (scheme.isLight) 0.06f else 0.14f),
                                    1f to Color.Transparent
                                )
                            )
                    )

                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            top = 4.dp,
                            bottom = LocalBottomChromeInset.current + 24.dp
                        )
                    ) {
                        // 1. iOS 26 Liquid Glass Large Title + Grouped Glass Action Pill
                        item(key = "lg_title") {
                            LiquidGlassLibraryHeader(
                                collapse = collapse,
                                searchOpen = searchOpen,
                                avatarUrl = avatarUrl,
                                addMenuOpen = addMenuOpen,
                                onToggleSearch = {
                                    if (searchOpen) {
                                        searchOpen = false
                                        searchQuery = ""
                                    } else {
                                        searchOpen = true
                                    }
                                },
                                onOpenAddMenu = { addMenuOpen = true },
                                onDismissAddMenu = { addMenuOpen = false },
                                onCreatePlaylist = {
                                    addMenuOpen = false
                                    showCreateDialog = true
                                },
                                onPlaylistFromPhrase = {
                                    addMenuOpen = false
                                    showPhraseSheet = true
                                },
                                onImportPlaylist = {
                                    addMenuOpen = false
                                    showImportDialog = true
                                },
                                onOpenAccount = onOpenAccount,
                            )
                        }

                        // Collapsible Liquid Glass Search Pill
                        item(key = "lg_search") {
                            AnimatedVisibility(
                                visible = searchOpen,
                                enter = expandVertically() + fadeIn(),
                                exit = shrinkVertically() + fadeOut()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = HomeDimens.Gutter, vertical = 10.dp)
                                        .homeLiquidGlass(RoundedCornerShape(20.dp))
                                        .padding(horizontal = 14.dp, vertical = 11.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Search,
                                        contentDescription = null,
                                        tint = scheme.onBackgroundSecondary,
                                        modifier = Modifier.size(19.dp)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Box(Modifier.weight(1f)) {
                                        if (searchQuery.isEmpty()) {
                                            Text(
                                                stringResource(R.string.library_search_hint),
                                                color = scheme.onBackgroundSecondary,
                                                style = MaterialTheme.typography.bodyMedium
                                            )
                                        }
                                        BasicTextField(
                                            value = searchQuery,
                                            onValueChange = { searchQuery = it },
                                            singleLine = true,
                                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onBackground),
                                            cursorBrush = SolidColor(scheme.accent),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .focusRequester(searchFocus)
                                        )
                                    }
                                    if (searchQuery.isNotEmpty()) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = null,
                                            tint = scheme.onBackgroundSecondary,
                                            modifier = Modifier
                                                .size(18.dp)
                                                .clip(CircleShape)
                                                .clickable { searchQuery = "" }
                                        )
                                    }
                                }
                            }
                        }

                        // 2. Apple Music-style category list: tinted symbol, name, count, chevron.
                        //    Plain rows on the page (HIG: no glass in the content layer).
                        if (!isSearching) {
                            item(key = "lib_categories") {
                                Column(modifier = Modifier.padding(top = 6.dp)) {
                                    LibraryCategoryRow(
                                        icon = Icons.Default.Favorite,
                                        tint = Color(0xFFFF375F),
                                                                                label = stringResource(LibraryCollection.FAVORITES.titleRes),
                                        count = favorites.size,
                                        onClick = { subPage = LibrarySubPage.Tracks(LibraryCollection.FAVORITES) },
                                    )
                                    LibraryCategoryRow(
                                        icon = Icons.Default.History,
                                        tint = Color(0xFFFF9500),
                                                                                label = stringResource(LibraryCollection.HISTORY.titleRes),
                                        count = history.size,
                                        onClick = { subPage = LibrarySubPage.Tracks(LibraryCollection.HISTORY) },
                                    )
                                    LibraryCategoryRow(
                                        icon = Icons.Default.Person,
                                        tint = Color(0xFFAF52DE),
                                                                                label = stringResource(R.string.library_filter_artists),
                                        count = followedArtists.size,
                                        onClick = { subPage = LibrarySubPage.Artists },
                                    )
                                    if (showDownloads) {
                                        LibraryCategoryRow(
                                            icon = Icons.Default.DownloadDone,
                                            tint = Color(0xFF34C759),
                                                                                        label = stringResource(LibraryCollection.DOWNLOADS.titleRes),
                                            count = downloadedTracks.size,
                                            onClick = { subPage = LibrarySubPage.Tracks(LibraryCollection.DOWNLOADS) },
                                        )
                                    }
                                    LibraryCategoryRow(
                                        icon = Icons.Default.SwapHoriz,
                                        tint = Color(0xFF0A84FF),
                                                                                label = stringResource(R.string.library_quick_import_title),
                                        count = null,
                                        showDivider = false,
                                        onClick = { showImportDialog = true },
                                    )
                                }
                            }
                        }

                        // 3. Followed artists (or the artists matching the search): round portraits.
                        val railArtists = if (isSearching) matchingArtists else followedArtists
                        if (railArtists.isNotEmpty()) {
                            item(key = "lib_artists_title") {
                                LibrarySectionTitle(
                                    title = stringResource(R.string.library_followed_artists_title),
                                    onClick = if (!isSearching) ({ subPage = LibrarySubPage.Artists }) else null,
                                )
                            }
                            item(key = "lib_artists") {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = HomeDimens.Gutter),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    items(railArtists, key = { it.artistKey }) { artist ->
                                        GlassArtistPortrait(
                                            artist = artist,
                                            onClick = { onFollowedArtistClick(artist) }
                                        )
                                    }
                                }
                            }
                        }

                        // 4. Playlists & mixes title with plain sort / view controls.
                        item(key = "lib_playlists_title") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = HomeDimens.Gutter, end = 8.dp, top = 26.dp, bottom = 8.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.library_your_playlists),
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.2).sp,
                                    color = scheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Box {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .clickable { sortMenuOpen = true }
                                            .padding(horizontal = 10.dp, vertical = 10.dp)
                                    ) {
                                        Text(
                                            text = stringResource(sortMode.labelRes),
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = scheme.onBackgroundSecondary,
                                            maxLines = 1
                                        )
                                        Icon(
                                            Icons.Default.SwapVert,
                                            contentDescription = null,
                                            tint = scheme.onBackgroundSecondary,
                                            modifier = Modifier.padding(start = 3.dp).size(17.dp)
                                        )
                                    }
                                    LFlyDropdownMenu(
                                        expanded = sortMenuOpen,
                                        onDismissRequest = { sortMenuOpen = false }
                                    ) {
                                        LibrarySort.entries.forEach { mode ->
                                            LFlyMenuItem(
                                                text = {
                                                    Text(
                                                        stringResource(mode.labelRes),
                                                        fontWeight = if (mode == sortMode) FontWeight.Bold else FontWeight.Normal,
                                                        color = if (mode == sortMode) scheme.accent else scheme.onBackground
                                                    )
                                                },
                                                trailingIcon = if (mode == sortMode) {
                                                    { Icon(Icons.Default.Check, contentDescription = null, tint = scheme.accent, modifier = Modifier.size(18.dp)) }
                                                } else null,
                                                onClick = {
                                                    sortMode = mode
                                                    sortMenuOpen = false
                                                }
                                            )
                                        }
                                    }
                                }
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            val next = !gridMode
                                            gridMode = next
                                            uiPrefs.edit().putBoolean(KEY_LIBRARY_GRID, next).apply()
                                        }
                                ) {
                                    Icon(
                                        imageVector = if (gridMode) Icons.AutoMirrored.Filled.ViewList else Icons.Default.GridView,
                                        contentDescription = stringResource(if (gridMode) R.string.library_view_list else R.string.library_view_grid),
                                        tint = scheme.onBackgroundSecondary,
                                        modifier = Modifier.size(21.dp)
                                    )
                                }
                            }
                        }

                        // 5. Covers grid (two columns, like Apple Music's Recently Added) or a plain list.
                        if (shelfItems.isEmpty()) {
                            item(key = "lib_empty") {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 32.dp, vertical = 28.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isSearching) Icons.Default.Search else Icons.Default.LibraryMusic,
                                        contentDescription = null,
                                        tint = scheme.onBackgroundTertiary,
                                        modifier = Modifier.size(44.dp)
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    Text(
                                        text = stringResource(if (isSearching) R.string.library_search_empty else R.string.library_no_playlists_title),
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = scheme.onBackground,
                                        textAlign = TextAlign.Center
                                    )
                                    if (!isSearching) {
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            text = stringResource(R.string.library_no_playlists_body),
                                            fontSize = 15.sp,
                                            color = scheme.onBackgroundSecondary,
                                            textAlign = TextAlign.Center
                                        )
                                        Spacer(Modifier.height(18.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .height(44.dp)
                                                    .clip(RoundedCornerShape(50))
                                                    .background(scheme.accent)
                                                    .clickable { showCreateDialog = true }
                                                    .padding(horizontal = 22.dp)
                                            ) {
                                                Text(
                                                    stringResource(R.string.library_create_action),
                                                    color = accentContentColor(),
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 16.sp
                                                )
                                            }
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .height(44.dp)
                                                    .clip(RoundedCornerShape(50))
                                                    .background(scheme.onBackground.copy(alpha = 0.08f))
                                                    .clickable { showImportDialog = true }
                                                    .padding(horizontal = 22.dp)
                                            ) {
                                                Text(
                                                    stringResource(R.string.library_quick_import_title),
                                                    color = scheme.accent,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 16.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else if (gridMode) {
                            val pairs = shelfItems.chunked(2)
                            items(pairs, key = { p -> "lib_g_${p.first().key}" }) { pair ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = HomeDimens.Gutter)
                                        .padding(bottom = 18.dp)
                                        .animateItem()
                                ) {
                                    pair.forEach { entry ->
                                        LibraryPlaylistTile(
                                            item = entry,
                                            onClick = {
                                                when (entry) {
                                                    is LibraryShelfItem.UserPlaylist -> onPlaylistClick(entry.playlist)
                                                    is LibraryShelfItem.SavedMix -> onMixClick(entry.mix)
                                                }
                                            },
                                            onQuickPlay = {
                                                when (entry) {
                                                    is LibraryShelfItem.UserPlaylist -> (onPlayPlaylist ?: onPlaylistClick)(entry.playlist)
                                                    is LibraryShelfItem.SavedMix -> onMixClick(entry.mix)
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        } else {
                            items(shelfItems, key = { it.key }) { entry ->
                                LibraryPlaylistListRow(
                                    item = entry,
                                    showDivider = entry != shelfItems.last(),
                                    onClick = {
                                        when (entry) {
                                            is LibraryShelfItem.UserPlaylist -> onPlaylistClick(entry.playlist)
                                            is LibraryShelfItem.SavedMix -> onMixClick(entry.mix)
                                        }
                                    },
                                    onQuickPlay = {
                                        when (entry) {
                                            is LibraryShelfItem.UserPlaylist -> (onPlayPlaylist ?: onPlaylistClick)(entry.playlist)
                                            is LibraryShelfItem.SavedMix -> onMixClick(entry.mix)
                                        }
                                    },
                                    modifier = Modifier.animateItem()
                                )
                            }
                        }

                        // 6. The songs played most, over all the time LFly has counted.
                        if (!isSearching && hasStats) {
                            item(key = "lib_stats_title") {
                                LibrarySectionTitle(
                                    title = stringResource(R.string.stats_title),
                                    onClick = { subPage = LibrarySubPage.Stats },
                                )
                            }
                            item(key = "lib_stats") {
                                LibraryStatsCard(
                                    lifetime = lifetimeStats,
                                    currentTrackId = currentTrackId,
                                    onOpen = { subPage = LibrarySubPage.Stats },
                                    onPlaySongs = onPlaySongs,
                                )
                            }
                        }
                    }

                    // Floating Liquid Glass Compact Title Pill on Scroll
                    LiquidGlassCompactTitle(
                        collapse = collapse,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            }
        }
        }

        // Create Playlist Dialog
        if (showCreateDialog) {
            AlertDialog(
                onDismissRequest = {
                    showCreateDialog = false
                    newPlaylistName = ""
                },
                containerColor = SonoraOpaqueSurfaceCard,
                title = {
                    Text(
                        text = stringResource(R.string.library_new_playlist_dialog_title),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            color = scheme.onBackground
                        )
                    )
                },
                text = {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        Text(
                            text = stringResource(R.string.library_new_playlist_dialog_message),
                            color = scheme.onBackgroundSecondary,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = newPlaylistName,
                            onValueChange = { newPlaylistName = it },
                            placeholder = { Text(stringResource(R.string.library_new_playlist_placeholder), color = scheme.onBackgroundTertiary) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = scheme.onBackground,
                                unfocusedTextColor = scheme.onBackground,
                                focusedBorderColor = scheme.accent,
                                unfocusedBorderColor = scheme.glassBorder
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            if (newPlaylistName.isNotBlank()) {
                                onCreatePlaylist(newPlaylistName.trim())
                                newPlaylistName = ""
                                showCreateDialog = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = scheme.accent,
                            contentColor = accentContentColor()
                        )
                    ) {
                        Text(stringResource(R.string.library_create_action), fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showCreateDialog = false
                        newPlaylistName = ""
                    }) {
                        Text(stringResource(R.string.library_cancel_action), color = scheme.onBackgroundSecondary)
                    }
                }
            )
        }

        if (showPhraseSheet) {
            PhrasePlaylistSheet(
                onDismiss = { showPhraseSheet = false },
                onPlay = onPlaySongs,
                onSave = onSaveSongs,
            )
        }

        // Unified Import Dialog (Spotify / YouTube Music)
        if (showImportDialog) {
            val repository = MusicRepository.getInstance(context)
            ImportDialog(
                onDismissRequest = { showImportDialog = false },
                spotifyImporter = spotifyPlaylistImporter ?: remember(context) {
                    SpotifyPlaylistImporter(repository = repository)
                },
                youTubeImporter = youTubePlaylistImporter ?: remember(context) {
                    YouTubePlaylistImporter(repository = repository)
                },
                repository = repository,
                onPlayPlaylist = { playlist ->
                    if (onPlayPlaylist != null) onPlayPlaylist(playlist)
                    else onPlaylistClick(playlist)
                }
            )
        }
    }
}

/** Content color that stays readable on top of the dynamic accent. */
@Composable
private fun accentContentColor(): Color {
    val scheme = LocalBackgroundScheme.current
    return if (scheme.isLight) Color.White else Color.Black
}

// ==========================================
// iOS 26 Liquid Glass Header & Action Capsules
// ==========================================

@Composable
private fun LiquidGlassLibraryHeader(
    collapse: Float,
    searchOpen: Boolean,
    avatarUrl: String?,
    addMenuOpen: Boolean,
    onToggleSearch: () -> Unit,
    onOpenAddMenu: () -> Unit,
    onDismissAddMenu: () -> Unit,
    onCreatePlaylist: () -> Unit,
    onPlaylistFromPhrase: () -> Unit,
    onImportPlaylist: () -> Unit,
    onOpenAccount: (() -> Unit)?,
) {
    val scheme = LocalBackgroundScheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = HomeDimens.Gutter, end = HomeDimens.Gutter, top = 12.dp)
            .graphicsLayer {
                alpha = (1f - collapse * 1.15f).coerceIn(0f, 1f)
                translationY = -collapse * 16f
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.nav_library),
            style = MaterialTheme.typography.headlineLarge.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 34.sp,
                lineHeight = 41.sp,
                letterSpacing = (-0.5).sp
            ),
            color = scheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() }
        )

        // iOS 26 grouped Liquid Glass action capsule (Search | Add/Import)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .homeLiquidGlass(RoundedCornerShape(50))
                .padding(horizontal = 4.dp, vertical = 3.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(if (searchOpen) scheme.accent else Color.Transparent)
                    .clickable(role = Role.Button, onClick = onToggleSearch)
            ) {
                Icon(
                    imageVector = if (searchOpen) Icons.Default.Close else Icons.Default.Search,
                    contentDescription = stringResource(R.string.library_search_hint),
                    tint = if (searchOpen) accentContentColor() else scheme.onBackground,
                    modifier = Modifier.size(19.dp)
                )
            }
            Box(
                modifier = Modifier
                    .padding(horizontal = 2.dp)
                    .width(0.7.dp)
                    .height(16.dp)
                    .background(scheme.onBackground.copy(alpha = 0.16f))
            )
            Box {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onOpenAddMenu)
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = stringResource(R.string.library_new_playlist_content_description),
                        tint = scheme.onBackground,
                        modifier = Modifier.size(21.dp)
                    )
                }
                LFlyDropdownMenu(expanded = addMenuOpen, onDismissRequest = onDismissAddMenu) {
                    LFlyMenuItem(
                        text = { Text(stringResource(R.string.library_new_playlist_dialog_title)) },
                        leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                        onClick = onCreatePlaylist
                    )
                    LFlyMenuItem(
                        text = { Text(stringResource(R.string.phrase_playlist_title)) },
                        leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
                        onClick = onPlaylistFromPhrase
                    )
                    LFlyMenuItem(
                        text = { Text(stringResource(R.string.library_import_playlist_content_description)) },
                        leadingIcon = { Icon(Icons.Default.SwapHoriz, contentDescription = null) },
                        onClick = onImportPlaylist
                    )
                }
            }
        }

        if (onOpenAccount != null) {
            Spacer(Modifier.width(10.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .homeLiquidGlass(CircleShape)
                    .clickable(role = Role.Button, onClick = onOpenAccount)
                    .padding(2.dp)
            ) {
                if (!avatarUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = avatarUrl,
                        contentDescription = stringResource(R.string.home_account_content_description),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().clip(CircleShape)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = stringResource(R.string.home_account_content_description),
                        tint = scheme.onBackground,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun LiquidGlassCompactTitle(collapse: Float, modifier: Modifier = Modifier) {
    if (collapse <= 0.05f) return
    val scheme = LocalBackgroundScheme.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = collapse }
            .background(
                Brush.verticalGradient(
                    0f to scheme.gradient.first().copy(alpha = 0.85f),
                    0.75f to scheme.gradient.first().copy(alpha = 0.5f),
                    1f to Color.Transparent
                )
            )
            .statusBarsPadding()
            .padding(top = 6.dp, bottom = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .homeLiquidGlass(RoundedCornerShape(50))
                .padding(horizontal = 20.dp, vertical = 7.dp)
        ) {
            Text(
                text = stringResource(R.string.nav_library),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
                color = scheme.onBackground
            )
        }
    }
}


// ==========================================
// Snapping Album-Tinted Liquid Glass Spotlight Carousel
// ==========================================





// ==========================================
// Full-Bleed Album-Tinted Liquid Glass Artwork Cards & Glass Rows
// ==========================================



@Composable
private fun GlassArtistPortrait(
    artist: FollowedArtist,
    onClick: () -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    val interaction = remember { MutableInteractionSource() }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(88.dp)
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(84.dp)
                .clip(CircleShape)
                .background(scheme.onBackground.copy(alpha = 0.08f))
        ) {
            if (!artist.coverUrl.isNullOrBlank()) {
                AsyncImage(
                    model = artist.coverUrl,
                    contentDescription = artist.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(CircleShape)
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Person,
                    contentDescription = null,
                    tint = scheme.onBackgroundSecondary,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = artist.name,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp
            ),
            color = scheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

// ==========================================
// Followed Artists Sub-Page
// ==========================================

@Composable
private fun FollowedArtistsDetail(
    artists: List<FollowedArtist>,
    onBack: () -> Unit,
    onArtistClick: (FollowedArtist) -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    val listState = rememberLazyListState()
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    fun closeSearch() {
        searching = false
        query = ""
    }
    BackHandler(enabled = searching) { closeSearch() }
    val shown = remember(artists, query) {
        val q = query.trim()
        if (q.isEmpty()) artists.sortedBy { it.name.lowercase() }
        else artists.filter { it.name.contains(q, ignoreCase = true) }.sortedBy { it.name.lowercase() }
    }
    FocusWhenOpened(searching, focus)

    Column(modifier = Modifier.fillMaxSize()) {
        CollectionTopBar(
            title = stringResource(R.string.library_followed_artists_title),
            collapsed = true,
            onBack = { if (searching) closeSearch() else onBack() },
        ) {
            IconButton(
                onClick = { if (searching) closeSearch() else searching = true },
                modifier = Modifier.size(CollectionMetrics.ActionSize)
            ) {
                Icon(
                    imageVector = if (searching) Icons.Default.Close else Icons.Default.Search,
                    contentDescription = stringResource(R.string.library_search_hint),
                    tint = scheme.onBackground
                )
            }
        }
        AnimatedVisibility(
            visible = searching,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = HomeDimens.Gutter, vertical = 6.dp)
                    .homeLiquidGlass(RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Icon(Icons.Default.Search, contentDescription = null, tint = scheme.onBackgroundSecondary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(stringResource(R.string.profile_search_artists), color = scheme.onBackgroundSecondary)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onBackground),
                        cursorBrush = SolidColor(scheme.accent),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus)
                    )
                }
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(top = 8.dp, bottom = LocalBottomChromeInset.current + Spacing.xl)
        ) {
            itemsIndexed(shown, key = { _, a -> a.artistKey }) { idx, artist ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onArtistClick(artist) }
                            .padding(horizontal = HomeDimens.Gutter, vertical = 10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .homeLiquidGlass(CircleShape)
                                .padding(2.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (!artist.coverUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = artist.coverUrl,
                                    contentDescription = artist.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize().clip(CircleShape)
                                )
                            } else {
                                Icon(Icons.Default.Person, contentDescription = null, tint = scheme.onBackgroundSecondary)
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Text(
                            text = artist.name,
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium, fontSize = 16.sp),
                            color = scheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = scheme.onBackgroundTertiary.copy(alpha = 0.65f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    if (idx < shown.lastIndex) {
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = scheme.onBackground.copy(alpha = 0.1f),
                            modifier = Modifier.padding(start = HomeDimens.Gutter + 66.dp, end = HomeDimens.Gutter)
                        )
                    }
                }
            }

            if (shown.isEmpty()) {
                item(key = "artists_empty", contentType = "empty") {
                    val searching = query.trim().isNotEmpty()
                    CollectionEmptyState(
                        icon = if (searching) Icons.Default.Search else Icons.Default.Person,
                        title = stringResource(
                            if (searching) R.string.library_search_empty else R.string.library_artists_empty_title
                        ),
                        message = if (searching) "" else stringResource(R.string.library_artists_empty_body),
                    )
                }
            }
        }
    }
}

// ==========================================
// Collection covers (used in CollectionDetail Hero)
// ==========================================

@Composable
private fun LikedSongsCover(modifier: Modifier = Modifier, iconSize: Int = 26) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFFFF375F), Color(0xFF9C27B0))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.Favorite,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(iconSize.dp)
        )
    }
}

@Composable
private fun DownloadsCover(modifier: Modifier = Modifier, iconSize: Int = 26) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF2ED573), Color(0xFF1E90FF))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.DownloadDone,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(iconSize.dp)
        )
    }
}

@Composable
private fun HistoryCover(modifier: Modifier = Modifier, iconSize: Int = 26) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFFFF9F43), Color(0xFFFF4757))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.History,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(iconSize.dp)
        )
    }
}

// ==========================================
// Shared collection detail (favorites / history / downloads) + In-Collection Search
// ==========================================

/** Puts the cursor in a search field that opens; a page that comes back with its search open keeps the keyboard down. */
@Composable
private fun FocusWhenOpened(open: Boolean, field: FocusRequester) {
    val wasOpen = remember { booleanArrayOf(open) }
    LaunchedEffect(open) {
        if (open && !wasOpen[0]) runCatching { field.requestFocus() }
        wasOpen[0] = open
    }
}

@Composable
private fun CollectionDetail(
    collection: LibraryCollection,
    tracks: List<Track>,
    currentTrackId: String?,
    isPlaying: Boolean,
    isFavorite: (String) -> Boolean,
    onBack: () -> Unit,
    onPlay: (songs: List<Track>, index: Int) -> Unit,
    onFavoriteToggle: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onPlayNextTrack: (Track) -> Unit = {},
    onAddToPlaylist: ((Track) -> Unit)?,
    onReorderFavorites: ((Int, Int) -> Unit)? = null,
    onToggleDownload: (() -> Unit)? = null,
    downloadProgress: DownloadProgress = DownloadProgress(),
    sourceActions: TrackSourceActions? = null,
) {
    val scheme = LocalBackgroundScheme.current
    val motion = LocalMotionPreferences.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val coverUrl = tracks.firstOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl
    var detailSearchOpen by rememberSaveable(collection) { mutableStateOf(false) }
    var detailQuery by rememberSaveable(collection) { mutableStateOf("") }
    val detailFocus = remember { FocusRequester() }
    fun closeSearch() {
        detailSearchOpen = false
        detailQuery = ""
    }
    BackHandler(enabled = detailSearchOpen) { closeSearch() }
    val trimmedDetailQuery = detailQuery.trim()
    val shownTracks = remember(tracks, trimmedDetailQuery) {
        if (trimmedDetailQuery.isEmpty()) tracks
        else tracks.filter { t ->
            t.title.contains(trimmedDetailQuery, ignoreCase = true) ||
                t.artist.contains(trimmedDetailQuery, ignoreCase = true) ||
                t.album?.contains(trimmedDetailQuery, ignoreCase = true) == true
        }
    }

    val canReorder = collection == LibraryCollection.FAVORITES &&
        onReorderFavorites != null && tracks.size > 1 && trimmedDetailQuery.isEmpty()
    var isReorderMode by remember { mutableStateOf(false) }

    LaunchedEffect(collection) { isReorderMode = false }
    LaunchedEffect(canReorder) { if (!canReorder) isReorderMode = false }
    FocusWhenOpened(detailSearchOpen, detailFocus)

    val trackKeys = remember(shownTracks) { stableTrackKeys(shownTracks) }
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        val mapped = mapQueueReorderByKey(trackKeys, from.key, to.key, COLLECTION_TRACKS_BASE_INDEX)
        if (mapped != null) onReorderFavorites?.invoke(mapped.first, mapped.second)
    }
    val collapsed by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 120
        }
    }
    val currentIndex = remember(shownTracks, currentTrackId) {
        shownTracks.indexOfFirst { it.id == currentTrackId }
    }
    val hasCurrent = currentIndex >= 0
    val firstTrackItem = (if (trimmedDetailQuery.isEmpty()) 2 else 1) + if (hasCurrent) 1 else 0

    SonoraBackground(
        modifier = Modifier.fillMaxSize(),
        coverUrl = coverUrl,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            CollectionTopBar(
                title = stringResource(collection.titleRes),
                collapsed = collapsed || isReorderMode || detailSearchOpen,
                onBack = { if (detailSearchOpen) closeSearch() else onBack() },
            ) {
                if (tracks.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            if (detailSearchOpen) {
                                closeSearch()
                            } else {
                                isReorderMode = false
                                detailSearchOpen = true
                            }
                        },
                        modifier = Modifier.size(CollectionMetrics.ActionSize),
                    ) {
                        Icon(
                            imageVector = if (detailSearchOpen) Icons.Default.Close else Icons.Default.Search,
                            contentDescription = stringResource(R.string.library_collection_search_hint),
                            tint = scheme.onBackground,
                        )
                    }
                }
                if (canReorder) {
                    IconButton(
                        onClick = { isReorderMode = !isReorderMode },
                        modifier = Modifier.size(CollectionMetrics.ActionSize),
                    ) {
                        Icon(
                            imageVector = if (isReorderMode) Icons.Default.Check else Icons.Default.SwapVert,
                            contentDescription = stringResource(
                                if (isReorderMode) R.string.library_reorder_finish_content_description
                                else R.string.library_reorder_content_description
                            ),
                            tint = scheme.onBackground,
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = detailSearchOpen,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = HomeDimens.Gutter, vertical = 6.dp)
                        .homeLiquidGlass(RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Default.Search, contentDescription = null, tint = scheme.onBackgroundSecondary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) {
                        if (detailQuery.isEmpty()) {
                            Text(
                                stringResource(R.string.library_collection_search_hint),
                                color = scheme.onBackgroundSecondary,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        BasicTextField(
                            value = detailQuery,
                            onValueChange = { detailQuery = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onBackground),
                            cursorBrush = SolidColor(scheme.accent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(detailFocus)
                        )
                    }
                    if (detailQuery.isNotEmpty()) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = null,
                            tint = scheme.onBackgroundSecondary,
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .clickable { detailQuery = "" }
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                state = listState,
                contentPadding = PaddingValues(bottom = LocalBottomChromeInset.current + Spacing.xl),
            ) {
                if (trimmedDetailQuery.isEmpty()) {
                    item(key = "hero", contentType = "hero") {
                        CollectionHero(
                            title = stringResource(collection.titleRes),
                            subtitle = stringResource(collection.subtitleRes),
                            metadata = collectionMetadata(tracks),
                            hasTracks = tracks.isNotEmpty(),
                            onPlay = { onPlay(tracks, 0) },
                            onShuffle = { onPlay(tracks.shuffled(), 0) },
                            downloadProgress = if (collection == LibraryCollection.FAVORITES) downloadProgress else null,
                            onToggleDownload = onToggleDownload,
                            modifier = Modifier.padding(horizontal = Spacing.gutter, vertical = Spacing.sm),
                            artwork = {
                                when (collection) {
                                    LibraryCollection.FAVORITES -> LikedSongsCover(iconSize = 84)
                                    LibraryCollection.HISTORY -> HistoryCover(iconSize = 84)
                                    LibraryCollection.DOWNLOADS -> DownloadsCover(iconSize = 84)
                                }
                            },
                        )
                    }
                }

                if (shownTracks.isEmpty()) {
                    item(key = "empty", contentType = "empty") {
                        CollectionEmptyState(
                            icon = if (trimmedDetailQuery.isNotEmpty()) Icons.Default.Search else when (collection) {
                                LibraryCollection.FAVORITES -> Icons.Default.Favorite
                                LibraryCollection.HISTORY -> Icons.Default.History
                                LibraryCollection.DOWNLOADS -> Icons.Default.DownloadDone
                            },
                            title = stringResource(
                                if (trimmedDetailQuery.isNotEmpty()) R.string.library_search_empty
                                else when (collection) {
                                    LibraryCollection.FAVORITES -> R.string.library_no_favorites_title
                                    LibraryCollection.HISTORY -> R.string.library_no_history_title
                                    LibraryCollection.DOWNLOADS -> R.string.library_no_downloads_title
                                }
                            ),
                            message = if (trimmedDetailQuery.isNotEmpty()) "" else stringResource(
                                when (collection) {
                                    LibraryCollection.FAVORITES -> R.string.library_no_favorites_body
                                    LibraryCollection.HISTORY -> R.string.library_no_history_body
                                    LibraryCollection.DOWNLOADS -> R.string.library_no_downloads_body
                                }
                            ),
                        )
                    }
                } else {
                    item(key = "tracklist-header", contentType = "header") {
                        CollectionSectionHeader(
                            title = stringResource(R.string.library_tracks_count, shownTracks.size),
                            detail = formatCollectionDuration(shownTracks.sumOf { it.durationMs }),
                        )
                    }

                    if (hasCurrent) {
                        item(key = "now-playing", contentType = "now-playing") {
                            val currentTrack = shownTracks.getOrNull(currentIndex)
                            if (currentTrack != null) {
                                CollectionNowPlayingThread(
                                    title = currentTrack.title,
                                    isPlaying = isPlaying,
                                    onClick = {
                                        scope.launch {
                                            val target = firstTrackItem + currentIndex
                                            if (motion.reduceMotion) listState.scrollToItem(target)
                                            else listState.animateScrollToItem(target)
                                        }
                                    },
                                )
                            }
                        }
                    }

                    itemsIndexed(
                        items = shownTracks,
                        key = { index, _ -> trackKeys.getOrElse(index) { "track_$index" } },
                        contentType = { _, _ -> "track" },
                    ) { index, track ->
                        val rowKey = trackKeys.getOrElse(index) { "track_$index" }
                        val reorderEnabled = isReorderMode && canReorder
                        val isCurrent = track.id == currentTrackId

                        ReorderableItem(
                            state = reorderState,
                            key = rowKey,
                            enabled = reorderEnabled,
                        ) { isDragging ->
                            CollectionTrackRow(
                                track = track,
                                trackNumber = null,
                                showArtwork = true,
                                showArtist = true,
                                isCurrent = isCurrent,
                                isPlaying = isCurrent && isPlaying,
                                isFavorite = if (collection == LibraryCollection.FAVORITES) true else isFavorite(track.id),
                                onPlay = {
                                    if (!isReorderMode) onPlay(shownTracks, index)
                                },
                                onFavoriteClick = { onFavoriteToggle(track) },
                                fallbackCoverUrl = coverUrl,
                                reorderMode = reorderEnabled,
                                isDragging = isDragging,
                                dragHandleModifier = if (reorderEnabled) {
                                    Modifier.longPressDraggableHandle()
                                } else {
                                    Modifier
                                },
                                menuContent = { dismiss ->
                                    SongMenuItems(
                                        track = track,
                                        dismiss = dismiss,
                                        onPlayNext = onPlayNextTrack,
                                        onAddToQueue = onAddToQueue,
                                        onAddToPlaylist = onAddToPlaylist,
                                        sourceActions = sourceActions,
                                        isFavorite = if (collection == LibraryCollection.FAVORITES) true else isFavorite(track.id),
                                        onFavoriteToggle = onFavoriteToggle,
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun collectionMetadata(tracks: List<Track>): String? = joinCollectionMeta(
    pluralStringResource(R.plurals.collection_track_count, tracks.size, tracks.size),
    formatCollectionDuration(tracks.sumOf { it.durationMs }),
)


// ==========================================
// Apple Music-style library building blocks
// ==========================================

/** One row of the category list: tinted symbol, name, optional count and a chevron. */
@Composable
private fun LibraryCategoryRow(
    icon: ImageVector,
    tint: Color,
    label: String,
    count: Int?,
    onClick: () -> Unit,
    showDivider: Boolean = true,
) {
    val scheme = LocalBackgroundScheme.current
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .clickable(onClick = onClick)
                .padding(horizontal = HomeDimens.Gutter)
        ) {
            // A white glyph on its own colour square reads on any canvas, including the
            // dynamic cover backgrounds where the accent can match the page.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(tint)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(19.dp)
                )
            }
            Spacer(Modifier.width(14.dp))
            Text(
                text = label,
                fontSize = 20.sp,
                color = scheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (count != null && count > 0) {
                Text(
                    text = count.toString(),
                    fontSize = 16.sp,
                    color = scheme.onBackgroundSecondary,
                    modifier = Modifier.padding(end = 6.dp)
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = scheme.onBackgroundTertiary,
                modifier = Modifier.size(22.dp)
            )
        }
        if (showDivider) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = scheme.onBackground.copy(alpha = 0.12f),
                modifier = Modifier.padding(start = HomeDimens.Gutter + 46.dp)
            )
        }
    }
}

/** Section title, "Title ›" when it opens a full page. */
@Composable
private fun LibrarySectionTitle(title: String, onClick: (() -> Unit)? = null) {
    val scheme = LocalBackgroundScheme.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(start = HomeDimens.Gutter, end = HomeDimens.Gutter, top = 26.dp, bottom = 12.dp)
            .then(
                if (onClick != null) Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick)
                else Modifier
            )
    ) {
        Text(
            text = title,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.2).sp,
            color = scheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (onClick != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = scheme.onBackgroundTertiary,
                modifier = Modifier.size(26.dp)
            )
        }
    }
}

/** Grid cell: plain square cover, then name and track count. Long press plays it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryPlaylistTile(
    item: LibraryShelfItem,
    onClick: () -> Unit,
    onQuickPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = LocalBackgroundScheme.current
    val haptics = rememberLFlyHaptics()
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .pressScale(interaction)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = {
                    haptics.play(Haptic.LongPress)
                    onQuickPlay()
                }
            )
    ) {
        PlaylistCoverMosaic(
            playlist = item.playlist,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(12.dp))
                .border(0.5.dp, scheme.onBackground.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = item.name,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = scheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = pluralStringResource(
                if (item.isMix) R.plurals.library_mix_track_count else R.plurals.library_playlist_track_count,
                item.trackCount,
                item.trackCount
            ),
            fontSize = 13.sp,
            color = scheme.onBackgroundSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** List row: cover, name, track count, chevron; a hairline under it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryPlaylistListRow(
    item: LibraryShelfItem,
    showDivider: Boolean,
    onClick: () -> Unit,
    onQuickPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = LocalBackgroundScheme.current
    val haptics = rememberLFlyHaptics()
    Column(modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = {
                        haptics.play(Haptic.LongPress)
                        onQuickPlay()
                    }
                )
                .padding(horizontal = HomeDimens.Gutter, vertical = 8.dp)
        ) {
            PlaylistCoverMosaic(
                playlist = item.playlist,
                modifier = Modifier
                    .size(60.dp)
                    .clip(RoundedCornerShape(8.dp))
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    fontSize = 17.sp,
                    color = scheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = pluralStringResource(
                        if (item.isMix) R.plurals.library_mix_track_count else R.plurals.library_playlist_track_count,
                        item.trackCount,
                        item.trackCount
                    ),
                    fontSize = 14.sp,
                    color = scheme.onBackgroundSecondary,
                    maxLines = 1
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = scheme.onBackgroundTertiary,
                modifier = Modifier.size(22.dp)
            )
        }
        if (showDivider) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = scheme.onBackground.copy(alpha = 0.12f),
                modifier = Modifier.padding(start = HomeDimens.Gutter + 74.dp)
            )
        }
    }
}

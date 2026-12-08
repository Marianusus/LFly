package org.sonora.android.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.components.SourceSwitchMenuItems
import org.sonora.android.ui.components.TrackSourceActions
import org.sonora.android.ui.components.mapQueueReorderByKey
import org.sonora.android.ui.components.stableTrackKeys
import org.sonora.android.ui.home.HomeDimens
import org.sonora.android.ui.home.homeLiquidGlass
import org.sonora.android.ui.player.v2.rememberArtworkGradient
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
    data class Tracks(val collection: LibraryCollection) : LibrarySubPage
    data object Artists : LibrarySubPage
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

private sealed interface SpotlightEntry {
    val key: String

    data class Favorites(val tracks: List<Track>) : SpotlightEntry {
        override val key: String get() = "spot_favorites"
    }

    data class History(val tracks: List<Track>) : SpotlightEntry {
        override val key: String get() = "spot_history"
    }

    data class Downloads(val tracks: List<Track>) : SpotlightEntry {
        override val key: String get() = "spot_downloads"
    }

    data class FeaturedShelf(val item: LibraryShelfItem) : SpotlightEntry {
        override val key: String get() = "spot_${item.key}"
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
    onTrackClick: (Track) -> Unit,
    onFavoriteToggle: (Track) -> Unit,
    onPlayAllFavorites: () -> Unit,
    onShuffleFavorites: () -> Unit,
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
    onPlayAllHistory: (() -> Unit)? = null,
    onShuffleHistory: (() -> Unit)? = null,
    onReorderFavorites: ((Int, Int) -> Unit)? = null,
    onPlayDownloads: ((List<Track>) -> Unit)? = null,
    onShuffleDownloads: ((List<Track>) -> Unit)? = null,
    sourceActions: TrackSourceActions? = null,
    isOnline: Boolean = true,
    downloadedTracks: List<Track> = emptyList(),
    savedMixes: List<Mix> = emptyList(),
    onMixClick: (Mix) -> Unit = {},
    /** The account button: opens Settings, which are no longer a tab of the bar. */
    onOpenAccount: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scheme = LocalBackgroundScheme.current
    val motion = LocalMotionPreferences.current
    val uiPrefs = remember(context) { context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE) }

    var showCreateDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var showImportDialog by remember { mutableStateOf(false) }
    var addMenuOpen by remember { mutableStateOf(false) }
    var subPage by remember { mutableStateOf<LibrarySubPage?>(null) }

    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var sortMode by rememberSaveable { mutableStateOf(LibrarySort.RECENT) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var gridMode by remember { mutableStateOf(uiPrefs.getBoolean(KEY_LIBRARY_GRID, true)) }
    val searchFocus = remember { FocusRequester() }

    val listState = rememberLazyListState()
    val detailState = rememberLazyListState()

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

    val spotlightEntries = remember(favorites, history, downloadedTracks, showDownloads, allShelf) {
        buildList<SpotlightEntry> {
            add(SpotlightEntry.Favorites(favorites))
            if (history.isNotEmpty()) add(SpotlightEntry.History(history))
            if (showDownloads) add(SpotlightEntry.Downloads(downloadedTracks))
            allShelf
                .sortedByDescending { it.updatedAt }
                .filter { it.trackCount > 0 }
                .take(2)
                .forEach { add(SpotlightEntry.FeaturedShelf(it)) }
        }
    }

    val matchingArtists = remember(followedArtists, trimmedQuery) {
        if (trimmedQuery.isEmpty()) emptyList()
        else followedArtists.filter { it.name.contains(trimmedQuery, ignoreCase = true) }
    }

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
    LaunchedEffect(subPage) {
        if (subPage != null) detailState.scrollToItem(0)
    }
    LaunchedEffect(searchOpen) {
        if (searchOpen) runCatching { searchFocus.requestFocus() }
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = if (SonoraTheme.colors.isLiquidGlass) Color.Transparent else SonoraAmoledBlack
    ) {
        when (val open = subPage) {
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
                    listState = detailState,
                    onBack = { subPage = null },
                    onTrackClick = onTrackClick,
                    onFavoriteToggle = onFavoriteToggle,
                    onPlayAll = {
                        when (collection) {
                            LibraryCollection.FAVORITES -> onPlayAllFavorites()
                            LibraryCollection.HISTORY -> onPlayAllHistory?.invoke() ?: tracks.firstOrNull()?.let(onTrackClick)
                            LibraryCollection.DOWNLOADS -> onPlayDownloads?.invoke(tracks)
                                ?: tracks.firstOrNull()?.let(onTrackClick)
                        }
                    },
                    onShuffle = {
                        when (collection) {
                            LibraryCollection.FAVORITES -> onShuffleFavorites()
                            LibraryCollection.HISTORY -> onShuffleHistory?.invoke() ?: tracks.shuffled().firstOrNull()?.let(onTrackClick)
                            LibraryCollection.DOWNLOADS -> onShuffleDownloads?.invoke(tracks)
                                ?: tracks.shuffled().firstOrNull()?.let(onTrackClick)
                        }
                    },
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
                                        .homeLiquidGlass(RoundedCornerShape(18.dp))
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

                        // 2. Refracting Liquid Glass Quick-Jump Pills (Favorites / History / Artists / Offline / Import)
                        if (!isSearching) {
                            item(key = "lg_quick_pills") {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = HomeDimens.Gutter),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(top = 10.dp, bottom = 14.dp)
                                ) {
                                    item(key = "pill_fav") {
                                        GlassActionPill(
                                            icon = Icons.Default.Favorite,
                                            iconTint = Color(0xFFFF4D6D),
                                            label = stringResource(LibraryCollection.FAVORITES.titleRes),
                                            badge = favorites.size.takeIf { it > 0 }?.toString(),
                                            onClick = { subPage = LibrarySubPage.Tracks(LibraryCollection.FAVORITES) }
                                        )
                                    }
                                    item(key = "pill_hist") {
                                        GlassActionPill(
                                            icon = Icons.Default.History,
                                            iconTint = Color(0xFFFF9F43),
                                            label = stringResource(LibraryCollection.HISTORY.titleRes),
                                            badge = history.size.takeIf { it > 0 }?.toString(),
                                            onClick = { subPage = LibrarySubPage.Tracks(LibraryCollection.HISTORY) }
                                        )
                                    }
                                    if (followedArtists.isNotEmpty()) {
                                        item(key = "pill_artists") {
                                            GlassActionPill(
                                                icon = Icons.Default.Person,
                                                iconTint = Color(0xFFA66BFF),
                                                label = stringResource(R.string.library_filter_artists),
                                                badge = followedArtists.size.toString(),
                                                onClick = { subPage = LibrarySubPage.Artists }
                                            )
                                        }
                                    }
                                    if (showDownloads) {
                                        item(key = "pill_offline") {
                                            GlassActionPill(
                                                icon = Icons.Default.DownloadDone,
                                                iconTint = Color(0xFF34C759),
                                                label = stringResource(LibraryCollection.DOWNLOADS.titleRes),
                                                badge = downloadedTracks.size.takeIf { it > 0 }?.toString(),
                                                onClick = { subPage = LibrarySubPage.Tracks(LibraryCollection.DOWNLOADS) }
                                            )
                                        }
                                    }
                                    item(key = "pill_import") {
                                        GlassActionPill(
                                            icon = Icons.Default.SwapHoriz,
                                            iconTint = scheme.accent,
                                            label = stringResource(R.string.library_quick_import_title),
                                            badge = null,
                                            onClick = { showImportDialog = true }
                                        )
                                    }
                                }
                            }

                            // 3. Snapping Album-Tinted Liquid Glass Spotlight Carousel
                            item(key = "lg_spotlight") {
                                SpotlightCarousel(
                                    entries = spotlightEntries,
                                    onOpenCollection = { subPage = LibrarySubPage.Tracks(it) },
                                    onPlayFavorites = onPlayAllFavorites,
                                    onShuffleFavorites = onShuffleFavorites,
                                    onPlayHistory = {
                                        onPlayAllHistory?.invoke() ?: history.firstOrNull()?.let(onTrackClick)
                                    },
                                    onPlayDownloads = {
                                        onPlayDownloads?.invoke(downloadedTracks) ?: downloadedTracks.firstOrNull()?.let(onTrackClick)
                                    },
                                    onOpenShelf = { entry ->
                                        when (entry) {
                                            is LibraryShelfItem.UserPlaylist -> onPlaylistClick(entry.playlist)
                                            is LibraryShelfItem.SavedMix -> onMixClick(entry.mix)
                                        }
                                    },
                                    onPlayShelf = { entry ->
                                        when (entry) {
                                            is LibraryShelfItem.UserPlaylist -> (onPlayPlaylist ?: onPlaylistClick)(entry.playlist)
                                            is LibraryShelfItem.SavedMix -> onMixClick(entry.mix)
                                        }
                                    }
                                )
                            }
                        }

                        // 4. Followed Artists Glass Portraits Rail (or Search Hits)
                        val railArtists = if (isSearching) matchingArtists else followedArtists
                        if (railArtists.isNotEmpty()) {
                            item(key = "lg_artists_section") {
                                Column(modifier = Modifier.padding(top = 26.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = HomeDimens.Gutter)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.library_followed_artists_title),
                                            style = MaterialTheme.typography.titleLarge.copy(
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 21.sp,
                                                letterSpacing = (-0.3).sp
                                            ),
                                            color = scheme.onBackground,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (!isSearching && followedArtists.size > 4) {
                                            Text(
                                                text = stringResource(R.string.library_see_all),
                                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                                color = scheme.accent,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(50))
                                                    .clickable { subPage = LibrarySubPage.Artists }
                                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(12.dp))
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
                        }

                        // 5. Playlists & Mixes Header + Floating Glass Sort & View Controls
                        item(key = "lg_playlists_header") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = HomeDimens.Gutter,
                                        end = HomeDimens.Gutter,
                                        top = 28.dp,
                                        bottom = 14.dp
                                    )
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.library_your_playlists),
                                        style = MaterialTheme.typography.titleLarge.copy(
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 21.sp,
                                            letterSpacing = (-0.3).sp
                                        ),
                                        color = scheme.onBackground,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .homeLiquidGlass(RoundedCornerShape(50))
                                                .clickable { sortMenuOpen = true }
                                                .padding(horizontal = 12.dp, vertical = 7.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.SwapVert,
                                                contentDescription = null,
                                                tint = scheme.onBackgroundSecondary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(5.dp))
                                            Text(
                                                text = stringResource(sortMode.labelRes),
                                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                                color = scheme.onBackground,
                                                maxLines = 1
                                            )
                                        }
                                        DropdownMenu(
                                            expanded = sortMenuOpen,
                                            onDismissRequest = { sortMenuOpen = false }
                                        ) {
                                            LibrarySort.entries.forEach { mode ->
                                                DropdownMenuItem(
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
                                            .size(34.dp)
                                            .homeLiquidGlass(CircleShape)
                                            .clickable {
                                                val next = !gridMode
                                                gridMode = next
                                                uiPrefs.edit().putBoolean(KEY_LIBRARY_GRID, next).apply()
                                            }
                                    ) {
                                        Icon(
                                            imageVector = if (gridMode) Icons.AutoMirrored.Filled.ViewList else Icons.Default.GridView,
                                            contentDescription = stringResource(if (gridMode) R.string.library_view_list else R.string.library_view_grid),
                                            tint = scheme.onBackground,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // 6. Full-Bleed Album-Tinted Liquid Glass Gallery (or Glass List)
                        if (shelfItems.isEmpty()) {
                            item(key = "lg_empty") {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = HomeDimens.Gutter)
                                        .homeLiquidGlass(RoundedCornerShape(24.dp))
                                        .padding(horizontal = 24.dp, vertical = 28.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isSearching) Icons.Default.Search else Icons.Default.LibraryMusic,
                                        contentDescription = null,
                                        tint = scheme.onBackgroundSecondary,
                                        modifier = Modifier.size(38.dp)
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        text = stringResource(if (isSearching) R.string.library_search_empty else R.string.library_no_playlists_title),
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = scheme.onBackground,
                                        textAlign = TextAlign.Center
                                    )
                                    if (!isSearching) {
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            text = stringResource(R.string.library_no_playlists_body),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = scheme.onBackgroundSecondary,
                                            textAlign = TextAlign.Center
                                        )
                                        Spacer(Modifier.height(14.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(50))
                                                    .background(scheme.accent)
                                                    .clickable { showCreateDialog = true }
                                                    .padding(horizontal = 18.dp, vertical = 9.dp)
                                            ) {
                                                Text(
                                                    stringResource(R.string.library_create_action),
                                                    color = accentContentColor(),
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 13.sp
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .homeLiquidGlass(RoundedCornerShape(50))
                                                    .clickable { showImportDialog = true }
                                                    .padding(horizontal = 18.dp, vertical = 9.dp)
                                            ) {
                                                Text(
                                                    stringResource(R.string.library_quick_import_title),
                                                    color = scheme.onBackground,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 13.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else if (gridMode) {
                            val pairs = shelfItems.chunked(2)
                            items(pairs, key = { p -> "lg_g_${p.first().key}" }) { pair ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = HomeDimens.Gutter)
                                        .padding(bottom = 14.dp)
                                        .animateItem()
                                ) {
                                    pair.forEach { entry ->
                                        LiquidGlassArtworkCard(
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
                                LiquidGlassPlaylistRow(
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
                                    modifier = Modifier
                                        .padding(horizontal = HomeDimens.Gutter)
                                        .padding(bottom = 10.dp)
                                        .animateItem()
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
                    Column {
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
                DropdownMenu(expanded = addMenuOpen, onDismissRequest = onDismissAddMenu) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.library_new_playlist_dialog_title)) },
                        leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                        onClick = onCreatePlaylist
                    )
                    DropdownMenuItem(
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

@Composable
private fun GlassActionPill(
    icon: ImageVector,
    iconTint: Color,
    label: String,
    badge: String?,
    onClick: () -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .pressScale(interaction)
            .homeLiquidGlass(RoundedCornerShape(50))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(start = 12.dp, end = 14.dp, top = 9.dp, bottom = 9.dp)
    ) {
        Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(7.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.sp),
            color = scheme.onBackground,
            maxLines = 1
        )
        if (!badge.isNullOrBlank()) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 11.sp),
                color = scheme.onBackgroundSecondary,
                maxLines = 1
            )
        }
    }
}

// ==========================================
// Snapping Album-Tinted Liquid Glass Spotlight Carousel
// ==========================================

@Composable
private fun SpotlightCarousel(
    entries: List<SpotlightEntry>,
    onOpenCollection: (LibraryCollection) -> Unit,
    onPlayFavorites: () -> Unit,
    onShuffleFavorites: () -> Unit,
    onPlayHistory: () -> Unit,
    onPlayDownloads: () -> Unit,
    onOpenShelf: (LibraryShelfItem) -> Unit,
    onPlayShelf: (LibraryShelfItem) -> Unit,
) {
    val state = rememberLazyListState()
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val cardWidth = (maxWidth - HomeDimens.Gutter * 2) * 0.84f
        LazyRow(
            state = state,
            flingBehavior = rememberSnapFlingBehavior(state),
            contentPadding = PaddingValues(horizontal = HomeDimens.Gutter),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            items(entries, key = { it.key }) { entry ->
                when (entry) {
                    is SpotlightEntry.Favorites -> {
                        val covers = remember(entry.tracks) {
                            entry.tracks.mapNotNull { it.artworkUrl?.takeIf { u -> u.isNotBlank() } }.distinct().take(3)
                        }
                        val meta = listOfNotNull(
                            pluralStringResource(R.plurals.collection_track_count, entry.tracks.size, entry.tracks.size),
                            formatCollectionDuration(entry.tracks.sumOf { it.durationMs })?.takeIf { entry.tracks.isNotEmpty() }
                        ).joinToString(" · ")
                        SpotlightGlassCard(
                            eyebrow = stringResource(R.string.library_spotlight_favorites),
                            title = stringResource(LibraryCollection.FAVORITES.titleRes),
                            subtitle = meta,
                            tintArtworkUrl = covers.firstOrNull(),
                            fallbackAccent = Color(0xFFFF375F),
                            covers = covers,
                            emblem = Icons.Default.Favorite,
                            canPlay = entry.tracks.isNotEmpty(),
                            onClick = { onOpenCollection(LibraryCollection.FAVORITES) },
                            onPlay = onPlayFavorites,
                            onShuffle = if (entry.tracks.size > 1) onShuffleFavorites else null,
                            modifier = Modifier.width(cardWidth)
                        )
                    }

                    is SpotlightEntry.History -> {
                        val covers = remember(entry.tracks) {
                            entry.tracks.mapNotNull { it.artworkUrl?.takeIf { u -> u.isNotBlank() } }.distinct().take(3)
                        }
                        SpotlightGlassCard(
                            eyebrow = stringResource(R.string.library_spotlight_recent),
                            title = stringResource(LibraryCollection.HISTORY.titleRes),
                            subtitle = entry.tracks.firstOrNull()?.let { "${it.title} · ${it.artist}" }
                                ?: pluralStringResource(R.plurals.collection_track_count, entry.tracks.size, entry.tracks.size),
                            tintArtworkUrl = covers.firstOrNull(),
                            fallbackAccent = Color(0xFFFF9F43),
                            covers = covers,
                            emblem = Icons.Default.History,
                            canPlay = entry.tracks.isNotEmpty(),
                            onClick = { onOpenCollection(LibraryCollection.HISTORY) },
                            onPlay = onPlayHistory,
                            onShuffle = null,
                            modifier = Modifier.width(cardWidth)
                        )
                    }

                    is SpotlightEntry.Downloads -> {
                        val covers = remember(entry.tracks) {
                            entry.tracks.mapNotNull { it.artworkUrl?.takeIf { u -> u.isNotBlank() } }.distinct().take(3)
                        }
                        SpotlightGlassCard(
                            eyebrow = stringResource(R.string.library_spotlight_offline),
                            title = stringResource(LibraryCollection.DOWNLOADS.titleRes),
                            subtitle = pluralStringResource(R.plurals.collection_track_count, entry.tracks.size, entry.tracks.size),
                            tintArtworkUrl = covers.firstOrNull(),
                            fallbackAccent = Color(0xFF34C759),
                            covers = covers,
                            emblem = Icons.Default.DownloadDone,
                            canPlay = entry.tracks.isNotEmpty(),
                            onClick = { onOpenCollection(LibraryCollection.DOWNLOADS) },
                            onPlay = onPlayDownloads,
                            onShuffle = null,
                            modifier = Modifier.width(cardWidth)
                        )
                    }

                    is SpotlightEntry.FeaturedShelf -> {
                        val pl = entry.item.playlist
                        val covers = remember(pl) {
                            buildList {
                                pl.coverUrl?.takeIf { it.isNotBlank() }?.let { add(it) }
                                pl.tracks.mapNotNull { it.artworkUrl?.takeIf { u -> u.isNotBlank() } }.forEach { add(it) }
                            }.distinct().take(3)
                        }
                        SpotlightGlassCard(
                            eyebrow = stringResource(if (entry.item.isMix) R.string.library_spotlight_mix else R.string.library_spotlight_playlist),
                            title = entry.item.name,
                            subtitle = pluralStringResource(
                                if (entry.item.isMix) R.plurals.library_mix_track_count else R.plurals.library_playlist_track_count,
                                entry.item.trackCount,
                                entry.item.trackCount
                            ),
                            tintArtworkUrl = covers.firstOrNull(),
                            fallbackAccent = Color(0xFFA66BFF),
                            covers = covers,
                            emblem = Icons.Default.LibraryMusic,
                            canPlay = entry.item.trackCount > 0,
                            onClick = { onOpenShelf(entry.item) },
                            onPlay = { onPlayShelf(entry.item) },
                            onShuffle = null,
                            modifier = Modifier.width(cardWidth)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SpotlightGlassCard(
    eyebrow: String,
    title: String,
    subtitle: String,
    tintArtworkUrl: String?,
    fallbackAccent: Color,
    covers: List<String>,
    emblem: ImageVector,
    canPlay: Boolean,
    onClick: () -> Unit,
    onPlay: () -> Unit,
    onShuffle: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val gradient = rememberArtworkGradient(tintArtworkUrl, fallbackAccent)
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(28.dp)
    val rimBrush = remember {
        Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = 0.42f),
                Color.White.copy(alpha = 0.14f),
                Color.White.copy(alpha = 0.06f),
                Color.White.copy(alpha = 0.24f),
            )
        )
    }

    Box(
        modifier = modifier
            .height(228.dp)
            .pressScale(interaction)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(gradient.top, gradient.bottom)))
            .background(
                Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.18f), Color.Transparent),
                    radius = 520f
                )
            )
            .border(BorderStroke(1.dp, rimBrush), shape)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(14.dp)
    ) {
        // Eyebrow frosted pill at top-left
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.TopStart)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.16f))
                .border(0.7.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Icon(emblem, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
            Spacer(Modifier.width(5.dp))
            Text(
                text = eyebrow.uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp,
                    letterSpacing = 0.8.sp
                ),
                color = Color.White.copy(alpha = 0.92f),
                maxLines = 1
            )
        }

        // Fanned floating artwork stack at top-right (tactile Apple Music depth!)
        FannedArtworkStack(
            covers = covers,
            fallbackIcon = emblem,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 6.dp, end = 6.dp)
        )

        // Translucent specular frosted glass dock along the bottom
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color.Black.copy(alpha = 0.30f))
                .border(
                    BorderStroke(
                        0.8.dp,
                        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.35f), Color.White.copy(alpha = 0.08f)))
                    ),
                    RoundedCornerShape(20.dp)
                )
                .padding(start = 14.dp, end = 10.dp, top = 11.dp, bottom = 11.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        letterSpacing = (-0.2).sp
                    ),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (canPlay) {
                if (onShuffle != null) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.18f))
                            .border(0.7.dp, Color.White.copy(alpha = 0.3f), CircleShape)
                            .clickable(onClick = onShuffle)
                    ) {
                        Icon(
                            Icons.Default.Shuffle,
                            contentDescription = stringResource(R.string.library_shuffle_action),
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.94f))
                        .clickable(onClick = onPlay)
                ) {
                    Icon(
                        Icons.Default.PlayArrow,
                        contentDescription = stringResource(R.string.library_play_action),
                        tint = Color(0xFF141418),
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun FannedArtworkStack(
    covers: List<String>,
    fallbackIcon: ImageVector,
    modifier: Modifier = Modifier,
) {
    val size = 86.dp
    Box(
        modifier = modifier.size(width = 122.dp, height = 98.dp),
        contentAlignment = Alignment.CenterEnd
    ) {
        if (covers.isEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(size)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White.copy(alpha = 0.16f))
                    .border(1.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(18.dp))
            ) {
                Icon(fallbackIcon, contentDescription = null, tint = Color.White, modifier = Modifier.size(36.dp))
            }
        } else {
            if (covers.size >= 3) {
                ArtworkLayer(
                    url = covers[2],
                    size = 72.dp,
                    modifier = Modifier
                        .offset(x = (-36).dp, y = 4.dp)
                        .rotate(-12f)
                )
            }
            if (covers.size >= 2) {
                ArtworkLayer(
                    url = covers[1],
                    size = 78.dp,
                    modifier = Modifier
                        .offset(x = (-18).dp, y = 2.dp)
                        .rotate(-6f)
                )
            }
            ArtworkLayer(
                url = covers[0],
                size = size,
                modifier = Modifier
            )
        }
    }
}

@Composable
private fun ArtworkLayer(url: String, size: Dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(16.dp)
    AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .shadow(10.dp, shape, clip = false)
            .clip(shape)
            .background(Color.Black.copy(alpha = 0.3f))
            .border(1.dp, Color.White.copy(alpha = 0.35f), shape)
    )
}

// ==========================================
// Full-Bleed Album-Tinted Liquid Glass Artwork Cards & Glass Rows
// ==========================================

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LiquidGlassArtworkCard(
    item: LibraryShelfItem,
    onClick: () -> Unit,
    onQuickPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = LocalBackgroundScheme.current
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val leadCover = remember(item.playlist) {
        item.playlist.coverUrl?.takeIf { it.isNotBlank() }
            ?: item.playlist.tracks.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
    }
    val gradient = rememberArtworkGradient(leadCover, scheme.accent)
    val shape = RoundedCornerShape(22.dp)
    val rim = remember {
        Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = 0.36f),
                Color.White.copy(alpha = 0.10f),
                Color.White.copy(alpha = 0.22f),
            )
        )
    }

    Box(
        modifier = modifier
            .aspectRatio(0.88f)
            .pressScale(interaction)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(gradient.top, gradient.bottom)))
            .border(BorderStroke(0.9.dp, rim), shape)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onQuickPlay()
                }
            )
    ) {
        // Sharp square cover filling the top canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .align(Alignment.TopCenter)
        ) {
            PlaylistCoverMosaic(
                playlist = item.playlist,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Smooth color-matched glass gradient melting the artwork into the luminous footer
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.50f to Color.Transparent,
                        0.72f to gradient.bottom.copy(alpha = 0.84f),
                        1.0f to gradient.bottom.copy(alpha = 0.98f),
                    )
                )
        )

        // Subtle specular sheen across the upper-left corner
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.linearGradient(
                        0f to Color.White.copy(alpha = 0.14f),
                        0.32f to Color.Transparent,
                        1f to Color.Transparent
                    )
                )
        )

        if (item.isMix) {
            Text(
                text = "MIX",
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.45f))
                    .border(0.7.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }

        if (item.trackCount > 0) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.42f))
                    .border(0.8.dp, Color.White.copy(alpha = 0.34f), CircleShape)
                    .clickable(onClick = onQuickPlay)
            ) {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = stringResource(R.string.library_play_action),
                    tint = Color.White,
                    modifier = Modifier.size(19.dp)
                )
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    lineHeight = 19.sp
                ),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = pluralStringResource(
                    if (item.isMix) R.plurals.library_mix_track_count else R.plurals.library_playlist_track_count,
                    item.trackCount,
                    item.trackCount
                ),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                color = Color.White.copy(alpha = 0.76f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LiquidGlassPlaylistRow(
    item: LibraryShelfItem,
    onClick: () -> Unit,
    onQuickPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = LocalBackgroundScheme.current
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .pressScale(interaction)
            .homeLiquidGlass(RoundedCornerShape(18.dp))
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onQuickPlay()
                }
            )
            .padding(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(scheme.glassTint)
        ) {
            PlaylistCoverMosaic(
                playlist = item.playlist,
                modifier = Modifier.fillMaxSize()
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp
                ),
                color = scheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = pluralStringResource(
                    if (item.isMix) R.plurals.library_mix_track_count else R.plurals.library_playlist_track_count,
                    item.trackCount,
                    item.trackCount
                ),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                color = scheme.onBackgroundSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (item.trackCount > 0) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(scheme.onBackground.copy(alpha = 0.12f))
                    .clickable(onClick = onQuickPlay)
            ) {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = stringResource(R.string.library_play_action),
                    tint = scheme.onBackground,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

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
            .width(82.dp)
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(76.dp)
                .homeLiquidGlass(CircleShape)
                .padding(3.dp)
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
    val shown = remember(artists, query) {
        val q = query.trim()
        if (q.isEmpty()) artists.sortedBy { it.name.lowercase() }
        else artists.filter { it.name.contains(q, ignoreCase = true) }.sortedBy { it.name.lowercase() }
    }
    LaunchedEffect(searching) { if (searching) runCatching { focus.requestFocus() } }

    Column(modifier = Modifier.fillMaxSize()) {
        CollectionTopBar(
            title = stringResource(R.string.library_followed_artists_title),
            collapsed = true,
            onBack = {
                if (searching) {
                    searching = false
                    query = ""
                } else onBack()
            },
        ) {
            IconButton(
                onClick = {
                    if (searching) {
                        searching = false
                        query = ""
                    } else searching = true
                },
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

@Composable
private fun CollectionDetail(
    collection: LibraryCollection,
    tracks: List<Track>,
    currentTrackId: String?,
    isPlaying: Boolean,
    isFavorite: (String) -> Boolean,
    listState: LazyListState,
    onBack: () -> Unit,
    onTrackClick: (Track) -> Unit,
    onFavoriteToggle: (Track) -> Unit,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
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
    val coverUrl = tracks.firstOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl
    var detailSearchOpen by rememberSaveable(collection) { mutableStateOf(false) }
    var detailQuery by rememberSaveable(collection) { mutableStateOf("") }
    val detailFocus = remember { FocusRequester() }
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
    LaunchedEffect(detailSearchOpen) { if (detailSearchOpen) runCatching { detailFocus.requestFocus() } }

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
                onBack = {
                    if (detailSearchOpen) {
                        detailSearchOpen = false
                        detailQuery = ""
                    } else onBack()
                },
            ) {
                if (tracks.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            if (detailSearchOpen) {
                                detailSearchOpen = false
                                detailQuery = ""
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
                            onPlay = onPlayAll,
                            onShuffle = onShuffle,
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
                                    if (!isReorderMode) onTrackClick(track)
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
                                    DownloadMenuEntry(
                                        track = track,
                                        onDismiss = dismiss,
                                        accent = scheme.accent,
                                        primary = scheme.onBackground,
                                        secondary = scheme.onBackgroundSecondary,
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.album_play_next_action), color = scheme.onBackground) },
                                        leadingIcon = {
                                            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = scheme.onBackgroundSecondary)
                                        },
                                        onClick = {
                                            dismiss()
                                            onPlayNextTrack(track)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.album_add_to_queue_action), color = scheme.onBackground) },
                                        leadingIcon = {
                                            Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null, tint = scheme.onBackgroundSecondary)
                                        },
                                        onClick = {
                                            dismiss()
                                            onAddToQueue(track)
                                        },
                                    )
                                    if (onAddToPlaylist != null) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.album_add_to_playlist_action), color = scheme.onBackground) },
                                            leadingIcon = {
                                                Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null, tint = scheme.onBackgroundSecondary)
                                            },
                                            onClick = {
                                                dismiss()
                                                onAddToPlaylist(track)
                                            },
                                        )
                                    }
                                    if (sourceActions != null &&
                                        (track.id.startsWith("yt_") || track.id.startsWith("spotify_")) &&
                                        !track.provider.equals("Local", ignoreCase = true)
                                    ) {
                                        SourceSwitchMenuItems(
                                            sourceOverride = sourceActions.overrideFor(track.id),
                                            onPlayViaSource = { src ->
                                                dismiss()
                                                sourceActions.onSelect(track, src)
                                            },
                                            onUseGlobalSource = {
                                                dismiss()
                                                sourceActions.onClear(track)
                                            },
                                        )
                                    }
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

package org.sonora.android.ui

import org.sonora.android.ui.theme.dialogEnter

import org.sonora.android.ui.theme.Durations
import org.sonora.android.ui.theme.MotionSpecs
import org.sonora.android.ui.theme.rememberMotionTransitions
import androidx.compose.animation.core.MutableTransitionState
import org.sonora.android.ui.theme.PushEasing
import org.sonora.android.ui.theme.TabMotion
import org.sonora.android.ui.theme.pushTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.core.CubicBezierEasing
import org.sonora.android.ui.haptics.rememberLFlyHaptics
import org.sonora.android.ui.haptics.Haptic
import org.sonora.android.ui.theme.Springs
import org.sonora.android.ui.components.LocalPlayerMorph
import org.sonora.android.ui.components.playerMorphClip
import org.sonora.android.ui.components.MorphingPlayerArtwork
import org.sonora.android.ui.player.v2.rememberArtworkGradient
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.SideEffect
import org.sonora.android.ui.mix.TransitionEditorDialog
import org.sonora.android.ui.mix.SmartReorderDialog
import org.sonora.android.ui.mix.PlaylistMixUiState
import org.sonora.android.playback.automix.MixTransition
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.app.Activity
import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbDownOffAlt
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.api.plainWords
import org.sonora.android.data.SearchHistoryEntry
import org.sonora.android.data.SearchHistoryStore
import org.sonora.android.data.SearchHistoryType
import org.sonora.android.data.MusicRepository
import org.sonora.android.data.Playlist
import org.sonora.android.party.PartyPermissions
import org.sonora.android.party.PartyRole
import org.sonora.android.playback.DownloadManager
import org.sonora.android.playback.DownloadProgress
import org.sonora.android.playback.DownloadStatus
import org.sonora.android.api.ArtistCredit
import org.sonora.android.api.ArtistCredits
import org.sonora.android.ui.ambient.AmbientScreen
import org.sonora.android.ui.ambient.AmbientWindowEffect
import org.sonora.android.ui.ambient.shouldShowAmbient
import org.sonora.android.ui.components.PlayerPlaybackOptions
import org.sonora.android.ui.components.AddToPlaylistDialog
import org.sonora.android.ui.components.DownloadUiState
import org.sonora.android.ui.components.BottomChrome
import org.sonora.android.ui.components.PartyBottomSheet
import org.sonora.android.ui.components.TrackSourceActions
import org.sonora.android.ui.components.chromeSurface
import org.sonora.android.ui.player.shouldOpenPlayerSheet
import org.sonora.android.ui.components.EqualizerDialog
import org.sonora.android.ui.components.HeldTrackAction
import org.sonora.android.ui.components.HeldTrackMenuGroup
import org.sonora.android.ui.components.HeldTrackMenuHost
import org.sonora.android.ui.components.HeldTrackMenuRequest
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.components.LocalDownloadUi
import org.sonora.android.ui.components.LocalTrackContextMenu
import org.sonora.android.ui.components.TrackContextMenuController
import org.sonora.android.ui.components.TrackInfoSheet
import org.sonora.android.ui.components.artistCredits
import org.sonora.android.ui.components.aggregateDownloadProgress
import org.sonora.android.ui.components.backdrop.LocalAppBackdrop
import org.sonora.android.ui.components.backdrop.LocalLiquidGlassEnabled
import org.sonora.android.ui.components.backdrop.isLiquidGlassSupported
import org.sonora.android.ui.components.backdrop.backdrops.layerBackdrop
import org.sonora.android.ui.components.backdrop.backdrops.rememberLayerBackdrop
import org.sonora.android.ui.components.LiquidGlassChrome
import org.sonora.android.ui.components.DjIsland
import org.sonora.android.ui.components.MiniPlayer
import org.sonora.android.ui.components.rememberGlassChromeScrollState
import org.sonora.android.ui.components.QueueBottomSheet
import org.sonora.android.ui.components.ShareTrackDialog
import org.sonora.android.ui.theme.GlassBar
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.LocalMotionPreferences
import org.sonora.android.ui.theme.MotionPreferences
import org.sonora.android.ui.theme.SonoraBackground
import org.sonora.android.ui.theme.SonoraTextPrimary
import org.sonora.android.ui.theme.SonoraTextSecondary
import org.sonora.android.ui.theme.SonoraTheme
import org.sonora.android.ui.theme.Spacing

private fun tabMorphTransition(
    target: NavigationTab,
    initial: NavigationTab,
    motion: MotionPreferences,
    style: TabMotion = TabMotion.FADE
): ContentTransform {
    if (motion.reduceMotion) {
        return ContentTransform(fadeIn(tween(120)), fadeOut(tween(90)), sizeTransform = SizeTransform(clip = false))
    }
    val ease = CubicBezierEasing(0.2f, 0.9f, 0.25f, 1f)
    return when (style) {
        // Tabs are siblings, not a stack: iOS swaps them in place. A quick fade-through with the
        // incoming tab settling from 98.5% keeps the swap from looking like a cut.
        TabMotion.FADE -> ContentTransform(
            fadeIn(tween(220, delayMillis = 50, easing = ease)) +
                scaleIn(tween(260, delayMillis = 50, easing = ease), initialScale = 0.985f),
            fadeOut(tween(110, easing = LinearEasing)),
            sizeTransform = SizeTransform(clip = false)
        )
        // Sideways in the order of the bar: the tab to the right comes in from the right.
        TabMotion.SLIDE -> {
            val dir = if (target.ordinal >= initial.ordinal) 1 else -1
            val slide = tween<IntOffset>(380, easing = PushEasing)
            ContentTransform(
                slideInHorizontally(slide) { w -> dir * w / 4 } + fadeIn(tween(220, delayMillis = 40)),
                slideOutHorizontally(slide) { w -> -dir * w / 4 } + fadeOut(tween(160)),
                sizeTransform = SizeTransform(clip = false)
            )
        }
        // The new tab rises a little from below on a soft spring.
        TabMotion.SPRING -> ContentTransform(
            slideInVertically(spring(dampingRatio = 0.72f, stiffness = 320f)) { h -> h / 14 } +
                fadeIn(tween(200, delayMillis = 30)) +
                scaleIn(spring(dampingRatio = 0.72f, stiffness = 320f), initialScale = 0.96f),
            fadeOut(tween(120)) + scaleOut(tween(160), targetScale = 0.98f),
            sizeTransform = SizeTransform(clip = false)
        )
    }
}

/** A key per page, so each pushed page keeps its own saved state (scroll position) in the stack. */
private fun ScreenDestination.navKey(): String = when (this) {
    ScreenDestination.TabContent -> "tabs"
    else -> toString()
}


@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun MainScreen(
    viewModel: SonoraViewModel,
    modifier: Modifier = Modifier
) {
    val currentTab by viewModel.currentTab.collectAsState()
    val searchFocusRequests by viewModel.searchFocusRequests.collectAsState()
    val activityContext = LocalContext.current
    val motion = LocalMotionPreferences.current
    val motionTx = rememberMotionTransitions()
    val interfaceChoices = org.sonora.android.ui.theme.LocalInterfaceChoices.current
    val playbackState by viewModel.playbackState.collectAsState()
    val trackMetadata by viewModel.trackMetadata.collectAsState()
    val favorites by viewModel.favorites.collectAsState()
    val history by viewModel.history.collectAsState()
    val playlists by viewModel.playlists.collectAsState()
    // A playlist on its way to friends in the chat (its page's menu).
    var sendToChat by remember { mutableStateOf<org.sonora.android.data.Playlist?>(null) }
    sendToChat?.let { org.sonora.android.ui.chat.SendPlaylistToChatSheet(it) { sendToChat = null } }
    var sendTrackToChat by remember { mutableStateOf<Track?>(null) }
    sendTrackToChat?.let { org.sonora.android.ui.chat.SendTrackToChatSheet(it) { sendTrackToChat = null } }
    val homeTopTracks by viewModel.homeTopTracks.collectAsState()
    val homeTopPlaylists by viewModel.homeTopPlaylists.collectAsState()
    val mixes by viewModel.mixes.collectAsState()
    val savedMixes by viewModel.savedMixes.collectAsState()
    // A mix saved to the Library is a playlist of its own: same screen, same actions.
    val savedMixPlaylists = remember(savedMixes) { savedMixes.mapNotNull { it.asSavedPlaylist() } }
    val localTracks by viewModel.localTracks.collectAsState()
    val healthList by viewModel.healthState.collectAsState()
    val appLanguage by viewModel.appLanguage.collectAsState()
    val accentColor by viewModel.accentColor.collectAsState()
    val sourcePreference by viewModel.sourcePreference.collectAsState()
    val isRefreshingHealth by viewModel.isRefreshingHealth.collectAsState()
    val charts by viewModel.charts.collectAsState()
    val isLoadingCharts by viewModel.isLoadingCharts.collectAsState()
    val recommendedTracks by viewModel.recommendedTracks.collectAsState()
    val isLoadingRecommendations by viewModel.isLoadingRecommendations.collectAsState()
    val countryTopTracks by viewModel.countryTopTracks.collectAsState()
    val isLoadingCountryTopTracks by viewModel.isLoadingCountryTopTracks.collectAsState()
    val homeCountry by viewModel.homeCountry.collectAsState()
    val countryTrendingTracks by viewModel.countryTrendingTracks.collectAsState()
    val isLoadingCountryTrending by viewModel.isLoadingCountryTrending.collectAsState()
    val dislikedTrackIds by viewModel.dislikedTrackIds.collectAsState()

    val searchQuery by viewModel.searchQuery.collectAsState()
    val searchCategory by viewModel.searchCategory.collectAsState()
    val searchResults by viewModel.searchResults.collectAsState()
    val searchSuggestions by viewModel.searchSuggestions.collectAsState()
    val isSearchTyping by viewModel.isSearchTyping.collectAsState()
    val searchHistory by viewModel.searchHistory.collectAsState()
    val searchYtArtists by viewModel.searchYtArtists.collectAsState()
    val searchYtAlbums by viewModel.searchYtAlbums.collectAsState()
    val searchYtPlaylists by viewModel.searchYtPlaylists.collectAsState()
    val searchTop by viewModel.searchTop.collectAsState()
    val homeFeed by viewModel.homeFeed.collectAsState()
    val homeMoods by viewModel.homeMoods.collectAsState()
    val homeMood by viewModel.homeMood.collectAsState()
    val isRefreshingHome by viewModel.isRefreshingHome.collectAsState()
    val tikTokLink by viewModel.tikTokLink.collectAsState()
    val followedArtists by viewModel.followedArtists.collectAsState()
    val selectedYtArtist by viewModel.selectedYtArtist.collectAsState()
    val selectedYtAlbum by viewModel.selectedYtAlbum.collectAsState()
    val selectedYtPlaylist by viewModel.selectedYtPlaylist.collectAsState()
    val selectedYtSongs by viewModel.selectedYtSongs.collectAsState()
    val isLoadingYtSongs by viewModel.isLoadingYtSongs.collectAsState()
    val ytSongsError by viewModel.ytSongsError.collectAsState()
    val isLoadingYtDetail by viewModel.isLoadingYtDetail.collectAsState()
    val ytDetailError by viewModel.ytDetailError.collectAsState()
    val isSearching by viewModel.isSearching.collectAsState()
    val searchFailed by viewModel.searchFailed.collectAsState()
    val isPlayerExpanded by viewModel.isPlayerExpanded.collectAsState()
    val playerScreenHeightPx = with(LocalDensity.current) {
        LocalConfiguration.current.screenHeightDp.dp.toPx()
    }
    var playerDragVisible by remember { mutableStateOf(false) }
    var playerDragSession by remember { mutableStateOf(false) }
    var playerCustomExit by remember { mutableStateOf(false) }
    var playerSuppressShared by remember { mutableStateOf(false) }
    var playerDragProgress by remember { mutableFloatStateOf(0f) }
    var playerSettleJob by remember { mutableStateOf<Job?>(null) }
    val playerMorph = remember { org.sonora.android.ui.components.PlayerMorphGeometry() }
    LaunchedEffect(isPlayerExpanded, playerDragVisible, playerDragSession) {
        if (!isPlayerExpanded && !playerDragVisible) {
            if (playerDragSession) {
                // Let the drag-driven exit be removed for one frame before the
                // normal AnimatedVisibility exit transition is restored.
                withFrameNanos { }
                playerDragSession = false
                playerDragProgress = 0f
                playerCustomExit = false
                playerSuppressShared = false
            } else {
                playerDragProgress = 0f
            }
        }
    }
    val isLyricsOpen by viewModel.isLyricsOpen.collectAsState()
    val lyrics by viewModel.lyrics.collectAsState()
    val isLoadingLyrics by viewModel.isLoadingLyrics.collectAsState()
    val isQueueSheetOpen by viewModel.isQueueSheetOpen.collectAsState()
    val isPartySheetOpen by viewModel.isPartySheetOpen.collectAsState()
    val partyState by viewModel.partyState.collectAsState()
    val partyDiscovered by viewModel.partyDiscovered.collectAsState()
    val partyContext = LocalContext.current
    var partyPermissionsGranted by remember { mutableStateOf(PartyPermissions.granted(partyContext)) }
    val partyPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { partyPermissionsGranted = PartyPermissions.granted(partyContext) }
    LaunchedEffect(isPartySheetOpen) {
        if (isPartySheetOpen) partyPermissionsGranted = PartyPermissions.granted(partyContext)
    }
    val isEqualizerDialogOpen by viewModel.isEqualizerDialogOpen.collectAsState()
    val equalizerState by viewModel.equalizerState.collectAsState()
    val trackToAddToPlaylist by viewModel.trackToAddToPlaylist.collectAsState()

    var trackToShare by remember { mutableStateOf<Track?>(null) }
    var heldTrackMenu by remember { mutableStateOf<HeldTrackMenuRequest?>(null) }
    var pendingLocalDelete by remember { mutableStateOf<Track?>(null) }
    var infoTrack by remember { mutableStateOf<Track?>(null) }
    var savingYtPlaylistId by remember { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()

    val currentDestination by viewModel.currentDestination.collectAsState()
    val selectedArtist by viewModel.selectedArtist.collectAsState()
    val artistTopTracks by viewModel.artistTopTracks.collectAsState()
    val artistAlbums by viewModel.artistAlbums.collectAsState()
    val isLoadingArtistDetail by viewModel.isLoadingArtistDetail.collectAsState()
    val artistDetailError by viewModel.artistDetailError.collectAsState()

    val selectedAlbum by viewModel.selectedAlbum.collectAsState()
    val albumTracks by viewModel.albumTracks.collectAsState()
    val isLoadingAlbumDetail by viewModel.isLoadingAlbumDetail.collectAsState()
    val albumDetailError by viewModel.albumDetailError.collectAsState()

    val audioQuality by viewModel.audioQuality.collectAsState()
    val downloadQuality by viewModel.downloadQuality.collectAsState()
    val downloadWifiOnly by viewModel.downloadWifiOnly.collectAsState()
    val downloadLyrics by viewModel.downloadLyrics.collectAsState()
    val downloadStates by viewModel.downloadStates.collectAsState()
    val offlineTracks by viewModel.offlineTracks.collectAsState()
    val appDownloadedTracks by viewModel.downloadedTracks.collectAsState()
    val offlineLyricsStates by viewModel.offlineLyricsStates.collectAsState()
    val downloadsSizeBytes by viewModel.downloadsSizeBytes.collectAsState()
    val isOnline by viewModel.isOnline.collectAsState()
    val isAutoplayEnabled by viewModel.isAutoplayEnabled.collectAsState()
    val cacheSizeBytes by viewModel.cacheSizeBytes.collectAsState()
    val currentThemeStyle by viewModel.themeStyle.collectAsState()
    val appearanceMode by viewModel.appearanceMode.collectAsState()
    val reduceMotion by viewModel.reduceMotion.collectAsState()
    val ambientRotationEnabled by viewModel.ambientRotationEnabled.collectAsState()
    val ambientOpenedFromMenu by viewModel.ambientOpenedFromMenu.collectAsState()
    val ambientRotationArmed by viewModel.ambientRotationArmed.collectAsState()
    val sleepTimer by viewModel.sleepTimer.collectAsState()
    val playbackSpeed by viewModel.playbackSpeed.collectAsState()
    val mixPoint by viewModel.mixPoint.collectAsState()
    val crossfadeSeconds by viewModel.crossfadeSeconds.collectAsState()
    val automixEnabled by viewModel.automixEnabled.collectAsState()
    val automixStyle by viewModel.automixStyle.collectAsState()
    val djVoiceName by viewModel.djVoiceName.collectAsState()
    val djVoices by viewModel.djVoices.collectAsState()
    val piperStatus by viewModel.piperStatus.collectAsState()
    val djState by viewModel.djState.collectAsState()
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val dismissKeyboard = {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }
    // The full player never shares the screen with the keyboard, whatever opened it.
    val playerFeel = rememberLFlyHaptics()
    var playerFeelPrimed by remember { mutableStateOf(false) }
    LaunchedEffect(isPlayerExpanded) {
        // The player opening and closing is felt as a swell and a fall; not on first composition.
        if (playerFeelPrimed) playerFeel.play(if (isPlayerExpanded) Haptic.Expand else Haptic.Collapse)
        playerFeelPrimed = true
    }
    LaunchedEffect(isPlayerExpanded) {
        if (isPlayerExpanded) dismissKeyboard()
    }
    val hasTrack = playbackState.currentTrack != null
    // A finger pull expands the player before it settles: ambient waits for the release, so it
    // does not cover the sheet being dragged.
    val ambientVisible = !playerDragSession && shouldShowAmbient(
        hasTrack = hasTrack,
        isPlayerExpanded = isPlayerExpanded,
        isLandscape = isLandscape,
        rotationEnabled = ambientRotationEnabled,
        openedFromMenu = ambientOpenedFromMenu,
        rotationArmed = ambientRotationArmed
    )
    AmbientWindowEffect(active = ambientVisible, forceLandscape = ambientOpenedFromMenu)
    // Ambient fades in over the player; the player stops composing only once Ambient fully
    // covers it (and composes again as soon as Ambient starts to leave).
    val ambientTransition = remember { MutableTransitionState(false) }
    ambientTransition.targetState = ambientVisible
    val ambientCovering = ambientVisible && ambientTransition.isIdle && ambientTransition.currentState
    // Only the open player in portrait arms the rotation: a window that is already wide is not a turn.
    LaunchedEffect(isLandscape, isPlayerExpanded, ambientOpenedFromMenu) {
        when {
            !isPlayerExpanded -> viewModel.setAmbientRotationArmed(false)
            !isLandscape && !ambientOpenedFromMenu -> viewModel.setAmbientRotationArmed(true)
        }
    }
    LaunchedEffect(ambientOpenedFromMenu, isPlayerExpanded, hasTrack) {
        if (ambientOpenedFromMenu && (!isPlayerExpanded || !hasTrack)) viewModel.closeAmbient()
    }
    val isLiquidGlassEnabled by viewModel.liquidGlass.collectAsState()
    val glassScrollState = rememberGlassChromeScrollState()

    val openFullPlayer: () -> Unit = {
        playerSettleJob?.cancel()
        playerDragSession = false
        playerCustomExit = false
        playerSuppressShared = false
        playerDragProgress = 0f
        viewModel.setPlayerExpanded(true)
    }
    val beginPlayerPull: () -> Unit = {
        playerSettleJob?.cancel()
        playerDragVisible = true
        playerDragSession = true
        playerCustomExit = true
        playerSuppressShared = true
        playerDragProgress = 0f
        viewModel.setPlayerExpanded(true)
    }
    val updatePlayerPull: (Float) -> Unit = { pulledPx ->
        playerDragProgress = (pulledPx / playerScreenHeightPx).coerceIn(0f, 1f)
    }
    val releasePlayerPull: (Float) -> Unit = { velocityY ->
        val shouldOpen = shouldOpenPlayerSheet(playerDragProgress, velocityY)
        playerSettleJob?.cancel()
        playerSettleJob = uiScope.launch {
            animate(
                initialValue = playerDragProgress,
                targetValue = if (shouldOpen) 1f else 0f,
                animationSpec = Springs.bouncy()
            ) { value, _ -> playerDragProgress = value }
            if (shouldOpen) {
                playerDragSession = false
                playerCustomExit = false
                playerDragVisible = false
            } else {
                viewModel.setPlayerExpanded(false)
                playerDragVisible = false
            }
        }
    }
    val selectTab: (NavigationTab) -> Unit = { tab ->
        if (tab == NavigationTab.SEARCH) {
            // BitChord behaviour: every Search tap resets the field, returns to the
            // search root and opens the keyboard, even when Search is already active.
            viewModel.selectTab(NavigationTab.SEARCH)
            viewModel.onSearchQueryChange("")
            viewModel.requestSearchFocus()
        } else {
            if (tab == NavigationTab.CHAT) {
                // Tapping Chat in the bottom bar always lands directly on the DM inbox
                // (leaving any profile, friends list, info, or nested chat screen).
                org.sonora.android.ui.chat.ChatChrome.inbox()
            }
            viewModel.selectTab(tab)
        }
    }
    val translateLyrics by viewModel.translateLyrics.collectAsState()
    val translationTargetLang by viewModel.translationTargetLang.collectAsState()
    val lyricsTranslationStatus by viewModel.lyricsTranslationStatus.collectAsState()
    val lyricsHighlightMode by viewModel.lyricsHighlightMode.collectAsState()
    val lyricsProviderMusixmatch by viewModel.lyricsProviderMusixmatch.collectAsState()
    val lyricsProviderLrclib by viewModel.lyricsProviderLrclib.collectAsState()
    val lyricsSources by viewModel.lyricsSources.collectAsState()
    val lyricsSourceOrder by viewModel.lyricsSourceOrder.collectAsState()
    val prioritizeSyllableSync by viewModel.prioritizeSyllableSync.collectAsState()
    val paxsenixApiKey by viewModel.paxsenixApiKey.collectAsState()
    val activeLyricsSource by viewModel.activeLyricsSource.collectAsState()
    val lyricsProviderStates by viewModel.lyricsProviderStates.collectAsState()
    val activeLyricsOffsetMs by viewModel.activeLyricsOffsetMs.collectAsState()

    // The chat listens from the start when signed in: the Chat tab shows unread messages, and
    // what is playing reaches friends (if shared) without opening the tab first.
    val lflyUser by org.sonora.android.account.LFlyAccount.user.collectAsState()
    LaunchedEffect(lflyUser?.uid) { org.sonora.android.chat.ChatHub.backend(activityContext, lflyUser) }

    val navItems = listOf(
        NavItem.Home,
        NavItem.Search,
        NavItem.Library,
        NavItem.Chat
    )

    val favoriteIds = remember(favorites) { favorites.map { it.id }.toSet() }
    val favoriteLookup = remember(favoriteIds) { { id: String -> id in favoriteIds } }
    // Favorites are stored under the catalog id; a track that is currently playing from
    // a local file can still carry that catalog id (or resolve back to it by path).
    val currentFavoriteId = remember(playbackState.currentTrack, downloadStates) {
        playbackState.currentTrack?.let { track ->
            DownloadManager.canonicalTrackFor(track)?.id ?: track.id
        }
    }
    val isCurrentFavorite = currentFavoriteId?.let { it in favoriteIds } == true
    val isCurrentDisliked = currentFavoriteId?.let { it in dislikedTrackIds } == true
    // A local-file match can replace `currentTrack` with a different id; the queued id
    // keeps the collection's now-playing row stable.
    val collectionCurrentTrackId =
        playbackState.queue.getOrNull(playbackState.currentIndex)?.id ?: playbackState.currentTrack?.id
    val albumDownloadProgress = remember(albumTracks, downloadStates) {
        aggregateDownloadProgress(albumTracks, downloadStates)
    }
    val favoritesDownloadProgress = remember(favorites, downloadStates) {
        aggregateDownloadProgress(favorites, downloadStates)
    }

    // Home, Search, Artist and YouTube songs never show the playback position: they get this copy
    // without the 4 Hz position ticker, so their whole trees do not recompose on every update.
    val homePlaybackState = remember(
        playbackState.currentTrack,
        playbackState.isPlaying,
        playbackState.isLoading,
        playbackState.queue,
        playbackState.currentIndex,
        playbackState.durationMs,
    ) {
        playbackState.copy(positionMs = 0L)
    }

    val trackSourceActions = remember(viewModel) {
        TrackSourceActions(
            onSelect = { track, source -> viewModel.setTrackSource(track, source) },
            onClear = { track -> viewModel.clearTrackSource(track) },
            overrideFor = { id -> viewModel.trackSourceOverride(id) }
        )
    }

    val mainDetailNotAvailable = stringResource(R.string.main_detail_not_available)
    val mainContextTopEu = stringResource(R.string.main_context_top_eu)
    val mainContextTop50 = stringResource(R.string.main_context_top_50)
    val mainContextYoutubeMusic = stringResource(R.string.main_context_youtube_music)
    val monthContext = stringResource(R.string.month_context)
    val mainContextSearch = stringResource(R.string.main_context_search)
    val mainContextDownloaded = stringResource(R.string.main_context_downloaded)
    val mainContextFavorites = stringResource(R.string.main_context_favorites)
    val mainContextHistory = stringResource(R.string.main_context_history)
    val mainContextPlaylist = stringResource(R.string.main_context_playlist)

    val handleSearchHistoryClick: (SearchHistoryEntry) -> Unit = { entry ->
        when (entry.type) {
            SearchHistoryType.QUERY -> viewModel.submitSearch(entry.title)
            SearchHistoryType.TRACK -> {
                viewModel.recordSearchHistory(entry)
                val track = entry.track ?: Track(
                    id = entry.id,
                    title = entry.title,
                    artist = entry.subtitle,
                    album = "",
                    durationMs = 0L,
                    coverUrl = entry.artworkUrl,
                    streamUrl = null,
                    provider = "YouTube"
                )
                viewModel.playTrack(track, mainContextSearch)
            }
            SearchHistoryType.ARTIST -> {
                viewModel.recordSearchHistory(entry)
                viewModel.navigateToYouTubeArtist(entry.id, entry.title)
            }
            SearchHistoryType.ALBUM -> {
                viewModel.recordSearchHistory(entry)
                viewModel.navigateToYouTubeAlbum(entry.id, entry.title)
            }
            SearchHistoryType.PLAYLIST -> {
                viewModel.recordSearchHistory(entry)
                viewModel.navigateToYouTubePlaylist(entry.id, entry.title)
            }
        }
    }

    // Back handlers for equalizer dialog, queue sheet, full player & lyrics modal, and destination stack
    if (ambientVisible) {
        // AmbientScreen owns Back. A handler added here while it is up would be newer, and win.
    } else if (isEqualizerDialogOpen) {
        BackHandler {
            viewModel.closeEqualizerDialog()
        }
    } else if (isQueueSheetOpen) {
        BackHandler {
            viewModel.closeQueueSheet()
        }
    } else if (isLyricsOpen) {
        BackHandler {
            viewModel.toggleLyricsOpen()
        }
    } else if (playerDragSession) {
        BackHandler {
            playerSettleJob?.cancel()
            playerDragProgress = 0f
            playerDragVisible = false
            viewModel.setPlayerExpanded(false)
        }
    } else if (isPlayerExpanded) {
        BackHandler {
            viewModel.setPlayerExpanded(false)
        }
    } else if (currentDestination !is ScreenDestination.TabContent) {
        BackHandler {
            viewModel.navigateBack()
        }
    } else if (currentTab == NavigationTab.SETTINGS || currentTab == NavigationTab.DIAGNOSTICS) {
        // Settings are opened from the account button: back returns where they came from.
        BackHandler {
            viewModel.closeSettings()
        }
    } else if (currentTab != NavigationTab.HOME) {
        // On any non-Home tab, back returns to Home first (a further back exits the app).
        BackHandler {
            viewModel.selectTab(NavigationTab.HOME)
        }
    }

    val downloadUi = remember(downloadStates, isOnline, viewModel) {
        DownloadUiState(
            states = downloadStates,
            onToggle = { track -> viewModel.toggleDownload(track) },
            // Asked first: the file leaves the phone, and an imported song cannot be fetched again.
            onDeleteLocal = { track -> pendingLocalDelete = track },
            isManagedLocal = { track -> DownloadManager.isManagedLocalPath(track.streamUrl) },
            isOnline = isOnline
        )
    }

    val menuContext = LocalContext.current
    val menuAccent = LocalBackgroundScheme.current.accent
    fun action(icon: ImageVector, label: String, tint: Color? = null, short: String? = null, onClick: () -> Unit) =
        HeldTrackAction(icon = icon, label = label, tint = tint, shortLabel = short, onClick = {
            heldTrackMenu = null
            onClick()
        })

    val openHeldTrackMenu: (Track, Rect, List<HeldTrackMenuGroup>) -> Unit = { track, anchor, extras ->
        val isFav = track.id in favoriteIds
        val disliked = track.id in dislikedTrackIds
        val progress = downloadUi.progressFor(track.id)
        val isLocal = track.provider.equals("Local", ignoreCase = true)
        val groups = buildList {
            add(HeldTrackMenuGroup(quick = true, actions = buildList {
                add(action(
                    if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    menuContext.getString(if (isFav) R.string.track_actions_favorite_remove else R.string.track_actions_favorite_add),
                    if (isFav) Color(0xFFFF375F) else null,
                    short = menuContext.getString(if (isFav) R.string.song_menu_loved else R.string.song_menu_love),
                ) { viewModel.toggleFavorite(track) })
                add(action(
                    if (disliked) Icons.Default.ThumbDown else Icons.Default.ThumbDownOffAlt,
                    menuContext.getString(if (disliked) R.string.track_item_dislike_remove else R.string.track_item_dislike_add),
                    if (disliked) Color(0xFFFF9F0A) else null,
                    short = menuContext.getString(R.string.song_menu_dislike),
                ) { viewModel.toggleDislike(track) })
                add(action(
                    Icons.Default.Share,
                    menuContext.getString(R.string.track_item_share),
                    short = menuContext.getString(R.string.song_menu_share),
                ) { trackToShare = track })
            }))
            if (!isLocal) {
                add(HeldTrackMenuGroup(buildList {
                    add(action(
                        if (progress.status == DownloadStatus.DOWNLOADED) Icons.Default.DownloadDone else Icons.Default.Download,
                        menuContext.getString(
                            when (progress.status) {
                                DownloadStatus.DOWNLOADED -> R.string.download_remove
                                DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> R.string.download_cancel
                                DownloadStatus.FAILED -> R.string.download_retry
                                else -> R.string.download_action
                            }
                        ),
                        if (progress.status == DownloadStatus.DOWNLOADED) menuAccent else null,
                    ) { viewModel.toggleDownload(track) })
                    if (downloadUi.isManagedLocal(track) || downloadUi.isDownloaded(track.id)) {
                        add(action(Icons.Default.DeleteOutline, menuContext.getString(R.string.download_delete_local_file), Color(0xFFE57373)) {
                            downloadUi.onDeleteLocal(track)
                        })
                    }
                }))
            } else if (downloadUi.isManagedLocal(track) || downloadUi.isDownloaded(track.id)) {
                // An imported song (TikTok audio, a file): no download to toggle, but its file can go.
                add(HeldTrackMenuGroup(listOf(
                    action(Icons.Default.DeleteOutline, menuContext.getString(R.string.track_delete_from_phone), Color(0xFFE57373)) {
                        downloadUi.onDeleteLocal(track)
                    }
                )))
            }
            add(HeldTrackMenuGroup(buildList {
                add(action(Icons.Default.PlayArrow, menuContext.getString(R.string.track_item_play_next)) { viewModel.addToQueueNext(track) })
                add(action(Icons.Default.QueueMusic, menuContext.getString(R.string.track_item_add_to_queue)) { viewModel.addToQueue(track) })
                add(action(Icons.AutoMirrored.Filled.PlaylistAdd, menuContext.getString(R.string.track_item_add_to_playlist)) {
                    viewModel.showAddToPlaylistDialog(track)
                })
            }))
            add(HeldTrackMenuGroup(buildList {
                track.albumId?.let { albumId ->
                    add(action(Icons.Default.Album, menuContext.getString(R.string.track_actions_open_album)) {
                        viewModel.navigateToYouTubeAlbum(albumId, track.album)
                    })
                }
                ArtistCredits.primary(track.artistCredits())?.let { credit ->
                    add(action(Icons.Default.Person, menuContext.getString(R.string.track_actions_open_artist)) {
                        viewModel.openArtist(credit)
                    })
                }
                add(action(Icons.Default.Info, menuContext.getString(R.string.track_info_menu)) { infoTrack = track })
                add(action(Icons.AutoMirrored.Filled.Send, menuContext.getString(R.string.playlist_send_chat)) { sendTrackToChat = track })
                add(action(Icons.Default.Equalizer, menuContext.getString(R.string.player_equalizer_dsp)) { viewModel.openEqualizerDialog() })
            }))
            if (trackSourceActions != null &&
                (track.id.startsWith("yt_") || track.id.startsWith("spotify_"))
            ) {
                val override = trackSourceActions.overrideFor(track.id)
                add(HeldTrackMenuGroup(buildList {
                    add(action(if (override == null) Icons.Default.Check else Icons.Default.Language, menuContext.getString(R.string.track_source_auto)) {
                        trackSourceActions.onClear(track)
                    })
                    add(action(
                        if (override == org.sonora.android.api.PlaybackSource.YOUTUBE_MUSIC) Icons.Default.Check else Icons.Default.Language,
                        menuContext.getString(R.string.track_play_via_youtube)
                    ) { trackSourceActions.onSelect(track, org.sonora.android.api.PlaybackSource.YOUTUBE_MUSIC) })
                    add(action(
                        if (override == org.sonora.android.api.PlaybackSource.MONOCHROME) Icons.Default.Check else Icons.Default.Language,
                        menuContext.getString(R.string.track_play_via_monochrome)
                    ) { trackSourceActions.onSelect(track, org.sonora.android.api.PlaybackSource.MONOCHROME) })
                }))
            }
            addAll(extras)
        }
        heldTrackMenu = HeldTrackMenuRequest(
            track = track,
            anchor = anchor,
            groups = groups,
            onDismiss = { heldTrackMenu = null }
        )
    }
    val latestOpenHeldTrackMenu = rememberUpdatedState(openHeldTrackMenu)
    val trackMenuController = remember {
        TrackContextMenuController { track, anchor, extras ->
            latestOpenHeldTrackMenu.value(track, anchor, extras)
        }
    }
    val playerArtistClick = remember(viewModel) {
        { credit: ArtistCredit ->
            viewModel.setPlayerExpanded(false)
            viewModel.openArtist(credit)
        }
    }

    SonoraBackground(
        modifier = modifier,
        coverUrl = playbackState.currentTrack?.coverUrl
    ) {
        val hasMiniPlayer = playbackState.currentTrack != null &&
            (!isPlayerExpanded || playerDragSession)
        val navigationBarsInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val glassActive = isLiquidGlassEnabled && isLiquidGlassSupported()
        val chromeDensity = LocalDensity.current
        // In a chat conversation the composer takes the bottom of the screen: no chrome over it.
        val chatFullScreen = currentTab == NavigationTab.CHAT &&
            currentDestination is ScreenDestination.TabContent &&
            org.sonora.android.ui.chat.ChatChrome.conversationOpen
        val bottomChromeInset = if (chatFullScreen) {
            navigationBarsInset
        } else if (glassActive) {
            val glassHeight = if (playbackState.currentTrack != null) {
                BottomChrome.GlassExpandedHeight
            } else {
                BottomChrome.NavBarHeight
            }
            glassHeight + navigationBarsInset + 8.dp
        } else {
            BottomChrome.inset(hasMiniPlayer, navigationBarsInset)
        }
        val glassScheme = LocalBackgroundScheme.current
        val glassBackdropBrush = remember(glassScheme) {
            Brush.verticalGradient(glassScheme.gradient)
        }
        // The glass records this screen to refract it. Its own gradient would paint over the moving
        // cover, so in that mode the cover is drawn inside the recording instead (below).
        val coverBackdrop = org.sonora.android.ui.theme.LocalAppearanceMode.current ==
            org.sonora.android.ui.theme.AppearanceMode.DYNAMIC_COVER
        val appBackdrop = rememberLayerBackdrop(onDraw = {
            if (!coverBackdrop) drawRect(brush = glassBackdropBrush)
            drawContent()
        })

        // Provide the floating-chrome inset to all scrollable screens below.
        CompositionLocalProvider(
            LocalBottomChromeInset provides bottomChromeInset,
            LocalDownloadUi provides downloadUi,
            LocalTrackContextMenu provides trackMenuController,
            LocalAppBackdrop provides appBackdrop,
            LocalLiquidGlassEnabled provides glassActive
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (glassActive) Modifier.layerBackdrop(appBackdrop) else Modifier)
                    .then(if (glassActive) Modifier.nestedScroll(glassScrollState.connection) else Modifier)
            ) {
            if (glassActive && coverBackdrop) {
                org.sonora.android.ui.theme.DynamicCoverBackdrop(org.sonora.android.ui.theme.LocalBackdropCover.current)
            }
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = { SnackbarHost(snackbarHostState) }
            ) { paddingValues ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                ) {
                val navHolder = rememberSaveableStateHolder()
                val navDepthSeen = remember { intArrayOf(1) }
                val navIsBack = remember(currentDestination) {
                    val depth = viewModel.navDepth
                    (depth < navDepthSeen[0]).also { navDepthSeen[0] = depth }
                }
                AnimatedContent(
                    targetState = currentDestination,
                    transitionSpec = { pushTransition(navIsBack, motion.reduceMotion) },
                    label = "navPush",
                    modifier = Modifier.fillMaxSize()
                ) { navDest ->
                navHolder.SaveableStateProvider(navDest.navKey()) {
                when (val dest = navDest) {
                    is ScreenDestination.TabContent -> {
                        val tabStateHolder = rememberSaveableStateHolder()
                        AnimatedContent(
                            targetState = currentTab,
                            transitionSpec = { tabMorphTransition(targetState, initialState, motion, interfaceChoices.tabMotion) },
                            label = "tabMorph",
                            modifier = Modifier.fillMaxSize()
                        ) { tab ->
                            tabStateHolder.SaveableStateProvider(tab.name) {
                                when (tab) {
                            NavigationTab.HOME -> {
                                HomeScreen(
                                    charts = charts,
                                    recentlyPlayed = history,
                                    topTracks = homeTopTracks,
                                    topPlaylists = homeTopPlaylists,
                                    mixes = mixes,
                                    djState = djState,
                                    onDjClick = viewModel::toggleDj,
                                    onPlayList = { tracks, index -> viewModel.playQueue(tracks, index, monthContext) },
                                    onPlaylistClick = { playlist -> viewModel.navigateToPlaylist(playlist.id) },
                                    onMixClick = { mix -> viewModel.navigateToMix(mix.id, fromLibrary = false) },
                                    onMixSaveToggle = { mix -> viewModel.toggleMixSaved(mix.id) },
                                    playbackState = homePlaybackState,
                                    isFavorite = favoriteLookup,
                                    isDisliked = { id -> viewModel.isDisliked(id) },
                                    recommendedTracks = recommendedTracks,
                                    isLoadingRecommendations = isLoadingRecommendations,
                                    countryTopTracks = countryTopTracks,
                                    isLoadingCountryTopTracks = isLoadingCountryTopTracks,
                                    countryTrendingTracks = countryTrendingTracks,
                                    isLoadingCountryTrending = isLoadingCountryTrending,
                                    homeCountryName = homeCountry.nameIn(LocalConfiguration.current.locales[0]),
                                    isLoadingCharts = isLoadingCharts,
                                    onOpenPlayer = { viewModel.setPlayerExpanded(true) },
                                    onOpenQueue = viewModel::openQueueSheet,
                                    onTogglePlayPause = viewModel::togglePlayPause,
                                    onOpenSearch = {
                                        viewModel.selectTab(NavigationTab.SEARCH)
                                        viewModel.requestSearchFocus()
                                    },
                                    onTrackClick = { track ->
                                        val context = if (track.provider == org.sonora.android.api.EuropeChartsClient.PROVIDER) {
                                            mainContextTopEu
                                        } else {
                                            mainContextTop50
                                        }
                                        viewModel.playTrack(track, context)
                                    },
                                    onFavoriteToggle = { track -> viewModel.toggleFavorite(track) },
                                    onAddToQueue = { track -> viewModel.addToQueue(track) },
                                    onPlayNextTrack = { track -> viewModel.addToQueueNext(track) },
                                    onShareTrack = { track -> trackToShare = track },
                                    onDislikeTrack = { track -> viewModel.toggleDislike(track) },
                                    onAddToPlaylist = { track -> viewModel.showAddToPlaylistDialog(track) },
                                    sourceActions = trackSourceActions,
                                    homeFeed = homeFeed,
                                    homeMoods = homeMoods,
                                    homeMood = homeMood,
                                    onSelectMood = viewModel::selectHomeMood,
                                    onOpenAccount = viewModel::openSettings,
                                    isRefreshing = isRefreshingHome,
                                    onRefresh = viewModel::refreshHome,
                                    onYouTubeArtistClick = { artist ->
                                        val id = artist.discoveryDetailId()
                                        if (id != null) viewModel.navigateToYouTubeArtist(id, artist.name)
                                        else uiScope.launch { snackbarHostState.showSnackbar(mainDetailNotAvailable) }
                                    },
                                    onYouTubeAlbumClick = { album ->
                                        val id = album.discoveryDetailId()
                                        if (id != null) viewModel.navigateToYouTubeAlbum(id, album.title)
                                        else uiScope.launch { snackbarHostState.showSnackbar(mainDetailNotAvailable) }
                                    },
                                    onYouTubePlaylistClick = { playlist ->
                                        val id = playlist.discoveryDetailId()
                                        if (id != null) viewModel.navigateToYouTubePlaylist(id, playlist.title)
                                        else uiScope.launch { snackbarHostState.showSnackbar(mainDetailNotAvailable) }
                                    }
                                )
                            }

                            NavigationTab.SEARCH -> {
                                SearchScreen(
                                    query = searchQuery,
                                    selectedCategory = searchCategory,
                                    focusRequest = searchFocusRequests,
                                    searchResults = searchResults,
                                    ytArtistResults = searchYtArtists,
                                    ytAlbumResults = searchYtAlbums,
                                    ytPlaylistResults = searchYtPlaylists,
                                    searchTop = searchTop,
                                    isSearching = isSearching,
                                    searchFailed = searchFailed,
                                    onRetry = { viewModel.retrySearch() },
                                    isTyping = isSearchTyping,
                                    suggestions = searchSuggestions,
                                    searchHistory = searchHistory,
                                    playbackState = homePlaybackState,
                                    isFavorite = favoriteLookup,
                                    isDisliked = { id -> viewModel.isDisliked(id) },
                                    onQueryChange = { q -> viewModel.onSearchQueryChange(q) },
                                    onSubmit = { q -> viewModel.submitSearch(q) },
                                    onCancelTyping = { viewModel.cancelSearchTyping() },
                                    onSuggestionFill = { q -> viewModel.onSearchSuggestionFill(q) },
                                    onHistoryClick = { entry -> handleSearchHistoryClick(entry) },
                                    onHistoryRemove = { type, id -> viewModel.removeSearchHistory(type, id) },
                                    onHistoryClear = { viewModel.clearSearchHistory() },
                                    onCategoryChange = { c -> viewModel.onSearchCategoryChange(c) },
                                    onTrackClick = { track ->
                                        dismissKeyboard()
                                        viewModel.recordSearchHistory(SearchHistoryStore.fromTrack(track))
                                        val ctx = if (track.provider.equals("YouTube", ignoreCase = true)) mainContextYoutubeMusic else mainContextSearch
                                        viewModel.playTrack(track, ctx)
                                    },
                                    onFavoriteToggle = { track -> viewModel.toggleFavorite(track) },
                                    onAddToQueue = { track -> viewModel.addToQueue(track) },
                                    onPlayNextTrack = { track -> viewModel.addToQueueNext(track) },
                                    onYouTubeArtistClick = { artist ->
                                        viewModel.recordSearchHistory(SearchHistoryStore.fromArtist(artist))
                                        val id = artist.discoveryDetailId()
                                        if (id != null) {
                                            viewModel.navigateToYouTubeArtist(id, artist.name)
                                        } else {
                                            uiScope.launch { snackbarHostState.showSnackbar(mainDetailNotAvailable) }
                                        }
                                    },
                                    onYouTubeAlbumClick = { album ->
                                        viewModel.recordSearchHistory(SearchHistoryStore.fromAlbum(album))
                                        val id = album.discoveryDetailId()
                                        if (id != null) {
                                            viewModel.navigateToYouTubeAlbum(id, album.title)
                                        } else {
                                            uiScope.launch { snackbarHostState.showSnackbar(mainDetailNotAvailable) }
                                        }
                                    },
                                    onYouTubePlaylistClick = { playlist ->
                                        viewModel.recordSearchHistory(SearchHistoryStore.fromPlaylist(playlist))
                                        val id = playlist.discoveryDetailId()
                                        if (id != null) {
                                            viewModel.navigateToYouTubePlaylist(id, playlist.title)
                                        } else {
                                            uiScope.launch { snackbarHostState.showSnackbar(mainDetailNotAvailable) }
                                        }
                                    },
                                    onShareTrack = { track -> trackToShare = track },
                                    onDislikeTrack = { track -> viewModel.toggleDislike(track) },
                                    onAddToPlaylist = { track -> viewModel.showAddToPlaylistDialog(track) },
                                    sourceActions = trackSourceActions
                                )
                            }

                            NavigationTab.LIBRARY -> {
                                LibraryScreen(
                                    onOpenAccount = viewModel::openSettings,
                                    favorites = favorites,
                                    playlists = playlists,
                                    history = history,
                                    currentTrackId = collectionCurrentTrackId,
                                    isPlaying = playbackState.isPlaying,
                                    isFavorite = favoriteLookup,
                                    onTrackClick = { track ->
                                        val ctx = if (track.provider.equals("Local", ignoreCase = true)) mainContextDownloaded else mainContextFavorites
                                        viewModel.playTrack(track, ctx)
                                    },
                                    onFavoriteToggle = { track -> viewModel.toggleFavorite(track) },
                                    onPlayAllFavorites = { viewModel.playQueue(favorites, 0, mainContextFavorites) },
                                    onShuffleFavorites = {
                                        viewModel.playQueue(favorites.shuffled(), 0, mainContextFavorites)
                                    },
                                    onToggleFavoritesDownload = { viewModel.toggleFavoritesDownload() },
                                    favoritesDownloadProgress = favoritesDownloadProgress,
                                    onCreatePlaylist = { name ->
                                        val pl = viewModel.createPlaylist(name)
                                        viewModel.navigateToPlaylist(pl.id)
                                    },
                                    onAddToQueue = { track -> viewModel.addToQueue(track) },
                                    onPlayNextTrack = { track -> viewModel.addToQueueNext(track) },
                                    onPlaylistClick = { playlist -> viewModel.navigateToPlaylist(playlist.id) },
                                    onAddToPlaylist = { track -> viewModel.showAddToPlaylistDialog(track) },
                                    onPlayPlaylist = { playlist ->
                                        if (playlist.tracks.isNotEmpty()) {
                                            viewModel.recordPlaylistPlay(playlist.id)
                                            viewModel.playQueue(playlist.tracks, 0, activityContext.getString(R.string.main_context_playlist_fmt, playlist.name))
                                        }
                                        viewModel.navigateToPlaylist(playlist.id)
                                    },
                                    spotifyPlaylistImporter = viewModel.spotifyPlaylistImporter,
                                    followedArtists = followedArtists,
                                    onFollowedArtistClick = { artist ->
                                        val id = artist.browseId ?: artist.channelId
                                        if (id != null) viewModel.navigateToYouTubeArtist(id, artist.name)
                                    },
                                    onPlayAllHistory = {
                                        if (history.isNotEmpty())
                                            viewModel.playQueue(history, 0, mainContextHistory)
                                    },
                                    onShuffleHistory = {
                                        if (history.isNotEmpty())
                                            viewModel.playQueue(history.shuffled(), 0, mainContextHistory)
                                    },
                                    isOnline = isOnline,
                                    downloadedTracks = offlineTracks,
                                    savedMixes = savedMixes,
                                    onMixClick = { mix -> viewModel.navigateToPlaylist(mix.id) },
                                    onPlaySongs = { name, songs, index ->
                                        viewModel.playQueue(songs, index, activityContext.getString(R.string.main_context_playlist_fmt, name))
                                    },
                                    onSaveSongs = { name, songs -> viewModel.createPlaylistWithTracks(name, songs) },
                                    onOpenArtist = viewModel::openArtist,
                                    onPlayDownloads = { tracks ->
                                        if (tracks.isNotEmpty()) viewModel.playQueue(tracks, 0, mainContextDownloaded)
                                    },
                                    onShuffleDownloads = { tracks ->
                                        if (tracks.isNotEmpty()) viewModel.playQueue(tracks.shuffled(), 0, mainContextDownloaded)
                                    },
                                    onReorderFavorites = { from, to ->
                                        viewModel.reorderFavorites(from, to)
                                    },
                                    sourceActions = trackSourceActions
                                )
                            }

                            NavigationTab.CHAT -> {
                                org.sonora.android.ui.chat.ChatScreen(
                                    currentTrack = playbackState.currentTrack,
                                    onPlayTrack = { track -> viewModel.playTrack(track, mainContextSearch) },
                                    onPlayAll = { tracks -> viewModel.playQueue(tracks, 0, mainContextSearch) },
                                    onPlayList = { tracks, index -> viewModel.playQueue(tracks, index, mainContextSearch) },
                                    onSavePlaylist = { shared -> viewModel.createPlaylistWithTracks(shared.name, shared.tracks, coverUrl = shared.cover) },
                                    myPlaylists = playlists,
                                    onOpenArtist = { artist ->
                                        // A YouTube Music artist page id (UC + 22 characters); anything
                                        // else is found by name, as the artist credits do.
                                        if (Regex("^UC[A-Za-z0-9_-]{22}$").matches(artist.id)) viewModel.navigateToYouTubeArtist(artist.id, artist.name)
                                        else viewModel.openArtistByName(artist.name)
                                    }
                                )
                            }

                            NavigationTab.SETTINGS, NavigationTab.DIAGNOSTICS -> {
                                SettingsScreen(
                                    currentThemeStyle = currentThemeStyle,
                                    onThemeStyleChange = { style -> viewModel.setThemeStyle(style) },
                                    appearanceMode = appearanceMode,
                                    onAppearanceModeChange = { mode -> viewModel.setAppearanceMode(mode) },
                                    reduceMotion = reduceMotion,
                                    onReduceMotionChange = { enabled -> viewModel.setReduceMotion(enabled) },
                                    ambientRotationEnabled = ambientRotationEnabled,
                                    onAmbientRotationChange = { enabled -> viewModel.setAmbientRotationEnabled(enabled) },
                                    crossfadeSeconds = crossfadeSeconds,
                                    onCrossfadeSecondsChange = { seconds -> viewModel.setCrossfadeSeconds(seconds) },
                                    automixEnabled = automixEnabled,
                                    onAutomixChange = { enabled -> viewModel.setAutomixEnabled(enabled) },
                                    automixStyle = automixStyle,
                                    djVoiceName = djVoiceName,
                                    djVoices = djVoices,
                                    onDjVoiceChange = viewModel::setDjVoiceName,
                                    onLoadDjVoices = viewModel::loadDjVoices,
                                    onPreviewDjVoice = viewModel::previewDjVoice,
                                    djLanguage = viewModel.djLanguage(),
                                    piperStatus = piperStatus,
                                    onDownloadPiperVoice = viewModel::downloadPiperVoice,
                                    onDeletePiperVoice = viewModel::deletePiperVoice,
                                    onAutomixStyleChange = { style -> viewModel.setAutomixStyle(style) },
                                    liquidGlass = isLiquidGlassEnabled,
                                    onLiquidGlassChange = { enabled -> viewModel.setLiquidGlass(enabled) },
                                    currentAudioQuality = audioQuality,
                                    onAudioQualityChange = { q -> viewModel.setAudioQuality(q) },
                                    downloadQuality = downloadQuality,
                                    onDownloadQualityChange = { q -> viewModel.setDownloadQuality(q) },
                                    downloadWifiOnly = downloadWifiOnly,
                                    onDownloadWifiOnlyChange = { e -> viewModel.setDownloadWifiOnly(e) },
                                    downloadLyrics = downloadLyrics,
                                    onDownloadLyricsChange = { e -> viewModel.setDownloadLyrics(e) },
                                    onOpenOfflineLyrics = { viewModel.navigateToOfflineLyrics() },
                                    downloadsSizeBytes = downloadsSizeBytes,
                                    onClearDownloads = { viewModel.clearDownloads() },
                                    isAutoplayEnabled = isAutoplayEnabled,
                                    onAutoplayChange = { a -> viewModel.setAutoplayEnabled(a) },
                                    cacheSizeBytes = cacheSizeBytes,
                                    onClearCacheClick = { viewModel.clearAudioCache() },
                                    healthList = healthList,
                                    isRefreshingApis = isRefreshingHealth,
                                    onRefreshApisClick = { viewModel.refreshHealth() },
                                    onViewDiagnosticsClick = { viewModel.navigateToDiagnostics() },
                                    onBackClick = { viewModel.closeSettings() },
                                    showBack = true,
                                    onOpenEqualizerClick = { viewModel.openEqualizerDialog() },
                                    equalizerState = equalizerState,
                                    translateLyrics = translateLyrics,
                                    onTranslateLyricsChange = { e -> viewModel.setTranslateLyrics(e) },
                                    translationTargetLang = translationTargetLang,
                                    onTranslationTargetLangChange = { l -> viewModel.setTranslationTargetLang(l) },
                                    lyricsHighlightMode = lyricsHighlightMode,
                                    onLyricsHighlightModeChange = { mode -> viewModel.setLyricsHighlightMode(mode) },
                                    lyricsProviderMusixmatch = lyricsProviderMusixmatch,
                                    onLyricsProviderMusixmatchChange = { e -> viewModel.setLyricsProviderMusixmatch(e) },
                                    lyricsProviderLrclib = lyricsProviderLrclib,
                                    onLyricsProviderLrclibChange = { e -> viewModel.setLyricsProviderLrclib(e) },
                                    lyricsSources = lyricsSources,
                                    lyricsSourceOrder = lyricsSourceOrder,
                                    prioritizeSyllableSync = prioritizeSyllableSync,
                                    paxsenixApiKey = paxsenixApiKey,
                                    onLyricsSourceEnabledChange = { source, enabled ->
                                        viewModel.setLyricsSourceEnabled(source, enabled)
                                    },
                                    onLyricsSourceOrderChange = { order -> viewModel.setLyricsSourceOrder(order) },
                                    onPrioritizeSyllableSyncChange = { enabled ->
                                        viewModel.setPrioritizeSyllableSync(enabled)
                                    },
                                    onPaxsenixApiKeyChange = { key -> viewModel.setPaxsenixApiKey(key) },
                                    onResetLyricsSources = { viewModel.resetLyricsSources() },
                                    onClearTranslationModels = { viewModel.clearTranslationModels() },
                                    appLanguage = appLanguage,
                                    onAppLanguageChange = { tag ->
                                        viewModel.setAppLanguage(tag)
                                        (activityContext as? Activity)?.recreate()
                                    },
                                    homeCountryCode = homeCountry.code,
                                    onHomeCountryChange = { code -> viewModel.setHomeCountry(code) },
                                    accentColor = accentColor,
                                    onAccentColorChange = { argb -> viewModel.setAccentColor(argb) },
                                    sourcePreference = sourcePreference,
                                    onSourcePreferenceChange = { src -> viewModel.setSourcePreference(src) }
                                )
                            }
                                }
                            }
                        }
                    }

                    is ScreenDestination.ArtistDetail -> {
                        ArtistDetailScreen(
                            artist = selectedArtist,
                            topTracks = artistTopTracks,
                            albums = artistAlbums,
                            isLoading = isLoadingArtistDetail,
                            errorMessage = artistDetailError,
                            playbackState = homePlaybackState,
                            isFavorite = favoriteLookup,
                            onBackClick = { viewModel.navigateBack() },
                            onTrackClick = { track -> viewModel.playTrack(track, activityContext.getString(R.string.main_context_popular_tracks_fmt, selectedArtist?.name ?: track.artist)) },
                            onFavoriteToggle = { track -> viewModel.toggleFavorite(track) },
                            onPlayAllTracks = { viewModel.playQueue(artistTopTracks, 0, activityContext.getString(R.string.main_context_popular_tracks_fmt, selectedArtist?.name.orEmpty())) },
                            onShuffleTracks = { viewModel.playQueue(artistTopTracks.shuffled(), 0, activityContext.getString(R.string.main_context_popular_tracks_fmt, selectedArtist?.name.orEmpty())) },
                            onAlbumClick = { albumId -> viewModel.navigateToAlbum(albumId) },
                            onRetry = { viewModel.loadArtistDetail(dest.artistId) },
                            onAddToQueue = { track -> viewModel.addToQueue(track) },
                                    onPlayNextTrack = { track -> viewModel.addToQueueNext(track) },
                            onAddToPlaylist = { track -> viewModel.showAddToPlaylistDialog(track) },
                            sourceActions = trackSourceActions
                        )
                    }

                    is ScreenDestination.AlbumDetail -> {
                        AlbumDetailScreen(
                            album = selectedAlbum,
                            tracks = albumTracks,
                            isLoading = isLoadingAlbumDetail,
                            errorMessage = albumDetailError,
                            currentTrackId = collectionCurrentTrackId,
                            isPlaying = playbackState.isPlaying,
                            isFavorite = favoriteLookup,
                            onBackClick = { viewModel.navigateBack() },
                            onTrackClick = { track, index ->
                                val alb = selectedAlbum
                                if (alb != null) {
                                    viewModel.playAlbum(alb, albumTracks, index)
                                } else {
                                    viewModel.playTrack(track)
                                }
                            },
                            onPlayAlbum = {
                                selectedAlbum?.let { viewModel.playAlbum(it, albumTracks, 0) }
                            },
                            onShuffleAlbum = {
                                selectedAlbum?.let { viewModel.playAlbum(it, albumTracks.shuffled(), 0) }
                            },
                            onFavoriteToggle = { track -> viewModel.toggleFavorite(track) },
                            onRetry = { viewModel.loadAlbumDetail(dest.albumId) },
                            onAddToQueue = { track -> viewModel.addToQueue(track) },
                                    onPlayNextTrack = { track -> viewModel.addToQueueNext(track) },
                            onAddToPlaylist = { track -> viewModel.showAddToPlaylistDialog(track) },
                            onAddCollectionToQueue = {
                                if (albumTracks.isNotEmpty()) viewModel.addToQueue(albumTracks)
                            },
                            downloadProgress = albumDownloadProgress,
                            onToggleCollectionDownload = {
                                if (albumTracks.isNotEmpty()) viewModel.toggleCollectionDownload(albumTracks)
                            },
                            sourceActions = trackSourceActions
                        )
                    }

                    is ScreenDestination.Diagnostics -> {
                        DiagnosticsScreen(
                            healthList = healthList,
                            isRefreshing = isRefreshingHealth,
                            onRefreshAll = { viewModel.refreshHealth() },
                            onBackClick = { viewModel.navigateBack() }
                        )
                    }

                    is ScreenDestination.OfflineLyrics -> {
                        OfflineLyricsScreen(
                            downloads = appDownloadedTracks,
                            lyricsStates = offlineLyricsStates,
                            sourceForTrack = { track -> viewModel.lyricsSourceForTrack(track) },
                            onBackClick = { viewModel.navigateBack() },
                            onDownloadLyrics = { track, source ->
                                viewModel.downloadLyricsFor(track, source)
                            },
                            onRemoveLyrics = { track -> viewModel.removeOfflineLyrics(track) },
                            onDownloadMissing = {
                                viewModel.downloadMissingLyrics(appDownloadedTracks)
                            },
                            onLoadStates = { viewModel.loadOfflineLyricsStates() },
                        )
                    }

                    is ScreenDestination.PlaylistDetail -> {
                        val activePlaylist = playlists.firstOrNull { it.id == dest.playlistId }
                            ?: savedMixPlaylists.firstOrNull { it.id == dest.playlistId }
                        val isAutoPlaylist = activePlaylist?.id == MusicRepository.PLAYLIST_ON_REPEAT_ID
                        val activePlaylistDownloadProgress = remember(activePlaylist?.tracks, downloadStates) {
                            aggregateDownloadProgress(activePlaylist?.tracks.orEmpty(), downloadStates)
                        }
                        val mixModel = viewModel.playlistMix
                        val playlistMixes by mixModel.mixes.collectAsState()
                        val mixInfo by mixModel.trackInfo.collectAsState()
                        val mixProgress by mixModel.progress.collectAsState()
                        var editingTransition by remember { mutableStateOf(false) }
                        var reorderSuggestion by remember { mutableStateOf<List<Track>?>(null) }
                        LaunchedEffect(activePlaylist?.id, activePlaylist?.tracks) {
                            activePlaylist?.let { mixModel.open(it) }
                        }
                        val mixUi = if (activePlaylist == null || isAutoPlaylist) null else {
                            val mixed = playlistMixes[activePlaylist.id]?.enabled == true
                            val progressHere = mixProgress?.takeIf { it.playlistId == activePlaylist.id }
                            PlaylistMixUiState(
                                mixed = mixed,
                                progress = progressHere,
                                info = mixInfo,
                                transitionFor = { from, to ->
                                    playlistMixes[activePlaylist.id]?.transition(from.id, to.id) ?: MixTransition.AUTO
                                },
                                onToggle = {
                                    if (mixed || activePlaylist.tracks.size >= 2) mixModel.setMixed(activePlaylist, !mixed)
                                },
                                onSmartReorder = {
                                    val suggestion = if (progressHere == null) mixModel.suggestOrder(activePlaylist) else null
                                    when {
                                        suggestion != null -> reorderSuggestion = suggestion
                                        progressHere != null || !mixModel.knowsAll(activePlaylist) -> Toast.makeText(
                                            activityContext, R.string.playlist_mixing_reorder_not_ready, Toast.LENGTH_SHORT
                                        ).show()
                                        else -> Toast.makeText(
                                            activityContext, R.string.playlist_mixing_reorder_not_needed, Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                },
                                onEditTransition = { index ->
                                    mixModel.openEditor(activePlaylist, index)
                                    editingTransition = true
                                },
                            )
                        }
                        if (editingTransition) {
                            TransitionEditorDialog(mixModel) {
                                mixModel.closeEditor()
                                editingTransition = false
                            }
                        }
                        reorderSuggestion?.let { suggestion ->
                            SmartReorderDialog(
                                suggested = suggestion,
                                info = mixInfo,
                                onApply = {
                                    activePlaylist?.let { mixModel.applyOrder(it, suggestion) }
                                    reorderSuggestion = null
                                    Toast.makeText(activityContext, R.string.playlist_mixing_reorder_done, Toast.LENGTH_SHORT).show()
                                },
                                onDismiss = { reorderSuggestion = null },
                            )
                        }
                        PlaylistDetailScreen(
                            playlist = activePlaylist,
                            onSendToChat = { activePlaylist?.let { sendToChat = it } },
                            currentTrackId = collectionCurrentTrackId,
                            isPlaying = playbackState.isPlaying,
                            isFavorite = favoriteLookup,
                            onBackClick = { viewModel.navigateBack() },
                            onTrackClick = { track, index ->
                                if (activePlaylist != null && activePlaylist.tracks.isNotEmpty()) {
                                    viewModel.recordPlaylistPlay(activePlaylist.id)
                                    viewModel.playQueue(activePlaylist.tracks, index, activityContext.getString(R.string.main_context_playlist_fmt, activePlaylist.name))
                                } else {
                                    viewModel.playTrack(track, mainContextPlaylist)
                                }
                            },
                            onPlayPlaylist = {
                                activePlaylist?.let { pl ->
                                    if (pl.tracks.isNotEmpty()) {
                                        viewModel.recordPlaylistPlay(pl.id)
                                        viewModel.playQueue(pl.tracks, 0, activityContext.getString(R.string.main_context_playlist_fmt, pl.name))
                                    }
                                }
                            },
                            onShufflePlaylist = {
                                activePlaylist?.let { pl ->
                                    if (pl.tracks.isNotEmpty()) {
                                        viewModel.recordPlaylistPlay(pl.id)
                                        viewModel.playQueue(pl.tracks.shuffled(), 0, activityContext.getString(R.string.main_context_playlist_fmt, pl.name))
                                    }
                                }
                            },
                            onFavoriteToggle = { track -> viewModel.toggleFavorite(track) },
                            onTogglePlaylistDownload = {
                                activePlaylist?.let { pl -> viewModel.togglePlaylistDownload(pl) }
                            },
                            playlistDownloadProgress = activePlaylistDownloadProgress,
                            onRemoveTrack = { trackId ->
                                activePlaylist?.let { pl ->
                                    viewModel.removeTrackFromPlaylist(pl.id, trackId)
                                }
                            },
                            onDeletePlaylist = if (isAutoPlaylist) null else {
                                {
                                    activePlaylist?.let { pl ->
                                        viewModel.deletePlaylist(pl.id)
                                        viewModel.navigateBack()
                                    }
                                }
                            },
                            onRenamePlaylist = if (isAutoPlaylist) null else { newName, newDesc ->
                                activePlaylist?.let { pl ->
                                    viewModel.updatePlaylist(pl.id, newName, newDesc)
                                }
                            },
                            onUpdatePlaylist = if (isAutoPlaylist) null else { newName, newDesc, newCover ->
                                activePlaylist?.let { pl ->
                                    viewModel.updatePlaylist(pl.id, newName, newDesc, newCover)
                                }
                            },
                            onMoveTrack = if (isAutoPlaylist) null else { from, to ->
                                activePlaylist?.let { pl ->
                                    viewModel.reorderPlaylist(pl.id, from, to)
                                }
                            },
                            onAddToPlaylist = { track ->
                                viewModel.showAddToPlaylistDialog(track)
                            },
                            onAddToQueue = { track ->
                                viewModel.addToQueue(track)
                            },
                            onAddCollectionToQueue = {
                                activePlaylist?.tracks?.takeIf { it.isNotEmpty() }?.let(viewModel::addToQueue)
                            },
                            onDiscoverTracks = if (isAutoPlaylist) null else {
                                {
                                    viewModel.onSearchQueryChange("")
                                    viewModel.selectTab(NavigationTab.SEARCH)
                                    viewModel.requestSearchFocus()
                                }
                            },
                            readOnly = isAutoPlaylist,
                            onPlayNextTrack = { track ->
                                viewModel.addToQueueNext(track)
                            },
                            sourceActions = trackSourceActions,
                            mixUi = mixUi
                        )
                    }

                    is ScreenDestination.MixDetail -> {
                        val mix = mixes.firstOrNull { it.id == dest.mixId }
                        val liveTracks = mix?.tracks.orEmpty()
                        val snapshotTracks = mix?.savedTracks.orEmpty()
                        val tracks = if (dest.fromLibrary) {
                            snapshotTracks.ifEmpty { liveTracks }
                        } else {
                            liveTracks
                        }
                        val contextLabel = activityContext.getString(
                            R.string.main_context_mix_fmt,
                            mix?.name.orEmpty()
                        )
                        val mixDownloadProgress = remember(tracks, downloadStates) {
                            aggregateDownloadProgress(tracks, downloadStates)
                        }
                        val mixPlaylist = mix?.let {
                            Playlist(
                                id = it.id,
                                name = it.name,
                                description = null,
                                coverUrl = if (dest.fromLibrary) it.savedCoverUrl else it.coverUrl,
                                tracks = tracks,
                                createdAt = it.updatedAt,
                                updatedAt = it.updatedAt
                            )
                        }
                        PlaylistDetailScreen(
                            playlist = mixPlaylist,
                            onSendToChat = { mixPlaylist?.let { sendToChat = it } },
                            currentTrackId = collectionCurrentTrackId,
                            isPlaying = playbackState.isPlaying,
                            isFavorite = favoriteLookup,
                            onBackClick = { viewModel.navigateBack() },
                            onTrackClick = { _, index ->
                                if (tracks.isNotEmpty()) {
                                    viewModel.playQueue(tracks, index, contextLabel)
                                }
                            },
                            onPlayPlaylist = {
                                if (tracks.isNotEmpty()) viewModel.playQueue(tracks, 0, contextLabel)
                            },
                            onShufflePlaylist = {
                                if (tracks.isNotEmpty()) viewModel.playQueue(tracks.shuffled(), 0, contextLabel)
                            },
                            onFavoriteToggle = { track -> viewModel.toggleFavorite(track) },
                            onRemoveTrack = {},
                            onAddToPlaylist = { track -> viewModel.showAddToPlaylistDialog(track) },
                            onAddToQueue = { track -> viewModel.addToQueue(track) },
                            onPlayNextTrack = { track -> viewModel.addToQueueNext(track) },
                            onAddCollectionToQueue = {
                                tracks.takeIf { it.isNotEmpty() }?.let(viewModel::addToQueue)
                            },
                            onTogglePlaylistDownload = {
                                tracks.takeIf { it.isNotEmpty() }?.let(viewModel::toggleCollectionDownload)
                            },
                            playlistDownloadProgress = mixDownloadProgress,
                            readOnly = true,
                            isMix = true,
                            mixSaved = mix?.isSaved == true,
                            mixFromLibrary = dest.fromLibrary,
                            mixSavedAt = mix?.savedAt,
                            onSaveMix = { mix?.let { viewModel.saveMixToLibrary(it.id) } },
                            onRemoveMix = {
                                mix?.let { viewModel.removeMixFromLibrary(it.id) }
                                if (dest.fromLibrary) viewModel.navigateBack()
                            },
                            sourceActions = trackSourceActions
                        )
                    }

                    is ScreenDestination.YouTubeArtistPage -> {
                        val detail = selectedYtArtist
                        val artist = detail?.artist
                        YouTubeDetailScreen(
                            headerTitle = artist?.name ?: dest.name.orEmpty(),
                            headerSubtitle = artist?.audience(),
                            coverUrl = artist?.thumbnailUrl,
                            tracks = detail?.topTracks.orEmpty(),
                            albums = detail?.albums.orEmpty(),
                            singlesOrEps = detail?.singlesOrEps.orEmpty(),
                            videos = detail?.videos.orEmpty(),
                            immersiveHero = true,
                            onAlbumClick = { album ->
                                album.detailId?.let { viewModel.navigateToYouTubeAlbum(it, album.title) }
                            },
                            isLoading = isLoadingYtDetail,
                            errorMessage = ytDetailError,
                            currentTrackId = collectionCurrentTrackId,
                            isPlaying = playbackState.isPlaying,
                            isFavorite = favoriteLookup,
                            onBackClick = { viewModel.navigateBack() },
                            onTrackClick = { track, index ->
                                val list = detail?.topTracks.orEmpty()
                                if (list.isNotEmpty()) viewModel.playQueue(list, index, activityContext.getString(R.string.main_context_artist_fmt, artist?.name.orEmpty()))
                                else viewModel.playTrack(track, mainContextYoutubeMusic)
                            },
                            onVideoClick = { video ->
                                viewModel.playTrack(
                                    video,
                                    activityContext.getString(R.string.main_context_artist_fmt, artist?.name.orEmpty())
                                )
                            },
                            onFavoriteToggle = { track -> viewModel.toggleFavorite(track) },
                            onPlayAll = { detail?.let { viewModel.playQueue(it.topTracks, 0, activityContext.getString(R.string.main_context_artist_fmt, artist?.name.orEmpty())) } },
                            onShuffle = { detail?.let { viewModel.playQueue(it.topTracks.shuffled(), 0, activityContext.getString(R.string.main_context_artist_fmt, artist?.name.orEmpty())) } },
                            onRetry = { viewModel.loadYouTubeArtistDetail(dest.browseId) },
                            isFollowing = if (artist != null) viewModel.isFollowingArtist(artist, followedArtists) else null,
                            onToggleFollow = if (artist != null) ({ viewModel.toggleFollowArtist(artist) }) else null,
                            onShowAllTracks = if (detail?.hasAllSongs == true) {
                                {
                                    viewModel.navigateToYouTubeArtistSongs(
                                        detail.songsBrowseId!!,
                                        detail.songsBrowseParams
                                    )
                                }
                            } else null,
                            onAddToQueue = { track -> viewModel.addToQueue(track) },
                                    onPlayNextTrack = { track -> viewModel.addToQueueNext(track) },
                            onAddToPlaylist = { track -> viewModel.showAddToPlaylistDialog(track) },
                            sourceActions = trackSourceActions
                        )
                    }

                    is ScreenDestination.YouTubeArtistSongsPage -> {
                        val page = selectedYtSongs
                        YouTubeSongsScreen(
                            title = dest.title ?: stringResource(R.string.main_popular_tracks_title),
                            tracks = page?.tracks.orEmpty(),
                            isLoading = isLoadingYtSongs,
                            errorMessage = ytSongsError,
                            hasMore = !page?.continuation.isNullOrBlank(),
                            playbackState = homePlaybackState,
                            isFavorite = favoriteLookup,
                            onBackClick = { viewModel.navigateBack() },
                            onTrackClick = { track, index ->
                                val list = page?.tracks.orEmpty()
                                if (list.isNotEmpty()) viewModel.playQueue(list, index, mainContextYoutubeMusic)
                                else viewModel.playTrack(track, mainContextYoutubeMusic)
                            },
                            onFavoriteToggle = { track -> viewModel.toggleFavorite(track) },
                            onLoadMore = { viewModel.loadMoreYouTubeArtistSongs() },
                            onAddToQueue = { track -> viewModel.addToQueue(track) },
                                    onPlayNextTrack = { track -> viewModel.addToQueueNext(track) },
                            onAddToPlaylist = { track -> viewModel.showAddToPlaylistDialog(track) },
                            sourceActions = trackSourceActions
                        )
                    }

                    is ScreenDestination.YouTubeAlbumPage -> {
                        val detail = selectedYtAlbum
                        val album = detail?.album
                        val ytAlbumTracks = detail?.tracks.orEmpty()
                        val ytAlbumDownloadProgress = remember(ytAlbumTracks, downloadStates) {
                            aggregateDownloadProgress(ytAlbumTracks, downloadStates)
                        }
                        YouTubeDetailScreen(
                            headerTitle = album?.title ?: dest.title.orEmpty(),
                            headerSubtitle = listOfNotNull(
                                album?.type?.takeIf { it.isNotBlank() },
                                album?.artist?.takeIf { it.isNotBlank() },
                                album?.year?.takeIf { it.isNotBlank() },
                                album?.trackCount?.let { activityContext.getString(R.string.main_track_count, it) }
                            ).joinToString(" • ").ifBlank { null },
                            coverUrl = album?.thumbnailUrl,
                            tracks = ytAlbumTracks,
                            isLoading = isLoadingYtDetail,
                            errorMessage = ytDetailError,
                            currentTrackId = collectionCurrentTrackId,
                            isPlaying = playbackState.isPlaying,
                            isFavorite = favoriteLookup,
                            onBackClick = { viewModel.navigateBack() },
                            onTrackClick = { track, index ->
                                if (ytAlbumTracks.isNotEmpty()) viewModel.playQueue(ytAlbumTracks, index, activityContext.getString(R.string.main_context_album_fmt, album?.title.orEmpty()))
                                else viewModel.playTrack(track, mainContextYoutubeMusic)
                            },
                            onFavoriteToggle = { track -> viewModel.toggleFavorite(track) },
                            onPlayAll = { detail?.let { viewModel.playQueue(it.tracks, 0, activityContext.getString(R.string.main_context_album_fmt, album?.title.orEmpty())) } },
                            onShuffle = { detail?.let { viewModel.playQueue(it.tracks.shuffled(), 0, activityContext.getString(R.string.main_context_album_fmt, album?.title.orEmpty())) } },
                            onRetry = { viewModel.loadYouTubeAlbumDetail(dest.browseId) },
                            onAddToQueue = { track -> viewModel.addToQueue(track) },
                                    onPlayNextTrack = { track -> viewModel.addToQueueNext(track) },
                            onAddToPlaylist = { track -> viewModel.showAddToPlaylistDialog(track) },
                            collectionArtist = album?.artist,
                            showTrackArtwork = true,
                            showTrackNumbers = true,
                            downloadProgress = ytAlbumDownloadProgress,
                            onToggleCollectionDownload = {
                                ytAlbumTracks.takeIf { it.isNotEmpty() }?.let(viewModel::toggleCollectionDownload)
                            },
                            onAddCollectionToQueue = {
                                ytAlbumTracks.takeIf { it.isNotEmpty() }?.let(viewModel::addToQueue)
                            },
                            sourceActions = trackSourceActions
                        )
                    }

                    is ScreenDestination.YouTubePlaylistPage -> {
                        val detail = selectedYtPlaylist
                        val playlist = detail?.playlist
                        val ytPlaylistTracks = detail?.tracks.orEmpty()
                        val ytPlaylistDownloadProgress = remember(ytPlaylistTracks, downloadStates) {
                            aggregateDownloadProgress(ytPlaylistTracks, downloadStates)
                        }
                        YouTubeDetailScreen(
                            headerTitle = playlist?.title ?: dest.title.orEmpty(),
                            headerSubtitle = listOfNotNull(
                                playlist?.author?.takeIf { it.isNotBlank() },
                                playlist?.trackCount?.let { activityContext.getString(R.string.main_track_count, it) }
                            ).joinToString(" • ").ifBlank { null },
                            coverUrl = playlist?.thumbnailUrl,
                            tracks = ytPlaylistTracks,
                            isLoading = isLoadingYtDetail,
                            errorMessage = ytDetailError,
                            currentTrackId = collectionCurrentTrackId,
                            isPlaying = playbackState.isPlaying,
                            isFavorite = favoriteLookup,
                            onBackClick = { viewModel.navigateBack() },
                            onTrackClick = { track, index ->
                                if (ytPlaylistTracks.isNotEmpty()) viewModel.playQueue(ytPlaylistTracks, index, activityContext.getString(R.string.main_context_playlist_fmt, playlist?.title.orEmpty()))
                                else viewModel.playTrack(track, mainContextYoutubeMusic)
                            },
                            onFavoriteToggle = { track -> viewModel.toggleFavorite(track) },
                            onPlayAll = { viewModel.withWholeYouTubePlaylist { viewModel.playQueue(it, 0, activityContext.getString(R.string.main_context_playlist_fmt, playlist?.title.orEmpty())) } },
                            onShuffle = { viewModel.withWholeYouTubePlaylist { viewModel.playQueue(it.shuffled(), 0, activityContext.getString(R.string.main_context_playlist_fmt, playlist?.title.orEmpty())) } },
                            onRetry = { viewModel.loadYouTubePlaylistDetail(dest.playlistId, dest.title) },
                            onAddToQueue = { track -> viewModel.addToQueue(track) },
                                    onPlayNextTrack = { track -> viewModel.addToQueueNext(track) },
                            onAddToPlaylist = { track -> viewModel.showAddToPlaylistDialog(track) },
                            downloadProgress = ytPlaylistDownloadProgress,
                            onToggleCollectionDownload = { viewModel.withWholeYouTubePlaylist(viewModel::toggleCollectionDownload) },
                            onAddCollectionToQueue = { viewModel.withWholeYouTubePlaylist { viewModel.addToQueue(it) } },
                            sourceActions = trackSourceActions,
                            onSaveToLibrary = {
                                val id = dest.playlistId
                                if (savingYtPlaylistId == null) {
                                    savingYtPlaylistId = id
                                    uiScope.launch {
                                        val result = viewModel.importYouTubePlaylist(id)
                                        savingYtPlaylistId = null
                                        result.fold(
                                            onSuccess = { pl ->
                                                snackbarHostState.showSnackbar(
                                                    activityContext.getString(R.string.main_playlist_saved, pl.name, pl.tracks.size)
                                                )
                                            },
                                            onFailure = { err ->
                                                snackbarHostState.showSnackbar(
                                                    activityContext.plainWords(err, R.string.main_import_failed)
                                                )
                                            }
                                        )
                                    }
                                }
                            },
                            isSavingToLibrary = savingYtPlaylistId == dest.playlistId
                        )
                    }
                }
                }
                }
            }
            }
        }
        }

        // The player, mini player, queue and sheets are rendered outside the Scaffold
        // provider above, so expose the download state/actions to them as well.
        CompositionLocalProvider(
            LocalDownloadUi provides downloadUi,
            LocalTrackContextMenu provides trackMenuController,
            LocalAppBackdrop provides appBackdrop,
            LocalLiquidGlassEnabled provides glassActive,
            LocalPlayerMorph provides playerMorph
        ) {

        // Shared-element host for the mini player ⇄ full player morph.
        SharedTransitionLayout {
            val sharedScope = this
            Box(modifier = Modifier.fillMaxSize()) {
        // Floating Liquid Glass bottom chrome overlay (rendered outside the Scaffold so
        // content scrolls behind it; lists keep clear via LocalBottomChromeInset).
        // It slides away while a chat conversation is open (its composer owns the bottom).
        AnimatedVisibility(
            visible = !chatFullScreen,
            enter = motionTx.riseFromBottom(),
            exit = motionTx.sinkToBottom(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            val track = playbackState.currentTrack
            if (glassActive) {
                LiquidGlassChrome(
                    navItems = navItems,
                    currentTab = currentTab,
                    isTabActive = currentDestination is ScreenDestination.TabContent,
                    onSelect = selectTab,
                    playbackState = playbackState,
                    isFavorite = isCurrentFavorite,
                    isInline = glassScrollState.isInline,
                    onExpandChrome = { glassScrollState.expand() },
                    onPlayPause = { viewModel.togglePlayPause() },
                    onSkipNext = { viewModel.playNext() },
                    onSkipPrevious = { viewModel.playPrevious() },
                    onFavoriteToggle = { track?.let { viewModel.toggleFavorite(it) } },
                    onOpenPlayer = openFullPlayer,
                    onPullStart = beginPlayerPull,
                    onPull = updatePlayerPull,
                    onPullRelease = releasePlayerPull,
                    sharedTransitionScope = sharedScope,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 2.dp)
                )
            } else {
                val activeJam by org.sonora.android.chat.ChatJamManager.session.collectAsState()
                org.sonora.android.ui.chat.MinimizedCallBottomPill(
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
                )
                AnimatedVisibility(
                    visible = (track != null || activeJam.isActive) && (!isPlayerExpanded || playerDragSession),
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    if (track != null) {
                        MiniPlayer(
                            track = track,
                            isPlaying = playbackState.isPlaying,
                            isLoading = playbackState.isLoading,
                            positionMs = playbackState.positionMs,
                            durationMs = playbackState.durationMs,
                            isFavorite = isCurrentFavorite,
                            onPlayPause = { viewModel.togglePlayPause() },
                            onSkipNext = { viewModel.playNext() },
                            onSkipPrevious = { viewModel.playPrevious() },
                            onFavoriteToggle = { viewModel.toggleFavorite(track) },
                            onClick = openFullPlayer,
                            onPullStart = beginPlayerPull,
                            onPull = updatePlayerPull,
                            onPullRelease = releasePlayerPull,
                            modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                            sharedTransitionScope = sharedScope,
                            animatedVisibilityScope = this
                        )
                    } else if (activeJam.isActive) {
                        org.sonora.android.ui.chat.MiniPlayerJamIdlePill(
                            session = activeJam,
                            onClick = { org.sonora.android.chat.ChatJamManager.openSheet() },
                            modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
                        )
                    }
                }
                SonoraBottomNav(
                    navItems = navItems,
                    currentTab = currentTab,
                    isTabActive = currentDestination is ScreenDestination.TabContent,
                    onSelect = selectTab,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 2.dp)
                )
            }
        }
        }

        // Full player. With the glass mini player on screen a tap grows the player out of
        // its capsule and flies the cover up (and back on close); otherwise it slides.
        // A finger pull drives the player's translation directly from the drag.
        val morphReady = glassActive && !motion.reduceMotion && playerMorph.canMorph
        val morphSheet = rememberArtworkGradient(playbackState.currentTrack?.artworkUrl, LocalBackgroundScheme.current.accent).top
        AnimatedVisibility(
            visible = (isPlayerExpanded || playerDragVisible) && playbackState.currentTrack != null,
            enter = if (playerDragSession || morphReady) {
                EnterTransition.None
            } else if (motion.reduceMotion) {
                // Reduce Motion: the sheet fades in instead of sliding.
                fadeIn(MotionSpecs.enter(Durations.MICRO))
            } else {
                slideInVertically(Springs.smooth()) { fullHeight -> fullHeight }
            },
            exit = if (playerCustomExit || morphReady) {
                ExitTransition.None
            } else if (motion.reduceMotion) {
                fadeOut(MotionSpecs.exit(Durations.MICRO))
            } else {
                slideOutVertically(Springs.smooth()) { fullHeight -> fullHeight }
            }
        ) {
            val visibilityScope = this
            val track = playbackState.currentTrack
            val morph by transition.animateFloat(
                transitionSpec = { Springs.smooth() },
                label = "playerMorph"
            ) { state -> if (state == EnterExitState.Visible) 1f else 0f }
            val morphing = morphReady && !playerDragSession
            SideEffect { playerMorph.progress = if (morphing) ({ morph }) else ({ 1f }) }
            // Ambient is opaque and can stay on for hours: nothing hidden under it should recompose.
            if (track != null && !ambientCovering) {
                PlayerScreenV2(
                    playbackState = playbackState,
                    mixPoint = mixPoint,
                    isFavorite = isCurrentFavorite,
                    isDisliked = isCurrentDisliked,
                    lyrics = lyrics,
                    isLoadingLyrics = isLoadingLyrics,
                    isLyricsOpen = isLyricsOpen,
                    onPlayPause = { viewModel.togglePlayPause() },
                    onPlayNext = { viewModel.playNext() },
                    onPlayPrevious = { viewModel.playPrevious() },
                    onSeekTo = { posMs -> viewModel.seekTo(posMs) },
                    onToggleShuffle = { viewModel.toggleShuffle() },
                    onToggleRepeat = { viewModel.toggleRepeat() },
                    onToggleFavorite = { t -> viewModel.toggleFavorite(t) },
                    onToggleDislike = { t -> viewModel.toggleDislike(t) },
                    downloadProgress = downloadStates[track.id] ?: DownloadProgress(),
                    onToggleDownload = { t -> viewModel.toggleDownload(t) },
                    onAddToPlaylist = { t -> viewModel.showAddToPlaylistDialog(t) },
                    onShareTrack = { t -> trackToShare = t },
                    onToggleLyrics = { viewModel.toggleLyricsOpen() },
                    onOpenEqualizer = { viewModel.openEqualizerDialog() },
                    onOpenAmbient = { viewModel.openAmbient() },
                    onOpenParty = { viewModel.openPartySheet() },
                    onOpenAlbum = { albumId ->
                        viewModel.setPlayerExpanded(false)
                        viewModel.openAlbum(albumId)
                    },
                    onRequestTrackMetadata = viewModel::requestTrackMetadata,
                    isPartyActive = partyState.role != PartyRole.IDLE,
                    // A Party keeps everyone at the same tempo, and the host decides when it stops.
                    playbackOptions = if (partyState.role == PartyRole.IDLE) {
                        PlayerPlaybackOptions(
                            sleepTimer = sleepTimer,
                            speed = playbackSpeed,
                            onSleepMinutes = viewModel::setSleepTimer,
                            onSleepAtTrackEnd = viewModel::setSleepTimerAtTrackEnd,
                            onCancelSleep = viewModel::cancelSleepTimer,
                            onSpeed = viewModel::setPlaybackSpeed,
                        )
                    } else {
                        null
                    },
                    onArtistClick = playerArtistClick,
                    trackMetadata = trackMetadata[track.id],
                    metadataLoading = !track.provider.equals("Local", ignoreCase = true) &&
                        track.id !in trackMetadata,
                    translateLyrics = translateLyrics,
                    targetLang = translationTargetLang,
                    lyricsTranslationStatus = lyricsTranslationStatus,
                    highlightMode = lyricsHighlightMode,
                    onToggleTranslate = { enabled -> viewModel.setTranslateLyrics(enabled) },
                    onTargetLangChange = { code -> viewModel.setTranslationTargetLang(code) },
                    onHighlightModeChange = { mode -> viewModel.setLyricsHighlightMode(mode) },
                    musixmatchEnabled = lyricsProviderMusixmatch,
                    onToggleMusixmatch = { e -> viewModel.setLyricsProviderMusixmatch(e) },
                    lrclibEnabled = lyricsProviderLrclib,
                    onToggleLrclib = { e -> viewModel.setLyricsProviderLrclib(e) },
                    activeLyricsSource = activeLyricsSource,
                    lyricsSourceOrder = lyricsSourceOrder,
                    lyricsProviderStates = lyricsProviderStates,
                    onSelectLyricsSource = { source -> viewModel.selectLyricsSource(source) },
                    lyricsOffsetMs = activeLyricsOffsetMs,
                    onAdjustLyricsOffset = { delta -> viewModel.adjustLyricsOffset(delta) },
                    onResetLyricsOffset = { viewModel.resetLyricsOffset() },
                    onAddToQueue = { viewModel.addToQueue(it) },
                    onPlayNextTrack = { viewModel.addToQueueNext(it) },
                    onQueueTrackClick = { index -> viewModel.playFromQueueIndex(index) },
                    onQueueRemove = { index -> viewModel.removeFromQueue(index) },
                    onQueueClear = { viewModel.clearUpcoming() },
                    onQueueMove = { from, to -> viewModel.moveQueueItem(from, to) },
                    autoplayEnabled = isAutoplayEnabled,
                    onToggleAutoplay = { viewModel.toggleAutoplay() },
                    sourceActions = trackSourceActions,
                    sharedTransitionScope = if (playerDragSession || playerSuppressShared || morphing) {
                        null
                    } else {
                        sharedScope
                    },
                    animatedVisibilityScope = visibilityScope,
                    modifier = Modifier
                        .then(
                            if (morphing) Modifier.playerMorphClip(playerMorph, morphSheet) { morph }
                            else Modifier
                        )
                        .graphicsLayer {
                            translationY = if (playerDragSession) {
                                (1f - playerDragProgress) * size.height
                            } else {
                                0f
                            }
                        }
                )
            }
            if (morphing && track != null && !ambientCovering) {
                MorphingPlayerArtwork(track.artworkUrl, playerMorph) { morph }
            }
        }
            } // morph Box
        } // SharedTransitionLayout

        // Queue Bottom Sheet
        if (isQueueSheetOpen) {
            QueueBottomSheet(
                playbackState = playbackState,
                isOpen = isQueueSheetOpen,
                onDismissRequest = { viewModel.closeQueueSheet() },
                onTrackClick = { index -> viewModel.playFromQueueIndex(index) },
                onRemoveTrack = { index -> viewModel.removeFromQueue(index) },
                onClearQueue = { viewModel.clearUpcoming() },
                onToggleAutoplay = { viewModel.toggleAutoplay() },
                onMoveQueueItem = { from, to -> viewModel.moveQueueItem(from, to) },
                sourceActions = trackSourceActions
            )
        }

        // Party Bottom Sheet
        if (isPartySheetOpen) {
            PartyBottomSheet(
                isOpen = isPartySheetOpen,
                state = partyState,
                discovered = partyDiscovered,
                permissionsGranted = partyPermissionsGranted,
                onDismissRequest = { viewModel.closePartySheet() },
                onCreate = { viewModel.createParty() },
                onScan = { viewModel.scanForParties() },
                onStopScan = { viewModel.stopPartyScan() },
                onJoin = { endpointId -> viewModel.joinParty(endpointId) },
                onJoinByCode = { code -> viewModel.joinPartyByCode(code) },
                onLeave = { viewModel.leaveParty() },
                onToggleAllowControl = { viewModel.setPartyAllowGuestControl(it) },
                onToggleAllowQueue = { viewModel.setPartyAllowQueueAdd(it) },
                onNudgeChange = { viewModel.setPartyNudge(it) },
                onRequestPermissions = { partyPermissionLauncher.launch(PartyPermissions.required().toTypedArray()) }
            )
        }

        // Equalizer Modal Bottom Sheet
        if (isEqualizerDialogOpen) {
            EqualizerDialog(
                isOpen = isEqualizerDialogOpen,
                state = equalizerState,
                onDismissRequest = { viewModel.closeEqualizerDialog() },
                onEnabledChange = { viewModel.setEqualizerEnabled(it) },
                onPresetChange = { viewModel.setEqualizerPreset(it) },
                onBandGainChange = { band, gain -> viewModel.setEqualizerBandGain(band, gain) },
                onBassBoostChange = { viewModel.setBassBoostStrength(it) },
                onReset = { viewModel.resetEqualizer() }
            )
        }

        HeldTrackMenuHost(request = heldTrackMenu)
        pendingLocalDelete?.let { track ->
            val scheme = LocalBackgroundScheme.current
            androidx.compose.material3.AlertDialog(
                modifier = Modifier.dialogEnter(),
                onDismissRequest = { pendingLocalDelete = null },
                containerColor = org.sonora.android.ui.theme.SonoraOpaqueSurfaceCard,
                title = { Text(stringResource(R.string.track_delete_confirm_title), color = scheme.onBackground) },
                text = { Text(stringResource(R.string.track_delete_confirm_body, track.title), color = scheme.onBackgroundSecondary) },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        pendingLocalDelete = null
                        viewModel.deleteLocalDownload(track)
                    }) { Text(stringResource(R.string.track_delete_confirm_action), color = Color(0xFFE57373)) }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { pendingLocalDelete = null }) {
                        Text(stringResource(R.string.track_delete_confirm_cancel), color = scheme.onBackgroundSecondary)
                    }
                },
            )
        }
        infoTrack?.let { track ->
            TrackInfoSheet(track = track, onDismiss = { infoTrack = null })
        }

        // Share Track Dialog
        trackToShare?.let { track ->
            ShareTrackDialog(
                track = track,
                onDismiss = { trackToShare = null },
                onSendToChat = { sendTrackToChat = track }
            )
        }

        // Add to Playlist Bottom Sheet Dialog
        val currentTrackForPlaylist = trackToAddToPlaylist
        if (currentTrackForPlaylist != null) {
            AddToPlaylistDialog(
                track = currentTrackForPlaylist,
                playlists = playlists + savedMixPlaylists,
                onDismissRequest = { viewModel.hideAddToPlaylistDialog() },
                onPlaylistSelect = { targetPlaylist ->
                    // Says what happened: the sheet closes, so the change must be visible.
                    if (targetPlaylist.tracks.any { it.id == currentTrackForPlaylist.id }) {
                        viewModel.removeTrackFromPlaylist(targetPlaylist.id, currentTrackForPlaylist.id)
                        Toast.makeText(activityContext, activityContext.getString(R.string.playlist_track_removed_from, targetPlaylist.name), Toast.LENGTH_SHORT).show()
                    } else {
                        viewModel.addTrackToPlaylist(targetPlaylist.id, currentTrackForPlaylist)
                        Toast.makeText(activityContext, activityContext.getString(R.string.playlist_track_added_to, targetPlaylist.name), Toast.LENGTH_SHORT).show()
                    }
                    viewModel.hideAddToPlaylistDialog()
                },
                onCreatePlaylist = { name ->
                    viewModel.createPlaylistWithTracks(
                        name = name,
                        tracks = listOf(currentTrackForPlaylist)
                    )
                    Toast.makeText(activityContext, activityContext.getString(R.string.playlist_track_added_to, name), Toast.LENGTH_SHORT).show()
                    viewModel.hideAddToPlaylistDialog()
                }
            )
        }
        }

        // Last child, outside the providers and the morph host: covers the player and the chrome.
        AnimatedVisibility(
            visibleState = ambientTransition,
            enter = motionTx.overlayIn(),
            exit = motionTx.overlayOut()
        ) {
            AmbientScreen(
                playbackState = playbackState,
                lyrics = lyrics,
                highlightMode = lyricsHighlightMode,
                onPlayPause = { viewModel.togglePlayPause() },
                onPlayNext = { viewModel.playNext() },
                onPlayPrevious = { viewModel.playPrevious() },
                onClose = { viewModel.closeAmbient() }
            )
        }
        if (!ambientVisible) {
            // Above everything, like the system's own island: the DJ talking.
            DjIsland(state = djState, backdrop = if (glassActive) appBackdrop else null)
        }

        // Live Voice Call & Online Spotify-style Jam global overlay (incoming banner, floating pill, call screen).
        org.sonora.android.ui.chat.GlobalChatCallAndJamHost(currentTrack = playbackState.currentTrack)

        // A newer LFly on GitHub, found at launch.
        org.sonora.android.ui.components.UpdatePrompt()

        // A TikTok video shared to LFly: import its audio.
        tikTokLink?.let { link ->
            org.sonora.android.ui.components.TikTokImportDialog(link = link, onDismiss = viewModel::dismissTikTokImport)
        }
    }
}

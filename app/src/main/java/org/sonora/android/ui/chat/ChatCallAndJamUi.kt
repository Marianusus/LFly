package org.sonora.android.ui.chat

import org.sonora.android.ui.theme.rememberMotionTransitions
import org.sonora.android.ui.theme.pressScale
import org.sonora.android.ui.theme.MotionTokens
import org.sonora.android.ui.theme.MotionSpecs
import org.sonora.android.ui.theme.Durations
import org.sonora.android.ui.haptics.rememberLFlyHaptics
import org.sonora.android.ui.haptics.Haptic
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.LocalIndication
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedContent
import org.sonora.android.ui.theme.rememberContinuousFloat
import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.chat.ChatCallManager
import org.sonora.android.chat.ChatCallState
import org.sonora.android.chat.ChatCallStatus
import org.sonora.android.chat.ChatJamManager
import org.sonora.android.chat.ChatJamRole
import org.sonora.android.chat.ChatJamSession
import org.sonora.android.chat.ProfileStore
import org.sonora.android.chat.RemoteJamPreview
import org.sonora.android.chat.VoiceNotePlayer
import org.sonora.android.ui.player.v2.rememberArtworkGradient
import kotlin.math.roundToLong

private val JamSheetBg = Color(0xFF151519)
private val JamCardSurface = Color(0xFF23232A)
private val JamGreen = Color(0xFF2ED573)
private val CallRed = Color(0xFFFF4757)

/**
 * In-chat live Jam invite/status bar placed directly under the conversation header.
 */
@Composable
internal fun ChatJamBanner(
    friendName: String,
    activePreview: RemoteJamPreview?,
    activeSession: ChatJamSession,
    chatId: String,
    onJoin: () -> Unit,
    onOpenSheet: () -> Unit,
) {
    val inThisJam = activeSession.isActive && activeSession.chatId == chatId
    val showInvite = !inThisJam && activePreview != null
    if (!inThisJam && !showInvite) return

    val track = if (inThisJam) activeSession.track else activePreview?.track
    val gradient = rememberArtworkGradient(track?.artworkUrl, ChatPink)
    val dotAlpha by rememberContinuousFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        still = 1f,
        label = "jamDot"
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(
                        gradient.top.copy(alpha = 0.85f),
                        gradient.bottom.copy(alpha = 0.92f),
                    )
                )
            )
            .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
            .clickable { if (inThisJam) onOpenSheet() else onJoin() }
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        if (!track?.artworkUrl.isNullOrBlank()) {
            AsyncImage(
                model = track?.artworkUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.3f))
            )
        } else {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = 0.16f))
            ) {
                Icon(Icons.Default.Headphones, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(JamGreen.copy(alpha = dotAlpha))
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (inThisJam) stringResource(R.string.chat_jam_live_badge)
                    else stringResource(R.string.chat_jam_friend_started, friendName),
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = track?.let { "${it.title} · ${it.artist}" } ?: stringResource(R.string.chat_jam_waiting_song),
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(Color.White)
                .padding(horizontal = 14.dp, vertical = 6.dp)
        ) {
            Text(
                text = stringResource(if (inThisJam) R.string.chat_jam_open else R.string.chat_jam_join),
                color = Color(0xFF141418),
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
            )
        }
    }
}

/**
 * Spotify Jam–style Liquid Glass bottom sheet: start/join synced listening with a friend,
 * collaborate on the shared queue, adjust Bluetooth sync offset, and jump into a live voice call.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatJamSheet(
    chatId: String,
    friendUid: String,
    friendName: String,
    friendPhoto: String?,
    currentTrack: Track?,
    onDismiss: () -> Unit,
    onStartVoiceCall: () -> Unit,
) {
    val context = LocalContext.current
    val session by ChatJamManager.session.collectAsState()
    val activeJams by ChatJamManager.activeJams.collectAsState()
    val callState by ChatCallManager.state.collectAsState()
    val me by ProfileStore.me.collectAsState()
    var pickingSong by remember { mutableStateOf(false) }

    val inThisJam = session.isActive && session.chatId == chatId
    val friendHasJam = activeJams[chatId]
    val shownTrack = if (inThisJam) session.track else (friendHasJam?.track ?: currentTrack)
    val gradient = rememberArtworkGradient(shownTrack?.artworkUrl, ChatPink)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = JamSheetBg,
        contentColor = Color.White,
    ) {
        // It scrolls: on a small screen, or with the phone on its side, "End Jam" was out of reach.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Album-tinted Liquid Glass Jam Hero
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Brush.verticalGradient(listOf(gradient.top, gradient.bottom)))
                    .border(
                        BorderStroke(
                            1.dp,
                            Brush.linearGradient(listOf(Color.White.copy(alpha = 0.4f), Color.White.copy(alpha = 0.1f)))
                        ),
                        RoundedCornerShape(24.dp)
                    )
                    .padding(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.Black.copy(alpha = 0.3f))
                                .border(0.7.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(50))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (inThisJam) JamGreen else ChatPink)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(if (inThisJam) R.string.chat_jam_live_badge else R.string.chat_jam_title),
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.6.sp
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        // Overlapping listener avatars
                        Box(modifier = Modifier.width(60.dp).height(34.dp)) {
                            ProfileAvatar(
                                me?.name ?: "Me",
                                me?.photoUrl,
                                me?.uid ?: "me",
                                34.dp,
                                modifier = Modifier.align(Alignment.CenterStart)
                            )
                            ProfileAvatar(
                                friendName,
                                friendPhoto,
                                chatId,
                                34.dp,
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .border(2.dp, gradient.top, CircleShape)
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.Black.copy(alpha = 0.3f))
                        ) {
                            if (!shownTrack?.artworkUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = shownTrack?.artworkUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(Icons.Default.MusicNote, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = shownTrack?.title ?: stringResource(R.string.chat_jam_no_song),
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = shownTrack?.artist ?: stringResource(R.string.chat_jam_subtitle, friendName),
                                color = Color.White.copy(alpha = 0.78f),
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (inThisJam) {
                        val canControl = session.role == ChatJamRole.HOST || session.allowGuestControl
                        Row(
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.Black.copy(alpha = 0.28f))
                                .padding(vertical = 6.dp)
                        ) {
                            IconButton(onClick = { ChatJamManager.playPrevious() }, enabled = canControl) {
                                Icon(Icons.Default.SkipPrevious, contentDescription = stringResource(R.string.player_previous), tint = Color.White.copy(alpha = if (canControl) 1f else 0.35f), modifier = Modifier.size(28.dp))
                            }
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    .background(if (canControl) Color.White else Color.White.copy(alpha = 0.35f))
                                    .clickable(enabled = canControl) { ChatJamManager.togglePlayPause() }
                            ) {
                                Icon(
                                    imageVector = if (session.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = stringResource(if (session.isPlaying) R.string.player_pause else R.string.player_play),
                                    tint = Color(0xFF141418),
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                            IconButton(onClick = { ChatJamManager.playNext() }, enabled = canControl) {
                                Icon(Icons.Default.SkipNext, contentDescription = stringResource(R.string.player_next), tint = Color.White.copy(alpha = if (canControl) 1f else 0.35f), modifier = Modifier.size(28.dp))
                            }
                        }
                    }
                }
            }

            if (!inThisJam) {
                // Start or Join buttons
                if (friendHasJam != null) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(50))
                            .background(Brush.horizontalGradient(listOf(ChatPurple, ChatPink)))
                            .clickable { ChatJamManager.joinJam(context, chatId, friendName, friendPhoto) }
                            .padding(vertical = 14.dp)
                    ) {
                        Text(stringResource(R.string.chat_jam_join_now), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                } else {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(50))
                            .background(Brush.horizontalGradient(listOf(ChatPurple, ChatPink)))
                            .clickable { ChatJamManager.startJam(context, chatId, friendName, friendPhoto) }
                            .padding(vertical = 14.dp)
                    ) {
                        Text(stringResource(R.string.chat_jam_start), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(50))
                            .background(JamCardSurface)
                            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                            .clickable {
                                ChatJamManager.startJam(context, chatId, friendName, friendPhoto)
                                onStartVoiceCall()
                            }
                            .padding(vertical = 13.dp)
                    ) {
                        Icon(Icons.Default.Call, contentDescription = null, tint = JamGreen, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.chat_jam_start_with_call), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                }
            } else {
                // Voice call quick integration inside the live Jam
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(JamCardSurface)
                        .clickable {
                            if (callState.isActive) ChatCallManager.setMinimized(false)
                            else onStartVoiceCall()
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(JamGreen.copy(alpha = 0.2f))
                    ) {
                        Icon(Icons.Default.Call, contentDescription = null, tint = JamGreen, modifier = Modifier.size(19.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(if (callState.isActive) R.string.chat_call_in_progress else R.string.chat_jam_add_voice_call),
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                        Text(
                            text = stringResource(R.string.chat_jam_voice_sub),
                            color = Color.White.copy(alpha = 0.65f),
                            fontSize = 12.sp
                        )
                    }
                    if (callState.isActive) {
                        IconButton(onClick = { ChatCallManager.toggleMute() }) {
                            Icon(
                                imageVector = if (callState.isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                                contentDescription = stringResource(R.string.chat_call_mute),
                                tint = if (callState.isMuted) CallRed else Color.White
                            )
                        }
                    }
                }

                // Shared Collaborative Queue
                val canEditQueue = session.role == ChatJamRole.HOST || session.allowGuestControl
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.chat_jam_queue_title),
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        modifier = Modifier.weight(1f)
                    )
                    if (canEditQueue) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(ChatPink.copy(alpha = 0.22f))
                                .clickable { pickingSong = true }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, tint = ChatPink, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.chat_jam_add_song), color = ChatPink, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }

                if (session.queue.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 210.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        itemsIndexed(session.queue, key = { idx, t -> "$idx-${t.id}" }) { idx, track ->
                            val isNow = idx == session.currentIndex || track.id == session.track?.id
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isNow) Color.White.copy(alpha = 0.09f) else Color.Transparent)
                                    .clickable(enabled = canEditQueue) { ChatJamManager.playTrackInJam(track) }
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                AsyncImage(
                                    model = track.artworkUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(JamCardSurface)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        track.title,
                                        color = if (isNow) ChatPink else Color.White,
                                        fontWeight = if (isNow) FontWeight.Bold else FontWeight.Medium,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        track.artist,
                                        color = Color.White.copy(alpha = 0.65f),
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (isNow) {
                                    Icon(Icons.Default.GraphicEq, contentDescription = null, tint = ChatPink, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }

                // Host permission toggle OR Guest headphone sync offset
                if (session.role == ChatJamRole.HOST) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(JamCardSurface)
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            stringResource(R.string.chat_jam_allow_guest_control),
                            color = Color.White,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = session.allowGuestControl,
                            onCheckedChange = { ChatJamManager.setAllowGuestControl(it) },
                            colors = SwitchDefaults.colors(checkedTrackColor = ChatPink, checkedThumbColor = Color.White)
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(JamCardSurface)
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(stringResource(R.string.chat_jam_sync_nudge), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text("${if (session.nudgeMs >= 0) "+" else ""}${session.nudgeMs} ms", color = ChatPink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Slider(
                            value = session.nudgeMs.toFloat(),
                            onValueChange = { ChatJamManager.setNudgeMs((it / 25f).roundToLong() * 25L) },
                            valueRange = -500f..500f,
                            colors = SliderDefaults.colors(thumbColor = ChatPink, activeTrackColor = ChatPink)
                        )
                    }
                }

                // Leave / End Jam button
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(50))
                        .background(CallRed.copy(alpha = 0.18f))
                        .border(1.dp, CallRed.copy(alpha = 0.5f), RoundedCornerShape(50))
                        .clickable {
                            ChatJamManager.leaveJam()
                            onDismiss()
                        }
                        .padding(vertical = 12.dp)
                ) {
                    Text(
                        text = stringResource(if (session.role == ChatJamRole.HOST) R.string.chat_jam_end else R.string.chat_jam_leave),
                        color = CallRed,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                    )
                }
            }
        }
    }

    if (pickingSong) {
        ChatSongPickerSheet(
            currentTrack = currentTrack,
            onDismiss = { pickingSong = false },
            onPick = { track ->
                ChatJamManager.addTrackToJam(track, asNext = false)
                pickingSong = false
            }
        )
    }
}

/**
 * Global overlay placed at the root of [MainScreen]:
 * - Incoming Call notification banner (cleanly below the status bar so Answer/Decline always work)
 * - Full-Screen Liquid Glass Voice Call Screen (with simultaneous Jam card + music volume slider)
 * - Global [ChatJamSheet] opened from the Jam-transformed MiniPlayer or Call screen.
 */
@Composable
fun GlobalChatCallAndJamHost(
    currentTrack: Track?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val callState by ChatCallManager.state.collectAsState()
    val jamSession by ChatJamManager.session.collectAsState()
    val jamSheetOpen by ChatJamManager.sheetOpen.collectAsState()
    val activeJams by ChatJamManager.activeJams.collectAsState()
    var elapsedSec by remember(callState.connectedAtMs) { mutableLongStateOf(0L) }
    val permNeeded = stringResource(R.string.chat_voice_permission_needed)

    val answerMicPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) ChatCallManager.answerCall(context)
        else {
            Toast.makeText(context, permNeeded, Toast.LENGTH_SHORT).show()
            ChatCallManager.declineCall()
        }
    }
    var pendingCallTarget by remember { mutableStateOf<Triple<String, String, Pair<String, String?>>?>(null) }
    val startCallMicPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val target = pendingCallTarget
        pendingCallTarget = null
        if (granted && target != null) {
            ChatCallManager.startCall(context, target.first, target.second, target.third.first, target.third.second)
        } else if (!granted) {
            Toast.makeText(context, permNeeded, Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(callState.status, callState.connectedAtMs) {
        if (callState.status == ChatCallStatus.CONNECTED && callState.connectedAtMs > 0L) {
            while (true) {
                elapsedSec = ((System.currentTimeMillis() - callState.connectedAtMs) / 1000L).coerceAtLeast(0L)
                delay(1_000L)
            }
        } else {
            elapsedSec = 0L
        }
    }

    // 1. Incoming Call Banner cleanly below the system status bar
    Box(modifier = modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = callState.status == ChatCallStatus.INCOMING,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(18.dp, RoundedCornerShape(28.dp), ambientColor = Color.Black, spotColor = Color.Black)
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color(0xFF14141A).copy(alpha = 0.96f))
                    .border(
                        1.dp,
                        Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.2f), JamGreen.copy(alpha = 0.55f))),
                        RoundedCornerShape(28.dp)
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                ProfileAvatar(callState.peerName, callState.peerPhoto, callState.peerUid, 46.dp, ring = true)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(callState.peerName, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.chat_call_incoming_notif), color = JamGreen, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(CallRed)
                        .clickable { ChatCallManager.declineCall() }
                ) {
                    Icon(Icons.Default.CallEnd, contentDescription = stringResource(R.string.chat_call_decline), tint = Color.White, modifier = Modifier.size(21.dp))
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(JamGreen)
                        .clickable {
                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                ChatCallManager.answerCall(context)
                            } else {
                                answerMicPermission.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                ) {
                    Icon(Icons.Default.Call, contentDescription = stringResource(R.string.chat_call_answer), tint = Color.White, modifier = Modifier.size(21.dp))
                }
            }
        }
    }

    // 2. Full-Screen Liquid Glass Voice Call Dialog (when active & expanded)
    val showFullCall = callState.status in listOf(ChatCallStatus.OUTGOING, ChatCallStatus.CONNECTING, ChatCallStatus.CONNECTED) && !callState.minimized
    if (showFullCall) {
        FullScreenVoiceCallDialog(
            callState = callState,
            elapsedSec = elapsedSec,
            jamSession = jamSession,
            currentTrack = currentTrack,
            onMinimize = { ChatCallManager.setMinimized(true) },
            onOpenJam = {
                ChatCallManager.setMinimized(true)
                ChatJamManager.openSheet()
            },
            onStartJamNow = {
                val cid = callState.chatId ?: return@FullScreenVoiceCallDialog
                if (activeJams[cid] != null) {
                    ChatJamManager.joinJam(context, cid, callState.peerName, callState.peerPhoto)
                } else {
                    ChatJamManager.startJam(context, cid, callState.peerName, callState.peerPhoto)
                }
            },
        )
    }

    // 3. Global Jam Bottom Sheet (triggered directly from the MiniPlayer Jam chip or Call screen)
    if (jamSheetOpen) {
        val cid = jamSession.chatId ?: callState.chatId
        val fName = jamSession.friendName.ifBlank { callState.peerName }
        val fPhoto = jamSession.friendPhoto ?: callState.peerPhoto
        val fUid = callState.peerUid.ifBlank { jamSession.friendUid.ifBlank { jamSession.hostUid } }
        if (!cid.isNullOrBlank()) {
            ChatJamSheet(
                chatId = cid,
                friendUid = fUid,
                friendName = fName,
                friendPhoto = fPhoto,
                currentTrack = currentTrack,
                onDismiss = { ChatJamManager.closeSheet() },
                onStartVoiceCall = {
                    ChatJamManager.closeSheet()
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        ChatCallManager.startCall(context, cid, fUid, fName, fPhoto)
                    } else {
                        pendingCallTarget = Triple(cid, fUid, fName to fPhoto)
                        startCallMicPermission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            )
        } else {
            ChatJamManager.closeSheet()
        }
    }
}

@Composable
private fun FullScreenVoiceCallDialog(
    callState: ChatCallState,
    elapsedSec: Long,
    jamSession: ChatJamSession,
    currentTrack: Track?,
    onMinimize: () -> Unit,
    onOpenJam: () -> Unit,
    onStartJamNow: () -> Unit,
) {
    val activeTrack = jamSession.track ?: currentTrack
    val gradient = rememberArtworkGradient(activeTrack?.artworkUrl, ChatPurple)
    // The ring ripples only while continuous motion is allowed; otherwise it is not drawn.
    val ripple = rememberContinuousFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_500), RepeatMode.Restart),
        still = 1f,
        label = "callRipple"
    )

    Dialog(
        onDismissRequest = onMinimize,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        FullScreenDialogWindow()
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(gradient.top, Color(0xFF0E0E13))))
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            // Top bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable(onClick = onMinimize)
                ) {
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = stringResource(R.string.player_collapse_desc), tint = Color.White, modifier = Modifier.size(26.dp))
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = stringResource(R.string.chat_call_header_label),
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.12f))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                )
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.size(42.dp))
            }

            // The controls below always keep their place: with the phone on its side, or large
            // text, what is between scrolls (hanging up was out of the screen).
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val low = maxHeight < 340.dp
            val photo = if (low) 74.dp else 118.dp
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = if (low) 12.dp else 20.dp)
            ) {
            // Pulsing Peer Avatar
            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(photo + 8.dp)
                        .graphicsLayer {
                            // Read in the layer (draw phase): the State object changes when
                            // continuous motion is switched on or off.
                            val t = ripple.value
                            scaleX = 1f + 0.28f * t
                            scaleY = 1f + 0.28f * t
                            alpha = 0.45f * (1f - t)
                        }
                        .clip(CircleShape)
                        .border(2.dp, if (callState.status == ChatCallStatus.CONNECTED) JamGreen else ChatPink, CircleShape)
                )
                ProfileAvatar(callState.peerName, callState.peerPhoto, callState.peerUid, photo, ring = true)
            }
            Spacer(Modifier.height(if (low) 10.dp else 18.dp))
            Text(
                text = callState.peerName,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = if (low) 22.sp else 28.sp,
                lineHeight = if (low) 28.sp else 34.sp,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            // Ringing -> connecting -> the timer: each status rises in; the timer ticks in place.
            val statusTx = rememberMotionTransitions()
            AnimatedContent(
                targetState = callState.status,
                transitionSpec = { statusTx.roll(up = true) },
                label = "callStatus"
            ) { status ->
                // Each side of the roll shows the label of its own status.
                val statusLabel = when (status) {
                    ChatCallStatus.OUTGOING -> stringResource(R.string.chat_call_ringing)
                    ChatCallStatus.CONNECTING -> stringResource(R.string.chat_call_connecting)
                    ChatCallStatus.CONNECTED -> VoiceNotePlayer.formatDuration(elapsedSec * 1000L)
                    else -> ""
                }
                Text(
                    text = statusLabel,
                    color = if (status == ChatCallStatus.CONNECTED) JamGreen else Color.White.copy(alpha = 0.72f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Spacer(Modifier.height(if (low) 14.dp else 28.dp))

            // Simultaneous Jam Mini-Card + Music Volume Mixer right inside the Call Screen!
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.White.copy(alpha = 0.10f))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(24.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (jamSession.isActive && jamSession.chatId == callState.chatId) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenJam)
                    ) {
                        AsyncImage(
                            model = jamSession.track?.artworkUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.3f))
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.chat_jam_live_badge), color = ChatPink, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Text(
                                jamSession.track?.title ?: stringResource(R.string.chat_jam_waiting_song),
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = { ChatJamManager.togglePlayPause() }) {
                            Icon(
                                imageVector = if (jamSession.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = stringResource(if (jamSession.isPlaying) R.string.player_pause else R.string.player_play),
                                tint = Color.White
                            )
                        }
                        IconButton(onClick = { ChatJamManager.playNext() }) {
                            Icon(Icons.Default.SkipNext, contentDescription = stringResource(R.string.player_next), tint = Color.White)
                        }
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Brush.horizontalGradient(listOf(ChatPurple.copy(alpha = 0.55f), ChatPink.copy(alpha = 0.55f))))
                            .clickable(onClick = onStartJamNow)
                            .padding(vertical = 11.dp, horizontal = 14.dp)
                    ) {
                        Icon(Icons.Default.Headphones, contentDescription = null, tint = Color.White, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.chat_call_start_jam_together), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                }

                // Music volume slider relative to voice
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.MusicNote, contentDescription = null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.chat_call_music_volume),
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.weight(1f))
                    Text("${(callState.musicVolume * 100).toInt()}%", color = ChatPink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = callState.musicVolume,
                    onValueChange = { ChatCallManager.setMusicVolume(it) },
                    valueRange = 0f..1f,
                    colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = ChatPink)
                )
            }
            }
            }

            // Bottom Liquid Glass Call Controls Dock
            Row(
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(32.dp))
                    .background(Color.White.copy(alpha = 0.12f))
                    .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(32.dp))
                    .padding(vertical = 14.dp, horizontal = 12.dp)
            ) {
                CallControlCircle(
                    icon = if (callState.isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                    label = stringResource(R.string.chat_call_mute),
                    active = callState.isMuted,
                    onClick = { ChatCallManager.toggleMute() }
                )
                CallControlCircle(
                    icon = if (callState.isSpeakerOn) Icons.AutoMirrored.Filled.VolumeUp else Icons.Default.Hearing,
                    label = stringResource(R.string.chat_call_speaker),
                    active = callState.isSpeakerOn,
                    onClick = { ChatCallManager.toggleSpeaker() }
                )
                CallControlCircle(
                    icon = Icons.Default.Headphones,
                    label = "Jam",
                    active = jamSession.isActive,
                    onClick = onOpenJam
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(CallRed)
                            .clickable { ChatCallManager.endCall() }
                    ) {
                        Icon(Icons.Default.CallEnd, contentDescription = stringResource(R.string.chat_call_end), tint = Color.White, modifier = Modifier.size(26.dp))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.chat_call_end), color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun CallControlCircle(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    // Toggling cross-fades the fill and the glyph; the circle sinks under the finger.
    val fill by animateColorAsState(
        targetValue = if (active) Color.White else Color.White.copy(alpha = 0.16f),
        animationSpec = MotionSpecs.enter(Durations.MICRO),
        label = "callControlFill"
    )
    val glyph by animateColorAsState(
        targetValue = if (active) Color(0xFF141418) else Color.White,
        animationSpec = MotionSpecs.enter(Durations.MICRO),
        label = "callControlGlyph"
    )
    val interaction = remember { MutableInteractionSource() }
    val haptics = rememberLFlyHaptics()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(54.dp)
                .pressScale(interaction, MotionTokens.CONTROL_PRESS_SCALE)
                .clip(CircleShape)
                .background(fill)
                .clickable(
                    interactionSource = interaction,
                    indication = LocalIndication.current,
                    onClick = {
                        haptics.play(if (active) Haptic.ToggleOff else Haptic.ToggleOn)
                        onClick()
                    }
                )
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = glyph,
                modifier = Modifier.size(24.dp)
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(label, color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp)
    }
}

/** Signature Spotify-Jam purple/pink gradient brush shared by the MiniPlayer progress bar and border. */
val MiniPlayerJamGradient: Brush = Brush.horizontalGradient(listOf(ChatPurple, ChatPink))

/** Live pulsing subtitle rendered inside the MiniPlayer directly under the track title during an active Jam. */
@Composable
fun MiniPlayerJamLine(
    session: ChatJamSession,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dotAlpha by rememberContinuousFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
        still = 1f,
        label = "miniJamDot"
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(JamGreen.copy(alpha = dotAlpha))
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = "${stringResource(R.string.chat_jam_title)} · ${session.friendName}",
            color = Color(0xFFFF7EB6),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Friend-avatar Jam badge that replaces the Heart button inside the MiniPlayer while a Jam is active.
 * Single tap opens [ChatJamSheet] (shared queue, add songs, voice call, sync controls, end Jam).
 */
@Composable
fun MiniPlayerJamBadge(
    session: ChatJamSession,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(34.dp)
            .clip(CircleShape)
            .border(1.5.dp, MiniPlayerJamGradient, CircleShape)
            .clickable(onClick = onClick)
            .padding(2.dp)
    ) {
        if (!session.friendPhoto.isNullOrBlank()) {
            ProfileAvatar(
                name = session.friendName,
                photoUrl = session.friendPhoto,
                seed = session.chatId ?: session.friendName,
                size = 28.dp,
            )
        } else {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(ChatPink.copy(alpha = 0.22f))
            ) {
                Icon(Icons.Default.Headphones, contentDescription = stringResource(R.string.chat_jam_title), tint = Color(0xFFFF7EB6), modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** Tiny pulsing live dot placed on the corner of the MiniPlayer artwork during an active Jam. */
@Composable
fun MiniPlayerJamCornerDot(modifier: Modifier = Modifier) {
    val alpha by rememberContinuousFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
        still = 1f,
        label = "artDotAlpha"
    )
    Box(
        modifier = modifier
            .size(9.dp)
            .clip(CircleShape)
            .background(JamGreen.copy(alpha = alpha))
            .border(1.5.dp, Color(0xFF14141A), CircleShape)
    )
}

/**
 * Shown directly inside the MiniPlayer slot when a Jam is active before any track is playing.
 */
@Composable
fun MiniPlayerJamIdlePill(
    session: ChatJamSession,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .height(58.dp)
            .clip(RoundedCornerShape(50))
            .background(Color(0xFF16161E).copy(alpha = 0.92f))
            .border(1.2.dp, MiniPlayerJamGradient, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp)
    ) {
        MiniPlayerJamBadge(session = session, onClick = onClick)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = "${stringResource(R.string.chat_jam_title)} · ${session.friendName}",
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.chat_jam_waiting_song),
                color = Color(0xFFFF7EB6),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(MiniPlayerJamGradient)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(stringResource(R.string.chat_jam_open), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
    }
}

/**
 * Compact one-thumb Live Voice Call pill docked neatly directly above the MiniPlayer whenever a call is minimized.
 */
@Composable
fun MinimizedCallBottomPill(modifier: Modifier = Modifier) {
    val callState by ChatCallManager.state.collectAsState()
    val visible = callState.isActive && callState.minimized && callState.status != ChatCallStatus.INCOMING
    var elapsedSec by remember(callState.connectedAtMs) { mutableLongStateOf(0L) }
    LaunchedEffect(visible, callState.status, callState.connectedAtMs) {
        if (visible && callState.status == ChatCallStatus.CONNECTED && callState.connectedAtMs > 0L) {
            while (true) {
                elapsedSec = ((System.currentTimeMillis() - callState.connectedAtMs) / 1000L).coerceAtLeast(0L)
                delay(1_000L)
            }
        } else {
            elapsedSec = 0L
        }
    }
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(expandFrom = Alignment.Bottom) + fadeIn(),
        exit = shrinkVertically(shrinkTowards = Alignment.Bottom) + fadeOut(),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .clip(RoundedCornerShape(50))
                .background(Color(0xFF121816).copy(alpha = 0.94f))
                .border(1.dp, JamGreen.copy(alpha = 0.65f), RoundedCornerShape(50))
                .clickable { ChatCallManager.setMinimized(false) }
                .padding(start = 8.dp, end = 6.dp)
        ) {
            ProfileAvatar(callState.peerName, callState.peerPhoto, callState.peerUid, 30.dp, ring = true)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = callState.peerName,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = when (callState.status) {
                    ChatCallStatus.CONNECTED -> VoiceNotePlayer.formatDuration(elapsedSec * 1000L)
                    ChatCallStatus.CONNECTING -> stringResource(R.string.chat_call_connecting)
                    else -> stringResource(R.string.chat_call_ringing)
                }
                Text(sub, color = JamGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(if (callState.isMuted) CallRed.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.14f))
                    .clickable { ChatCallManager.toggleMute() }
            ) {
                Icon(
                    imageVector = if (callState.isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                    contentDescription = stringResource(R.string.chat_call_mute),
                    tint = if (callState.isMuted) CallRed else Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(CallRed)
                    .clickable { ChatCallManager.endCall() }
            ) {
                Icon(Icons.Default.CallEnd, contentDescription = stringResource(R.string.chat_call_end), tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }
    }
}

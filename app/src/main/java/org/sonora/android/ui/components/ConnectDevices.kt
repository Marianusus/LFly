package org.sonora.android.ui.components

import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.dialogEnter

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.height
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Slider
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Tablet
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sonora.android.R
import org.sonora.android.connect.ConnectManager
import org.sonora.android.ui.theme.SonoraSurfaceHighlight
import org.sonora.android.ui.theme.SonoraTextPrimary
import org.sonora.android.ui.theme.SonoraTextSecondary
import org.sonora.android.ui.theme.SonoraTextTertiary
import org.sonora.connect.ConnectProtocol

/** One device in the picker, Spotify style: icon, name, a line under it, check or spinner. */
@Composable
internal fun DeviceRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    active: Boolean,
    busy: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (active) ConnectGreen.copy(alpha = 0.14f) else SonoraSurfaceHighlight)
            .clickable(
                enabled = !active && !busy,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (active) ConnectGreen.copy(alpha = 0.22f) else SonoraTextTertiary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = if (active) ConnectGreenInk else SonoraTextSecondary, modifier = Modifier.size(21.dp))
        }
        Spacer(Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal),
                color = if (active) ConnectGreenInk else SonoraTextPrimary
            )
            if (subtitle != null) {
                Text(text = subtitle, style = MaterialTheme.typography.labelMedium, color = SonoraTextSecondary)
            }
        }
        when {
            busy -> CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = ConnectGreenInk)
            active -> Icon(Icons.Default.Check, contentDescription = null, tint = ConnectGreenInk, modifier = Modifier.size(20.dp))
        }
    }
}

/** The volume of the LFly device that plays, under the current device. */
@Composable
internal fun RemoteVolumeRow(volume: Int) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(SonoraSurfaceHighlight)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) { RemoteVolumeSlider(volume) }
}

/** The slider itself: drags locally, sends the value when let go; the device's answer corrects it. */
@Composable
internal fun RemoteVolumeSlider(volume: Int) {
    var level by remember { mutableFloatStateOf(volume / 100f) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(volume) { if (!dragging) level = volume / 100f }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, tint = ConnectGreenInk, modifier = Modifier.size(21.dp))
        Spacer(Modifier.width(12.dp))
        Slider(
            value = level,
            onValueChange = {
                dragging = true
                level = it
            },
            onValueChangeFinished = {
                dragging = false
                ConnectManager.setRemoteVolume((level * 100).toInt())
            },
            colors = SliderDefaults.colors(
                thumbColor = ConnectGreenInk,
                activeTrackColor = ConnectGreenInk,
                inactiveTrackColor = SonoraTextTertiary.copy(alpha = 0.22f)
            ),
            modifier = Modifier.weight(1f).height(30.dp)
        )
        Spacer(Modifier.width(12.dp))
        Text("${(level * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = SonoraTextSecondary, modifier = Modifier.width(38.dp))
    }
}

internal fun connectIconFor(kind: String): ImageVector = when (kind) {
    ConnectProtocol.KIND_DESKTOP -> Icons.Default.Computer
    ConnectProtocol.KIND_TABLET -> Icons.Default.Tablet
    ConnectProtocol.KIND_TV -> Icons.Default.Tv
    ConnectProtocol.KIND_WATCH -> Icons.Default.Watch
    else -> Icons.Default.Smartphone
}

/**
 * The picker is a window of its own, so the activity never sees the volume keys while it is open.
 * This routes them to the playing LFly device from inside that window too.
 */
@Composable
internal fun ConnectVolumeKeys() {
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(view) {
        var parent: android.view.ViewParent? = view.parent
        while (parent != null && parent !is androidx.compose.ui.window.DialogWindowProvider) parent = parent.parent
        val window = (parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
        val original = window?.callback
        if (window != null && original != null) {
            window.callback = object : android.view.Window.Callback by original {
                override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
                    val up = event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP
                    val down = event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN
                    if ((up || down) && ConnectManager.following.value != null) {
                        if (event.action == android.view.KeyEvent.ACTION_DOWN) ConnectManager.nudgeRemoteVolume(up)
                        return true
                    }
                    return original.dispatchKeyEvent(event)
                }
            }
        }
        onDispose { if (window != null && original != null) window.callback = original }
    }
}

/** Another device asking to control this phone: shown over the whole app until answered. */
@Composable
fun ConnectRequestDialog() {
    val request by ConnectManager.request.collectAsStateWithLifecycle()
    val current = request ?: return
    AlertDialog(
        modifier = Modifier.dialogEnter(),
        onDismissRequest = current.refuse,
        title = { Text(stringResource(R.string.connect_request_title, current.deviceName)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.connect_request_body))
                Text(
                    text = current.code,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    color = SonoraTextPrimary,
                    modifier = Modifier.padding(top = 12.dp).align(Alignment.CenterHorizontally)
                )
            }
        },
        confirmButton = { TextButton(onClick = current.accept) { Text(stringResource(R.string.connect_request_accept)) } },
        dismissButton = { TextButton(onClick = current.refuse) { Text(stringResource(R.string.connect_request_refuse)) } }
    )
}

// ==========================================
// Spotify-style "playing elsewhere" pieces
// ==========================================

/** Spotify's Connect green: every sign that the music plays on another device uses it. */
internal val ConnectGreen = androidx.compose.ui.graphics.Color(0xFF1ED760)

/** The same green on LFly's own surfaces: on the light themes the bright one cannot be read. */
internal val ConnectGreenInk: androidx.compose.ui.graphics.Color
    @Composable get() = if (LocalBackgroundScheme.current.isLight) ConnectGreenOnLight else ConnectGreen
internal val ConnectGreenOnLight = androidx.compose.ui.graphics.Color(0xFF0A6E30)

/** Where the music plays when it is not this phone: an LFly device or the LFly watch. */
internal data class PlayingElsewhere(val name: String, val icon: ImageVector)

@Composable
internal fun rememberPlayingElsewhere(): PlayingElsewhere? {
    val following by ConnectManager.following.collectAsStateWithLifecycle()
    val watch by org.sonora.android.wear.WatchSpeaker.watch.collectAsStateWithLifecycle()
    val device = following
    val onWatch = watch
    return when {
        device != null -> PlayingElsewhere(device.name, connectIconFor(device.kind))
        onWatch != null -> PlayingElsewhere(onWatch.name, Icons.Default.Watch)
        else -> null
    }
}

/** Three bars that dance while the music plays and rest low when it is paused, as in Spotify. */
@Composable
internal fun EqualizerBars(
    playing: Boolean,
    modifier: Modifier = Modifier,
    color: androidx.compose.ui.graphics.Color = ConnectGreenInk,
) {
    val motion = org.sonora.android.ui.theme.LocalMotionPreferences.current
    val moving = playing && !motion.reduceMotion
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "connectBars")
    val periods = intArrayOf(520, 380, 610)
    val phases = periods.mapIndexed { i, ms ->
        transition.animateFloat(
            initialValue = 0.25f,
            targetValue = 1f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                androidx.compose.animation.core.tween(ms, delayMillis = i * 90, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                androidx.compose.animation.core.RepeatMode.Reverse,
            ),
            label = "bar$i",
        )
    }
    val rest = floatArrayOf(0.45f, 0.75f, 0.35f)
    androidx.compose.foundation.Canvas(modifier) {
        val gap = size.width * 0.18f
        val w = (size.width - gap * 2) / 3f
        for (i in 0..2) {
            val h = size.height * (if (moving) phases[i].value else rest[i])
            drawRoundRect(
                color = color,
                topLeft = androidx.compose.ui.geometry.Offset(i * (w + gap), size.height - h),
                size = androidx.compose.ui.geometry.Size(w, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(w / 3f),
            )
        }
    }
}

/** The green line under the song's title: bars, then the device's name. */
@Composable
internal fun PlayingOnLine(
    elsewhere: PlayingElsewhere,
    playing: Boolean,
    modifier: Modifier = Modifier,
    fontSize: androidx.compose.ui.unit.TextUnit = 12.sp,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        EqualizerBars(playing, Modifier.size(width = 11.dp, height = 10.dp))
        Spacer(Modifier.width(5.dp))
        Text(
            text = elsewhere.name,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = fontSize, fontWeight = FontWeight.SemiBold),
            color = ConnectGreenInk,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}

/** The player's "Playing on …" strip under the controls; tapping it opens the picker. */
@Composable
internal fun PlayingOnBar(
    elsewhere: PlayingElsewhere,
    playing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(ConnectGreen.copy(alpha = 0.14f))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(elsewhere.icon, contentDescription = null, tint = ConnectGreen, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.connect_playing_on, elsewhere.name),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = ConnectGreen,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(8.dp))
        // On the player, whose cover is dark on every theme.
        EqualizerBars(playing, Modifier.size(width = 11.dp, height = 10.dp), ConnectGreen)
    }
}

/**
 * The picker's top card while the music plays on another device, as Spotify shows it: a big green
 * device with its bars, the name in green, and the device's volume right under it.
 */
@Composable
internal fun CurrentDeviceCard(
    icon: ImageVector,
    name: String,
    subtitle: String,
    playing: Boolean,
    volume: Int?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    listOf(ConnectGreen.copy(alpha = 0.22f), ConnectGreen.copy(alpha = 0.06f))
                )
            )
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(ConnectGreen.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = ConnectGreenInk, modifier = Modifier.size(30.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = ConnectGreenInk,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    EqualizerBars(playing, Modifier.size(width = 11.dp, height = 10.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(subtitle, style = MaterialTheme.typography.labelMedium, color = SonoraTextSecondary)
                }
            }
        }
        if (volume != null) {
            Spacer(Modifier.height(10.dp))
            RemoteVolumeSlider(volume)
        }
    }
}

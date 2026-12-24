package org.sonora.android.ui.components

import org.sonora.android.ui.theme.sheetPushTransition
import org.sonora.android.ui.theme.rememberMotionTransitions
import org.sonora.android.ui.theme.LocalMotionPreferences
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.Earbuds
import org.sonora.android.connect.ConnectManager
import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import org.sonora.android.R
import org.sonora.android.cast.CastDiscovery
import org.sonora.android.playback.AudioRouting
import org.sonora.android.playback.PlaybackManager
import org.sonora.android.playback.musicMaxVolume
import org.sonora.android.playback.readMusicVolume
import org.sonora.android.playback.writeMusicVolume
import org.sonora.android.ui.theme.SonoraEmerald
import org.sonora.android.ui.theme.SonoraOpaqueSurfaceCard
import org.sonora.android.ui.theme.SonoraSurfaceHighlight
import org.sonora.android.ui.theme.SonoraTextPrimary
import org.sonora.android.ui.theme.SonoraTextSecondary
import org.sonora.android.ui.theme.SonoraTextTertiary
import org.sonora.android.wear.WatchSpeaker
import org.sonora.android.wear.WearBridge

private enum class AudioSheetPage { OUTPUTS, CAST }

/**
 * Opens the output picker, asking for the Bluetooth permission first on Android 12+.
 * The permission is only needed to read device names; refusing it still opens the
 * sheet so local outputs remain usable.
 */
@Composable
fun rememberAudioOutputLauncher(onOpen: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val currentOnOpen by rememberUpdatedState(onOpen)
    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { currentOnOpen() }
    return {
        val granted = Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            currentOnOpen()
        } else {
            runCatching {
                permission.launch(Manifest.permission.BLUETOOTH_CONNECT)
            }.onFailure { currentOnOpen() }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioOutputSheet(
    onDismiss: () -> Unit,
    onOpenEqualizer: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val outputs = rememberAudioOutputs()
    val castDevices by CastDiscovery.devices.collectAsStateWithLifecycle()
    val castSupported by CastDiscovery.supported.collectAsStateWithLifecycle()
    val castActiveName by CastDiscovery.activeName.collectAsStateWithLifecycle()
    var page by remember { mutableStateOf(AudioSheetPage.OUTPUTS) }
    val reduceMotion = LocalMotionPreferences.current.reduceMotion

    DisposableEffect(Unit) {
        CastDiscovery.ensureStarted(context)
        onDispose { CastDiscovery.stopDiscovery() }
    }

    LaunchedEffect(page) {
        if (page == AudioSheetPage.CAST) {
            CastDiscovery.discover(context)
        } else {
            CastDiscovery.stopDiscovery()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SonoraOpaqueSurfaceCard,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
    ) {
        // In here because the sheet is a window of its own: from outside, Back closed all of it.
        BackHandler(enabled = page == AudioSheetPage.CAST) { page = AudioSheetPage.OUTPUTS }
        // Outputs and Cast push sideways and the sheet's height glides between them.
        AnimatedContent(
            targetState = page,
            transitionSpec = { sheetPushTransition(back = targetState == AudioSheetPage.OUTPUTS, reduceMotion = reduceMotion) },
            label = "audioSheetPage",
        ) { shownPage ->
        if (shownPage == AudioSheetPage.CAST) {
            CastPickerPage(
                devices = castDevices,
                activeName = castActiveName,
                supported = castSupported,
                onBack = { page = AudioSheetPage.OUTPUTS },
                onConnect = { CastDiscovery.connect(it) },
                onDisconnect = { CastDiscovery.disconnect() },
            )
        } else {
            OutputsPage(
                outputs = outputs,
                castSupported = castSupported,
                castActiveName = castActiveName,
                onSelectOutput = { id ->
                    if (castActiveName != null) CastDiscovery.disconnect()
                    PlaybackManager.getInstance(context).setAudioOutput(id)
                },
                onOpenCast = { page = AudioSheetPage.CAST },
                onOpenEqualizer = onOpenEqualizer?.let {
                    {
                        onDismiss()
                        it()
                    }
                },
            )
        }
        }
    }
}

/**
 * Where the music plays, laid out as Spotify's device picker: the current device on top with its
 * volume, then every other place it can play (LFly devices on the network, the LFly watch, this
 * phone's Bluetooth or wired outputs, Cast). Picking an LFly device moves the music there (LFly
 * Connect); picking the watch makes it the speaker while this phone keeps the queue.
 */
@Composable
private fun OutputsPage(
    outputs: List<AudioRouting.Device>,
    castSupported: Boolean,
    castActiveName: String?,
    onSelectOutput: (Int) -> Unit,
    onOpenCast: () -> Unit,
    onOpenEqualizer: (() -> Unit)?,
) {
    val devices by ConnectManager.devices.collectAsStateWithLifecycle()
    val following by ConnectManager.following.collectAsStateWithLifecycle()
    val connecting by ConnectManager.connecting.collectAsStateWithLifecycle()
    val pairing by ConnectManager.pairing.collectAsStateWithLifecycle()
    val failure by ConnectManager.failure.collectAsStateWithLifecycle()
    val remoteVolume by ConnectManager.remoteVolume.collectAsStateWithLifecycle()
    val nearbyWatch by WearBridge.watch.collectAsStateWithLifecycle()
    val watchSpeaking by WatchSpeaker.watch.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val isPlaying by PlaybackManager.getInstance(context).playbackState
        .collectAsStateWithLifecycle().let { state -> remember { derivedStateOf { state.value.isPlaying } } }
    DisposableEffect(Unit) {
        ConnectManager.startDiscovery()
        onDispose { ConnectManager.stopDiscovery() }
    }
    val playingOn = following
    val speakingOn = watchSpeaking
    val activeOutput = outputs.firstOrNull { it.isActive }
    ConnectVolumeKeys()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(R.string.audio_output_title),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = SonoraTextPrimary,
            modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 6.dp),
        )

        // ---- Current device ----
        SheetLabel(stringResource(R.string.connect_current_device))
        if (playingOn != null) {
            CurrentDeviceCard(
                icon = connectIconFor(playingOn.kind),
                name = playingOn.name,
                subtitle = stringResource(R.string.connect_lfly_connect),
                playing = isPlaying,
                volume = remoteVolume.takeIf { it >= 0 },
            )
        } else if (speakingOn != null) {
            CurrentDeviceCard(
                icon = Icons.Default.Watch,
                name = speakingOn.name,
                subtitle = stringResource(R.string.watch_speaker_active),
                playing = isPlaying,
                volume = null,
            )
            Text(
                text = stringResource(R.string.watch_speaker_volume_hint),
                style = MaterialTheme.typography.labelMedium,
                color = SonoraTextTertiary,
                modifier = Modifier.padding(start = 4.dp, top = 2.dp),
            )
        } else {
            DeviceRow(
                icon = Icons.Default.PhoneAndroid,
                title = stringResource(R.string.connect_this_phone),
                subtitle = when {
                    castActiveName != null -> castActiveName
                    activeOutput != null && activeOutput.kind != AudioRouting.Kind.PHONE -> labelFor(activeOutput)
                    else -> null
                },
                active = true,
                onClick = {}
            )
            VolumeRow(routeKey = outputs)
        }

        // ---- Everywhere else it can play ----
        Spacer(Modifier.height(8.dp))
        SheetLabel(stringResource(R.string.connect_select_device))
        if (playingOn != null || speakingOn != null) {
            DeviceRow(
                icon = Icons.Default.PhoneAndroid,
                title = stringResource(R.string.connect_this_phone),
                subtitle = null,
                active = false,
                onClick = { if (speakingOn != null) WatchSpeaker.stop() else ConnectManager.playHere() }
            )
        }
        // The LFly watch, while one is in reach: the music plays on it, the queue stays here.
        nearbyWatch?.takeIf { speakingOn == null }?.let { watch ->
            DeviceRow(
                icon = Icons.Default.Watch,
                title = watch.name,
                subtitle = stringResource(R.string.watch_speaker_row),
                active = false,
                onClick = { WatchSpeaker.start(context, watch) }
            )
        }
        devices.filter { it.id != playingOn?.id }.forEach { device ->
            val waitingCode = pairing?.takeIf { it.deviceName == device.name }?.code
            val failed = failure?.takeIf { it.deviceId == device.id }
            DeviceRow(
                icon = connectIconFor(device.kind),
                title = device.name,
                subtitle = when {
                    waitingCode != null -> stringResource(R.string.connect_pair_waiting, waitingCode)
                    failed != null -> stringResource(if (failed.refused) R.string.connect_refused else R.string.connect_no_answer)
                    device.sameAccount -> stringResource(R.string.connect_your_account)
                    else -> stringResource(R.string.connect_lfly_connect)
                },
                active = false,
                busy = connecting == device.id,
                onClick = { ConnectManager.playOn(device) }
            )
        }
        if (playingOn == null && speakingOn == null) {
            // This phone's own outputs other than the one in use: headphones, Bluetooth, USB.
            outputs.filter { !it.isActive && it.kind != AudioRouting.Kind.PHONE }.forEach { device ->
                OutputRow(
                    icon = outputIconFor(device),
                    title = labelFor(device),
                    onClick = { onSelectOutput(device.id) },
                )
            }
            // Back to the phone's speaker from headphones.
            outputs.firstOrNull { !it.isActive && it.kind == AudioRouting.Kind.PHONE }?.let { speaker ->
                OutputRow(
                    icon = Icons.Default.PhoneAndroid,
                    title = stringResource(R.string.connect_phone_speaker),
                    onClick = { onSelectOutput(speaker.id) },
                )
            }
        }
        if (castSupported && speakingOn == null) {
            OutputRow(
                icon = if (castActiveName != null) Icons.Default.CastConnected else Icons.Default.Cast,
                title = castActiveName ?: stringResource(R.string.audio_output_cast),
                subtitle = if (castActiveName != null) {
                    stringResource(R.string.audio_output_cast_active)
                } else {
                    stringResource(R.string.audio_output_cast_row_subtitle)
                },
                active = castActiveName != null,
                clickableWhenActive = true,
                onClick = onOpenCast,
            )
        }
        if (devices.isEmpty()) {
            Text(
                text = stringResource(R.string.connect_none_found),
                style = MaterialTheme.typography.labelMedium,
                color = SonoraTextTertiary,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
            )
        }

        if (onOpenEqualizer != null && playingOn == null && speakingOn == null) {
            Spacer(Modifier.height(8.dp))
            OutputRow(
                icon = Icons.Default.GraphicEq,
                title = stringResource(R.string.player_equalizer_dsp),
                subtitle = stringResource(R.string.audio_output_equalizer_subtitle),
                onClick = onOpenEqualizer,
            )
        }
    }
}

@Composable
private fun SheetLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        color = SonoraTextSecondary,
        modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 2.dp),
    )
}

@Composable
private fun CastPickerPage(
    devices: List<CastDiscovery.Device>,
    activeName: String?,
    supported: Boolean,
    onBack: () -> Unit,
    onConnect: (String) -> Unit,
    onDisconnect: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.audio_output_back),
                    tint = SonoraTextPrimary,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.audio_output_cast_section),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = SonoraTextPrimary,
                )
                if (activeName != null) {
                    Text(
                        text = activeName,
                        style = MaterialTheme.typography.bodySmall,
                        color = SonoraTextSecondary,
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        when {
            !supported -> OutputRow(
                icon = Icons.Default.Cast,
                title = stringResource(R.string.audio_output_cast_unavailable),
                subtitle = stringResource(R.string.audio_output_cast_row_subtitle),
                enabled = false,
                onClick = {},
            )
            devices.isEmpty() -> OutputRow(
                icon = Icons.Default.Cast,
                title = stringResource(R.string.audio_output_cast_searching),
                subtitle = stringResource(R.string.audio_output_cast_row_subtitle),
                enabled = false,
                onClick = {},
            )
            else -> devices.forEach { device ->
                OutputRow(
                    icon = if (device.connected) Icons.Default.CastConnected else Icons.Default.Cast,
                    title = device.name,
                    subtitle = when {
                        device.connecting -> stringResource(R.string.audio_output_cast_connecting)
                        device.connected -> stringResource(R.string.audio_output_cast_connected)
                        else -> stringResource(R.string.audio_output_cast_row_subtitle)
                    },
                    active = device.connected,
                    onClick = { onConnect(device.id) },
                )
            }
        }

        if (activeName != null) {
            OutputRow(
                icon = Icons.Default.CastConnected,
                title = stringResource(R.string.audio_output_disconnect_cast, activeName),
                onClick = onDisconnect,
            )
        }
    }
}

@Composable
private fun VolumeRow(routeKey: Any) {
    val context = LocalContext.current
    val manager = remember(context) { AudioRouting.manager(context) }
    var level by remember { mutableFloatStateOf(readMusicVolume(manager)) }
    var dragging by remember { mutableStateOf(false) }
    var maxVolume by remember { mutableIntStateOf(musicMaxVolume(manager)) }

    fun refresh() {
        maxVolume = musicMaxVolume(manager)
        if (!dragging) level = readMusicVolume(manager)
    }

    LaunchedEffect(routeKey) {
        repeat(4) {
            refresh()
            delay(250)
        }
    }

    DisposableEffect(manager) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val stream = intent.getIntExtra(
                    EXTRA_VOLUME_STREAM_TYPE,
                    -1
                )
                if (stream == AudioManager.STREAM_MUSIC) refresh()
            }
        }
        val filter = IntentFilter(VOLUME_CHANGED_ACTION)
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(SonoraSurfaceHighlight)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (level > 0f) {
                Icons.AutoMirrored.Filled.VolumeUp
            } else {
                Icons.AutoMirrored.Filled.VolumeOff
            },
            contentDescription = null,
            tint = ConnectGreenInk,
            modifier = Modifier.size(21.dp),
        )
        Spacer(Modifier.width(12.dp))
        Slider(
            value = level,
            onValueChange = { value ->
                dragging = true
                level = value
                writeMusicVolume(manager, value, maxVolume)
            },
            onValueChangeFinished = { dragging = false },
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(
                thumbColor = ConnectGreenInk,
                activeTrackColor = ConnectGreenInk,
                inactiveTrackColor = SonoraTextTertiary.copy(alpha = 0.22f),
            ),
            modifier = Modifier
                .weight(1f)
                .height(30.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = "${(level * 100).toInt()}%",
            style = MaterialTheme.typography.labelMedium,
            color = SonoraTextSecondary,
            modifier = Modifier.width(38.dp),
        )
    }
}

@Composable
internal fun rememberAudioOutputs(): List<AudioRouting.Device> {
    val context = LocalContext.current
    val manager = remember(context) { AudioRouting.manager(context) }
    val selected by AudioRouting.selectedId.collectAsStateWithLifecycle()
    val playbackManager = remember(context) { PlaybackManager.getInstance(context) }
    var outputs by remember(manager) {
        mutableStateOf(AudioRouting.outputs(context, selected))
    }

    LaunchedEffect(selected) {
        outputs = AudioRouting.outputs(context, selected)
    }

    LaunchedEffect(selected, outputs) {
        if (selected != null && outputs.isNotEmpty() && outputs.none { it.id == selected }) {
            playbackManager.setAudioOutput(null)
        }
    }

    DisposableEffect(manager) {
        val handler = Handler(Looper.getMainLooper())
        fun refresh() {
            outputs = AudioRouting.outputs(context, AudioRouting.selectedId.value)
        }
        fun refreshSoon() {
            refresh()
            SETTLE_MS.forEach { wait -> handler.postDelayed(::refresh, wait) }
        }

        val deviceCallback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                refreshSoon()
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                refreshSoon()
            }
        }
        manager.registerAudioDeviceCallback(deviceCallback, handler)

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refreshSoon()
        }
        val filter = IntentFilter().apply {
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            addAction(AudioManager.ACTION_HEADSET_PLUG)
            addAction(AudioManager.ACTION_HDMI_AUDIO_PLUG)
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(receiver, filter)
            }
        }

        onDispose {
            manager.unregisterAudioDeviceCallback(deviceCallback)
            runCatching { context.unregisterReceiver(receiver) }
            handler.removeCallbacksAndMessages(null)
        }
    }

    return outputs
}

private val SETTLE_MS = longArrayOf(350L, 1_200L, 2_500L)

private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"

@Composable
private fun OutputRow(
    icon: ImageVector,
    title: String,
    active: Boolean = false,
    subtitle: String? = null,
    enabled: Boolean = true,
    clickableWhenActive: Boolean = false,
    onClick: () -> Unit,
) {
    val motionTx = rememberMotionTransitions()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (active) SonoraEmerald.copy(alpha = 0.14f) else SonoraSurfaceHighlight
            )
            .clickable(
                enabled = enabled && (!active || clickableWhenActive),
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(
                    if (active) SonoraEmerald.copy(alpha = 0.22f)
                    else SonoraTextTertiary.copy(alpha = 0.12f)
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (active) SonoraEmerald else SonoraTextSecondary,
                modifier = Modifier.size(21.dp),
            )
        }
        Spacer(Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = SonoraTextPrimary,
            )
            val caption = subtitle ?: if (active) {
                stringResource(R.string.audio_output_active)
            } else {
                null
            }
            if (caption != null) {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelMedium,
                    color = SonoraTextSecondary,
                )
            }
        }
        // The check pops in on the new output and out of the old one.
        AnimatedVisibility(visible = active, enter = motionTx.popIn(), exit = motionTx.popOut()) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = SonoraEmerald,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun labelFor(device: AudioRouting.Device): String = when (device.kind) {
    AudioRouting.Kind.PHONE -> stringResource(R.string.audio_output_this_phone)
    AudioRouting.Kind.WIRED -> stringResource(R.string.audio_output_wired)
    AudioRouting.Kind.BLUETOOTH -> device.name.ifBlank { stringResource(R.string.audio_output_bluetooth) }
    AudioRouting.Kind.USB -> device.name.ifBlank { stringResource(R.string.audio_output_usb) }
    AudioRouting.Kind.HDMI -> device.name.ifBlank { stringResource(R.string.audio_output_hdmi) }
    AudioRouting.Kind.OTHER -> device.name.ifBlank { stringResource(R.string.audio_output_other) }
}

/** The icon of one of this phone's outputs, by its shape when it has one (earbuds, car, speaker). */
internal fun outputIconFor(device: AudioRouting.Device): ImageVector = when (device.form) {
    AudioRouting.Form.EARBUDS -> Icons.Default.Earbuds
    AudioRouting.Form.HEADPHONES -> Icons.Default.Headphones
    AudioRouting.Form.HEADSET -> Icons.Default.Headset
    AudioRouting.Form.SPEAKER -> Icons.Default.Speaker
    AudioRouting.Form.CAR -> Icons.Default.DirectionsCar
    AudioRouting.Form.WATCH -> Icons.Default.Watch
    AudioRouting.Form.DEFAULT -> iconFor(device.kind)
}

/**
 * The icon for where the music is heard right now, for the player's output button: the LFly watch
 * or device it plays on, the Cast receiver, or this phone's active output (earbuds, headphones, car, speaker).
 * Highlighted whenever that is not the phone's own speaker.
 */
@Composable
internal fun rememberListeningIcon(): Pair<ImageVector, Boolean> {
    val following by ConnectManager.following.collectAsStateWithLifecycle()
    val castName by CastDiscovery.activeName.collectAsStateWithLifecycle()
    val watchSpeaking by WatchSpeaker.watch.collectAsStateWithLifecycle()
    val outputs = rememberAudioOutputs()
    val playingOn = following
    val active = outputs.firstOrNull { it.isActive }
    return when {
        watchSpeaking != null -> Icons.Default.Watch to true
        playingOn != null -> connectIconFor(playingOn.kind) to true
        castName != null -> Icons.Default.CastConnected to true
        active != null && active.kind != AudioRouting.Kind.PHONE -> outputIconFor(active) to true
        else -> Icons.Default.PhoneAndroid to false
    }
}

private fun iconFor(kind: AudioRouting.Kind): ImageVector = when (kind) {
    AudioRouting.Kind.PHONE -> Icons.Default.PhoneAndroid
    AudioRouting.Kind.WIRED -> Icons.Default.Headphones
    AudioRouting.Kind.BLUETOOTH -> Icons.Default.Bluetooth
    AudioRouting.Kind.USB -> Icons.Default.Usb
    AudioRouting.Kind.HDMI -> Icons.Default.Tv
    AudioRouting.Kind.OTHER -> Icons.Default.Speaker
}

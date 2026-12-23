package org.sonora.android.ui.settings

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.sonora.android.R
import org.sonora.android.alarm.Alarm
import org.sonora.android.alarm.AlarmCenter
import org.sonora.android.alarm.AlarmNotifications
import org.sonora.android.alarm.AlarmSound
import org.sonora.android.alarm.AlarmSoundKind
import org.sonora.android.alarm.WEEKEND
import org.sonora.android.alarm.WORKDAYS
import org.sonora.android.alarm.formatTime
import org.sonora.android.alarm.withoutExpiringStream
import org.sonora.android.data.MusicRepository
import org.sonora.android.ui.theme.SonoraOpaqueSurfaceCard
import org.sonora.android.ui.theme.SonoraSurfaceHighlight
import org.sonora.android.ui.theme.SonoraTextPrimary
import org.sonora.android.ui.theme.SonoraTextSecondary
import org.sonora.android.ui.theme.SonoraTheme
import org.sonora.android.ui.theme.dialogEnter
import org.sonora.android.ui.theme.rememberMotionTransitions
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

/** The alarms that wake up with a song: each one a group whose rows open with a tap. */
@Composable
internal fun AlarmSection() {
    val context = LocalContext.current
    val book by AlarmCenter.book.collectAsState()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { AlarmCenter.load(context) } }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    val shown = book ?: return

    if (adding) {
        AlarmTimeDialog(
            time = LocalTime.of(7, 0),
            onDismiss = { adding = false },
            onConfirm = { time ->
                adding = false
                val alarm = Alarm.new(time.hour, time.minute)
                openId = alarm.id
                AlarmCenter.add(context, alarm)
            }
        )
    }

    SettingsGroups {
        AlarmPermissions(context)
        shown.snooze?.let { snooze ->
            SettingsGroup {
                SettingsRow(
                    title = stringResource(R.string.alarm_snoozed_until, formatTime(context, snooze.atMs)),
                    icon = Icons.Default.Snooze,
                    tile = SettingsTile.Orange,
                    trailing = {
                        TextButton(onClick = { AlarmCenter.cancelSnooze(context) }) {
                            Text(stringResource(R.string.alarm_snooze_cancel), color = SonoraTheme.colors.primaryAccent)
                        }
                    }
                )
            }
        }
        shown.alarms.forEach { alarm ->
            androidx.compose.runtime.key(alarm.id) {
                AlarmGroup(alarm = alarm, open = openId == alarm.id, onOpen = { openId = if (openId == alarm.id) null else alarm.id })
            }
        }
        SettingsGroup(
            footer = listOfNotNull(
                shown.planned?.let { stringResource(R.string.alarm_next, nextLabel(context, it.atMs)) },
                stringResource(R.string.alarm_footer)
            ).joinToString("\n\n")
        ) {
            SettingsRow(
                title = stringResource(R.string.alarm_add),
                icon = Icons.Default.Add,
                tile = SettingsTile.Green,
                onClick = { adding = true }
            )
        }
    }
}

@Composable
private fun AlarmGroup(alarm: Alarm, open: Boolean, onOpen: () -> Unit) {
    val context = LocalContext.current
    val motionTx = rememberMotionTransitions()
    var choosingTime by remember { mutableStateOf(false) }
    var choosingSound by remember { mutableStateOf(false) }
    val time = formatTime(context, alarm.time)
    fun update(transform: (Alarm) -> Alarm) = AlarmCenter.update(context, alarm.id, transform)

    if (choosingTime) {
        AlarmTimeDialog(
            time = alarm.time,
            onDismiss = { choosingTime = false },
            onConfirm = { chosen ->
                choosingTime = false
                // A new time means the listener wants it to ring.
                update { it.copy(hour = chosen.hour, minute = chosen.minute, enabled = true) }
            }
        )
    }
    if (choosingSound) {
        AlarmSoundDialog(
            current = alarm.sound,
            onDismiss = { choosingSound = false },
            onSelect = { sound ->
                choosingSound = false
                update { it.copy(sound = sound) }
            }
        )
    }

    SettingsGroup {
        SettingsRow(
            title = time,
            subtitle = "${daysLabel(alarm)} · ${soundLabel(alarm.sound)}",
            icon = Icons.Default.Alarm,
            tile = if (alarm.enabled) SettingsTile.Orange else SettingsTile.Graphite,
            onClick = onOpen,
            trailing = {
                Switch(
                    checked = alarm.enabled,
                    onCheckedChange = { on -> update { it.copy(enabled = on) } },
                    modifier = Modifier.semantics { contentDescription = time },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = SonoraTheme.colors.primaryAccent,
                        checkedBorderColor = Color.Transparent,
                        uncheckedThumbColor = Color.White,
                        uncheckedTrackColor = SonoraSurfaceHighlight,
                        uncheckedBorderColor = Color.Transparent
                    )
                )
            }
        )
        AnimatedVisibility(visible = open, enter = motionTx.expand(), exit = motionTx.collapse()) {
            Column {
                SettingsRowDivider()
                SettingsRow(title = stringResource(R.string.alarm_time), value = time, showChevron = true, onClick = { choosingTime = true })
                SettingsRowDivider()
                WeekdayRow(days = alarm.days) { day ->
                    update { it.copy(days = if (day in it.days) it.days - day else it.days + day) }
                }
                SettingsRowDivider()
                SettingsRow(
                    title = stringResource(R.string.alarm_sound),
                    subtitle = soundLabel(alarm.sound),
                    showChevron = true,
                    onClick = { choosingSound = true }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = stringResource(R.string.alarm_gentle),
                    subtitle = stringResource(R.string.alarm_gentle_subtitle),
                    checked = alarm.gentle,
                    onCheckedChange = { on -> update { it.copy(gentle = on) } }
                )
                SettingsRowDivider()
                SettingsRow(
                    title = stringResource(R.string.alarm_delete),
                    titleColor = SettingsDestructive,
                    onClick = { AlarmCenter.delete(context, alarm.id) }
                )
            }
        }
    }
}

/** The seven days, from the first of the week where the listener lives; none means once. */
@Composable
private fun WeekdayRow(days: Set<Int>, onToggle: (Int) -> Unit) {
    val locale = currentLocale()
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(
            text = stringResource(R.string.alarm_repeat),
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 22.sp, letterSpacing = 0.sp),
            color = SonoraTextPrimary
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            weekFrom(locale).forEach { day ->
                val on = day.value in days
                val name = day.getDisplayName(TextStyle.FULL_STANDALONE, locale)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (on) SonoraTheme.colors.primaryAccent else SonoraSurfaceHighlight)
                        .toggleable(value = on, role = Role.Checkbox, onValueChange = { onToggle(day.value) })
                        .semantics { contentDescription = name },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = name.take(1).uppercase(locale),
                        fontSize = 15.sp,
                        maxLines = 1,
                        color = if (on) Color.White else SonoraTextPrimary
                    )
                }
            }
        }
    }
}

/** What the system can take away from an alarm, each with the page that gives it back. */
@Composable
private fun AlarmPermissions(context: Context) {
    // Read again on coming back from the system's page.
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumed++
        onPauseOrDispose { }
    }
    val notifications = remember(resumed) { AlarmNotifications.canShow(context) }
    val overLockScreen = remember(resumed) { AlarmNotifications.canOverLockScreen(context) }
    val onTime = remember(resumed) { AlarmCenter.canRingOnTime(context) }
    if (notifications && overLockScreen && onTime) return

    fun open(action: String, forPackage: Boolean) {
        val intent = Intent(action)
        if (forPackage) intent.data = Uri.fromParts("package", context.packageName, null)
        else intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        runCatching { context.startActivity(intent) }.onFailure {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            }
        }
    }
    SettingsGroup(header = stringResource(R.string.alarm_permissions)) {
        if (!onTime && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SettingsRow(
                title = stringResource(R.string.alarm_permission_exact),
                subtitle = stringResource(R.string.alarm_permission_exact_subtitle),
                icon = Icons.Default.Alarm,
                tile = SettingsTile.Red,
                showChevron = true,
                onClick = { open(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, forPackage = true) }
            )
        }
        if (!notifications) {
            if (!onTime) SettingsRowDivider(hasLeading = true)
            SettingsRow(
                title = stringResource(R.string.alarm_permission_notifications),
                subtitle = stringResource(R.string.alarm_permission_notifications_subtitle),
                icon = Icons.Default.NotificationsOff,
                tile = SettingsTile.Red,
                showChevron = true,
                onClick = { open(Settings.ACTION_APP_NOTIFICATION_SETTINGS, forPackage = false) }
            )
        }
        if (!overLockScreen && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            if (!onTime || !notifications) SettingsRowDivider(hasLeading = true)
            SettingsRow(
                title = stringResource(R.string.alarm_permission_screen),
                subtitle = stringResource(R.string.alarm_permission_screen_subtitle),
                icon = Icons.Default.PhoneAndroid,
                tile = SettingsTile.Blue,
                showChevron = true,
                onClick = { open(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, forPackage = true) }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlarmTimeDialog(time: LocalTime, onDismiss: () -> Unit, onConfirm: (LocalTime) -> Unit) {
    val context = LocalContext.current
    val state = rememberTimePickerState(time.hour, time.minute, android.text.format.DateFormat.is24HourFormat(context))
    val accent = SonoraTheme.colors.primaryAccent
    val colors = TimePickerDefaults.colors(
        clockDialColor = SonoraSurfaceHighlight,
        clockDialSelectedContentColor = Color.White,
        clockDialUnselectedContentColor = SonoraTextPrimary,
        selectorColor = accent,
        periodSelectorBorderColor = SonoraSurfaceHighlight,
        periodSelectorSelectedContainerColor = accent,
        periodSelectorSelectedContentColor = Color.White,
        periodSelectorUnselectedContentColor = SonoraTextSecondary,
        timeSelectorSelectedContainerColor = accent,
        timeSelectorSelectedContentColor = Color.White,
        timeSelectorUnselectedContainerColor = SonoraSurfaceHighlight,
        timeSelectorUnselectedContentColor = SonoraTextPrimary
    )
    AlertDialog(
        modifier = Modifier.dialogEnter(),
        onDismissRequest = onDismiss,
        containerColor = SonoraOpaqueSurfaceCard,
        title = {
            Text(text = stringResource(R.string.alarm_time), style = MaterialTheme.typography.titleMedium, color = SonoraTextPrimary)
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // The dial needs a tall screen; the two number fields fit everywhere.
                if (LocalConfiguration.current.screenHeightDp >= 620) TimePicker(state = state, colors = colors)
                else TimeInput(state = state, colors = colors)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(LocalTime.of(state.hour, state.minute)) }) {
                Text(text = stringResource(R.string.alarm_save), color = accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.import_action_cancel), color = SonoraTextSecondary)
            }
        }
    )
}

@Composable
private fun AlarmSoundDialog(current: AlarmSound, onDismiss: () -> Unit, onSelect: (AlarmSound) -> Unit) {
    val context = LocalContext.current
    val repository = remember { MusicRepository.getInstance(context) }
    val favorites by repository.favorites.collectAsState()
    val history by repository.history.collectAsState()
    val playlists by repository.playlists.collectAsState()
    val songs = remember(favorites, history) { (history.take(RECENT_SONGS) + favorites).distinctBy { it.id } }

    AlertDialog(
        modifier = Modifier.dialogEnter(),
        onDismissRequest = onDismiss,
        containerColor = SonoraOpaqueSurfaceCard,
        title = {
            Text(text = stringResource(R.string.alarm_sound), style = MaterialTheme.typography.titleMedium, color = SonoraTextPrimary)
        },
        text = {
            LazyColumn(modifier = Modifier.height(420.dp)) {
                item {
                    SettingsChoiceRow(
                        title = stringResource(R.string.alarm_sound_favorites),
                        selected = current.kind == AlarmSoundKind.FAVORITES,
                        onClick = { onSelect(AlarmSound()) }
                    )
                }
                val filled = playlists.filter { it.tracks.isNotEmpty() }
                if (filled.isNotEmpty()) {
                    item { SoundHeader(stringResource(R.string.alarm_sound_playlists)) }
                    items(filled, key = { "p:${it.id}" }) { playlist ->
                        SettingsChoiceRow(
                            title = playlist.name,
                            selected = current.kind == AlarmSoundKind.PLAYLIST && current.playlistId == playlist.id,
                            onClick = { onSelect(AlarmSound(AlarmSoundKind.PLAYLIST, playlistId = playlist.id, name = playlist.name)) }
                        )
                    }
                }
                if (songs.isNotEmpty()) {
                    item { SoundHeader(stringResource(R.string.alarm_sound_songs)) }
                    items(songs, key = { "s:${it.id}" }) { track ->
                        SettingsChoiceRow(
                            title = track.title,
                            subtitle = track.artist,
                            selected = current.kind == AlarmSoundKind.SONG && current.track?.id == track.id,
                            onClick = { onSelect(AlarmSound(AlarmSoundKind.SONG, track = withoutExpiringStream(track))) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.action_close), color = SonoraTextSecondary)
            }
        }
    )
}

@Composable
private fun SoundHeader(text: String) {
    SettingsFootnote(text = text, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 4.dp))
}

@Composable
private fun soundLabel(sound: AlarmSound): String = when (sound.kind) {
    AlarmSoundKind.FAVORITES -> stringResource(R.string.alarm_sound_favorites)
    AlarmSoundKind.PLAYLIST -> sound.name.orEmpty()
    AlarmSoundKind.SONG -> sound.track?.let { "${it.title} – ${it.artist}" }.orEmpty()
}

@Composable
private fun daysLabel(alarm: Alarm): String {
    val locale = currentLocale()
    return when (alarm.days) {
        emptySet<Int>() -> stringResource(R.string.alarm_once)
        WORKDAYS + WEEKEND -> stringResource(R.string.alarm_every_day)
        WORKDAYS -> stringResource(R.string.alarm_workdays)
        WEEKEND -> stringResource(R.string.alarm_weekend)
        else -> weekFrom(locale).filter { it.value in alarm.days }.joinToString(", ") { it.getDisplayName(TextStyle.SHORT, locale) }
    }
}

private fun nextLabel(context: Context, atMs: Long): String {
    val at = Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault())
    val day = DateTimeFormatter.ofPattern("EEEE", context.resources.configuration.locales[0]).format(at)
    return "$day, ${formatTime(context, at.toLocalTime())}"
}

private fun weekFrom(locale: Locale): List<DayOfWeek> {
    val first = WeekFields.of(locale).firstDayOfWeek
    return (0L..6L).map { first.plus(it) }
}

@Composable
private fun currentLocale(): Locale = LocalConfiguration.current.locales[0]

private const val RECENT_SONGS = 50

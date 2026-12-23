package org.sonora.android.ui.recap

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.sonora.android.R
import org.sonora.android.account.LFlyAccount
import org.sonora.android.api.Track
import org.sonora.android.chat.DemoChat
import org.sonora.android.chat.ProfileStore
import org.sonora.android.chat.TaggedArtist
import org.sonora.android.data.ListeningLog
import org.sonora.android.data.MonthListening
import org.sonora.android.data.MonthRecap
import org.sonora.android.data.recap
import org.sonora.android.ui.chat.ArtistPicture
import org.sonora.android.ui.chat.ChatPink
import org.sonora.android.ui.chat.ChatPurple
import org.sonora.android.ui.chat.FullScreenDialogWindow
import org.sonora.android.ui.chat.encodeJpeg
import org.sonora.android.ui.home.HomeDimens
import org.sonora.android.ui.home.homeLiquidGlass
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.pressScale
import java.io.File
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/** In the first days of a month the one just ended is still the one to look at. */
private const val LAST_MONTH_UNTIL_DAY = 7

/** Fewer songs than this do not make a month worth showing in Home. */
private const val MIN_SONGS = 5

private val Soft = Color.White.copy(alpha = 0.7f)

internal fun monthName(month: YearMonth, locale: Locale): String =
    month.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }

/** The month to open on: the one just ended in the first days of the next, else the one under way. */
internal fun monthToShow(today: LocalDate, months: List<String>): String? {
    val current = YearMonth.from(today)
    val previous = current.minusMonths(1).toString()
    return when {
        today.dayOfMonth <= LAST_MONTH_UNTIL_DAY && previous in months -> previous
        current.toString() in months -> current.toString()
        else -> months.firstOrNull()
    }
}

/** "Il tuo mese" in Home: a card like the DJ's, there once the month has something to tell. */
@Composable
internal fun HomeMonthCard(recap: MonthRecap, onPlayList: (List<Track>, Int) -> Unit, modifier: Modifier = Modifier) {
    val scheme = LocalBackgroundScheme.current
    var open by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val locale = LocalContext.current.resources.configuration.locales[0]
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = HomeDimens.Gutter)
            .pressScale(interaction)
            .homeLiquidGlass(shape = RoundedCornerShape(HomeDimens.HeroRadius), fallbackColor = scheme.glassTint)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button) { open = true }
            .padding(14.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(HomeDimens.Target)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(ChatPurple, ChatPink)))
        ) {
            Icon(Icons.Default.CalendarMonth, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.month_title, monthName(recap.month, locale)),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 25.sp, letterSpacing = (-0.4).sp),
                color = scheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                pluralStringResource(R.plurals.month_minutes, recap.minutes.toInt(), number(recap.minutes, locale)) + " · " + recap.topSongs.first().track.title,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 19.sp),
                color = scheme.onBackgroundSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(12.dp))
        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = scheme.onBackgroundSecondary)
    }
    if (open) MonthRecapDialog(onDismiss = { open = false }, onPlayList = onPlayList)
}

/** The recap Home's card stands for; null while there is too little to tell. */
@Composable
internal fun rememberHomeRecap(): MonthRecap? {
    val log = ListeningLog.getInstance(LocalContext.current)
    val current by log.current.collectAsState()
    val recap by produceState<MonthRecap?>(null, current) {
        value = withContext(Dispatchers.IO) {
            monthToShow(LocalDate.now(), log.months())?.let { log.load(it) }?.recap()?.takeIf { it.songCount >= MIN_SONGS }
        }
    }
    return recap
}

internal fun number(value: Long, locale: Locale): String = NumberFormat.getIntegerInstance(locale).format(value)

/** A month's page: the time listened, the songs and artists at the top, and the days. */
@Composable
internal fun MonthRecapDialog(onDismiss: () -> Unit, onPlayList: (List<Track>, Int) -> Unit) {
    val context = LocalContext.current
    val log = ListeningLog.getInstance(context)
    val current by log.current.collectAsState()
    val months by produceState<List<String>?>(null) { value = withContext(Dispatchers.IO) { log.months() } }
    var picked by remember { mutableStateOf<String?>(null) }
    val shown = picked ?: months?.let { monthToShow(LocalDate.now(), it) }
    // The figures too are made off the main thread: a month can hold thousands of songs.
    val loaded by produceState<Pair<MonthListening?, MonthRecap?>?>(null, shown, current) {
        value = shown?.let { withContext(Dispatchers.IO) { log.load(it).let { month -> month to month?.recap() } } }
    }
    val recap = loaded?.second
    val locale = context.resources.configuration.locales[0]

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        FullScreenDialogWindow()
        Column(
            Modifier
                .fillMaxSize()
                .background(Color(0xFF0D0D0F))
                .background(Brush.verticalGradient(0f to ChatPurple.copy(alpha = 0.55f), 0.35f to ChatPink.copy(alpha = 0.22f), 0.7f to Color.Transparent))
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(4.dp)) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.month_close), tint = Color.White)
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState())
                ) {
                    val list = months.orEmpty()
                    if (list.size > 1) list.forEach { m ->
                        val on = m == shown
                        Text(
                            monthName(YearMonth.parse(m), locale),
                            color = if (on) Color.Black else Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (on) Color.White else Color.White.copy(alpha = 0.14f))
                                .selectable(selected = on, role = Role.Tab) { picked = m }
                                .padding(horizontal = 14.dp, vertical = 9.dp)
                        )
                    }
                }
            }
            if (recap == null) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                    // Nothing yet, once the months have been read.
                    if (months != null && (shown == null || loaded != null)) {
                        Text(stringResource(R.string.month_empty), color = Soft, textAlign = TextAlign.Center)
                    }
                }
            } else {
                MonthPage(recap, loaded?.first?.days.orEmpty(), locale, onPlayList, Modifier.weight(1f))
                ShareRow(recap, onPosted = onDismiss)
            }
        }
    }
}

@Composable
private fun MonthPage(recap: MonthRecap, days: Map<Int, Long>, locale: Locale, onPlayList: (List<Track>, Int) -> Unit, modifier: Modifier) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Text(
            monthName(recap.month, locale) + " " + recap.month.year,
            color = Soft,
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp,
            modifier = Modifier.padding(top = 12.dp),
        )
        Text(number(recap.minutes, locale), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 68.sp, lineHeight = 72.sp, letterSpacing = (-2).sp)
        Text(stringResource(R.string.month_minutes_label), color = Color.White, fontSize = 17.sp)
        recap.countedFromDay?.let { day ->
            Text(stringResource(R.string.month_counted_from, dayName(recap.month, day, locale)), color = Soft, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        }
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.height(IntrinsicSize.Min)) {
            Figure(recap.songCount.toString(), stringResource(R.string.month_songs), Modifier.weight(1f).fillMaxHeight())
            Figure(recap.artistCount.toString(), stringResource(R.string.month_artists), Modifier.weight(1f).fillMaxHeight())
            Figure(recap.busiestDay?.toString() ?: "–", stringResource(R.string.month_busiest), Modifier.weight(1f).fillMaxHeight())
        }

        Heading(stringResource(R.string.month_top_songs))
        val tracks = recap.topSongs.map { it.track }
        recap.topSongs.forEachIndexed { i, song ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onPlayList(tracks, i) }
                    .heightIn(min = 48.dp)
                    .padding(vertical = 6.dp)
            ) {
                Text("${i + 1}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, textAlign = TextAlign.Center, modifier = Modifier.width(28.dp))
                Spacer(Modifier.width(8.dp))
                AsyncImage(
                    song.track.artworkUrl, null, contentScale = ContentScale.Crop,
                    modifier = Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.1f))
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(song.track.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(song.track.artist, color = Soft, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                Text(pluralStringResource(R.plurals.month_plays, song.plays, song.plays), color = Soft, fontSize = 13.sp)
            }
        }

        Heading(stringResource(R.string.month_top_artists))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            recap.topArtists.forEach { artist ->
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(88.dp)) {
                    ArtistPicture(TaggedArtist(artist.name, artist.name, null), 88.dp)
                    Spacer(Modifier.height(8.dp))
                    Text(artist.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val minutes = (artist.listenedMs / 60_000L).toInt()
                    Text(pluralStringResource(R.plurals.month_minutes, minutes, number(minutes.toLong(), locale)), color = Soft, fontSize = 12.sp)
                }
            }
        }

        Heading(stringResource(R.string.month_days))
        DayBars(recap.month, days, locale)
        Spacer(Modifier.height(24.dp))
    }
}

internal fun dayName(month: YearMonth, day: Int, locale: Locale): String =
    java.time.format.DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMMM"), locale)
        .format(month.atDay(day.coerceIn(1, month.lengthOfMonth())))

@Composable
private fun Heading(text: String) {
    Text(
        text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 22.sp, letterSpacing = (-0.3).sp,
        modifier = Modifier.padding(top = 28.dp, bottom = 10.dp).semantics { heading() }
    )
}

@Composable
private fun Figure(value: String, label: String, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.1f))
            .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
        Text(value, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 24.sp)
        Text(label, color = Soft, fontSize = 12.sp, maxLines = 2)
    }
}

/** A bar for each day of the month, as tall as the time listened on it. */
@Composable
private fun DayBars(month: YearMonth, days: Map<Int, Long>, locale: Locale) {
    val most = days.maxByOrNull { it.value } ?: return
    val minutes = (most.value / 60_000L).toInt()
    val best = dayName(month, most.key, locale) + ", " + pluralStringResource(R.plurals.month_minutes, minutes, number(minutes.toLong(), locale))
    val spoken = stringResource(R.string.month_busiest) + ": " + best
    Column(Modifier.clearAndSetSemantics { contentDescription = spoken }) {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth().height(90.dp)) {
            for (day in 1..month.lengthOfMonth()) {
                val share = (days[day] ?: 0L).toFloat() / most.value.coerceAtLeast(1L)
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(share.coerceIn(0.03f, 1f))
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (day == most.key) ChatPink else Color.White.copy(alpha = if (share > 0f) 0.55f else 0.16f))
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(best, color = Soft, fontSize = 13.sp)
    }
}

/** Share the month as a picture: to any app, or on the profile for friends (signed in). */
@Composable
private fun ShareRow(recap: MonthRecap, onPosted: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val user by LFlyAccount.user.collectAsState()
    val demo by DemoChat.active.collectAsState()
    var busy by remember { mutableStateOf(false) }
    val caption = stringResource(R.string.month_title, monthName(recap.month, context.resources.configuration.locales[0]))
    val posted = stringResource(R.string.month_posted)
    val failed = stringResource(R.string.month_failed)

    fun run(block: suspend () -> Boolean) {
        busy = true
        scope.launch {
            val ok = runCatching { block() }.getOrDefault(false)
            // Closing the page cancels the work: that is not a failure to report.
            if (!ok && isActive) Toast.makeText(context, failed, Toast.LENGTH_SHORT).show()
            busy = false
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        ActionPill(stringResource(R.string.month_share), strong = user == null && demo == null, busy = busy, Modifier.weight(1f)) {
            run {
                shareImage(context, MonthPicture.draw(context, recap))
                true
            }
        }
        if (user != null || demo != null) {
            ActionPill(stringResource(R.string.month_post), strong = true, busy = busy, Modifier.weight(1f)) {
                run {
                    val image = MonthPicture.draw(context, recap)
                    val encoded = withContext(Dispatchers.Default) { encodeJpeg(image) }
                    ProfileStore.postMoment(encoded, recap.topSongs.first().track, caption).isSuccess.also {
                        if (it) {
                            Toast.makeText(context, posted, Toast.LENGTH_SHORT).show()
                            onPosted()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionPill(text: String, strong: Boolean, busy: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(if (strong) Color.White else Color.White.copy(alpha = 0.16f))
            .clickable(enabled = !busy, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 14.dp)
    ) {
        if (busy && strong) CircularProgressIndicator(color = Color.Black, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
        else Text(text, color = if (strong) Color.Black else Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private suspend fun shareImage(context: Context, image: android.graphics.Bitmap) {
    val uri = withContext(Dispatchers.IO) {
        val file = File(File(context.cacheDir, "moments").apply { mkdirs() }, "month.jpg")
        file.outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
        FileProvider.getUriForFile(context, context.packageName + ".moments", file)
    }
    val send = Intent(Intent.ACTION_SEND)
        .setType("image/jpeg")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The chooser shows a preview, and passes on the permission to read the picture.
    send.clipData = android.content.ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, null))
}

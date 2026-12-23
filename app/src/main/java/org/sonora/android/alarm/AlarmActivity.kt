package org.sonora.android.alarm

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.sonora.android.AppLanguage
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.data.MusicRepository
import org.sonora.android.playback.PlaybackManager
import org.sonora.android.ui.components.TrackThumb
import org.sonora.android.ui.theme.SonoraPillButton
import org.sonora.android.ui.theme.SonoraSurfaceHighlight
import org.sonora.android.ui.theme.SonoraTextPrimary
import org.sonora.android.ui.theme.SonoraTextSecondary
import org.sonora.android.ui.theme.SonoraTheme
import org.sonora.android.ui.theme.liquidAmbientBackground
import java.time.LocalTime

/** The ringing alarm, over the lock screen: the time, the song, Snooze and Stop. */
class AlarmActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_START = "start"

        /** [startsIt]: the system refused the alarm's service, so opening this screen starts it. */
        fun intent(context: Context, alarmId: String, startsIt: Boolean = false): Intent =
            Intent(context, AlarmActivity::class.java)
                .putExtra(AlarmReceiver.EXTRA_ALARM, alarmId)
                .putExtra(EXTRA_START, startsIt)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()

        val startsIt = savedInstanceState == null && intent.getBooleanExtra(EXTRA_START, false)
        if (AlarmService.ringing.value == null) {
            if (!startsIt) {
                finish()
                return
            }
            AlarmService.ring(this, intent.getStringExtra(AlarmReceiver.EXTRA_ALARM).orEmpty())
        }
        lifecycleScope.launch {
            withTimeoutOrNull(5_000L) { AlarmService.ringing.first { it != null } }
            AlarmService.ringing.first { it == null }
            finish()
        }

        val repository = MusicRepository.getInstance(this)
        val playback = PlaybackManager.getInstance(this)
        setContent {
            val themeStyle by repository.themeStyle.collectAsState()
            val appearanceMode by repository.appearanceMode.collectAsState()
            val accent by repository.accentColor.collectAsState()
            val ringing by AlarmService.ringing.collectAsState()
            val playing by playback.playbackState.collectAsState()
            SonoraTheme(themeStyle = themeStyle, appearanceMode = appearanceMode, accentColor = Color(accent)) {
                AlarmScreen(
                    song = playing.currentTrack.takeIf { ringing?.tone == false },
                    tone = ringing?.tone == true,
                    onSnooze = { AlarmService.snooze(this) },
                    onStop = { AlarmService.stop(this) }
                )
            }
        }
    }
}

@Composable
private fun AlarmScreen(song: Track?, tone: Boolean, onSnooze: () -> Unit, onStop: () -> Unit) {
    val context = LocalContext.current
    var time by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            time = LocalTime.now()
            delay(1_000L)
        }
    }
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().background(SonoraTheme.colors.background).liquidAmbientBackground().safeDrawingPadding(),
        contentAlignment = Alignment.Center
    ) {
        val roomForCover = maxHeight >= 520.dp
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(text = stringResource(R.string.alarm_title), fontSize = 17.sp, color = SonoraTextSecondary)
                Text(
                    text = formatTime(context, time),
                    fontSize = 72.sp,
                    lineHeight = 80.sp,
                    fontWeight = FontWeight.Light,
                    textAlign = TextAlign.Center,
                    color = SonoraTextPrimary
                )
                if (song != null) {
                    if (roomForCover) {
                        Spacer(Modifier.height(28.dp))
                        TrackThumb(url = song.coverUrl, size = 180.dp)
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = song.title, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold,
                        color = SonoraTextPrimary, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = song.artist, fontSize = 16.sp, lineHeight = 22.sp,
                        color = SonoraTextSecondary, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                } else if (tone) {
                    Spacer(Modifier.height(12.dp))
                    Text(text = stringResource(R.string.alarm_phone_sound), fontSize = 16.sp, color = SonoraTextSecondary)
                }
            }
            // Snooze is the larger and nearer one: a sleepy tap must not turn the alarm off.
            val button = Modifier.widthIn(max = 420.dp).fillMaxWidth()
            SonoraPillButton(onClick = onSnooze, modifier = button.heightIn(min = 72.dp)) {
                Text(text = stringResource(R.string.alarm_snooze), fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(14.dp))
            SonoraPillButton(
                onClick = onStop,
                modifier = button.heightIn(min = 56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SonoraSurfaceHighlight, contentColor = SonoraTextPrimary)
            ) {
                Text(text = stringResource(R.string.alarm_stop), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

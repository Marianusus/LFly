package org.sonora.android.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.sonora.android.R
import org.sonora.android.ui.theme.LocalBackgroundScheme

/**
 * "Che canzone è?": Google's own song search listens and answers on its page, or Shazam where it
 * is installed instead. LFly does not record and no audio passes through it.
 */
internal object SongRecognition {
    private const val GOOGLE = "com.google.android.googlequicksearchbox"
    private const val SHAZAM = "com.shazam.android"

    /** Opens the first one that is there; false when there is none. */
    fun open(context: Context): Boolean {
        val google = Intent("$GOOGLE.MUSIC_SEARCH").setPackage(GOOGLE)
        if (launch(context, google)) return true
        return context.packageManager.getLaunchIntentForPackage(SHAZAM)?.let { launch(context, it) } == true
    }

    private fun launch(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        // The action is not a documented one: a Google app that keeps it to itself counts as absent.
        false
    }
}

/** The pill on the empty search page. */
@Composable
internal fun RecognizeSongPill(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scheme = LocalBackgroundScheme.current
    val missing = stringResource(R.string.recognize_missing)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(CircleShape)
            .background(scheme.onBackground.copy(alpha = 0.1f))
            .clickable(role = Role.Button) {
                if (!SongRecognition.open(context)) Toast.makeText(context, missing, Toast.LENGTH_LONG).show()
            }
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp)
    ) {
        Icon(Icons.Default.GraphicEq, contentDescription = null, tint = scheme.accent, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.recognize_song), style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = scheme.onBackground)
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.recognize_with), style = MaterialTheme.typography.labelMedium, color = scheme.onBackgroundSecondary)
    }
}

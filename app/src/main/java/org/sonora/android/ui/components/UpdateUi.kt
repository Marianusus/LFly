package org.sonora.android.ui.components

import org.sonora.android.ui.theme.dialogEnter

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.sonora.android.R
import org.sonora.android.update.AppUpdate
import org.sonora.android.update.AppUpdates
import org.sonora.android.update.UpdateState
import org.sonora.android.ui.theme.SonoraOpaqueSurfaceCard
import org.sonora.android.ui.theme.SonoraTextPrimary
import org.sonora.android.ui.theme.SonoraTextSecondary

/** The update dialog: offered at launch, and it follows the download until Android takes over. */
@Composable
fun UpdatePrompt() {
    val context = LocalContext.current
    val state by AppUpdates.state.collectAsState()
    val prompt by AppUpdates.promptOnLaunch.collectAsState()
    val update = when (val s = state) {
        is UpdateState.Available -> s.update
        is UpdateState.Downloading -> s.update
        // Under Android's own window, and in its place until that opens.
        is UpdateState.Installing -> s.update
        is UpdateState.Failed -> s.update
        else -> null
    } ?: return
    if (!prompt) return
    val current = AppUpdates.currentVersion(context)
    AlertDialog(
        modifier = Modifier.dialogEnter(),
        onDismissRequest = { if (state !is UpdateState.Downloading) AppUpdates.putOff(context, update) },
        containerColor = SonoraOpaqueSurfaceCard,
        shape = RoundedCornerShape(20.dp),
        title = {
            Text(
                stringResource(R.string.update_title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = SonoraTextPrimary)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.update_body, update.version, current), color = SonoraTextPrimary)
                // The notes take what the rest leaves: in a low window they hid the progress below them.
                UpdateNotes(update, Modifier.weight(1f, fill = false))
                UpdateProgress(state)
            }
        },
        confirmButton = {
            if (state is UpdateState.Available || state is UpdateState.Failed) {
                Button(onClick = { AppUpdates.install(context, update) }) { Text(stringResource(R.string.update_action)) }
            }
        },
        dismissButton = {
            if (state !is UpdateState.Downloading) {
                TextButton(onClick = { AppUpdates.putOff(context, update) }) {
                    Text(stringResource(R.string.update_later), color = SonoraTextSecondary)
                }
            }
        }
    )
}

@Composable
private fun UpdateNotes(update: AppUpdate, modifier: Modifier = Modifier) {
    val notes = remember(update.notes) { plainNotes(update.notes) }
    if (notes.isBlank()) return
    Text(
        text = notes,
        style = MaterialTheme.typography.bodySmall,
        color = SonoraTextSecondary,
        modifier = modifier
            .heightIn(max = 220.dp)
            .verticalScroll(rememberScrollState())
    )
}

@Composable
private fun UpdateProgress(state: UpdateState) {
    when (state) {
        is UpdateState.Downloading -> {
            Text(stringResource(R.string.update_downloading, (state.progress * 100).toInt()), color = SonoraTextSecondary)
            LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
        }
        is UpdateState.Installing -> Text(stringResource(R.string.update_installing), color = SonoraTextSecondary)
        is UpdateState.Failed -> Text(
            stringResource(if (state.update == null) R.string.update_check_failed else R.string.update_failed, stringResource(state.reason)),
            color = MaterialTheme.colorScheme.error
        )
        else -> Unit
    }
}

/** Settings › Info: the version, and a button that looks for an update now. */
@Composable
fun UpdateSettingsRow(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state by AppUpdates.state.collectAsState()
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.update_version, AppUpdates.currentVersion(context)),
            style = MaterialTheme.typography.bodyMedium,
            color = SonoraTextSecondary
        )
        when (val s = state) {
            is UpdateState.Available -> {
                Text(stringResource(R.string.update_body, s.update.version, AppUpdates.currentVersion(context)), color = SonoraTextPrimary)
                Button(onClick = { AppUpdates.install(context, s.update) }) { Text(stringResource(R.string.update_action)) }
            }
            is UpdateState.Downloading -> UpdateProgress(s)
            is UpdateState.Installing -> {
                UpdateProgress(s)
                // Android's window was closed or never came: it opens again.
                OutlinedButton(onClick = { AppUpdates.install(context, s.update) }) { Text(stringResource(R.string.update_action)) }
            }
            else -> {
                when (s) {
                    UpdateState.Checking -> Text(stringResource(R.string.update_checking), color = SonoraTextSecondary)
                    UpdateState.UpToDate -> Text(stringResource(R.string.update_up_to_date), color = SonoraTextSecondary)
                    is UpdateState.Failed -> UpdateProgress(s)
                    else -> Unit
                }
                OutlinedButton(
                    onClick = { AppUpdates.check(context, manual = true) },
                    enabled = s != UpdateState.Checking
                ) { Text(stringResource(R.string.update_check)) }
            }
        }
    }
}

/** Release notes are Markdown; the dialog shows them as plain text. */
internal fun plainNotes(markdown: String): String =
    markdown
        .replace(Regex("""\*\*(.+?)\*\*"""), "$1")
        .replace(Regex("""`([^`]+)`"""), "$1")
        .replace(Regex("""^#{1,6}\s*""", RegexOption.MULTILINE), "")
        .replace(Regex("""^\s*[-*]\s+""", RegexOption.MULTILINE), "• ")
        .replace(Regex("""\[([^\]]+)]\([^)]+\)"""), "$1")
        .trim()

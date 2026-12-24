package org.sonora.android.ui.collection

import org.sonora.android.ui.theme.dialogEnter

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.sonora.android.R
import org.sonora.android.data.Playlist
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.SonoraOpaqueSurfaceCard
import org.sonora.android.ui.theme.SonoraStatusOffline
import org.sonora.android.ui.theme.onColorFor

/*
 * The playlist dialogs every playlist page variant shares (Classic, Full cover, Sound light),
 * so a change to editing or deleting is made once.
 */

/** Rename, describe and re-cover [playlist]. [onSave] gets trimmed values, blanks as null. */
@Composable
fun PlaylistEditDialog(
    playlist: Playlist,
    onDismiss: () -> Unit,
    onSave: (name: String, description: String?, coverUrl: String?) -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    var name by rememberSaveable(playlist.id) { mutableStateOf(playlist.name) }
    var description by rememberSaveable(playlist.id) { mutableStateOf(playlist.description ?: "") }
    var coverUrl by rememberSaveable(playlist.id) { mutableStateOf(playlist.coverUrl ?: "") }
    AlertDialog(
        modifier = Modifier.dialogEnter(),
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = SonoraOpaqueSurfaceCard,
        title = {
            Text(
                text = stringResource(R.string.playlist_edit_action),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = scheme.onBackground,
            )
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.playlist_name_label), color = scheme.onBackgroundSecondary) },
                    singleLine = true,
                    colors = playlistTextFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.playlist_description_label), color = scheme.onBackgroundSecondary) },
                    maxLines = 3,
                    colors = playlistTextFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = coverUrl,
                    onValueChange = { coverUrl = it },
                    label = { Text(stringResource(R.string.playlist_cover_url_label), color = scheme.onBackgroundSecondary) },
                    singleLine = true,
                    colors = playlistTextFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank(),
                onClick = {
                    if (name.isNotBlank()) {
                        onSave(
                            name.trim(),
                            description.trim().takeIf { it.isNotBlank() },
                            coverUrl.trim().takeIf { it.isNotBlank() },
                        )
                        onDismiss()
                    }
                },
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = scheme.accent,
                    contentColor = onColorFor(scheme.accent),
                ),
                modifier = Modifier.heightIn(min = CollectionMetrics.ActionSize),
            ) {
                Text(stringResource(R.string.playlist_save_action), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.playlist_cancel_action), color = scheme.onBackgroundSecondary)
            }
        },
    )
}

/** Asks before deleting the playlist called [playlistName]. */
@Composable
fun PlaylistDeleteDialog(
    playlistName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    AlertDialog(
        modifier = Modifier.dialogEnter(),
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = SonoraOpaqueSurfaceCard,
        title = {
            Text(
                text = stringResource(R.string.playlist_delete_confirm_title),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = scheme.onBackground,
            )
        },
        text = {
            Text(
                text = stringResource(R.string.playlist_delete_confirm_message, playlistName),
                color = scheme.onBackgroundSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    onDismiss()
                    onConfirm()
                },
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SonoraStatusOffline,
                    contentColor = onColorFor(SonoraStatusOffline),
                ),
                modifier = Modifier.heightIn(min = CollectionMetrics.ActionSize),
            ) {
                Text(stringResource(R.string.playlist_delete_confirm_action), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.playlist_cancel_action), color = scheme.onBackgroundSecondary)
            }
        },
    )
}

@Composable
private fun playlistTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = LocalBackgroundScheme.current.onBackground,
    unfocusedTextColor = LocalBackgroundScheme.current.onBackground,
    focusedBorderColor = LocalBackgroundScheme.current.accent,
    unfocusedBorderColor = LocalBackgroundScheme.current.glassBorder,
)

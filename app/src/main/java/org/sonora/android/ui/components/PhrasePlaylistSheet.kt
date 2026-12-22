package org.sonora.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.api.YouTubeMusicClient
import org.sonora.android.chat.SharedPlaylist
import org.sonora.android.data.MusicRepository
import org.sonora.android.data.YouTubePhraseSource
import org.sonora.android.data.makePhrasePlaylist
import org.sonora.android.data.songIdentity
import org.sonora.android.ui.chat.SharedPlaylistSheet
import org.sonora.android.ui.theme.GlassChip
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.SonoraOpaqueSurfaceCard
import org.sonora.android.ui.theme.SonoraOverlay
import org.sonora.android.ui.theme.SonoraSurfaceHighlight
import org.sonora.android.ui.theme.onColorFor

private const val PHRASE_MAX_CHARS = 120

/**
 * "Playlist from a phrase": what to listen to in the listener's own words, then the songs found,
 * to play or to save. Closing it, or Cancel, stops the search.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PhrasePlaylistSheet(
    onDismiss: () -> Unit,
    onPlay: (name: String, songs: List<Track>, index: Int) -> Unit,
    onSave: (name: String, songs: List<Track>) -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val source = remember { YouTubePhraseSource(YouTubeMusicClient()) }
    var phrase by rememberSaveable { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var problem by remember { mutableStateOf<Int?>(null) }
    var made by remember { mutableStateOf<SharedPlaylist?>(null) }

    made?.let { playlist ->
        // Closed without playing or saving: back to the phrase, to change it.
        var used by remember(playlist) { mutableStateOf(false) }
        SharedPlaylistSheet(
            playlist = playlist,
            from = null,
            onDismiss = { if (used) onDismiss() else made = null },
            onPlay = { index -> used = true; onPlay(playlist.name, playlist.tracks, index) },
            onSave = { used = true; onSave(playlist.name, playlist.tracks) },
        )
        return
    }

    fun create() {
        val wanted = phrase.trim()
        if (wanted.isEmpty() || job != null) return
        keyboard?.hide()
        problem = null
        job = scope.launch {
            try {
                val repository = MusicRepository.getInstance(context)
                val songs = withContext(Dispatchers.Default) {
                    val disliked = repository.dislikedTracks.value.map { songIdentity(it) }.toSet()
                    makePhrasePlaylist(wanted, source) { repository.isDisliked(it.id) || songIdentity(it) in disliked }
                }
                if (songs.isEmpty()) problem = R.string.phrase_playlist_none
                else made = SharedPlaylist.of(wanted.replaceFirstChar { it.uppercase() }, null, songs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = R.string.phrase_playlist_failed
            }
            job = null
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SonoraOpaqueSurfaceCard,
        contentColor = scheme.onBackground,
        scrimColor = SonoraOverlay,
        dragHandle = { BottomSheetDefaults.DragHandle(color = SonoraSurfaceHighlight) },
    ) {
        val working = job != null
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            Text(
                text = stringResource(R.string.phrase_playlist_title),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = scheme.onBackground,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.phrase_playlist_body),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onBackgroundSecondary,
            )
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = phrase,
                onValueChange = {
                    phrase = it.replace('\n', ' ').take(PHRASE_MAX_CHARS)
                    problem = null
                },
                enabled = !working,
                placeholder = { Text(stringResource(R.string.phrase_playlist_hint), color = scheme.onBackgroundTertiary) },
                maxLines = 3,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { create() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = scheme.onBackground,
                    unfocusedTextColor = scheme.onBackground,
                    disabledTextColor = scheme.onBackgroundSecondary,
                    focusedBorderColor = scheme.accent,
                    unfocusedBorderColor = scheme.glassBorder,
                    disabledBorderColor = scheme.glassBorder,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            if (working) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { liveRegion = LiveRegionMode.Polite },
                ) {
                    CircularProgressIndicator(color = scheme.accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.phrase_playlist_working), color = scheme.onBackgroundSecondary, modifier = Modifier.weight(1f))
                    TextButton(onClick = { job?.cancel(); job = null }) {
                        Text(stringResource(R.string.phrase_playlist_cancel), color = scheme.onBackgroundSecondary)
                    }
                }
            } else {
                problem?.let {
                    Text(
                        text = stringResource(it),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onBackground,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    Spacer(Modifier.height(12.dp))
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (example in listOf(
                        R.string.phrase_playlist_example_1,
                        R.string.phrase_playlist_example_2,
                        R.string.phrase_playlist_example_3,
                        R.string.phrase_playlist_example_4,
                    )) {
                        val text = stringResource(example)
                        GlassChip(label = text, selected = false, onClick = { phrase = text; create() })
                    }
                }
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = ::create,
                    enabled = phrase.isNotBlank(),
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(containerColor = scheme.accent, contentColor = onColorFor(scheme.accent)),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.phrase_playlist_create), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

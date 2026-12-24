package org.sonora.android.ui.components

import org.sonora.android.ui.theme.dialogEnter

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.flow.first
import org.sonora.android.R
import org.sonora.android.api.TikTokAudioImporter
import org.sonora.android.api.TikTokVideo
import org.sonora.android.api.plainWords
import org.sonora.android.data.MusicRepository
import org.sonora.android.ui.theme.SonoraDivider
import org.sonora.android.ui.theme.SonoraOpaqueSurfaceCard
import org.sonora.android.ui.theme.SonoraTextPrimary
import org.sonora.android.ui.theme.SonoraTextSecondary
import org.sonora.android.ui.theme.SonoraTextTertiary
import java.io.File

internal val TikTokPink = Color(0xFFFE2C55)

private sealed interface TikTokStep {
    data object Idle : TikTokStep
    data object Reading : TikTokStep
    data class Ready(val video: TikTokVideo) : TikTokStep
    data class Saving(val video: TikTokVideo, val progress: Float) : TikTokStep
    data class Done(val video: TikTokVideo) : TikTokStep
    data class Failed(val message: String) : TikTokStep
}

/** The video being read or saved. */
private val tikTokRun = ImportRun<TikTokStep>(TikTokStep.Idle)

/** What the import window keeps of the TikTok side. */
internal object TikTokRun {
    /** The shared link already being read, so a turned phone does not read it again. */
    internal var sharedLink: String? = null

    fun clear() {
        sharedLink = null
        tikTokRun.clear()
    }
}

/** The dialog opened when a TikTok link is shared to LFly. */
@Composable
fun TikTokImportDialog(link: String, onDismiss: () -> Unit) {
    var busy by remember { mutableStateOf(false) }
    val close = {
        TikTokRun.clear()
        onDismiss()
    }
    AlertDialog(
        modifier = Modifier.dialogEnter(),
        onDismissRequest = { if (!busy) close() },
        containerColor = SonoraOpaqueSurfaceCard,
        shape = RoundedCornerShape(20.dp),
        title = {
            Text(
                text = stringResource(R.string.tiktok_dialog_title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = SonoraTextPrimary)
            )
        },
        text = {
            Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                TikTokImportBody(initialLink = link, onBusyChange = { busy = it }, onClose = close)
            }
        },
        confirmButton = {},
        dismissButton = {}
    )
}

/**
 * Paste a TikTok link, see which video it is, save its audio into the library. Reading and saving
 * happen in steps the listener sees: the video's cover and name before anything is downloaded.
 */
@Composable
fun TikTokImportBody(
    initialLink: String = "",
    onBusyChange: (Boolean) -> Unit = {},
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val importer = remember(context) { TikTokAudioImporter(tempDir = context.cacheDir) }
    var link by rememberSaveable { mutableStateOf(initialLink) }
    val step = tikTokRun.state
    val notALink = stringResource(R.string.tiktok_not_a_link)

    LaunchedEffect(step) { onBusyChange(step is TikTokStep.Reading || step is TikTokStep.Saving) }

    fun read() {
        val url = TikTokAudioImporter.extractTikTokUrl(link)
        if (url == null) {
            tikTokRun.start(TikTokStep.Failed(notALink)) {}
            return
        }
        tikTokRun.start(TikTokStep.Reading) { tell ->
            val answer = importer.resolve(url).fold(
                onSuccess = { TikTokStep.Ready(it) },
                onFailure = { TikTokStep.Failed(context.plainWords(it, R.string.tiktok_error_refused)) }
            )
            tell(answer)
        }
    }

    fun save(video: TikTokVideo) {
        tikTokRun.start(TikTokStep.Saving(video, 0f)) { tell ->
            val musicDir = context.getExternalFilesDir("music") ?: File(context.filesDir, "music")
            val end = importer.import(video, musicDir) { p -> tell(TikTokStep.Saving(video, p)) }.fold(
                onSuccess = {
                    MusicRepository.getInstance(context).syncLocalMusic()
                    TikTokStep.Done(video)
                },
                onFailure = { TikTokStep.Failed(context.plainWords(it, R.string.tiktok_error_refused)) }
            )
            tell(end)
        }
    }

    // A shared link is read at once: the listener already chose the video. One shared while another
    // is being saved waits for it.
    LaunchedEffect(initialLink) {
        if (initialLink.isBlank() || TikTokRun.sharedLink == initialLink) return@LaunchedEffect
        snapshotFlow { tikTokRun.state }.first { it !is TikTokStep.Saving }
        TikTokRun.sharedLink = initialLink
        link = initialLink
        read()
    }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (val s = step) {
            TikTokStep.Idle, is TikTokStep.Failed -> {
                Text(
                    text = stringResource(R.string.tiktok_link_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = SonoraTextSecondary
                )
                OutlinedTextField(
                    value = link,
                    onValueChange = { link = it },
                    placeholder = { Text("https://vm.tiktok.com/…", color = SonoraTextTertiary, fontSize = 13.sp) },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = { clipboard.getText()?.text?.let { link = it.trim() } }) {
                            Icon(
                                imageVector = Icons.Default.ContentPaste,
                                contentDescription = stringResource(R.string.import_paste),
                                tint = SonoraTextTertiary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = SonoraTextPrimary,
                        unfocusedTextColor = SonoraTextPrimary,
                        focusedBorderColor = TikTokPink,
                        unfocusedBorderColor = SonoraDivider,
                        cursorColor = TikTokPink
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                if (s is TikTokStep.Failed) {
                    Text(
                        text = s.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = TikTokPink
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClose) { Text(stringResource(R.string.tiktok_close), color = SonoraTextSecondary) }
                    Button(
                        onClick = ::read,
                        enabled = link.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = TikTokPink, contentColor = Color.White)
                    ) { Text(stringResource(R.string.tiktok_read_action)) }
                }
            }

            TikTokStep.Reading -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(vertical = 8.dp)
            ) {
                CircularProgressIndicator(color = TikTokPink, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                Text(stringResource(R.string.tiktok_reading), color = SonoraTextSecondary)
            }

            is TikTokStep.Ready -> {
                VideoPreview(s.video)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClose) { Text(stringResource(R.string.tiktok_close), color = SonoraTextSecondary) }
                    Button(
                        onClick = { save(s.video) },
                        colors = ButtonDefaults.buttonColors(containerColor = TikTokPink, contentColor = Color.White)
                    ) { Text(stringResource(R.string.tiktok_import_action)) }
                }
            }

            is TikTokStep.Saving -> {
                VideoPreview(s.video)
                Text(stringResource(R.string.tiktok_saving), color = SonoraTextSecondary, style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(
                    progress = { s.progress },
                    color = TikTokPink,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            is TikTokStep.Done -> {
                VideoPreview(s.video)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color(0xFF34C759), modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.tiktok_done), color = SonoraTextPrimary, style = MaterialTheme.typography.bodyMedium)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { link = ""; tikTokRun.clear() }) {
                        Text(stringResource(R.string.tiktok_another), color = SonoraTextSecondary)
                    }
                    Button(
                        onClick = onClose,
                        colors = ButtonDefaults.buttonColors(containerColor = TikTokPink, contentColor = Color.White)
                    ) { Text(stringResource(R.string.tiktok_close)) }
                }
            }
        }
    }
}

@Composable
private fun VideoPreview(video: TikTokVideo) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            modifier = Modifier
                .size(width = 54.dp, height = 72.dp)
                .clip(RoundedCornerShape(12.dp))
        ) {
            AsyncImage(
                model = video.coverUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(width = 54.dp, height = 72.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                color = SonoraTextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = video.artist,
                style = MaterialTheme.typography.bodySmall,
                color = SonoraTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

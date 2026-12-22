package org.sonora.android.ui.settings

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import org.sonora.android.R
import org.sonora.android.account.AccountDeletions
import org.sonora.android.account.DeletionStep
import org.sonora.android.account.DriveSync
import org.sonora.android.account.LFlyUser
import org.sonora.android.ui.theme.dialogEnter
import java.text.Normalizer

private const val TERMS_URL = "https://lfly-c6a50.web.app/termini"
private const val PRIVACY_URL = "https://lfly-c6a50.web.app/privacy"

/** Under the LFly account: delete it (only when signed in), the terms and the privacy page. */
@Composable
internal fun AccountDeletionGroup(account: LFlyUser?, halfDeleted: Boolean) {
    val uriHandler = LocalUriHandler.current
    val state by AccountDeletions.state.collectAsState()
    var asking by rememberSaveable { mutableStateOf(false) }

    SettingsGroup {
        if (account != null) {
            SettingsRow(
                title = stringResource(R.string.delete_account_row),
                subtitle = if (halfDeleted) stringResource(R.string.delete_account_unfinished) else null,
                titleColor = SettingsDestructive,
                onClick = { asking = true }
            )
            SettingsRowDivider()
        }
        SettingsRow(
            title = stringResource(R.string.legal_terms),
            showChevron = true,
            onClick = { runCatching { uriHandler.openUri(TERMS_URL) } }
        )
        SettingsRowDivider()
        SettingsRow(
            title = stringResource(R.string.legal_privacy),
            showChevron = true,
            onClick = { runCatching { uriHandler.openUri(PRIVACY_URL) } }
        )
    }

    when (val now = state) {
        AccountDeletions.State.Idle -> if (asking && account != null) {
            ConfirmDialog(account, onDismiss = { asking = false })
        }
        is AccountDeletions.State.Running -> ProgressDialog(now.step)
        is AccountDeletions.State.Failed -> ResultDialog(
            title = stringResource(R.string.delete_account_failed_title),
            body = failureText(now),
            // Going on starts from the confirmation again: Google asks for the sign-in each time.
            action = stringResource(if (now.begun) R.string.delete_account_continue else R.string.delete_account_retry),
            onAction = {
                asking = true
                AccountDeletions.dismiss()
            },
            onClose = {
                asking = false
                AccountDeletions.dismiss()
            }
        )
        AccountDeletions.State.Done -> ResultDialog(
            title = stringResource(R.string.delete_account_done_title),
            body = stringResource(R.string.delete_account_done_body),
            onClose = {
                asking = false
                AccountDeletions.dismiss()
            }
        )
    }
}

@Composable
private fun ConfirmDialog(account: LFlyUser, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val word = stringResource(R.string.delete_account_word)
    val driveRefused = stringResource(R.string.delete_account_drive_refused)
    var typed by rememberSaveable { mutableStateOf("") }
    var drive by rememberSaveable { mutableStateOf(false) }
    var driveError by remember { mutableStateOf<String?>(null) }
    // Only Google's answer: turning the sync on, as Settings does, would upload the file again.
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        drive = result.resultCode == Activity.RESULT_OK
        driveError = if (drive) null else driveRefused
    }
    val askDrive: (Boolean) -> Unit = { on ->
        driveError = null
        if (!on) drive = false
        else scope.launch {
            runCatching { DriveSync.authorize(context) }
                .onSuccess { screen ->
                    if (screen == null) drive = true
                    else consent.launch(IntentSenderRequest.Builder(screen.intentSender).build())
                }
                .onFailure { driveError = driveRefused }
        }
    }

    AlertDialog(
        modifier = Modifier.dialogEnter(),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_account_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                account.email?.let { Text(it, fontWeight = FontWeight.SemiBold) }
                Part(stringResource(R.string.delete_account_goes_title), stringResource(R.string.delete_account_goes))
                Part(stringResource(R.string.delete_account_stays_title), stringResource(R.string.delete_account_stays))
                Text(stringResource(R.string.delete_account_final))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().toggleable(value = drive, role = Role.Checkbox, onValueChange = askDrive)
                ) {
                    Checkbox(checked = drive, onCheckedChange = null)
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.delete_account_drive))
                        Text(stringResource(R.string.delete_account_drive_note), style = MaterialTheme.typography.bodySmall)
                    }
                }
                driveError?.let { Text(it, color = SettingsDestructive, style = MaterialTheme.typography.bodySmall) }
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.delete_account_type, word)) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            val ready = plain(typed) == plain(word)
            TextButton(
                enabled = ready,
                onClick = { (context as? Activity)?.let { AccountDeletions.start(it, account, drive) } }
            ) {
                Text(
                    stringResource(R.string.delete_account_confirm),
                    color = if (ready) SettingsDestructive else androidx.compose.ui.graphics.Color.Unspecified
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.yt_account_cancel)) } }
    )
}

/** What was typed, without case, spaces around it or accents (Romanian's "ȘTERGE"). */
private fun plain(text: String): String =
    Normalizer.normalize(text.trim(), Normalizer.Form.NFD).filterNot { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }.uppercase()

@Composable
private fun Part(title: String, body: String) {
    Column {
        Text(title, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
        Text(body)
    }
}

@Composable
private fun ProgressDialog(step: DeletionStep) {
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text(stringResource(R.string.delete_account_running)) },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                Text(
                    stringResource(
                        when (step) {
                            DeletionStep.IDENTITY -> R.string.delete_account_step_identity
                            DeletionStep.SILENCE -> R.string.delete_account_step_silence
                            DeletionStep.DRIVE -> R.string.delete_account_step_drive
                            DeletionStep.MESSAGES, DeletionStep.LIVE -> R.string.delete_account_step_messages
                            DeletionStep.PROFILE -> R.string.delete_account_step_profile
                            DeletionStep.SIGN_IN -> R.string.delete_account_step_sign_in
                        }
                    )
                )
            }
        },
        confirmButton = {}
    )
}

@Composable
private fun ResultDialog(title: String, body: String, onClose: () -> Unit, action: String? = null, onAction: () -> Unit = {}) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { Text(body, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            if (action != null) TextButton(onClick = onAction) { Text(action) }
            else TextButton(onClick = onClose) { Text(stringResource(R.string.yt_account_close)) }
        },
        dismissButton = if (action != null) {
            { TextButton(onClick = onClose) { Text(stringResource(R.string.yt_account_close)) } }
        } else {
            null
        }
    )
}

@Composable
private fun failureText(failed: AccountDeletions.State.Failed): String {
    val why = stringResource(
        when (failed.reason) {
            AccountDeletions.Reason.OFFLINE -> R.string.delete_account_error_offline
            AccountDeletions.Reason.WRONG_ACCOUNT -> R.string.delete_account_error_wrong_account
            AccountDeletions.Reason.DRIVE -> R.string.delete_account_error_drive
            AccountDeletions.Reason.SIGN_IN_TOO_OLD -> R.string.delete_account_error_old_sign_in
            AccountDeletions.Reason.REFUSED -> R.string.delete_account_error_refused
            AccountDeletions.Reason.OTHER -> R.string.delete_account_error_other
        }
    )
    val detail = failed.detail?.takeIf { failed.reason == AccountDeletions.Reason.OTHER && it.isNotBlank() }
    val where = stringResource(if (failed.begun) R.string.delete_account_partly else R.string.delete_account_untouched)
    return listOfNotNull(why, detail, where).joinToString("\n\n")
}

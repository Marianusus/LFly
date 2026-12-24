package org.sonora.android.ui.settings

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import org.sonora.android.R
import org.sonora.android.account.LFlyAccount
import org.sonora.android.ui.theme.LocalBackgroundScheme

/** The LFly account (Google): what the friends chat runs on. Sign in, see who, sign out. */
@Composable
internal fun LFlyAccountSection() {
    val context = LocalContext.current
    val scheme = LocalBackgroundScheme.current
    val user by LFlyAccount.user.collectAsState()
    val leaving by LFlyAccount.leaving.collectAsState()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(scheme.glassTint)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                stringResource(R.string.account_lfly_title),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = scheme.onBackground
            )
            val signedIn = user ?: leaving
            if (signedIn == null) {
                Text(stringResource(R.string.account_lfly_body), style = MaterialTheme.typography.bodySmall, color = scheme.onBackgroundSecondary)
                Button(onClick = {
                    error = null
                    (context as? Activity)?.let { activity ->
                        scope.launch { LFlyAccount.signIn(activity).onFailure { error = LFlyAccount.signInProblem(activity, it) } }
                    }
                }) { Text(stringResource(R.string.account_sign_in_google)) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(40.dp).clip(CircleShape).background(scheme.accent.copy(alpha = 0.3f)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (signedIn.photoUrl != null) {
                            AsyncImage(model = signedIn.photoUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(40.dp))
                        } else {
                            Icon(Icons.Default.Person, contentDescription = null, tint = scheme.onBackground)
                        }
                    }
                    Spacer(Modifier.size(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(signedIn.name, color = scheme.onBackground, fontWeight = FontWeight.SemiBold)
                        signedIn.email?.let { Text(it, color = scheme.onBackgroundSecondary, style = MaterialTheme.typography.bodySmall) }
                    }
                    TextButton(onClick = { scope.launch { LFlyAccount.signOut(context) } }) {
                        Text(stringResource(R.string.account_sign_out), color = scheme.onBackgroundSecondary)
                    }
                }
            }
        }
        AccountDeletionGroup(account = user ?: leaving, halfDeleted = user == null && leaving != null)
    }
}

/**
 * What the LFly account shows friends: the song playing with the most played, and the friends
 * list. Both off by default; turning one off deletes what it shared.
 */
@Composable
internal fun LFlyPrivacySection() {
    val context = LocalContext.current
    val user by LFlyAccount.user.collectAsState()
    val demo by org.sonora.android.chat.DemoChat.active.collectAsState()
    if (user == null && demo == null) return
    val sharing by org.sonora.android.chat.ProfileStore.sharing.collectAsState()
    val showFriends by org.sonora.android.chat.ProfileStore.showFriends.collectAsState()
    val showPresence by org.sonora.android.chat.ProfileStore.showPresence.collectAsState()
    SettingsGroups {
        SettingsGroup(
            header = stringResource(R.string.account_lfly_privacy),
            footer = stringResource(R.string.account_lfly_privacy_footer)
        ) {
            SettingsToggleRow(
                title = stringResource(R.string.profile_sharing_title),
                subtitle = stringResource(R.string.profile_sharing_body),
                checked = sharing,
                onCheckedChange = { org.sonora.android.chat.ProfileStore.setSharing(context, it) }
            )
            SettingsRowDivider()
            SettingsToggleRow(
                title = stringResource(R.string.profile_show_friends_title),
                subtitle = stringResource(R.string.profile_show_friends_body),
                checked = showFriends,
                onCheckedChange = { org.sonora.android.chat.ProfileStore.setShowFriends(context, it) }
            )
            SettingsRowDivider()
            SettingsToggleRow(
                title = stringResource(R.string.profile_presence_title),
                subtitle = stringResource(R.string.profile_presence_body),
                checked = showPresence,
                onCheckedChange = { org.sonora.android.chat.ProfileStore.setShowPresence(context, it) }
            )
        }
    }
}

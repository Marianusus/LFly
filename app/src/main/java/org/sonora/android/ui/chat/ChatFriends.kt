package org.sonora.android.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.flowOf
import org.sonora.android.R
import org.sonora.android.chat.ChatThread
import org.sonora.android.chat.FriendEntry
import org.sonora.android.chat.ProfileStore
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.theme.LocalBackgroundScheme

/**
 * A friends list, as Instagram's followers: this listener's own (from the conversations), or a
 * friend's, when that friend shows theirs. A tap opens the person's profile.
 */
@Composable
internal fun ChatFriendsScreen(
    uid: String?,
    ownerName: String?,
    threads: List<ChatThread>,
    myUid: String,
    onBack: () -> Unit,
    onOpenPerson: (String) -> Unit,
) {
    val scheme = LocalBackgroundScheme.current
    val theirs = rememberAnswer(uid) { uid?.let { ProfileStore.friendsOf(it) } }
    val owner by remember(uid) { uid?.let { ProfileStore.profile(it) } ?: flowOf(null) }.collectAsState(initial = null)
    val list: List<FriendEntry>? = if (uid == null) {
        threads.mapNotNull { t -> t.friend.uid?.let { FriendEntry(it, t.friend.name, t.friend.username.orEmpty()) } }
    } else theirs.value
    val name = ownerName ?: owner?.name.orEmpty()
    val myFriends = remember(threads) { threads.mapNotNull { it.friend.uid }.toSet() }
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(list, query) {
        val q = query.trim().removePrefix("@")
        list.orEmpty().filter { q.isEmpty() || it.name.contains(q, true) || it.username.contains(q, true) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LocalBottomChromeInset.current + 16.dp)
    ) {
        item(key = "bar") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.chat_back), tint = scheme.onBackground)
                }
                Column {
                    Text(
                        stringResource(R.string.profile_friends_title),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, fontSize = 20.sp),
                        color = scheme.onBackground,
                        modifier = Modifier.semantics { heading() }
                    )
                    if (uid != null && name.isNotBlank()) {
                        Text(name, style = MaterialTheme.typography.labelMedium, color = scheme.onBackgroundSecondary)
                    }
                }
            }
        }
        // Still asking whether they show it.
        if (uid != null && !theirs.known) return@LazyColumn
        if (list == null) {
            item(key = "locked") {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 40.dp, vertical = 60.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(scheme.onBackground.copy(alpha = 0.08f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = scheme.onBackground, modifier = Modifier.size(30.dp))
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        stringResource(R.string.profile_friends_hidden, name),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onBackgroundSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            }
            return@LazyColumn
        }
        item(key = "search") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(scheme.onBackground.copy(alpha = 0.08f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Search, contentDescription = null, tint = scheme.onBackgroundSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(stringResource(R.string.chat_search), color = scheme.onBackgroundSecondary)
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onBackground),
                        cursorBrush = SolidColor(ChatPink),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
        item(key = "count") {
            Text(
                stringResource(R.string.profile_friends_count, list.size),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = scheme.onBackground,
                modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp)
            )
        }
        items(shown, key = { it.uid }) { f ->
            FriendRow(
                entry = f,
                tag = when {
                    f.uid == myUid -> stringResource(R.string.profile_friend_you)
                    uid != null && f.uid in myFriends -> stringResource(R.string.profile_friend_mutual)
                    else -> null
                },
                onClick = { onOpenPerson(f.uid) },
                modifier = Modifier.animateItem()
            )
        }
    }
}

@Composable
private fun FriendRow(entry: FriendEntry, tag: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = LocalBackgroundScheme.current
    // The photo comes from their own profile, as they chose it.
    val profile by remember(entry.uid) { ProfileStore.profile(entry.uid) }.collectAsState(initial = null)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        ProfileAvatar(entry.name, profile?.photoUrl, entry.uid, 52.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                entry.username.ifBlank { entry.name },
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
                color = scheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (entry.username.isNotBlank()) {
                Text(entry.name, style = MaterialTheme.typography.bodyMedium, color = scheme.onBackgroundSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (tag != null) {
            Text(
                tag,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = scheme.onBackground,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(scheme.onBackground.copy(alpha = 0.1f))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }
}

package org.sonora.android.ui.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import org.sonora.android.R
import org.sonora.android.api.Track
import org.sonora.android.account.LFlyAccount
import org.sonora.android.chat.ChatHub
import org.sonora.android.chat.ChatDelivery
import org.sonora.android.chat.ChatFriend
import org.sonora.android.chat.ChatMessage
import org.sonora.android.chat.ChatThread
import org.sonora.android.ui.components.LocalBottomChromeInset
import org.sonora.android.ui.theme.LocalBackgroundScheme
import org.sonora.android.ui.theme.pressScale
import java.text.DateFormat
import java.util.Date

/**
 * The Chat tab: conversations with friends, songs shared inline. No server yet: friends are added
 * by their friend code and messages wait on this phone ([ChatBackend.connected] is false), which
 * the screen says plainly.
 */
@Composable
fun ChatScreen(
    currentTrack: Track?,
    onPlayTrack: (Track) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val user by LFlyAccount.user.collectAsState()
    // On the server when signed in to LFly, on this phone otherwise.
    val backend = remember(user?.uid) { ChatHub.backend(context, user) }
    val threads by backend.threads.collectAsState()
    val myCode by backend.myCode.collectAsState()
    val scope = rememberCoroutineScope()
    var addError by remember { mutableStateOf<String?>(null) }
    val unknownCode = stringResource(R.string.chat_unknown_code)
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val open = threads.firstOrNull { it.friend.id == openId }
    if (open != null) {
        BackHandler { openId = null }
        Conversation(
            thread = open,
            connected = backend.connected,
            currentTrack = currentTrack,
            onBack = { openId = null },
            onSend = { text, track -> backend.send(open.friend.id, text, track) },
            onPlayTrack = onPlayTrack,
            modifier = modifier
        )
    } else {
        ThreadList(
            threads = threads,
            myCode = myCode,
            connected = backend.connected,
            signedIn = user != null,
            addError = addError,
            onOpen = { openId = it.id },
            onAddFriend = { name, code ->
                addError = null
                scope.launch {
                    backend.addFriend(name, code)
                        .onSuccess { openId = it.id }
                        .onFailure { addError = unknownCode }
                }
            },
            onSignIn = {
                (context as? android.app.Activity)?.let { activity ->
                    scope.launch { LFlyAccount.signIn(activity) }
                }
            },
            modifier = modifier
        )
    }
}

@Composable
private fun ThreadList(
    threads: List<ChatThread>,
    myCode: String,
    connected: Boolean,
    signedIn: Boolean,
    addError: String?,
    onOpen: (ChatFriend) -> Unit,
    onAddFriend: (String, String) -> Unit,
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = LocalBackgroundScheme.current
    var adding by remember { mutableStateOf(false) }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LocalBottomChromeInset.current + 8.dp)
    ) {
        item(key = "title") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 20.dp, end = 12.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.chat_title),
                    style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold, fontSize = 34.sp, letterSpacing = (-0.4).sp),
                    color = scheme.onBackground,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() }
                )
                IconButton(onClick = { adding = true }, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Default.PersonAdd,
                        contentDescription = stringResource(R.string.chat_add_friend),
                        tint = scheme.accent
                    )
                }
            }
        }
        if (!signedIn) item(key = "sign_in") { SignInCard(onSignIn) }
        item(key = "code") { MyCodeCard(myCode, connected) }
        if (addError != null) {
            item(key = "add_error") {
                Text(
                    text = addError,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                )
            }
        }
        if (threads.isEmpty()) {
            item(key = "empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 32.dp, vertical = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = stringResource(R.string.chat_empty_title),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = scheme.onBackground
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.chat_empty_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onBackgroundSecondary,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Spacer(Modifier.height(16.dp))
                    TextButton(onClick = { adding = true }) {
                        Text(stringResource(R.string.chat_add_friend), color = scheme.accent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        items(threads, key = { it.friend.id }) { thread ->
            ThreadRow(thread, onClick = { onOpen(thread.friend) })
            HorizontalDivider(
                thickness = 0.5.dp,
                color = scheme.onBackground.copy(alpha = 0.12f),
                modifier = Modifier.padding(start = 20.dp + 52.dp + 14.dp)
            )
        }
    }
    if (adding) {
        AddFriendDialog(
            onDismiss = { adding = false },
            onAdd = { name, code ->
                adding = false
                onAddFriend(name, code)
            }
        )
    }
}

@Composable
private fun SignInCard(onSignIn: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(scheme.accent.copy(alpha = 0.16f))
            .padding(16.dp)
    ) {
        Text(
            text = stringResource(R.string.chat_sign_in_title),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = scheme.onBackground
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.chat_sign_in_body),
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onBackgroundSecondary
        )
        Spacer(Modifier.height(10.dp))
        androidx.compose.material3.Button(onClick = onSignIn) {
            Text(stringResource(R.string.account_sign_in_google))
        }
    }
}

@Composable
private fun MyCodeCard(code: String, connected: Boolean) {
    val scheme = LocalBackgroundScheme.current
    val clipboard = LocalClipboardManager.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(scheme.glassTint)
            .padding(16.dp)
    ) {
        Text(
            text = stringResource(R.string.chat_my_code),
            style = MaterialTheme.typography.labelMedium,
            color = scheme.onBackgroundSecondary
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = code.ifBlank { "…" },
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 2.sp),
                color = scheme.onBackground,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { clipboard.setText(AnnotatedString(code)) }) {
                Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.chat_copy_code), tint = scheme.onBackgroundSecondary)
            }
        }
        if (!connected) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.chat_offline_note),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onBackgroundTertiary
            )
        }
    }
}

@Composable
private fun ThreadRow(thread: ChatThread, onClick: () -> Unit) {
    val scheme = LocalBackgroundScheme.current
    val interaction = remember { MutableInteractionSource() }
    val last = thread.messages.lastOrNull()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FriendAvatar(thread.friend, size = 52)
        Spacer(Modifier.size(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = thread.friend.name,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
                color = scheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = when {
                    last == null -> stringResource(R.string.chat_say_hi)
                    last.track != null && last.text.isBlank() -> "♪ " + last.track.title
                    else -> last.text
                },
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onBackgroundSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (last != null) {
            Text(
                text = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(last.sentAt)),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onBackgroundTertiary
            )
        }
    }
}

@Composable
private fun FriendAvatar(friend: ChatFriend, size: Int) {
    // A colour of its own per friend, stable across launches.
    val hue = (friend.id.hashCode() and 0x7fffffff) % 360
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(Color.hsl(hue.toFloat(), 0.45f, 0.42f)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = friend.name.trim().take(1).uppercase().ifBlank { "?" },
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = (size / 2.4f).sp),
            color = Color.White
        )
    }
}

@Composable
private fun Conversation(
    thread: ChatThread,
    connected: Boolean,
    currentTrack: Track?,
    onBack: () -> Unit,
    onSend: (String, Track?) -> Unit,
    onPlayTrack: (Track) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = LocalBackgroundScheme.current
    var draft by rememberSaveable(thread.friend.id) { mutableStateOf("") }
    var attach by remember(thread.friend.id) { mutableStateOf<Track?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(thread.messages.size) {
        if (thread.messages.isNotEmpty()) listState.animateScrollToItem(thread.messages.lastIndex)
    }
    // Above the bar while typing nothing, above the keyboard while typing: never both stacked.
    val imeBottom = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val chromeBottom = LocalBottomChromeInset.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(bottom = maxOf(imeBottom, chromeBottom))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.chat_back), tint = scheme.onBackground)
            }
            FriendAvatar(thread.friend, size = 36)
            Spacer(Modifier.size(10.dp))
            Column {
                Text(
                    text = thread.friend.name,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = scheme.onBackground,
                    maxLines = 1
                )
                Text(
                    text = thread.friend.code,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onBackgroundTertiary
                )
            }
        }
        if (!connected) {
            Text(
                text = stringResource(R.string.chat_waiting_banner),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onBackgroundSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(scheme.glassTint)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(thread.messages, key = { it.id }) { message ->
                Bubble(message, onPlayTrack)
            }
        }
        attach?.let { track ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(scheme.glassTint)
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TrackThumb(track, 36)
                Spacer(Modifier.size(8.dp))
                Text(
                    text = track.title + " · " + track.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { attach = null }) { Text(stringResource(R.string.chat_remove_song), color = scheme.onBackgroundSecondary) }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { attach = currentTrack },
                enabled = currentTrack != null
            ) {
                Icon(
                    Icons.Default.MusicNote,
                    contentDescription = stringResource(R.string.chat_share_playing),
                    tint = if (currentTrack != null) scheme.accent else scheme.onBackgroundTertiary
                )
            }
            TextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text(stringResource(R.string.chat_message_hint)) },
                shape = RoundedCornerShape(22.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = scheme.glassTint,
                    unfocusedContainerColor = scheme.glassTint,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedTextColor = scheme.onBackground,
                    unfocusedTextColor = scheme.onBackground,
                    cursorColor = scheme.accent
                ),
                maxLines = 4,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
            )
            val canSend = draft.isNotBlank() || attach != null
            IconButton(
                onClick = {
                    onSend(draft, attach)
                    draft = ""
                    attach = null
                },
                enabled = canSend
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = stringResource(R.string.chat_send),
                    tint = if (canSend) scheme.accent else scheme.onBackgroundTertiary
                )
            }
        }
    }
}

@Composable
private fun Bubble(message: ChatMessage, onPlayTrack: (Track) -> Unit) {
    val scheme = LocalBackgroundScheme.current
    val mine = message.fromMe
    val shape = RoundedCornerShape(
        topStart = 18.dp, topEnd = 18.dp,
        bottomStart = if (mine) 18.dp else 4.dp, bottomEnd = if (mine) 4.dp else 18.dp
    )
    val ink = if (mine) bubbleInk(scheme.accent) else scheme.onBackground
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Column(
            modifier = Modifier
                .widthIn(max = 290.dp)
                .clip(shape)
                .background(if (mine) scheme.accent else scheme.glassTint)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            message.track?.let { track ->
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.18f))
                        .clickable { onPlayTrack(track) }
                        .padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TrackThumb(track, 44)
                    Spacer(Modifier.size(8.dp))
                    Column(modifier = Modifier.widthIn(max = 190.dp)) {
                        Text(track.title, color = ink, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artist, color = ink.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (message.text.isNotBlank()) Spacer(Modifier.height(6.dp))
            }
            if (message.text.isNotBlank()) {
                Text(message.text, color = ink, style = MaterialTheme.typography.bodyLarge)
            }
            Row(modifier = Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(message.sentAt)),
                    style = MaterialTheme.typography.labelSmall,
                    color = ink.copy(alpha = 0.65f)
                )
                if (mine && message.delivery == ChatDelivery.WAITING) {
                    Spacer(Modifier.size(4.dp))
                    Icon(
                        Icons.Default.Schedule,
                        contentDescription = stringResource(R.string.chat_waiting),
                        tint = ink.copy(alpha = 0.65f),
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TrackThumb(track: Track, size: Int) {
    AsyncImage(
        model = track.artworkUrl,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .size(size.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.2f))
    )
}

private fun bubbleInk(background: Color): Color {
    val luminance = 0.2126f * background.red + 0.7152f * background.green + 0.0722f * background.blue
    return if (luminance > 0.55f) Color(0xFF101012) else Color.White
}

@Composable
private fun AddFriendDialog(onDismiss: () -> Unit, onAdd: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    val valid = name.isNotBlank() && code.count { it.isLetterOrDigit() } == 8
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_add_friend)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.chat_add_friend_hint), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.chat_friend_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.uppercase().take(9) },
                    label = { Text(stringResource(R.string.chat_friend_code)) },
                    placeholder = { Text("K7M2-QX9P") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(name, code) }, enabled = valid) { Text(stringResource(R.string.chat_add)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.tiktok_close)) }
        }
    )
}

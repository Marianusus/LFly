package org.sonora.android.ui.chat

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.sonora.android.api.Track
import org.sonora.android.chat.ChatReply
import org.sonora.android.chat.SharedPlaylist
import java.util.concurrent.ConcurrentHashMap

/**
 * What is being written in one conversation: the words and what goes with them. It stays while
 * LFly runs, so a look at the chat's info, at another conversation, or turning the phone does not
 * throw it away.
 */
@Stable
internal class ChatDraft {
    var text by mutableStateOf("")
    var track by mutableStateOf<Track?>(null)
    var replyTo by mutableStateOf<ChatReply?>(null)
    var photo by mutableStateOf<String?>(null)
    var playlist by mutableStateOf<SharedPlaylist?>(null)

    /** Something goes with the words, or without any. */
    val attached: Boolean get() = track != null || photo != null || playlist != null

    /** Sent: the next message starts empty. */
    fun clear() {
        text = ""
        track = null
        replyTo = null
        photo = null
        playlist = null
    }

    companion object {
        private val drafts = ConcurrentHashMap<String, ChatDraft>()

        /** The draft for the conversation [friendId]. */
        fun of(friendId: String): ChatDraft = drafts.getOrPut(friendId) { ChatDraft() }

        /**
         * Android may close LFly while it is in the background: the words come back with the screen.
         * (What goes with them may be too big for that.)
         */
        fun saver(friendId: String): Saver<ChatDraft, String> = Saver(
            save = { it.text },
            restore = { words -> of(friendId).apply { if (text.isEmpty()) text = words } },
        )
    }
}

/**
 * Work that goes on when its screen is made again: a photo just taken is being read while the
 * phone is turned back upright.
 */
internal object ChatWork {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
}

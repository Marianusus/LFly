package org.sonora.android.chat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.RemoteInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.sonora.android.account.LFlyAccount

/**
 * Handles inline "Reply" actions submitted directly from LFly Chat notifications.
 */
class ChatReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val friendId = intent.getStringExtra(ChatNotifier.EXTRA_OPEN_CHAT)?.takeIf { it.isNotBlank() } ?: return
        val reply = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(ChatNotifier.KEY_TEXT_REPLY)
            ?.toString()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return

        val app = context.applicationContext
        // A notification outlives LFly: when Android starts it only for this reply no screen has
        // opened the chat, and the message would go to the store of who is signed out, and be lost.
        LFlyAccount.start()
        ChatHub.backend(app, LFlyAccount.user.value)
        val backend = ChatHub.activeBackend(app)
        backend.send(friendId, reply)
        backend.markRead(friendId)
        ChatNotifier.cancel(app, friendId)
        // Android may stop LFly again as soon as this returns: not before the message has left.
        val done = goAsync()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                withTimeoutOrNull(SEND_MS) { backend.settle() }
            } catch (e: Exception) {
                Log.w("ChatReply", "reply: ${e.message}")
            } finally {
                done.finish()
            }
        }
    }

    private companion object {
        /** Android allows a receiver ten seconds. */
        const val SEND_MS = 8_000L
    }
}

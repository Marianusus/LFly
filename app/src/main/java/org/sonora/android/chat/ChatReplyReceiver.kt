package org.sonora.android.chat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput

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
        val backend = ChatHub.activeBackend(app)
        backend.send(friendId, reply)
        backend.markRead(friendId)
        ChatNotifier.cancel(app, friendId)
    }
}

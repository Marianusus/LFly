package org.sonora.android.chat

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.sonora.android.MainActivity
import org.sonora.android.R

/**
 * A notification for each message a friend sends while LFly runs and that conversation is not on
 * screen, as in any messaging app. One notification per conversation, with its unread messages;
 * opening the conversation takes it away. Tapping it opens that conversation.
 *
 * It works while LFly's process is alive (the app open, or the music playing in the background):
 * there is no push server behind the chat.
 */
object ChatNotifier {
    const val EXTRA_OPEN_CHAT = "org.sonora.android.OPEN_CHAT"
    private const val CHANNEL = "lfly_chat_messages"
    private const val TAG = "chat"

    /** The conversation on screen right now (the app in front), or null. */
    @Volatile
    var onScreen: String? = null
        set(value) {
            field = value
            val app = appContext
            if (value != null && app != null) cancel(app, value)
        }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var appContext: Context? = null

    /** Per conversation, the newest message already notified. */
    private val notified = mutableMapOf<String, String>()

    /** Per friend, the note that tagged this listener and was already notified (its time). */
    private val notifiedTags = mutableMapOf<String, Long>()

    /** Follows [threads] (the server's, or the demo's) until called again with others. */
    fun watch(context: Context, threads: StateFlow<List<ChatThread>>) {
        val app = context.applicationContext
        appContext = app
        job?.cancel()
        notified.clear()
        notifiedTags.clear()
        // Messages already there when the chat starts were seen, or are in the inbox: not news.
        val startedAt = System.currentTimeMillis()
        job = scope.launch {
            threads.collect { list ->
                list.forEach {
                    update(app, it, startedAt)
                    tagged(app, it, startedAt)
                }
            }
        }
    }

    fun stop(context: Context) {
        job?.cancel()
        job = null
        val manager = NotificationManagerCompat.from(context)
        notified.keys.forEach { id -> manager.cancel(TAG, id.hashCode()) }
        notifiedTags.keys.forEach { id -> manager.cancel(TAG + "-note", id.hashCode()) }
        notified.clear()
        notifiedTags.clear()
    }

    fun cancel(context: Context, friendId: String) {
        NotificationManagerCompat.from(context).cancel(TAG, friendId.hashCode())
    }

    private fun update(context: Context, thread: ChatThread, startedAt: Long) {
        val id = thread.friend.id
        val fresh = thread.messages.filter { !it.fromMe && it.sentAt > thread.myReadAt && it.sentAt >= startedAt - 2_000 }
        if (fresh.isEmpty()) {
            if (notified.remove(id) != null) cancel(context, id)
            return
        }
        val newest = fresh.last()
        if (notified[id] == newest.id || onScreen == id) return
        notified[id] = newest.id
        if (!allowed(context)) return
        ensureChannel(context)

        val friend = Person.Builder().setName(thread.friend.name).setKey(thread.friend.uid ?: id).build()
        val me = Person.Builder().setName(context.getString(R.string.chat_you)).build()
        val style = NotificationCompat.MessagingStyle(me)
        fresh.takeLast(6).forEach { m ->
            val words = m.text.ifBlank {
                if (m.image != null) context.getString(R.string.chat_photo)
                else if (m.playlist != null) context.getString(R.string.chat_sent_playlist, m.playlist.name)
                else m.track?.let { "♪ " + it.title + " · " + it.artist }.orEmpty()
            }
            style.addMessage(words, m.sentAt, friend)
        }
        val open = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .putExtra(EXTRA_OPEN_CHAT, id)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val tap = PendingIntent.getActivity(
            context, id.hashCode(), open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setStyle(style)
            .setContentTitle(thread.friend.name)
            .setContentText(style.messages.lastOrNull()?.text)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setWhen(newest.sentAt)
            .setShowWhen(true)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(TAG, id.hashCode(), notification) }
    }

    /** This listener's account: the signed-in one, or the demo's. */
    private fun myUid(): String? =
        org.sonora.android.account.LFlyAccount.user.value?.uid ?: DemoChat.active.value?.profile?.value?.uid

    /** "Giulia tagged you in a note", once per note, for notes written since the chat started. */
    private fun tagged(context: Context, thread: ChatThread, startedAt: Long) {
        val now = System.currentTimeMillis()
        val note = thread.noteNow(now) ?: return
        if (!note.tags(myUid()) || note.at < startedAt - 2_000 || notifiedTags[thread.friend.id] == note.at) return
        notifiedTags[thread.friend.id] = note.at
        if (!allowed(context)) return
        ensureChannel(context)
        val open = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_OPEN_CHAT, "")
        val tap = PendingIntent.getActivity(
            context, ("note" + thread.friend.id).hashCode(), open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val body = note.text.ifBlank { note.track?.let { "♪ " + it.title + " · " + it.artist }.orEmpty() }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.chat_note_tagged_notification, thread.friend.name))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setWhen(note.at)
            .setShowWhen(true)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(TAG + "-note", thread.friend.id.hashCode(), notification) }
    }

    private fun allowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL) != null) return
        val channel = NotificationChannel(CHANNEL, context.getString(R.string.chat_notif_channel), NotificationManager.IMPORTANCE_HIGH).apply {
            description = context.getString(R.string.chat_notif_channel_desc)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
        }
        manager.createNotificationChannel(channel)
    }
}

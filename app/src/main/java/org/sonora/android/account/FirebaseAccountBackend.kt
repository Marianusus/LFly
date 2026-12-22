package org.sonora.android.account

import android.app.Activity
import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.sonora.android.chat.ChatHub
import org.sonora.android.chat.LocalChatStore
import java.io.IOException

/** [AccountBackend] on the real Firebase project and the listener's Drive. */
internal class FirebaseAccountBackend(activity: Activity, override val uid: String) : AccountBackend {
    private val app = activity.applicationContext

    /** Needed only for Google's sign-in, and let go right after. */
    private var activity: Activity? = activity
    private val auth get() = FirebaseAuth.getInstance()
    private val db get() = FirebaseFirestore.getInstance()

    override val localCode: String?
        get() = LocalChatStore.getInstance(app).myCode.value.takeIf { it.isNotBlank() }

    override suspend fun signInExists(): Boolean {
        val user = auth.currentUser?.takeIf { it.uid == uid } ?: error("signed out")
        return try {
            user.reload().within(WRITE_MS)
            true
        } catch (e: FirebaseAuthInvalidUserException) {
            if (e.errorCode == USER_NOT_FOUND) false else throw e
        }
    }

    override suspend fun confirmIdentity() {
        try {
            LFlyAccount.confirm(activity ?: error("no screen"), uid)
        } finally {
            activity = null
        }
    }

    override suspend fun silence() {
        withContext(Dispatchers.Main.immediate) {
            LFlyAccount.hold(uid)
            // Closes the listeners, presence, what is playing, the jam and the call.
            ChatHub.backend(app, null)
        }
        // What they had already handed to Firestore arrives before the deletions, not after.
        db.waitForPendingWrites().within(WRITE_MS)
    }

    override suspend fun wakeUp() = withContext(Dispatchers.Main.immediate) {
        LFlyAccount.hold(null)
        // Not left to the screens: they may not have seen the account go and come back.
        LFlyAccount.user.value?.let { ChatHub.backend(app, it) }
        Unit
    }

    override suspend fun markBegun() = AccountDeletions.markBegun(app, uid)

    override suspend fun deleteDriveBackup() {
        try {
            DriveSync.deleteBackup()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw DriveUnreachable(e)
        }
    }

    override suspend fun read(path: String): Map<String, Any?>? =
        db.document(path).get(Source.SERVER).within(READ_MS).takeIf { it.exists() }?.data

    override suspend fun list(collection: String, limit: Int): List<String> =
        db.collection(collection).limit(limit.toLong()).get(Source.SERVER).within(READ_MS).documents.map { it.id }

    override suspend fun delete(path: String) {
        db.document(path).delete().within(WRITE_MS)
    }

    override suspend fun chats(): List<OwnChat> =
        db.collection("chats").whereArrayContains("members", uid).get(Source.SERVER).within(READ_MS).documents.map { doc ->
            OwnChat(
                id = doc.id,
                // A preview without a time: nobody's newest message matches it, so it goes.
                lastAt = if (doc.contains("last")) (doc.get("last.at") as? com.google.firebase.Timestamp)?.toDate()?.time ?: Long.MAX_VALUE else null,
                inviteCode = doc.getString("inviteCode"),
            )
        }

    override suspend fun ownMessages(chatId: String, limit: Int): List<String> =
        db.collection("chats").document(chatId).collection("messages")
            .whereEqualTo("from", uid).limit(limit.toLong())
            .get(Source.SERVER).within(READ_MS).documents.map { it.id }

    override suspend fun newestMessage(chatId: String): NewestMessage? =
        db.collection("chats").document(chatId).collection("messages")
            .orderBy("sentAt", Query.Direction.DESCENDING).limit(1)
            .get(Source.SERVER).within(READ_MS).documents.firstOrNull()
            ?.let { NewestMessage(it.getString("from").orEmpty(), it.getTimestamp("sentAt")?.toDate()?.time ?: 0L) }

    override suspend fun clearTraces(chatId: String, last: Boolean, invite: Boolean) {
        val gone = FieldValue.delete()
        val more = buildList<Any> {
            add(FieldPath.of("read", uid)); add(gone)
            // The Google name the chat was opened with, or the nickname the friend gave.
            add(FieldPath.of("names", uid)); add(gone)
            if (last) { add(FieldPath.of("last")); add(gone) }
            if (invite) { add(FieldPath.of("inviteCode")); add(gone) }
        }
        db.collection("chats").document(chatId).update(FieldPath.of("typing", uid), gone, *more.toTypedArray()).within(WRITE_MS)
    }

    override suspend fun deleteSignIn() {
        val user = auth.currentUser ?: error("signed out")
        check(user.uid == uid) { "another account" }
        try {
            user.delete().within(WRITE_MS)
        } catch (e: FirebaseAuthInvalidUserException) {
            // Gone already: an earlier answer was lost, or another device was faster.
            if (e.errorCode != USER_NOT_FOUND) throw e
        }
    }

    override suspend fun forgetHere() = AccountDeletions.forget(app, uid)

    /** Offline, Firestore waits for ever: a time limit turns that into an error to show. */
    private suspend fun <T> Task<T>.within(ms: Long): T =
        (withTimeoutOrNull(ms) { await() to Unit } ?: throw IOException("no answer from the server")).first

    companion object {
        const val USER_NOT_FOUND = "ERROR_USER_NOT_FOUND"
        private const val WRITE_MS = 45_000L

        /** A page of photos on a slow network takes a while. */
        private const val READ_MS = 120_000L
    }
}

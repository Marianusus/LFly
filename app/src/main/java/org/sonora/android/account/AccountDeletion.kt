package org.sonora.android.account

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.math.abs

/** Where a deletion is. The order is the order of the work. */
enum class DeletionStep { IDENTITY, SILENCE, DRIVE, MESSAGES, LIVE, PROFILE, SIGN_IN }

/** The person closed Google's sign-in. */
class SignInCancelled : Exception("sign-in cancelled")

/** The person signed in with a Google account that is not the one being deleted. */
class WrongAccount : Exception("another account")

/** LFly's file on Google Drive could not be deleted. */
class DriveUnreachable(cause: Throwable) : Exception(cause.message, cause)

sealed interface DeletionResult {
    /** The sign-in account no longer exists, and neither does anything it owned. */
    data object Deleted : DeletionResult

    /** Stopped at Google's sign-in: nothing has changed. */
    data object Cancelled : DeletionResult

    /** [begun]: some of the data is already gone, and running it again takes up from there. */
    data class Failed(val step: DeletionStep, val error: Throwable, val begun: Boolean) : DeletionResult
}

/** A conversation, as much of it as the deletion needs. */
data class OwnChat(val id: String, val lastAt: Long?, val inviteCode: String?)

data class NewestMessage(val from: String, val at: Long)

/**
 * What [AccountDeletion] works on: Firestore, Firebase Auth and Drive, or a fake in tests.
 * Everything is read from the server, never from the phone's cache, and [delete] returns only once
 * the server has done it.
 */
interface AccountBackend {
    val uid: String

    /** The friend code this phone made for itself, in case the account never recorded it. */
    val localCode: String?

    /** False when the sign-in account is already gone (deleted from another device). */
    suspend fun signInExists(): Boolean

    /** A fresh Google sign-in with the same account: [SignInCancelled], [WrongAccount]. */
    suspend fun confirmIdentity()

    /** Stops everything on this phone that writes for the account, and waits for what was on its way. */
    suspend fun silence()

    /** The deletion did not start after all: the chat works again. */
    suspend fun wakeUp()

    /** Remembers, across restarts, that this account is half deleted. */
    suspend fun markBegun()

    suspend fun deleteDriveBackup()

    suspend fun read(path: String): Map<String, Any?>?
    suspend fun list(collection: String, limit: Int): List<String>
    suspend fun delete(path: String)

    suspend fun chats(): List<OwnChat>
    suspend fun ownMessages(chatId: String, limit: Int): List<String>
    suspend fun newestMessage(chatId: String): NewestMessage?

    /** Clears this account's typing, read and names in a chat; [last] and [invite] when they are its own. */
    suspend fun clearTraces(chatId: String, last: Boolean, invite: Boolean)

    /** Deletes the Firebase Auth account. */
    suspend fun deleteSignIn()

    /** Signs out and forgets the account's keys, chats and settings on this phone. The music stays. */
    suspend fun forgetHere()
}

/**
 * Deletes an LFly account and what it owns on the server.
 *
 * The order keeps the permissions of firebase/firestore.rules until they are no longer needed, and
 * what the next steps must read (the friend code, the @username) until it has been used. Every step
 * can run twice, so a deletion that stopped halfway is simply run again. The sign-in account goes
 * last: while it exists the person can still come back and finish.
 */
class AccountDeletion(private val backend: AccountBackend, private val settleMs: Long = 1_500L) {
    private val uid = backend.uid

    /** [resuming]: an earlier run already deleted something. */
    suspend fun run(alsoDrive: Boolean, resuming: Boolean, onStep: (DeletionStep) -> Unit = {}): DeletionResult {
        var step = DeletionStep.IDENTITY
        var begun = resuming
        var silent = false
        fun enter(next: DeletionStep) {
            step = next
            onStep(next)
        }
        try {
            enter(DeletionStep.IDENTITY)
            if (backend.signInExists()) {
                backend.confirmIdentity()

                enter(DeletionStep.SILENCE)
                silent = true
                backend.silence()
                if (alsoDrive) {
                    enter(DeletionStep.DRIVE)
                    backend.deleteDriveBackup()
                    begun = true
                }
                backend.markBegun()
                begun = true

                val chats = backend.chats()
                enter(DeletionStep.MESSAGES)
                val codes = ownCodes()
                chats.forEach { leaveChat(it, codes) }
                enter(DeletionStep.LIVE)
                chats.forEach { endLive(it.id) }
                enter(DeletionStep.PROFILE)
                deleteProfile()
                // Another device of this account may have written once more before it noticed: its
                // presence, a message, the end of its jam. A deletion that got no answer is looked at
                // again too, since Firestore hides the document until the server has decided.
                delay(settleMs)
                backend.chats().chunked(SWEEP).forEach { some ->
                    coroutineScope { some.map { async { leaveChat(it, codes); endLive(it.id) } }.awaitAll() }
                }
                deleteProfile()

                enter(DeletionStep.SIGN_IN)
                backend.deleteSignIn()
            }
        } catch (e: SignInCancelled) {
            return DeletionResult.Cancelled
        } catch (e: Exception) {
            // A Firebase task can be cancelled by itself: that is a failure, or the wait would never end.
            if (e is CancellationException) currentCoroutineContext().ensureActive()
            if (silent && !begun) runCatching { backend.wakeUp() }
            return DeletionResult.Failed(step, e, begun)
        }
        // The account is gone whatever happens here; what is left is finished at the next start.
        runCatching { backend.forgetHere() }
        return DeletionResult.Deleted
    }

    private suspend fun ownCodes(): Set<String> = listOfNotNull(
        backend.read("users/$uid/private/meta")?.get("code") as? String,
        backend.read("users/$uid")?.get("code") as? String,
        backend.localCode,
    ).filter { CODE.matches(it) }.toSet()

    private suspend fun leaveChat(chat: OwnChat, codes: Set<String>) {
        // The preview carries no sender: it is the friend's only when it is as recent as the newest
        // message and that one is theirs. Looked at before the own messages go.
        val newest = backend.newestMessage(chat.id)
        val friends = newest != null && newest.from != uid &&
            chat.lastAt != null && abs(chat.lastAt - newest.at) <= PREVIEW_SLACK_MS
        backend.clearTraces(chat.id, last = chat.lastAt != null && !friends, invite = chat.inviteCode in codes)
        deleteAll({ backend.ownMessages(chat.id, MESSAGE_PAGE) }) { "chats/${chat.id}/messages/$it" }
    }

    private suspend fun endLive(chatId: String) {
        val live = "chats/$chatId/live"
        for (side in listOf("callerCandidates", "calleeCandidates")) deleteCollection("$live/call/$side")
        for (doc in listOf("call", "jam", "jam_cmd")) backend.delete("$live/$doc")
    }

    private suspend fun deleteProfile() {
        val me = "users/$uid"
        for (doc in SHARED) backend.delete("$me/shared/$doc")
        deleteCollection("$me/moments")
        deleteCollection("$me/devices")
        // Read from the private document and the profile, which therefore go after them.
        val username = backend.read(me)?.get("username") as? String
        for (code in ownCodes()) release("codes/$code")
        if (username != null && USERNAME.matches(username)) release("usernames/$username")
        deleteCollection("$me/private")
        backend.delete(me)
    }

    /** A code or @username: the rules refuse to delete one that is missing or someone else's. */
    private suspend fun release(path: String) {
        if (backend.read(path)?.get("uid") == uid) backend.delete(path)
    }

    private suspend fun deleteCollection(path: String) =
        deleteAll({ backend.list(path, PAGE) }) { "$path/$it" }

    /**
     * Page after page until the server has none left. A refused deletion counts only if the document
     * is still there on the next page: one already taken away by another device is refused as well.
     */
    private suspend fun deleteAll(page: suspend () -> List<String>, path: (String) -> String) {
        var tried = emptySet<String>()
        var error: Throwable? = null
        while (true) {
            val ids = page()
            if (ids.isEmpty()) return
            if (ids.any { it in tried }) throw error ?: IllegalStateException("not deleted: ${path(ids.first())}")
            error = coroutineScope {
                ids.map { id ->
                    async {
                        try {
                            backend.delete(path(id))
                            null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            e
                        }
                    }
                }.awaitAll()
            }.firstNotNullOfOrNull { it }
            tried = ids.toSet()
        }
    }

    companion object {
        /** Small pages: a message or a moment can hold a photo of several hundred KB. */
        const val MESSAGE_PAGE = 25
        const val PAGE = 20

        /** Conversations looked at together the second time, when they are nearly all empty of ours. */
        private const val SWEEP = 8

        private const val PREVIEW_SLACK_MS = 5_000L

        /** The only documents the rules let the owner delete here; the collection cannot be listed. */
        private val SHARED = listOf("now", "card", "friends", "note", "presence")
        private val CODE = Regex("^[A-Z2-9]{4}-[A-Z2-9]{4}$")
        private val USERNAME = Regex("^[a-z0-9._]{3,24}$")
    }
}

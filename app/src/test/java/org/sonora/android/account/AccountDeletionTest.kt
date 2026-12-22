package org.sonora.android.account

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** [AccountDeletion] on a server made of a map, which refuses what firebase/firestore.rules refuse. */
class AccountDeletionTest {
    private class Denied(path: String) : Exception("PERMISSION_DENIED $path")

    private class FakeServer(override val uid: String = "me") : AccountBackend {
        val docs = sortedMapOf<String, Map<String, Any?>>()
        val deleted = mutableListOf<String>()
        val listed = mutableListOf<Pair<String, Int>>()
        var signIn = true
        var drive = true
        var silent = false
        var confirmed = false
        var marked = false
        var forgotten = false
        var wokenUp = false

        var identityError: Exception? = null
        var driveError: Exception? = null

        /** The connection breaks at this operation (counted from 1), once. */
        var breakAt = 0
        var operations = 0

        /** Another device of the account writes once, right after the profile goes. */
        var lateWrite: Pair<String, Map<String, Any?>>? = null

        /** This deletion gets no answer in time: Firestore hides the document, then the server refuses. */
        var unanswered: String? = null
        private var hidden: Pair<String, Map<String, Any?>>? = null

        /** Firebase cancels the task of the next deletion, which is not this run being cancelled. */
        var cancelledTask = false

        override var localCode: String? = null

        private fun reach() {
            operations++
            if (operations == breakAt) throw IOException("no answer")
        }

        private fun touch(path: String) {
            check(confirmed) { "$path before the sign-in" }
            check(silent) { "$path while the chat still writes" }
            if (!signIn) throw Denied(path)
        }

        override suspend fun signInExists(): Boolean = signIn

        override suspend fun confirmIdentity() {
            identityError?.let { throw it }
            confirmed = true
        }

        override suspend fun silence() { silent = true; reach() }
        override suspend fun wakeUp() { silent = false; wokenUp = true }
        override suspend fun markBegun() { marked = true }

        override suspend fun deleteDriveBackup() {
            check(confirmed)
            driveError?.let { throw DriveUnreachable(it) }
            drive = false
        }

        override suspend fun read(path: String): Map<String, Any?>? {
            touch(path); reach()
            return docs[path]
        }

        override suspend fun list(collection: String, limit: Int): List<String> {
            touch(collection); reach()
            if (collection.endsWith("/shared") || collection.count { it == '/' } == 0) throw Denied(collection)
            return children(collection).take(limit)
        }

        private fun children(collection: String) = docs.keys
            .filter { it.startsWith("$collection/") && '/' !in it.removePrefix("$collection/") }
            .map { it.substringAfterLast('/') }

        override suspend fun delete(path: String) {
            touch(path); reach()
            val parts = path.split('/')
            val allowed = when {
                parts[0] == "codes" || parts[0] == "usernames" -> docs[path]?.get("uid") == uid
                parts[0] == "users" && parts[1] != uid -> false
                parts[0] == "users" && parts.getOrNull(2) == "shared" -> parts[3] in setOf("now", "card", "friends", "note", "presence")
                parts[0] == "users" -> true
                parts[0] == "chats" && uid !in members(parts[1]) -> false
                parts[0] == "chats" && parts.getOrNull(2) == "messages" -> docs[path]?.get("from") == uid
                parts[0] == "chats" && parts.getOrNull(2) == "live" -> true
                else -> false
            }
            if (!allowed) throw Denied(path)
            if (cancelledTask) throw CancellationException("task cancelled")
            if (path == unanswered) {
                unanswered = null
                hidden = path to docs.getValue(path)
                docs.remove(path)
                throw IOException("no answer")
            }
            docs.remove(path)
            deleted += path
            // The later deletions wait behind the unanswered one: by now it was refused, and is back.
            if (path == "users/$uid") hidden?.let { docs[it.first] = it.second; hidden = null }
            if (path == "users/$uid") lateWrite?.let { docs[it.first] = it.second; lateWrite = null }
        }

        private fun members(chatId: String) = docs["chats/$chatId"]?.get("members") as? List<*> ?: emptyList<String>()

        override suspend fun chats(): List<OwnChat> {
            touch("chats"); reach()
            return children("chats").filter { uid in members(it) }.map {
                val chat = docs.getValue("chats/$it")
                OwnChat(it, chat["last"] as Long?, chat["inviteCode"] as String?)
            }
        }

        override suspend fun ownMessages(chatId: String, limit: Int): List<String> {
            touch(chatId); reach()
            listed += chatId to limit
            return children("chats/$chatId/messages").filter { docs["chats/$chatId/messages/$it"]?.get("from") == uid }.take(limit)
        }

        override suspend fun newestMessage(chatId: String): NewestMessage? {
            touch(chatId); reach()
            return children("chats/$chatId/messages").map { docs.getValue("chats/$chatId/messages/$it") }
                .maxByOrNull { it["at"] as Long }?.let { NewestMessage(it["from"] as String, it["at"] as Long) }
        }

        override suspend fun clearTraces(chatId: String, last: Boolean, invite: Boolean) {
            touch(chatId); reach()
            val gone = setOf("typing.$uid", "read.$uid", "names.$uid") + setOfNotNull("last".takeIf { last }, "inviteCode".takeIf { invite })
            docs["chats/$chatId"] = docs.getValue("chats/$chatId") - gone
        }

        override suspend fun deleteSignIn() {
            touch("auth"); reach()
            signIn = false
            deleted += "auth"
        }

        override suspend fun forgetHere() { forgotten = true }
    }

    private fun message(from: String, at: Long) = mapOf("from" to from, "at" to at)

    private fun server(mine: Int = 60) = FakeServer().apply {
        docs["users/me"] = mapOf("name" to "Me", "username" to "me.lfly")
        docs["users/me/private/meta"] = mapOf("code" to "ABCD-2345")
        docs["users/me/private/card"] = mapOf("hours" to 3)
        for (doc in listOf("now", "card", "note")) docs["users/me/shared/$doc"] = mapOf("x" to 1)
        repeat(45) { docs["users/me/moments/m%02d".format(it)] = mapOf("image" to "") }
        for (device in listOf("phone", "computer")) docs["users/me/devices/$device"] = mapOf("x25519" to "k")
        docs["codes/ABCD-2345"] = mapOf("uid" to "me")
        docs["usernames/me.lfly"] = mapOf("uid" to "me")

        docs["users/friend"] = mapOf("name" to "Friend", "username" to "friend")
        docs["users/friend/devices/phone"] = mapOf("x25519" to "k")
        docs["codes/WXYZ-6789"] = mapOf("uid" to "friend")
        docs["usernames/friend"] = mapOf("uid" to "friend")

        // The last word is mine, and the friend added me with my code.
        docs["chats/friend_me"] = mapOf(
            "members" to listOf("friend", "me"), "last" to 9_000L, "inviteCode" to "ABCD-2345",
            "typing.me" to 1, "read.me" to 1, "names.me" to "Me", "read.friend" to 1, "names.friend" to "F",
        )
        repeat(mine) { docs["chats/friend_me/messages/a%04d".format(it)] = message("me", 1_000L + it) }
        repeat(3) { docs["chats/friend_me/messages/b$it"] = message("friend", 500L + it) }
        docs["chats/friend_me/live/jam"] = mapOf("hostUid" to "me")
        docs["chats/friend_me/live/call"] = mapOf("callerUid" to "me")
        repeat(30) { docs["chats/friend_me/live/call/callerCandidates/c$it"] = mapOf("sdp" to "") }
        docs["chats/friend_me/live/call/calleeCandidates/c"] = mapOf("sdp" to "")

        // The last word is the other's, and they were added with their own code.
        docs["chats/me_other"] = mapOf("members" to listOf("me", "other"), "last" to 7_100L, "inviteCode" to "WXYZ-6789", "read.me" to 1)
        docs["chats/me_other/messages/x"] = message("me", 6_000L)
        docs["chats/me_other/messages/y"] = message("other", 7_000L)

        docs["chats/friend_other"] = mapOf("members" to listOf("friend", "other"), "last" to 1L)
        docs["chats/friend_other/messages/z"] = message("friend", 1L)
    }

    /** What must be left: the others' documents, and the chats without anything of mine. */
    private fun assertOnlyOthersRemain(server: FakeServer) {
        assertEquals(
            setOf(
                "users/friend", "users/friend/devices/phone", "codes/WXYZ-6789", "usernames/friend",
                "chats/friend_me", "chats/friend_me/messages/b0", "chats/friend_me/messages/b1", "chats/friend_me/messages/b2",
                "chats/me_other", "chats/me_other/messages/y", "chats/friend_other", "chats/friend_other/messages/z",
            ),
            server.docs.keys.toSet()
        )
        assertEquals(setOf("members", "read.friend", "names.friend"), server.docs.getValue("chats/friend_me").keys)
        // Their preview and their invitation are not mine to clear.
        assertEquals(setOf("members", "last", "inviteCode"), server.docs.getValue("chats/me_other").keys)
        assertFalse(server.signIn)
        assertTrue(server.forgotten)
    }

    private fun run(server: FakeServer, drive: Boolean = false, resuming: Boolean = false, steps: MutableList<DeletionStep> = mutableListOf()) =
        runBlocking { AccountDeletion(server, settleMs = 0).run(drive, resuming) { steps += it } }

    @Test
    fun `everything of the account goes, and nothing of the others`() {
        val server = server(mine = 130)
        val steps = mutableListOf<DeletionStep>()
        assertEquals(DeletionResult.Deleted, run(server, steps = steps))
        assertOnlyOthersRemain(server)
        assertEquals(DeletionStep.entries - DeletionStep.DRIVE, steps)
        assertTrue(server.drive)
        // In pages, never the whole conversation at once.
        assertTrue(server.listed.all { it.second == AccountDeletion.MESSAGE_PAGE })
    }

    @Test
    fun `the order keeps what later steps need`() {
        val server = server()
        run(server)
        fun first(path: String) = server.deleted.indexOf(path).also { assertTrue(path, it >= 0) }
        val order = listOf(
            "chats/friend_me/messages/a0059", "chats/friend_me/live/jam", "users/me/shared/now", "users/me/moments/m44",
            "users/me/devices/phone", "codes/ABCD-2345", "usernames/me.lfly", "users/me/private/meta", "users/me",
        ).map(::first)
        assertEquals(order.sorted(), order)
        assertEquals("auth", server.deleted.last())
    }

    @Test
    fun `cancelling or choosing another account changes nothing`() {
        for ((error, cancelled) in listOf(SignInCancelled() to true, WrongAccount() to false)) {
            val server = server().apply { identityError = error }
            val before = server.docs.toMap()
            val result = run(server, drive = true)
            if (cancelled) assertEquals(DeletionResult.Cancelled, result)
            else assertEquals(DeletionResult.Failed(DeletionStep.IDENTITY, error, begun = false), result)
            assertEquals(before, server.docs.toMap())
            assertTrue(server.signIn && server.drive)
            assertFalse(server.silent || server.marked || server.forgotten)
        }
    }

    @Test
    fun `wherever it breaks the account survives, and running it again finishes`() {
        val total = server().also { run(it) }.operations
        assertTrue(total > 100)
        for (at in 1..total) {
            val server = server().apply { breakAt = at }
            val result = run(server) as DeletionResult.Failed
            assertTrue("operation $at", server.signIn)
            assertFalse("operation $at", server.forgotten)
            assertEquals("operation $at", server.marked, result.begun)
            assertEquals("operation $at", !server.marked, server.wokenUp)
            // As after a restart of the app: only the server and the mark are left.
            server.confirmed = false
            assertEquals("operation $at", DeletionResult.Deleted, run(server, resuming = result.begun))
            assertOnlyOthersRemain(server)
        }
    }

    @Test
    fun `an unreachable Drive stops it before anything is deleted`() {
        val server = server().apply { driveError = IOException("offline") }
        val before = server.docs.toMap()
        val result = run(server, drive = true) as DeletionResult.Failed
        assertEquals(DeletionStep.DRIVE, result.step)
        assertTrue(result.error is DriveUnreachable)
        assertFalse(result.begun)
        assertTrue(server.wokenUp && server.signIn)
        assertEquals(before, server.docs.toMap())
        server.driveError = null
        assertEquals(DeletionResult.Deleted, run(server, drive = true))
        assertFalse(server.drive)
    }

    @Test
    fun `an account with nothing in it is deleted too`() {
        val server = FakeServer()
        assertEquals(DeletionResult.Deleted, run(server))
        assertFalse(server.signIn)
    }

    @Test
    fun `codes and names now held by someone else are left alone`() {
        val server = server().apply {
            docs["usernames/me.lfly"] = mapOf("uid" to "friend")
            localCode = "WXYZ-6789"
        }
        assertEquals(DeletionResult.Deleted, run(server))
        assertTrue("usernames/me.lfly" in server.docs)
        assertTrue("codes/WXYZ-6789" in server.docs)
    }

    @Test
    fun `a last write from another device does not bring the profile back`() {
        for (path in listOf("users/me/shared/presence", "users/me/private/card", "users/me", "users/me/devices/tablet")) {
            val server = server().apply { lateWrite = path to mapOf("name" to "Me") }
            assertEquals(DeletionResult.Deleted, run(server))
            assertOnlyOthersRemain(server)
        }
    }

    @Test
    fun `what another device writes in the chats meanwhile goes too`() {
        for ((path, doc) in listOf(
            "chats/friend_me/messages/zz" to message("me", 20_000L),
            "chats/me_other/live/jam" to mapOf("active" to false, "hostUid" to "me"),
        )) {
            val server = server().apply { lateWrite = path to doc }
            assertEquals(DeletionResult.Deleted, run(server))
            assertOnlyOthersRemain(server)
        }
    }

    @Test
    fun `a message whose deletion was never confirmed is not taken for deleted`() {
        val server = server().apply { unanswered = "chats/friend_me/messages/a0003" }
        assertEquals(DeletionResult.Deleted, run(server))
        assertOnlyOthersRemain(server)
    }

    @Test
    fun `a preview older than the friend's newest message is mine and goes`() {
        val server = server().apply {
            docs["chats/friend_me/messages/b9"] = message("friend", 50_000L)
        }
        assertEquals(DeletionResult.Deleted, run(server))
        assertFalse("last" in server.docs.getValue("chats/friend_me"))
    }

    @Test
    fun `a task cancelled by Firebase is a failure to continue from, not a run without an end`() {
        val server = server().apply { cancelledTask = true }
        val result = run(server) as DeletionResult.Failed
        assertTrue(result.begun && server.signIn)
        server.cancelledTask = false
        assertEquals(DeletionResult.Deleted, run(server, resuming = true))
        assertOnlyOthersRemain(server)
    }

    @Test
    fun `an account already deleted elsewhere is only forgotten here`() {
        val server = server().apply { signIn = false }
        assertEquals(DeletionResult.Deleted, run(server))
        assertTrue(server.forgotten)
        assertTrue(server.deleted.isEmpty())
    }

    @Test
    fun `the Google account is read from the ID token`() {
        val payload = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("""{"sub":"1234567890","name":"è"}""".toByteArray())
        assertEquals("1234567890", LFlyAccount.subjectOf("head.$payload.signature"))
        assertNull(LFlyAccount.subjectOf("not a token"))
    }
}

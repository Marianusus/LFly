package org.sonora.android.chat

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.sonora.android.api.Track

class LocalChatStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun track() = Track("yt_abc", "Song", "Artist", null, 200_000L, null, streamUrl = "/storage/emulated/0/x.m4a")

    @Test
    fun aFriendCodeIsEightUnambiguousCharacters() {
        val code = LocalChatStore.newFriendCode()
        assertTrue(Regex("^[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}$").matches(code))
        assertEquals("K7M2-QX9P", LocalChatStore.normalizeFriendCode(" k7m2 qx9p "))
    }

    @Test
    fun resetForgetsFriendsAndTakesANewCode() {
        val file = folder.newFile("chat.json")
        val store = LocalChatStore.at(file)
        val code = store.myCode.value
        store.send(store.addLocal("Ana", "k7m2qx9p").id, "ciao")
        store.reset()
        assertTrue(store.threads.value.isEmpty())
        assertTrue(store.myCode.value.isNotBlank() && store.myCode.value != code)
        val reloaded = LocalChatStore.at(file)
        assertTrue(reloaded.threads.value.isEmpty())
        assertEquals(store.myCode.value, reloaded.myCode.value)
    }

    @Test
    fun messagesAreKeptAndReloaded() {
        val file = folder.newFile("chat.json")
        val store = LocalChatStore.at(file)
        val friend = store.addLocal("Ana", "k7m2qx9p")
        assertEquals("K7M2-QX9P", friend.code)
        store.send(friend.id, "ciao", track())
        store.send(friend.id, "   ")
        val thread = store.threads.value.single()
        assertEquals(1, thread.messages.size)
        assertEquals(ChatDelivery.WAITING, thread.messages[0].delivery)
        // A friend gets the song, not this phone's file path.
        assertNull(thread.messages[0].track!!.streamUrl)

        val reloaded = LocalChatStore.at(file)
        assertEquals(store.myCode.value, reloaded.myCode.value)
        assertEquals("ciao", reloaded.threads.value.single().messages.single().text)
    }

    @Test
    fun oneWrongCodeDoesNotSendTheOthersMessagesAgainAtEveryStart() = runBlocking {
        val file = folder.newFile("chat.json")
        val store = LocalChatStore.at(file)
        store.send(store.addLocal("Ana", "k7m2qx9p").id, "ciao Ana")
        val typo = store.addLocal("Leo", "AAAA-BBBB")
        store.send(typo.id, "ciao Leo")
        val sent = mutableListOf<String>()
        // The server knows Ana's code only.
        val signedIn: suspend (LocalChatStore) -> Unit = { s ->
            s.handOver(
                add = { friend -> friend.takeIf { it.code == "K7M2-QX9P" }?.copy(id = "ana_me") },
                send = { chat, waiting -> waiting.forEach { sent += chat + ": " + it.text } },
            )
        }
        signedIn(store)
        // LFly is closed and opened again, twice.
        repeat(2) { signedIn(LocalChatStore.at(file)) }
        assertEquals(listOf("ana_me: ciao Ana"), sent)
        // What Leo should have got is still here, to be sent once the code is right.
        val left = LocalChatStore.at(file).threads.value.single()
        assertEquals("Leo", left.friend.name)
        assertEquals("ciao Leo", left.messages.single().text)
    }

    @Test
    fun theFriendIsKnownFromTheConversationAlone() {
        // Before the conversations have loaded: without it the message would leave in clear.
        val chat = FirestoreChatBackend.chatIdWith("uidB", "uidA")
        assertEquals("uidB", FirestoreChatBackend.otherIn(chat, "uidA"))
        assertEquals("uidA", FirestoreChatBackend.otherIn(chat, "uidB"))
        assertNull(FirestoreChatBackend.otherIn(chat, "uidC"))
        // A conversation of this phone, or of the demo, is not one of the server's.
        assertNull(FirestoreChatBackend.otherIn("5f0c1a2b-local", "uidA"))
    }

    @Test
    fun aGuestLeavesAJamWhoseHostIsGone() {
        assertFalse(ChatJamManager.hostGone(playing = true, silentMs = 60_000L))
        assertTrue(ChatJamManager.hostGone(playing = true, silentMs = 100_000L))
        // A paused host may only be asleep.
        assertFalse(ChatJamManager.hostGone(playing = false, silentMs = 100_000L))
        assertTrue(ChatJamManager.hostGone(playing = false, silentMs = 11 * 60_000L))
    }

    @Test
    fun theSameCodeIsNotAddedTwiceAndRemovingClearsTheThread() {
        val store = LocalChatStore.at(folder.newFile("c.json"))
        val first = store.addLocal("Ana", "K7M2-QX9P")
        val again = store.addLocal("Ana B", "k7m2-qx9p")
        assertEquals(first.id, again.id)
        store.send(first.id, "hey")
        store.removeFriend(first.id)
        assertTrue(store.threads.value.isEmpty())
    }
}

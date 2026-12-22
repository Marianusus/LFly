package org.sonora.android.chat

import org.junit.Assert.assertEquals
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

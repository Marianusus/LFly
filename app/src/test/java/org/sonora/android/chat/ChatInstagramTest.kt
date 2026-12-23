package org.sonora.android.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.sonora.android.api.Track
import org.sonora.android.data.PlayStat

/** The Instagram-like chat: QR links, unread, seen, typing, replies, hearts, listening hours. */
class ChatInstagramTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val friend = ChatFriend("c1", "Ana", "K7M2-QX9P", 0L)

    private fun msg(id: String, fromMe: Boolean, at: Long, delivery: ChatDelivery = ChatDelivery.SENT) =
        ChatMessage(id, "c1", fromMe, "hi $id", sentAt = at, delivery = delivery)

    @Test
    fun aProfileLinkCarriesTheCodeAndTheName() {
        val uri = FriendLink.toUri("K7M2-QX9P", "Ana Maria")
        assertEquals("lfly://friend?code=K7M2QX9P&name=Ana+Maria", uri)
        assertEquals("K7M2-QX9P" to "Ana Maria", FriendLink.parse(uri))
        // A bare code scans too; anything else is not a friend.
        assertEquals("K7M2-QX9P" to null, FriendLink.parse("k7m2qx9p"))
        assertNull(FriendLink.parse("lfly://party?code=ABCDEF"))
        assertNull(FriendLink.parse("https://example.com"))
        assertNull(FriendLink.parse("lfly://friend?code=SHORT"))
    }

    @Test
    fun aMessageFromTheFriendAfterReadingIsUnread() {
        val read = ChatThread(friend, listOf(msg("a", false, 100)), myReadAt = 100)
        assertFalse(read.unread)
        val unread = read.copy(messages = read.messages + msg("b", false, 200))
        assertTrue(unread.unread)
        // Our own messages never count.
        assertFalse(read.copy(messages = read.messages + msg("c", true, 300)).unread)
    }

    @Test
    fun seenIsOnlyOurLastMessageOnceTheFriendReadIt() {
        val t = ChatThread(friend, listOf(msg("a", false, 100), msg("b", true, 200)), friendReadAt = 150)
        assertNull(t.lastSeen)
        assertEquals("b", t.copy(friendReadAt = 250).lastSeen?.id)
        // A message still waiting to go out is not seen, and neither is the friend's last one.
        assertNull(ChatThread(friend, listOf(msg("w", true, 200, ChatDelivery.WAITING)), friendReadAt = 900).lastSeen)
        assertNull(ChatThread(friend, listOf(msg("f", false, 200)), friendReadAt = 900).lastSeen)
    }

    @Test
    fun typingLastsAFewSeconds() {
        val t = ChatThread(friend, emptyList(), friendTypingAt = 10_000)
        assertTrue(t.typing(12_000))
        assertFalse(t.typing(10_000 + ChatThread.TYPING_MS + 1))
        assertFalse(ChatThread(friend, emptyList()).typing(12_000))
    }

    @Test
    fun repliesAndHeartsAreKeptOnThisPhone() {
        val file = folder.newFile("chat.json")
        val store = LocalChatStore.at(file)
        val f = store.addLocal("Ana", "K7M2QX9P")
        store.send(f.id, "first")
        val first = store.threads.value.single().messages.single()
        store.send(f.id, "answer", replyTo = ChatReply(first.id, first.text, fromMe = true))
        store.toggleHeart(f.id, first.id)

        val reloaded = LocalChatStore.at(file).threads.value.single().messages
        assertTrue(reloaded[0].heartByMe)
        assertFalse(reloaded[0].heartByFriend)
        assertEquals(ChatReply(first.id, "first", true), reloaded[1].replyTo)

        store.toggleHeart(f.id, first.id)
        assertFalse(store.threads.value.single().messages[0].heartByMe)
    }

    @Test
    fun anOldChatFileStillLoads() {
        // Written before replies and hearts existed: Gson must leave them empty, not crash.
        val file = folder.newFile("old.json")
        file.writeText(
            """{"code":"AAAA-BBBB","friends":[{"id":"f","name":"Ana","code":"K7M2-QX9P","addedAt":1}],""" +
                """"messages":[{"id":"m","friendId":"f","fromMe":true,"text":"ciao","sentAt":5,"delivery":"WAITING"}]}"""
        )
        val m = LocalChatStore.at(file).threads.value.single().messages.single()
        assertNull(m.replyTo)
        assertFalse(m.heartByMe)
        assertFalse(LocalChatStore.at(file).threads.value.single().unread)
    }

    @Test
    fun listeningHoursCountWholePlaysFullyAndOthersAtHalf() {
        val hour = Track("t", "Song", "Artist", null, 3_600_000L, null)
        // 2 whole plays + 2 skipped ones = 2 h + 1 h.
        assertEquals(3, ProfileStore.listeningHours(listOf(PlayStat(hour, playCount = 4, completionCount = 2))))
        assertEquals(0, ProfileStore.listeningHours(emptyList()))
    }

    @Test
    fun usernamesAreLowercaseLettersDigitsDotAndUnderscore() {
        assertTrue(ProfileStore.USERNAME.matches("ana.maria_92"))
        assertFalse(ProfileStore.USERNAME.matches("an"))
        assertFalse(ProfileStore.USERNAME.matches("Ana"))
        assertFalse(ProfileStore.USERNAME.matches("ana maria"))
    }

    @Test
    fun aNicknameStaysOnThisPhoneAndEmptyKeepsTheName() {
        val file = folder.newFile("nick.json")
        val store = LocalChatStore.at(file)
        val f = store.addLocal("Ana", "K7M2QX9P")
        store.setNickname(f.id, "  Anuța ")
        assertEquals("Anuța", LocalChatStore.at(file).threads.value.single().friend.name)
        store.setNickname(f.id, "   ")
        assertEquals("Anuța", store.threads.value.single().friend.name)
    }

    @Test
    fun aProfileCountsAtMostTenTaggedArtists() {
        assertEquals(10, ProfileStore.MAX_ARTISTS)
        val p = LFlyProfile("u", "Ana", "ana", "", null, "")
        assertTrue(p.artists.isEmpty())
        assertFalse(p.ownPhoto)
    }

    @Test
    fun aNoteLastsADayAndThenIsGone() {
        val now = 1_000_000_000_000L
        val hour = 3_600_000L
        assertTrue(FriendNote("ciao", null, now - 23 * hour).fresh(now))
        assertFalse(FriendNote("ciao", null, now - 25 * hour).fresh(now))
        val friend = ChatFriend("c", "Ana", "AAAA-BBBB", 0L)
        assertEquals("ciao", ChatThread(friend, emptyList(), note = FriendNote("ciao", null, now - hour)).noteNow(now)?.text)
        assertNull(ChatThread(friend, emptyList(), note = FriendNote("ciao", null, now - 30 * hour)).noteNow(now))
    }

    @Test
    fun aSharedPlaylistTravelsWithItsSongsButNoLocalFiles() {
        val songs = (1..250).map { i ->
            Track(id = "yt_$i", title = "Song $i", artist = "Artist", album = null, durationMs = 180_000L, coverUrl = "https://img/$i.jpg", streamUrl = "/storage/music/$i.flac", provider = "YouTube")
        }
        val shared = SharedPlaylist.of("  Estate  ", "content://local/cover", songs)
        assertEquals("Estate", shared.name)
        assertNull(shared.cover)
        assertEquals(SharedPlaylist.MAX_TRACKS, shared.tracks.size)
        assertTrue(shared.tracks.all { it.streamUrl == null })
        assertEquals("https://img/1.jpg", shared.shownCover)

        val back = FirestoreChatBackend.mapToPlaylist(FirestoreChatBackend.playlistToMap(shared))!!
        assertEquals(shared.name, back.name)
        assertEquals(shared.tracks.map { it.id }, back.tracks.map { it.id })
        assertEquals("Song 3", back.tracks[2].title)
        assertNull(FirestoreChatBackend.mapToPlaylist(mapOf("tracks" to emptyList<Any>())))
    }

    @Test
    fun aNoteKnowsWhoItTags() {
        val note = FriendNote("stasera dj set", null, 0L, listOf(NoteTag("u-1", "Giulia"), NoteTag("u-2", "Sara")))
        assertTrue(note.tags("u-1"))
        assertFalse(note.tags("u-3"))
        assertFalse(note.tags(null))
        // A note saved before tags existed (Gson leaves the list null) tags nobody.
        val old = FriendNote("ciao", null, 0L, null)
        assertTrue(old.tagged.isEmpty())
        assertFalse(old.tags("u-1"))
    }

    @Test
    fun emojiReactionsToggleAndStayCompatibleWithLegacyHearts() {
        val file = folder.newFile("reactions.json")
        val store = LocalChatStore.at(file)
        val f = store.addLocal("Ana", "K7M2QX9P")
        store.send(f.id, "wow")
        val id = store.threads.value.single().messages.single().id

        store.setReaction(f.id, id, "🔥")
        var m = LocalChatStore.at(file).threads.value.single().messages.single()
        assertEquals("🔥", m.effectiveMyReaction)
        assertFalse(m.heartByMe)
        assertEquals(listOf("🔥" to 1), m.reactions)

        // Tapping the same emoji clears it.
        store.setReaction(f.id, id, "🔥")
        m = store.threads.value.single().messages.single()
        assertNull(m.effectiveMyReaction)
        assertTrue(m.reactions.isEmpty())

        // Legacy heartByMe + friendReaction aggregation.
        val legacy = msg("x", true, 100).copy(heartByMe = true, friendReaction = "😂")
        assertEquals(listOf("❤️" to 1, "😂" to 1), legacy.reactions)
        val bothFire = msg("y", true, 100).copy(myReaction = "🔥", friendReaction = "🔥")
        assertEquals(listOf("🔥" to 2), bothFire.reactions)
    }

    @Test
    fun deleteMessageRemovesOwnMessageAndVoiceNotesPersist() {
        val file = folder.newFile("voice_delete.json")
        val store = LocalChatStore.at(file)
        val f = store.addLocal("Ana", "K7M2QX9P")
        store.send(f.id, "", audio = "data:audio/mp4;base64,AAAA", audioDurationMs = 8_400L)
        store.send(f.id, "keep me")
        val msgs = LocalChatStore.at(file).threads.value.single().messages
        assertEquals(2, msgs.size)
        assertEquals("data:audio/mp4;base64,AAAA", msgs[0].audio)
        assertEquals(8_400L, msgs[0].audioDurationMs)

        store.deleteMessage(f.id, msgs[0].id)
        val after = LocalChatStore.at(file).threads.value.single().messages
        assertEquals(1, after.size)
        assertEquals("keep me", after.single().text)
    }

    @Test
    fun unreadCountAndVoiceFormatWork() {
        val thread = ChatThread(
            friend,
            listOf(msg("a", false, 100), msg("b", false, 200), msg("c", false, 300), msg("d", true, 400)),
            myReadAt = 150
        )
        assertEquals(2, thread.unreadCount)
        assertTrue(thread.unread)
        assertEquals("0:00", VoiceNotePlayer.formatDuration(0L))
        assertEquals("0:12", VoiceNotePlayer.formatDuration(12_000L))
        assertEquals("1:05", VoiceNotePlayer.formatDuration(65_000L))
        assertEquals(24, VoiceNotePlayer.waveformBars("sample-audio-data", 24).size)
    }

    @Test
    fun remoteJamPreviewFreshnessAndCallSessionDefaults() {
        val now = 1_000_000L
        val track = Track("t1", "Midnight", "Artist", null, 180_000L, null)
        val fresh = RemoteJamPreview("c1", "u1", "Ana", track, true, now - 10_000L, true)
        val stale = fresh.copy(updatedAtMs = now - ChatJamManager.STALE_MS - 1_000L)
        assertTrue(fresh.isFresh(now))
        assertFalse(stale.isFresh(now))

        val idleJam = ChatJamSession()
        assertFalse(idleJam.isActive)
        assertTrue(idleJam.copy(role = ChatJamRole.HOST).isActive)
        assertTrue(idleJam.copy(role = ChatJamRole.GUEST).isActive)

        val idleCall = ChatCallState()
        assertFalse(idleCall.isActive)
        assertEquals(0.55f, idleCall.musicVolume, 0.001f)
        assertTrue(idleCall.copy(status = ChatCallStatus.CONNECTED).isActive)
    }
}

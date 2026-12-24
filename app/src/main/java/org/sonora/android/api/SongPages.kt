package org.sonora.android.api

import kotlinx.coroutines.delay

/** The most songs read of one playlist, which is also the most YouTube lets one have. */
internal const val MAX_PLAYLIST_SONGS = 5_000

/** The most songs read of a mix, which never ends. */
internal const val MAX_MIX_SONGS = 200

private const val MAX_PAGES = 80
private const val TRIES = 3

/** The songs of a list; [incomplete] when some of its pages never came. */
internal class SongList(val tracks: List<Track>, val incomplete: Boolean)

/**
 * The songs of [first] and of the pages that follow it, each once, until the list ends or holds
 * [maxSongs]; [onPage] gets them as they come in. A page that does not arrive is asked for again:
 * a connection that drops for a moment must not cut a long list short.
 */
internal suspend fun followSongPages(
    first: YouTubeSongsPage,
    maxSongs: Int = MAX_PLAYLIST_SONGS,
    onPage: (List<Track>) -> Unit = {},
    readPage: suspend (token: String) -> Result<YouTubeSongsPage>,
): SongList {
    val songs = LinkedHashMap<String, Track>()
    first.tracks.forEach { songs.putIfAbsent(it.id, it) }
    val asked = HashSet<String>()
    var token = first.continuation
    while (!token.isNullOrBlank() && songs.size < maxSongs && asked.size < MAX_PAGES && asked.add(token)) {
        val page = readAgain(token, readPage) ?: return SongList(songs.values.toList(), incomplete = true)
        page.tracks.forEach { songs.putIfAbsent(it.id, it) }
        onPage(songs.values.toList())
        token = page.continuation
        delay(40)
    }
    return SongList(songs.values.toList(), incomplete = false)
}

/** The page at [token], asked for up to [TRIES] times; null when it never comes. */
private suspend fun readAgain(token: String, readPage: suspend (String) -> Result<YouTubeSongsPage>): YouTubeSongsPage? {
    repeat(TRIES) { tried ->
        if (tried > 0) delay(tried * 1_000L)
        readPage(token).onSuccess { return it }
    }
    return null
}

package org.sonora.android.account

import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.sonora.android.api.Track
import org.sonora.android.data.DurableJsonFile
import org.sonora.android.data.Playlist
import java.io.File

/**
 * A playlist of a connected account as LFly keeps it. The account decides its songs ([songs], as it
 * has them now), but an import never takes away what the listener did in LFly: the name, the cover
 * and the songs that were added there, which stay after the account's.
 *
 * With the same songs the date stays: the latest one wins between two devices, and an import that
 * brings nothing would undo what was changed on the other.
 */
internal fun importedPlaylist(
    existing: Playlist?,
    id: String,
    name: String,
    description: String?,
    cover: String?,
    songs: List<Track>,
    /** False when [songs] are only a part of the account's list: then nothing is taken out. */
    whole: Boolean,
    /** Every song the account has had in it, as far as [SongsSeen] knows; null at the first import. */
    seen: Set<String>?,
    /** How the ids of the account's songs begin. */
    trackPrefix: String,
    now: Long,
): Playlist {
    fun addedHere(track: Track) = if (seen != null) track.id !in seen else !track.id.startsWith(trackPrefix)
    val all = (songs + existing?.tracks.orEmpty().filter { !whole || addedHere(it) }).distinctBy { it.id }
    val sameSongs = existing != null && existing.tracks.map { it.id } == all.map { it.id }
    return Playlist(
        id = id,
        name = existing?.name?.takeIf { it.isNotBlank() } ?: name,
        description = description,
        coverUrl = existing?.coverUrl ?: cover,
        tracks = all,
        createdAt = existing?.createdAt ?: now,
        updatedAt = existing?.updatedAt?.takeIf { sameSongs } ?: now
    )
}

/**
 * Every song that each playlist has had on its account, as far as the imports have seen, kept in
 * [file]. So a song taken out there is told from one added in LFly, also when an older copy of the
 * playlist comes back from a backup or another device.
 */
internal class SongsSeen(private val file: File) {

    private val gson = Gson()
    private val playlists: HashMap<String, Set<String>> by lazy {
        val type = object : TypeToken<Map<String, Set<String>>>() {}.type
        HashMap(DurableJsonFile.read(file) { gson.fromJson<Map<String, Set<String>>>(it, type) }.orEmpty())
    }

    @Synchronized
    operator fun get(playlistId: String): Set<String>? = playlists[playlistId]

    /** An import read [playlistId] whole: these songs are on the account, or were. */
    @Synchronized
    fun add(playlistId: String, songs: Collection<String>) {
        playlists[playlistId] = playlists[playlistId].orEmpty() + songs
    }

    /** The listener added [song] in LFly: it stays, even if the account had it once and no longer. */
    @Synchronized
    fun forget(playlistId: String, song: String) {
        val songs = playlists[playlistId] ?: return
        if (song !in songs) return
        playlists[playlistId] = songs - song
        save()
    }

    @Synchronized
    fun save() {
        runCatching { DurableJsonFile.write(file, gson.toJson(playlists)) }
            .onFailure { Log.w("SongsSeen", "${file.name} not saved: ${it.message}") }
    }
}

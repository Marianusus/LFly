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
    /** The songs the account had in it at the last import, when that is known. */
    before: Set<String>?,
    /** How the ids of the account's songs begin. */
    trackPrefix: String,
    now: Long,
): Playlist {
    // A song that is only here was added here, if the account did not have it the last time either.
    fun addedHere(track: Track) = if (before != null) track.id !in before else !track.id.startsWith(trackPrefix)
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

/** The songs each playlist had on its account the last time it was read whole, kept in [file]. */
internal class LastImport(private val file: File) {

    private val gson = Gson()
    private val lists: HashMap<String, Set<String>> by lazy {
        val type = object : TypeToken<Map<String, Set<String>>>() {}.type
        HashMap(DurableJsonFile.read(file) { gson.fromJson<Map<String, Set<String>>>(it, type) }.orEmpty())
    }

    @Synchronized
    operator fun get(playlistId: String): Set<String>? = lists[playlistId]

    @Synchronized
    operator fun set(playlistId: String, songs: Set<String>) {
        lists[playlistId] = songs
    }

    @Synchronized
    fun save() {
        runCatching { DurableJsonFile.write(file, gson.toJson(lists)) }
            .onFailure { Log.w("LastImport", "${file.name} not saved: ${it.message}") }
    }
}

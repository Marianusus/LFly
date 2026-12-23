package org.sonora.android.data

import org.sonora.android.api.ArtistRole
import org.sonora.android.api.Track
import org.sonora.android.playback.automix.PlaylistMix

/*
 * Gson leaves null what the JSON lacks, also where Kotlin says it cannot be: an entry of a saved
 * file, or of a library that came with a sync, would then crash whatever shows it. These put
 * something in its place; null for an entry without its id, which nothing could use.
 */

@Suppress("SENSELESS_COMPARISON", "USELESS_ELVIS")
internal fun Track?.repaired(): Track? {
    if (this == null || id == null) return null
    val credits = artists
    if (title != null && artist != null && provider != null && (credits == null || credits.all { it != null && it.name != null && it.role != null })) return this
    return copy(
        title = title ?: "",
        artist = artist ?: "",
        provider = provider ?: "Unknown",
        artists = credits?.filter { it != null && it.name != null }?.map { it.copy(role = it.role ?: ArtistRole.PRIMARY) }
    )
}

internal fun List<Track>.repaired(): List<Track> {
    val whole = mapNotNull { it.repaired() }
    return if (whole.size == size && whole.indices.all { whole[it] === this[it] }) this else whole
}

@Suppress("SENSELESS_COMPARISON", "USELESS_ELVIS")
internal fun Playlist?.repaired(): Playlist? {
    if (this == null || id == null) return null
    val songs = (tracks ?: emptyList()).repaired()
    return if (name != null && songs === tracks) this else copy(name = name ?: "", tracks = songs)
}

@Suppress("SENSELESS_COMPARISON", "USELESS_ELVIS")
internal fun Mix?.repaired(): Mix? {
    if (this == null || id == null) return null
    val live = (tracks ?: emptyList()).repaired()
    val copied = savedTracks?.repaired()
    return if (kind != null && name != null && live === tracks && copied === savedTracks) this
    else copy(kind = kind ?: MIX_KIND_GENRE, name = name ?: "", tracks = live, savedTracks = copied)
}

internal fun PlayStat?.repaired(): PlayStat? {
    val played = this?.track.repaired() ?: return null
    return if (played === this!!.track) this else copy(track = played)
}

@Suppress("SENSELESS_COMPARISON")
internal fun PlaylistPlayStat?.repaired(): PlaylistPlayStat? = this?.takeIf { it.playlistId != null }

@Suppress("SENSELESS_COMPARISON", "USELESS_ELVIS")
internal fun FollowedArtist?.repaired(): FollowedArtist? {
    if (this == null || artistKey == null || name == null) return null
    return if (provider != null) this else copy(provider = "YouTube")
}

@Suppress("SENSELESS_COMPARISON", "USELESS_ELVIS")
internal fun PlaylistMix?.repaired(): PlaylistMix = PlaylistMix(
    enabled = this?.enabled ?: false,
    transitions = (this?.transitions ?: emptyMap())
        .filterValues { it != null && it.preset != null }
        .mapValues { (_, t) -> t.copy(custom = t.custom?.repaired()) }
)

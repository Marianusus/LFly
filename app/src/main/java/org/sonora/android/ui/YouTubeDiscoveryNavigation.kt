package org.sonora.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.sonora.android.R
import org.sonora.android.api.YouTubeAlbum
import org.sonora.android.api.YouTubeArtist
import org.sonora.android.api.YouTubePlaylist

/**
 * Returns the detail navigation id for a discovery entity, or null when unavailable.
 * A null result means the UI must show a visible "detail not available" feedback instead
 * of navigating (never a silent tap).
 */
internal fun YouTubeArtist.discoveryDetailId(): String? = browseId ?: channelId

internal fun YouTubeAlbum.discoveryDetailId(): String? = detailId

internal fun YouTubePlaylist.discoveryDetailId(): String? = detailId

private val AUDIENCE = Regex("([\\d.,]+[KMB]?) (monthly audience|monthly listeners|subscribers?)")

/** How many follow an artist, which YouTube's pages give in English ("Artist • 67.1M monthly audience"). */
@Composable
internal fun YouTubeArtist.audience(): String? {
    val said = subtitle?.trim()?.removePrefix("Artist")?.trimStart(' ', '•')?.takeIf { it.isNotBlank() } ?: return null
    val (number, what) = AUDIENCE.matchEntire(said)?.destructured ?: return said
    return stringResource(if (what.startsWith("sub")) R.string.artist_subscribers else R.string.artist_monthly_listeners, number)
}

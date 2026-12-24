package org.sonora.android.ui.components

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import org.sonora.android.R
import org.sonora.android.api.lyrics.sources.LyricsSource
import org.sonora.android.ui.theme.LocalBackgroundScheme

/** The amber of "a key is needed", darker where the window is light. */
internal val needsKeyColor: Color
    @Composable get() = if (LocalBackgroundScheme.current.isLight) Color(0xFF8A5300) else Color(0xFFFFC857)

/** A source's name as the listener reads it. */
@Composable
internal fun sourceName(source: LyricsSource): String =
    if (source == LyricsSource.YOUTUBE_TRANSCRIPT) stringResource(R.string.lyrics_source_name_youtube_captions) else source.label

/** What a source offers. */
@get:StringRes
internal val LyricsSource.detailRes: Int
    get() = when (this) {
        LyricsSource.LRC_RED -> R.string.lyrics_source_about_lrc_red
        LyricsSource.BINI_LYRICS -> R.string.lyrics_source_about_bini_lyrics
        LyricsSource.BETTER_LYRICS -> R.string.lyrics_source_about_better_lyrics
        LyricsSource.BETTER_LYRICS_PORTATO -> R.string.lyrics_source_about_better_lyrics_portato
        LyricsSource.PAXSENIX -> R.string.lyrics_source_about_paxsenix
        LyricsSource.PAXSENIX_SPOTIFY -> R.string.lyrics_source_about_paxsenix_spotify
        LyricsSource.PAXSENIX_MUSIXMATCH -> R.string.lyrics_source_about_paxsenix_musixmatch
        LyricsSource.LYRICS_PLUS -> R.string.lyrics_source_about_lyrics_plus
        LyricsSource.SIMP_MUSIC -> R.string.lyrics_source_about_simp_music
        LyricsSource.UNISON -> R.string.lyrics_source_about_unison
        LyricsSource.YOUTUBE_TRANSCRIPT -> R.string.lyrics_source_about_youtube_transcript
        LyricsSource.YOUTUBE_MUSIC -> R.string.lyrics_source_about_youtube_music
        LyricsSource.MEGALOBIZ -> R.string.lyrics_source_about_megalobiz
        LyricsSource.KUGOU -> R.string.lyrics_source_about_kugou
        LyricsSource.LRCLIB -> R.string.lyrics_source_about_lrclib
        LyricsSource.MUSIXMATCH -> R.string.lyrics_source_about_musixmatch
        LyricsSource.GENIUS -> R.string.lyrics_source_about_genius
    }

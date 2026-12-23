package org.sonora.android.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyMatchTest {

    @Test
    fun accentInsensitiveTitleEquality() {
        assertEquals(
            normalizeMatchText("O Sticla Doua Trei"),
            normalizeMatchText("O Sticlă, Două, Trei")
        )
    }

    @Test
    fun artistTokenOverlapAcceptsPlayAjBothSides() {
        val result = matchArtist(
            normalizeMatchText("Liviu Guta Play Aj"),
            normalizeMatchText("Liviu si Play Aj")
        )
        assertTrue(result.compatible)
        assertTrue(result.usedTokenFallback)
        assertEquals(setOf("liviu", "play", "aj"), result.commonTokens)
    }

    @Test
    fun differentArtistNamesRejected() {
        assertFalse(
            matchArtist(normalizeMatchText("Artist One"), normalizeMatchText("Artist Two")).compatible
        )
    }

    @Test
    fun djIsNonInformativeSoRejected() {
        assertFalse(
            matchArtist(normalizeMatchText("DJ Test"), normalizeMatchText("DJ Other")).compatible
        )
    }

    @Test
    fun singleCommonTokenRejected() {
        assertFalse(
            matchArtist(normalizeMatchText("Alpha Beta"), normalizeMatchText("Alpha Gamma")).compatible
        )
    }

    @Test
    fun differentTitleRejectedEvenWithCompatibleArtists() {
        val matched = youtubeCandidateMatches(
            wantTitle = normalizeMatchText("O Sticla Doua Trei"),
            wantArtist = normalizeMatchText("Liviu Guta Play Aj"),
            wantDurationMs = 246_000L,
            candidateId = "yt_abcdefghijk",
            candidateTitle = "Another Song",
            candidateArtist = "Liviu si Play Aj",
            candidateDurationMs = 246_000L
        )
        assertFalse("Different title must be rejected", matched)
    }

    @Test
    fun durationBeyondEightSecondsRejectedEvenWithCompatibleArtists() {
        val matched = youtubeCandidateMatches(
            wantTitle = normalizeMatchText("O Sticla Doua Trei"),
            wantArtist = normalizeMatchText("Liviu Guta Play Aj"),
            wantDurationMs = 246_000L,
            candidateId = "yt_abcdefghijk",
            candidateTitle = "O Sticlă, Două, Trei",
            candidateArtist = "Liviu si Play Aj",
            candidateDurationMs = 262_000L
        )
        assertFalse("Duration diff of 16s must be rejected", matched)
    }

    @Test
    fun remixWithinEightSecondsRejected() {
        val matched = youtubeCandidateMatches(
            wantTitle = normalizeMatchText("Saint Tropez"),
            wantArtist = normalizeMatchText("Florin Salam"),
            wantDurationMs = 210_808L,
            candidateId = "yt_abcdefghijk",
            candidateTitle = "Florin Salam x Zaksyx Music - Saint Tropez (Remix Nebun)",
            candidateArtist = "Florin Salam",
            candidateDurationMs = 206_000L
        )
        assertFalse("A remix the wanted title does not name is another recording", matched)
    }

    @Test
    fun unknownLengthNeedsTheSameTitle() {
        val matched = youtubeCandidateMatches(
            wantTitle = normalizeMatchText("Sorry"),
            wantArtist = normalizeMatchText("Justin Bieber"),
            wantDurationMs = 0L,
            candidateId = "yt_abcdefghijk",
            candidateTitle = "Sorry Not Sorry",
            candidateArtist = "Justin Bieber",
            candidateDurationMs = 0L
        )
        assertFalse(matched)
    }

    @Test
    fun unknownLengthAcceptsTheSameCoreTitle() {
        // A chart song with no length: YouTube Music adds the featured artist in brackets.
        val matched = youtubeCandidateMatches(
            wantTitle = "Ce Sunt Banii Pentru Mine",
            wantArtist = normalizeMatchText("Denisa"),
            wantDurationMs = 0L,
            candidateId = "yt_abcdefghijk",
            candidateTitle = "Ce Sunt Banii Pentru Mine (feat. Florin Salam)",
            candidateArtist = "Denisa",
            candidateDurationMs = 0L
        )
        assertTrue(matched)
    }

    @Test
    fun unknownLengthStillRejectsAnotherVersion() {
        val matched = youtubeCandidateMatches(
            wantTitle = "Ce Sunt Banii Pentru Mine",
            wantArtist = normalizeMatchText("Denisa"),
            wantDurationMs = 0L,
            candidateId = "yt_abcdefghijk",
            candidateTitle = "Ce Sunt Banii Pentru Mine (Live)",
            candidateArtist = "Denisa",
            candidateDurationMs = 0L
        )
        assertFalse(matched)
    }

    @Test
    fun unknownLengthKeepsTheWantedVersion() {
        // A chart remix with no length must not get the plain recording.
        val matched = youtubeCandidateMatches(
            wantTitle = "Ce Sunt Banii Pentru Mine (Remix)",
            wantArtist = normalizeMatchText("Denisa"),
            wantDurationMs = 0L,
            candidateId = "yt_abcdefghijk",
            candidateTitle = "Ce Sunt Banii Pentru Mine",
            candidateArtist = "Denisa",
            candidateDurationMs = 0L
        )
        assertFalse(matched)
    }

    @Test
    fun reliableMatchAccepted() {
        val matched = youtubeCandidateMatches(
            wantTitle = normalizeMatchText("O Sticla Doua Trei"),
            wantArtist = normalizeMatchText("Liviu Guta Play Aj"),
            wantDurationMs = 246_000L,
            candidateId = "yt_PsfIzmlp5Q",
            candidateTitle = "O Sticlă, Două, Trei",
            candidateArtist = "Liviu si Play Aj",
            candidateDurationMs = 246_196L
        )
        assertTrue("Compatible title/artist and ±8s duration must match", matched)
    }

    @Test
    fun titleThatOnlyContainsTheWantedOneIsAnotherSong() {
        val matched = youtubeCandidateMatches(
            wantTitle = "Hotel",
            wantArtist = normalizeMatchText("DJ Project"),
            wantDurationMs = 200_000L,
            candidateId = "yt_abcdefghijk",
            candidateTitle = "Hotel Room Service",
            candidateArtist = "DJ Project",
            candidateDurationMs = 203_000L
        )
        assertFalse(matched)
    }

    @Test
    fun videoTitleWithArtistAndExtrasStillMatches() {
        val matched = youtubeCandidateMatches(
            wantTitle = "Raul Railor",
            wantArtist = normalizeMatchText("Costi, Florin Salam"),
            wantDurationMs = 211_000L,
            candidateId = "yt_abcdefghijk",
            candidateTitle = "Costi & Florin Salam - Raul Railor (Official Video)",
            candidateArtist = "Costi",
            candidateDurationMs = 213_000L
        )
        assertTrue(matched)
    }

    @Test
    fun storeSuffixAfterADashKeepsTheSong() {
        assertTrue(sameSongTitle("Distraction - From the film", "Distraction", listOf("Kehlani")))
        assertFalse(sameSongTitle("Of", "Of ce dor", listOf("Florin Salam")))
    }

    @Test
    fun songsInAnotherScriptAreMatchedAndToldApart() {
        fun matches(candidateTitle: String) = youtubeCandidateMatches(
            wantTitle = "Группа крови",
            wantArtist = normalizeMatchText("Кино"),
            wantDurationMs = 285_000L,
            candidateId = "yt_abcdefghijk",
            candidateTitle = candidateTitle,
            candidateArtist = "Кино",
            candidateDurationMs = 286_000L
        )
        assertTrue(matches("Группа крови (Official Audio)"))
        assertFalse(matches("Звезда по имени Солнце"))
    }
}

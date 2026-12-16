package com.hyperlyrics.mm.lyrics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsMatchValidatorTest {

    @Test
    fun `matches Turkish diacritics and multi-artist collaborations accurately`() {
        val eval = LyricsMatchValidator.evaluate(
            expectedTitle = "Şımarık (Official Video)",
            expectedArtist = "Tarkan",
            expectedDurationMs = 235_000L,
            candidateTitle = "Simarik",
            candidateArtistOrSubtitle = "Tarkan • 3:55",
            candidateDurationMs = 235_000L
        )
        assertTrue(eval.accepted)
        assertTrue(eval.titleSimilarity >= 0.95)
        assertTrue(eval.artistSimilarity >= 0.90)

        val collab = LyricsMatchValidator.evaluate(
            expectedTitle = "Instant Crush (feat. Julian Casablancas)",
            expectedArtist = "Daft Punk",
            expectedDurationMs = 338_000L,
            candidateTitle = "Instant Crush",
            candidateArtistOrSubtitle = "Daft Punk ve Julian Casablancas • 5:38",
            candidateDurationMs = 338_000L
        )
        assertTrue(collab.accepted)
    }

    @Test
    fun `rejects wrong artist or unrelated song returned by online fallback search`() {
        val wrongArtist = LyricsMatchValidator.evaluate(
            expectedTitle = "Yalnızlık",
            expectedArtist = "Madrigal",
            expectedDurationMs = 210_000L,
            candidateTitle = "Yalnızlık",
            candidateArtistOrSubtitle = "Completely Different Singer",
            candidateDurationMs = 211_000L
        )
        assertFalse(wrongArtist.accepted)

        val wrongTitle = LyricsMatchValidator.evaluate(
            expectedTitle = "Behind the Mask",
            expectedArtist = "Michael Jackson",
            expectedDurationMs = 302_000L,
            candidateTitle = "Billie Jean",
            candidateArtistOrSubtitle = "Michael Jackson",
            candidateDurationMs = 294_000L
        )
        assertFalse(wrongTitle.accepted)
    }

    @Test
    fun `rejects large duration mismatch even when title and artist match`() {
        val eval = LyricsMatchValidator.evaluate(
            expectedTitle = "Blinding Lights",
            expectedArtist = "The Weeknd",
            expectedDurationMs = 200_000L,
            candidateTitle = "Blinding Lights",
            candidateArtistOrSubtitle = "The Weeknd",
            candidateDurationMs = 290_000L
        )
        assertFalse(eval.accepted)
    }

    @Test
    fun `accepts combined single-box query when artist is omitted`() {
        val eval = LyricsMatchValidator.evaluate(
            expectedTitle = "Daft Punk Instant Crush",
            expectedArtist = "",
            expectedDurationMs = 0L,
            candidateTitle = "Instant Crush",
            candidateArtistOrSubtitle = "Daft Punk • 5:38",
            candidateDurationMs = 338_000L
        )
        assertTrue(eval.accepted)
    }
}

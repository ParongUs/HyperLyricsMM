package com.hyperlyrics.mm.lyrics

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * Shared, strict track-matching validator used across all online lyric providers
 * (YouTube Music Innertube, LRCLIB, NetEase, YouTube Captions) so lesser-known or
 * non-English tracks never pull unrelated songs' lyrics.
 */
object LyricsMatchValidator {

    data class MatchEvaluation(
        val accepted: Boolean,
        val score: Double,
        val titleSimilarity: Double,
        val artistSimilarity: Double,
        val durationDiffMs: Long?
    )

    private val NOISE_PARENS_REGEX = Regex(
        """[\(\[][^\)\]]*(?:official|video|audio|lyric|visualizer|remaster|explicit|clean|hd|4k|mv|live|feat\.?|ft\.?|prod\.?|topic|konu)[^\)\]]*[\)\]]""",
        RegexOption.IGNORE_CASE
    )
    private val FEAT_SUFFIX_REGEX = Regex(
        """\b(?:feat\.?|ft\.?|featuring)\b.*$""",
        RegexOption.IGNORE_CASE
    )
    private val ARTIST_SPLIT_REGEX = Regex(
        """\s*(?:,|&|\bve\b|\band\b|\bfeat\.?\b|\bft\.?\b|\bx\b|/|\||•)\s*""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Normalizes titles & artists with full Turkish diacritic folding (`ı/İ -> i`, `ş -> s`,
     * `ğ -> g`, `ü -> u`, `ö -> o`, `ç -> c`) plus Unicode NFD accent stripping.
     */
    fun normalize(input: String): String {
        if (input.isBlank()) return ""
        val cleaned = input
            .replace(NOISE_PARENS_REGEX, " ")
            .replace(FEAT_SUFFIX_REGEX, " ")
            .replace(" - Topic", "", ignoreCase = true)
            .replace(" - Konu", "", ignoreCase = true)
            .replace("İ", "i")
            .replace("I", "i")
            .replace("ı", "i")
            .replace("Ş", "s").replace("ş", "s")
            .replace("Ğ", "g").replace("ğ", "g")
            .replace("Ü", "u").replace("ü", "u")
            .replace("Ö", "o").replace("ö", "o")
            .replace("Ç", "c").replace("ç", "c")
            .lowercase(Locale.ROOT)

        val decomposed = Normalizer.normalize(cleaned, Normalizer.Form.NFD)
            .replace(Regex("""\p{Mn}+"""), "")

        return decomposed
            .replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    fun titleSimilarity(expectedTitle: String, candidateTitle: String): Double {
        val exp = normalize(expectedTitle)
        val cand = normalize(candidateTitle)
        if (exp.isEmpty() || cand.isEmpty()) return 0.0
        if (exp == cand) return 1.0

        val expTokens = tokenize(exp)
        val candTokens = tokenize(cand)
        if (expTokens.isEmpty() || candTokens.isEmpty()) return 0.0

        // Check if one cleanly contains the other (e.g., "Blinding Lights" vs "Blinding Lights Radio Edit")
        if (cand.contains(exp) || exp.contains(cand)) {
            val minLen = minOf(exp.length, cand.length).toDouble()
            val maxLen = maxOf(exp.length, cand.length).toDouble()
            val ratio = minLen / maxLen
            // Guard against tiny 2-3 letter substrings like "a" or "me" matching long titles
            if (minLen >= 4.0 && ratio >= 0.45) {
                return (0.78 + 0.20 * ratio).coerceAtMost(0.98)
            }
        }

        val common = expTokens.intersect(candTokens).size.toDouble()
        if (common == 0.0) return 0.0
        val recall = common / expTokens.size.toDouble()
        val precision = common / candTokens.size.toDouble()
        val f1 = (2.0 * recall * precision) / (recall + precision)
        return (f1 * 0.75 + recall * 0.25).coerceIn(0.0, 0.96)
    }

    fun artistSimilarity(expectedArtist: String, candidateArtistOrSubtitle: String): Double {
        val expRaw = expectedArtist.trim()
        val candRaw = candidateArtistOrSubtitle.trim()
        if (expRaw.isEmpty() || candRaw.isEmpty()) return 0.0

        val expNorm = normalize(expRaw)
        val candNorm = normalize(candRaw)
        if (expNorm.isEmpty() || candNorm.isEmpty()) return 0.0
        if (expNorm == candNorm) return 1.0
        if (candNorm.contains(expNorm) || expNorm.contains(candNorm)) {
            val minLen = minOf(expNorm.length, candNorm.length)
            if (minLen >= 3) return 0.94
        }

        // Compare split artist segments (handles "Artist A & Artist B" vs "Artist A")
        val expParts = expRaw.split(ARTIST_SPLIT_REGEX).map(::normalize).filter { it.length >= 2 }
        val candParts = candRaw.split(ARTIST_SPLIT_REGEX).map(::normalize).filter { it.length >= 2 }
        for (ep in expParts) {
            for (cp in candParts) {
                if (ep == cp) return 0.92
                if (ep.length >= 4 && cp.length >= 4 && (ep.contains(cp) || cp.contains(ep))) {
                    return 0.85
                }
            }
        }

        val expTokens = tokenize(expNorm)
        val candTokens = tokenize(candNorm)
        if (expTokens.isEmpty() || candTokens.isEmpty()) return 0.0
        val common = expTokens.intersect(candTokens).size.toDouble()
        if (common == 0.0) return 0.0
        val recall = common / expTokens.size.toDouble()
        val precision = common / candTokens.size.toDouble()
        return ((2.0 * recall * precision) / (recall + precision)).coerceIn(0.0, 0.90)
    }

    fun evaluate(
        expectedTitle: String,
        expectedArtist: String,
        expectedDurationMs: Long,
        candidateTitle: String,
        candidateArtistOrSubtitle: String,
        candidateDurationMs: Long
    ): MatchEvaluation {
        val normExpTitle = normalize(expectedTitle)
        val normExpArtist = normalize(expectedArtist)

        val tSim = titleSimilarity(expectedTitle, candidateTitle)
        val aSim = if (normExpArtist.isNotEmpty()) {
            artistSimilarity(expectedArtist, candidateArtistOrSubtitle)
        } else {
            0.0
        }

        val durDiff = if (expectedDurationMs > 0L && candidateDurationMs > 0L) {
            abs(expectedDurationMs - candidateDurationMs)
        } else {
            null
        }

        // Single-box combined query mode (expectedArtist empty, e.g., in-app search test)
        if (normExpArtist.isEmpty()) {
            val combinedCand = "${normalize(candidateTitle)} ${normalize(candidateArtistOrSubtitle)}".trim()
            val combinedSim = titleSimilarity(expectedTitle, combinedCand)
            val bestSim = maxOf(tSim, combinedSim)
            val accepted = bestSim >= 0.50 && (durDiff == null || durDiff <= 35_000L)
            val durBonus = durationScore(durDiff)
            return MatchEvaluation(
                accepted = accepted,
                score = bestSim * 80.0 + durBonus,
                titleSimilarity = bestSim,
                artistSimilarity = 0.0,
                durationDiffMs = durDiff
            )
        }

        // Strict duration guard: > 35s difference almost always indicates a wrong song, remix, or mashup
        if (durDiff != null && durDiff > 35_000L) {
            return MatchEvaluation(false, -50.0, tSim, aSim, durDiff)
        }

        // Title MUST meaningfully match
        if (normExpTitle.isNotEmpty() && tSim < 0.52) {
            return MatchEvaluation(false, tSim * 30.0 + aSim * 20.0 - 30.0, tSim, aSim, durDiff)
        }

        // Artist MUST match unless title is an exact multi-word match with tight duration (<= 5s)
        val exactMultiWordTitleWithTightDuration =
            tSim >= 0.95 && tokenize(normExpTitle).size >= 2 && durDiff != null && durDiff <= 5_000L
        if (candidateArtistOrSubtitle.isNotBlank() && aSim < 0.35 && !exactMultiWordTitleWithTightDuration) {
            return MatchEvaluation(false, tSim * 40.0 + aSim * 15.0 - 25.0, tSim, aSim, durDiff)
        }

        val score = tSim * 55.0 + aSim * 35.0 + durationScore(durDiff)
        val accepted = score >= 45.0 || (tSim >= 0.72 && aSim >= 0.50)
        return MatchEvaluation(accepted, score, tSim, aSim, durDiff)
    }

    private fun durationScore(diffMs: Long?): Double = when {
        diffMs == null -> 0.0
        diffMs <= 2_500L -> 22.0
        diffMs <= 6_000L -> 12.0
        diffMs <= 15_000L -> 3.0
        diffMs <= 25_000L -> -6.0
        else -> -16.0
    }

    private fun tokenize(norm: String): Set<String> =
        norm.split(' ').filter { it.isNotBlank() }.toSet()
}

package com.hyperlyrics.mm.xposed.screenoff

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ScreenOffLyricsPolicyTest {

    @Test
    fun `activates on screen off only when enabled, playing, lyrics ready, uncovered, and not suppressed`() {
        val action = ScreenOffLyricsPolicy.onScreenOffEvent(
            isOverlayShowing = false,
            masterEnabled = true,
            screenOffEnabled = true,
            isPlaying = true,
            hasReadyLyrics = true,
            isPocketCovered = false,
            nowElapsedMs = 20_000L,
            activatedAtElapsedMs = 0L,
            suppressUntilElapsedMs = 0L
        )
        assertEquals(ScreenOffAction.ACTIVATE, action)
    }

    @Test
    fun `ignores screen off when paused, no lyrics, pocket covered, disabled, or inside cooldown`() {
        assertEquals(
            ScreenOffAction.IGNORE,
            ScreenOffLyricsPolicy.onScreenOffEvent(
                isOverlayShowing = false,
                masterEnabled = true,
                screenOffEnabled = false,
                isPlaying = true,
                hasReadyLyrics = true,
                isPocketCovered = false,
                nowElapsedMs = 20_000L,
                activatedAtElapsedMs = 0L,
                suppressUntilElapsedMs = 0L
            )
        )
        assertEquals(
            ScreenOffAction.IGNORE,
            ScreenOffLyricsPolicy.onScreenOffEvent(
                isOverlayShowing = false,
                masterEnabled = true,
                screenOffEnabled = true,
                isPlaying = false,
                hasReadyLyrics = true,
                isPocketCovered = false,
                nowElapsedMs = 20_000L,
                activatedAtElapsedMs = 0L,
                suppressUntilElapsedMs = 0L
            )
        )
        assertEquals(
            ScreenOffAction.IGNORE,
            ScreenOffLyricsPolicy.onScreenOffEvent(
                isOverlayShowing = false,
                masterEnabled = true,
                screenOffEnabled = true,
                isPlaying = true,
                hasReadyLyrics = false,
                isPocketCovered = false,
                nowElapsedMs = 20_000L,
                activatedAtElapsedMs = 0L,
                suppressUntilElapsedMs = 0L
            )
        )
        assertEquals(
            ScreenOffAction.IGNORE,
            ScreenOffLyricsPolicy.onScreenOffEvent(
                isOverlayShowing = false,
                masterEnabled = true,
                screenOffEnabled = true,
                isPlaying = true,
                hasReadyLyrics = true,
                isPocketCovered = true,
                nowElapsedMs = 20_000L,
                activatedAtElapsedMs = 0L,
                suppressUntilElapsedMs = 0L
            )
        )
        assertEquals(
            ScreenOffAction.IGNORE,
            ScreenOffLyricsPolicy.onScreenOffEvent(
                isOverlayShowing = false,
                masterEnabled = true,
                screenOffEnabled = true,
                isPlaying = true,
                hasReadyLyrics = true,
                isPocketCovered = false,
                nowElapsedMs = 20_000L,
                activatedAtElapsedMs = 0L,
                suppressUntilElapsedMs = 24_000L
            )
        )
    }

    @Test
    fun `dismisses and sleeps when power pressed while overlay is showing past bounce guard`() {
        // Within bounce guard -> ignored
        assertEquals(
            ScreenOffAction.IGNORE,
            ScreenOffLyricsPolicy.onScreenOffEvent(
                isOverlayShowing = true,
                masterEnabled = true,
                screenOffEnabled = true,
                isPlaying = true,
                hasReadyLyrics = true,
                isPocketCovered = false,
                nowElapsedMs = 10_300L,
                activatedAtElapsedMs = 10_000L,
                suppressUntilElapsedMs = 0L
            )
        )
        // Past bounce guard -> dismisses overlay so device turns fully off
        assertEquals(
            ScreenOffAction.DISMISS_AND_SLEEP,
            ScreenOffLyricsPolicy.onScreenOffEvent(
                isOverlayShowing = true,
                masterEnabled = true,
                screenOffEnabled = true,
                isPlaying = true,
                hasReadyLyrics = true,
                isPocketCovered = false,
                nowElapsedMs = 12_500L,
                activatedAtElapsedMs = 10_000L,
                suppressUntilElapsedMs = 0L
            )
        )
    }

    @Test
    fun `clamps brightness, computes timeout ms, and keeps burn-in drift bounded`() {
        assertEquals(0.05f, ScreenOffLyricsPolicy.computeWindowBrightness(1), 0.0001f)
        assertEquals(0.12f, ScreenOffLyricsPolicy.computeWindowBrightness(12), 0.0001f)
        assertEquals(0.40f, ScreenOffLyricsPolicy.computeWindowBrightness(90), 0.0001f)

        assertEquals(0L, ScreenOffLyricsPolicy.computeTimeoutMs(0))
        assertEquals(900_000L, ScreenOffLyricsPolicy.computeTimeoutMs(15))

        for (step in 0..48) {
            val (dx, dy) = ScreenOffLyricsPolicy.computeBurnInShiftDp(step)
            assertTrue(abs(dx) <= 8f)
            assertTrue(abs(dy) <= 16f)
        }
    }
}

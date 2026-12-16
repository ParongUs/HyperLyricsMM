package com.hyperlyrics.mm.xposed.screenoff

import kotlin.math.cos
import kotlin.math.sin

enum class ScreenOffAction {
    IGNORE,
    ACTIVATE,
    DISMISS_AND_SLEEP
}

/**
 * Pure policy logic for Pure-Black OLED Screen-Off Flowing Lyrics (no Always-On Display).
 * Fully unit-testable on JVM.
 */
object ScreenOffLyricsPolicy {

    const val ACTIVATION_BOUNCE_GUARD_MS = 1_100L
    const val PROXIMITY_STARTUP_GRACE_MS = 1_500L
    const val PROXIMITY_SUSTAINED_NEAR_MS = 650L
    const val POST_DISMISS_COOLDOWN_MS = 4_500L
    const val PAUSE_GRACE_MS = 6_000L

    /**
     * Decides how SystemUI should react to `Intent.ACTION_SCREEN_OFF`.
     *
     * Rules:
     *  - If the screen-off lyrics overlay is already active (past the brief wake bounce window),
     *    a Power button press dismisses it so the display turns completely OFF.
     *  - Otherwise activates ONLY when the feature is enabled, music is actively playing,
     *    lyrics are ready, the phone is not in a pocket, and we are not inside the post-dismiss cooldown.
     */
    fun onScreenOffEvent(
        isOverlayShowing: Boolean,
        masterEnabled: Boolean,
        screenOffEnabled: Boolean,
        isPlaying: Boolean,
        hasReadyLyrics: Boolean,
        isPocketCovered: Boolean,
        nowElapsedMs: Long,
        activatedAtElapsedMs: Long,
        suppressUntilElapsedMs: Long
    ): ScreenOffAction {
        if (isOverlayShowing) {
            if (nowElapsedMs - activatedAtElapsedMs < ACTIVATION_BOUNCE_GUARD_MS) {
                return ScreenOffAction.IGNORE
            }
            return ScreenOffAction.DISMISS_AND_SLEEP
        }

        if (!masterEnabled || !screenOffEnabled) return ScreenOffAction.IGNORE
        if (!isPlaying || !hasReadyLyrics) return ScreenOffAction.IGNORE
        if (isPocketCovered) return ScreenOffAction.IGNORE
        if (nowElapsedMs < suppressUntilElapsedMs) return ScreenOffAction.IGNORE

        return ScreenOffAction.ACTIVATE
    }

    /**
     * Converts user brightness percentage (5..40%) into `WindowManager.LayoutParams.screenBrightness`.
     */
    fun computeWindowBrightness(brightnessPercent: Int): Float =
        brightnessPercent.coerceIn(5, 40) / 100f

    /**
     * Converts auto-off timeout in minutes into milliseconds (0 = unlimited while playing).
     */
    fun computeTimeoutMs(timeoutMinutes: Int): Long =
        if (timeoutMinutes <= 0) 0L else timeoutMinutes.coerceIn(1, 120) * 60_000L

    /**
     * Computes a gentle, bounded OLED burn-in prevention shift in dp (`|x| <= 8dp`, `|y| <= 16dp`).
     */
    fun computeBurnInShiftDp(stepIndex: Int): Pair<Float, Float> {
        val angle = (stepIndex % 24) * (Math.PI / 12.0)
        val dx = (sin(angle) * 7.5).toFloat()
        val dy = (cos(angle * 0.5) * 14.0).toFloat()
        return dx to dy
    }
}

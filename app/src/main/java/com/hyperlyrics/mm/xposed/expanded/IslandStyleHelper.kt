package com.hyperlyrics.mm.xposed.expanded

import android.graphics.Color
import com.hyperlyrics.mm.common.IslandBorderColorMode
import com.hyperlyrics.mm.common.ModuleSettings
import kotlin.math.roundToInt

/**
 * Pure styling & geometry helpers for Expanded Island, Pinned Floating Island,
 * and in-app live preview (JVM unit-testable).
 */
object IslandStyleHelper {

    data class PinnedBounds(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int
    )

    fun resolveBorderColor(settings: ModuleSettings, accentColor: Int): Int {
        val baseColor = when (settings.islandBorderColorMode) {
            IslandBorderColorMode.DYNAMIC -> accentColor
            IslandBorderColorMode.CRIMSON -> 0xFFFF0033.toInt()
            IslandBorderColorMode.WHITE -> 0xFFFFFFFF.toInt()
            IslandBorderColorMode.CYAN -> 0xFF00E5FF.toInt()
            IslandBorderColorMode.GOLD -> 0xFFFFD54F.toInt()
            IslandBorderColorMode.PURPLE -> 0xFFC084FC.toInt()
            IslandBorderColorMode.EMERALD -> 0xFF34D399.toInt()
        }
        val alpha = (settings.islandBorderOpacityPercent.coerceIn(15, 100) * 2.55f)
            .roundToInt()
            .coerceIn(38, 255)
        return (baseColor and 0x00FFFFFF) or (alpha shl 24)
    }

    fun resolveBorderColorRgb(mode: IslandBorderColorMode, accentColor: Int): Int = when (mode) {
        IslandBorderColorMode.DYNAMIC -> accentColor
        IslandBorderColorMode.CRIMSON -> 0xFFFF0033.toInt()
        IslandBorderColorMode.WHITE -> 0xFFFFFFFF.toInt()
        IslandBorderColorMode.CYAN -> 0xFF00E5FF.toInt()
        IslandBorderColorMode.GOLD -> 0xFFFFD54F.toInt()
        IslandBorderColorMode.PURPLE -> 0xFFC084FC.toInt()
        IslandBorderColorMode.EMERALD -> 0xFF34D399.toInt()
    }

    fun resolveBgAlpha(settings: ModuleSettings): Float =
        settings.islandBgOpacityPercent.coerceIn(65, 100) / 100f

    fun clampPinnedBounds(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        screenWidth: Int,
        screenHeight: Int,
        minTopY: Int,
        minWidth: Int,
        maxWidth: Int,
        minHeight: Int,
        maxHeight: Int,
        edgeMargin: Int
    ): PinnedBounds {
        val clampedW = width.coerceIn(minWidth, maxWidth.coerceAtLeast(minWidth))
        val clampedH = height.coerceIn(minHeight, maxHeight.coerceAtLeast(minHeight))
        val maxX = (screenWidth - clampedW - edgeMargin).coerceAtLeast(edgeMargin)
        val maxY = (screenHeight - clampedH - edgeMargin).coerceAtLeast(minTopY)
        val clampedX = x.coerceIn(edgeMargin, maxX)
        val clampedY = y.coerceIn(minTopY, maxY)
        return PinnedBounds(clampedX, clampedY, clampedW, clampedH)
    }
}

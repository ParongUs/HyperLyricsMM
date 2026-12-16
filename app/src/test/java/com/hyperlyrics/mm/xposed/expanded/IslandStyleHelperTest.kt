package com.hyperlyrics.mm.xposed.expanded

import com.hyperlyrics.mm.common.IslandBorderColorMode
import com.hyperlyrics.mm.common.ModuleSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class IslandStyleHelperTest {

    @Test
    fun `resolves border color mode and opacity accurately`() {
        val cyan = ModuleSettings(
            islandBorderColorMode = IslandBorderColorMode.CYAN,
            islandBorderOpacityPercent = 100
        )
        assertEquals(0xFF00E5FF.toInt(), IslandStyleHelper.resolveBorderColor(cyan, 0xFFFF0033.toInt()))

        val dynamicHalf = ModuleSettings(
            islandBorderColorMode = IslandBorderColorMode.DYNAMIC,
            islandBorderOpacityPercent = 50
        )
        val resolved = IslandStyleHelper.resolveBorderColor(dynamicHalf, 0xFF123456.toInt())
        assertEquals(0x123456, resolved and 0x00FFFFFF)
        val alpha = (resolved ushr 24) and 0xFF
        assertEquals(128, alpha)
    }

    @Test
    fun `clamps dragged and resized pinned island within screen bounds`() {
        val clamped = IslandStyleHelper.clampPinnedBounds(
            x = 950,
            y = 10,
            width = 5000,
            height = 80,
            screenWidth = 1080,
            screenHeight = 2400,
            minTopY = 96,
            minWidth = 600,
            maxWidth = 1044,
            minHeight = 360,
            maxHeight = 900,
            edgeMargin = 18
        )
        assertEquals(1044, clamped.width)
        assertEquals(360, clamped.height)
        assertEquals(18, clamped.x)
        assertEquals(96, clamped.y)
    }
}

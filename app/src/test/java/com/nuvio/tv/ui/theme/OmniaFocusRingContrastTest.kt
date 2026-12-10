package com.nuvio.tv.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/**
 * The owner's 2026-12-09 focus-ring contract: both gradient stops must stay visible on white
 * artwork. The hairline is 1 dp, so a stop below 3:1 disappears exactly where focus matters.
 */
class OmniaFocusRingContrastTest {
    @Test
    fun bothOmniaFocusRingStopsHoldThreeToOneOnWhite() {
        assertTrue(
            "BrandRedBright is ${contrastOnWhite(OmniaPalette.BrandRedBright)}:1 on white",
            contrastOnWhite(OmniaPalette.BrandRedBright) >= 3.0
        )
        assertTrue(
            "BrandRedBrightStop is ${contrastOnWhite(OmniaPalette.BrandRedBrightStop)}:1 on white",
            contrastOnWhite(OmniaPalette.BrandRedBrightStop) >= 3.0
        )
    }

    private fun contrastOnWhite(color: Color): Double = 1.05 / (relativeLuminance(color) + 0.05)

    private fun relativeLuminance(color: Color): Double =
        0.2126 * linear(color.red) + 0.7152 * linear(color.green) + 0.0722 * linear(color.blue)

    private fun linear(channel: Float): Double {
        val c = channel.toDouble()
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }
}

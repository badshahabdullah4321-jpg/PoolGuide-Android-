package com.poolguide

import org.junit.Assert.assertEquals
import org.junit.Test

class FramePixelConverterTest {
    @Test fun limitedRangeBlackConvertsToBlack() {
        assertEquals(0x000000, FramePixelConverter.yuvToRgbPacked(16, 128, 128))
    }

    @Test fun limitedRangeWhiteConvertsToWhite() {
        assertEquals(0xFFFFFF, FramePixelConverter.yuvToRgbPacked(235, 128, 128))
    }

    @Test fun neutralChromaProducesNeutralGray() {
        val rgb = FramePixelConverter.yuvToRgbPacked(128, 128, 128)
        val r = (rgb shr 16) and 255
        val g = (rgb shr 8) and 255
        val b = rgb and 255
        assertEquals(r, g)
        assertEquals(g, b)
        assert(r in 125..135)
    }

    @Test fun outputChannelsAreClamped() {
        val black = FramePixelConverter.yuvToRgbPacked(0, 0, 255)
        val white = FramePixelConverter.yuvToRgbPacked(255, 255, 0)
        assert(black in 0x000000..0xFFFFFF)
        assert(white in 0x000000..0xFFFFFF)
    }
}

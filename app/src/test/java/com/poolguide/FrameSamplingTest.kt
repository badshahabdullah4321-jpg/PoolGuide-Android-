package com.poolguide

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameSamplingTest {
    @Test fun landscape1600FrameIsReducedToAtMost540Columns() {
        val step = FrameSampling.step(1600, 720)
        assertEquals(3, step)
        assertEquals(534, (1600 + step - 1) / step)
    }

    @Test fun portrait1600FrameUsesSameBoundedGrid() {
        val step = FrameSampling.step(720, 1600)
        assertEquals(3, step)
        assertEquals(534, (1600 + step - 1) / step)
    }

    @Test fun smallerFramesStillUseAtLeastTwoPixelStep() {
        assertEquals(2, FrameSampling.step(480, 320))
    }
}

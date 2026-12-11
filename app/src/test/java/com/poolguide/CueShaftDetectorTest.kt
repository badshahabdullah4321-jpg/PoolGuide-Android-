package com.poolguide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CueShaftDetectorTest {
    @Test fun detectsSyntheticStraightShaftTrace() {
        val width = 100
        val height = 100
        val mask = BooleanArray(width * height)
        for (x in 55..78) mask[50 * width + x] = true
        val proposal = CueShaftDetector().detect(mask, width, height, 50f, 50f)
        assertNotNull(proposal)
        assertTrue(proposal!!.confidence >= 0.38f)
        assertTrue(proposal.outwardX > 0.9f)
    }

    @Test fun detectsSyntheticDiagonalShaftTrace() {
        val width = 120
        val height = 120
        val mask = BooleanArray(width * height)
        // Model a narrow shaft several sampled pixels wide after downscaling.
        for (d in 8..32) {
            for (offset in -1..1) {
                val x = 50 + d + offset
                val y = 50 - d + offset
                mask[y * width + x] = true
            }
        }
        val proposal = CueShaftDetector().detect(mask, width, height, 50f, 50f)
        assertNotNull(proposal)
        assertTrue(proposal!!.outwardX > 0.55f)
        assertTrue(proposal.outwardY < -0.55f)
    }

    @Test fun rejectsScatteredBrightNoise() {
        val width = 100
        val height = 100
        val mask = BooleanArray(width * height)
        for (d in 5..100 step 7) mask[50 * width + (50 + d)] = true
        assertNull(CueShaftDetector().detect(mask, width, height, 50f, 50f))
    }

    @Test fun rejectsInvalidMaskDimensions() {
        assertNull(CueShaftDetector().detect(BooleanArray(5), 10, 10, 5f, 5f))
    }
}

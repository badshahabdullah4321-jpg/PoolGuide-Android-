package com.poolguide

import org.junit.Assert.assertNotNull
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
}

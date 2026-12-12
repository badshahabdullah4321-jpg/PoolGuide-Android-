package com.poolguide

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TableDetectionGateTest {
    private fun table(offset: Float = 0f) = listOf(
        OpenCvTableVision.P(0.10f + offset, 0.20f),
        OpenCvTableVision.P(0.90f + offset, 0.20f),
        OpenCvTableVision.P(0.90f + offset, 0.80f),
        OpenCvTableVision.P(0.10f + offset, 0.80f)
    )

    @Test fun requiresThreeConsistentFrames() {
        val gate = TableDetectionGate(3)
        assertFalse(gate.update(table()))
        assertFalse(gate.update(table(0.005f)))
        assertTrue(gate.update(table(0.008f)))
    }

    @Test fun resetsWhenTableDisappears() {
        val gate = TableDetectionGate(3)
        gate.update(table())
        gate.update(table())
        assertFalse(gate.update(null))
        assertFalse(gate.update(table()))
        assertFalse(gate.update(table()))
        assertTrue(gate.update(table()))
    }

    @Test fun resetsWhenCornersJump() {
        val gate = TableDetectionGate(3)
        gate.update(table())
        gate.update(table())
        assertFalse(gate.update(table(0.20f)))
        assertFalse(gate.update(table(0.20f)))
        assertTrue(gate.update(table(0.20f)))
    }

    @Test fun rejectsMalformedAndNonFiniteCorners() {
        val gate = TableDetectionGate(1)
        assertFalse(gate.update(table().take(3)))
        assertFalse(gate.update(listOf(
            OpenCvTableVision.P(Float.NaN, 0.1f),
            OpenCvTableVision.P(0.9f, 0.1f),
            OpenCvTableVision.P(0.9f, 0.9f),
            OpenCvTableVision.P(0.1f, 0.9f)
        )))
    }
}

package com.poolguide

import org.junit.Assert.*
import org.junit.Test

class CueAxisFusionTest {
    @Test fun confirmsOnlyWhenBothIndependentCueSignalsAgree() {
        val result = CueAxisFusion.combine(359f, .8f, 1f, .9f)
        assertNotNull(result)
        assertTrue(result!!.angleDegrees < 2f || result.angleDegrees > 358f)
        assertTrue(result.confidence > .8f)
    }

    @Test fun acceptsUndirectedEdgeAxisAndUsesShaftDirection() {
        val result = CueAxisFusion.combine(180f, .9f, 0f, .9f)
        assertNotNull(result)
        assertTrue(result!!.angleDegrees < 1f || result.angleDegrees > 359f)
    }

    @Test fun rejectsAimingLineThatDisagreesWithPhysicalShaftTrace() {
        assertNull(CueAxisFusion.combine(12f, .95f, 75f, .9f))
    }

    @Test fun rejectsWeakIndependentSignal() {
        assertNull(CueAxisFusion.combine(12f, .9f, 13f, .4f))
    }

    @Test fun rejectsMissingIndependentSignal() {
        assertNull(CueAxisFusion.combine(12f, .95f, null, 0f))
    }
}

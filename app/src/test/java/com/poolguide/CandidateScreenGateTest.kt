package com.poolguide

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateScreenGateTest {
    @Test fun rejectsTopHudCandidates() {
        assertFalse(CandidateScreenGate.isInsideGameplayBand(0.90f, 0.05f))
        assertFalse(CandidateScreenGate.isInsideGameplayBand(0.70f, 0.10f))
    }

    @Test fun acceptsCentralGameplayCandidates() {
        assertTrue(CandidateScreenGate.isInsideGameplayBand(0.67f, 0.57f))
        assertTrue(CandidateScreenGate.isInsideGameplayBand(0.40f, 0.50f))
    }

    @Test fun rejectsBottomAndEdgeUiCandidates() {
        assertFalse(CandidateScreenGate.isInsideGameplayBand(0.50f, 0.95f))
        assertFalse(CandidateScreenGate.isInsideGameplayBand(0.99f, 0.50f))
    }

    @Test fun rejectsNonFiniteCoordinates() {
        assertFalse(CandidateScreenGate.isInsideGameplayBand(Float.NaN, 0.5f))
        assertFalse(CandidateScreenGate.isInsideGameplayBand(0.5f, Float.POSITIVE_INFINITY))
    }
}

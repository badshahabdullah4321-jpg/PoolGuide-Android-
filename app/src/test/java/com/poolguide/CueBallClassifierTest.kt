package com.poolguide

import org.junit.Assert.*
import org.junit.Test

class CueBallClassifierTest {
    @Test fun acceptsBrightNeutralWhiteCueBall() {
        val score = CueBallClassifier.whiteScore(35.0, 190.0)
        assertTrue(CueBallClassifier.isCueBall(score, 190.0))
    }
    @Test fun rejectsBrightSaturatedObjectBall() {
        val score = CueBallClassifier.whiteScore(175.0, 220.0)
        assertFalse(CueBallClassifier.isCueBall(score, 220.0))
    }
    @Test fun rejectsDarkNeutralPocketOrShadow() {
        val score = CueBallClassifier.whiteScore(10.0, 65.0)
        assertFalse(CueBallClassifier.isCueBall(score, 65.0))
    }
    @Test fun rejectsHollowWhiteAimRingWithNoFilledCentreContrast() {
        val score = CueBallClassifier.whiteScore(12.0, 235.0)
        assertFalse(CueBallClassifier.isCueBall(score, 235.0, 2.0))
        assertTrue(CueBallClassifier.isCueBall(score, 235.0, 24.0))
    }
    @Test fun rejectsInvalidSamples() {
        assertEquals(0f, CueBallClassifier.whiteScore(Double.NaN, 200.0))
        assertFalse(CueBallClassifier.isCueBall(Float.NaN, 200.0))
    }
}

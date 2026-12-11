package com.poolguide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class CueDirectionTrackerTest {
    @Test fun horizontalCuePointsForward() {
        val estimate = CueDirectionTracker().update(
            CueDirectionTracker.Point(0.8f, 0.5f),
            CueDirectionTracker.Point(0.2f, 0.5f)
        )
        assertNotNull(estimate)
        assertEquals(0f, estimate!!.angleDegrees, 0.5f)
    }

    @Test fun verticalCuePointsUpScreen() {
        val estimate = CueDirectionTracker().update(
            CueDirectionTracker.Point(0.5f, 0.2f),
            CueDirectionTracker.Point(0.5f, 0.8f)
        )
        assertNotNull(estimate)
        assertEquals(-90f, estimate!!.angleDegrees, 0.5f)
    }

    @Test fun smoothingKeepsDirectionStable() {
        val tracker = CueDirectionTracker(0.35f)
        tracker.update(CueDirectionTracker.Point(1f, 0.5f), CueDirectionTracker.Point(0f, 0.5f))
        val estimate = tracker.update(
            CueDirectionTracker.Point(1f, 0.51f),
            CueDirectionTracker.Point(0f, 0.5f)
        )
        assertNotNull(estimate)
        assertEquals(0f, estimate!!.angleDegrees, 2f)
    }
}

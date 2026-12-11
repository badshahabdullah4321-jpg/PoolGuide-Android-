package com.poolguide

import org.junit.Assert.*
import org.junit.Test

class BallTemporalTrackerTest {
    private fun ball(x:Float,y:Float,white:Float=0.2f)=OpenCvTableVision.Ball(
        OpenCvTableVision.P(x,y),0.01f,150.0,white
    )
    @Test fun associatesAndSmoothsNearbyDetectionsAcrossFrames() {
        val tracker=BallTemporalTracker()
        val first=tracker.update(listOf(ball(.3f,.4f)),540,243).single()
        val second=tracker.update(listOf(ball(.32f,.4f)),540,243).single()
        assertTrue(second.center.x < .32f)
        assertTrue(second.center.x > first.center.x)
    }
    @Test fun doesNotReturnStaleBallsWhenDetectionDisappears() {
        val tracker=BallTemporalTracker()
        tracker.update(listOf(ball(.3f,.4f)),540,243)
        assertTrue(tracker.update(emptyList(),540,243).isEmpty())
        assertTrue(tracker.update(emptyList(),540,243).isEmpty())
        assertTrue(tracker.update(emptyList(),540,243).isEmpty())
    }
    @Test fun keepsDifferentBallsAsSeparateTracks() {
        val tracker=BallTemporalTracker()
        tracker.update(listOf(ball(.2f,.4f),ball(.7f,.4f,.9f)),540,243)
        val result=tracker.update(listOf(ball(.21f,.4f),ball(.69f,.4f,.9f)),540,243)
        assertEquals(2,result.size)
        assertTrue(result[0].center.x < .3f)
        assertTrue(result[1].center.x > .6f)
    }
}

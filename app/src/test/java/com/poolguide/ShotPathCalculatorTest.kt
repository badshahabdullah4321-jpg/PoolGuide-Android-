package com.poolguide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShotPathCalculatorTest {
    private val table = ShotPathCalculator.TableBounds(0f, 0f, 1f, 1f)

    @Test fun findsStraightOnBallCollision() {
        val planner = ShotPathCalculator()
        val result = planner.calculate(
            ShotPathCalculator.Ball("cue", ShotPathCalculator.Point(0.2f, 0.5f), 0.02f),
            listOf(ShotPathCalculator.Ball("8", ShotPathCalculator.Point(0.6f, 0.5f), 0.02f)),
            ShotPathCalculator.Point(1f, 0f), table
        )
        assertEquals(ShotPathCalculator.EventType.BALL_COLLISION, result.event)
        assertEquals("8", result.targetBallId)
        assertNotNull(result.contactPoint)
        assertNotNull(result.objectBallOutgoing)
        assertTrue(result.travelDistance in 0.35f..0.37f)
    }

    @Test fun missesBallOutsideShotCorridorAndFindsCushion() {
        val result = ShotPathCalculator().calculate(
            ShotPathCalculator.Ball("cue", ShotPathCalculator.Point(0.5f, 0.5f), 0.02f),
            listOf(ShotPathCalculator.Ball("stripe", ShotPathCalculator.Point(0.8f, 0.8f), 0.02f)),
            ShotPathCalculator.Point(1f, 0f), table
        )
        assertEquals(ShotPathCalculator.EventType.CUSHION, result.event)
        assertNull(result.targetBallId)
        assertNotNull(result.contactPoint)
        assertTrue(result.travelDistance > 0f)
    }

    @Test fun normalizesNonUnitShotDirection() {
        val result = ShotPathCalculator().calculate(
            ShotPathCalculator.Ball("cue", ShotPathCalculator.Point(0.2f, 0.4f), 0.02f),
            listOf(ShotPathCalculator.Ball("target", ShotPathCalculator.Point(0.6f, 0.4f), 0.02f)),
            ShotPathCalculator.Point(10f, 0f), table
        )
        assertEquals(ShotPathCalculator.EventType.BALL_COLLISION, result.event)
        assertEquals(0.36f, result.travelDistance, 0.01f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsZeroDirection() {
        ShotPathCalculator().calculate(
            ShotPathCalculator.Ball("cue", ShotPathCalculator.Point(0.5f, 0.5f), 0.02f),
            emptyList(), ShotPathCalculator.Point(0f, 0f), table
        )
    }
}

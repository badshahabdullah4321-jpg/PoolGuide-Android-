package com.poolguide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PocketShotPlannerTest {
    @Test fun directPlanPlacesGhostBallBehindObjectBall() {
        val planner = PocketShotPlanner()
        val plan = planner.directPocketPlan(
            PocketShotPlanner.Ball(PocketShotPlanner.Point(0.5f, 0.5f), 0.02f),
            PocketShotPlanner.Ball(PocketShotPlanner.Point(0.2f, 0.5f), 0.02f),
            PocketShotPlanner.Pocket(PocketShotPlanner.Point(0.9f, 0.5f), 0.04f)
        )
        assertNotNull(plan)
        assertEquals(0.46f, plan!!.ghostBallCenter.x, 0.001f)
        assertEquals(0.5f, plan.ghostBallCenter.y, 0.001f)
        assertTrue(plan.objectDirection.x > 0.99f)
        assertTrue(plan.cueDirection.x > 0.99f)
    }

    @Test fun computesRightCushionBankContact() {
        val planner = PocketShotPlanner()
        val plan = planner.oneCushionBankPlan(
            PocketShotPlanner.Ball(PocketShotPlanner.Point(0.5f, 0.5f), 0.02f),
            PocketShotPlanner.Pocket(PocketShotPlanner.Point(0.8f, 0.8f), 0.03f),
            PocketShotPlanner.Bounds(0f, 0f, 1f, 1f),
            PocketShotPlanner.Cushion.RIGHT
        )
        assertNotNull(plan)
        assertEquals(0.98f, plan!!.cushionContact.x, 0.001f)
        assertTrue(plan.cushionContact.y in 0f..1f)
    }

    @Test fun plansOrderedTwoCushionBankPath() {
        val plan = PocketShotPlanner().multiCushionPlan(
            PocketShotPlanner.Point(0.5f, 0.5f),
            PocketShotPlanner.Pocket(PocketShotPlanner.Point(0.2f, 0.2f), 0.03f),
            PocketShotPlanner.Bounds(0f, 0f, 1f, 1f),
            0.02f,
            listOf(PocketShotPlanner.Cushion.RIGHT, PocketShotPlanner.Cushion.TOP)
        )
        assertNotNull(plan)
        assertEquals(3, plan!!.segments.size)
        assertEquals(0.98f, plan.segments[0].end.x, 0.001f)
        assertEquals(0.02f, plan.segments[1].end.y, 0.001f)
        assertEquals(0.2f, plan.segments.last().end.x, 0.001f)
    }

    @Test fun rejectsImpossibleOrderedCushionPath() {
        val plan = PocketShotPlanner().multiCushionPlan(
            PocketShotPlanner.Point(0.5f, 0.5f),
            PocketShotPlanner.Pocket(PocketShotPlanner.Point(0.2f, 0.2f), 0.03f),
            PocketShotPlanner.Bounds(0f, 0f, 1f, 1f),
            0.02f,
            listOf(PocketShotPlanner.Cushion.LEFT, PocketShotPlanner.Cushion.BOTTOM)
        )
        assertNull(plan)
    }

    @Test fun rejectsBankWhenReflectedPathMissesSelectedCushionSegment() {
        val plan = PocketShotPlanner().oneCushionBankPlan(
            PocketShotPlanner.Ball(PocketShotPlanner.Point(0.5f, 0.5f), 0.02f),
            PocketShotPlanner.Pocket(PocketShotPlanner.Point(0.8f, 10f), 0.03f),
            PocketShotPlanner.Bounds(0f, 0f, 1f, 1f),
            PocketShotPlanner.Cushion.LEFT
        )
        assertNull(plan)
    }
}

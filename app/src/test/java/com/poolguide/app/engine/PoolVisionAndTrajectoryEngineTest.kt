package com.poolguide.app.engine

import android.graphics.PointF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PoolVisionAndTrajectoryEngineTest {
    private fun table() = PoolVisionAndTrajectoryEngine.Quad(
        PointF(100f, 200f), PointF(1100f, 200f),
        PointF(1100f, 700f), PointF(100f, 700f)
    )

    @Test fun tableConfirmsAfterThreeConsistentFramesAndHoldsBriefDropout() {
        val engine = PoolVisionAndTrajectoryEngine()
        assertNull(engine.updateCorners(table(), 100L))
        assertNull(engine.updateCorners(table(), 200L))
        assertNotNull(engine.updateCorners(table(), 300L))
        val held = engine.updateCorners(null, 700L)
        assertNotNull(held)
        assertEquals(100f, held!!.tl.x, 2f)
        assertNull(engine.updateCorners(null, 901L))
    }

    @Test fun transformSmoothingDoesNotJumpToSingleNoisyQuad() {
        val engine = PoolVisionAndTrajectoryEngine()
        engine.updateCorners(table(), 100L)
        engine.updateCorners(table(), 200L)
        val stable = engine.updateCorners(table(), 300L)!!
        val noisy = PoolVisionAndTrajectoryEngine.Quad(
            PointF(220f, 250f), PointF(1220f, 260f),
            PointF(1210f, 750f), PointF(210f, 740f)
        )
        val after = engine.updateCorners(noisy, 400L)!!
        assertTrue(kotlin.math.abs(after.tl.x - stable.tl.x) < 30f)
    }

    @Test fun railReflectionReturnsOrderedSegmentsForOneAndTwoBanks() {
        val engine = PoolVisionAndTrajectoryEngine()
        val start = PointF(.50f, .50f)
        val end = PointF(.80f, .40f)
        val direct = engine.reflectPath(start, end, 2, 0)
        val oneBank = engine.reflectPath(start, end, 2, 1)
        val twoBankContacts = engine.traceRailBounces(start, PointF(.6f, .6f), 2)
        assertEquals(2, direct.size)
        assertEquals(3, oneBank.size)
        assertTrue(twoBankContacts.isNotEmpty() && twoBankContacts.size <= 2)
        assertTrue(twoBankContacts.all { it.x in .02f.. .98f && it.y in .03f.. .97f })
    }
}
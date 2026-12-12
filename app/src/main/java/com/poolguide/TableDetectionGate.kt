package com.poolguide

import kotlin.math.hypot

/**
 * Requires a stable four-corner table quadrilateral before downstream ball,
 * cue-stick, and shot detection is allowed to run.
 */
class TableDetectionGate(private val requiredFrames: Int = 3, private val maxCornerDrift: Float = 0.035f) {
    private var previous: List<OpenCvTableVision.P>? = null
    private var stableFrames = 0

    init {
        require(requiredFrames >= 1)
        require(maxCornerDrift > 0f)
    }

    fun update(corners: List<OpenCvTableVision.P>?): Boolean {
        if (corners == null || corners.size != 4 ||
            corners.any { !it.x.isFinite() || !it.y.isFinite() }) {
            reset()
            return false
        }
        val prior = previous
        val consistent = prior != null && prior.size == 4 &&
            corners.indices.all { i ->
                hypot((corners[i].x - prior[i].x).toDouble(),
                    (corners[i].y - prior[i].y).toDouble()) <= maxCornerDrift.toDouble()
            }
        stableFrames = if (consistent) stableFrames + 1 else 1
        previous = corners.toList()
        return stableFrames >= requiredFrames
    }

    fun reset() {
        previous = null
        stableFrames = 0
    }

    fun confirmedFrames(): Int = stableFrames
}

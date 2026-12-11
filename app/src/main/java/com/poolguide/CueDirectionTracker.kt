package com.poolguide

import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Phase 2 geometry core.
 *
 * The image detector must supply the cue-ball center and a point on the cue shaft
 * behind the ball. This class converts those points into a stable forward shot
 * direction. It does not claim to detect the cue stick from pixels by itself.
 */
class CueDirectionTracker(
    private val smoothing: Float = 0.35f
) {
    data class Point(val x: Float, val y: Float)

    data class Estimate(
        val directionX: Float,
        val directionY: Float,
        val angleDegrees: Float,
        val confidence: Float
    )

    private var previousX: Float? = null
    private var previousY: Float? = null

    init {
        require(smoothing in 0f..1f) { "smoothing must be between 0 and 1" }
    }

    /**
     * @param cueBall normalized screen/table point of the cue ball
     * @param cueButt normalized point on the cue shaft behind the cue ball
     * @return smoothed forward direction, or null when the points are too close
     */
    fun update(cueBall: Point, cueButt: Point): Estimate? {
        val rawX = cueBall.x - cueButt.x
        val rawY = cueBall.y - cueButt.y
        val magnitude = sqrt(rawX * rawX + rawY * rawY)
        if (!magnitude.isFinite() || magnitude < 0.002f) return null

        val unitX = rawX / magnitude
        val unitY = rawY / magnitude
        val oldX = previousX
        val oldY = previousY
        val blendedX = if (oldX == null || oldY == null) unitX
            else oldX * (1f - smoothing) + unitX * smoothing
        val blendedY = if (oldX == null || oldY == null) unitY
            else oldY * (1f - smoothing) + unitY * smoothing
        val blendedMagnitude = sqrt(blendedX * blendedX + blendedY * blendedY)
        if (!blendedMagnitude.isFinite() || blendedMagnitude < 0.0001f) return null

        val directionX = blendedX / blendedMagnitude
        val directionY = blendedY / blendedMagnitude
        previousX = directionX
        previousY = directionY
        val angle = Math.toDegrees(atan2(directionY.toDouble(), directionX.toDouble())).toFloat()
        val alignment = (unitX * directionX + unitY * directionY).coerceIn(0f, 1f)
        return Estimate(directionX, directionY, angle, alignment)
    }

    fun reset() {
        previousX = null
        previousY = null
    }
}

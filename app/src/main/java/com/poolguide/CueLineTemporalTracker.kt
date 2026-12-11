package com.poolguide

import java.util.ArrayDeque
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Bounded circular-angle filter; follows gradual cue rotation without session-long lag. */
class CueLineTemporalTracker(
    private val requiredFrames: Int = 3,
    private val maxJumpDegrees: Float = 16f,
    private val windowSize: Int = 3
) {
    data class Stable(val angleDegrees: Float, val confidence: Float, val frames: Int)
    private data class Sample(val angle: Float, val confidence: Float)
    private val samples = ArrayDeque<Sample>()

    init {
        require(requiredFrames >= 1)
        require(windowSize >= requiredFrames)
        require(maxJumpDegrees > 0f && maxJumpDegrees <= 180f)
    }

    fun update(angleDegrees: Float, confidence: Float): Stable? {
        if (!angleDegrees.isFinite() || !confidence.isFinite() || confidence < 0.55f || confidence > 1f) {
            reset()
            return null
        }
        val normalized = ((angleDegrees % 360f) + 360f) % 360f
        val previous = samples.peekLast()?.angle
        if (previous != null && angularDistance(previous, normalized) > maxJumpDegrees) reset()
        samples.addLast(Sample(normalized, confidence))
        while (samples.size > windowSize) samples.removeFirst()
        if (samples.size < requiredFrames) return null

        var sinSum = 0.0
        var cosSum = 0.0
        var confidenceSum = 0.0
        for (sample in samples) {
            val radians = Math.toRadians(sample.angle.toDouble())
            sinSum += sin(radians)
            cosSum += cos(radians)
            confidenceSum += sample.confidence
        }
        val average = ((Math.toDegrees(atan2(sinSum, cosSum)).toFloat() % 360f) + 360f) % 360f
        return Stable(average, (confidenceSum / samples.size).toFloat(), samples.size)
    }

    fun reset() = samples.clear()

    private fun angularDistance(a: Float, b: Float): Float =
        kotlin.math.abs(((a - b + 540f) % 360f) - 180f)
}

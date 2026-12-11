package com.poolguide

/** Plain-white cue-ball classifier using whole-ball mean HSV evidence, not a single highlight. */
object CueBallClassifier {
    fun whiteScore(meanSaturation: Double, meanValue: Double): Float {
        if (!meanSaturation.isFinite() || !meanValue.isFinite()) return 0f
        val neutral = (1.0 - meanSaturation.coerceIn(0.0, 255.0) / 255.0)
        val bright = meanValue.coerceIn(0.0, 255.0) / 255.0
        return (neutral * 0.65 + bright * 0.35).toFloat().coerceIn(0f, 1f)
    }

    fun isCueBall(score: Float, meanValue: Double): Boolean =
        score.isFinite() && meanValue.isFinite() && score >= 0.74f && meanValue >= 125.0
}

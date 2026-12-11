package com.poolguide

/** Plain-white cue-ball classifier using whole-ball HSV and filled-centre contrast. */
object CueBallClassifier {
    fun whiteScore(meanSaturation: Double, meanValue: Double): Float {
        if (!meanSaturation.isFinite() || !meanValue.isFinite()) return 0f
        val neutral = (1.0 - meanSaturation.coerceIn(0.0, 255.0) / 255.0)
        val bright = meanValue.coerceIn(0.0, 255.0) / 255.0
        return (neutral * 0.65 + bright * 0.35).toFloat().coerceIn(0f, 1f)
    }

    /** fillContrast compares the ball's interior with the surrounding table.
     * The default preserves callers/tests that only have whole-ball HSV evidence. */
    fun isCueBall(score: Float, meanValue: Double, fillContrast: Double = Double.POSITIVE_INFINITY): Boolean =
        score.isFinite() && meanValue.isFinite() && !fillContrast.isNaN() &&
            score >= 0.74f && meanValue >= 125.0 && fillContrast >= 10.0
}

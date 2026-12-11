package com.poolguide

/**
 * Conservative screen-space rejection of obvious top/bottom HUD regions.
 * This is not a table detector: actual rail/bed localization is still required.
 */
object CandidateScreenGate {
    fun isInsideGameplayBand(x: Float, y: Float): Boolean {
        if (!x.isFinite() || !y.isFinite()) return false
        return x in 0.03f..0.97f && y in 0.14f..0.90f
    }
}

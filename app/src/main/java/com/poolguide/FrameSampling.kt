package com.poolguide

/** Chooses a bounded sampling grid so the longest captured dimension never exceeds the target. */
object FrameSampling {
    fun step(width: Int, height: Int, targetMaxDimension: Int = 540): Int {
        require(width > 0 && height > 0 && targetMaxDimension >= 1)
        val longest = maxOf(width, height)
        // Integer ceiling division: floor division here accidentally sampled 800
        // columns from a 1600px frame instead of the intended ~534.
        return maxOf(2, (longest + targetMaxDimension - 1) / targetMaxDimension)
    }
}

package com.poolguide

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Experimental low-resolution cue-shaft line proposal.
 *
 * The caller supplies a sampled mask of likely shaft-coloured pixels. This returns
 * a geometric proposal only; table graphics, aim guides and reflections can look
 * similar, so callers must not treat it as a confirmed cue direction.
 */
class CueShaftDetector(
    private val directions: Int = 120,
    private val minRun: Int = 4,
    private val maxRun: Int = 150
) {
    data class Proposal(
        val buttGridX: Float,
        val buttGridY: Float,
        val outwardX: Float,
        val outwardY: Float,
        val confidence: Float
    )

    init {
        require(directions >= 12)
        require(minRun >= 2 && maxRun > minRun)
    }

    /**
     * Finds the strongest narrow, mostly-contiguous shaft-colour trace extending
     * outward from a detected ball centre. Coordinates are in sampled-grid units.
     */
    fun detect(
        shaftPixels: BooleanArray,
        gridWidth: Int,
        gridHeight: Int,
        ballGridX: Float,
        ballGridY: Float
    ): Proposal? {
        if (gridWidth <= 0 || gridHeight <= 0 ||
            shaftPixels.size != gridWidth * gridHeight) return null

        var best: Proposal? = null
        for (i in 0 until directions) {
            val angle = (2.0 * Math.PI * i / directions)
            val dx = cos(angle).toFloat()
            val dy = sin(angle).toFloat()
            var hits = 0
            var longestRun = 0
            var currentRun = 0
            var firstHit = -1
            var lastHit = -1

            for (distance in minRun..maxRun) {
                val cx = (ballGridX + dx * distance).toInt()
                val cy = (ballGridY + dy * distance).toInt()
                if (cx !in 1 until gridWidth - 1 || cy !in 1 until gridHeight - 1) break

                // A thin 3-pixel cross-section tolerates sampling aliasing without
                // accepting a broad patch of unrelated colour as a cue shaft.
                var localHit = false
                for (offset in -1..1) {
                    val px = (cx - dy * offset).toInt().coerceIn(0, gridWidth - 1)
                    val py = (cy + dx * offset).toInt().coerceIn(0, gridHeight - 1)
                    if (shaftPixels[py * gridWidth + px]) localHit = true
                }
                if (localHit) {
                    hits++
                    currentRun++
                    if (firstHit < 0) firstHit = distance
                    lastHit = distance
                    longestRun = max(longestRun, currentRun)
                } else {
                    currentRun = 0
                }
            }

            val span = if (firstHit < 0) 0 else lastHit - firstHit + 1
            val continuity = if (span == 0) 0f else hits.toFloat() / span
            val runScore = longestRun.toFloat() / (maxRun - minRun + 1)
            val densityScore = hits.toFloat() / (maxRun - minRun + 1)
            val confidence = (continuity * 0.55f + runScore * 0.30f + densityScore * 0.15f)
                .coerceIn(0f, 1f)

            if (longestRun >= 4 && hits >= 6 && (best == null || confidence > best.confidence)) {
                val buttDistance = ((firstHit + lastHit) / 2f).coerceAtLeast(minRun.toFloat())
                best = Proposal(
                    ballGridX + dx * buttDistance,
                    ballGridY + dy * buttDistance,
                    dx,
                    dy,
                    confidence
                )
            }
        }
        return best?.takeIf { it.confidence >= 0.38f }
    }
}

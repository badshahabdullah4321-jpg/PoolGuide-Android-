package com.poolguide

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Appearance-aware global association with a simple per-ball motion prediction. */
class BallTemporalTracker(
    private val maxMissedFrames: Int = 2,
    private val newFrameWeight: Float = 0.68f
) {
    private data class Track(
        var ball: OpenCvTableVision.Ball,
        var velocityX: Float = 0f,
        var velocityY: Float = 0f,
        var missed: Int = 0
    )
    private val tracks = ArrayList<Track>()

    fun update(detections: List<OpenCvTableVision.Ball>, frameWidth: Int, frameHeight: Int): List<OpenCvTableVision.Ball> {
        if (frameWidth <= 0 || frameHeight <= 0) return detections
        if (tracks.isEmpty()) {
            detections.forEach { tracks.add(Track(it)) }
            return detections
        }
        if (detections.isEmpty()) {
            tracks.forEach { it.missed++ }
            tracks.removeAll { it.missed > maxMissedFrames }
            return emptyList()
        }

        val trackCount = tracks.size
        val detectionCount = detections.size
        val size = max(trackCount, detectionCount)
        val unmatchedCost = 10_000.0
        val invalidCost = 1_000_000.0
        val costs = Array(size) { DoubleArray(size) { unmatchedCost } }

        for (ti in 0 until trackCount) {
            val track = tracks[ti]
            val previous = track.ball
            val predictedX = previous.center.x + track.velocityX
            val predictedY = previous.center.y + track.velocityY
            for (di in 0 until detectionCount) {
                val current = detections[di]
                val dx = (current.center.x - predictedX) * frameWidth
                val dy = (current.center.y - predictedY) * frameHeight
                val distance = hypot(dx.toDouble(), dy.toDouble())
                val gate = max(18.0, max(current.radius, previous.radius) * frameWidth * 8.0)
                if (distance > gate) {
                    costs[ti][di] = invalidCost
                    continue
                }
                val huePenalty = if (current.saturation > 45.0 && previous.saturation > 45.0) {
                    hueDistance(current.hue, previous.hue) * 0.40
                } else 0.0
                val saturationPenalty = abs(current.saturation - previous.saturation) * 0.025
                val brightnessPenalty = abs(current.brightness - previous.brightness) * 0.025
                val whitePenalty = abs(current.whiteScore - previous.whiteScore) * 18.0
                costs[ti][di] = distance + huePenalty + saturationPenalty + brightnessPenalty + whitePenalty
            }
        }

        val assignment = hungarian(costs)
        val matchedTracks = BooleanArray(trackCount)
        val matchedDetections = BooleanArray(detectionCount)
        val output = arrayOfNulls<OpenCvTableVision.Ball>(detectionCount)
        for (ti in 0 until trackCount) {
            val di = assignment[ti]
            if (di !in 0 until detectionCount || costs[ti][di] >= unmatchedCost) continue
            matchedTracks[ti] = true
            matchedDetections[di] = true
            val current = detections[di]
            val track = tracks[ti]
            val old = track.ball
            val measuredDx = current.center.x - old.center.x
            val measuredDy = current.center.y - old.center.y
            track.velocityX = (track.velocityX * 0.35f + measuredDx * 0.65f).coerceIn(-0.25f, 0.25f)
            track.velocityY = (track.velocityY * 0.35f + measuredDy * 0.65f).coerceIn(-0.25f, 0.25f)
            val a = newFrameWeight.coerceIn(0.1f, 1f)
            val smoothed = current.copy(
                center = OpenCvTableVision.P(
                    old.center.x * (1f - a) + current.center.x * a,
                    old.center.y * (1f - a) + current.center.y * a
                ),
                radius = old.radius * (1f - a) + current.radius * a
            )
            track.ball = smoothed
            track.missed = 0
            output[di] = smoothed
        }

        for (ti in 0 until trackCount) if (!matchedTracks[ti]) tracks[ti].missed++
        tracks.removeAll { it.missed > maxMissedFrames }
        for (di in 0 until detectionCount) {
            if (matchedDetections[di]) continue
            val fresh = detections[di]
            tracks.add(Track(fresh))
            output[di] = fresh
        }
        return output.mapNotNull { it }
    }

    fun reset() = tracks.clear()

    private fun hueDistance(a: Double, b: Double): Double {
        val raw = abs(a - b) % 180.0
        return min(raw, 180.0 - raw)
    }

    /** Square Hungarian assignment; dummy rows/columns represent unmatched objects. */
    private fun hungarian(cost: Array<DoubleArray>): IntArray {
        val n = cost.size
        val u = DoubleArray(n + 1)
        val v = DoubleArray(n + 1)
        val p = IntArray(n + 1)
        val way = IntArray(n + 1)
        for (i in 1..n) {
            p[0] = i
            var j0 = 0
            val minv = DoubleArray(n + 1) { Double.POSITIVE_INFINITY }
            val used = BooleanArray(n + 1)
            do {
                used[j0] = true
                val i0 = p[j0]
                var delta = Double.POSITIVE_INFINITY
                var j1 = 0
                for (j in 1..n) {
                    if (used[j]) continue
                    val cur = cost[i0 - 1][j - 1] - u[i0] - v[j]
                    if (cur < minv[j]) {
                        minv[j] = cur
                        way[j] = j0
                    }
                    if (minv[j] < delta) {
                        delta = minv[j]
                        j1 = j
                    }
                }
                for (j in 0..n) {
                    if (used[j]) {
                        u[p[j]] += delta
                        v[j] -= delta
                    } else minv[j] -= delta
                }
                j0 = j1
            } while (p[j0] != 0)
            do {
                val j1 = way[j0]
                p[j0] = p[j1]
                j0 = j1
            } while (j0 != 0)
        }
        val result = IntArray(n) { -1 }
        for (j in 1..n) if (p[j] != 0) result[p[j] - 1] = j - 1
        return result
    }
}

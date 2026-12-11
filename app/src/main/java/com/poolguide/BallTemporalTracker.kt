package com.poolguide

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/** Lightweight frame-to-frame association and smoothing for detected pool balls. */
class BallTemporalTracker(
    private val maxMissedFrames: Int = 2,
    private val newFrameWeight: Float = 0.68f
) {
    private data class Track(var ball: OpenCvTableVision.Ball, var missed: Int = 0)
    private data class Match(val detection: Int, val track: Int, val cost: Double)
    private val tracks = ArrayList<Track>()

    fun update(detections: List<OpenCvTableVision.Ball>, frameWidth: Int, frameHeight: Int): List<OpenCvTableVision.Ball> {
        if (frameWidth <= 0 || frameHeight <= 0) return detections
        val output = arrayOfNulls<OpenCvTableVision.Ball>(detections.size)
        val matches = ArrayList<Match>()
        for (di in detections.indices) {
            val current = detections[di]
            for (ti in tracks.indices) {
                val previous = tracks[ti].ball
                val dx = (current.center.x - previous.center.x) * frameWidth
                val dy = (current.center.y - previous.center.y) * frameHeight
                val distance = hypot(dx.toDouble(), dy.toDouble())
                val gate = max(14.0, max(current.radius, previous.radius) * frameWidth * 5.0)
                if (distance > gate) continue
                val appearance = abs(current.brightness - previous.brightness) * 0.025 +
                    abs(current.whiteScore - previous.whiteScore) * 18.0
                matches.add(Match(di, ti, distance + appearance))
            }
        }
        val usedDetections = HashSet<Int>()
        val usedTracks = HashSet<Int>()
        for (match in matches.sortedBy { it.cost }) {
            if (match.detection in usedDetections || match.track in usedTracks) continue
            usedDetections.add(match.detection)
            usedTracks.add(match.track)
            val current = detections[match.detection]
            val track = tracks[match.track]
            val old = track.ball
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
            output[match.detection] = smoothed
        }
        for (ti in tracks.indices) if (ti !in usedTracks) tracks[ti].missed++
        tracks.removeAll { it.missed > maxMissedFrames }
        for (di in detections.indices) {
            if (di in usedDetections) continue
            val fresh = detections[di]
            tracks.add(Track(fresh))
            output[di] = fresh
        }
        return output.mapNotNull { it }
    }

    fun reset() = tracks.clear()
}

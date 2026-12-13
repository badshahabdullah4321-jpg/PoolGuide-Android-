package com.poolguide.app.tracking

import android.graphics.PointF
import com.poolguide.app.model.CueDetection
import com.poolguide.app.model.DetectedBall
import kotlin.math.hypot

/**
 * Temporal stabilizer for ball positions and cue aim direction.
 * Prevents jittery aim lines on mid-range screens while adapting immediately
 * when the player swings the cue stick rapidly.
 */
class KalmanBallTracker {

    private var smoothedBalls = mutableListOf<DetectedBall>()
    private var smoothedAimDir: PointF? = null

    fun update(
        rawBalls: List<DetectedBall>,
        rawCue: CueDetection?
    ): Pair<List<DetectedBall>, CueDetection?> {
        val updated = mutableListOf<DetectedBall>()
        for (ball in rawBalls) {
            val prev = smoothedBalls.minByOrNull {
                hypot(it.tablePos.x - ball.tablePos.x, it.tablePos.y - ball.tablePos.y)
            }
            if (prev != null && hypot(prev.tablePos.x - ball.tablePos.x, prev.tablePos.y - ball.tablePos.y) < 0.025f) {
                val alpha = 0.65f
                updated.add(
                    ball.copy(
                        screenPos = PointF(
                            prev.screenPos.x * (1 - alpha) + ball.screenPos.x * alpha,
                            prev.screenPos.y * (1 - alpha) + ball.screenPos.y * alpha
                        ),
                        tablePos = PointF(
                            prev.tablePos.x * (1 - alpha) + ball.tablePos.x * alpha,
                            prev.tablePos.y * (1 - alpha) + ball.tablePos.y * alpha
                        )
                    )
                )
            } else {
                updated.add(ball)
            }
        }
        smoothedBalls = updated

        val finalCue = if (rawCue != null) {
            val prevDir = smoothedAimDir
            if (prevDir == null) {
                smoothedAimDir = rawCue.aimDirTable
                rawCue
            } else {
                val dot = (prevDir.x * rawCue.aimDirTable.x + prevDir.y * rawCue.aimDirTable.y).coerceIn(-1f, 1f)
                val alpha = if (dot < 0.985f) 0.85f else 0.35f
                val nx = prevDir.x * (1 - alpha) + rawCue.aimDirTable.x * alpha
                val ny = prevDir.y * (1 - alpha) + rawCue.aimDirTable.y * alpha
                val len = hypot(nx, ny).coerceAtLeast(1e-5f)
                val unit = PointF(nx / len, ny / len)
                smoothedAimDir = unit
                rawCue.copy(aimDirTable = unit)
            }
        } else {
            smoothedAimDir = null
            null
        }

        return smoothedBalls to finalCue
    }
}
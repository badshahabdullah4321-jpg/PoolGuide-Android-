package com.poolguide.app.engine

import android.graphics.Bitmap
import com.poolguide.app.model.AimGuidance
import com.poolguide.app.model.FrameOverlayState
import com.poolguide.app.model.TableState
import com.poolguide.app.overlay.AimOverlayView

class AimController(
    private val overlayView: AimOverlayView,
    private val frameDetector: FrameDetector = FrameDetector(),
    private val engine: PoolVisionAndTrajectoryEngine = PoolVisionAndTrajectoryEngine(),
    private val maxBounces: Int = 2
) {

    fun processFrame(bitmap: Bitmap) {
        val detection = frameDetector.detect(bitmap)
        val isConfirmed = engine.updateTableCorners(detection.tableCorners)
        if (!isConfirmed) {
            overlayView.updateState(FrameOverlayState(TableState.SEARCHING, "Searching", null))
            return
        }

        val cueBall = detection.balls.firstOrNull { it.type == BallType.CUE }
        val targetBall = cueBall?.let { selectBestTargetBall(it, detection.balls) }
        val computed = if (cueBall != null && targetBall != null) {
            engine.computeShotTrajectory(cueBall, targetBall, maxBounces)
        } else null

        val guidance = computed?.let {
            AimGuidance(
                cueStartScreen = it.cuePointsScreen.firstOrNull() ?: cueBall!!.screenCenter,
                impactPointScreen = it.impactPointScreen,
                cuePathScreen = it.cuePointsScreen,
                targetPathScreen = it.targetPointsScreen,
                pocketLikely = it.pocketLikely
            )
        }

        overlayView.updateState(FrameOverlayState(
            tableState = TableState.CONFIRMED,
            statusText = if (guidance != null) "Aim guide active" else "Table found - searching balls",
            guidance = guidance
        ))
    }

    fun clearGuidance() {
        overlayView.updateState(FrameOverlayState(TableState.CONFIRMED, "Capture stopped", null))
    }

    private fun selectBestTargetBall(cueBall: DetectedBall, balls: List<DetectedBall>): DetectedBall? {
        var bestBall: DetectedBall? = null
        var bestScore = Float.NEGATIVE_INFINITY
        for (candidate in balls.filter { it.id != cueBall.id }) {
            val trajectory = engine.computeShotTrajectory(cueBall, candidate, maxBounces) ?: continue
            val score = trajectory.alignmentScore + if (trajectory.pocketLikely) 50f else 0f
            if (score > bestScore) {
                bestScore = score
                bestBall = candidate
            }
        }
        return bestBall
    }
}

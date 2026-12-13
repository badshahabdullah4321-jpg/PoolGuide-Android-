package com.poolguide.app.engine

import android.graphics.PointF
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class BallType { CUE, SOLID, STRIPED }

data class DetectedBall(
    val id: Int,
    val type: BallType,
    val screenCenter: PointF,
    val screenRadius: Float,
    val tableX: Float,
    val tableY: Float
)

data class ComputedTrajectory(
    val cuePointsScreen: List<PointF>,
    val targetPointsScreen: List<PointF>,
    val impactPointScreen: PointF,
    val pocketLikely: Boolean,
    val alignmentScore: Float
)

/** Normalized-table trajectory engine with bilinear projection to screen coordinates. */
class PoolVisionAndTrajectoryEngine {

    private var confirmedCorners: List<PointF> = emptyList()
    private var stabilityCounter = 0
    private val requiredStability = 4

    private val normalizedPockets = listOf(
        PointF(0.02f, 0.03f), PointF(0.50f, 0.02f), PointF(0.98f, 0.03f),
        PointF(0.02f, 0.97f), PointF(0.50f, 0.98f), PointF(0.98f, 0.97f)
    )

    fun updateTableCorners(candidateCorners: List<PointF>?): Boolean {
        if (candidateCorners == null || candidateCorners.size != 4) {
            stabilityCounter = max(0, stabilityCounter - 1)
            return stabilityCounter >= requiredStability
        }
        confirmedCorners = if (confirmedCorners.size == 4) {
            smoothCorners(confirmedCorners, candidateCorners, 0.35f)
        } else {
            candidateCorners.map { PointF(it.x, it.y) }
        }
        stabilityCounter = min(requiredStability, stabilityCounter + 1)
        return stabilityCounter >= requiredStability
    }

    fun getConfirmedCorners(): List<PointF> = confirmedCorners.map { PointF(it.x, it.y) }

    fun computeShotTrajectory(
        cueBall: DetectedBall,
        targetBall: DetectedBall,
        maxBounces: Int = 2
    ): ComputedTrajectory? {
        if (confirmedCorners.size != 4) return null

        val dx = targetBall.tableX - cueBall.tableX
        val dy = targetBall.tableY - cueBall.tableY
        val dist = hypot(dx, dy)
        if (dist < 0.002f) return null

        val dirX = dx / dist
        val dirY = dy / dist
        val contactGapNorm = 0.044f
        val impactX = (targetBall.tableX - dirX * contactGapNorm).coerceIn(0.025f, 0.975f)
        val impactY = (targetBall.tableY - dirY * contactGapNorm).coerceIn(0.035f, 0.965f)

        val cueTablePts = mutableListOf(
            PointF(cueBall.tableX, cueBall.tableY),
            PointF(impactX, impactY)
        )

        val deflectAngleRad = 0.24f
        val cosA = cos(deflectAngleRad)
        val sinA = sin(deflectAngleRad)
        val defDirX = dirX * cosA - dirY * sinA
        val defDirY = dirX * sinA + dirY * cosA
        val defBouncePts = traceRailBounces(impactX, impactY, defDirX, defDirY, 1)
        if (defBouncePts.size >= 2) cueTablePts.add(defBouncePts[1])

        val targetTablePts = traceRailBounces(
            targetBall.tableX, targetBall.tableY, dirX, dirY, maxBounces
        )
        val minPocketDist = minDistanceToPocket(targetTablePts)
        val pocketLikely = minPocketDist <= 0.075f
        val alignmentScore = (1f - (minPocketDist / 0.5f).coerceIn(0f, 1f)) * 100f - dist * 10f

        return ComputedTrajectory(
            cuePointsScreen = cueTablePts.map { tableToScreen(it.x, it.y) },
            targetPointsScreen = targetTablePts.map { tableToScreen(it.x, it.y) },
            impactPointScreen = tableToScreen(impactX, impactY),
            pocketLikely = pocketLikely,
            alignmentScore = alignmentScore
        )
    }

    private fun traceRailBounces(
        startX: Float, startY: Float, dirX: Float, dirY: Float, bounces: Int
    ): List<PointF> {
        val pts = mutableListOf(PointF(startX, startY))
        var x = startX
        var y = startY
        var vx = dirX
        var vy = dirY
        val minX = 0.02f
        val maxX = 0.98f
        val minY = 0.03f
        val maxY = 0.97f

        repeat(max(1, bounces)) {
            var bestT = Float.POSITIVE_INFINITY
            var hitVertical = false
            var hitHorizontal = false

            if (vx < -1e-5f) {
                val t = (minX - x) / vx
                if (t > 1e-4f && t < bestT) { bestT = t; hitVertical = true; hitHorizontal = false }
            } else if (vx > 1e-5f) {
                val t = (maxX - x) / vx
                if (t > 1e-4f && t < bestT) { bestT = t; hitVertical = true; hitHorizontal = false }
            }

            if (vy < -1e-5f) {
                val t = (minY - y) / vy
                if (t > 1e-4f && t < bestT) { bestT = t; hitVertical = false; hitHorizontal = true }
            } else if (vy > 1e-5f) {
                val t = (maxY - y) / vy
                if (t > 1e-4f && t < bestT) { bestT = t; hitVertical = false; hitHorizontal = true }
            }

            if (!bestT.isFinite()) return@repeat
            val hitX = (x + vx * bestT).coerceIn(minX, maxX)
            val hitY = (y + vy * bestT).coerceIn(minY, maxY)
            pts.add(PointF(hitX, hitY))
            x = hitX
            y = hitY
            if (hitVertical) vx = -vx
            if (hitHorizontal) vy = -vy
        }
        return pts
    }

    private fun minDistanceToPocket(points: List<PointF>): Float {
        var best = Float.POSITIVE_INFINITY
        for (pt in points) for (pocket in normalizedPockets) {
            best = min(best, hypot(pt.x - pocket.x, pt.y - pocket.y))
        }
        return best
    }

    private fun smoothCorners(old: List<PointF>, new: List<PointF>, alpha: Float) =
        List(4) { i ->
            PointF(
                old[i].x + (new[i].x - old[i].x) * alpha,
                old[i].y + (new[i].y - old[i].y) * alpha
            )
        }

    /** Corner order: TL, TR, BR, BL. */
    fun tableToScreen(u: Float, v: Float): PointF {
        check(confirmedCorners.size == 4) { "Table corners are not confirmed" }
        val tl = confirmedCorners[0]
        val tr = confirmedCorners[1]
        val br = confirmedCorners[2]
        val bl = confirmedCorners[3]
        val topX = tl.x + (tr.x - tl.x) * u
        val topY = tl.y + (tr.y - tl.y) * u
        val botX = bl.x + (br.x - bl.x) * u
        val botY = bl.y + (br.y - bl.y) * u
        return PointF(topX + (botX - topX) * v, topY + (botY - topY) * v)
    }
}

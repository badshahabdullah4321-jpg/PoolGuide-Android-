package com.poolguide.app.physics

import android.graphics.PointF
import com.poolguide.app.model.*
import com.poolguide.app.vision.TableGeometryDetector
import kotlin.math.*

/**
 * 2D Planar Billiards Physics Engine (computed in normalized table space [0..1, 0..1]):
 * - Ray-sphere exact intersection for cue ball -> object ball
 * - Equal-mass elastic collision normal & tangent separation
 * - Cushion reflection for object ball & cue ball
 * - Pocket capture cone evaluation across all 6 pockets
 */
class BilliardsPhysicsEngine {

    private val pocketCaptureRadius = 0.055f

    private val tablePockets = listOf(
        PointF(0f, 0f),
        PointF(0.5f, 0f),
        PointF(1f, 0f),
        PointF(0f, 1f),
        PointF(0.5f, 1f),
        PointF(1f, 1f)
    )

    fun calculateShot(
        table: TableDetectionResult,
        balls: List<DetectedBall>,
        cue: CueDetection?
    ): ShotGuidance? {
        if (table.state != TableState.CONFIRMED || table.tableToScreenHomography == null || cue == null) {
            return null
        }

        val hInv = table.tableToScreenHomography
        val cueBall = balls.firstOrNull { it.kind == BallKind.CUE_WHITE } ?: return null

        val aspectScaleX = 2.0f
        val rMetric = 0.048f

        fun toNorm(m: PointF) = PointF(m.x / aspectScaleX, m.y)
        fun toScreen(m: PointF) = TableGeometryDetector.projectPoint(hInv, toNorm(m))

        val p1 = PointF(cueBall.tablePos.x * aspectScaleX, cueBall.tablePos.y)
        val rawDir = PointF(cue.aimDirTable.x * aspectScaleX, cue.aimDirTable.y)
        val dLen = hypot(rawDir.x, rawDir.y).coerceAtLeast(1e-5f)
        val dHat = PointF(rawDir.x / dLen, rawDir.y / dLen)

        var bestT = Float.MAX_VALUE
        var hitBallMetric: PointF? = null

        for (b in balls) {
            if (b.kind == BallKind.CUE_WHITE) continue
            val p2 = PointF(b.tablePos.x * aspectScaleX, b.tablePos.y)
            val wx = p2.x - p1.x
            val wy = p2.y - p1.y
            val proj = wx * dHat.x + wy * dHat.y
            if (proj <= 0f) continue

            val cross = abs(wx * dHat.y - wy * dHat.x)
            val minSep = 2f * rMetric
            if (cross < minSep) {
                val tHit = proj - sqrt((minSep * minSep - cross * cross).coerceAtLeast(0f))
                if (tHit > 0f && tHit < bestT) {
                    bestT = tHit
                    hitBallMetric = p2
                }
            }
        }

        if (hitBallMetric == null) {
            val firstWall = intersectCushion(p1, dHat, rMetric, 2.0f, 1.0f) ?: return null
            val bounceWall = intersectCushion(firstWall.first, firstWall.second, rMetric, 2.0f, 1.0f)
            return ShotGuidance(
                cueStartScreen = toScreen(p1),
                impactPointScreen = toScreen(firstWall.first),
                cueDeflectEndScreen = bounceWall?.let { toScreen(it.first) },
                targetBallStartScreen = null,
                targetTrajectoryScreen = emptyList(),
                pocketLikely = false,
                aimUncertaintyDeg = 1.8f
            )
        }

        val ghostCueMetric = PointF(p1.x + dHat.x * bestT, p1.y + dHat.y * bestT)
        val nx = hitBallMetric.x - ghostCueMetric.x
        val ny = hitBallMetric.y - ghostCueMetric.y
        val nLen = hypot(nx, ny).coerceAtLeast(1e-5f)
        val nHat = PointF(nx / nLen, ny / nLen)

        val tHat1 = PointF(-nHat.y, nHat.x)
        val tHat2 = PointF(nHat.y, -nHat.x)
        val cueTangent = if (tHat1.x * dHat.x + tHat1.y * dHat.y >= 0f) tHat1 else tHat2
        val cueDeflectEnd = PointF(
            ghostCueMetric.x + cueTangent.x * 0.35f,
            ghostCueMetric.y + cueTangent.y * 0.35f
        )

        val targetPathScreen = mutableListOf(toScreen(hitBallMetric))
        var pocketLikely = isRayEnteringPocket(hitBallMetric, nHat, aspectScaleX)

        val wallHit = intersectCushion(hitBallMetric, nHat, rMetric, 2.0f, 1.0f)
        if (wallHit != null) {
            targetPathScreen.add(toScreen(wallHit.first))
            if (!pocketLikely) {
                val reboundEnd = PointF(
                    wallHit.first.x + wallHit.second.x * 0.45f,
                    wallHit.first.y + wallHit.second.y * 0.45f
                )
                targetPathScreen.add(toScreen(reboundEnd))
                pocketLikely = isRayEnteringPocket(wallHit.first, wallHit.second, aspectScaleX)
            }
        }

        return ShotGuidance(
            cueStartScreen = toScreen(p1),
            impactPointScreen = toScreen(ghostCueMetric),
            cueDeflectEndScreen = toScreen(cueDeflectEnd),
            targetBallStartScreen = toScreen(hitBallMetric),
            targetTrajectoryScreen = targetPathScreen,
            pocketLikely = pocketLikely,
            aimUncertaintyDeg = 1.6f
        )
    }

    private fun intersectCushion(
        origin: PointF,
        dir: PointF,
        r: Float,
        maxX: Float,
        maxY: Float
    ): Pair<PointF, PointF>? {
        var bestT = Float.MAX_VALUE
        var normal = PointF(0f, 0f)

        if (dir.x > 1e-5f) {
            val t = (maxX - r - origin.x) / dir.x
            if (t > 1e-4f && t < bestT) { bestT = t; normal = PointF(-1f, 0f) }
        } else if (dir.x < -1e-5f) {
            val t = (r - origin.x) / dir.x
            if (t > 1e-4f && t < bestT) { bestT = t; normal = PointF(1f, 0f) }
        }

        if (dir.y > 1e-5f) {
            val t = (maxY - r - origin.y) / dir.y
            if (t > 1e-4f && t < bestT) { bestT = t; normal = PointF(0f, -1f) }
        } else if (dir.y < -1e-5f) {
            val t = (r - origin.y) / dir.y
            if (t > 1e-4f && t < bestT) { bestT = t; normal = PointF(0f, 1f) }
        }

        if (bestT == Float.MAX_VALUE) return null
        val hitPt = PointF(origin.x + dir.x * bestT, origin.y + dir.y * bestT)
        val dot = dir.x * normal.x + dir.y * normal.y
        val refl = PointF(dir.x - 2f * dot * normal.x, dir.y - 2f * dot * normal.y)
        return hitPt to refl
    }

    private fun isRayEnteringPocket(originMetric: PointF, dirMetric: PointF, aspectScaleX: Float): Boolean {
        for (pNorm in tablePockets) {
            val px = pNorm.x * aspectScaleX
            val py = pNorm.y
            val wx = px - originMetric.x
            val wy = py - originMetric.y
            val proj = wx * dirMetric.x + wy * dirMetric.y
            if (proj <= 0f) continue
            val perp = abs(wx * dirMetric.y - wy * dirMetric.x)
            if (perp <= pocketCaptureRadius * 1.45f) return true
        }
        return false
    }
}
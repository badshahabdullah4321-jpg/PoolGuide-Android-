package com.poolguide.app.engine

import android.graphics.PointF
import android.os.SystemClock
import com.poolguide.app.model.AimGuidance
import com.poolguide.app.model.BallKind
import com.poolguide.app.model.FrameOverlayState
import com.poolguide.app.model.TableState
import kotlin.math.acos
import kotlin.math.hypot

class AimController(
    private val detector: FrameDetector = FrameDetector(),
    private val geometry: PoolVisionAndTrajectoryEngine = PoolVisionAndTrajectoryEngine()
) {
    private var lastGuidance: FrameOverlayState? = null
    private var lastGuidanceAtMs = 0L

    fun process(bitmap: android.graphics.Bitmap, nowMs: Long = SystemClock.elapsedRealtime()): FrameOverlayState {
        val detection = detector.detect(bitmap, nowMs)
        val quad = geometry.updateCorners(detection.quad, nowMs)
            ?: return holdLast(nowMs, "Finding table…")
        val cue = detection.balls.filter { it.kind == BallKind.CUE }.maxByOrNull { it.confidence }
            ?: return holdLast(nowMs, "Locking cue ball…")
        val cueN = detector.screenToNormalizedTable(cue.center, quad)
            ?: return holdLast(nowMs, "Stabilizing cue lock…")
        val candidates = detection.balls.filter { it.kind != BallKind.CUE && it.confidence >= .18f }
        if (candidates.isEmpty()) return holdLast(nowMs, "Waiting for target balls")

        data class Shot(
            val ball: com.poolguide.app.model.DetectedBall,
            val center: PointF,
            val pocket: PointF,
            val ghost: PointF,
            val score: Float,
            val cutAngle: Float
        )

        val ballDiameterN = ((cue.radius * 2f) / ((distance(quad.tl, quad.tr) + distance(quad.bl, quad.br)) * .5f))
            .coerceIn(.022f, .060f)
        val shots = ArrayList<Shot>()
        for (ball in candidates) {
            val target = detector.screenToNormalizedTable(ball.center, quad) ?: continue
            for (pocket in geometry.pockets) {
                val px0 = pocket.x - target.x; val py0 = pocket.y - target.y
                val pocketDistance = hypot(px0, py0).coerceAtLeast(.001f)
                val px = px0 / pocketDistance; val py = py0 / pocketDistance
                val ghost = PointF(target.x - px * ballDiameterN, target.y - py * ballDiameterN)
                if (ghost.x !in .01f.. .99f || ghost.y !in .01f.. .99f) continue
                val cueDx = ghost.x - cueN.x; val cueDy = ghost.y - cueN.y
                val cueDistance = hypot(cueDx, cueDy).coerceAtLeast(.001f)
                val ux = cueDx / cueDistance; val uy = cueDy / cueDistance
                val cutAngle = acos((ux * px + uy * py).coerceIn(-1f, 1f))
                if (cutAngle > Math.toRadians(75.0).toFloat()) continue
                if (isBlocked(cueN, ghost, candidates.filter { it !== ball }, quad, ballDiameterN * .82f)) continue
                if (isBlocked(target, pocket, candidates.filter { it !== ball }, quad, ballDiameterN * .70f)) continue
                // Lower is better: prefer clear, thinner-cut, shorter routes with fewer banks.
                val score = cueDistance + cutAngle * .24f + pocketDistance * .11f
                shots.add(Shot(ball, target, pocket, ghost, score, cutAngle))
            }
        }
        val best = shots.minByOrNull { it.score } ?: return holdLast(nowMs, "No clear shot")
        val cueDx = best.ghost.x - cueN.x; val cueDy = best.ghost.y - cueN.y
        val cueLength = hypot(cueDx, cueDy).coerceAtLeast(.001f)
        val cueDirection = PointF(cueDx / cueLength, cueDy / cueLength)
        val objectDx = best.pocket.x - best.center.x; val objectDy = best.pocket.y - best.center.y
        val objectLength = hypot(objectDx, objectDy).coerceAtLeast(.001f)
        val objectDirection = PointF(objectDx / objectLength, objectDy / objectLength)

        // Equal-mass collision: target follows the line of centres; cue retains a
        // tangential component. Display this as a short white deflection guide.
        val normal = cueDirection.x * objectDirection.x + cueDirection.y * objectDirection.y
        val tangentX = cueDirection.x - normal * objectDirection.x
        val tangentY = cueDirection.y - normal * objectDirection.y
        val tangentLength = hypot(tangentX, tangentY)
        val impactScreen = geometry.tableToScreen(best.ghost, quad)
        // Show the tangent on both sides of the contact point. The middle point
        // is the ghost-ball impact location, so the white geometry remains anchored
        // even when the target path is a thin cut.
        val deflection = if (tangentLength > .08f) {
            val tx = tangentX / tangentLength * .035f
            val ty = tangentY / tangentLength * .035f
            val before = PointF((best.ghost.x - tx).coerceIn(.01f, .99f), (best.ghost.y - ty).coerceIn(.01f, .99f))
            val after = PointF((best.ghost.x + tx).coerceIn(.01f, .99f), (best.ghost.y + ty).coerceIn(.01f, .99f))
            listOf(geometry.tableToScreen(before, quad), impactScreen, geometry.tableToScreen(after, quad))
        } else emptyList()

        fun toScreen(points: List<PointF>) = points.map { geometry.tableToScreen(it, quad) }
        val objectPath = geometry.reflectPath(best.center, best.pocket, 2, 0)
        val primary = if (objectPath.isNotEmpty()) listOf(best.ghost) + objectPath.drop(1) else emptyList()
        val oneBankPath = geometry.reflectPath(best.center, best.pocket, 2, 1).takeIf { it.size > 2 }.orEmpty()
        val twoBankPath = geometry.reflectPath(best.center, best.pocket, 2, 2).takeIf { it.size > 2 }.orEmpty()
        val oneBank = if (oneBankPath.isNotEmpty()) listOf(best.ghost) + oneBankPath.drop(1) else emptyList()
        val twoBank = if (twoBankPath.isNotEmpty()) listOf(best.ghost) + twoBankPath.drop(1) else emptyList()
        val cuePath = listOf(cueN, best.ghost) + if (tangentLength > .08f) geometry.traceRailBounces(
            best.ghost, PointF(tangentX / tangentLength, tangentY / tangentLength), 2
        ) else emptyList()
        val guidance = AimGuidance(
            cueStartScreen = cue.center,
            targetCenterScreen = best.ball.center,
            impactPointScreen = impactScreen,
            cueLineScreen = listOf(cue.center, impactScreen),
            cueBounceScreen = toScreen(cuePath),
            targetPathScreen = toScreen(primary),
            altTargetPathScreen = toScreen(oneBank),
            orangeTargetPathScreen = toScreen(twoBank),
            deflectionLineScreen = deflection,
            pocketLikely = best.cutAngle < .42f
        )
        val priorGuidance = lastGuidance?.guidance.takeIf { nowMs - lastGuidanceAtMs <= 550L }
        val stableGuidance = if (priorGuidance != null) smoothGuidance(priorGuidance, guidance, .30f) else guidance
        return FrameOverlayState(TableState.CONFIRMED, "Aim guide active", stableGuidance, best.ball.center).also {
            lastGuidance = it
            lastGuidanceAtMs = nowMs
        }
    }

    /** Smooth all same-topology screen-space endpoints to suppress frame-to-frame line jitter. */
    private fun smoothGuidance(previous: AimGuidance, current: AimGuidance, alpha: Float): AimGuidance {
        fun point(a: PointF, b: PointF) = PointF(
            a.x + (b.x - a.x) * alpha,
            a.y + (b.y - a.y) * alpha
        )
        fun path(a: List<PointF>, b: List<PointF>): List<PointF> =
            if (a.size == b.size) a.indices.map { point(a[it], b[it]) } else b
        return current.copy(
            cueStartScreen = point(previous.cueStartScreen, current.cueStartScreen),
            targetCenterScreen = point(previous.targetCenterScreen, current.targetCenterScreen),
            impactPointScreen = point(previous.impactPointScreen, current.impactPointScreen),
            cueLineScreen = path(previous.cueLineScreen, current.cueLineScreen),
            cueBounceScreen = path(previous.cueBounceScreen, current.cueBounceScreen),
            targetPathScreen = path(previous.targetPathScreen, current.targetPathScreen),
            altTargetPathScreen = path(previous.altTargetPathScreen, current.altTargetPathScreen),
            orangeTargetPathScreen = path(previous.orangeTargetPathScreen, current.orangeTargetPathScreen),
            deflectionLineScreen = path(previous.deflectionLineScreen, current.deflectionLineScreen)
        )
    }

    private fun isBlocked(
        a: PointF, b: PointF,
        balls: List<com.poolguide.app.model.DetectedBall>,
        quad: PoolVisionAndTrajectoryEngine.Quad,
        clearance: Float
    ): Boolean {
        val ax = a.x; val ay = a.y; val dx = b.x - ax; val dy = b.y - ay
        val length2 = dx * dx + dy * dy
        if (length2 < 1e-6f) return false
        return balls.any { ball ->
            val n = detector.screenToNormalizedTable(ball.center, quad) ?: return@any false
            val t = (((n.x - ax) * dx + (n.y - ay) * dy) / length2).coerceIn(0f, 1f)
            val px = ax + t * dx; val py = ay + t * dy
            hypot(n.x - px, n.y - py) < clearance
        }
    }

    private fun holdLast(nowMs: Long, status: String): FrameOverlayState {
        val last = lastGuidance
        return if (last != null && nowMs - lastGuidanceAtMs <= 550L) {
            last.copy(statusText = "Aim guide active")
        } else FrameOverlayState(TableState.SEARCHING, status)
    }

    private fun distance(a: PointF, b: PointF) = hypot(a.x - b.x, a.y - b.y)
}
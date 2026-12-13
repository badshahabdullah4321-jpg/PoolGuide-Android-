package com.poolguide.app.engine

import android.graphics.PointF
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
    fun process(bitmap: android.graphics.Bitmap): FrameOverlayState {
        val detection = detector.detect(bitmap)
        val quad = geometry.updateCorners(detection.quad)
            ?: return FrameOverlayState(statusText = "Finding stable table…")
        val cue = detection.balls.filter { it.kind == BallKind.CUE }
            .maxByOrNull { it.confidence }
            ?: return FrameOverlayState(TableState.CONFIRMED, "Cue ball not found")

        val cueN = detector.screenToNormalizedTable(cue.center, quad)
            ?: return FrameOverlayState(TableState.CONFIRMED, "Calibrating table")
        val candidates = detection.balls.filter { it.kind != BallKind.CUE }
        if (candidates.isEmpty()) {
            return FrameOverlayState(TableState.CONFIRMED, "Waiting for target balls")
        }

        data class Shot(val ball: com.poolguide.app.model.DetectedBall, val center: PointF,
                        val pocket: PointF, val ghost: PointF, val score: Float, val cutAngle: Float)

        val shots = candidates.mapNotNull { ball ->
            val target = detector.screenToNormalizedTable(ball.center, quad) ?: return@mapNotNull null
            geometry.pockets.mapNotNull { pocket ->
                val pocketDx = pocket.x - target.x
                val pocketDy = pocket.y - target.y
                val pocketDistance = hypot(pocketDx, pocketDy).coerceAtLeast(.001f)
                val px = pocketDx / pocketDistance
                val py = pocketDy / pocketDistance
                // Ghost-ball contact point: cue center should arrive one ball diameter behind target.
                val ghost = PointF(target.x - px * .038f, target.y - py * .038f)
                if (ghost.x !in .02f.. .98f || ghost.y !in .03f.. .97f) return@mapNotNull null
                val cueDx = ghost.x - cueN.x
                val cueDy = ghost.y - cueN.y
                val cueDistance = hypot(cueDx, cueDy).coerceAtLeast(.001f)
                val dot = ((cueDx / cueDistance) * px + (cueDy / cueDistance) * py)
                    .coerceIn(-1f, 1f)
                val cutAngle = acos(dot)
                val score = cueDistance + cutAngle * .22f + pocketDistance * .10f
                Shot(ball, target, pocket, ghost, score, cutAngle)
            }
        }.flatten()

        val best = shots.minByOrNull { it.score }
            ?: return FrameOverlayState(TableState.CONFIRMED, "No clear pocket path")
        val alternatePocket = geometry.pockets
            .filter { it != best.pocket }
            .minByOrNull { pocket ->
                val dx = pocket.x - best.center.x
                val dy = pocket.y - best.center.y
                hypot(dx, dy)
            } ?: best.pocket

        val cueDx = best.ghost.x - cueN.x
        val cueDy = best.ghost.y - cueN.y
        val cueLength = hypot(cueDx, cueDy).coerceAtLeast(.001f)
        val cueDirection = PointF(cueDx / cueLength, cueDy / cueLength)
        val objectDx = best.pocket.x - best.center.x
        val objectDy = best.pocket.y - best.center.y
        val objectLength = hypot(objectDx, objectDy).coerceAtLeast(.001f)
        val objectDirection = PointF(objectDx / objectLength, objectDy / objectLength)
        // Equal-mass collision approximation: retain the cue ball's tangential component.
        val normalComponent = cueDirection.x * objectDirection.x + cueDirection.y * objectDirection.y
        val deflectionX = cueDirection.x - normalComponent * objectDirection.x
        val deflectionY = cueDirection.y - normalComponent * objectDirection.y
        val deflectionLength = hypot(deflectionX, deflectionY)
        val cueContinuation = if (deflectionLength > .06f) {
            geometry.traceRailBounces(
                best.ghost,
                PointF(deflectionX / deflectionLength, deflectionY / deflectionLength),
                2
            )
        } else emptyList()
        val cueBounceNormalized = listOf(cueN, best.ghost) + cueContinuation

        val primaryTargetPath = geometry.reflectPath(best.center, best.pocket, 2, 0)
        val alternateTargetPath = geometry.reflectPath(best.center, alternatePocket, 2, 1)
        fun toScreen(points: List<PointF>) = points.map { geometry.tableToScreen(it, quad) }

        val impactScreen = geometry.tableToScreen(best.ghost, quad)
        val guidance = AimGuidance(
            cueStartScreen = cue.center,
            targetCenterScreen = best.ball.center,
            impactPointScreen = impactScreen,
            cueLineScreen = listOf(cue.center, impactScreen),
            cueBounceScreen = toScreen(cueBounceNormalized),
            targetPathScreen = toScreen(primaryTargetPath),
            altTargetPathScreen = toScreen(alternateTargetPath),
            pocketLikely = best.cutAngle < .42f
        )
        return FrameOverlayState(TableState.CONFIRMED, "Aim guide active", guidance, best.ball.center)
    }
}

package com.poolguide

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Bridges live detections into direct-pocket, one-cushion bank and collision geometry. */
class LiveShotEngine {
    data class ScreenBall(val x: Float, val y: Float, val radius: Float, val brightness: Double)
    data class Segment(val startX: Float, val startY: Float, val endX: Float, val endY: Float)
    data class Analysis(
        val event: String,
        val targetBall: Int?,
        val pocket: Int?,
        val segments: List<Segment>,
        val note: String
    )

    private data class Candidate(
        val ballIndex: Int,
        val pocketIndex: Int,
        val ghost: PocketShotPlanner.Point,
        val objectPath: List<PocketShotPlanner.Point>,
        val score: Float,
        val bank: Boolean
    )

    fun analyze(
        corners: List<TableCalibration.Point>,
        balls: List<ScreenBall>,
        cueIndex: Int,
        pockets: List<TableCalibration.Point>,
        cueAngleDegrees: Float,
        gridWidth: Int,
        gridHeight: Int,
        pocketConfidence: List<Float> = List(6) { 1f }
    ): Analysis? {
        if (corners.size != 4 || balls.size < 2 || cueIndex !in balls.indices ||
            pockets.size != 6 || pocketConfidence.size != 6 || gridWidth <= 0 || gridHeight <= 0 ||
            !cueAngleDegrees.isFinite()
        ) return null

        val calibration = TableCalibration()
        if (!calibration.calibrate(corners, 2f)) return null
        val mapped = balls.map { b ->
            calibration.map(TableCalibration.Point(b.x, b.y)) ?: return null
        }
        val cue = mapped[cueIndex]
        val yScale = gridHeight.toFloat() / gridWidth.toFloat()
        fun edgeLength(a: TableCalibration.Point, b: TableCalibration.Point) =
            sqrt((b.x - a.x) * (b.x - a.x) + ((b.y - a.y) * yScale) * ((b.y - a.y) * yScale))

        val screenTableWidth =
            (edgeLength(corners[0], corners[1]) + edgeLength(corners[3], corners[2])) / 2f
        if (screenTableWidth <= 1e-4f) return null
        val radii = balls.map { (it.radius / screenTableWidth * 2f).coerceIn(0.004f, 0.12f) }
        val cueBall = ShotPathCalculator.Ball(
            "cue", ShotPathCalculator.Point(cue.x, cue.y), radii[cueIndex]
        )
        val other = mapped.indices.filter { it != cueIndex }.map {
            ShotPathCalculator.Ball(
                "ball_$it", ShotPathCalculator.Point(mapped[it].x, mapped[it].y), radii[it]
            )
        }

        val rad = Math.toRadians(cueAngleDegrees.toDouble())
        val sx = balls[cueIndex].x + cos(rad).toFloat() / gridWidth
        val sy = balls[cueIndex].y + sin(rad).toFloat() / gridHeight
        val mappedNext = calibration.map(TableCalibration.Point(sx, sy)) ?: return null
        val dx = mappedNext.x - cue.x
        val dy = mappedNext.y - cue.y
        val directionLength = sqrt(dx * dx + dy * dy)
        if (directionLength <= 1e-7f) return null
        val dirX = dx / directionLength
        val dirY = dy / directionLength

        val collision = ShotPathCalculator().calculate(
            cueBall, other, ShotPathCalculator.Point(dx, dy),
            ShotPathCalculator.TableBounds(0f, 0f, 2f, 1f)
        )
        val pocketCanonical = pockets.map { calibration.map(it) ?: return null }
        val planner = PocketShotPlanner()
        val bounds = PocketShotPlanner.Bounds(0f, 0f, 2f, 1f)
        var best: Candidate? = null

        fun pathBlocked(
            start: PocketShotPlanner.Point,
            end: PocketShotPlanner.Point,
            pathRadius: Float,
            ignoredA: Int,
            ignoredB: Int
        ): Boolean {
            val vx = end.x - start.x
            val vy = end.y - start.y
            val length2 = vx * vx + vy * vy
            if (length2 <= 1e-9f) return true
            return mapped.indices.any { j ->
                if (j == cueIndex || j == ignoredA || j == ignoredB) false
                else {
                    val ox = mapped[j].x - start.x
                    val oy = mapped[j].y - start.y
                    val t = ((ox * vx + oy * vy) / length2).coerceIn(0f, 1f)
                    val px = start.x + t * vx
                    val py = start.y + t * vy
                    val clearance = radii[j] + pathRadius * 0.82f
                    t > 0.015f && t < 0.985f &&
                        hypot((mapped[j].x - px).toDouble(), (mapped[j].y - py).toDouble()) < clearance
                }
            }
        }

        for (ballIndex in mapped.indices) {
            if (ballIndex == cueIndex || collision.targetBallId != "ball_$ballIndex") continue
            val center = mapped[ballIndex]
            val objectBall = PocketShotPlanner.Ball(
                PocketShotPlanner.Point(center.x, center.y), radii[ballIndex]
            )
            val cueGeom = PocketShotPlanner.Ball(
                PocketShotPlanner.Point(cue.x, cue.y), radii[cueIndex]
            )
            for (pocketIndex in pocketCanonical.indices) {
                if (pocketConfidence[pocketIndex] < 0.18f) continue
                val p = pocketCanonical[pocketIndex]
                val pocket = PocketShotPlanner.Pocket(
                    PocketShotPlanner.Point(p.x, p.y), radii[ballIndex] * 1.8f
                )

                // Direct pocket candidates are preferred over banks when equally aligned.
                val direct = planner.directPocketPlan(objectBall, cueGeom, pocket)
                if (direct != null) {
                    val ghost = direct.ghostBallCenter
                    if (ghost.x in radii[cueIndex]..(2f - radii[cueIndex]) &&
                        ghost.y in radii[cueIndex]..(1f - radii[cueIndex])
                    ) {
                        val objStart = PocketShotPlanner.Point(center.x, center.y)
                        val cueStart = PocketShotPlanner.Point(cue.x, cue.y)
                        val objectBlocked = pathBlocked(objStart, pocket.center, radii[ballIndex], ballIndex, -1)
                        val cueBlocked = pathBlocked(cueStart, ghost, radii[cueIndex], ballIndex, -1)
                        if (!objectBlocked && !cueBlocked) {
                            val vx = ghost.x - cue.x
                            val vy = ghost.y - cue.y
                            val length = sqrt(vx * vx + vy * vy)
                            if (length > 1e-5f) {
                                val alignment = (vx / length * dirX + vy / length * dirY)
                                val score = (1f - alignment) * 4f + length
                                if (alignment > 0.70f && (best == null || score < best!!.score)) {
                                    best = Candidate(
                                        ballIndex, pocketIndex, ghost,
                                        listOf(objStart, pocket.center), score, false
                                    )
                                }
                            }
                        }
                    }
                }

                // If no clear direct path is available, test one-cushion bank geometry.
                for (cushion in PocketShotPlanner.Cushion.values()) {
                    val bank = planner.oneCushionBankPlan(objectBall, pocket, bounds, cushion) ?: continue
                    val direction = bank.objectDirection
                    val ghost = PocketShotPlanner.Point(
                        center.x - direction.x * (radii[ballIndex] + radii[cueIndex]),
                        center.y - direction.y * (radii[ballIndex] + radii[cueIndex])
                    )
                    if (ghost.x !in radii[cueIndex]..(2f - radii[cueIndex]) ||
                        ghost.y !in radii[cueIndex]..(1f - radii[cueIndex])
                    ) continue
                    val cueStart = PocketShotPlanner.Point(cue.x, cue.y)
                    val objectStart = PocketShotPlanner.Point(center.x, center.y)
                    if (pathBlocked(cueStart, ghost, radii[cueIndex], ballIndex, -1)) continue
                    if (pathBlocked(objectStart, bank.cushionContact, radii[ballIndex], ballIndex, -1)) continue
                    if (pathBlocked(bank.cushionContact, pocket.center, radii[ballIndex], ballIndex, -1)) continue
                    val vx = ghost.x - cue.x
                    val vy = ghost.y - cue.y
                    val length = sqrt(vx * vx + vy * vy)
                    if (length <= 1e-5f) continue
                    val alignment = vx / length * dirX + vy / length * dirY
                    // Small bank penalty keeps a direct shot preferred at similar alignment.
                    val score = (1f - alignment) * 4f + length + 0.22f
                    if (alignment > 0.70f && (best == null || score < best!!.score)) {
                        best = Candidate(
                            ballIndex, pocketIndex, ghost,
                            listOf(objectStart, bank.cushionContact, pocket.center), score, true
                        )
                    }
                }
            }
        }

        val selected = best
        if (selected != null) {
            val ghostScreen = calibration.unmap(
                TableCalibration.Point(selected.ghost.x, selected.ghost.y)
            ) ?: return null
            val segments = ArrayList<Segment>()
            segments.add(
                Segment(balls[cueIndex].x, balls[cueIndex].y, ghostScreen.x, ghostScreen.y)
            )
            for (i in 0 until selected.objectPath.lastIndex) {
                val a = selected.objectPath[i]
                val b = selected.objectPath[i + 1]
                val aScreen = calibration.unmap(TableCalibration.Point(a.x, a.y)) ?: return null
                val bScreen = calibration.unmap(TableCalibration.Point(b.x, b.y)) ?: return null
                segments.add(Segment(aScreen.x, aScreen.y, bScreen.x, bScreen.y))
            }
            return Analysis(
                collision.event.name, selected.ballIndex, selected.pocketIndex, segments,
                if (selected.bank) "One-cushion bank pocket candidate; idealized 2-D geometry only."
                else "Direct pocket candidate selected; idealized 2-D geometry only."
            )
        }

        val segments = ArrayList<Segment>()
        if (collision.contactPoint != null) {
            val cp = calibration.unmap(
                TableCalibration.Point(collision.contactPoint.x, collision.contactPoint.y)
            ) ?: return null
            segments.add(Segment(balls[cueIndex].x, balls[cueIndex].y, cp.x, cp.y))
        }
        return Analysis(
            collision.event.name,
            collision.targetBallId?.removePrefix("ball_")?.toIntOrNull(),
            null,
            segments,
            "No clear direct or one-cushion pocket line aligned with cue axis; first collision/cushion estimate only."
        )
    }
}

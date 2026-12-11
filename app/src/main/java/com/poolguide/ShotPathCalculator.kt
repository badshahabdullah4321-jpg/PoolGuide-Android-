package com.poolguide

import kotlin.math.sqrt

/**
 * Phase 3 geometry core: predicts the first ball collision or cushion contact
 * from a manually supplied cue-ball position and shot direction.
 *
 * Coordinates and radii use the same normalized table coordinate space.
 * This is deterministic 2-D geometry, not image recognition or a complete
 * spin/english/friction physics simulation.
 */
class ShotPathCalculator {
    data class Point(val x: Float, val y: Float)
    data class Ball(val id: String, val center: Point, val radius: Float)
    data class TableBounds(val left: Float, val top: Float, val right: Float, val bottom: Float)
    enum class EventType { BALL_COLLISION, CUSHION, NO_EVENT }
    data class Result(
        val event: EventType,
        val contactPoint: Point?,
        val targetBallId: String?,
        val cueBallOutgoing: Point?,
        val objectBallOutgoing: Point?,
        val travelDistance: Float
    )

    fun calculate(
        cueBall: Ball,
        otherBalls: List<Ball>,
        shotDirection: Point,
        table: TableBounds
    ): Result {
        require(cueBall.radius > 0f)
        require(table.left < table.right && table.top < table.bottom)
        require(cueBall.center.x in table.left..table.right && cueBall.center.y in table.top..table.bottom)
        val magnitude = sqrt(shotDirection.x * shotDirection.x + shotDirection.y * shotDirection.y)
        require(magnitude.isFinite() && magnitude > 1e-6f)
        val dx = shotDirection.x / magnitude
        val dy = shotDirection.y / magnitude

        var bestDistance = Float.POSITIVE_INFINITY
        var bestBall: Ball? = null
        var bestNormal: Point? = null

        for (ball in otherBalls) {
            if (ball.id == cueBall.id || ball.radius <= 0f) continue
            val ox = ball.center.x - cueBall.center.x
            val oy = ball.center.y - cueBall.center.y
            val projection = ox * dx + oy * dy
            if (projection <= 0f) continue
            val combinedRadius = cueBall.radius + ball.radius
            val perpendicularSquared = ox * ox + oy * oy - projection * projection
            val discriminant = combinedRadius * combinedRadius - perpendicularSquared
            if (discriminant < 0f) continue
            val distance = projection - sqrt(discriminant.coerceAtLeast(0f))
            if (distance >= 0f && distance < bestDistance) {
                bestDistance = distance
                bestBall = ball
                val cueAtContact = Point(cueBall.center.x + dx * distance, cueBall.center.y + dy * distance)
                val nx = ball.center.x - cueAtContact.x
                val ny = ball.center.y - cueAtContact.y
                val nLen = sqrt(nx * nx + ny * ny).coerceAtLeast(1e-6f)
                bestNormal = Point(nx / nLen, ny / nLen)
            }
        }

        val minX = table.left + cueBall.radius
        val maxX = table.right - cueBall.radius
        val minY = table.top + cueBall.radius
        val maxY = table.bottom - cueBall.radius
        val cushionDistance = minOf(
            if (dx > 1e-6f) (maxX - cueBall.center.x) / dx else Float.POSITIVE_INFINITY,
            if (dx < -1e-6f) (minX - cueBall.center.x) / dx else Float.POSITIVE_INFINITY,
            if (dy > 1e-6f) (maxY - cueBall.center.y) / dy else Float.POSITIVE_INFINITY,
            if (dy < -1e-6f) (minY - cueBall.center.y) / dy else Float.POSITIVE_INFINITY
        ).coerceAtLeast(0f)

        return when {
            bestBall != null && bestDistance <= cushionDistance -> {
                val n = bestNormal!!
                val incomingDotNormal = dx * n.x + dy * n.y
                // Equal-mass, frictionless 2-D collision approximation.
                val objectX = incomingDotNormal * n.x
                val objectY = incomingDotNormal * n.y
                val cueX = dx - objectX
                val cueY = dy - objectY
                val cueLen = sqrt(cueX * cueX + cueY * cueY)
                val objectLen = sqrt(objectX * objectX + objectY * objectY)
                Result(
                    EventType.BALL_COLLISION,
                    Point(cueBall.center.x + dx * bestDistance, cueBall.center.y + dy * bestDistance),
                    bestBall.id,
                    if (cueLen > 1e-5f) Point(cueX / cueLen, cueY / cueLen) else null,
                    if (objectLen > 1e-5f) Point(objectX / objectLen, objectY / objectLen) else null,
                    bestDistance
                )
            }
            cushionDistance.isFinite() -> Result(
                EventType.CUSHION,
                Point(cueBall.center.x + dx * cushionDistance, cueBall.center.y + dy * cushionDistance),
                null,
                null,
                null,
                cushionDistance
            )
            else -> Result(EventType.NO_EVENT, null, null, null, null, Float.POSITIVE_INFINITY)
        }
    }
}

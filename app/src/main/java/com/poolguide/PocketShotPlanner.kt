package com.poolguide

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Phase 3 pocket and one-cushion bank-shot geometry.
 * All coordinates/radii must use the same normalized table coordinate space.
 * This is a geometric guide only; it does not model spin, speed, throw or rails.
 */
class PocketShotPlanner {
    data class Point(val x: Float, val y: Float)
    data class Ball(val center: Point, val radius: Float)
    data class Bounds(val left: Float, val top: Float, val right: Float, val bottom: Float)
    data class Pocket(val center: Point, val captureRadius: Float)
    data class DirectPlan(val ghostBallCenter: Point, val cueDirection: Point, val objectDirection: Point)
    data class BankPlan(val cushionContact: Point, val objectDirection: Point, val reflectedPocket: Point)

    /** Calculates the cue-ball center ("ghost ball") needed to send the object ball into a pocket. */
    fun directPocketPlan(objectBall: Ball, cueBall: Ball, pocket: Pocket): DirectPlan? {
        if (objectBall.radius <= 0f || cueBall.radius <= 0f || pocket.captureRadius < 0f) return null
        val vx = pocket.center.x - objectBall.center.x
        val vy = pocket.center.y - objectBall.center.y
        val length = sqrt(vx * vx + vy * vy)
        if (length <= 1e-6f) return null
        val ux = vx / length
        val uy = vy / length
        val ghost = Point(
            objectBall.center.x - ux * (objectBall.radius + cueBall.radius),
            objectBall.center.y - uy * (objectBall.radius + cueBall.radius)
        )
        val cueDx = ghost.x - cueBall.center.x
        val cueDy = ghost.y - cueBall.center.y
        val cueLength = sqrt(cueDx * cueDx + cueDy * cueDy)
        if (cueLength <= 1e-6f) return null
        return DirectPlan(ghost, Point(cueDx / cueLength, cueDy / cueLength), Point(ux, uy))
    }

    /** Reflects a pocket over one selected cushion, then intersects the object-ball path with that cushion. */
    fun oneCushionBankPlan(
        objectBall: Ball,
        pocket: Pocket,
        bounds: Bounds,
        cushion: Cushion
    ): BankPlan? {
        if (objectBall.radius <= 0f || bounds.left >= bounds.right || bounds.top >= bounds.bottom) return null
        val r = objectBall.radius
        val minX = bounds.left + r
        val maxX = bounds.right - r
        val minY = bounds.top + r
        val maxY = bounds.bottom - r
        val reflected = when (cushion) {
            Cushion.LEFT -> Point(2f * minX - pocket.center.x, pocket.center.y)
            Cushion.RIGHT -> Point(2f * maxX - pocket.center.x, pocket.center.y)
            Cushion.TOP -> Point(pocket.center.x, 2f * minY - pocket.center.y)
            Cushion.BOTTOM -> Point(pocket.center.x, 2f * maxY - pocket.center.y)
        }
        val dx = reflected.x - objectBall.center.x
        val dy = reflected.y - objectBall.center.y
        val t: Float
        val contact: Point
        when (cushion) {
            Cushion.LEFT, Cushion.RIGHT -> {
                if (abs(dx) <= 1e-6f) return null
                val wallX = if (cushion == Cushion.LEFT) minX else maxX
                t = (wallX - objectBall.center.x) / dx
                if (t <= 0f || t >= 1f) return null
                contact = Point(wallX, objectBall.center.y + dy * t)
                if (contact.y !in minY..maxY) return null
            }
            Cushion.TOP, Cushion.BOTTOM -> {
                if (abs(dy) <= 1e-6f) return null
                val wallY = if (cushion == Cushion.TOP) minY else maxY
                t = (wallY - objectBall.center.y) / dy
                if (t <= 0f || t >= 1f) return null
                contact = Point(objectBall.center.x + dx * t, wallY)
                if (contact.x !in minX..maxX) return null
            }
        }
        val length = sqrt(dx * dx + dy * dy)
        if (length <= 1e-6f) return null
        return BankPlan(contact, Point(dx / length, dy / length), reflected)
    }


    data class PathSegment(val start: Point, val end: Point)
    data class MultiCushionPlan(val segments: List<PathSegment>, val pocket: Point)

    /**
     * Plans a specified ordered sequence of cushion contacts by unfolding the table.
     * The returned segments are in real table coordinates. Returns null when the
     * requested cushion order is geometrically impossible or the path exits the rails.
     */
    fun multiCushionPlan(
        start: Point,
        pocket: Pocket,
        bounds: Bounds,
        ballRadius: Float,
        cushions: List<Cushion>
    ): MultiCushionPlan? {
        if (ballRadius <= 0f || bounds.left >= bounds.right || bounds.top >= bounds.bottom ||
            start.x !in (bounds.left + ballRadius)..(bounds.right - ballRadius) ||
            start.y !in (bounds.top + ballRadius)..(bounds.bottom - ballRadius) ||
            cushions.isEmpty()
        ) return null
        val left = bounds.left + ballRadius
        val right = bounds.right - ballRadius
        val top = bounds.top + ballRadius
        val bottom = bounds.bottom - ballRadius
        if (pocket.center.x !in bounds.left..bounds.right || pocket.center.y !in bounds.top..bounds.bottom) return null

        // Unfold in reverse order: a reflected pocket becomes a straight-line target.
        var image = pocket.center
        for (cushion in cushions.asReversed()) {
            image = when (cushion) {
                Cushion.LEFT -> Point(2f * left - image.x, image.y)
                Cushion.RIGHT -> Point(2f * right - image.x, image.y)
                Cushion.TOP -> Point(image.x, 2f * top - image.y)
                Cushion.BOTTOM -> Point(image.x, 2f * bottom - image.y)
            }
        }
        var dx = image.x - start.x
        var dy = image.y - start.y
        val initialLength = sqrt(dx * dx + dy * dy)
        if (initialLength <= 1e-6f) return null
        dx /= initialLength
        dy /= initialLength
        var current = start
        val segments = ArrayList<PathSegment>()

        for (expected in cushions) {
            val candidates = listOf(
                Triple(Cushion.LEFT, if (dx < -1e-6f) (left - current.x) / dx else Float.POSITIVE_INFINITY,
                    { t: Float -> Point(left, current.y + dy * t) }),
                Triple(Cushion.RIGHT, if (dx > 1e-6f) (right - current.x) / dx else Float.POSITIVE_INFINITY,
                    { t: Float -> Point(right, current.y + dy * t) }),
                Triple(Cushion.TOP, if (dy < -1e-6f) (top - current.y) / dy else Float.POSITIVE_INFINITY,
                    { t: Float -> Point(current.x + dx * t, top) }),
                Triple(Cushion.BOTTOM, if (dy > 1e-6f) (bottom - current.y) / dy else Float.POSITIVE_INFINITY,
                    { t: Float -> Point(current.x + dx * t, bottom) })
            ).filter { it.second > 1e-6f }.sortedBy { it.second }
            val hit = candidates.firstOrNull() ?: return null
            if (hit.first != expected || !hit.second.isFinite()) return null
            val contact = hit.third(hit.second)
            if (contact.x !in left..right || contact.y !in top..bottom) return null
            segments.add(PathSegment(current, contact))
            current = contact
            when (expected) {
                Cushion.LEFT, Cushion.RIGHT -> dx = -dx
                Cushion.TOP, Cushion.BOTTOM -> dy = -dy
            }
        }

        // After the requested final bounce, the ray must reach the pocket without
        // crossing another cushion first; verify collinearity and forward travel.
        val toPocketX = pocket.center.x - current.x
        val toPocketY = pocket.center.y - current.y
        val cross = dx * toPocketY - dy * toPocketX
        val dot = dx * toPocketX + dy * toPocketY
        if (abs(cross) > 0.002f || dot <= 0f) return null
        val finalWallDistance = minOf(
            if (dx > 1e-6f) (right - current.x) / dx else Float.POSITIVE_INFINITY,
            if (dx < -1e-6f) (left - current.x) / dx else Float.POSITIVE_INFINITY,
            if (dy > 1e-6f) (bottom - current.y) / dy else Float.POSITIVE_INFINITY,
            if (dy < -1e-6f) (top - current.y) / dy else Float.POSITIVE_INFINITY
        )
        val pocketDistance = sqrt(toPocketX * toPocketX + toPocketY * toPocketY)
        if (pocketDistance > finalWallDistance + 0.002f) return null
        segments.add(PathSegment(current, pocket.center))
        return MultiCushionPlan(segments, pocket.center)
    }

    enum class Cushion { LEFT, RIGHT, TOP, BOTTOM }
}

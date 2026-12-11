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

    enum class Cushion { LEFT, RIGHT, TOP, BOTTOM }
}

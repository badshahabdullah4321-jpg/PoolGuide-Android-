package com.poolguide.app.engine

import android.graphics.PointF
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.max

class PoolVisionAndTrajectoryEngine {
    data class Quad(val tl: PointF, val tr: PointF, val br: PointF, val bl: PointF)

    private var stableQuad: Quad? = null
    private var stableCount = 0
    private var smoothed: Quad? = null

    private val minX = .02f
    private val maxX = .98f
    private val minY = .03f
    private val maxY = .97f

    val pockets = listOf(
        PointF(.02f, .03f), PointF(.50f, .02f), PointF(.98f, .03f),
        PointF(.02f, .97f), PointF(.50f, .98f), PointF(.98f, .97f)
    )

    fun updateCorners(candidate: Quad?): Quad? {
        if (candidate == null) {
            stableCount = 0
            stableQuad = null
            smoothed = null
            return null
        }
        val previous = smoothed
        val next = if (previous == null) candidate else blend(previous, candidate, .24f)
        val prior = stableQuad
        val tableScale = if (prior == null) 1f else hypot(
            prior.tr.x - prior.tl.x, prior.tr.y - prior.tl.y
        ).coerceAtLeast(1f)
        val tolerancePx = max(2f, tableScale * .012f)
        val close = prior != null && corners(prior).zip(corners(next)).all { (a, b) ->
            hypot(a.x - b.x, a.y - b.y) <= tolerancePx
        }
        stableCount = if (close) stableCount + 1 else 1
        stableQuad = next
        smoothed = next
        return if (stableCount >= 4) next else null
    }

    private fun blend(a: Quad, b: Quad, t: Float) = Quad(
        lerp(a.tl, b.tl, t), lerp(a.tr, b.tr, t), lerp(a.br, b.br, t), lerp(a.bl, b.bl, t)
    )
    private fun lerp(a: PointF, b: PointF, t: Float) =
        PointF(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
    private fun corners(q: Quad) = listOf(q.tl, q.tr, q.br, q.bl)

    fun tableToScreen(point: PointF, quad: Quad): PointF {
        val u = point.x.coerceIn(0f, 1f)
        val v = point.y.coerceIn(0f, 1f)
        val top = lerp(quad.tl, quad.tr, u)
        val bottom = lerp(quad.bl, quad.br, u)
        return lerp(top, bottom, v)
    }

    /** Returns up to two physical rail contact points for a ray in normalized table space. */
    fun traceRailBounces(start: PointF, direction: PointF, maxBounces: Int = 2): List<PointF> {
        val points = ArrayList<PointF>()
        var x = start.x.coerceIn(minX, maxX)
        var y = start.y.coerceIn(minY, maxY)
        var dx = direction.x
        var dy = direction.y
        repeat(maxBounces.coerceIn(0, 2)) {
            val tx = when {
                dx > 1e-6f -> (maxX - x) / dx
                dx < -1e-6f -> (minX - x) / dx
                else -> Float.POSITIVE_INFINITY
            }
            val ty = when {
                dy > 1e-6f -> (maxY - y) / dy
                dy < -1e-6f -> (minY - y) / dy
                else -> Float.POSITIVE_INFINITY
            }
            val t = min(if (tx > 1e-6f) tx else Float.POSITIVE_INFINITY,
                if (ty > 1e-6f) ty else Float.POSITIVE_INFINITY)
            if (!t.isFinite() || t <= 0f) return points
            x = (x + dx * t).coerceIn(minX, maxX)
            y = (y + dy * t).coerceIn(minY, maxY)
            points.add(PointF(x, y))
            if (abs(tx - ty) < 1e-5f) {
                dx = -dx
                dy = -dy
            } else if (tx < ty) dx = -dx else dy = -dy
        }
        return points
    }

    /**
     * Builds a physically reflected route by unfolding the rectangular table.
     * The shortest mirrored destination that crosses no more than maxBounces rails wins.
     */
    fun reflectPath(start: PointF, end: PointF, maxBounces: Int = 2, preferredBounces: Int = 0): List<PointF> {
        val source = PointF(start.x.coerceIn(minX, maxX), start.y.coerceIn(minY, maxY))
        val destination = PointF(end.x.coerceIn(minX, maxX), end.y.coerceIn(minY, maxY))
        var best: List<PointF>? = null
        var bestLength = Float.POSITIVE_INFINITY
        val width = maxX - minX
        val height = maxY - minY

        for (tileX in -2..2) for (tileY in -2..2) {
            val image = PointF(
                mirroredImage(destination.x, minX, maxX, tileX),
                mirroredImage(destination.y, minY, maxY, tileY)
            )
            val dx = image.x - source.x
            val dy = image.y - source.y
            if (hypot(dx, dy) < 1e-6f) continue
            val crossings = ArrayList<Pair<Float, Boolean>>()
            for (k in -3..3) {
                val boundary = minX + k * width
                val t = (boundary - source.x) / dx
                if (t > 1e-5f && t < 1f - 1e-5f) crossings.add(t to true)
            }
            for (k in -3..3) {
                val boundary = minY + k * height
                val t = (boundary - source.y) / dy
                if (t > 1e-5f && t < 1f - 1e-5f) crossings.add(t to false)
            }
            crossings.sortBy { it.first }
            val unique = ArrayList<Pair<Float, Boolean>>()
            crossings.forEach { crossing ->
                if (unique.none { abs(it.first - crossing.first) < 1e-4f }) unique.add(crossing)
            }
            if (unique.size != preferredBounces.coerceIn(0, maxBounces.coerceIn(0, 2))) continue

            val route = ArrayList<PointF>()
            route.add(source)
            unique.forEach { (t, _) ->
                route.add(PointF(
                    foldCoordinate(source.x + dx * t, minX, maxX),
                    foldCoordinate(source.y + dy * t, minY, maxY)
                ))
            }
            route.add(destination)
            val length = route.zipWithNext().sumOf { (a, b) ->
                hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble())
            }.toFloat()
            if (length < bestLength) {
                bestLength = length
                best = route
            }
        }
        return best ?: listOf(source, destination)
    }

    private fun mirroredImage(value: Float, low: Float, high: Float, tile: Int): Float {
        val span = high - low
        return if (tile % 2 == 0) low + tile * span + (value - low)
        else low + tile * span + (high - value)
    }

    private fun foldCoordinate(value: Float, low: Float, high: Float): Float {
        val span = high - low
        val tile = floor((value - low) / span).toInt()
        val offset = value - (low + tile * span)
        return if (tile % 2 == 0) low + offset else high - offset
    }
}

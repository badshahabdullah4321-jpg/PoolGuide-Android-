package com.poolguide.app.engine

import android.graphics.PointF
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.max

class PoolVisionAndTrajectoryEngine {
    data class Quad(val tl: PointF, val tr: PointF, val br: PointF, val bl: PointF)

    private var stableQuad: Quad? = null
    private var smoothed: Quad? = null
    private var stableCount = 0
    private var lastGoodAtMs = 0L
    private val holdWindowMs = 550L

    val pockets = listOf(
        PointF(.02f, .03f), PointF(.50f, .02f), PointF(.98f, .03f),
        PointF(.02f, .97f), PointF(.50f, .98f), PointF(.98f, .97f)
    )

    /**
     * Exponential transform smoothing with a 550ms last-good grace period.
     * Invalid or briefly missing frames never reset an already confirmed table.
     */
    fun updateCorners(candidate: Quad?, nowMs: Long = SystemClock.elapsedRealtime()): Quad? {
        if (candidate == null) {
            return if (stableQuad != null && nowMs - lastGoodAtMs <= holdWindowMs) stableQuad else {
                if (nowMs - lastGoodAtMs > holdWindowMs) {
                    stableQuad = null; smoothed = null; stableCount = 0
                }
                null
            }
        }
        if (!isPlausible(candidate)) {
            return if (stableQuad != null && nowMs - lastGoodAtMs <= holdWindowMs) stableQuad else null
        }
        val prior = smoothed
        val next = if (prior == null) candidate else blend(prior, candidate, .18f)
        val confirmed = stableQuad
        val tableScale = if (confirmed == null) hypot(
            next.tr.x - next.tl.x, next.tr.y - next.tl.y
        ).coerceAtLeast(1f) else hypot(
            confirmed.tr.x - confirmed.tl.x, confirmed.tr.y - confirmed.tl.y
        ).coerceAtLeast(1f)
        val tolerancePx = max(3f, tableScale * .018f)
        val close = confirmed != null && corners(confirmed).zip(corners(next)).all { (a, b) ->
            hypot(a.x - b.x, a.y - b.y) <= tolerancePx
        }
        stableCount = if (close) stableCount + 1 else if (confirmed == null) 1 else 1
        smoothed = next
        lastGoodAtMs = nowMs
        if (stableCount >= 3 || confirmed != null) stableQuad = next
        return if (stableCount >= 3 || stableQuad != null) stableQuad else null
    }

    private fun isPlausible(q: Quad): Boolean {
        val w = (hypot(q.tr.x - q.tl.x, q.tr.y - q.tl.y) + hypot(q.br.x - q.bl.x, q.br.y - q.bl.y)) * .5f
        val h = (hypot(q.bl.x - q.tl.x, q.bl.y - q.tl.y) + hypot(q.br.x - q.tr.x, q.br.y - q.tr.y)) * .5f
        val ratio = w / h.coerceAtLeast(1f)
        val area = abs((q.tl.x * q.tr.y + q.tr.x * q.br.y + q.br.x * q.bl.y + q.bl.x * q.tl.y) -
            (q.tl.y * q.tr.x + q.tr.y * q.br.x + q.br.y * q.bl.x + q.bl.y * q.tl.x)) * .5f
        return ratio in 1.25f..2.75f && area > 1000f
    }

    private fun blend(a: Quad, b: Quad, t: Float) = Quad(
        lerp(a.tl, b.tl, t), lerp(a.tr, b.tr, t), lerp(a.br, b.br, t), lerp(a.bl, b.bl, t)
    )
    private fun lerp(a: PointF, b: PointF, t: Float) = PointF(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
    private fun corners(q: Quad) = listOf(q.tl, q.tr, q.br, q.bl)

    fun tableToScreen(point: PointF, quad: Quad): PointF {
        val u = point.x.coerceIn(0f, 1f); val v = point.y.coerceIn(0f, 1f)
        val top = lerp(quad.tl, quad.tr, u); val bottom = lerp(quad.bl, quad.br, u)
        return lerp(top, bottom, v)
    }

    fun traceRailBounces(start: PointF, direction: PointF, maxBounces: Int = 2): List<PointF> {
        val points = ArrayList<PointF>()
        var x = start.x.coerceIn(.02f, .98f); var y = start.y.coerceIn(.03f, .97f)
        var dx = direction.x; var dy = direction.y
        repeat(maxBounces.coerceIn(0, 2)) {
            val tx = if (dx > 1e-6f) (.98f - x) / dx else if (dx < -1e-6f) (.02f - x) / dx else Float.POSITIVE_INFINITY
            val ty = if (dy > 1e-6f) (.97f - y) / dy else if (dy < -1e-6f) (.03f - y) / dy else Float.POSITIVE_INFINITY
            val t = min(if (tx > 1e-6f) tx else Float.POSITIVE_INFINITY, if (ty > 1e-6f) ty else Float.POSITIVE_INFINITY)
            if (!t.isFinite() || t <= 0f) return points
            x = (x + dx * t).coerceIn(.02f, .98f); y = (y + dy * t).coerceIn(.03f, .97f)
            points.add(PointF(x, y))
            if (abs(tx - ty) < 1e-5f) { dx = -dx; dy = -dy } else if (tx < ty) dx = -dx else dy = -dy
        }
        return points
    }

    /** Unfolded-table mirror solution; preferredBounces constrains rail contacts to 0, 1 or 2. */
    fun reflectPath(start: PointF, end: PointF, maxBounces: Int = 2, preferredBounces: Int = 0): List<PointF> {
        val lowX = .02f; val highX = .98f; val lowY = .03f; val highY = .97f
        val source = PointF(start.x.coerceIn(lowX, highX), start.y.coerceIn(lowY, highY))
        val destination = PointF(end.x.coerceIn(lowX, highX), end.y.coerceIn(lowY, highY))
        var best: List<PointF>? = null
        var bestLength = Float.POSITIVE_INFINITY
        val width = highX - lowX; val height = highY - lowY
        for (tileX in -2..2) for (tileY in -2..2) {
            val image = PointF(mirroredImage(destination.x, lowX, highX, tileX), mirroredImage(destination.y, lowY, highY, tileY))
            val dx = image.x - source.x; val dy = image.y - source.y
            if (hypot(dx, dy) < 1e-6f) continue
            val crossings = ArrayList<Pair<Float, Boolean>>()
            for (k in -3..3) {
                val t = (lowX + k * width - source.x) / dx
                if (t > 1e-5f && t < 1f - 1e-5f) crossings.add(t to true)
            }
            for (k in -3..3) {
                val t = (lowY + k * height - source.y) / dy
                if (t > 1e-5f && t < 1f - 1e-5f) crossings.add(t to false)
            }
            crossings.sortBy { it.first }
            val unique = ArrayList<Pair<Float, Boolean>>()
            crossings.forEach { c -> if (unique.none { abs(it.first - c.first) < 1e-4f }) unique.add(c) }
            if (unique.size != preferredBounces.coerceIn(0, maxBounces.coerceIn(0, 2))) continue
            val route = arrayListOf(source)
            unique.forEach { (t, _) -> route.add(PointF(foldCoordinate(source.x + dx * t, lowX, highX), foldCoordinate(source.y + dy * t, lowY, highY))) }
            route.add(destination)
            val length = route.zipWithNext().sumOf { (a, b) -> hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()) }.toFloat()
            if (length < bestLength) { bestLength = length; best = route }
        }
        return best ?: listOf(source, destination)
    }

    private fun mirroredImage(value: Float, low: Float, high: Float, tile: Int): Float {
        val span = high - low
        return if (tile % 2 == 0) low + tile * span + (value - low) else low + tile * span + (high - value)
    }
    private fun foldCoordinate(value: Float, low: Float, high: Float): Float {
        val span = high - low; val tile = floor((value - low) / span).toInt(); val offset = value - (low + tile * span)
        return if (tile % 2 == 0) low + offset else high - offset
    }
}
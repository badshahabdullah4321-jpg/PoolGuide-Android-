package com.poolguide.app.engine

import android.graphics.PointF
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Stable table-space geometry. All trajectory calculations use the inner-rail
 * rectangle in normalized coordinates; screen mapping happens only at the edge.
 */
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

    /** Reject implausible jumps; smooth valid corners and retain the last good transform briefly. */
    fun updateCorners(candidate: Quad?, nowMs: Long = SystemClock.elapsedRealtime()): Quad? {
        if (candidate == null || !isPlausible(candidate)) {
            return heldQuad(nowMs)
        }
        val prior = smoothed
        if (prior == null) {
            smoothed = candidate
            stableCount = 1
            lastGoodAtMs = nowMs
            return null
        }
        val oldWidth = (distance(prior.tl, prior.tr) + distance(prior.bl, prior.br)) * .5f
        val newWidth = (distance(candidate.tl, candidate.tr) + distance(candidate.bl, candidate.br)) * .5f
        val maxCornerJump = max(24f, oldWidth * .10f)
        val cornerJumps = corners(prior).zip(corners(candidate)).map { (a, b) -> distance(a, b) }
        // A single bad felt mask must not drag the locked table transform.
        if (newWidth / oldWidth.coerceAtLeast(1f) !in .82f..1.18f ||
            cornerJumps.any { it > maxCornerJump }) {
            return heldQuad(nowMs)
        }
        val meanJump = cornerJumps.average().toFloat()
        val alpha = when {
            meanJump < 2f -> .12f
            meanJump < oldWidth * .012f -> .18f
            else -> .10f
        }
        smoothed = blend(prior, candidate, alpha)
        stableCount++
        lastGoodAtMs = nowMs
        if (stableCount >= 3) stableQuad = smoothed
        return stableQuad
    }

    private fun heldQuad(nowMs: Long): Quad? {
        if (stableQuad != null && nowMs - lastGoodAtMs <= holdWindowMs) return stableQuad
        if (nowMs - lastGoodAtMs > holdWindowMs) {
            stableQuad = null
            smoothed = null
            stableCount = 0
        }
        return null
    }

    private fun isPlausible(q: Quad): Boolean {
        val w = (distance(q.tl, q.tr) + distance(q.bl, q.br)) * .5f
        val h = (distance(q.bl, q.tl) + distance(q.br, q.tr)) * .5f
        if (w < 100f || h < 45f) return false
        val ratio = w / h.coerceAtLeast(1f)
        val area = abs((q.tl.x*q.tr.y + q.tr.x*q.br.y + q.br.x*q.bl.y + q.bl.x*q.tl.y) -
            (q.tl.y*q.tr.x + q.tr.y*q.br.x + q.br.y*q.bl.x + q.bl.y*q.tl.x)) * .5f
        if (ratio !in 1.35f..2.70f || area < 5000f) return false
        // Convex winding and non-crossing edges.
        val cross = corners(q).indices.map { i ->
            val a = corners(q)[i]
            val b = corners(q)[(i+1)%4]
            val c = corners(q)[(i+2)%4]
            (b.x-a.x)*(c.y-b.y) - (b.y-a.y)*(c.x-b.x)
        }
        return cross.all { it > 0f } || cross.all { it < 0f }
    }

    private fun blend(a: Quad, b: Quad, t: Float) = Quad(
        lerp(a.tl,b.tl,t), lerp(a.tr,b.tr,t), lerp(a.br,b.br,t), lerp(a.bl,b.bl,t)
    )
    private fun lerp(a: PointF,b: PointF,t: Float) = PointF(a.x+(b.x-a.x)*t,a.y+(b.y-a.y)*t)
    private fun corners(q: Quad) = listOf(q.tl,q.tr,q.br,q.bl)
    private fun distance(a: PointF,b: PointF) = hypot(a.x-b.x,a.y-b.y)

    fun tableToScreen(point: PointF, quad: Quad): PointF {
        val u = point.x.coerceIn(0f,1f)
        val v = point.y.coerceIn(0f,1f)
        return lerp(lerp(quad.tl,quad.tr,u),lerp(quad.bl,quad.br,u),v)
    }

    /** Return up to two true inner-rail contacts, reflecting both velocity axes as required. */
    fun traceRailBounces(start: PointF, direction: PointF, maxBounces: Int = 2): List<PointF> {
        val out = ArrayList<PointF>()
        var x = start.x.coerceIn(.02f,.98f)
        var y = start.y.coerceIn(.03f,.97f)
        var dx = direction.x
        var dy = direction.y
        repeat(maxBounces.coerceIn(0,2)) {
            val tx = if (dx > 1e-6f) (.98f-x)/dx else if (dx < -1e-6f) (.02f-x)/dx else Float.POSITIVE_INFINITY
            val ty = if (dy > 1e-6f) (.97f-y)/dy else if (dy < -1e-6f) (.03f-y)/dy else Float.POSITIVE_INFINITY
            val t = min(tx.takeIf { it > 1e-6f } ?: Float.POSITIVE_INFINITY,
                ty.takeIf { it > 1e-6f } ?: Float.POSITIVE_INFINITY)
            if (!t.isFinite() || t <= 0f) return out
            x += dx*t; y += dy*t
            val hitX = abs(tx-t) < 1e-4f
            val hitY = abs(ty-t) < 1e-4f
            x=x.coerceIn(.02f,.98f); y=y.coerceIn(.03f,.97f)
            out.add(PointF(x,y))
            if (hitX) dx = -dx
            if (hitY) dy = -dy
        }
        return out
    }

    /**
     * Unfolded-table method: mirror the destination into adjacent table tiles,
     * intersect the straight ray with rail grid lines, fold contacts back, and
     * accept only paths with exactly the requested number of rail contacts.
     */
    fun reflectPath(start: PointF, end: PointF, maxBounces: Int = 2, preferredBounces: Int = 0): List<PointF> {
        val lx=.02f; val hx=.98f; val ly=.03f; val hy=.97f
        val sx=((start.x-lx)/(hx-lx)).coerceIn(0f,1f)
        val sy=((start.y-ly)/(hy-ly)).coerceIn(0f,1f)
        val ex=((end.x-lx)/(hx-lx)).coerceIn(0f,1f)
        val ey=((end.y-ly)/(hy-ly)).coerceIn(0f,1f)
        val banks=preferredBounces.coerceIn(0,maxBounces.coerceIn(0,2))
        if (banks==0) return listOf(PointF(start.x.coerceIn(lx,hx),start.y.coerceIn(ly,hy)),
            PointF(end.x.coerceIn(lx,hx),end.y.coerceIn(ly,hy)))
        var best: List<PointF>?=null
        var bestLength=Float.POSITIVE_INFINITY
        for (ix in -2..2) for (iy in -2..2) {
            val imageX=if (ix%2==0) ex+ix else ix+1f-ex
            val imageY=if (iy%2==0) ey+iy else iy+1f-ey
            val dx=imageX-sx; val dy=imageY-sy
            if (abs(dx)<1e-6f && abs(dy)<1e-6f) continue
            val crossings=ArrayList<Triple<Float,Boolean,Float>>()
            val minTileX=min(sx,imageX); val maxTileX=max(sx,imageX)
            for (k in floor(minTileX).toInt()+1..floor(maxTileX).toInt()) {
                val t=(k-sx)/dx
                if(t>1e-5f && t<1f-1e-5f) crossings.add(Triple(t,true,k.toFloat()))
            }
            val minTileY=min(sy,imageY); val maxTileY=max(sy,imageY)
            for (k in floor(minTileY).toInt()+1..floor(maxTileY).toInt()) {
                val t=(k-sy)/dy
                if(t>1e-5f && t<1f-1e-5f) crossings.add(Triple(t,false,k.toFloat()))
            }
            crossings.sortBy { it.first }
            if(crossings.size!=banks) continue
            val pts=ArrayList<PointF>()
            pts.add(PointF(start.x.coerceIn(lx,hx),start.y.coerceIn(ly,hy)))
            for ((t,isX,_) in crossings) {
                val ux=sx+dx*t
                val uy=sy+dy*t
                val fx=fold01(ux); val fy=fold01(uy)
                pts.add(PointF(lx+fx*(hx-lx),ly+fy*(hy-ly)))
            }
            pts.add(PointF(end.x.coerceIn(lx,hx),end.y.coerceIn(ly,hy)))
            val length=pts.zipWithNext().sumOf { (a,b)->distance(a,b).toDouble() }.toFloat()
            if(length<bestLength){bestLength=length;best=pts}
        }
        return best ?: listOf(PointF(start.x.coerceIn(lx,hx),start.y.coerceIn(ly,hy)),
            PointF(end.x.coerceIn(lx,hx),end.y.coerceIn(ly,hy)))
    }

    private fun fold01(v: Float): Float {
        val tile=floor(v).toInt()
        val offset=v-tile
        return if(tile%2==0) offset else 1f-offset
    }
}

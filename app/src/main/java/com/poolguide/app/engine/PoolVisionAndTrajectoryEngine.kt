package com.poolguide.app.engine

import android.graphics.PointF
import kotlin.math.abs
import kotlin.math.min

class PoolVisionAndTrajectoryEngine {
    data class Quad(val tl: PointF, val tr: PointF, val br: PointF, val bl: PointF)
    private var stableQuad: Quad? = null
    private var stableCount = 0
    private var smoothed: Quad? = null

    val pockets = listOf(
        PointF(.02f,.03f), PointF(.50f,.02f), PointF(.98f,.03f),
        PointF(.02f,.97f), PointF(.50f,.98f), PointF(.98f,.97f)
    )

    fun updateCorners(candidate: Quad?): Quad? {
        if (candidate == null) { stableCount = 0; stableQuad = null; smoothed = null; return null }
        val previous = smoothed
        val next = if (previous == null) candidate else blend(previous, candidate, .28f)
        val prior = stableQuad
        val close = prior != null && corners(prior).zip(corners(next)).all { (a,b) ->
            abs(a.x-b.x) < 0.025f && abs(a.y-b.y) < 0.025f
        }
        stableCount = if (close) stableCount + 1 else 1
        stableQuad = next
        smoothed = next
        return if (stableCount >= 4) next else null
    }

    private fun blend(a: Quad,b: Quad,t:Float)=Quad(lerp(a.tl,b.tl,t),lerp(a.tr,b.tr,t),lerp(a.br,b.br,t),lerp(a.bl,b.bl,t))
    private fun lerp(a:PointF,b:PointF,t:Float)=PointF(a.x+(b.x-a.x)*t,a.y+(b.y-a.y)*t)
    private fun corners(q:Quad)=listOf(q.tl,q.tr,q.br,q.bl)

    fun tableToScreen(p: PointF, q: Quad): PointF {
        val u=p.x.coerceIn(0f,1f); val v=p.y.coerceIn(0f,1f)
        val top=lerp(q.tl,q.tr,u); val bottom=lerp(q.bl,q.br,u)
        return lerp(top,bottom,v)
    }

    fun traceRailBounces(start: PointF, direction: PointF, maxBounces: Int = 2): List<PointF> {
        val out= mutableListOf<PointF>()
        var x=start.x; var y=start.y
        var dx=direction.x; var dy=direction.y
        repeat(maxBounces.coerceIn(0,2)) {
            val tx=when { dx>0f -> (.98f-x)/dx; dx<0f -> (.02f-x)/dx; else -> Float.POSITIVE_INFINITY }
            val ty=when { dy>0f -> (.97f-y)/dy; dy<0f -> (.03f-y)/dy; else -> Float.POSITIVE_INFINITY }
            val t=min(if(tx>0f)tx else Float.POSITIVE_INFINITY, if(ty>0f)ty else Float.POSITIVE_INFINITY)
            if (!t.isFinite() || t<=0f) return out
            x += dx*t; y += dy*t
            x=x.coerceIn(.02f,.98f); y=y.coerceIn(.03f,.97f)
            out.add(PointF(x,y))
            if (tx < ty) dx = -dx else dy = -dy
        }
        return out
    }

    fun reflectPath(start: PointF, end: PointF): List<PointF> {
        val dx=end.x-start.x; val dy=end.y-start.y
        val bounces=traceRailBounces(end, PointF(dx,dy), 2)
        return listOf(start,end)+bounces
    }
}

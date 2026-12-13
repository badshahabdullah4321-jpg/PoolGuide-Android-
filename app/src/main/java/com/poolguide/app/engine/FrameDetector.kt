package com.poolguide.app.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import com.poolguide.app.model.BallKind
import com.poolguide.app.model.DetectedBall
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class FrameDetector {
    data class Detection(val quad: PoolVisionAndTrajectoryEngine.Quad?, val balls: List<DetectedBall>)
    private data class Sample(val x:Int,val y:Int,val color:Int)

    fun detect(bitmap: Bitmap): Detection {
        val w=bitmap.width; val h=bitmap.height
        val stride=max(4,min(w,h)/90)
        var minX=w; var minY=h; var maxX=0; var maxY=0; var felt=0
        val samples=ArrayList<Sample>()
        val feltPoints=ArrayList<PointF>()
        var y=0
        while(y<h) {
            var x=0
            while(x<w) {
                val c=bitmap.getPixel(x,y)
                if (isFelt(c)) {
                    minX=min(minX,x); minY=min(minY,y); maxX=max(maxX,x); maxY=max(maxY,y); felt++
                    feltPoints.add(PointF(x.toFloat(),y.toFloat()))
                }
                samples.add(Sample(x,y,c))
                x+=stride
            }
            y+=stride
        }
        if (felt < 80 || maxX-minX < w*.25f || maxY-minY < h*.18f) return Detection(null, emptyList())
        // Estimate the four perspective corners from the felt boundary's diagonal extrema.
        // This is more faithful than an axis-aligned rectangle for a rotated game table.
        val tl=feltPoints.minByOrNull { it.x+it.y } ?: PointF(minX.toFloat(),minY.toFloat())
        val tr=feltPoints.maxByOrNull { it.x-it.y } ?: PointF(maxX.toFloat(),minY.toFloat())
        val br=feltPoints.maxByOrNull { it.x+it.y } ?: PointF(maxX.toFloat(),maxY.toFloat())
        val bl=feltPoints.minByOrNull { it.x-it.y } ?: PointF(minX.toFloat(),maxY.toFloat())
        val quad=PoolVisionAndTrajectoryEngine.Quad(tl,tr,br,bl)
        val candidates=samples.filter { s ->
            s.x in minX..maxX && s.y in minY..maxY && !isFelt(s.color) && isBallLike(s.color)
        }
        val cell=max(7,stride*3)
        val groups=candidates.groupBy { Pair(it.x/cell,it.y/cell) }.values
        val balls=groups.mapNotNull { group ->
            if(group.size < 2) return@mapNotNull null
            val cx=group.map{it.x}.average().toFloat(); val cy=group.map{it.y}.average().toFloat()
            val radius=(sqrt(group.size.toFloat())*stride*.55f).coerceIn(5f,20f)
            val colors=group.map{it.color}
            val bright=colors.count{Color.red(it)>205 && Color.green(it)>205 && Color.blue(it)>205}.toFloat()/colors.size
            val spread=colors.map{max(Color.red(it),max(Color.green(it),Color.blue(it)))-min(Color.red(it),min(Color.green(it),Color.blue(it)))}.average()
            val kind=when { bright>.72f -> BallKind.CUE; spread>70.0 -> BallKind.STRIPED; else -> BallKind.SOLID }
            DetectedBall(PointF(cx,cy),radius,kind,(group.size/12f).coerceIn(.25f,.9f))
        }.filter { it.radius in 5f..20f }.take(24)
        return Detection(quad,balls)
    }

    fun screenToNormalizedTable(screen: PointF, q: PoolVisionAndTrajectoryEngine.Quad): PointF? {
        var u=.5f; var v=.5f
        repeat(12) {
            val p=bilinear(u,v,q)
            val du=bilinear(u+.001f,v,q); val dv=bilinear(u,v+.001f,q)
            val ex=screen.x-p.x; val ey=screen.y-p.y
            val ax=(du.x-p.x)/.001f; val ay=(du.y-p.y)/.001f
            val bx=(dv.x-p.x)/.001f; val by=(dv.y-p.y)/.001f
            val det=ax*by-ay*bx
            if(abs(det)<.0001f) return null
            val stepU=(ex*by-ey*bx)/det
            val stepV=(ey*ax-ex*ay)/det
            u=(u+stepU).coerceIn(-.2f,1.2f); v=(v+stepV).coerceIn(-.2f,1.2f)
        }
        return if(u in 0f..1f && v in 0f..1f) PointF(u,v) else null
    }

    private fun bilinear(u:Float,v:Float,q:PoolVisionAndTrajectoryEngine.Quad):PointF {
        val top=PointF(q.tl.x+(q.tr.x-q.tl.x)*u,q.tl.y+(q.tr.y-q.tl.y)*u)
        val bottom=PointF(q.bl.x+(q.br.x-q.bl.x)*u,q.bl.y+(q.br.y-q.bl.y)*u)
        return PointF(top.x+(bottom.x-top.x)*v,top.y+(bottom.y-top.y)*v)
    }
    private fun isFelt(c:Int):Boolean {
        val r=Color.red(c); val g=Color.green(c); val b=Color.blue(c)
        return (g>r*1.12 && g>b*.88 && g>45) || (b>r*1.12 && b>g*.88 && b>48)
    }
    private fun isBallLike(c:Int):Boolean {
        val r=Color.red(c); val g=Color.green(c); val b=Color.blue(c)
        return max(r,max(g,b))>145 && (max(r,max(g,b))-min(r,min(g,b))>35 || min(r,min(g,b))>190)
    }
}

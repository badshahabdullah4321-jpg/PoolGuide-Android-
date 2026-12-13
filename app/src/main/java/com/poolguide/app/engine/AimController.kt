package com.poolguide.app.engine

import android.graphics.PointF
import com.poolguide.app.model.AimGuidance
import com.poolguide.app.model.BallKind
import com.poolguide.app.model.FrameOverlayState
import com.poolguide.app.model.TableState
import kotlin.math.abs
import kotlin.math.hypot

class AimController(
    private val detector: FrameDetector = FrameDetector(),
    private val geometry: PoolVisionAndTrajectoryEngine = PoolVisionAndTrajectoryEngine()
) {
    fun process(bitmap: android.graphics.Bitmap): FrameOverlayState {
        val detection=detector.detect(bitmap)
        val quad=geometry.updateCorners(detection.quad) ?: return FrameOverlayState(statusText="Finding stable table…")
        val cue=detection.balls.filter{it.kind==BallKind.CUE}.minByOrNull{it.radius} ?: return FrameOverlayState(TableState.CONFIRMED,"Cue ball not found")
        val targets=detection.balls.filter{it.kind!=BallKind.CUE}
        if(targets.isEmpty()) return FrameOverlayState(TableState.CONFIRMED,"Waiting for target balls")
        val cueN=detector.screenToNormalizedTable(cue.center,quad) ?: return FrameOverlayState(TableState.CONFIRMED,"Calibrating table")
        val target=targets.minByOrNull { ball ->
            val n=detector.screenToNormalizedTable(ball.center,quad) ?: PointF(2f,2f)
            val dist=hypot(n.x-cueN.x,n.y-cueN.y)
            val pocketScore=geometry.pockets.minOf{p -> absAnglePenalty(n,cueN,p)}
            dist + pocketScore*.35f
        } ?: return FrameOverlayState(TableState.CONFIRMED,"Waiting for target")
        val targetN=detector.screenToNormalizedTable(target.center,quad) ?: return FrameOverlayState(TableState.CONFIRMED)
        val dx=targetN.x-cueN.x; val dy=targetN.y-cueN.y
        val len=hypot(dx,dy).coerceAtLeast(.001f)
        val ux=dx/len; val uy=dy/len
        val impactN=PointF(targetN.x-ux*.035f,targetN.y-uy*.035f)
        val pocket=geometry.pockets.minByOrNull{p->hypot(p.x-targetN.x,p.y-targetN.y)}!!
        val pocketAligned=absAnglePenalty(targetN,cueN,pocket)<.28f
        val primaryN=geometry.reflectPath(targetN,pocket)
        val alternatePocket=geometry.pockets.filter{it!=pocket}.minByOrNull{hypot(it.x-targetN.x,it.y-targetN.y)}!!
        val alternateN=geometry.reflectPath(targetN,alternatePocket)
        val cueBounceN=listOf(cueN)+geometry.traceRailBounces(impactN,PointF(ux,uy),2)
        fun map(points:List<PointF>)=points.map{geometry.tableToScreen(it,quad)}
        val guidance=AimGuidance(
            cueStartScreen=cue.center,
            targetCenterScreen=target.center,
            impactPointScreen=geometry.tableToScreen(impactN,quad),
            cueLineScreen=listOf(cue.center,geometry.tableToScreen(impactN,quad)),
            cueBounceScreen=map(cueBounceN),
            targetPathScreen=map(primaryN),
            altTargetPathScreen=map(alternateN),
            pocketLikely=pocketAligned
        )
        return FrameOverlayState(TableState.CONFIRMED,"Aim guide active",guidance,target.center)
    }

    private fun absAnglePenalty(target:PointF,cue:PointF,pocket:PointF):Float {
        val ax=target.x-cue.x; val ay=target.y-cue.y
        val bx=pocket.x-target.x; val by=pocket.y-target.y
        val al=hypot(ax,ay).coerceAtLeast(.001f); val bl=hypot(bx,by).coerceAtLeast(.001f)
        return (1f-((ax*bx+ay*by)/(al*bl)).coerceIn(-1f,1f))
    }
}

package com.poolguide

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.hypot

/** Bridges live OpenCV detections into the existing 2-D collision and pocket geometry. */
class LiveShotEngine {
 data class ScreenBall(val x:Float,val y:Float,val radius:Float,val brightness:Double)
 data class Segment(val startX:Float,val startY:Float,val endX:Float,val endY:Float)
 data class Analysis(val event:String,val targetBall:Int?,val pocket:Int?,val segments:List<Segment>,val note:String)

 fun analyze(corners:List<TableCalibration.Point>,balls:List<ScreenBall>,cueIndex:Int,
             pockets:List<TableCalibration.Point>,cueAngleDegrees:Float,gridWidth:Int,gridHeight:Int,
             pocketConfidence:List<Float> = List(6){1f}):Analysis? {
  if(corners.size!=4||balls.size<2||cueIndex !in balls.indices||pockets.size!=6||pocketConfidence.size!=6||gridWidth<=0||gridHeight<=0)return null
  val calibration=TableCalibration()
  if(!calibration.calibrate(corners, 2f))return null
  val mapped=balls.map{b->calibration.map(TableCalibration.Point(b.x,b.y))?:return null}
  val cue=mapped[cueIndex]
  val yScale = gridHeight.toFloat() / gridWidth.toFloat()
  fun edgeLength(a:TableCalibration.Point,b:TableCalibration.Point)=sqrt((b.x-a.x)*(b.x-a.x)+( (b.y-a.y)*yScale )*((b.y-a.y)*yScale))
  val screenTableWidth=(edgeLength(corners[0],corners[1])+edgeLength(corners[3],corners[2]))/2f
  if(screenTableWidth<=1e-4f)return null
  val radii=balls.map{(it.radius/screenTableWidth*2f).coerceIn(0.004f,0.12f)}
  val cueBall=ShotPathCalculator.Ball("cue",ShotPathCalculator.Point(cue.x,cue.y),radii[cueIndex])
  val other=mapped.indices.filter{it!=cueIndex}.map{
   ShotPathCalculator.Ball("ball_$it",ShotPathCalculator.Point(mapped[it].x,mapped[it].y),radii[it])
  }
  val rad=Math.toRadians(cueAngleDegrees.toDouble())
  val sx=balls[cueIndex].x+cos(rad).toFloat()/gridWidth
  val sy=balls[cueIndex].y+sin(rad).toFloat()/gridHeight
  val mappedNext=calibration.map(TableCalibration.Point(sx,sy))?:return null
  val dx=mappedNext.x-cue.x;val dy=mappedNext.y-cue.y
  val collision=ShotPathCalculator().calculate(cueBall,other,ShotPathCalculator.Point(dx,dy),
      ShotPathCalculator.TableBounds(0f,0f,2f,1f))
  val pocketCanonical=pockets.map{calibration.map(it)?:return null}
  val planner=PocketShotPlanner()
  var best:Triple<Int,Int,PocketShotPlanner.DirectPlan>?=null
  var bestScore=Float.POSITIVE_INFINITY
  for(ballIndex in mapped.indices){
   if(ballIndex==cueIndex||collision.targetBallId!="ball_$ballIndex")continue
   val objectBall=PocketShotPlanner.Ball(PocketShotPlanner.Point(mapped[ballIndex].x,mapped[ballIndex].y),radii[ballIndex])
   val cueGeom=PocketShotPlanner.Ball(PocketShotPlanner.Point(cue.x,cue.y),radii[cueIndex])
   for(pi in pocketCanonical.indices){
    if(pocketConfidence[pi] < 0.18f)continue
    val p=pocketCanonical[pi]
    val plan=planner.directPocketPlan(objectBall,cueGeom,
       PocketShotPlanner.Pocket(PocketShotPlanner.Point(p.x,p.y),radii[ballIndex]*1.8f))?:continue
    val ghost=plan.ghostBallCenter
    if(ghost.x !in radii[cueIndex]..(2f-radii[cueIndex]) || ghost.y !in radii[cueIndex]..(1f-radii[cueIndex]))continue
    val pathX=p.x-mapped[ballIndex].x;val pathY=p.y-mapped[ballIndex].y
    val pathLength2=pathX*pathX+pathY*pathY
    if(pathLength2<=1e-8f)continue
    val blocked=mapped.indices.any{j->
     if(j==cueIndex||j==ballIndex)false else{
      val ox=mapped[j].x-mapped[ballIndex].x;val oy=mapped[j].y-mapped[ballIndex].y
      val t=((ox*pathX+oy*pathY)/pathLength2).coerceIn(0f,1f)
      val px=mapped[ballIndex].x+t*pathX;val py=mapped[ballIndex].y+t*pathY
      val clearance=radii[j]+radii[ballIndex]*0.8f
      hypot((mapped[j].x-px).toDouble(),(mapped[j].y-py).toDouble())<clearance
     }
    }
    if(blocked)continue
    // Reject a candidate if another ball blocks the cue-to-ghost-ball path.
    val cuePathX=ghost.x-cue.x;val cuePathY=ghost.y-cue.y
    val cuePathLength2=cuePathX*cuePathX+cuePathY*cuePathY
    if(cuePathLength2<=1e-8f)continue
    val cuePathBlocked=mapped.indices.any{j->
     if(j==cueIndex||j==ballIndex)false else{
      val ox=mapped[j].x-cue.x;val oy=mapped[j].y-cue.y
      val t=((ox*cuePathX+oy*cuePathY)/cuePathLength2).coerceIn(0f,1f)
      val px=cue.x+t*cuePathX;val py=cue.y+t*cuePathY
      val clearance=radii[j]+radii[cueIndex]*0.85f
      t>0.02f&&t<0.98f&&hypot((mapped[j].x-px).toDouble(),(mapped[j].y-py).toDouble())<clearance
     }
    }
    if(cuePathBlocked)continue
    val vx=ghost.x-cue.x;val vy=ghost.y-cue.y
    val length=sqrt(vx*vx+vy*vy);if(length<=1e-5f)continue
    val alignment=(vx/length*dx+vy/length*dy)/sqrt(dx*dx+dy*dy).coerceAtLeast(1e-6f)
    val score=(1f-alignment)*4f+length
    if(alignment>0.70f&&score<bestScore){bestScore=score;best=Triple(ballIndex,pi,plan)}
   }
  }
  val segments=ArrayList<Segment>()
  val selected=best
  if(selected!=null){
   val pocket=pocketCanonical[selected.second]
   val ghost=selected.third.ghostBallCenter
   val gs=calibration.unmap(TableCalibration.Point(ghost.x,ghost.y))?:return null
   val ps=calibration.unmap(TableCalibration.Point(pocket.x,pocket.y))?:return null
   segments.add(Segment(balls[cueIndex].x,balls[cueIndex].y,gs.x,gs.y))
   segments.add(Segment(balls[selected.first].x,balls[selected.first].y,ps.x,ps.y))
   return Analysis(collision.event.name,selected.first,selected.second,segments,
      "Direct pocket candidate selected; idealized 2-D geometry only.")
  }
  if(collision.contactPoint!=null){
   val cp=calibration.unmap(TableCalibration.Point(collision.contactPoint.x,collision.contactPoint.y))?:return null
   segments.add(Segment(balls[cueIndex].x,balls[cueIndex].y,cp.x,cp.y))
  }
  return Analysis(collision.event.name,collision.targetBallId?.removePrefix("ball_")?.toIntOrNull(),
      null,segments,"No direct pocket line aligned with cue axis; first collision/cushion estimate only.")
 }

}

package com.poolguide

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Bridges live OpenCV detections into the existing 2-D collision and pocket geometry. */
class LiveShotEngine {
 data class ScreenBall(val x:Float,val y:Float,val radius:Float,val brightness:Double)
 data class Segment(val startX:Float,val startY:Float,val endX:Float,val endY:Float)
 data class Analysis(val event:String,val targetBall:Int?,val pocket:Int?,val segments:List<Segment>,val note:String)

 fun analyze(corners:List<TableCalibration.Point>,balls:List<ScreenBall>,cueIndex:Int,
             pockets:List<TableCalibration.Point>,cueAngleDegrees:Float,gridWidth:Int,gridHeight:Int):Analysis? {
  if(corners.size!=4||balls.size<2||cueIndex !in balls.indices||pockets.size!=6||gridWidth<=0||gridHeight<=0)return null
  val calibration=TableCalibration()
  if(!calibration.calibrate(corners))return null
  val reverse=TableCalibration()
  if(!reverse.calibrate(listOf(TableCalibration.Point(0f,0f),TableCalibration.Point(1f,0f),
      TableCalibration.Point(1f,1f),TableCalibration.Point(0f,1f))))return null
  // Inverse mapping is calculated explicitly below from the four known correspondences.
  val screenFromTable=ScreenToTableInverse(corners)
  val mapped=balls.map{b->calibration.map(TableCalibration.Point(b.x,b.y))?:return null}
  val cue=mapped[cueIndex]
  val screenTableWidth=((corners[1].x-corners[0].x)+(corners[2].x-corners[3].x)).let{abs(it)/2f}
  if(screenTableWidth<=1e-4f)return null
  val radii=balls.map{(it.radius/screenTableWidth).coerceIn(0.002f,0.08f)}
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
      ShotPathCalculator.TableBounds(0f,0f,1f,1f))
  val pocketCanonical=pockets.map{calibration.map(it)?:return null}
  val planner=PocketShotPlanner()
  var best:Triple<Int,Int,PocketShotPlanner.DirectPlan>?=null
  var bestScore=Float.POSITIVE_INFINITY
  for(ballIndex in mapped.indices){
   if(ballIndex==cueIndex)continue
   val objectBall=PocketShotPlanner.Ball(PocketShotPlanner.Point(mapped[ballIndex].x,mapped[ballIndex].y),radii[ballIndex])
   val cueGeom=PocketShotPlanner.Ball(PocketShotPlanner.Point(cue.x,cue.y),radii[cueIndex])
   for(pi in pocketCanonical.indices){
    val p=pocketCanonical[pi]
    val plan=planner.directPocketPlan(objectBall,cueGeom,
       PocketShotPlanner.Pocket(PocketShotPlanner.Point(p.x,p.y),radii[ballIndex]*1.8f))?:continue
    val vx=plan.ghostBallCenter.x-cue.x;val vy=plan.ghostBallCenter.y-cue.y
    val length=sqrt(vx*vx+vy*vy);if(length<=1e-5f)continue
    val alignment=(vx/length*dx+vy/length*dy)/sqrt(dx*dx+dy*dy).coerceAtLeast(1e-6f)
    val score=(1f-alignment)*4f+length
    if(alignment>0.70f&&score<bestScore){bestScore=score;best=Triple(ballIndex,pi,plan)}
   }
  }
  val segments=ArrayList<Segment>()
  val selected=best
  if(selected!=null){
   val obj=mapped[selected.first]
   val pocket=pocketCanonical[selected.second]
   val ghost=selected.third.ghostBallCenter
   val gs=screenFromTable.map(ghost.x,ghost.y)?:return null
   val ps=screenFromTable.map(pocket.x,pocket.y)?:return null
   segments.add(Segment(balls[cueIndex].x,balls[cueIndex].y,gs.x,gs.y))
   segments.add(Segment(balls[selected.first].x,balls[selected.first].y,ps.x,ps.y))
   return Analysis(collision.event.name,selected.first,selected.second,segments,
      "Direct pocket candidate selected; idealized 2-D geometry only.")
  }
  if(collision.contactPoint!=null){
   val cp=screenFromTable.map(collision.contactPoint.x,collision.contactPoint.y)?:return null
   segments.add(Segment(balls[cueIndex].x,balls[cueIndex].y,cp.x,cp.y))
  }
  return Analysis(collision.event.name,collision.targetBallId?.removePrefix("ball_")?.toIntOrNull(),
      null,segments,"No direct pocket line aligned with cue axis; first collision/cushion estimate only.")
 }

 private class ScreenToTableInverse(private val screenCorners:List<TableCalibration.Point>){
  private val forward=TableCalibration()
  init{forward.calibrate(screenCorners)}
  fun map(x:Float,y:Float):TableCalibration.Point? {
   // Newton-free inverse for a projective quadrilateral via a small fixed search is
   // intentionally avoided; use bilinear interpolation as a stable display approximation.
   val topX=screenCorners[0].x*(1-x)+screenCorners[1].x*x
   val topY=screenCorners[0].y*(1-x)+screenCorners[1].y*x
   val botX=screenCorners[3].x*(1-x)+screenCorners[2].x*x
   val botY=screenCorners[3].y*(1-x)+screenCorners[2].y*x
   return TableCalibration.Point(topX*(1-y)+botX*y,topY*(1-y)+botY*y)
  }
 }
}

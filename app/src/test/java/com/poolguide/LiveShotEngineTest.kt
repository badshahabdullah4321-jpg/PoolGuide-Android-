package com.poolguide

import org.junit.Assert.*
import org.junit.Test

class LiveShotEngineTest {
 @Test fun requiresFourCornersSixPocketsAndCueBall(){
  val e=LiveShotEngine()
  assertNull(e.analyze(emptyList(),emptyList(),0,emptyList(),0f,400,200))
 }
 @Test fun returnsSafeAnalysisForAlignedSyntheticSetup(){
  val e=LiveShotEngine()
  val corners=listOf(TableCalibration.Point(.1f,.2f),TableCalibration.Point(.9f,.2f),TableCalibration.Point(.9f,.8f),TableCalibration.Point(.1f,.8f))
  val balls=listOf(
   LiveShotEngine.ScreenBall(.25f,.5f,.012f,245.0),
   LiveShotEngine.ScreenBall(.55f,.5f,.012f,100.0)
  )
  val pockets=listOf(TableCalibration.Point(.1f,.2f),TableCalibration.Point(.5f,.2f),TableCalibration.Point(.9f,.2f),TableCalibration.Point(.9f,.8f),TableCalibration.Point(.5f,.8f),TableCalibration.Point(.1f,.8f))
  val result=e.analyze(corners,balls,0,pockets,0f,400,200)
  assertNotNull(result)
  assertTrue(result!!.event.isNotBlank())
 }
 @Test fun refusesPocketGuideWhenPocketVisualEvidenceIsWeak(){
  val e=LiveShotEngine()
  val corners=listOf(TableCalibration.Point(.1f,.2f),TableCalibration.Point(.9f,.2f),TableCalibration.Point(.9f,.8f),TableCalibration.Point(.1f,.8f))
  val balls=listOf(
   LiveShotEngine.ScreenBall(.25f,.5f,.012f,245.0),
   LiveShotEngine.ScreenBall(.55f,.5f,.012f,100.0)
  )
  val pockets=listOf(TableCalibration.Point(.1f,.2f),TableCalibration.Point(.5f,.2f),TableCalibration.Point(.9f,.2f),TableCalibration.Point(.9f,.8f),TableCalibration.Point(.5f,.8f),TableCalibration.Point(.1f,.8f))
  val result=e.analyze(corners,balls,0,pockets,0f,400,200,List(6){0f})
  assertNotNull(result)
  assertNull(result!!.pocket)
 }

}

package com.poolguide

import org.junit.Assert.*
import org.junit.Test

class CueLineTemporalTrackerTest {
 @Test fun requiresThreeConsistentFrames(){
  val t=CueLineTemporalTracker()
  assertNull(t.update(30f,.8f));assertNull(t.update(32f,.8f))
  val stable=t.update(31f,.8f)
  assertNotNull(stable);assertEquals(31f,stable!!.angleDegrees,1.5f)
 }
 @Test fun handlesWrapAroundAtZero(){
  val t=CueLineTemporalTracker()
  assertNull(t.update(359f,.9f));assertNull(t.update(1f,.9f))
  val stable=t.update(0f,.9f);assertNotNull(stable)
  assertTrue(stable!!.angleDegrees<2f||stable.angleDegrees>358f)
 }
 @Test fun rejectsLowConfidenceAndResets(){
  val t=CueLineTemporalTracker()
  assertNull(t.update(10f,.8f));assertNull(t.update(10f,.4f))
  assertNull(t.update(10f,.8f));assertNull(t.update(10f,.8f))
 }
 @Test fun rejectsSuddenAngleJump(){
  val t=CueLineTemporalTracker()
  assertNull(t.update(10f,.8f));assertNull(t.update(11f,.8f))
  assertNull(t.update(90f,.8f));assertNull(t.update(90f,.8f))
  assertNotNull(t.update(91f,.8f))
 }
}

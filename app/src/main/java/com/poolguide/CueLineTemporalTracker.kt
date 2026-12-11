package com.poolguide

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Circular-angle temporal gate for cue-axis proposals across consecutive live frames. */
class CueLineTemporalTracker(private val requiredFrames:Int=3, private val maxJumpDegrees:Float=16f) {
    data class Stable(val angleDegrees:Float,val confidence:Float,val frames:Int)
    private var sinSum=0.0
    private var cosSum=0.0
    private var count=0
    private var last:Float?=null

    fun update(angleDegrees:Float,confidence:Float):Stable? {
        if(!angleDegrees.isFinite()||!confidence.isFinite()||confidence<0.55f||confidence>1f){reset();return null}
        val normalized=((angleDegrees%360f)+360f)%360f
        val previous=last
        if(previous!=null && angularDistance(previous,normalized)>maxJumpDegrees){reset()}
        val radians=Math.toRadians(normalized.toDouble())
        sinSum+=sin(radians);cosSum+=cos(radians);count++;last=normalized
        if(count<requiredFrames)return null
        val average=((Math.toDegrees(atan2(sinSum,cosSum)).toFloat()%360f)+360f)%360f
        return Stable(average,confidence,count)
    }
    fun reset(){sinSum=0.0;cosSum=0.0;count=0;last=null}
    private fun angularDistance(a:Float,b:Float):Float {
        val d=kotlin.math.abs(((a-b+540f)%360f)-180f);return d
    }
}

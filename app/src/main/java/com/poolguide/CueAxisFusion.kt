package com.poolguide

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Confirms the cue axis only when an image-edge line and shaft-colour trace agree. */
object CueAxisFusion {
    data class Result(val angleDegrees: Float, val confidence: Float)

    fun combine(
        edgeAngleDegrees: Float?,
        edgeConfidence: Float,
        shaftAngleDegrees: Float?,
        shaftConfidence: Float,
        maxDisagreementDegrees: Float = 22f
    ): Result? {
        if (edgeAngleDegrees == null || shaftAngleDegrees == null ||
            !edgeAngleDegrees.isFinite() || !shaftAngleDegrees.isFinite() ||
            !edgeConfidence.isFinite() || !shaftConfidence.isFinite() ||
            edgeConfidence !in 0f..1f || shaftConfidence !in 0f..1f || edgeConfidence < 0.55f || shaftConfidence < 0.55f) return null

        val edge = normalize(edgeAngleDegrees)
        val shaft = normalize(shaftAngleDegrees)
        val difference = kotlin.math.abs(((edge - shaft + 540f) % 360f) - 180f)
        if (difference > maxDisagreementDegrees) return null

        val ew = edgeConfidence.coerceAtLeast(0.01f).toDouble()
        val sw = shaftConfidence.coerceAtLeast(0.01f).toDouble()
        val er = Math.toRadians(edge.toDouble())
        val sr = Math.toRadians(shaft.toDouble())
        val angle = normalize(Math.toDegrees(atan2(sin(er) * ew + sin(sr) * sw,
            cos(er) * ew + cos(sr) * sw)).toFloat())
        val confidence = kotlin.math.sqrt(edgeConfidence * shaftConfidence).coerceIn(0f, 1f)
        return Result(angle, confidence)
    }

    private fun normalize(value: Float): Float = ((value % 360f) + 360f) % 360f
}

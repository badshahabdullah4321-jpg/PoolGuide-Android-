package com.poolguide.app.model

import android.graphics.PointF

enum class TableState { SEARCHING, CONFIRMED }
enum class BallKind { CUE, SOLID, STRIPED }

data class DetectedBall(
    val center: PointF,
    val radius: Float,
    val kind: BallKind,
    val confidence: Float = 0.5f
)

data class AimGuidance(
    val cueStartScreen: PointF,
    val targetCenterScreen: PointF,
    val impactPointScreen: PointF,
    val cueLineScreen: List<PointF>,
    val cueBounceScreen: List<PointF>,
    val targetPathScreen: List<PointF>,
    val altTargetPathScreen: List<PointF>,
    val pocketLikely: Boolean,
    val orangeTargetPathScreen: List<PointF> = emptyList(),
    val deflectionLineScreen: List<PointF> = emptyList()
)

data class FrameOverlayState(
    val tableState: TableState = TableState.SEARCHING,
    val statusText: String = "Aim guide active",
    val guidance: AimGuidance? = null,
    val selectedTarget: PointF? = null
)
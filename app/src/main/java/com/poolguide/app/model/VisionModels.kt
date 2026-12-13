package com.poolguide.app.model

import android.graphics.PointF

enum class TableState {
    UNCONFIRMED,
    CONFIRMED
}

enum class BallKind {
    CUE_WHITE,
    SOLID,
    STRIPED
}

data class PocketAnchor(
    val label: String, // TL, TM, TR, BL, BM, BR
    val screenPos: PointF,
    val tablePos: PointF,
    val confidence: Float
)

data class TableDetectionResult(
    val state: TableState,
    val confidence: Float,
    val cornersScreen: List<PointF>, // TL, TR, BR, BL in screen pixels
    val pockets: List<PocketAnchor>,
    val screenToTableHomography: DoubleArray?, // 3x3 row-major
    val tableToScreenHomography: DoubleArray?, // 3x3 row-major
    val statusMessage: String
)

data class DetectedBall(
    val id: Int,
    val kind: BallKind,
    val screenPos: PointF,
    val tablePos: PointF, // Normalized [0..1, 0..1]
    val screenRadius: Float,
    val confidence: Float
)

data class CueDetection(
    val stickTailScreen: PointF,
    val cueBallScreen: PointF,
    val aimDirTable: PointF, // Unit vector in table space
    val confidence: Float
)

data class ShotGuidance(
    val cueStartScreen: PointF,
    val impactPointScreen: PointF,
    val cueDeflectEndScreen: PointF?,
    val targetBallStartScreen: PointF?,
    val targetTrajectoryScreen: List<PointF>, // Includes cushion bounce if any
    val pocketLikely: Boolean,
    val aimUncertaintyDeg: Float
)

data class FrameOverlayState(
    val tableState: TableState = TableState.UNCONFIRMED,
    val statusText: String = "POOL TABLE NOT CONFIRMED",
    val tableCorners: List<PointF> = emptyList(),
    val pockets: List<PocketAnchor> = emptyList(),
    val balls: List<DetectedBall> = emptyList(),
    val cue: CueDetection? = null,
    val guidance: ShotGuidance? = null
)

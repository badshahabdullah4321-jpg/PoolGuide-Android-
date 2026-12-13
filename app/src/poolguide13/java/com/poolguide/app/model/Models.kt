package com.poolguide.app.model

import android.graphics.PointF

enum class TableState {
    SEARCHING,
    CONFIRMED
}

data class AimGuidance(
    val cueStartScreen: PointF,
    val impactPointScreen: PointF,
    val cuePathScreen: List<PointF> = emptyList(),
    val targetPathScreen: List<PointF> = emptyList(),
    val pocketLikely: Boolean = false
)

data class FrameOverlayState(
    val tableState: TableState = TableState.SEARCHING,
    val statusText: String = "Searching",
    val guidance: AimGuidance? = null
)

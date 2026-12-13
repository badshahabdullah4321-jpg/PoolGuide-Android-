package com.poolguide.app.overlay

import android.content.Context
import android.graphics.*
import android.view.View
import com.poolguide.app.model.FrameOverlayState
import com.poolguide.app.model.TableState

/**
 * Transparent non-touchable overlay focused on clean aim guidance.
 *
 * Keeps detected table/ball/pocket/guidance state untouched while removing
 * heavy table/pocket/ball circles for a clean, playable view.
 */
class AimOverlayView(context: Context) : View(context) {

    @Volatile
    private var state = FrameOverlayState()

    private val cueLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(240, 255, 255, 255)
    }

    private val impactRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.argb(240, 255, 255, 255)
    }

    private val targetPotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5.5f
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(245, 34, 197, 94)
    }

    private val targetMissPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(225, 249, 115, 22)
    }

    private val deflectPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
        strokeCap = Paint.Cap.ROUND
        pathEffect = DashPathEffect(floatArrayOf(12f, 10f), 0f)
        color = Color.argb(195, 226, 232, 240)
    }

    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(180, 15, 23, 42)
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 28f
        typeface = Typeface.DEFAULT_BOLD
    }

    fun updateState(newState: FrameOverlayState) {
        state = newState
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val s = state

        val badgeText = s.statusText
        if (badgeText.isNotBlank()) {
            val textW = textPaint.measureText(badgeText)
            val left = 140f
            val top = 20f
            val right = left + textW + 28f
            val bottom = top + 46f

            canvas.drawRoundRect(
                left, top,
                right, bottom,
                14f, 14f,
                badgeBgPaint
            )

            textPaint.color =
                if (s.tableState == TableState.CONFIRMED) {
                    Color.rgb(74, 222, 128)
                } else {
                    Color.rgb(251, 191, 36)
                }

            canvas.drawText(badgeText, left + 14f, top + 32f, textPaint)
        }

        if (s.tableState != TableState.CONFIRMED) return

        val g = s.guidance ?: return

        canvas.drawLine(
            g.cueStartScreen.x,
            g.cueStartScreen.y,
            g.impactPointScreen.x,
            g.impactPointScreen.y,
            cueLinePaint
        )

        canvas.drawCircle(
            g.impactPointScreen.x,
            g.impactPointScreen.y,
            15f,
            impactRingPaint
        )

        g.cueDeflectEndScreen?.let { endPt ->
            canvas.drawLine(
                g.impactPointScreen.x,
                g.impactPointScreen.y,
                endPt.x,
                endPt.y,
                deflectPaint
            )
        }

        if (g.targetTrajectoryScreen.size >= 2) {
            val paint =
                if (g.pocketLikely) targetPotPaint
                else targetMissPaint

            for (i in 0 until g.targetTrajectoryScreen.size - 1) {
                val a = g.targetTrajectoryScreen[i]
                val b = g.targetTrajectoryScreen[i + 1]

                canvas.drawLine(a.x, a.y, b.x, b.y, paint)
            }
        }
    }
}
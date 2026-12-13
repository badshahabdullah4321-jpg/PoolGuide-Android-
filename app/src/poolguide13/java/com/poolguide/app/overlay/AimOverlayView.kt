package com.poolguide.app.overlay

import android.content.Context
import android.graphics.*
import android.view.View
import com.poolguide.app.model.FrameOverlayState
import com.poolguide.app.model.TableState

/** Clean, non-touchable aim overlay. */
class AimOverlayView(context: Context) : View(context) {

    @Volatile
    private var state = FrameOverlayState()

    private val cuePathPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(245, 255, 255, 255)
    }

    private val impactPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
        color = Color.argb(245, 255, 255, 255)
    }

    private val targetGoodPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(235, 239, 68, 68)
    }

    private val targetAltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(235, 245, 158, 11)
    }

    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(190, 20, 24, 32)
    }

    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 26f
        typeface = Typeface.DEFAULT_BOLD
    }

    fun updateState(newState: FrameOverlayState) {
        state = newState
        postInvalidate()
    }

    private fun drawPolyline(canvas: Canvas, points: List<PointF>, paint: Paint) {
        if (points.size < 2) return
        val path = Path().apply {
            moveTo(points[0].x, points[0].y)
            for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
        }
        canvas.drawPath(path, paint)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = state

        if (s.statusText.isNotBlank()) {
            val w = badgeTextPaint.measureText(s.statusText)
            val left = 24f
            val top = height * 0.52f
            val right = left + w + 28f
            val bottom = top + 44f
            canvas.drawRoundRect(left, top, right, bottom, 12f, 12f, badgeBgPaint)
            badgeTextPaint.color = if (s.tableState == TableState.CONFIRMED) {
                Color.rgb(134, 239, 172)
            } else {
                Color.rgb(253, 224, 71)
            }
            canvas.drawText(s.statusText, left + 14f, top + 30f, badgeTextPaint)
        }

        if (s.tableState != TableState.CONFIRMED) return
        val g = s.guidance ?: return

        if (g.cuePathScreen.size >= 2) {
            drawPolyline(canvas, g.cuePathScreen, cuePathPaint)
        } else {
            canvas.drawLine(
                g.cueStartScreen.x, g.cueStartScreen.y,
                g.impactPointScreen.x, g.impactPointScreen.y,
                cuePathPaint
            )
        }

        canvas.drawCircle(g.impactPointScreen.x, g.impactPointScreen.y, 14f, impactPaint)

        if (g.targetPathScreen.size >= 2) {
            drawPolyline(canvas, g.targetPathScreen, if (g.pocketLikely) targetGoodPaint else targetAltPaint)
        }
    }
}

package com.poolguide.app.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.view.View
import com.poolguide.app.model.FrameOverlayState

class AimOverlayView(context: Context) : View(context) {
    @Volatile private var frameState = FrameOverlayState()
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3.2f; strokeCap = Paint.Cap.ROUND; color = Color.WHITE }
    private val thinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.2f; strokeCap = Paint.Cap.ROUND; color = Color.WHITE }
    private val redPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; strokeCap = Paint.Cap.ROUND; color = Color.rgb(239,68,68) }
    private val bluePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f; strokeCap = Paint.Cap.ROUND; color = Color.rgb(37,99,235) }
    private val yellowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f; strokeCap = Paint.Cap.ROUND; color = Color.rgb(234,179,8) }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(205,18,18,22); style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 25f; typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL) }
    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2.5f }

    fun render(state: FrameOverlayState) { frameState = state; postInvalidateOnAnimation() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val g = frameState.guidance
        if (g != null) {
            drawPolyline(canvas, g.cueLineScreen, linePaint)
            drawPolyline(canvas, g.cueBounceScreen, thinPaint)
            drawPolyline(canvas, g.targetPathScreen, redPaint)
            drawPolyline(canvas, g.altTargetPathScreen, if (g.pocketLikely) bluePaint else yellowPaint)
            canvas.drawCircle(g.impactPointScreen.x, g.impactPointScreen.y, 13f, circlePaint)
            canvas.drawCircle(g.targetCenterScreen.x, g.targetCenterScreen.y, 16f, circlePaint)
        }
        val left = 24f
        val top = height * 0.52f
        val text = "Aim guide active"
        val padX = 18f
        val padY = 12f
        val w = textPaint.measureText(text) + padX * 2
        val h = textPaint.textSize + padY * 2
        canvas.drawRoundRect(RectF(left, top, left + w, top + h), 18f, 18f, badgePaint)
        canvas.drawText(text, left + padX, top + padY + textPaint.textSize * .78f, textPaint)
    }

    private fun drawPolyline(canvas: Canvas, points: List<PointF>, paint: Paint) {
        if (points.size < 2) return
        val path = Path().apply {
            moveTo(points.first().x, points.first().y)
            points.drop(1).forEach { lineTo(it.x, it.y) }
        }
        canvas.drawPath(path, paint)
    }
}

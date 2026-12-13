package com.poolguide.app.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import com.poolguide.app.model.FrameOverlayState

class AimOverlayView(context: Context) : View(context) {
    @Volatile private var frameState = FrameOverlayState()
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.7f; strokeCap = Paint.Cap.ROUND; color = Color.WHITE }
    private val whiteThin = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.9f; strokeCap = Paint.Cap.ROUND; color = Color.WHITE; alpha = 220 }
    private val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.8f; strokeCap = Paint.Cap.ROUND; color = Color.rgb(245, 70, 70) }
    private val blue = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f; strokeCap = Paint.Cap.ROUND; color = Color.rgb(45, 205, 235) }
    private val orange = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f; strokeCap = Paint.Cap.ROUND; color = Color.rgb(255, 190, 45) }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(218, 16, 18, 22); style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 17f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2.3f }
    private val impactFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(38, 255, 255, 255); style = Paint.Style.FILL }

    fun render(state: FrameOverlayState) { frameState = state; postInvalidateOnAnimation() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val g = frameState.guidance
        if (g != null) {
            drawPolyline(canvas, g.targetPathScreen, red)
            drawPolyline(canvas, g.altTargetPathScreen, blue)
            drawPolyline(canvas, g.orangeTargetPathScreen, orange)
            drawPolyline(canvas, g.cueLineScreen, white)
            drawPolyline(canvas, g.cueBounceScreen, whiteThin)
            drawPolyline(canvas, g.deflectionLineScreen, whiteThin)
            canvas.drawCircle(g.impactPointScreen.x, g.impactPointScreen.y, 13f, impactFill)
            canvas.drawCircle(g.impactPointScreen.x, g.impactPointScreen.y, 13f, circlePaint)
            canvas.drawCircle(g.targetCenterScreen.x, g.targetCenterScreen.y, 16f, circlePaint)
        }

        // Compact fixed-position pill; no table frame, pocket markers or ball rings.
        val left = 24f
        val top = height * .52f
        val text = "Aim guide active"
        val padX = 12f
        val padY = 7f
        val w = textPaint.measureText(text) + padX * 2
        val h = textPaint.textSize + padY * 2
        canvas.drawRoundRect(RectF(left, top, left + w, top + h), h * .5f, h * .5f, badgePaint)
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
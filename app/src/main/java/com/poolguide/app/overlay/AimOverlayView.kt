package com.poolguide.app.overlay

import android.content.Context
import android.graphics.*
import android.view.View
import com.poolguide.app.model.BallKind
import com.poolguide.app.model.FrameOverlayState
import com.poolguide.app.model.TableState
import kotlin.math.hypot

/**
 * Transparent non-touchable overlay.
 *
 * Keeps detected corners, homography, and pocket anchors untouched while
 * tuning the displayed boundary so it aligns closely with the cushion rails.
 */
class AimOverlayView(context: Context) : View(context) {

    @Volatile
    private var state = FrameOverlayState()

    // Use the detected table coordinates directly; do not artificially expand or shift the frame.
    private val overlayExpansionRatio = 0f

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.argb(170, 56, 189, 248)
    }

    private val pocketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.argb(210, 250, 204, 21)
    }

    private val cueLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        color = Color.argb(235, 255, 255, 255)
    }

    private val targetPotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        color = Color.argb(245, 34, 197, 94)
    }

    private val targetMissPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        color = Color.argb(220, 249, 115, 22)
    }

    private val deflectPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
        pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
        color = Color.argb(190, 148, 163, 184)
    }

    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(185, 15, 23, 42)
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 34f
        typeface = Typeface.DEFAULT_BOLD
    }

    fun updateState(newState: FrameOverlayState) {
        state = newState
        postInvalidate()
    }

    private fun expandOverlayCorners(corners: List<PointF>): List<PointF> {
        if (corners.size != 4) return corners

        val centerX = corners.sumOf { it.x.toDouble() }.toFloat() / 4f
        val centerY = corners.sumOf { it.y.toDouble() }.toFloat() / 4f

        val minX = corners.minOf { it.x }
        val maxX = corners.maxOf { it.x }
        val minY = corners.minOf { it.y }
        val maxY = corners.maxOf { it.y }

        val diagonal = hypot(maxX - minX, maxY - minY)
        val outwardDistance = diagonal * overlayExpansionRatio

        return corners.map { corner ->
            val dx = corner.x - centerX
            val dy = corner.y - centerY
            val distance = hypot(dx, dy)

            if (distance < 0.001f) {
                PointF(corner.x, corner.y)
            } else {
                val scale = outwardDistance / distance
                PointF(corner.x + dx * scale, corner.y + dy * scale)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val s = state

        val badgeText = s.statusText
        val textW = textPaint.measureText(badgeText)

        canvas.drawRoundRect(
            28f, 44f,
            64f + textW, 104f,
            16f, 16f,
            badgeBgPaint
        )

        textPaint.color =
            if (s.tableState == TableState.CONFIRMED) {
                Color.rgb(74, 222, 128)
            } else {
                Color.rgb(251, 191, 36)
            }

        canvas.drawText(badgeText, 46f, 84f, textPaint)

        if (s.tableState != TableState.CONFIRMED) return

        if (s.tableCorners.size == 4) {
            val displayCorners = expandOverlayCorners(s.tableCorners)

            val path = Path().apply {
                moveTo(displayCorners[0].x, displayCorners[0].y)
                lineTo(displayCorners[1].x, displayCorners[1].y)
                lineTo(displayCorners[2].x, displayCorners[2].y)
                lineTo(displayCorners[3].x, displayCorners[3].y)
                close()
            }

            canvas.drawPath(path, borderPaint)
        }

        for (p in s.pockets) {
            if (p.confidence > 0.35f) {
                canvas.drawCircle(
                    p.screenPos.x,
                    p.screenPos.y,
                    18f,
                    pocketPaint
                )
            }
        }

        for (b in s.balls) {
            val ringColor = when (b.kind) {
                BallKind.CUE_WHITE -> Color.CYAN
                BallKind.SOLID -> Color.YELLOW
                BallKind.STRIPED -> Color.MAGENTA
            }

            pocketPaint.color = ringColor

            canvas.drawCircle(
                b.screenPos.x,
                b.screenPos.y,
                b.screenRadius,
                pocketPaint
            )
        }

        pocketPaint.color = Color.argb(210, 250, 204, 21)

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
            16f,
            cueLinePaint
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
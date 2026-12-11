package com.poolguide

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.IBinder
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import kotlin.math.min

/**
 * Optional, non-interactive transparent live-shot overlay.
 * Draws a confidence-gated cue ray and calculated collision/pocket segments.
 */
class GuidelineOverlayService : Service(), android.content.SharedPreferences.OnSharedPreferenceChangeListener {
    private var windowManager: WindowManager? = null
    private var overlayView: GuidelineView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private val prefs by lazy { getSharedPreferences("poolguide", Context.MODE_PRIVATE) }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        overlayView = GuidelineView(this)
        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        try {
            windowManager?.addView(overlayView, layoutParams)
            prefs.registerOnSharedPreferenceChangeListener(this)
            refreshOverlay()
        } catch (_: SecurityException) {
            stopSelf()
        }
    }

    override fun onSharedPreferenceChanged(sharedPreferences: android.content.SharedPreferences?, key: String?) {
        if (key == "overlay_valid" || key == "overlay_x" || key == "overlay_y" ||
            key == "overlay_dx" || key == "overlay_dy" || key == "overlay_segments") refreshOverlay()
    }

    private fun refreshOverlay() {
        val valid = prefs.getBoolean("overlay_valid", false)
        val x = prefs.getFloat("overlay_x", 0f)
        val y = prefs.getFloat("overlay_y", 0f)
        val dx = prefs.getFloat("overlay_dx", 0f)
        val dy = prefs.getFloat("overlay_dy", 0f)
        val segments = prefs.getString("overlay_segments", "") ?: ""
        overlayView?.setGuide(valid, x, y, dx, dy, segments)
    }

    override fun onDestroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(this)
        try { overlayView?.let { windowManager?.removeView(it) } } catch (_: Exception) { }
        overlayView = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private class GuidelineView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var valid = false
        private var x = 0f
        private var y = 0f
        private var dx = 0f
        private var dy = 0f
        private var segments = emptyList<FloatArray>()

        fun setGuide(isValid: Boolean, ballX: Float, ballY: Float, dirX: Float, dirY: Float, rawSegments: String) {
            segments = rawSegments.split(";").mapNotNull { item ->
                val values = item.split(",").mapNotNull { it.toFloatOrNull() }
                if (values.size == 4 && values.all { it.isFinite() }) values.toFloatArray() else null
            }
            valid = isValid
            x = ballX.coerceIn(0f, 1f)
            y = ballY.coerceIn(0f, 1f)
            dx = dirX
            dy = dirY
            postInvalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (!valid && segments.isEmpty()) return
            val startX = x * width
            val startY = y * height
            val magnitude = kotlin.math.sqrt(dx * dx + dy * dy)
            if (valid && magnitude >= 0.001f) {
            // CaptureService expresses both direction components in a common
            // screen-width coordinate system. Convert to physical pixels before
            // drawing so landscape and portrait overlays preserve the true angle.
            val pixelVector = OverlayCoordinateMapper.toScreenPixels(dx, dy, width, height) ?: return
            val pixelMagnitude = kotlin.math.sqrt(
                pixelVector.x * pixelVector.x + pixelVector.y * pixelVector.y
            )
            if (pixelMagnitude < 0.001f) return
            val unitX = pixelVector.x / pixelMagnitude
            val unitY = pixelVector.y / pixelMagnitude
            val length = min(width.toFloat(), height.toFloat()) * 0.48f
            val endX = (startX + unitX * length).coerceIn(0f, width.toFloat())
            val endY = (startY + unitY * length).coerceIn(0f, height.toFloat())
            paint.color = 0xFFFFD54F.toInt()
            paint.strokeWidth = 5f
            paint.style = Paint.Style.STROKE
            canvas.drawLine(startX, startY, endX, endY, paint)
            paint.style = Paint.Style.FILL
            canvas.drawCircle(startX, startY, 10f, paint)
            }
            paint.color = 0xFF40C4FF.toInt()
            paint.strokeWidth = 4f
            paint.style = Paint.Style.STROKE
            for (segment in segments) {
                canvas.drawLine(segment[0] * width, segment[1] * height,
                    segment[2] * width, segment[3] * height, paint)
            }
        }
    }
}

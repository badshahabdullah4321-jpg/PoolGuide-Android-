package com.poolguide.app.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager

/**
 * MediaProjection frame capture. Each callback receives its own Bitmap so the
 * processing worker never reads pixels while the capture thread overwrites them.
 */
class ScreenCaptureManager(
    private val context: Context,
    private val onFrameCaptured: (Bitmap) -> Unit,
    private val onProjectionStopped: () -> Unit = {},
    private val minFrameIntervalMs: Long = 100L
) {
    private val projectionManager =
        context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var lastFrameTimestampMs = 0L
    @Volatile private var stoppedBySystem = false

    fun createCaptureIntent(): Intent = projectionManager.createScreenCaptureIntent()

    @Synchronized
    fun start(resultCode: Int, data: Intent) {
        if (mediaProjection != null) return
        val projection = projectionManager.getMediaProjection(resultCode, data) ?: return
        mediaProjection = projection
        stoppedBySystem = false

        val metrics = getDisplayMetrics()
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val densityDpi = metrics.densityDpi

        val thread = HandlerThread("ScreenCaptureThread").apply { start() }
        val handler = Handler(thread.looper)
        captureThread = thread
        captureHandler = handler

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener({ ir ->
            val image = try { ir.acquireLatestImage() } catch (_: Exception) { null } ?: return@setOnImageAvailableListener
            try {
                val now = SystemClock.elapsedRealtime()
                if (now - lastFrameTimestampMs < minFrameIntervalMs) return@setOnImageAvailableListener
                lastFrameTimestampMs = now
                val bitmap = imageToBitmap(image, width, height) ?: return@setOnImageAvailableListener
                try {
                    onFrameCaptured(bitmap)
                } catch (t: Throwable) {
                    if (!bitmap.isRecycled) bitmap.recycle()
                    throw t
                }
            } finally {
                image.close()
            }
        }, handler)

        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                stoppedBySystem = true
                releaseCaptureResources(stopProjection = false)
                onProjectionStopped()
            }
        }
        projectionCallback = callback
        // Android 14+ requires the callback to be registered before creating the display.
        projection.registerCallback(callback, handler)

        virtualDisplay = projection.createVirtualDisplay(
            "PoolAimCapture", width, height, densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface, null, handler
        )
    }

    private fun imageToBitmap(image: Image, width: Int, height: Int): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        if (pixelStride <= 0) return null
        val rowPadding = rowStride - pixelStride * width
        val paddedWidth = width + rowPadding / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
        return try {
            buffer.rewind()
            padded.copyPixelsFromBuffer(buffer)
            if (paddedWidth == width) padded else Bitmap.createBitmap(padded, 0, 0, width, height)
        } finally {
            // createBitmap(crop) returns a separate bitmap when dimensions differ.
            if (!padded.isRecycled && paddedWidth != width) padded.recycle()
        }
    }

    private fun getDisplayMetrics(): DisplayMetrics {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        return metrics
    }

    @Synchronized
    fun stop() {
        releaseCaptureResources(stopProjection = true)
    }

    @Synchronized
    private fun releaseCaptureResources(stopProjection: Boolean) {
        val projection = mediaProjection
        val callback = projectionCallback
        if (projection != null && callback != null) {
            try { projection.unregisterCallback(callback) } catch (_: Exception) {}
        }
        projectionCallback = null

        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null
        try { imageReader?.setOnImageAvailableListener(null, null) } catch (_: Exception) {}
        try { imageReader?.close() } catch (_: Exception) {}
        imageReader = null

        mediaProjection = null
        if (stopProjection && projection != null && !stoppedBySystem) {
            try { projection.stop() } catch (_: Exception) {}
        }

        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
    }
}

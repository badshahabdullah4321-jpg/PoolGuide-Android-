package com.poolguide.app.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import java.util.concurrent.atomic.AtomicBoolean

class ScreenCaptureManager(
    private val context: Context,
    private val resultCode: Int,
    private val resultData: Intent,
    private val onFrame: (Bitmap) -> Unit,
    private val onStopped: () -> Unit
) {
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private val running = AtomicBoolean(false)
    private var lastFrameAt = 0L

    private val callback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopInternal(false)
            onStopped()
        }
    }

    @Synchronized
    fun start() {
        if (running.get()) return
        try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            val width = metrics.widthPixels
            val height = metrics.heightPixels
            val density = metrics.densityDpi
            require(width > 0 && height > 0) { "Invalid display dimensions" }

            val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mp = manager.getMediaProjection(resultCode, resultData)
                ?: error("MediaProjection consent token was rejected")
            projection = mp

            val captureThread = HandlerThread("PoolAimCapture").also { it.start() }
            thread = captureThread
            val captureHandler = Handler(captureThread.looper)
            handler = captureHandler

            // Android 14+ requires a registered callback before creating the display.
            mp.registerCallback(callback, captureHandler)
            val imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
            reader = imageReader
            running.set(true)
            imageReader.setOnImageAvailableListener({ source ->
                if (!running.get()) {
                    source.acquireLatestImage()?.close()
                    return@setOnImageAvailableListener
                }
                val now = SystemClock.elapsedRealtime()
                if (now - lastFrameAt < 100L) {
                    source.acquireLatestImage()?.close()
                    return@setOnImageAvailableListener
                }
                lastFrameAt = now
                val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener
                var frame: Bitmap? = null
                try {
                    val plane = image.planes[0]
                    val pixelStride = plane.pixelStride
                    val rowPadding = plane.rowStride - pixelStride * width
                    val paddedWidth = width + rowPadding / pixelStride
                    val padded = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
                    padded.copyPixelsFromBuffer(plane.buffer)
                    val output = Bitmap.createBitmap(padded, 0, 0, width, height)
                    if (output !== padded) padded.recycle()
                    frame = output
                    onFrame(output)
                    frame = null // ownership transferred to onFrame
                } catch (_: Throwable) {
                    frame?.recycle()
                } finally {
                    image.close()
                }
            }, captureHandler)

            virtualDisplay = mp.createVirtualDisplay(
                "PoolAimGuideCapture", width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.surface, null, captureHandler
            ) ?: error("Unable to create screen capture display")
        } catch (failure: Throwable) {
            stopInternal(true)
            throw failure
        }
    }

    fun stop() = stopInternal(true)

    @Synchronized
    private fun stopInternal(stopProjection: Boolean) {
        running.set(false)
        try { reader?.setOnImageAvailableListener(null, null) } catch (_: Throwable) {}
        try { virtualDisplay?.release() } catch (_: Throwable) {}
        virtualDisplay = null
        try { reader?.close() } catch (_: Throwable) {}
        reader = null

        val mp = projection
        projection = null
        if (mp != null) {
            try { mp.unregisterCallback(callback) } catch (_: Throwable) {}
            if (stopProjection) try { mp.stop() } catch (_: Throwable) {}
        }
        try { thread?.quitSafely() } catch (_: Throwable) {}
        thread = null
        handler = null
    }
}

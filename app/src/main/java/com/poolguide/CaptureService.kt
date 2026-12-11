package com.poolguide

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

class CaptureService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "poolguide_capture"
        private const val NOTIFICATION_ID = 41
    }

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val processing = AtomicBoolean(false)
    private var lastFrameAt = 0L

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        thread = HandlerThread("PoolGuideCapture").also { it.start() }
        handler = Handler(thread!!.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val data = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                   else intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        if (data == null || resultCode == 0) {
            stopSelf()
            return START_NOT_STICKY
        }
        getSharedPreferences("poolguide", MODE_PRIVATE).edit()
            .putString("last_result", "Starting screen capture… waiting for first frame.")
            .apply()
        try {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, data)
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
            val width = metrics.widthPixels
            val height = metrics.heightPixels
            val density = metrics.densityDpi
            reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            reader?.setOnImageAvailableListener({ source ->
                val now = System.currentTimeMillis()
                if (now - lastFrameAt < 350 || !processing.compareAndSet(false, true)) {
                    source.acquireLatestImage()?.close()
                    return@setOnImageAvailableListener
                }
                lastFrameAt = now
                var image: Image? = null
                try {
                    image = source.acquireLatestImage()
                    if (image != null) {
                        val result = detectCandidates(image!!)
                        getSharedPreferences("poolguide", MODE_PRIVATE).edit().putString("last_result", result).apply()
                    }
                } catch (e: Exception) {
                    getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                        .putString("last_result", "Frame processing error: ${e.javaClass.simpleName}: ${e.message ?: "no details"}")
                        .apply()
                } finally {
                    image?.close()
                    processing.set(false)
                }
            }, handler)
            virtualDisplay = projection?.createVirtualDisplay(
                "PoolGuideScreen", width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader?.surface, null, handler
            )
            if (virtualDisplay == null) {
                getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                    .putString("last_result", "Capture failed: Android did not create the virtual display.")
                    .apply()
                stopSelf()
            }
        } catch (e: Exception) {
            getSharedPreferences("poolguide", MODE_PRIVATE).edit()
                .putString("last_result", "Capture startup failed: ${e.javaClass.simpleName}: ${e.message ?: "no details"}")
                .apply()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun detectCandidates(image: Image): String {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val width = image.width
        val height = image.height
        val paddedWidth = width + (rowStride - pixelStride * width) / pixelStride
        val bitmap = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(buffer)
        val step = max(3, max(width, height) / 320)
        var green = 0
        var pale = 0
        var samples = 0
        var y = 0
        while (y < height) {
            var x = 0
            while (x < width) {
                val c = bitmap.getPixel(x, y)
                val r = (c shr 16) and 255
                val g = (c shr 8) and 255
                val b = c and 255
                if (g > r * 1.12 && g > b * 1.05 && g in 45..220) green++
                if (r > 205 && g > 205 && b > 195 && max(r, max(g, b)) - min(r, min(g, b)) < 45) pale++
                samples++
                x += step
            }
            y += step
        }
        bitmap.recycle()
        val greenRatio = if (samples == 0) 0.0 else green.toDouble() / samples
        val paleRatio = if (samples == 0) 0.0 else pale.toDouble() / samples
        return "Frame ${width}x${height} | green ${(greenRatio * 100).toInt()}% | bright neutral ${(paleRatio * 100).toInt()}% (candidate signal only; not ball identification)"
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "PoolGuide screen capture", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID).setContentTitle("PoolGuide is detecting")
                .setContentText("Local screen analysis is active").setSmallIcon(android.R.drawable.ic_menu_search).build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this).setContentTitle("PoolGuide is detecting")
                .setContentText("Local screen analysis is active").setSmallIcon(android.R.drawable.ic_menu_search).build()
        }
    }

    override fun onDestroy() {
        virtualDisplay?.release()
        reader?.close()
        projection?.stop()
        thread?.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

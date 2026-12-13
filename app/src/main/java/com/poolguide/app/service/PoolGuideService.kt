package com.poolguide.app.service

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.WindowManager
import com.poolguide.app.model.FrameOverlayState
import com.poolguide.app.overlay.AimOverlayView
import com.poolguide.app.physics.BilliardsPhysicsEngine
import com.poolguide.app.tracking.KalmanBallTracker
import com.poolguide.app.vision.BallAndCueDetector
import com.poolguide.app.vision.TableGeometryDetector
import org.opencv.core.CvType
import org.opencv.core.Mat
import java.util.concurrent.atomic.AtomicBoolean

class PoolGuideService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    private lateinit var windowManager: WindowManager
    private var overlayView: AimOverlayView? = null

    private val tableDetector = TableGeometryDetector()
    private lateinit var ballAndCueDetector: BallAndCueDetector
    private val tracker = KalmanBallTracker()
    private val physicsEngine = BilliardsPhysicsEngine()

    private val isProcessing = AtomicBoolean(false)
    private var lastProcessedMs = 0L
    private val minFrameIntervalMs = 66L

    private var screenW = 1080
    private var screenH = 2400
    private var procW = 640
    private var procH = 360

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        ballAndCueDetector = BallAndCueDetector(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (data != null) {
                    startForegroundProjection(code, data)
                }
            }
            ACTION_STOP -> {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundProjection(resultCode: Int, resultData: Intent) {
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("PoolGuide Active")
            .setContentText("Analyzing live table geometry")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }

        setupOverlay()

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        screenW = metrics.widthPixels
        screenH = metrics.heightPixels

        val scale = 640f / maxOf(screenW, screenH).toFloat()
        // Keep the virtual-display aspect ratio identical to the physical screen.
        // A 320px minimum on portrait phones widened the capture and shifted overlay geometry.
        procW = (screenW * scale).toInt().coerceAtLeast(2)
        procH = (screenH * scale).toInt().coerceAtLeast(2)

        captureThread = HandlerThread("PoolGuideVisionThread").apply { start() }
        captureHandler = Handler(captureThread!!.looper)

        val pm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = pm.getMediaProjection(resultCode, resultData)

        mediaProjection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                cleanupProjection()
                stopSelf()
            }
        }, captureHandler)

        imageReader = ImageReader.newInstance(procW, procH, PixelFormat.RGBA_8888, 2)
        imageReader?.setOnImageAvailableListener({ reader ->
            val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val now = SystemClock.elapsedRealtime()
                if (now - lastProcessedMs < minFrameIntervalMs || !isProcessing.compareAndSet(false, true)) {
                    return@setOnImageAvailableListener
                }
                lastProcessedMs = now

                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * procW

                val fullMat = Mat(procH, procW + rowPadding / pixelStride, CvType.CV_8UC4)
                fullMat.put(0, 0, ByteArray(buffer.remaining()).also { buffer.get(it) })
                val rgbaMat = fullMat.submat(0, procH, 0, procW)

                val scaleX = screenW.toFloat() / procW.toFloat()
                val scaleY = screenH.toFloat() / procH.toFloat()

                val tableResult = tableDetector.detect(rgbaMat, scaleX, scaleY)
                val (rawBalls, rawCue) = ballAndCueDetector.detectBallsAndCue(rgbaMat, tableResult, scaleX, scaleY)
                val (trackedBalls, trackedCue) = tracker.update(rawBalls, rawCue)
                val guidance = physicsEngine.calculateShot(tableResult, trackedBalls, trackedCue)

                overlayView?.updateState(
                    FrameOverlayState(
                        tableState = tableResult.state,
                        statusText = tableResult.statusMessage,
                        tableCorners = tableResult.cornersScreen,
                        pockets = tableResult.pockets,
                        balls = trackedBalls,
                        cue = trackedCue,
                        guidance = guidance
                    )
                )

                rgbaMat.release()
                fullMat.release()
            } finally {
                image.close()
                isProcessing.set(false)
            }
        }, captureHandler)

        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "PoolGuideCapture",
            procW,
            procH,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            captureHandler
        )
    }

    private fun setupOverlay() {
        if (overlayView != null) return
        val view = AimOverlayView(this)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        windowManager.addView(view, params)
        overlayView = view
    }

    private fun cleanupProjection() {
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        mediaProjection?.stop()
        mediaProjection = null
        captureThread?.quitSafely()
        captureThread = null
    }

    override fun onDestroy() {
        cleanupProjection()
        overlayView?.let { windowManager.removeView(it) }
        overlayView = null
        ballAndCueDetector.close()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "PoolGuide Overlay Service",
            NotificationManager.IMPORTANCE_LOW
        )
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(channel)
    }

    companion object {
        const val ACTION_START = "com.poolguide.app.START"
        const val ACTION_STOP = "com.poolguide.app.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "poolguide_capture_channel"
        private const val NOTIF_ID = 7001
    }
}
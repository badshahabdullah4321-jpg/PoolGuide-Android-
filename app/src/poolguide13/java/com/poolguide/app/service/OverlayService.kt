package com.poolguide.app.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.WindowManager
import com.poolguide.app.capture.ScreenCaptureManager
import com.poolguide.app.engine.AimController
import com.poolguide.app.overlay.AimOverlayView
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class OverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var overlayView: AimOverlayView? = null
    private var aimController: AimController? = null
    private var captureManager: ScreenCaptureManager? = null
    private val workerExecutor = Executors.newSingleThreadExecutor()
    private val isProcessing = AtomicBoolean(false)

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        setupOverlayWindow()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_CAPTURE -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_DATA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_DATA_INTENT)
                }
                if (resultCode == Activity.RESULT_OK && data != null) startScreenCapture(resultCode, data)
            }
            ACTION_STOP -> {
                stopScreenCapture()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun startScreenCapture(resultCode: Int, data: Intent) {
        if (captureManager != null) return
        val manager = ScreenCaptureManager(
            context = this,
            onFrameCaptured = { bitmap ->
                val controller = aimController
                if (controller == null || !isProcessing.compareAndSet(false, true)) {
                    if (!bitmap.isRecycled) bitmap.recycle()
                } else {
                    try {
                        workerExecutor.execute {
                            try {
                                controller.processFrame(bitmap)
                            } catch (_: Throwable) {
                                // Keep the live capture service alive after a bad frame.
                            } finally {
                                if (!bitmap.isRecycled) bitmap.recycle()
                                isProcessing.set(false)
                            }
                        }
                    } catch (_: Throwable) {
                        if (!bitmap.isRecycled) bitmap.recycle()
                        isProcessing.set(false)
                    }
                }
            },
            onProjectionStopped = {
                stopScreenCapture()
                stopSelf()
            }
        )
        captureManager = manager
        try {
            manager.start(resultCode, data)
        } catch (t: Throwable) {
            captureManager = null
            manager.stop()
            stopSelf()
            throw t
        }
    }

    private fun stopScreenCapture() {
        val manager = captureManager
        captureManager = null
        manager?.stop()
        aimController?.clearGuidance()
    }

    private fun setupOverlayWindow() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val view = AimOverlayView(this)
        val controller = AimController(view)
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType, flags, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        wm.addView(view, params)
        windowManager = wm
        overlayView = view
        aimController = controller
    }

    private fun startForegroundNotification() {
        val channelId = "pool_aim_overlay_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Aim Overlay Service", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setContentTitle("Aim Guide Active")
            .setContentText("Capturing screen and rendering shot guidance")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        stopScreenCapture()
        overlayView?.let { view ->
            try { windowManager?.removeView(view) } catch (_: Exception) {}
        }
        overlayView = null
        aimController = null
        windowManager = null
        workerExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START_CAPTURE = "com.poolguide.app.service.ACTION_START_CAPTURE"
        const val ACTION_STOP = "com.poolguide.app.service.ACTION_STOP"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_DATA_INTENT = "extra_data_intent"
        private const val NOTIFICATION_ID = 1001
    }
}

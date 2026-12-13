package com.poolguide.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import com.poolguide.app.capture.ScreenCaptureManager
import com.poolguide.app.engine.AimController
import com.poolguide.app.model.FrameOverlayState
import com.poolguide.app.overlay.AimOverlayView
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class OverlayService : Service() {
    companion object {
        const val ACTION_START = "com.poolguide.app.START"
        const val ACTION_STOP = "com.poolguide.app.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL = "pool_aim_overlay"
        private const val NOTIFICATION_ID = 2408
    }

    private var windowManager: WindowManager? = null
    private var overlay: AimOverlayView? = null
    private var capture: ScreenCaptureManager? = null
    private val frameExecutor = Executors.newSingleThreadExecutor()
    private val processing = AtomicBoolean(false)
    private val controller = AimController()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        if (intent?.action != ACTION_START) { stopSelf(); return START_NOT_STICKY }
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return START_NOT_STICKY }
        val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_RESULT_DATA)
        if (code == 0 || data == null) { stopSelf(); return START_NOT_STICKY }
        try {
            createNotificationChannel()
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else startForeground(NOTIFICATION_ID, notification)
            attachOverlay()
            capture = ScreenCaptureManager(this, code, data, { bitmap ->
                if (!processing.compareAndSet(false, true)) {
                    bitmap.recycle()
                } else {
                    try {
                        frameExecutor.execute {
                            try {
                                overlay?.render(controller.process(bitmap))
                            } catch (_: Throwable) {
                            } finally {
                                bitmap.recycle()
                                processing.set(false)
                            }
                        }
                    } catch (_: Throwable) {
                        bitmap.recycle()
                        processing.set(false)
                    }
                }
            }, { stopSelf() }).also { it.start() }
        } catch (_: SecurityException) {
            stopSelf()
        } catch (_: Throwable) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun attachOverlay() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        overlay = AimOverlayView(this)
        val type = if (Build.VERSION.SDK_INT >= 26) LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") LayoutParams.TYPE_PHONE
        val params = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, type,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or
                LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; screenOrientation = -1 }
        windowManager?.addView(overlay, params)
        overlay?.render(FrameOverlayState())
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "Pool aim overlay", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        return builder.setContentTitle("PoolAimGuide active")
            .setContentText("Visual guidance overlay is running")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true).build()
    }

    override fun onDestroy() {
        capture?.stop(); capture = null
        try { overlay?.let { windowManager?.removeView(it) } } catch (_: Throwable) {}
        overlay = null; windowManager = null
        frameExecutor.shutdownNow()
        processing.set(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
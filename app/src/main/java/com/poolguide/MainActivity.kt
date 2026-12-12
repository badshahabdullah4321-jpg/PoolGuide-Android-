package com.poolguide

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.media.projection.MediaProjectionManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity(), SharedPreferences.OnSharedPreferenceChangeListener {
    private lateinit var status: TextView
    private lateinit var prefs: SharedPreferences
    private val requestCapture = 701
    private val requestOverlay = 702

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("poolguide", MODE_PRIVATE)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }
        status = TextView(this).apply {
            textSize = 17f
            text = "POOLGUIDE — LIVE SHOT GUIDELINE\n\n1. Tap START DETECTION.\n2. Allow PoolGuide to display over other apps.\n3. Approve Android screen capture and select 8 Ball Pool (or the full screen if app selection is unavailable).\n4. Return to the game and keep the complete table visible.\n5. Keep the cue ball and cue stick visible while aiming.\n\nThe overlay starts automatically. The yellow cue-direction line and blue shot-path segments appear only after table, cue-ball and cue-axis checks pass. If those checks fail, no guessed guideline is drawn.\n\nSTATUS: Ready."
        }
        val start = Button(this).apply {
            text = "START DETECTION"
            setOnClickListener { startDetectionFlow() }
        }
        val showOverlay = Button(this).apply {
            text = "Enable / show guideline overlay"
            setOnClickListener {
                if (enableGuidelineOverlay()) {
                    status.text = "Guideline overlay is enabled. Start detection and keep the table, cue ball and cue stick visible; the guide appears after visual lock."
                }
            }
        }
        val hideOverlay = Button(this).apply {
            text = "Hide cue guideline overlay"
            setOnClickListener {
                stopService(Intent(this@MainActivity, GuidelineOverlayService::class.java))
                prefs.edit().putBoolean("overlay_requested", false).putBoolean("overlay_valid", false).apply()
                status.text = "Guideline overlay hidden."
            }
        }
        val stop = Button(this).apply {
            text = "Stop detection"
            setOnClickListener {
                stopService(Intent(this@MainActivity, CaptureService::class.java))
                prefs.edit().putBoolean("capture_running", false)
                    .putBoolean("overlay_valid", false)
                    .putString("service_state", "Detection stopped by user.")
                    .putString("last_result", "Detection stopped by user. Tap Start detection to resume.")
                    .apply()
                showLatestResult()
            }
        }
        val backgroundHelp = Button(this).apply {
            text = "Background / battery settings"
            setOnClickListener {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            }
        }
        layout.addView(status)
        layout.addView(start)
        layout.addView(showOverlay)
        layout.addView(hideOverlay)
        layout.addView(stop)
        layout.addView(backgroundHelp)
        setContentView(layout)
        showLatestResult()
    }

    private fun startDetectionFlow() {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            prefs.edit().putBoolean("capture_after_overlay_permission", true).apply()
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                data = Uri.parse("package:$packageName")
            }
            status.text = "Step 1/2: Allow PoolGuide to display over other apps. Return here afterwards; screen capture will then be requested automatically."
            startActivityForResult(intent, requestOverlay)
            return
        }
        enableGuidelineOverlay()
        requestScreenCapture()
    }

    private fun enableGuidelineOverlay(): Boolean {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            prefs.edit().putBoolean("capture_after_overlay_permission", false).apply()
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                data = Uri.parse("package:$packageName")
            }
            status.text = "Allow PoolGuide to display over other apps, then return and tap Start detection."
            startActivityForResult(intent, requestOverlay)
            return false
        }
        startService(Intent(this, GuidelineOverlayService::class.java))
        prefs.edit().putBoolean("overlay_requested", true).apply()
        return true
    }

    private fun requestScreenCapture() {
        status.text = "Step 2/2: Approve screen capture and select 8 Ball Pool (or the full screen). The transparent guideline overlay is already enabled."
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), requestCapture)
    }

    @Deprecated("Deprecated in Android API; retained for compatibility with the current Activity flow")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            requestOverlay -> {
                if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)) {
                    prefs.edit().putBoolean("capture_after_overlay_permission", false).apply()
                    if (enableGuidelineOverlay()) requestScreenCapture()
                } else {
                    prefs.edit().putBoolean("capture_after_overlay_permission", false)
                        .putBoolean("capture_running", false)
                        .putString("service_state", "Overlay permission was not granted.")
                        .putString("last_result", "Detection did not start: allow Display over other apps, then tap Start detection again.")
                        .apply()
                    showLatestResult()
                }
            }
            requestCapture -> {
                if (resultCode == RESULT_OK && data != null) {
                    prefs.edit()
                        .putBoolean("capture_running", false)
                        .putBoolean("overlay_valid", false)
                        .putString("service_state", "Starting screen capture service…")
                        .putString("last_result", "Screen capture permission granted; starting frame capture.")
                        .apply()
                    val serviceIntent = Intent(this, CaptureService::class.java).apply {
                        putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
                        putExtra(CaptureService.EXTRA_RESULT_DATA, data)
                    }
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent)
                        else startService(serviceIntent)
                    } catch (e: Exception) {
                        prefs.edit()
                            .putBoolean("capture_running", false)
                            .putString("service_state", "Capture service could not start.")
                            .putString("last_result", "Capture startup failed: ${e.javaClass.simpleName}: ${e.message ?: "no details"}")
                            .apply()
                        showLatestResult()
                    }
                } else {
                    prefs.edit()
                        .putBoolean("capture_running", false)
                        .putString("service_state", "Screen capture permission was not granted.")
                        .putString("last_result", "Detection did not start: approve Android screen capture and tap Start detection again.")
                        .apply()
                    showLatestResult()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        prefs.registerOnSharedPreferenceChangeListener(this)
        showLatestResult()
    }

    override fun onPause() {
        prefs.unregisterOnSharedPreferenceChangeListener(this)
        super.onPause()
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        if (key == "last_result" || key == "capture_running" || key == "service_state" ||
            key == "overlay_service_running" || key == "overlay_window_attached" ||
            key == "overlay_service_error" || key == "overlay_service_state" || key == "overlay_requested") showLatestResult()
    }

    private fun showLatestResult() {
        val result = prefs.getString("last_result", null)
        val running = prefs.getBoolean("capture_running", false)
        val state = prefs.getString("service_state", "Waiting to start detection.")
        val permission = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)
        val windowAttached = prefs.getBoolean("overlay_window_attached", false)
        val overlayRunning = prefs.getBoolean("overlay_service_running", false)
        val overlayError = prefs.getString("overlay_service_error", "") ?: ""
        val overlayState = when {
            !permission -> "Overlay: PERMISSION OFF — enable Display over other apps."
            windowAttached && overlayRunning -> "Overlay: RUNNING — Android confirms the transparent window is attached."
            overlayError.isNotBlank() -> "Overlay: FAILED — $overlayError"
            prefs.getBoolean("overlay_requested", false) -> "Overlay: START REQUESTED, but window attachment is NOT confirmed yet."
            else -> "Overlay: NOT STARTED."
        }
        val runLabel = if (running) "RUNNING" else "STOPPED / WAITING"
        val resultText = result ?: "No capture result yet. Start detection to begin."
        status.text = "PoolGuide live status\n$runLabel\n$state\n$overlayState\n\n$resultText\n\nOverlay health and shot-guideline detection are separate: a running overlay does not mean the cue line has been detected."
    }
}

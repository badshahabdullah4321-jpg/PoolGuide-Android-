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
        if (key == "last_result" || key == "capture_running" || key == "service_state") showLatestResult()
    }

    private fun showLatestResult() {
        val result = prefs.getString("last_result", null)
        if (!result.isNullOrBlank()) {
            val running = prefs.getBoolean("capture_running", false)
            val state = prefs.getString("service_state", "Waiting to start detection.")
            val overlay = if (prefs.getBoolean("overlay_requested", false)) "Overlay: ENABLED (waiting for visual lock if no line is visible)." else "Overlay: OFF."
            val runLabel = if (running) "RUNNING" else "STOPPED / WAITING"
            status.text = "PoolGuide live status\n$runLabel\n$state\n$overlay\n\n$result\n\nThe guideline is confidence-gated: table, cue ball and cue-axis must be detected before a shot line is drawn."
        }
    }

    @Deprecated("Deprecated by Android; retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == requestCapture && resultCode == RESULT_OK && data != null) {
            val service = Intent(this, CaptureService::class.java).apply {
                putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(CaptureService.EXTRA_RESULT_DATA, data)
            }
            startForegroundService(service)
            status.text = "Screen permission granted. Overlay enabled; waiting for table, cue ball and cue-axis visual lock."
        } else if (requestCode == requestCapture) {
            status.text = "Screen capture permission was not granted. Tap Start detection to try again."
        } else if (requestCode == requestOverlay) {
            val granted = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)
            if (granted) {
                startService(Intent(this, GuidelineOverlayService::class.java))
                prefs.edit().putBoolean("overlay_requested", true).apply()
                val continueToCapture = prefs.getBoolean("capture_after_overlay_permission", false)
                prefs.edit().putBoolean("capture_after_overlay_permission", false).apply()
                if (continueToCapture) {
                    requestScreenCapture()
                } else {
                    status.text = "Guideline overlay enabled. Tap Start detection to begin screen capture and visual detection."
                }
            } else {
                prefs.edit().putBoolean("capture_after_overlay_permission", false).apply()
                status.text = "Overlay permission was not granted. The guideline cannot appear until this permission is enabled."
            }
        }
    }
}

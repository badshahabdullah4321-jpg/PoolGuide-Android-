package com.poolguide

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.media.projection.MediaProjectionManager
import android.media.projection.MediaProjectionConfig
import android.os.Bundle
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
            text = "PoolGuide Phase 1\nReady. Start live detection and allow capture of the entire display so the game remains visible to PoolGuide."
        }
        val start = Button(this).apply {
            text = "Start live detection"
            setOnClickListener {
                prefs.edit().putString("last_result", "Permission requested. Waiting for Android screen-capture approval…").apply()
                val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                // The live guide must see the game even after PoolGuide leaves the foreground.
                // Android 14+ otherwise lets the user choose a single app window, which can
                // result in PoolGuide capturing its own window instead of the game.
                val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                } else {
                    manager.createScreenCaptureIntent()
                }
                startActivityForResult(captureIntent, requestCapture)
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
        val showOverlay = Button(this).apply {
            text = "Show cue guideline overlay"
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this@MainActivity)) {
                    val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivityForResult(intent, requestOverlay)
                } else {
                    startService(Intent(this@MainActivity, GuidelineOverlayService::class.java))
                    prefs.edit().putBoolean("overlay_requested", true).apply()
                    status.text = "Cue-direction overlay enabled. It will appear only when a stable experimental cue line is detected."
                }
            }
        }
        val hideOverlay = Button(this).apply {
            text = "Hide cue guideline overlay"
            setOnClickListener {
                stopService(Intent(this@MainActivity, GuidelineOverlayService::class.java))
                prefs.edit().putBoolean("overlay_requested", false).putBoolean("overlay_valid", false).apply()
            }
        }
        val stop = Button(this).apply {
            text = "Stop detection"
            setOnClickListener {
                stopService(Intent(this@MainActivity, CaptureService::class.java))
                prefs.edit().putBoolean("capture_running", false)
                    .putString("service_state", "Detection stopped by user.")
                    .putString("last_result", "Detection stopped by user. Tap Start live detection to resume.")
                    .apply()
                showLatestResult()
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
            val runLabel = if (running) "RUNNING" else "STOPPED / WAITING"
            status.text = "PoolGuide live status\n$runLabel\n$state\n\n$result\n\nCandidate positions are approximate; cue-ball identity is not confirmed yet."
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
            status.text = "Screen permission granted. Waiting for first captured frame…"
        } else if (requestCode == requestCapture) {
            status.text = "Screen capture permission was not granted."
        } else if (requestCode == requestOverlay) {
            if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)) {
                startService(Intent(this, GuidelineOverlayService::class.java))
                prefs.edit().putBoolean("overlay_requested", true).apply()
                status.text = "Cue-direction overlay enabled. It will appear only when a stable experimental cue line is detected."
            } else {
                status.text = "Overlay permission was not granted. Live detection can still run without the overlay."
            }
        }
    }
}

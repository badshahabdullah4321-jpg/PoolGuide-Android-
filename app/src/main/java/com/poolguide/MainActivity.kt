package com.poolguide

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.Settings
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity(), SharedPreferences.OnSharedPreferenceChangeListener {
    private lateinit var status: TextView
    private lateinit var prefs: SharedPreferences
    private val requestCapture = 701

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("poolguide", MODE_PRIVATE)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }
        status = TextView(this).apply {
            textSize = 17f
            text = "PoolGuide Phase 1\nReady. Tap Start live detection and approve screen capture."
        }
        val start = Button(this).apply {
            text = "Start live detection"
            setOnClickListener {
                prefs.edit().putString("last_result", "Permission requested. Waiting for Android screen-capture approval…").apply()
                val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                startActivityForResult(manager.createScreenCaptureIntent(), requestCapture)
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
        val stop = Button(this).apply {
            text = "Stop detection"
            setOnClickListener {
                stopService(Intent(this@MainActivity, CaptureService::class.java))
                status.text = "Detection stopped."
            }
        }
        layout.addView(status)
        layout.addView(start)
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
        if (key == "last_result") showLatestResult()
    }

    private fun showLatestResult() {
        val result = prefs.getString("last_result", null)
        if (!result.isNullOrBlank()) {
            status.text = "PoolGuide live status\n\n$result\n\nWhite-ball candidate scan is active. Candidate positions are approximate; cue-ball identity is not confirmed yet."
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
        }
    }
}

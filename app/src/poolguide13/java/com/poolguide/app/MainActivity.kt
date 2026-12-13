package com.poolguide.app

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.poolguide.app.service.OverlayService

class MainActivity : ComponentActivity() {

    private lateinit var statusText: TextView
    private lateinit var toggleButton: Button
    private var isRunning = false

    private val projectionManager by lazy {
        getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    }

    private val overlayPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            updateUiState()
            if (hasOverlayPermission() && !isRunning) requestScreenCapturePermission()
        }

    private val screenCaptureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                startCaptureService(result.resultCode, result.data!!)
            } else {
                statusText.text = "Screen capture permission cancelled"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        statusText = TextView(this).apply { textSize = 18f }
        toggleButton = Button(this).apply {
            setOnClickListener {
                if (isRunning) stopCaptureService()
                else if (!hasOverlayPermission()) requestOverlayPermission()
                else requestScreenCapturePermission()
            }
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
            addView(statusText)
            addView(toggleButton)
        }
        setContentView(root)
        updateUiState()
    }

    override fun onResume() {
        super.onResume()
        updateUiState()
    }

    private fun hasOverlayPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)

    private fun requestOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            overlayPermissionLauncher.launch(intent)
        }
    }

    private fun requestScreenCapturePermission() {
        screenCaptureLauncher.launch(projectionManager.createScreenCaptureIntent())
    }

    private fun startCaptureService(resultCode: Int, data: Intent) {
        val intent = Intent(this, OverlayService::class.java).apply {
            action = OverlayService.ACTION_START_CAPTURE
            putExtra(OverlayService.EXTRA_RESULT_CODE, resultCode)
            putExtra(OverlayService.EXTRA_DATA_INTENT, data)
        }
        ContextCompat.startForegroundService(this, intent)
        isRunning = true
        updateUiState()
    }

    private fun stopCaptureService() {
        val intent = Intent(this, OverlayService::class.java).apply {
            action = OverlayService.ACTION_STOP
        }
        startService(intent)
        isRunning = false
        updateUiState()
    }

    private fun updateUiState() {
        val permitted = hasOverlayPermission()
        statusText.text = when {
            !permitted -> "Overlay permission required"
            isRunning -> "Live capture and overlay: Active"
            else -> "Live capture and overlay: Ready"
        }
        toggleButton.text = when {
            !permitted -> "Grant Overlay Permission"
            isRunning -> "Stop Overlay"
            else -> "Start Live Overlay"
        }
    }
}

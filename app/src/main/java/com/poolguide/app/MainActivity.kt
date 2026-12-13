package com.poolguide.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.poolguide.app.service.PoolGuideService
import org.opencv.android.OpenCVLoader

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var projectionManager: MediaProjectionManager

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, PoolGuideService::class.java).apply {
                action = PoolGuideService.ACTION_START
                putExtra(PoolGuideService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(PoolGuideService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            tvStatus.text = "Status: Live Overlay Running — Open 8 Ball Pool"
        } else {
            Toast.makeText(this, "Screen capture permission denied", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val cvLoaded = OpenCVLoader.initLocal()
        tvStatus = findViewById(R.id.tvStatus)
        tvStatus.text = if (cvLoaded) {
            "Status: OpenCV Ready (Color-Agnostic Engine)"
        } else {
            "Status: OpenCV Init Failed"
        }

        projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
        }

        findViewById<MaterialButton>(R.id.btnOverlayPerm).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } else {
                Toast.makeText(this, "Overlay permission already granted", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<MaterialButton>(R.id.btnStartCapture).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Please grant overlay permission first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            projectionLauncher.launch(projectionManager.createScreenCaptureIntent())
        }

        findViewById<MaterialButton>(R.id.btnStopCapture).setOnClickListener {
            val stopIntent = Intent(this, PoolGuideService::class.java).apply {
                action = PoolGuideService.ACTION_STOP
            }
            startService(stopIntent)
            tvStatus.text = "Status: Stopped"
        }
    }
}

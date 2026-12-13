package com.poolguide.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.poolguide.app.service.OverlayService

class MainActivity : ComponentActivity() {
    private var startAfterOverlay=false
    private val projectionLauncher=registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if(result.resultCode==RESULT_OK && result.data!=null) {
            val service=Intent(this,OverlayService::class.java).apply {
                action=OverlayService.ACTION_START
                putExtra(OverlayService.EXTRA_RESULT_CODE,result.resultCode)
                putExtra(OverlayService.EXTRA_RESULT_DATA,result.data)
            }
            ContextCompat.startForegroundService(this,service)
            status?.text="Aim guide active. Open 8 Ball Pool in landscape."
        } else status?.text="Screen capture permission was not granted."
    }
    private var status:TextView?=null

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val layout=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.CENTER
            setPadding(32,32,32,32)
        }
        status=TextView(this).apply {
            text="PoolAimGuide\nVisual-only aim guide. It does not tap, shoot, or control the game."
            textSize=18f; gravity=Gravity.CENTER
        }
        val start=Button(this).apply { text="Start aim guide"; setOnClickListener{requestOverlayThenCapture()} }
        val stop=Button(this).apply { text="Stop overlay"; setOnClickListener {
            stopService(Intent(this@MainActivity,OverlayService::class.java).setAction(OverlayService.ACTION_STOP))
            status?.text="Overlay stopped."
        } }
        layout.addView(status); layout.addView(start); layout.addView(stop)
        setContentView(layout)
    }

    private fun requestOverlayThenCapture() {
        if(Build.VERSION.SDK_INT>=23 && !Settings.canDrawOverlays(this)) {
            startAfterOverlay=true
            val intent=Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:$packageName"))
            startActivity(intent)
            status?.text="Allow Display over other apps, then return here."
            return
        }
        requestScreenCapture()
    }
    override fun onResume() {
        super.onResume()
        if(startAfterOverlay && (Build.VERSION.SDK_INT<23 || Settings.canDrawOverlays(this))) {
            startAfterOverlay=false
            requestScreenCapture()
        }
    }
    private fun requestScreenCapture() {
        val manager=getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(manager.createScreenCaptureIntent())
    }
}

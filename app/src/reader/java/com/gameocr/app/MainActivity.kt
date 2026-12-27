package com.gameocr.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(48), dp(24), dp(24))
        }
        root.addView(TextView(this).apply {
            text = "Novel Screen Reader"
            textSize = 25f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }, matchWrap())
        root.addView(TextView(this).apply {
            text = "Extract text from a novel app screen and read it in a scrollable panel. OCR runs on this device."
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, dp(28))
        }, matchWrap())
        root.addView(Button(this).apply {
            text = "Enable floating reader"
            isAllCaps = false
            setOnClickListener { startReaderFlow() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54)))
        status = TextView(this).apply {
            text = "Overlay and screen capture permissions are required."
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, 0)
        }
        root.addView(status, matchWrap())
        setContentView(root)
    }

    private fun startReaderFlow() {
        if (!Settings.canDrawOverlays(this)) {
            status.text = "Allow display over other apps, then tap this button again."
            startActivityForResult(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
                REQUEST_OVERLAY
            )
            return
        }
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        status.text = "Select Start now in the screen capture dialog."
        startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_PROJECTION)
    }

    @Deprecated("Activity result kept compatible with minimum Android API.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_OVERLAY -> status.text = if (Settings.canDrawOverlays(this)) {
                "Overlay permission granted. Tap the button to continue."
            } else "Overlay permission has not been granted."
            REQUEST_PROJECTION -> {
                if (resultCode == RESULT_OK && data != null) {
                    val serviceIntent = Intent(this, ReaderCaptureService::class.java).apply {
                        putExtra(ReaderCaptureService.EXTRA_RESULT_CODE, resultCode)
                        putExtra(ReaderCaptureService.EXTRA_RESULT_DATA, data)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent)
                    else startService(serviceIntent)
                    status.text = "Reader is active. Return to your novel app and tap the Aa button."
                } else status.text = "Screen capture permission was cancelled."
            }
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )

    companion object {
        private const val REQUEST_OVERLAY = 4101
        private const val REQUEST_PROJECTION = 4102
    }
}

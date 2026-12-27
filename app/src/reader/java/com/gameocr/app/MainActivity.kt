package com.gameocr.app

import android.app.Activity
import android.app.ActivityManager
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
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var startButton: Button
    private lateinit var languageGroup: RadioGroup
    private lateinit var fontValue: TextView
    private lateinit var fontSeek: SeekBar

    private val preferences by lazy { getSharedPreferences(ReaderCaptureService.PREFS_NAME, Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildSettingsScreen()
    }

    private fun buildSettingsScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(24))
        }
        root.addView(TextView(this).apply {
            text = "Novel Screen Reader"
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
        }, matchWrap())
        root.addView(TextView(this).apply {
            text = "Set your reading preferences before opening the floating reader."
            textSize = 15f
            setPadding(0, dp(8), 0, dp(22))
        }, matchWrap())

        root.addView(sectionTitle("READING VOICE"), matchWrap())
        root.addView(TextView(this).apply {
            text = "This controls text-to-speech only. OCR can recognize Indonesian and English text automatically."
            textSize = 13f
            setPadding(0, dp(5), 0, dp(8))
        }, matchWrap())
        languageGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
            addView(RadioButton(this@MainActivity).apply {
                id = ID_INDONESIAN
                text = "Indonesian voice"
                textSize = 15f
            })
            addView(RadioButton(this@MainActivity).apply {
                id = ID_ENGLISH
                text = "English voice"
                textSize = 15f
            })
        }
        root.addView(languageGroup, matchWrap())
        languageGroup.check(
            if (preferences.getString(ReaderCaptureService.PREF_TTS_LANGUAGE, "id") == "en") ID_ENGLISH else ID_INDONESIAN
        )

        root.addView(sectionTitle("TEXT SIZE"), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(20) })
        fontValue = TextView(this).apply { textSize = 14f }
        root.addView(fontValue, matchWrap())
        fontSeek = SeekBar(this).apply {
            max = 24
            progress = (preferences.getInt(ReaderCaptureService.PREF_FONT_SIZE, 20) - 14).coerceIn(0, 24)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    fontValue.text = "${progress + 14} sp"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        fontValue.text = "${fontSeek.progress + 14} sp"
        root.addView(fontSeek, matchWrap())

        root.addView(sectionTitle("HOW TO READ PAGE BY PAGE"), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(20) })
        root.addView(TextView(this).apply {
            text = "Tap Aa to capture the visible page. When the text panel appears, tap Next page to hide the panel. Scroll your novel, then tap Aa again. Your text and voice settings stay selected for the session."
            textSize = 14f
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(0, dp(6), 0, dp(16))
        }, matchWrap())

        startButton = Button(this).apply {
            text = "Start floating reader"
            isAllCaps = false
            textSize = 16f
            setOnClickListener { saveSettings(); startReaderFlow() }
        }
        root.addView(startButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(54)
        ))
        root.addView(Button(this).apply {
            text = "Stop reader completely"
            isAllCaps = false
            setOnClickListener {
                stopReaderService()
                status.text = "Reader stopped. The floating button and capture session have been removed."
                updateStartButton()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)).apply {
            topMargin = dp(8)
        })
        status = TextView(this).apply {
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        }
        root.addView(status, matchWrap())
        setContentView(ScrollView(this).apply { addView(root) })
        updateStartButton()
    }

    private fun saveSettings() {
        preferences.edit()
            .putString(ReaderCaptureService.PREF_TTS_LANGUAGE,
                if (languageGroup.checkedRadioButtonId == ID_ENGLISH) "en" else "id")
            .putInt(ReaderCaptureService.PREF_FONT_SIZE, fontSeek.progress + 14)
            .apply()
    }

    private fun startReaderFlow() {
        if (preferences.getBoolean(ReaderCaptureService.PREF_ACTIVE, false)) {
            status.text = "The floating reader is already active. Stop it before starting a new session."
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            status.text = "Allow display over other apps, return here, then tap Start again."
            startActivityForResult(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
                REQUEST_OVERLAY
            )
            return
        }
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        status.text = "Approve screen capture to start the reader."
        startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_PROJECTION)
    }

    private fun stopReaderService() {
        startService(Intent(this, ReaderCaptureService::class.java).setAction(ReaderCaptureService.ACTION_STOP))
        preferences.edit().putBoolean(ReaderCaptureService.PREF_ACTIVE, false).apply()
    }

    private fun updateStartButton() {
        val manager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val serviceRunning = manager.getRunningServices(Int.MAX_VALUE).any {
            it.service.className == ReaderCaptureService::class.java.name
        }
        val active = serviceRunning && preferences.getBoolean(ReaderCaptureService.PREF_ACTIVE, false)
        if (!serviceRunning && preferences.getBoolean(ReaderCaptureService.PREF_ACTIVE, false)) {
            preferences.edit().putBoolean(ReaderCaptureService.PREF_ACTIVE, false).apply()
        }
        startButton.isEnabled = !active
        startButton.text = if (active) "Floating reader is active" else "Start floating reader"
        if (active) status.text = "Reader is active. Use the floating Aa button, or stop the session here."
        else if (status.text.isBlank()) {
            status.text = "Overlay permission and screen capture approval are required."
        }
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) updateStartButton()
    }

    @Deprecated("Activity result kept compatible with minimum Android API.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_OVERLAY -> status.text = if (Settings.canDrawOverlays(this)) {
                "Permission granted. Tap Start to continue."
            } else "Overlay permission was not granted."
            REQUEST_PROJECTION -> {
                if (resultCode == RESULT_OK && data != null) {
                    val serviceIntent = Intent(this, ReaderCaptureService::class.java).apply {
                        putExtra(ReaderCaptureService.EXTRA_RESULT_CODE, resultCode)
                        putExtra(ReaderCaptureService.EXTRA_RESULT_DATA, data)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent)
                    else startService(serviceIntent)
                    status.text = "Starting reader..."
                } else status.text = "Screen capture permission was cancelled."
            }
        }
    }

    private fun sectionTitle(value: String) = TextView(this).apply {
        text = value
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )

    companion object {
        private const val REQUEST_OVERLAY = 4101
        private const val REQUEST_PROJECTION = 4102
        private const val ID_INDONESIAN = 5101
        private const val ID_ENGLISH = 5102
    }
}

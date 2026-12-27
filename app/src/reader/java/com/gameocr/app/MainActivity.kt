package com.gameocr.app

import android.app.Activity
import android.content.*
import android.graphics.Typeface
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.net.Uri
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences(ReaderCaptureService.PREFS_NAME, Context.MODE_PRIVATE) }
    private lateinit var engineSpinner: Spinner
    private lateinit var languageSpinner: Spinner
    private lateinit var modeGroup: RadioGroup
    private lateinit var fontSeek: SeekBar
    private lateinit var fontValue: TextView
    private lateinit var status: TextView
    private lateinit var engines: List<android.speech.tts.TextToSpeech.EngineInfo>

    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); buildUi() }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(26), dp(22), dp(22))
            setBackgroundColor(0xFFF7F5F0.toInt())
        }
        root.addView(TextView(this).apply {
            text = "Screen Story"; textSize = 30f; setTextColor(0xFF20242B.toInt())
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }, lp())
        root.addView(TextView(this).apply {
            text = "Pembaca novel mengambang"; textSize = 15f; setTextColor(0xFF626873.toInt())
            setPadding(0, dp(4), 0, dp(18))
        }, lp())

        section(root, "MESIN TEXT-TO-SPEECH")
        val probe = android.speech.tts.TextToSpeech(this) {}
        engines = probe.engines
        probe.shutdown()
        engineSpinner = Spinner(this)
        engineSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            engines.map { it.label.ifBlank { it.name } }.ifEmpty { listOf("Default Android TTS") })
        val savedEngine = prefs.getString(ReaderCaptureService.PREF_TTS_ENGINE, "") ?: ""
        engineSpinner.setSelection(engines.indexOfFirst { it.name == savedEngine }.let { if (it < 0) 0 else it })
        root.addView(engineSpinner, lp())

        section(root, "BAHASA SUARA")
        languageSpinner = Spinner(this)
        languageSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listOf("Bahasa Indonesia", "English"))
        languageSpinner.setSelection(if (prefs.getString(ReaderCaptureService.PREF_TTS_LANGUAGE, "id") == "en") 1 else 0)
        root.addView(languageSpinner, lp())
        root.addView(note("Bahasa OCR tetap mendeteksi Indonesia dan Inggris otomatis. Pilihan ini hanya mengatur suara pembaca."), lp())

        section(root, "MODE MEMBACA")
        modeGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        addMode("1. Select Area\nPilih bagian layar yang ingin dibaca.", ReaderCaptureService.MODE_AREA)
        addMode("2. Full Screen\nBaca layar aplikasi tanpa status bar dan navigation bar.", ReaderCaptureService.MODE_FULL)
        addMode("3. Novel Auto Page\nBaca layar, geser ke kiri setelah suara selesai, lalu baca halaman berikutnya.", ReaderCaptureService.MODE_AUTO)
        modeGroup.check(modeId(prefs.getInt(ReaderCaptureService.PREF_MODE, ReaderCaptureService.MODE_AREA)))
        root.addView(modeGroup, lp())
        root.addView(note("Novel Auto Page membutuhkan izin Accessibility agar Screen Story dapat mengirim gesture geser. Aktifkan layanan Screen Story di pengaturan Android."), lp())
        root.addView(Button(this).apply {
            text = "Aktifkan izin gesture otomatis"; isAllCaps = false
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }, LinearLayout.LayoutParams(-1, dp(44)))

        section(root, "UKURAN TEKS")
        fontValue = note("")
        fontSeek = SeekBar(this).apply {
            max = 24
            progress = (prefs.getInt(ReaderCaptureService.PREF_FONT_SIZE, 20) - 14).coerceIn(0, 24)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) { fontValue.text = "${p + 14} sp" }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        fontValue.text = "${fontSeek.progress + 14} sp"
        root.addView(fontValue, lp()); root.addView(fontSeek, lp())

        val start = Button(this).apply {
            text = "Mulai Screen Story"; isAllCaps = false; textSize = 16f
            setOnClickListener { savePrefs(); beginStart() }
        }
        root.addView(start, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(16) })
        root.addView(Button(this).apply {
            text = "Hentikan sesi aktif"; isAllCaps = false
            setOnClickListener { stopService(Intent(this@MainActivity, ReaderCaptureService::class.java)); status.text = "Sesi Screen Story dihentikan." }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        status = note("Pilih mesin suara, bahasa, dan mode sebelum memulai.").apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0) }
        root.addView(status, lp())
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun addMode(label: String, mode: Int) {
        modeGroup.addView(RadioButton(this).apply { id = modeId(mode); text = label; textSize = 14f; setPadding(0, dp(6), 0, dp(6)) }, lp())
    }
    private fun modeId(mode: Int) = 6000 + mode
    private fun section(root: LinearLayout, title: String) {
        root.addView(TextView(this).apply { text = title; textSize = 11f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF40566F.toInt()); setPadding(0, dp(15), 0, dp(5)) }, lp())
    }
    private fun note(value: String) = TextView(this).apply { text = value; textSize = 12f; setTextColor(0xFF68717D.toInt()); setPadding(0, dp(4), 0, dp(8)) }
    private fun savePrefs() {
        val engine = engines.getOrNull(engineSpinner.selectedItemPosition)?.name ?: ""
        val mode = when (modeGroup.checkedRadioButtonId) {
            modeId(ReaderCaptureService.MODE_FULL) -> ReaderCaptureService.MODE_FULL
            modeId(ReaderCaptureService.MODE_AUTO) -> ReaderCaptureService.MODE_AUTO
            else -> ReaderCaptureService.MODE_AREA
        }
        prefs.edit().putString(ReaderCaptureService.PREF_TTS_ENGINE, engine)
            .putString(ReaderCaptureService.PREF_TTS_LANGUAGE, if (languageSpinner.selectedItemPosition == 1) "en" else "id")
            .putInt(ReaderCaptureService.PREF_MODE, mode).putInt(ReaderCaptureService.PREF_FONT_SIZE, fontSeek.progress + 14).apply()
    }
    private fun beginStart() {
        if (!Settings.canDrawOverlays(this)) {
            status.text = "Izinkan Screen Story tampil di atas aplikasi lain, lalu kembali dan tekan Mulai."
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))); return
        }
        if (modeGroup.checkedRadioButtonId == modeId(ReaderCaptureService.MODE_AUTO) && !ReaderGestureService.isEnabled(this)) {
            status.text = "Aktifkan layanan Accessibility Screen Story terlebih dahulu."
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); return
        }
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        status.text = "Izinkan perekaman layar untuk memulai."
        startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_CAPTURE)
    }
    @Deprecated("Legacy result API for minimum SDK")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_CAPTURE) {
            if (resultCode == RESULT_OK && data != null) {
                val i = Intent(this, ReaderCaptureService::class.java).apply {
                    putExtra(ReaderCaptureService.EXTRA_RESULT_CODE, resultCode); putExtra(ReaderCaptureService.EXTRA_RESULT_DATA, data)
                }
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
                status.text = "Screen Story sedang dimulai."
            } else status.text = "Izin perekaman layar dibatalkan."
        }
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun lp() = LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT)
    companion object { private const val REQUEST_CAPTURE = 7101 }
}

class ReaderGestureService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onServiceConnected() { active = this }
    override fun onDestroy() { if (active === this) active = null; super.onDestroy() }
    companion object {
        @Volatile private var active: ReaderGestureService? = null
        fun isEnabled(context: Context): Boolean {
            val expected = ComponentName(context, ReaderGestureService::class.java).flattenToString()
            val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return enabled.split(':').any { it.equals(expected, true) }
        }
        fun swipeLeft(onCompleted:()->Unit,onCancelled:()->Unit): Boolean {
            val s = active ?: return false
            val dm = s.resources.displayMetrics; val y = dm.heightPixels * 0.52f
            val path = Path().apply { moveTo(dm.widthPixels * 0.82f, y); lineTo(dm.widthPixels * 0.18f, y) }
            val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 420)).build()
            return s.dispatchGesture(g, object:AccessibilityService.GestureResultCallback(){
                override fun onCompleted(gestureDescription:GestureDescription?){onCompleted()}
                override fun onCancelled(gestureDescription:GestureDescription?){onCancelled()}
            }, null)
        }
    }
}

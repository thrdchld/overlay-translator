package com.gameocr.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.speech.tts.TextToSpeech
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.Locale

class ReaderCaptureService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var windowManager: WindowManager
    private var projection: MediaProjection? = null
    private var virtualDisplay: android.hardware.display.VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var bubble: TextView? = null
    private var readerPanel: LinearLayout? = null
    private var readerText: TextView? = null
    private var readerPanelAdded = false
    private var captureRequested = false
    private var capturePending = false
    private var processing = false
    private var captureWidth = 0
    private var captureHeight = 0
    private val captureTimeout = Runnable {
        if (captureRequested) {
            captureRequested = false
            capturePending = false
            currentText = "Screen capture timed out. Return to the app and try again."
            showReaderPanel(currentText)
            restoreFloatingButton()
        }
    }
    private var currentText = ""
    private var fontSizeSp = 20f
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var ttsLanguage = Locale("id", "ID")
    private val preferences by lazy { getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        fontSizeSp = preferences.getInt(PREF_FONT_SIZE, 20).toFloat().coerceIn(14f, 38f)
        ttsLanguage = if (preferences.getString(PREF_TTS_LANGUAGE, "id") == "en") Locale.US else Locale("id", "ID")
        tts = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) tts?.setLanguage(ttsLanguage)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_UPDATE_SETTINGS) {
            applySavedSettings()
            return START_NOT_STICKY
        }
        if (projection != null) {
            showFloatingButton()
            return START_NOT_STICKY
        }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val resultData = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultCode == 0 || resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startAsForeground()
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, resultData)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }

                override fun onCapturedContentResize(width: Int, height: Int) {
                    if (Build.VERSION.SDK_INT >= 34) resizeScreenCapture(width, height)
                }
            }, mainHandler)
            startScreenCapture()
            preferences.edit().putBoolean(PREF_ACTIVE, true).apply()
            showFloatingButton()
        } catch (error: Exception) {
            Toast.makeText(this, "Unable to start screen capture: " + (error.message ?: "unknown"), Toast.LENGTH_LONG).show()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun applySavedSettings() {
        fontSizeSp = preferences.getInt(PREF_FONT_SIZE, 20).toFloat().coerceIn(14f, 38f)
        ttsLanguage = if (preferences.getString(PREF_TTS_LANGUAGE, "id") == "en") Locale.US else Locale("id", "ID")
        if (ttsReady) {
            val result = tts?.setLanguage(ttsLanguage) ?: TextToSpeech.ERROR
            if (result < 0) Toast.makeText(this, "The selected TTS voice is not available.", Toast.LENGTH_LONG).show()
        }
        readerText?.textSize = fontSizeSp
    }

    private fun startAsForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else startForeground(NOTIFICATION_ID, notification)
    }

    private fun startScreenCapture() {
        val metrics = resources.displayMetrics
        captureWidth = metrics.widthPixels.coerceAtLeast(1)
        captureHeight = metrics.heightPixels.coerceAtLeast(1)
        imageReader = createImageReader(captureWidth, captureHeight)
        virtualDisplay = projection?.createVirtualDisplay(
            "NovelScreenReader", captureWidth, captureHeight, metrics.densityDpi,
            android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface, null, mainHandler
        )
        if (virtualDisplay == null) {
            throw IllegalStateException("Unable to create the screen capture display.")
        }
    }

    private fun createImageReader(width: Int, height: Int): ImageReader {
        return ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).also { reader ->
            reader.setOnImageAvailableListener({ source ->
                val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener
                if (!captureRequested) {
                    image.close()
                    return@setOnImageAvailableListener
                }
                captureRequested = false
                capturePending = false
                mainHandler.removeCallbacks(captureTimeout)
                val bitmap = imageToBitmap(image)
                image.close()
                if (bitmap != null) {
                    recognize(bitmap)
                } else {
                    currentText = "Unable to capture this screen. Try again, and make sure the app allows screen capture."
                    showReaderPanel(currentText)
                    restoreFloatingButton()
                }
            }, mainHandler)
        }
    }

    private fun resizeScreenCapture(width: Int, height: Int) {
        if (width <= 0 || height <= 0 || (width == captureWidth && height == captureHeight)) return
        val display = virtualDisplay ?: return
        val metrics = resources.displayMetrics
        val previous = imageReader ?: return
        val replacement = try {
            createImageReader(width, height)
        } catch (_: Exception) {
            Toast.makeText(
                this,
                "Unable to prepare the new screen capture size.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val previousWidth = captureWidth
        val previousHeight = captureHeight
        try {
            display.resize(width, height, metrics.densityDpi)
            display.setSurface(replacement.surface)
        } catch (_: Exception) {
            val rollback = runCatching {
                display.resize(previousWidth, previousHeight, metrics.densityDpi)
                display.setSurface(previous.surface)
            }
            runCatching { replacement.setOnImageAvailableListener(null, null) }
            runCatching { replacement.close() }
            if (rollback.isFailure) {
                Toast.makeText(
                    this,
                    "Screen capture could not recover after a display resize. Restart the reader.",
                    Toast.LENGTH_LONG
                ).show()
                stopSelf()
            } else {
                Toast.makeText(
                    this,
                    "Unable to adjust screen capture size. The previous capture size was restored.",
                    Toast.LENGTH_LONG
                ).show()
            }
            return
        }

        imageReader = replacement
        captureWidth = width
        captureHeight = height
        runCatching { previous.setOnImageAvailableListener(null, null) }
        runCatching { previous.close() }
    }

    private fun imageToBitmap(image: Image): Bitmap? {
        var temporaryBitmap: Bitmap? = null
        return try {
            val plane = image.planes.firstOrNull() ?: return null
            val width = image.width
            val height = image.height
            val pixelStride = plane.pixelStride
            if (pixelStride <= 0) return null
            val rowPadding = plane.rowStride - pixelStride * width
            val paddedWidth = width + rowPadding / pixelStride
            val padded = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
            temporaryBitmap = padded
            padded.copyPixelsFromBuffer(plane.buffer)
            val cropped = Bitmap.createBitmap(padded, 0, 0, width, height)
            if (cropped !== padded) padded.recycle()
            temporaryBitmap = null
            cropped
        } catch (_: Exception) {
            temporaryBitmap?.let { if (!it.isRecycled) it.recycle() }
            null
        }
    }

    private fun recognize(bitmap: Bitmap) {
        if (processing) {
            bitmap.recycle()
            restoreFloatingButton()
            return
        }
        processing = true
        try {
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    currentText = result.textBlocks
                        .sortedWith(compareBy({ it.boundingBox?.top ?: 0 }, { it.boundingBox?.left ?: 0 }))
                        .joinToString("\n\n") { it.text.trim() }
                        .trim()
                    if (currentText.isBlank()) currentText = "No readable text was found on this screen."
                    showReaderPanel(currentText)
                }
                .addOnFailureListener { error ->
                    currentText = "OCR failed: " + (error.message ?: "unknown error")
                    showReaderPanel(currentText)
                }
                .addOnCompleteListener {
                    if (!bitmap.isRecycled) bitmap.recycle()
                    processing = false
                    restoreFloatingButton()
                }
        } catch (error: Exception) {
            if (!bitmap.isRecycled) bitmap.recycle()
            processing = false
            currentText = "OCR could not start: " + (error.message ?: "unknown error")
            showReaderPanel(currentText)
            restoreFloatingButton()
        }
    }

    private fun showFloatingButton() {
        if (bubble != null) return
        val size = dp(56)
        val button = TextView(this).apply {
            text = "Aa"
            textSize = 18f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(35, 105, 170))
                setStroke(dp(2), Color.WHITE)
            }
            contentDescription = "Extract text from screen"
        }
        val params = WindowManager.LayoutParams(
            size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(12); y = dp(180) }
        var downX = 0f
        var downY = 0f
        var originX = 0
        var originY = 0
        var dragged = false
        button.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY
                    originX = params.x; originY = params.y
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (kotlin.math.abs(dx) > dp(5) || kotlin.math.abs(dy) > dp(5)) dragged = true
                    if (dragged) {
                        params.x = (originX + dx).coerceAtLeast(0)
                        params.y = (originY + dy).coerceAtLeast(0)
                        runCatching { windowManager.updateViewLayout(button, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> { if (!dragged) captureOnce(); true }
                else -> true
            }
        }
        bubble = button
        runCatching { windowManager.addView(button, params) }.onFailure {
            bubble = null
            Toast.makeText(this, "Unable to display the floating button.", Toast.LENGTH_LONG).show()
            stopSelf()
        }
    }

    private fun captureOnce() {
        if (processing || captureRequested || capturePending) return

        // Arm the one-shot capture before hiding the overlay. Hiding the overlay
        // invalidates the display and can be the only new frame on a static page.
        capturePending = true
        captureRequested = true
        readerPanel?.visibility = View.GONE
        bubble?.visibility = View.INVISIBLE
        mainHandler.removeCallbacks(captureTimeout)
        mainHandler.postDelayed(captureTimeout, 3000L)
    }

    private fun restoreFloatingButton() {
        bubble?.visibility = View.VISIBLE
        if (readerPanelAdded && !currentText.isBlank()) {
            readerPanel?.visibility = View.VISIBLE
        }
    }

    private fun showReaderPanel(text: String) {
        val panel = readerPanel ?: createReaderPanel().also { readerPanel = it }
        readerText?.text = text
        if (!readerPanelAdded) {
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.48f).toInt(),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.BOTTOM }
            runCatching { windowManager.addView(panel, params); readerPanelAdded = true }
                .onFailure { Toast.makeText(this, "Unable to open the reader panel.", Toast.LENGTH_LONG).show() }
        } else panel.visibility = View.VISIBLE
    }

    private fun createReaderPanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.rgb(250, 248, 241))
                cornerRadii = floatArrayOf(dp(18).toFloat(), dp(18).toFloat(), dp(18).toFloat(), dp(18).toFloat(), 0f, 0f, 0f, 0f)
            }
        }
        val toolbar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val firstRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val secondRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        addToolButton(firstRow, "A−") { fontSizeSp = (fontSizeSp - 2f).coerceAtLeast(12f); readerText?.textSize = fontSizeSp }
        addToolButton(firstRow, "A+") { fontSizeSp = (fontSizeSp + 2f).coerceAtMost(36f); readerText?.textSize = fontSizeSp }
        addToolButton(firstRow, "Copy") { copyText() }
        addToolButton(firstRow, "Read") { speakText() }
        addToolButton(secondRow, "Stop audio") { tts?.stop() }
        addToolButton(secondRow, "Next page") { prepareNextPage() }
        addToolButton(secondRow, "Close panel") { closeReaderPanel() }
        addToolButton(secondRow, "End session") { stopSelf() }
        toolbar.addView(firstRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)))
        toolbar.addView(secondRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)))
        panel.addView(toolbar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(92)))

        val scroll = ScrollView(this)
        val textView = TextView(this).apply {
            textSize = fontSizeSp
            setTextColor(Color.rgb(30, 30, 30))
            setTextIsSelectable(true)
            setPadding(dp(4), dp(10), dp(4), dp(24))
            text = "Waiting for OCR results..."
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            setLineSpacing(dp(5).toFloat(), 1.05f)
        }
        readerText = textView
        scroll.addView(textView, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        panel.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        return panel
    }

    private fun addToolButton(row: LinearLayout, label: String, action: () -> Unit) {
        row.addView(Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 11f
            minWidth = dp(42); minimumWidth = dp(42)
            minHeight = dp(42); minimumHeight = dp(42)
            setPadding(dp(5), 0, dp(5), 0)
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
    }

    private fun copyText() {
        if (currentText.isBlank()) return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Novel text", currentText))
        Toast.makeText(this, "Text copied.", Toast.LENGTH_SHORT).show()
    }

    private fun setTtsLanguage(locale: Locale) {
        ttsLanguage = locale
        if (!ttsReady) {
            Toast.makeText(this, "Text-to-speech is not ready.", Toast.LENGTH_SHORT).show()
            return
        }
        val result = tts?.setLanguage(locale) ?: TextToSpeech.ERROR
        if (result < 0) {
            Toast.makeText(this, "This language voice is not available on this device.", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, if (locale.language == "id") "Indonesian voice selected." else "English voice selected.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun speakText() {
        if (!ttsReady || currentText.isBlank()) {
            Toast.makeText(this, "Text or text-to-speech is not ready.", Toast.LENGTH_SHORT).show()
            return
        }
        val result = runCatching {
            tts?.speak(currentText, TextToSpeech.QUEUE_FLUSH, null, "novel-screen-reader")
        }.getOrNull()
        if (result == null || result == TextToSpeech.ERROR) {
            Toast.makeText(this, "Unable to start text-to-speech.", Toast.LENGTH_LONG).show()
        }
    }

    private fun closeReaderPanel() {
        readerPanel?.let { if (readerPanelAdded) runCatching { windowManager.removeView(it) } }
        readerPanelAdded = false
        readerPanel = null
        readerText = null
        bubble?.visibility = View.VISIBLE
    }

    private fun prepareNextPage() {
        readerPanel?.visibility = View.GONE
        bubble?.visibility = View.VISIBLE
        Toast.makeText(this, "Scroll to the next page, then tap Aa to capture it.", Toast.LENGTH_LONG).show()
    }

    private fun buildNotification(): Notification {
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, ReaderCaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Novel Screen Reader is active")
            .setContentText("Tap Aa to capture a page. Open settings to end the session.")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Stop reader", stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Screen reader", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { bubble?.let { windowManager.removeView(it) } }
        runCatching { readerPanel?.let { if (readerPanelAdded) windowManager.removeView(it) } }
        bubble = null; readerPanel = null; readerPanelAdded = false
        runCatching { imageReader?.setOnImageAvailableListener(null, null) }
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { projection?.stop() }
        projection = null
        runCatching { recognizer.close() }
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        preferences.edit().putBoolean(PREF_ACTIVE, false).apply()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val EXTRA_RESULT_CODE = "reader.resultCode"
        const val EXTRA_RESULT_DATA = "reader.resultData"
        const val ACTION_STOP = "com.gameocr.app.action.STOP_READER"
        const val ACTION_UPDATE_SETTINGS = "com.gameocr.app.action.UPDATE_SETTINGS"
        const val PREFS_NAME = "novel_reader_settings"
        const val PREF_TTS_LANGUAGE = "tts_language"
        const val PREF_FONT_SIZE = "font_size"
        const val PREF_ACTIVE = "reader_active"
        private const val CHANNEL_ID = "novel_reader_capture"
        private const val NOTIFICATION_ID = 7312
    }
}

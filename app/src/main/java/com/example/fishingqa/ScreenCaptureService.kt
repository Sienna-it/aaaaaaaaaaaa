package com.example.fishingqa

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.atomic.AtomicBoolean

class ScreenCaptureService : Service() {
    companion object {
        const val ACTION_STATUS = "com.example.fishingqa.CAPTURE_STATUS"
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_RESULT_DATA = "projection_result_data"
        private const val CHANNEL_ID = "fishing_capture"
        private const val NOTIFICATION_ID = 42
        @Volatile var running = false
            private set
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val processing = AtomicBoolean(false)
    private var lastFrameAt = 0L
    private var captureStartedAt = 0L
    private var consecutiveRecognitionErrors = 0
    private var failSafeTriggered = false
    private var stopping = false
    private lateinit var engine: AutomationEngine
    private val frameWatchdog = object : Runnable {
        override fun run() {
            if (!running || stopping) return
            val now = SystemClock.elapsedRealtime()
            val reference = if (lastFrameAt > 0L) lastFrameAt else captureStartedAt
            if (AutomationConfig.isEnabled(this@ScreenCaptureService) && now - reference > 10_000L) {
                failSafeStop("No fresh screen frames for 10 seconds")
                return
            }
            workerHandler?.postDelayed(this, 5_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        engine = AutomationEngine(this) { publishStatus(it, "") }
        GestureAccessibilityService.errorListener = { reason ->
            if (AutomationConfig.isEnabled(this)) failSafeStop(reason)
        }
        createNotificationChannel()
        DebugLog.info(this, "ScreenCaptureService created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") {
            DebugLog.info(this, "User requested capture stop")
            stopCapture()
            return START_NOT_STICKY
        }
        if (running) return START_STICKY
        failSafeTriggered = false
        stopping = false
        consecutiveRecognitionErrors = 0
        DebugLog.info(this, "Starting screen capture service")

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val resultData = getResultData(intent) ?: run {
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = try {
            manager.getMediaProjection(resultCode, resultData)
        } catch (e: Exception) {
            DebugLog.error(this, "Screen capture permission failed", e)
            publishStatus("Screen capture permission failed", e.message ?: "")
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            startProjectionCapture()
            if (virtualDisplay == null || imageReader == null) throw IllegalStateException("Screen capture did not initialise")
        } catch (e: Exception) {
            failSafeStop("Screen capture initialisation failed", e)
            return START_NOT_STICKY
        }
        running = true
        captureStartedAt = SystemClock.elapsedRealtime()
        workerHandler?.postDelayed(frameWatchdog, 5_000L)
        DebugLog.info(this, "Screen capture active; frame watchdog armed")
        publishStatus("Screen capture active", "Waiting for game UI")
        return START_STICKY
    }

    @Suppress("DEPRECATION")
    private fun getResultData(intent: Intent?): Intent? {
        if (intent == null) return null
        return if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
    }

    private fun startProjectionCapture() {
        workerThread = HandlerThread("FishingFrameReader").also { it.start() }
        workerHandler = Handler(workerThread!!.looper)

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val width = metrics.widthPixels.coerceAtLeast(1)
        val height = metrics.heightPixels.coerceAtLeast(1)
        val density = metrics.densityDpi

        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3).apply {
            setOnImageAvailableListener({ reader -> onNewImage(reader) }, workerHandler)
        }
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopCapture()
            }
        }, workerHandler)
        virtualDisplay = projection?.createVirtualDisplay(
            "Fishing QA screen",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            workerHandler,
        )
    }

    private fun onNewImage(reader: ImageReader) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastFrameAt < 220L || !processing.compareAndSet(false, true)) {
            try { reader.acquireLatestImage()?.close() } catch (_: Exception) { }
            return
        }
        lastFrameAt = now
        val image = try { reader.acquireLatestImage() } catch (_: Exception) { null }
        if (image == null) {
            processing.set(false)
            return
        }
        val bitmap = try { imageToBitmap(image) } catch (e: Exception) {
            DebugLog.error(this, "Could not convert captured frame", e)
            processing.set(false)
            if (AutomationConfig.isEnabled(this)) failSafeStop("Captured frame could not be processed", e)
            return
        } finally { image.close() }
        if (bitmap == null) {
            processing.set(false)
            if (AutomationConfig.isEnabled(this)) failSafeStop("Screen capture returned an empty frame")
            return
        }

        val input = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(input)
            .addOnSuccessListener { result ->
                try {
                    consecutiveRecognitionErrors = 0
                    val detection = FishingUiDetector.analyze(bitmap, result.text)
                    engine.onFrame(detection)
                    publishStatus(
                        when {
                            detection.tapFast -> "Tap Fast visible"
                            detection.holdToCast -> "Hold to Cast visible"
                            detection.perfect -> "Perfect confirmation visible"
                            else -> "Scanning screen"
                        },
                        engine.diagnosticLine(detection),
                    )
                } catch (e: Exception) {
                    failSafeStop("Screen analysis failed", e)
                }
            }
            .addOnFailureListener { e ->
                consecutiveRecognitionErrors++
                DebugLog.error(this, "Text recognition failure #$consecutiveRecognitionErrors", e)
                publishStatus("Text recognition error", e.message ?: "")
                if (consecutiveRecognitionErrors >= 3) failSafeStop("3 consecutive recognition errors", e)
            }
            .addOnCompleteListener {
                bitmap.recycle()
                processing.set(false)
            }
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width
        val paddedWidth = image.width + rowPadding / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)
        val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        if (cropped !== padded) padded.recycle()
        return cropped
    }

    private fun publishStatus(status: String, details: String) {
        sendBroadcast(Intent(ACTION_STATUS).setPackage(packageName)
            .putExtra("status", status)
            .putExtra("details", details))
    }

    private fun failSafeStop(reason: String, error: Throwable? = null) {
        if (failSafeTriggered) return
        failSafeTriggered = true
        DebugLog.error(this, "Automatic fail-safe activated: $reason", error)
        AutomationConfig.setEnabled(this, false)
        try { engine.stopForError(reason, error) } catch (e: Exception) {
            DebugLog.error(this, "Error while resetting automation after fail-safe", e)
            GestureAccessibilityService.instance?.requestHoldRelease()
        }
        stopCapture()
        publishStatus("Stopped automatically · $reason", "Debug log saved on device · use Copy debug log to share diagnostics")
    }

    private fun stopCapture() {
        if (stopping) return
        stopping = true
        AutomationConfig.setEnabled(this, false)
        try { engine.reset() } catch (e: Exception) { DebugLog.error(this, "Engine reset failed during shutdown", e) }
        try { virtualDisplay?.release() } catch (_: Exception) { }
        try { imageReader?.close() } catch (_: Exception) { }
        try { projection?.stop() } catch (_: Exception) { }
        virtualDisplay = null
        imageReader = null
        projection = null
        running = false
        workerHandler?.removeCallbacks(frameWatchdog)
        GestureAccessibilityService.errorListener = null
        DebugLog.info(this, "Screen capture stopped and resources released")
        workerThread?.quitSafely()
        workerThread = null
        workerHandler = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        publishStatus("Screen capture stopped", "")
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Fishing screen capture", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Fishing QA Companion")
            .setContentText("Screen recognition is active")
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        DebugLog.info(this, "ScreenCaptureService destroyed")
        GestureAccessibilityService.errorListener = null
        AutomationConfig.setEnabled(this, false)
        try { engine.reset() } catch (_: Exception) { }
        if (running) {
            try { virtualDisplay?.release() } catch (_: Exception) { }
            try { imageReader?.close() } catch (_: Exception) { }
            try { projection?.stop() } catch (_: Exception) { }
            running = false
        }
        workerHandler?.removeCallbacks(frameWatchdog)
        try { recognizer.close() } catch (_: Exception) { }
        workerThread?.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

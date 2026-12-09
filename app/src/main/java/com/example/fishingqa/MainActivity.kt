package com.example.fishingqa

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ClipboardManager
import android.content.ClipData
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat

class MainActivity : Activity() {
    private lateinit var statusView: TextView
    private lateinit var detailsView: TextView
    private lateinit var castX: EditText
    private lateinit var castY: EditText
    private lateinit var tapX: EditText
    private lateinit var tapY: EditText
    private lateinit var interval: EditText
    private lateinit var releaseValue: TextView
    private lateinit var releaseSlider: SeekBar
    private lateinit var logPreview: TextView
    private var releaseFill = 0.72f

    private val projectionRequestCode = 1001

    @Deprecated("Using the Activity result callback keeps this starter app dependency-light.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != projectionRequestCode) return
        if (resultCode == RESULT_OK && data != null) {
            val service = Intent(this, ScreenCaptureService::class.java).apply {
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
            }
            ContextCompat.startForegroundService(this, service)
        } else {
            statusView.text = "Screen capture permission was not granted"
        }
    }

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            statusView.text = intent?.getStringExtra("status") ?: ""
            detailsView.text = intent?.getStringExtra("details") ?: ""
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        loadFields()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 51)
        }
    }

    override fun onResume() {
        super.onResume()
        ContextCompat.registerReceiver(this, statusReceiver, IntentFilter(ScreenCaptureService.ACTION_STATUS), ContextCompat.RECEIVER_NOT_EXPORTED)
        statusView.text = if (ScreenCaptureService.running) "Screen capture active" else "Ready"
        refreshLogPreview()
    }

    override fun onPause() {
        try { unregisterReceiver(statusReceiver) } catch (_: Exception) { }
        super.onPause()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            setBackgroundColor(0xFFF6F4FA.toInt())
        }
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)

        root.addView(TextView(this).apply {
            text = "Fishing QA Companion"
            textSize = 25f
            setTextColor(0xFF211A2B.toInt())
            setPadding(0, 0, 0, dp(4))
        })
        root.addView(TextView(this).apply {
            text = "Screen-only Android test harness · no game files or scripts are accessed"
            textSize = 13f
            setTextColor(0xFF625B6B.toInt())
        })

        statusView = TextView(this).apply {
            text = "Ready"
            textSize = 18f
            setTextColor(0xFF3A2460.toInt())
            setPadding(0, dp(18), 0, dp(4))
        }
        detailsView = TextView(this).apply {
            text = "Start screen capture to inspect visible UI labels and charge meter."
            textSize = 12f
            setTextColor(0xFF625B6B.toInt())
            setPadding(0, 0, 0, dp(12))
        }
        root.addView(statusView)
        root.addView(detailsView)

        root.addView(actionButton("1 · Enable gesture service") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(actionButton("2 · Start screen capture") { requestScreenCapture() })
        root.addView(actionButton("3 · Start automation") {
            saveFields()
            AutomationConfig.setEnabled(this, true)
            statusView.text = if (GestureAccessibilityService.instance == null) {
                "Automation enabled · turn on the gesture service in Android Settings"
            } else {
                "Automation enabled · waiting for Hold to Cast"
            }
        })
        root.addView(actionButton("Stop automation") {
            AutomationConfig.setEnabled(this, false)
            GestureAccessibilityService.instance?.requestHoldRelease()
            statusView.text = "Automation stopped"
        })
        root.addView(actionButton("Stop screen capture") {
            AutomationConfig.setEnabled(this, false)
            startService(Intent(this, ScreenCaptureService::class.java).setAction("STOP"))
            statusView.text = "Stopping screen capture…"
        })

        root.addView(sectionTitle("Calibration (screen percentages)"))
        castX = addField(root, "Cast press X %", "55")
        castY = addField(root, "Cast press Y %", "51")
        tapX = addField(root, "Tap Fast X %", "47")
        tapY = addField(root, "Tap Fast Y %", "91")
        interval = addField(root, "Tap interval (ms)", "110")

        releaseValue = TextView(this).apply {
            textSize = 14f
            setTextColor(0xFF3A2460.toInt())
            setPadding(0, dp(12), 0, dp(4))
        }
        root.addView(releaseValue)
        releaseSlider = SeekBar(this).apply {
            max = 50
            progress = ((releaseFill - 0.45f) / 0.01f).toInt().coerceIn(0, 50)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    releaseFill = 0.45f + progress * 0.01f
                    updateReleaseLabel()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        root.addView(releaseSlider)
        updateReleaseLabel()

        root.addView(actionButton("Save calibration") {
            saveFields()
            DebugLog.info(this, "Calibration saved")
            statusView.text = "Calibration saved"
        })

        root.addView(sectionTitle("Debug diagnostics"))
        root.addView(TextView(this).apply {
            text = "Logs contain timestamps, detected states and error traces. No screenshots are stored. Copy these logs and paste them into the chat when reporting a problem."
            textSize = 12f
            setTextColor(0xFF625B6B.toInt())
        })
        root.addView(actionButton("Copy debug log") {
            val logs = DebugLog.read(this).ifBlank { "No debug entries yet." }
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Fishing QA debug log", logs))
            statusView.text = "Debug log copied · paste it into the chat"
        })
        root.addView(actionButton("Refresh debug log") { refreshLogPreview() })
        root.addView(actionButton("Clear debug log") {
            DebugLog.clear(this)
            refreshLogPreview()
            statusView.text = "Debug log cleared"
        })
        logPreview = TextView(this).apply {
            textSize = 10f
            setTextColor(0xFF514A58.toInt())
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(0xFFEAE7EF.toInt())
            maxLines = 12
        }
        root.addView(logPreview)
        refreshLogPreview()

        root.addView(TextView(this).apply {
            text = "How this prototype works\n• OCR looks for “Hold to Cast” and “Tap Fast”.\n• A pixel scanner estimates the rising green charge fill.\n• The app taps at the configured screen point while “Tap Fast” remains visible.\n• It returns to waiting when the minigame label disappears.\n\nThe release threshold and coordinates need testing on your device. Start with short test sessions and keep Stop automation available."
            textSize = 13f
            setTextColor(0xFF625B6B.toInt())
            setPadding(0, dp(18), 0, dp(30))
        })
    }

    @Suppress("DEPRECATION")
    private fun requestScreenCapture() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), projectionRequestCode)
    }

    private fun loadFields() {
        val c = AutomationConfig.load(this)
        castX.setText((c.castX * 100).toInt().toString())
        castY.setText((c.castY * 100).toInt().toString())
        tapX.setText((c.tapX * 100).toInt().toString())
        tapY.setText((c.tapY * 100).toInt().toString())
        interval.setText(c.tapIntervalMs.toString())
        releaseFill = c.releaseFill
        releaseSlider.progress = ((releaseFill - 0.45f) / 0.01f).toInt().coerceIn(0, 50)
        updateReleaseLabel()
    }

    private fun saveFields() {
        val old = AutomationConfig.load(this)
        fun percent(field: EditText, fallback: Float) =
            (field.text.toString().toFloatOrNull() ?: fallback * 100f).coerceIn(5f, 95f) / 100f
        val next = AutomationConfig(
            castX = percent(castX, old.castX),
            castY = percent(castY, old.castY),
            tapX = percent(tapX, old.tapX),
            tapY = percent(tapY, old.tapY),
            releaseFill = releaseFill,
            tapIntervalMs = interval.text.toString().toLongOrNull()?.coerceIn(60L, 500L) ?: old.tapIntervalMs,
            maxChargeMs = old.maxChargeMs,
        )
        AutomationConfig.save(this, next)
    }

    private fun refreshLogPreview() {
        if (!::logPreview.isInitialized) return
        logPreview.text = DebugLog.read(this).lineSequence().takeLast(12).joinToString("\n").ifBlank { "No logs yet." }
    }

    private fun updateReleaseLabel() {
        releaseValue.text = "Release when charge fill reaches ${(releaseFill * 100).toInt()}%"
    }

    private fun addField(parent: LinearLayout, label: String, initial: String): EditText {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        row.addView(TextView(this).apply {
            text = label
            textSize = 14f
            setTextColor(0xFF322A3D.toInt())
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val edit = EditText(this).apply {
            setText(initial)
            textSize = 14f
            singleLine = true
            selectAllOnFocus = true
            setEms(5)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        row.addView(edit)
        parent.addView(row)
        return edit
    }

    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 14f
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(5)
        }
    }

    private fun sectionTitle(textValue: String) = TextView(this).apply {
        text = textValue
        textSize = 17f
        setTextColor(0xFF211A2B.toInt())
        setPadding(0, dp(18), 0, dp(8))
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}

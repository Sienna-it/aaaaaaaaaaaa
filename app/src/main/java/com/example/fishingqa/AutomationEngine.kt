package com.example.fishingqa

import android.content.Context
import android.os.SystemClock

/** A conservative state machine with stability checks to avoid reacting to one bad OCR frame. */
class AutomationEngine(private val context: Context, private val onStatus: (String) -> Unit) {
    private enum class Stage { WAITING_FOR_CAST, CHARGING, WAITING_FOR_MINIGAME, TAPPING }

    private var stage = Stage.WAITING_FOR_CAST
    private var holdFrames = 0
    private var tapMissingFrames = 0
    private var chargeStartedAt = 0L
    private var lastTapAt = 0L
    private var castCount = 0

    fun reset() {
        GestureAccessibilityService.instance?.requestHoldRelease()
        stage = Stage.WAITING_FOR_CAST
        holdFrames = 0
        tapMissingFrames = 0
        DebugLog.info(context, "Engine reset; waiting for cast")
        onStatus("Waiting for Hold to Cast")
    }

    fun onFrame(detection: UiDetection) {
        if (!AutomationConfig.isEnabled(context)) {
            if (stage != Stage.WAITING_FOR_CAST) reset()
            return
        }

        val config = AutomationConfig.load(context)
        if (stage != Stage.WAITING_FOR_CAST && GestureAccessibilityService.instance == null) {
            stopForError("Gesture accessibility service disconnected")
            return
        }
        val now = SystemClock.elapsedRealtime()

        when (stage) {
            Stage.WAITING_FOR_CAST -> {
                if (detection.holdToCast) holdFrames++ else holdFrames = 0
                if (holdFrames >= 2) {
                    val service = GestureAccessibilityService.instance
                    if (service == null) {
                        onStatus("Enable the gesture accessibility service first")
                        holdFrames = 0
                    } else {
                        service.startAdaptiveHold(config.castX, config.castY)
                        stage = Stage.CHARGING
                        chargeStartedAt = now
                        holdFrames = 0
                        castCount++
                        DebugLog.info(context, "Cast started #$castCount at (${config.castX}, ${config.castY})")
                        onStatus("Casting · watching charge meter")
                    }
                }
            }

            Stage.CHARGING -> {
                val fill = detection.chargeFill
                if (detection.perfect || (fill != null && fill >= config.releaseFill)) {
                    GestureAccessibilityService.instance?.requestHoldRelease()
                    stage = Stage.WAITING_FOR_MINIGAME
                    DebugLog.info(context, "Charge released at ${fill?.let { (it * 100).toInt() } ?: "perfect"}%")
                    onStatus("Released · waiting for Tap Fast")
                } else if (detection.tapFast) {
                    GestureAccessibilityService.instance?.requestHoldRelease()
                    stage = Stage.TAPPING
                    lastTapAt = 0L
                    tapMissingFrames = 0
                    DebugLog.info(context, "Tap Fast detected; entering tap stage")
                    onStatus("Tap Fast detected · tapping")
                } else if (now - chargeStartedAt > config.maxChargeMs) {
                    GestureAccessibilityService.instance?.requestHoldRelease()
                    stage = Stage.WAITING_FOR_MINIGAME
                    DebugLog.warn(context, "Charge timed out after ${config.maxChargeMs}ms; hold released")
                    onStatus("Charge timeout · released safely")
                }
            }

            Stage.WAITING_FOR_MINIGAME -> {
                if (detection.tapFast) {
                    stage = Stage.TAPPING
                    tapMissingFrames = 0
                    lastTapAt = 0L
                    DebugLog.info(context, "Tap Fast detected; entering tap stage")
                    onStatus("Tap Fast detected · tapping")
                } else if (detection.holdToCast) {
                    // Some rounds can skip the Tap Fast panel; return to the next cast prompt.
                    stage = Stage.WAITING_FOR_CAST
                    holdFrames = 1
                    onStatus("Next cast prompt detected")
                }
            }

            Stage.TAPPING -> {
                if (detection.tapFast) {
                    tapMissingFrames = 0
                    if (now - lastTapAt >= config.tapIntervalMs) {
                        GestureAccessibilityService.instance?.tap(config.tapX, config.tapY)
                        lastTapAt = now
                    }
                } else {
                    tapMissingFrames++
                    if (tapMissingFrames >= 4) {
                        stage = Stage.WAITING_FOR_CAST
                        holdFrames = 0
                        DebugLog.info(context, "Minigame ended; total casts=$castCount")
                        onStatus("Minigame ended · waiting for next cast")
                    }
                }
            }
        }
    }

    fun stopForError(reason: String, error: Throwable? = null) {
        AutomationConfig.setEnabled(context, false)
        GestureAccessibilityService.instance?.requestHoldRelease()
        stage = Stage.WAITING_FOR_CAST
        holdFrames = 0
        tapMissingFrames = 0
        DebugLog.error(context, "FAIL-SAFE STOP: $reason", error)
        onStatus("Stopped automatically · $reason")
    }

    fun diagnosticLine(d: UiDetection): String {
        val fill = d.chargeFill?.let { "${(it * 100).toInt()}%" } ?: "not found"
        return "OCR: ${d.rawText.take(90).ifBlank { "(no text)" }} · charge: $fill · rounds: $castCount"
    }
}

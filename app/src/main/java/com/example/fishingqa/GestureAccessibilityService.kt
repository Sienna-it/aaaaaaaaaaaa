package com.example.fishingqa

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

/**
 * Sends normal touchscreen gestures via Android's accessibility framework.
 * The long press is built from short continuous stroke segments so the capture
 * service can request an early release when the calibrated charge threshold is met.
 */
class GestureAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: GestureAccessibilityService? = null
            private set
        @Volatile var errorListener: ((String) -> Unit)? = null
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var holdPath: Path? = null
    private var holdStroke: GestureDescription.StrokeDescription? = null
    @Volatile private var holdRequested = false
    private var holdX = 0f
    private var holdY = 0f

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        DebugLog.info(this, "Accessibility gesture service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() { requestHoldRelease() }

    override fun onDestroy() {
        DebugLog.warn(this, "Accessibility gesture service disconnected")
        requestHoldRelease()
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun startAdaptiveHold(xFraction: Float, yFraction: Float) {
        mainHandler.post {
            if (holdRequested) return@post
            val metrics = resources.displayMetrics
            holdX = (metrics.widthPixels * xFraction).coerceIn(1f, metrics.widthPixels - 1f)
            holdY = (metrics.heightPixels * yFraction).coerceIn(1f, metrics.heightPixels - 1f)
            holdPath = Path().apply { moveTo(holdX, holdY); lineTo(holdX, holdY) }
            holdRequested = true
            dispatchNextHoldSegment(null)
        }
    }

    fun requestHoldRelease() {
        holdRequested = false
        // The active segment's completion callback sends the final continuation with ACTION_UP.
    }

    fun tap(xFraction: Float, yFraction: Float, durationMs: Long = 45L) {
        mainHandler.post {
            val metrics = resources.displayMetrics
            val x = (metrics.widthPixels * xFraction).coerceIn(1f, metrics.widthPixels - 1f)
            val y = (metrics.heightPixels * yFraction).coerceIn(1f, metrics.heightPixels - 1f)
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(30L, 200L))
            val accepted = dispatchGesture(
                GestureDescription.Builder().addStroke(stroke).build(),
                object : GestureResultCallback() {
                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        errorListener?.invoke("Android cancelled a tap gesture")
                    }
                },
                mainHandler,
            )
            if (!accepted) errorListener?.invoke("Android rejected a tap gesture")
        }
    }

    private fun dispatchNextHoldSegment(previous: GestureDescription.StrokeDescription?) {
        val path = holdPath ?: return
        val next = if (previous == null) {
            GestureDescription.StrokeDescription(path, 0L, 180L, true)
        } else {
            previous.continueStroke(path, 0L, if (holdRequested) 180L else 1L, holdRequested)
        }
        val gesture = GestureDescription.Builder().addStroke(next).build()
        val accepted = dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                holdStroke = next
                if (holdRequested || next.willContinue()) {
                    // If release was requested during this segment, send one final
                    // continuation with willContinue=false so Android emits ACTION_UP.
                    dispatchNextHoldSegment(next)
                } else {
                    holdStroke = null
                    holdPath = null
                }
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                holdStroke = null
                holdPath = null
                holdRequested = false
                errorListener?.invoke("Android cancelled a hold gesture")
            }
        }, mainHandler)
        if (!accepted) {
            holdRequested = false
            holdStroke = null
            holdPath = null
            errorListener?.invoke("Android rejected a hold gesture")
        } else {
            holdStroke = next
        }
    }
}

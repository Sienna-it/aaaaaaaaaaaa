package com.example.fishingqa

import android.graphics.Bitmap
import android.graphics.Color

/** Screen-only recognition. It uses OCR for labels and pixels for the vertical charge fill. */
data class UiDetection(
    val holdToCast: Boolean,
    val tapFast: Boolean,
    val perfect: Boolean,
    val chargeFill: Float?,
    val rawText: String,
)

object FishingUiDetector {
    fun analyze(bitmap: Bitmap, rawText: String): UiDetection {
        val normalized = rawText.lowercase()
            .replace("\\s+".toRegex(), " ")
            .replace("0", "o")
        val hold = normalized.contains("hold to cast") ||
            (normalized.contains("hold") && normalized.contains("cast"))
        val tapFast = normalized.contains("tap fast") || normalized.contains("tapfast")
        val perfect = normalized.contains("perfect")

        return UiDetection(
            holdToCast = hold,
            tapFast = tapFast,
            perfect = perfect,
            chargeFill = measureChargeFill(bitmap),
            rawText = rawText,
        )
    }

    /**
     * The supplied recording shows a narrow vertical charge meter near x=55% of the
     * landscape screen. The bright aqua/green fill rises from the bottom. These bounds
     * are starting defaults, not universal coordinates; tune them for another layout.
     */
    private fun measureChargeFill(bitmap: Bitmap): Float? {
        if (bitmap.width < 100 || bitmap.height < 100) return null

        val left = (bitmap.width * 0.550f).toInt().coerceIn(0, bitmap.width - 1)
        val right = (bitmap.width * 0.576f).toInt().coerceIn(left + 1, bitmap.width)
        val top = (bitmap.height * 0.325f).toInt().coerceIn(0, bitmap.height - 1)
        val bottom = (bitmap.height * 0.580f).toInt().coerceIn(top + 1, bitmap.height)
        val stripeWidth = right - left
        val rowHasFill = BooleanArray(bottom - top)
        val hsv = FloatArray(3)

        for (y in top until bottom) {
            var matches = 0
            for (x in left until right) {
                val pixel = bitmap.getPixel(x, y)
                Color.colorToHSV(pixel, hsv)
                // Aqua/lime charge fill; skip dark purple background and yellow cap.
                val hue = hsv[0]
                if (hue in 78f..178f && hsv[1] > 0.38f && hsv[2] > 0.55f) {
                    matches++
                }
            }
            rowHasFill[y - top] = matches >= maxOf(2, (stripeWidth * 0.40f).toInt())
        }

        // Count a continuous run of filled rows upward from the meter's bottom.
        var filledRows = 0
        var gaps = 0
        for (i in rowHasFill.indices.reversed()) {
            if (rowHasFill[i]) {
                filledRows++
                gaps = 0
            } else {
                gaps++
                if (gaps > 3 && filledRows > 4) break
            }
        }
        if (filledRows < 6) return null
        return (filledRows.toFloat() / rowHasFill.size.toFloat()).coerceIn(0f, 1f)
    }
}

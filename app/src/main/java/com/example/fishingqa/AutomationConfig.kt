package com.example.fishingqa

import android.content.Context

/** All coordinates are fractions of the captured screen (0.0 to 1.0). */
data class AutomationConfig(
    val castX: Float = 0.55f,
    val castY: Float = 0.51f,
    val tapX: Float = 0.47f,
    val tapY: Float = 0.91f,
    val releaseFill: Float = 0.72f,
    val tapIntervalMs: Long = 110L,
    val maxChargeMs: Long = 9_000L,
) {
    companion object {
        private const val PREFS = "fishing_qa_settings"

        fun load(context: Context): AutomationConfig {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return AutomationConfig(
                castX = p.getFloat("cast_x", 0.55f),
                castY = p.getFloat("cast_y", 0.51f),
                tapX = p.getFloat("tap_x", 0.47f),
                tapY = p.getFloat("tap_y", 0.91f),
                releaseFill = p.getFloat("release_fill", 0.72f).coerceIn(0.45f, 0.95f),
                tapIntervalMs = p.getLong("tap_interval", 110L).coerceIn(60L, 500L),
                maxChargeMs = p.getLong("max_charge", 9_000L).coerceIn(2_000L, 20_000L),
            )
        }

        fun save(context: Context, config: AutomationConfig) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putFloat("cast_x", config.castX.coerceIn(0.05f, 0.95f))
                .putFloat("cast_y", config.castY.coerceIn(0.05f, 0.95f))
                .putFloat("tap_x", config.tapX.coerceIn(0.05f, 0.95f))
                .putFloat("tap_y", config.tapY.coerceIn(0.05f, 0.95f))
                .putFloat("release_fill", config.releaseFill.coerceIn(0.45f, 0.95f))
                .putLong("tap_interval", config.tapIntervalMs.coerceIn(60L, 500L))
                .putLong("max_charge", config.maxChargeMs.coerceIn(2_000L, 20_000L))
                .apply()
        }

        fun setEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("automation_enabled", enabled).apply()
        }

        fun isEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean("automation_enabled", false)
    }
}

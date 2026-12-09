package com.example.fishingqa

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Small private diagnostic log. It stores state/errors only, never screenshots. */
object DebugLog {
    private const val FILE_NAME = "fishing_qa_debug.log"
    private const val MAX_BYTES = 512 * 1024L
    private const val KEEP_TAIL_BYTES = 256 * 1024
    private val lock = Any()
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    fun info(context: Context, message: String) = write(context, "I", message, null)
    fun warn(context: Context, message: String) = write(context, "W", message, null)
    fun error(context: Context, message: String, error: Throwable? = null) = write(context, "E", message, error)

    private fun write(context: Context, level: String, message: String, error: Throwable?) {
        val stack = error?.stackTraceToString()?.take(12000).orEmpty()
        val line = synchronized(lock) {
            "${timeFormat.format(Date())} $level ${message.replace('\n', ' ')}" +
                if (stack.isNotBlank()) "\n$stack" else ""
        }
        Log.println(when (level) { "E" -> Log.ERROR; "W" -> Log.WARN; else -> Log.INFO }, "FishingQA", line)
        synchronized(lock) {
            try {
                val file = File(context.filesDir, FILE_NAME)
                if (file.exists() && file.length() > MAX_BYTES) {
                    val tail = file.readBytes().takeLast(KEEP_TAIL_BYTES).toByteArray()
                    file.writeBytes(tail)
                }
                file.appendText(line + "\n")
            } catch (e: Exception) {
                Log.e("FishingQA", "Could not persist debug log", e)
            }
        }
    }

    fun read(context: Context): String = synchronized(lock) {
        try { File(context.filesDir, FILE_NAME).takeIf { it.exists() }?.readText().orEmpty() }
        catch (e: Exception) { "Unable to read debug log: ${e.message}" }
    }

    fun clear(context: Context) = synchronized(lock) {
        try { File(context.filesDir, FILE_NAME).delete() } catch (_: Exception) { }
    }
}

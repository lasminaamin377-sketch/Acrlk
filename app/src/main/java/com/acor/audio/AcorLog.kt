package com.acor.audio

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/** Catatan galat ACOR: ring buffer di memori + berkas, plus penangkap crash. */
object AcorLog {
    private const val MAX_LINES = 300
    private const val MAX_FILE = 200_000L
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("dd HH:mm:ss", Locale.US)
    private var file: File? = null

    @Synchronized
    fun init(context: Context) {
        if (file != null) return
        val f = File(context.applicationContext.filesDir, "acor-log.txt")
        file = f
        try { if (f.exists() && f.length() > MAX_FILE) f.delete() } catch (_: Exception) { }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                write("CRASH di thread ${t.name}: ${e.javaClass.name}: ${e.message}\n${e.stackTraceToString().take(3000)}")
            } catch (_: Throwable) { }
            previous?.uncaughtException(t, e)
        }
        write("=== ACOR dimulai ===")
    }

    @Synchronized
    fun write(msg: String) {
        val line = fmt.format(Date()) + " " + msg
        lines.addLast(line)
        while (lines.size > MAX_LINES) lines.removeFirst()
        try { file?.appendText(line + "\n") } catch (_: Exception) { }
    }

    fun i(tag: String, msg: String) = write("[$tag] $msg")

    fun e(tag: String, msg: String, t: Throwable? = null) {
        val extra = if (t != null) " (${t.javaClass.simpleName}: ${t.message})" else ""
        write("[$tag] GALAT: $msg$extra")
    }

    @Synchronized
    fun snapshot(): String = lines.joinToString("\n")

    /** Isi berkas log (termasuk sesi sebelumnya dan crash). */
    @Synchronized
    fun fileTail(): String = try {
        (file?.readText() ?: "").takeLast(12000)
    } catch (_: Exception) {
        snapshot()
    }
}

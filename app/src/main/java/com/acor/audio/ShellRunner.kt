package com.acor.audio

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import rikka.shizuku.Shizuku

/**
 * Penyimpan hasil diagnostik di luar activity: tahan putar layar, dan disimpan ke berkas
 * supaya tahan proses dimatikan.
 */
object DiagStore {
    private const val MAX = 60000
    private var text: String = ""
    private var file: File? = null

    @Synchronized
    fun init(context: Context) {
        if (file != null) return
        val f = File(context.applicationContext.filesDir, "acor-diag.txt")
        file = f
        try { if (f.exists()) text = f.readText().takeLast(MAX) } catch (e: Exception) { AcorLog.e("DiagStore", "baca berkas gagal", e) }
    }

    @Synchronized
    fun get(): String = text

    @Synchronized
    fun append(value: String) {
        text = if (text.isEmpty()) value.takeLast(MAX) else (text + "\n\n" + value).takeLast(MAX)
        save()
    }

    @Synchronized
    fun replace(value: String) {
        text = value.takeLast(MAX)
        save()
    }

    private fun save() {
        try { file?.writeText(text) } catch (e: Exception) { AcorLog.e("DiagStore", "simpan gagal", e) }
    }
}

/**
 * Satu-satunya pintu untuk menjalankan perintah shell / pemeriksaan berat.
 * - Satu pekerjaan sekali jalan (ketuk ganda ditolak, bukan diantrekan).
 * - Urutan jalur: root (Magisk) dulu, lalu Shizuku, lalu shell biasa.
 * - Hasil masuk ke [DiagStore]; tampilan cukup mendengarkan perubahan.
 */
object ShellRunner {
    enum class Via(val label: String) { ROOT("root (UID 0)"), SHIZUKU("Shizuku"), PLAIN("shell biasa") }

    class Result(val via: Via?, val code: Int, val text: String)

    private val pool = Executors.newSingleThreadExecutor { r -> Thread(r, "acor-shell").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val lock = Any()

    @Volatile private var busy: String? = null
    @Volatile private var rootOk: Boolean? = null
    @Volatile private var rootCheckedAt = 0L

    /** Nama pekerjaan yang sedang jalan, atau null kalau bebas. */
    fun busyLabel(): String? = busy

    fun addListener(l: () -> Unit) { listeners.addIfAbsent(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    private fun changed() {
        main.post { listeners.forEach { l -> try { l() } catch (e: Exception) { AcorLog.e("ShellRunner", "pendengar gagal", e) } } }
    }

    /**
     * Jalankan [work] di latar belakang dan simpan hasilnya (teks) ke DiagStore.
     * Mengembalikan false kalau masih ada pekerjaan lain yang berjalan.
     */
    fun submit(title: String, record: Boolean = true, onDone: (() -> Unit)? = null, work: () -> String): Boolean {
        synchronized(lock) {
            if (busy != null) return false
            busy = title
        }
        changed()
        pool.execute {
            val out = try {
                work()
            } catch (t: Throwable) {
                AcorLog.e("ShellRunner", "pekerjaan '$title' gagal", t)
                "Gagal: ${t.javaClass.simpleName}: ${t.message ?: "tanpa detail"}"
            }
            if (record) DiagStore.append("=== $title ===\n$out")
            synchronized(lock) { busy = null }
            changed()
            if (onDone != null) main.post { try { onDone() } catch (e: Exception) { AcorLog.e("ShellRunner", "onDone gagal", e) } }
        }
        return true
    }

    /** Jalankan skrip shell lewat jalur terbaik, hasilnya dirapikan jadi teks. */
    fun submitScript(title: String, script: String): Boolean = submit(title) {
        val r = run(script)
        formatResult(r)
    }

    fun formatResult(r: Result): String = buildString {
        appendLine("Lewat: ${r.via?.label ?: "tidak ada jalur"}")
        appendLine("Exit code: ${r.code}")
        if (r.text.isNotBlank()) appendLine(r.text.take(20000))
        else appendLine("Tidak ada keluaran. Akses mungkin dibatasi Android / SELinux.")
    }

    /** Blokir sampai selesai. Panggil hanya dari utas latar belakang. */
    fun run(script: String, timeoutSec: Long = 20, prefer: Via? = null): Result {
        val order = if (prefer != null) listOf(prefer) else listOf(Via.ROOT, Via.SHIZUKU, Via.PLAIN)
        var last: Result? = null
        for (via in order) {
            val r = tryVia(via, script, timeoutSec)
            if (r != null) {
                if (via == Via.PLAIN || r.code == 0 || r.text.isNotBlank()) return r
                last = r
            }
        }
        return last ?: Result(null, -1, "Tidak ada jalur shell yang tersedia (root tidak diberi izin, Shizuku belum aktif).")
    }

    private fun tryVia(via: Via, script: String, timeoutSec: Long): Result? = try {
        when (via) {
            Via.ROOT -> if (hasRoot()) exec(via, arrayOf("su", "-c", script), timeoutSec) else null
            Via.SHIZUKU -> if (shizukuReady()) exec(via, shizukuProcess(script), timeoutSec) else null
            Via.PLAIN -> exec(via, ProcessBuilder("sh", "-c", script).redirectErrorStream(true).start(), timeoutSec)
        }
    } catch (e: Exception) {
        AcorLog.e("ShellRunner", "jalur ${via.label} gagal", e)
        null
    }

    private fun exec(via: Via, cmd: Array<String>, timeoutSec: Long): Result =
        exec(via, ProcessBuilder(*cmd).redirectErrorStream(true).start(), timeoutSec)

    fun hasRoot(): Boolean {
        val known = rootOk
        val now = System.currentTimeMillis()
        if (known == true) return true
        if (known == false && now - rootCheckedAt < 30_000) return false
        val ok = try {
            val r = exec(Via.ROOT, ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start(), 15)
            r.text.contains("uid=0")
        } catch (e: Exception) {
            AcorLog.i("ShellRunner", "root tidak tersedia: ${e.message}")
            false
        }
        rootOk = ok
        rootCheckedAt = now
        return ok
    }

    fun shizukuReady(): Boolean = try {
        Shizuku.pingBinder() && !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Exception) {
        false
    }

    /** Shizuku 13.1.5 menyembunyikan newProcess; dipanggil lewat refleksi (cara umum). */
    private fun shizukuProcess(script: String): Process {
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
        )
        m.isAccessible = true
        return m.invoke(null, arrayOf("sh", "-c", script), null, null) as Process
    }

    private fun exec(via: Via, process: Process, timeoutSec: Long): Result {
        val output = AtomicReference("")
        val reader = Thread {
            try {
                process.inputStream.bufferedReader().use { output.set(it.readText()) }
            } catch (e: Exception) {
                output.set("Gagal membaca keluaran: ${e.message ?: "tanpa detail"}")
            }
        }
        reader.start()
        val finished = try { process.waitFor(timeoutSec, TimeUnit.SECONDS) } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!finished) {
            process.destroy()
            try { if (!process.waitFor(1, TimeUnit.SECONDS)) process.destroyForcibly() } catch (e: Exception) { process.destroyForcibly() }
            try { reader.join(1200) } catch (e: InterruptedException) { Thread.currentThread().interrupt() }
            return Result(via, -1, "Dihentikan karena melewati batas waktu $timeoutSec detik.\n${output.get().take(12000)}")
        }
        try { reader.join(1500) } catch (e: InterruptedException) { Thread.currentThread().interrupt() }
        val code = try { process.exitValue() } catch (e: Exception) { -1 }
        return Result(via, code, output.get())
    }
}

package com.acor.audio

import android.content.Context
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.security.SecureRandom

object LinkPorts {
    const val PATCHBAY = 8899
    const val ROUTER = 8898
}

object LinkPaths {
    const val BIN = "/data/local/tmp"
    const val CFG = "$BIN/matrix.cfg"
    const val LOG_PATCHBAY = "$BIN/androlink.log"
    const val LOG_ROUTER = "$BIN/audio.log"
}

/** Token acak per proses. Server lokal hanya melayani permintaan yang membawa cookie ini. */
object LinkAuth {
    val token: String = run {
        val b = ByteArray(16)
        SecureRandom().nextBytes(b)
        b.joinToString("") { "%02x".format(it) }
    }
    const val COOKIE = "acl"
}

/** Satu shell root yang tetap hidup; dipakai untuk menjalankan biner native di latar belakang. */
object LinkRootShell {
    private var proc: Process? = null
    private var out: BufferedWriter? = null
    private var inp: BufferedReader? = null

    private fun ensure() {
        val p = proc
        if (p != null && p.isAlive) return
        val np = ProcessBuilder("su").redirectErrorStream(true).start()
        proc = np
        out = BufferedWriter(OutputStreamWriter(np.outputStream))
        inp = BufferedReader(InputStreamReader(np.inputStream))
    }

    @Synchronized
    fun exec(cmd: String): String {
        return try {
            ensure()
            val mark = "__END_" + System.nanoTime() + "__"
            val w = out!!
            w.write("{ " + cmd + "\n} 2>&1\n")
            w.write("printf '\\n%s\\n' " + mark + "\n")
            w.flush()
            val r = inp!!
            val sb = StringBuilder()
            while (true) {
                val line = r.readLine() ?: throw IOException("su ditutup")
                if (line == mark) break
                sb.append(line).append('\n')
            }
            if (sb.isNotEmpty()) sb.setLength(sb.length - 1)
            sb.toString()
        } catch (e: Exception) {
            try { proc?.destroy() } catch (x: Exception) { AcorLog.e("LinkRootShell", "destroy diabaikan", x) }
            proc = null
            "[root gagal: " + e.message + "]"
        }
    }
}

/** Status ringkas ACORLINK untuk layar utama. */
object LinkStatus {
    @Volatile var serversUp = false
    @Volatile var installNote = "Belum dipasang"
}

/** Memasang biner native dari APK ke /data/local/tmp (lewat root). */
object NativeInstaller {
    val names = listOf("androlink_engine", "router", "monitor_mixer", "androlink_test", "acor_sink", "acor_src")

    /** @return jumlah biner yang tersedia di APK dan berhasil disalin. */
    @Synchronized
    fun run(ctx: Context): Int {
        val dir = ctx.applicationInfo.nativeLibraryDir
        var ok = 0
        var missing = 0
        for (n in names) {
            val src = "$dir/lib$n.so"
            if (!File(src).exists()) { missing++; continue }
            val dst = "${LinkPaths.BIN}/$n"
            val r = LinkRootShell.exec("cp '$src' $dst.new && chmod 755 $dst.new && mv -f $dst.new $dst && echo OK")
            if (r.trim().endsWith("OK")) ok++ else AcorLog.e("NativeInstaller", "salin $n gagal: ${r.take(160)}")
        }
        LinkStatus.installNote = when {
            ok == 0 && missing == names.size -> "APK ini tidak membawa biner native (build tanpa langkah native)"
            ok == 0 -> "Gagal memasang biner (root belum diizinkan?)"
            else -> "$ok biner terpasang di ${LinkPaths.BIN}" + if (missing > 0) " ($missing tidak ada di APK)" else ""
        }
        AcorLog.i("NativeInstaller", LinkStatus.installNote)
        return ok
    }

    fun ready(name: String): Boolean =
        LinkRootShell.exec("[ -x ${LinkPaths.BIN}/$name ] && echo OK").trim().endsWith("OK")
}

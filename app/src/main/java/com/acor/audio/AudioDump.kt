package com.acor.audio

import android.media.AudioDeviceInfo

data class DumpTrack(val pid: Int, val active: Boolean)

data class DumpThread(
    val kind: String,          // Output / Input / Duplicating / ...
    val type: String,          // MIXER, DIRECT, OFFLOAD, RECORD, ...
    val devices: List<String>, // nama perangkat dari dump, mis. SPEAKER, REMOTE_SUBMIX
    val rate: Int,
    val channels: Int,
    val tracks: List<DumpTrack>
) {
    val isOutput: Boolean get() = !kind.equals("Input", true) && !kind.equals("Record", true)
}

data class DumpPlayback(val uid: Int, val pid: Int, val state: String, val usage: String)

/** Isi dump sistem yang sudah dibaca: thread audio_flinger, pemutaran aktif, nama proses. */
data class AudioDump(
    val time: Long,
    val threads: List<DumpThread>,
    val playbacks: List<DumpPlayback>,
    val pidNames: Map<Int, String>,
    val via: String
) {
    fun appName(pid: Int): String = pidNames[pid] ?: "pid $pid"
    val trackCount: Int get() = threads.sumOf { it.tracks.size }
}

/**
 * Pembaca dump best-effort. Format dump berbeda antar pabrikan, jadi semua pola dibuat longgar;
 * yang tidak dikenali dibiarkan kosong (tidak ditebak). Dump mentah disimpan agar bisa diperiksa.
 */
object AudioDumpParser {
    const val SCRIPT = "echo '@@AF@@'\n" +
        "dumpsys media.audio_flinger 2>&1\n" +
        "echo '@@AUDIO@@'\n" +
        "dumpsys audio 2>&1 | grep -E 'u/pid'\n" +
        "echo '@@PS@@'\n" +
        "ps -A -o PID,NAME 2>&1\n"

    private val threadHead = Regex("""^(\w+) thread 0x[0-9a-fA-F]+""")
    private val typeRe = Regex("""type \d+ \((\w+)\)""")
    private val devRe = Regex("""^\s*(?:Output|Input) devices?\b[^:]*:\s*(.*)$""", RegexOption.IGNORE_CASE)
    private val devToken = Regex("""AUDIO_DEVICE_(?:OUT|IN)_(\w+)""")
    private val parenRe = Regex("""\(([A-Za-z_ ,]+)\)""")
    private val rateRe = Regex("""^\s*Sample rate:\s*(\d+)""")
    private val chRe = Regex("""^\s*Channel count:\s*(\d+)""")
    private val trackRe = Regex("""^\s+(\S+)\s+(yes|no|Y|N|true|false)\s+(\d+)\s+(\d+)\s+[A-Za-z]\s""")
    private val pbRe = Regex("""u/pid:(\d+)/(\d+)""")
    private val stateRe = Regex("""state:(\w+)""")
    private val usageRe = Regex("""usage=(\w+)""")

    fun parse(text: String, via: String): AudioDump {
        val af = ArrayList<String>()
        val au = ArrayList<String>()
        val ps = ArrayList<String>()
        var section = ""
        for (line in text.lineSequence()) {
            when (line.trim()) {
                "@@AF@@" -> { section = "af"; continue }
                "@@AUDIO@@" -> { section = "au"; continue }
                "@@PS@@" -> { section = "ps"; continue }
            }
            when (section) {
                "af" -> af.add(line)
                "au" -> au.add(line)
                "ps" -> ps.add(line)
            }
        }
        return AudioDump(System.currentTimeMillis(), parseThreads(af), parsePlaybacks(au), parsePs(ps), via)
    }

    private fun normDevice(s: String): String = s.trim().uppercase().replace(' ', '_')

    private fun parseThreads(lines: List<String>): List<DumpThread> {
        val out = ArrayList<DumpThread>()
        var kind = ""
        var type = ""
        var devices = ArrayList<String>()
        var rate = 0
        var ch = 0
        var tracks = ArrayList<DumpTrack>()
        var open = false

        fun flush() {
            if (open) out.add(DumpThread(kind, type, devices, rate, ch, tracks))
            open = false
        }

        for (line in lines) {
            val head = threadHead.find(line)
            if (head != null) {
                flush()
                open = true
                kind = head.groupValues[1]
                type = typeRe.find(line)?.groupValues?.get(1) ?: ""
                devices = ArrayList()
                rate = 0
                ch = 0
                tracks = ArrayList()
                continue
            }
            if (!open) continue
            // baris tanpa indentasi yang bukan bagian thread menutup thread
            if (line.isNotEmpty() && !line[0].isWhitespace() && !line.startsWith("Notification")) {
                flush()
                continue
            }
            val d = devRe.find(line)
            if (d != null && devices.isEmpty()) {
                val rest = d.groupValues[1]
                val tokens = devToken.findAll(rest).map { normDevice(it.groupValues[1]) }.toList()
                if (tokens.isNotEmpty()) devices.addAll(tokens)
                else {
                    val p = parenRe.findAll(rest).map { normDevice(it.groupValues[1]) }.toList()
                    if (p.isNotEmpty()) devices.addAll(p) else if (rest.isNotBlank()) devices.add(normDevice(rest.take(40)))
                }
                continue
            }
            rateRe.find(line)?.let { if (rate == 0) rate = it.groupValues[1].toIntOrNull() ?: 0 }
            chRe.find(line)?.let { if (ch == 0) ch = it.groupValues[1].toIntOrNull() ?: 0 }
            val t = trackRe.find(line)
            if (t != null) {
                val active = t.groupValues[2].let { it == "yes" || it == "Y" || it == "true" }
                val pid = t.groupValues[3].toIntOrNull()
                if (pid != null && tracks.none { it.pid == pid && it.active == active }) tracks.add(DumpTrack(pid, active))
            }
        }
        flush()
        return out
    }

    private fun parsePlaybacks(lines: List<String>): List<DumpPlayback> {
        val out = ArrayList<DumpPlayback>()
        for (line in lines) {
            val m = pbRe.find(line) ?: continue
            out.add(
                DumpPlayback(
                    m.groupValues[1].toIntOrNull() ?: -1,
                    m.groupValues[2].toIntOrNull() ?: -1,
                    stateRe.find(line)?.groupValues?.get(1) ?: "?",
                    usageRe.find(line)?.groupValues?.get(1) ?: "?"
                )
            )
        }
        return out
    }

    private fun parsePs(lines: List<String>): Map<Int, String> {
        val out = HashMap<Int, String>()
        for (line in lines) {
            val parts = line.trim().split(Regex("\\s+"), 2)
            if (parts.size == 2) {
                val pid = parts[0].toIntOrNull() ?: continue
                out[pid] = parts[1].trim()
            }
        }
        return out
    }

    /** Nama perangkat dari dump -> tipe AudioDeviceInfo yang cocok (kosong kalau tidak dikenal). */
    fun typesFor(name: String, output: Boolean): Set<Int> {
        val n = name.uppercase()
        return when {
            n.startsWith("SPEAKER_SAFE") -> setOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE)
            n.startsWith("SPEAKER") -> setOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
            n.startsWith("EARPIECE") -> setOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
            n.startsWith("WIRED_HEADSET") -> setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET)
            n.startsWith("WIRED_HEADPHONE") -> setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
            n.startsWith("BLUETOOTH_A2DP") -> setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            n.startsWith("BLUETOOTH_SCO") -> setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
            n.startsWith("USB") -> setOf(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY)
            n.startsWith("HDMI") -> setOf(AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC)
            n.startsWith("REMOTE_SUBMIX") -> setOf(AudioDeviceInfo.TYPE_REMOTE_SUBMIX)
            n.startsWith("LINE") -> setOf(AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL)
            n.startsWith("BUILTIN_MIC") || n.startsWith("BACK_MIC") -> setOf(AudioDeviceInfo.TYPE_BUILTIN_MIC)
            n.startsWith("TELEPHONY") -> setOf(AudioDeviceInfo.TYPE_TELEPHONY)
            else -> emptySet()
        }
    }
}

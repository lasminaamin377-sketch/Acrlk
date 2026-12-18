package com.acor.audio

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioRecordingConfiguration
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Menghubungkan RouteMapView dengan status audio Android secara real-time.
 * Status "aktif" dibaca dari callback resmi Android (pemutaran, perekaman, perangkat).
 * Tujuan keluaran adalah perkiraan; Android 12 tidak membuka rute pasti kepada aplikasi biasa.
 */
class RouteMapController(
    private val activity: Activity,
    private val store: RouteMapStore,
    private val view: RouteMapView,
    private val statusView: TextView
) {
    private val audioManager = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val main = Handler(Looper.getMainLooper())

    private var playbackConfigs: List<AudioPlaybackConfiguration> = emptyList()
    private var recordingConfigs: List<AudioRecordingConfiguration> = emptyList()
    private var started = false
    @Volatile private var dump: AudioDump? = null
    private var dumpStatus = "belum dibaca"
    private var useDump = store.useDump()
    private var selectedInfo = ""
    private val rawFile = File(activity.filesDir, "acor-dump.txt")
    private val pipeObserver: () -> Unit = { rebuild() }
    private val dumpRefresh = Runnable { refreshDump() }

    private var nodes: List<MapNode> = emptyList()
    private var edges: List<MapEdge> = emptyList()

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            onChanged()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            onChanged()
        }
    }

    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            playbackConfigs = configs?.toList() ?: emptyList()
            onChanged()
        }
    }

    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
            recordingConfigs = configs?.toList() ?: emptyList()
            onChanged()
        }
    }

    init {
        view.onNodeTap = { n ->
            val kind = when (n.role) {
                NodeRole.WORK -> "Unit"
                NodeRole.SOURCE -> "Titik sumber"
                NodeRole.SINK -> "Titik tujuan"
            }
            showEditor(kind, n.key, n.original, n.legacyKey, if (n.custom) n.customId else null)
        }
        view.onEdgeTap = { e ->
            selectedInfo = "Garis dipilih: ${e.title}\nSumber kepastian: ${e.origin}"
            rebuild()
        }
    }

    fun start() {
        if (started) return
        started = true
        try { playbackConfigs = audioManager.getActivePlaybackConfigurations() } catch (e: Exception) { AcorLog.e("RouteMapController", "diabaikan", e) }
        try { recordingConfigs = audioManager.getActiveRecordingConfigurations() } catch (e: Exception) { AcorLog.e("RouteMapController", "diabaikan", e) }
        try { audioManager.registerAudioDeviceCallback(deviceCallback, main) } catch (e: Exception) { AcorLog.e("RouteMapController", "diabaikan", e) }
        try { audioManager.registerAudioPlaybackCallback(playbackCallback, main) } catch (e: Exception) { AcorLog.e("RouteMapController", "diabaikan", e) }
        try { audioManager.registerAudioRecordingCallback(recordingCallback, main) } catch (e: Exception) { AcorLog.e("RouteMapController", "diabaikan", e) }
        PipelineBus.observers.addIfAbsent(pipeObserver)
        if (useDump) scheduleDump(0)
        rebuild()
    }

    fun stop() {
        if (!started) return
        started = false
        try { audioManager.unregisterAudioDeviceCallback(deviceCallback) } catch (e: Exception) { AcorLog.e("RouteMapController", "diabaikan", e) }
        try { audioManager.unregisterAudioPlaybackCallback(playbackCallback) } catch (e: Exception) { AcorLog.e("RouteMapController", "diabaikan", e) }
        try { audioManager.unregisterAudioRecordingCallback(recordingCallback) } catch (e: Exception) { AcorLog.e("RouteMapController", "diabaikan", e) }
        PipelineBus.observers.remove(pipeObserver)
        main.removeCallbacks(dumpRefresh)
    }

    /** Android melapor ada perubahan: gambar ulang, dan (kalau dump aktif) baca ulang dump. */
    private fun onChanged() {
        rebuild()
        if (useDump) scheduleDump(700)
    }

    private fun scheduleDump(delayMs: Long) {
        main.removeCallbacks(dumpRefresh)
        main.postDelayed(dumpRefresh, delayMs)
    }

    fun isUsingDump(): Boolean = useDump

    fun setUseDump(v: Boolean) {
        useDump = v
        store.setUseDump(v)
        if (v) { dumpStatus = "membaca…"; scheduleDump(0) }
        rebuild()
    }

    /** Baca dump sistem lewat ShellRunner (root dulu, lalu Shizuku). Hasil mentah disimpan ke berkas. */
    fun refreshDump() {
        if (!useDump || !started) return
        val ok = ShellRunner.submit("PETA • dump sistem", record = false, onDone = { rebuild() }) {
            val r = ShellRunner.run(AudioDumpParser.SCRIPT, timeoutSec = 25)
            val via = r.via?.label ?: "tidak ada jalur"
            if (r.via == null || r.text.isBlank()) {
                dump = null
                dumpStatus = if (r.via == null) "tidak ada akses root/Shizuku" else "dump kosong"
                return@submit dumpStatus
            }
            try { rawFile.writeText(r.text.take(400_000)) } catch (e: Exception) { AcorLog.e("RouteMapController", "simpan dump mentah gagal", e) }
            val parsed = AudioDumpParser.parse(r.text, via)
            dump = parsed
            dumpStatus = "dibaca ${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(parsed.time))}"
            AcorLog.i("RouteMapController", "dump: ${parsed.threads.size} thread, ${parsed.trackCount} track, via $via")
            dumpStatus
        }
        if (!ok) scheduleDump(1500)
    }

    fun copyRawDump() {
        val raw = try { if (rawFile.exists()) rawFile.readText() else "" } catch (e: Exception) { "" }
        if (raw.isBlank()) {
            Toast.makeText(activity, "Belum ada dump. Aktifkan sumber dump dulu.", Toast.LENGTH_SHORT).show()
            return
        }
        val text = raw.takeLast(150_000)
        val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("ACOR dump mentah", text))
        Toast.makeText(activity, "Dump mentah disalin (${text.length} karakter)", Toast.LENGTH_SHORT).show()
    }

    fun rebuild() {
        val devices: List<AudioDeviceInfo> = try {
            audioManager.getDevices(AudioManager.GET_DEVICES_ALL).toList()
        } catch (e: Exception) {
            AcorLog.e("RouteMapController", "getDevices gagal", e)
            emptyList()
        }

        val usages = HashSet<Int>()
        for (c in playbackConfigs) {
            try { usages.add(c.audioAttributes.usage) } catch (e: Exception) { AcorLog.e("RouteMapController", "usage gagal dibaca", e) }
        }
        var playing = playbackConfigs.isNotEmpty()
        if (!playing) {
            val music = try { audioManager.isMusicActive } catch (e: Exception) { false }
            if (music) {
                playing = true
                usages.add(1)
            }
        }

        val rec = ArrayList<RecInfo>()
        for (c in recordingConfigs) {
            val devId = try { c.audioDevice?.id } catch (e: Exception) { null }
            val src = try { c.clientAudioSource } catch (e: Exception) { -1 }
            rec.add(RecInfo(devId, src))
        }

        val pipe = PipelineSnapshot(PipelineBus.state, PipelineBus.config, PipelineBus.message)
        val model = RouteMapBuilder.build(
            BuildInput(devices, usages, playing, rec, dump, useDump, dumpStatus, pipe, android.os.Process.myPid()),
            store
        )
        nodes = model.nodes
        edges = model.edges
        view.setModel(model.nodes, model.edges)
        statusView.text = if (selectedInfo.isEmpty()) model.summary else model.summary + "\n" + selectedInfo
    }

    // ------------------------------------------------------------- dialogs

    private fun dp(v: Int): Int = (v * activity.resources.displayMetrics.density).toInt()

    private fun showEditor(kind: String, key: String, original: String, legacyKey: String?, customId: String?) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(6), dp(20), 0)
        }
        val nameField = EditText(activity).apply {
            setSingleLine(true)
            setText(store.alias(key) ?: "")
            hint = "Nama panggilan (asli: $original)"
        }
        val noteField = EditText(activity).apply {
            setText(store.note(key))
            hint = "Spesifikasi / catatan, mis. 24-bit 96 kHz, kabel 1 m"
            minLines = 2
            gravity = Gravity.TOP or Gravity.START
        }
        box.addView(nameField)
        box.addView(noteField)

        val builder = AlertDialog.Builder(activity)
            .setTitle("$kind • $original")
            .setView(box)
            .setPositiveButton("Simpan") { _, _ ->
                val typed = nameField.text.toString().trim()
                if (typed.isEmpty() || typed == original) {
                    store.setAlias(key, "")
                    if (legacyKey != null) store.setAlias(legacyKey, "")
                } else {
                    store.setAlias(key, typed)
                }
                store.setNote(key, noteField.text.toString())
                rebuild()
            }
            .setNegativeButton("Batal", null)

        if (customId != null) {
            builder.setNeutralButton("Hapus titik") { _, _ ->
                store.removeCustom(customId)
                store.setAlias(key, "")
                store.setNote(key, "")
                rebuild()
            }
        } else {
            builder.setNeutralButton("Pulihkan") { _, _ ->
                store.setAlias(key, "")
                if (legacyKey != null) store.setAlias(legacyKey, "")
                store.setNote(key, "")
                rebuild()
            }
        }
        builder.show()
    }

    fun showAddDialog() {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(6), dp(20), 0)
        }
        val nameField = EditText(activity).apply {
            setSingleLine(true)
            hint = "Nama titik (mis. DAC kabel, Speaker meja)"
        }
        box.addView(nameField)

        val dirLabel = TextView(activity).apply { text = "Arah"; setPadding(0, dp(12), 0, 0) }
        val dirGroup = RadioGroup(activity).apply { orientation = RadioGroup.VERTICAL }
        val rbSource = RadioButton(activity).apply { text = "Sumber (suara masuk ke ACOR)"; id = View.generateViewId() }
        val rbSink = RadioButton(activity).apply { text = "Tujuan (suara keluar dari ACOR)"; id = View.generateViewId() }
        dirGroup.addView(rbSource)
        dirGroup.addView(rbSink)
        dirGroup.check(rbSink.id)
        box.addView(dirLabel)
        box.addView(dirGroup)

        AlertDialog.Builder(activity)
            .setTitle("Tambah titik")
            .setView(box)
            .setPositiveButton("Tambah") { _, _ ->
                val name = nameField.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(activity, "Nama titik kosong, tidak ditambahkan", Toast.LENGTH_SHORT).show()
                } else {
                    val sink = dirGroup.checkedRadioButtonId != rbSource.id
                    val id = java.lang.Long.toString(System.currentTimeMillis(), 36)
                    store.addCustom(CustomNode(id, name, sink))
                    rebuild()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // ---------------------------------------------------------- salin/bagi

    private fun stateName(state: Int): String = when (state) {
        1 -> "aktif keluar"
        2 -> "aktif merekam"
        else -> "diam"
    }

    private fun roleName(role: NodeRole): String = when (role) {
        NodeRole.WORK -> "UNIT"
        NodeRole.SOURCE -> "SUMBER"
        NodeRole.SINK -> "TUJUAN"
    }

    fun mapAsText(): String {
        val sb = StringBuilder()
        sb.appendLine("=== ACOR PETA JALUR AUDIO ===")
        sb.appendLine("Perangkat: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} • Android ${android.os.Build.VERSION.RELEASE}")
        sb.appendLine(statusView.text.toString())
        sb.appendLine()
        sb.appendLine("TITIK:")
        for (n in nodes) {
            sb.append("- [").append(roleName(n.role)).append("] ").append(n.title)
            if (n.hasAlias) sb.append(" (asli: ").append(n.original).append(")")
            sb.append(" | ").append(stateName(n.state)).append(" | ").append(n.detail)
            if (n.note.isNotBlank()) sb.append(" | catatan: ").append(n.note)
            sb.appendLine()
        }
        sb.appendLine()
        sb.appendLine("GARIS (hanya jalur yang pasti):")
        for (e in edges) {
            sb.append("- ").append(e.title).append(" | ").append(stateName(e.state)).append(" | pasti dari: ").append(e.origin)
            sb.appendLine()
        }
        sb.appendLine()
        sb.appendLine("Catatan: tidak ada garis = jalur tidak diketahui, bukan berarti tidak ada.")
        return sb.toString()
    }

    fun copyMap() {
        val text = mapAsText()
        val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("ACOR peta jalur audio", text))
        Toast.makeText(activity, "Peta disalin (${text.length} karakter)", Toast.LENGTH_SHORT).show()
    }

    fun shareMap() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "ACOR peta jalur audio")
            putExtra(Intent.EXTRA_TEXT, mapAsText())
        }
        try { activity.startActivity(Intent.createChooser(send, "Bagikan peta ACOR")) } catch (e: Exception) { AcorLog.e("RouteMapController", "diabaikan", e) }
    }
}

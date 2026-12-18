package com.acor.audio

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

/** Layar Pipeline: AMBIL (aplikasi / kartu ALSA) -> OLAH (rantai 15 unit) -> KELUAR (perangkat Android / kartu ALSA). */
class PipelineActivity : Activity() {
    private lateinit var prefs: SharedPreferences
    private var cfg = PipelineConfig()
    private lateinit var statusView: TextView
    private lateinit var meterView: TextView
    private lateinit var logView: TextView
    private lateinit var sourceBtn: Button
    private lateinit var outputBtn: Button
    private lateinit var startBtn: Button
    private lateinit var stopBtn: Button
    private lateinit var sourceKindBtn: Button
    private lateinit var sinkKindBtn: Button
    private lateinit var unitsBox: LinearLayout
    private val ui = Handler(Looper.getMainLooper())
    private var ticking = false
    private val tick = object : Runnable {
        override fun run() {
            if (!ticking) return
            refresh()
            ui.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("acor_pipeline_v1", Context.MODE_PRIVATE)
        cfg = if (PipelineBus.loaded) PipelineBus.config else {
            val c = PipelineBus.load(prefs)
            PipelineBus.config = c
            PipelineBus.loaded = true
            c
        }
        buildScreen()
    }

    private fun update(block: (PipelineConfig) -> PipelineConfig) {
        cfg = block(cfg)
        PipelineBus.config = cfg
        PipelineBus.save(prefs, cfg)
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun section(value: String) =
        text(value, 13f, Color.WHITE, true).apply { setPadding(0, 22, 0, 8) }

    private fun button(value: String, action: () -> Unit) = Button(this).apply {
        text = value
        setOnClickListener { action() }
    }

    private fun seekRow(
        parent: LinearLayout, label: String, lo: Int, hi: Int, initial: Int,
        fmt: (Int) -> String, onChange: (Int) -> Unit
    ) {
        val title = text("$label: ${fmt(initial)}", 12f, Color.rgb(205, 215, 228), false)
        val bar = SeekBar(this)
        bar.max = hi - lo
        bar.progress = (initial - lo).coerceIn(0, hi - lo)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                val v = p + lo
                title.text = "$label: ${fmt(v)}"
                if (fromUser) onChange(v)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        parent.addView(title)
        parent.addView(bar)
    }

    private fun checkRow(parent: LinearLayout, label: String, initial: Boolean, onChange: (Boolean) -> Unit) {
        val cb = CheckBox(this)
        cb.text = label
        cb.setTextColor(Color.WHITE)
        cb.isChecked = initial
        cb.setOnCheckedChangeListener { _, on -> onChange(on) }
        parent.addView(cb)
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(14, 12, 14, 12)
        setBackgroundColor(Color.rgb(27, 34, 46))
    }

    private fun buildScreen() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 26, 22, 28)
            setBackgroundColor(Color.rgb(12, 16, 24))
        }
        val scroll = ScrollView(this).apply { addView(page) }

        page.addView(text("PIPELINE", 28f, Color.WHITE, true))
        page.addView(text("AMBIL  >  OLAH  >  KELUAR", 11f, Color.rgb(105, 185, 235), true).apply { setPadding(0, 2, 0, 12) })

        page.addView(section("1 • AMBIL DARI"))
        sourceKindBtn = button("") { toggleSourceKind() }
        page.addView(sourceKindBtn)
        sourceBtn = button("") { pickSource() }
        page.addView(sourceBtn)
        page.addView(text("Aplikasi: hanya suara aplikasi itu yang ditangkap, suara aslinya tetap terdengar di rute bawaan. ALSA: baca langsung kartu suara (butuh root).", 11f, Color.rgb(165, 180, 198), false))

        page.addView(section("2 • OLAH (RANTAI UNIT)"))
        page.addView(text("Unit dijalankan dari atas ke bawah. Aktifkan yang dibutuhkan, geser urutannya dengan tombol ▲ ▼. Limiter sebaiknya tetap paling bawah.", 11f, Color.rgb(165, 180, 198), false).apply { setPadding(0, 0, 0, 8) })
        unitsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(unitsBox)
        rebuildUnits()

        page.addView(section("3 • KELUAR KE"))
        sinkKindBtn = button("") { toggleSinkKind() }
        page.addView(sinkKindBtn)
        outputBtn = button("") { pickOutput() }
        page.addView(outputBtn)
        page.addView(text("Perangkat Android: pilih yang berbeda dari rute asli supaya suara asli dan hasil olahan tidak bertumpuk. ALSA: tulis langsung ke kartu suara (butuh root).", 11f, Color.rgb(165, 180, 198), false))

        page.addView(section("JALANKAN"))
        startBtn = button("MULAI") { onStartTapped() }
        stopBtn = button("HENTIKAN") { stopPipeline() }
        page.addView(startBtn)
        page.addView(stopBtn)
        statusView = text("", 12f, Color.LTGRAY, true).apply { setPadding(0, 10, 0, 4) }
        page.addView(statusView)
        meterView = text("", 12f, Color.rgb(110, 225, 165), false).apply { typeface = Typeface.MONOSPACE }
        page.addView(meterView)

        page.addView(section("CATATAN GALAT"))
        page.addView(button("SALIN LOG (TERMASUK SESI LALU / CRASH)") { copyLog() })
        logView = text("", 10f, Color.rgb(205, 215, 228), false).apply {
            setPadding(12, 12, 12, 12)
            setBackgroundColor(Color.rgb(22, 29, 40))
            setTextIsSelectable(true)
        }
        page.addView(logView)

        setContentView(scroll)
        refresh()
    }

    /** Bangun ulang semua kartu unit sesuai urutan rantai saat ini. */
    private fun rebuildUnits() {
        unitsBox.removeAllViews()
        for (id in cfg.chain.order) {
            val spec = UnitCatalog.byId(id) ?: continue
            unitsBox.addView(unitCard(spec))
            unitsBox.addView(text("", 6f, Color.WHITE, false))
        }
    }

    private fun unitCard(spec: UnitSpec): LinearLayout {
        val c = card()
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(text(spec.title, 14f, Color.WHITE, true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(Button(this).apply {
            text = "▲"; setOnClickListener { update { it.copy(chain = it.chain.moved(spec.id, -1)) }; rebuildUnits() }
        })
        head.addView(Button(this).apply {
            text = "▼"; setOnClickListener { update { it.copy(chain = it.chain.moved(spec.id, 1)) }; rebuildUnits() }
        })
        c.addView(head)
        c.addView(text(spec.desc, 10f, Color.rgb(165, 180, 198), false))
        checkRow(c, "Aktif", cfg.chain.state(spec.id).enabled) { on ->
            update { it.copy(chain = it.chain.withEnabled(spec.id, on)) }
        }
        for (p in spec.params) {
            if (p.toggle) {
                checkRow(c, p.label, cfg.chain.value(spec.id, p) >= 0.5f) { on ->
                    update { it.copy(chain = it.chain.withValue(spec.id, p.key, if (on) 1f else 0f)) }
                }
            } else {
                val steps = Math.round((p.max - p.min) / p.step)
                val cur = Math.round((cfg.chain.value(spec.id, p) - p.min) / p.step)
                seekRow(c, p.label, 0, steps, cur, { i -> p.format(p.min + i * p.step) }) { i ->
                    update { it.copy(chain = it.chain.withValue(spec.id, p.key, p.clamp(p.min + i * p.step))) }
                }
            }
        }
        return c
    }

    private fun toggleSourceKind() {
        update { it.copy(sourceKind = if (it.sourceKind == SourceKind.APP) SourceKind.ALSA else SourceKind.APP) }
        refresh()
    }

    private fun toggleSinkKind() {
        update { it.copy(sinkKind = if (it.sinkKind == SinkKind.TRACK) SinkKind.ALSA else SinkKind.TRACK) }
        refresh()
    }

    /** Dialog isi kartu/perangkat/kanal ALSA. */
    private fun askAlsa(title: String, cur: AlsaPort, isInput: Boolean, onOk: (AlsaPort) -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 0) }
        fun field(label: String, v: Int): EditText {
            box.addView(TextView(this).apply { text = label })
            return EditText(this).apply { setText(v.toString()); inputType = android.text.InputType.TYPE_CLASS_NUMBER; box.addView(this) }
        }
        val card = field("Nomor kartu (card)", cur.card)
        val dev = field("Nomor perangkat (device)", cur.dev)
        val ch = field("Jumlah kanal kartu (hanya kanal 1 dan 2 / L-R yang diolah)", cur.ch)
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage("Contoh AndroLink: " + (if (isInput) "C2D1c, 8 kanal" else "C2D0p, 8 kanal"))
            .setView(box)
            .setPositiveButton("Simpan") { _, _ ->
                val c = card.text.toString().toIntOrNull()
                val d = dev.text.toString().toIntOrNull()
                val k = ch.text.toString().toIntOrNull()
                if (c == null || d == null || k == null || c !in 0..31 || d !in 0..31 || k !in 1..32) {
                    toast("Angka tidak valid (kartu/perangkat 0-31, kanal 1-32)")
                } else onOk(AlsaPort(c, d, k))
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun refresh() {
        sourceKindBtn.text = "JENIS SUMBER: " + (if (cfg.sourceKind == SourceKind.APP) "APLIKASI (ketuk untuk ganti ke ALSA)" else "KARTU ALSA (ketuk untuk ganti ke aplikasi)")
        sinkKindBtn.text = "JENIS TUJUAN: " + (if (cfg.sinkKind == SinkKind.TRACK) "PERANGKAT ANDROID (ketuk untuk ganti ke ALSA)" else "KARTU ALSA (ketuk untuk ganti ke perangkat Android)")
        sourceBtn.text = "SUMBER: " + cfg.sourceText()
        outputBtn.text = "TUJUAN: " + cfg.sinkText()
        val s = PipelineBus.state
        val mark = when (s) {
            PipelineState.IDLE -> "○"
            PipelineState.STARTING -> "◐"
            PipelineState.RUNNING -> "●"
            PipelineState.ERROR -> "✖"
        }
        statusView.text = "$mark ${PipelineBus.message}"
        statusView.setTextColor(
            when (s) {
                PipelineState.RUNNING -> Color.rgb(110, 225, 165)
                PipelineState.ERROR -> Color.rgb(240, 120, 120)
                else -> Color.LTGRAY
            }
        )
        val idle = s == PipelineState.IDLE || s == PipelineState.ERROR
        startBtn.isEnabled = idle
        stopBtn.isEnabled = !idle
        meterView.text = "MASUK  ${bar(PipelineBus.peakIn)}\nKELUAR ${bar(PipelineBus.peakOut)}\nframe diproses: ${PipelineBus.frames}"
        logView.text = AcorLog.snapshot().takeLast(6000)
    }

    private fun bar(v: Float): String {
        val n = (v.coerceIn(0f, 1f) * 10).toInt()
        return "█".repeat(n) + "░".repeat(10 - n) + " " + (v * 100).toInt() + "%"
    }

    private fun pickSource() {
        if (cfg.sourceKind == SourceKind.ALSA) {
            askAlsa("Sumber ALSA", cfg.srcAlsa, true) { p -> update { it.copy(srcAlsa = p) }; refresh() }
            return
        }
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = try {
            pm.queryIntentActivities(launcher, 0)
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .distinctBy { it.first }
                .filter { it.first != packageName }
                .sortedBy { it.second.lowercase() }
        } catch (e: Exception) {
            AcorLog.e("UI", "Gagal membaca daftar aplikasi", e)
            emptyList()
        }
        if (apps.isEmpty()) { toast("Daftar aplikasi kosong"); return }
        AlertDialog.Builder(this)
            .setTitle("Ambil suara dari")
            .setItems(apps.map { it.second + "\n" + it.first }.toTypedArray()) { _, i ->
                val pick = apps[i]
                update { it.copy(sourcePackage = pick.first, sourceLabel = pick.second) }
                refresh()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun typeName(t: Int): String = when (t) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker HP"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "headset kabel"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "headphone kabel"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "USB"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB headset"
        AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB aksesori"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth SCO"
        AudioDeviceInfo.TYPE_LINE_ANALOG -> "line analog"
        else -> "tipe $t"
    }

    private fun pickOutput() {
        if (cfg.sinkKind == SinkKind.ALSA) {
            askAlsa("Tujuan ALSA", cfg.sinkAlsa, false) { p -> update { it.copy(sinkAlsa = p) }; refresh() }
            return
        }
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val devs = try {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        } catch (e: Exception) {
            AcorLog.e("UI", "Gagal membaca perangkat keluaran", e)
            emptyList()
        }
        val names = ArrayList<String>()
        names.add("Default sistem")
        devs.forEach { names.add(it.productName.toString() + " • " + typeName(it.type) + " (id " + it.id + ")") }
        AlertDialog.Builder(this)
            .setTitle("Keluar ke")
            .setItems(names.toTypedArray()) { _, i ->
                if (i == 0) update { it.copy(outputDeviceId = -1, outputLabel = "") }
                else {
                    val d = devs[i - 1]
                    update { it.copy(outputDeviceId = d.id, outputLabel = d.productName.toString() + " • " + typeName(d.type)) }
                }
                refresh()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun fromApp() = cfg.sourceKind == SourceKind.APP

    private fun onStartTapped() {
        if (fromApp()) {
            if (cfg.sourcePackage.isEmpty()) { toast("Pilih aplikasi sumber dulu"); return }
            if (Build.VERSION.SDK_INT < 29) { toast("Butuh Android 10 ke atas"); return }
        }
        val need = ArrayList<String>()
        if (fromApp() && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            need.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (need.isNotEmpty()) {
            requestPermissions(need.toTypedArray(), REQ_PERM)
            return
        }
        proceedStart()
    }

    private fun proceedStart() {
        if (fromApp()) askCapture() else launchService(null)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERM) return
        if (!fromApp() || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            proceedStart()
        } else {
            AcorLog.i("UI", "Izin rekam audio ditolak")
            PipelineBus.setState(PipelineState.ERROR, "Izin rekam audio ditolak")
        }
    }

    private fun launchService(capture: Intent?) {
        val i = Intent(this, PipelineService::class.java)
        if (capture != null) {
            i.putExtra(PipelineService.EXTRA_CODE, RESULT_OK).putExtra(PipelineService.EXTRA_DATA, capture)
        }
        try {
            startForegroundService(i)
        } catch (e: Exception) {
            AcorLog.e("UI", "Gagal menjalankan layanan", e)
            PipelineBus.setState(PipelineState.ERROR, "Gagal menjalankan layanan")
        }
    }

    private fun askCapture() {
        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
        } catch (e: Exception) {
            AcorLog.e("UI", "Gagal meminta izin tangkap", e)
            PipelineBus.setState(PipelineState.ERROR, "Gagal meminta izin tangkap")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CAPTURE) return
        if (resultCode != RESULT_OK || data == null) {
            AcorLog.i("UI", "Izin tangkap ditolak pengguna")
            PipelineBus.setState(PipelineState.IDLE, "Izin tangkap ditolak")
            return
        }
        launchService(data)
    }

    private fun stopPipeline() {
        try {
            startService(Intent(this, PipelineService::class.java).setAction(PipelineService.ACTION_STOP))
        } catch (e: Exception) {
            AcorLog.e("UI", "Gagal menghentikan layanan", e)
        }
    }

    private fun copyLog() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val content = AcorLog.fileTail()
        cm.setPrimaryClip(ClipData.newPlainText("ACOR log", content))
        toast("Log disalin (${content.length} karakter)")
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    override fun onResume() {
        super.onResume()
        PipelineBus.listener = { refresh() }
        ticking = true
        ui.post(tick)
        refresh()
    }

    override fun onPause() {
        ticking = false
        ui.removeCallbacks(tick)
        PipelineBus.listener = null
        super.onPause()
    }

    companion object {
        private const val REQ_PERM = 7101
        private const val REQ_CAPTURE = 7102
    }
}

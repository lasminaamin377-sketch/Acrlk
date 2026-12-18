package com.acor.audio

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioDeviceInfo
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.content.pm.PackageManager
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import rikka.shizuku.Shizuku
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var deviceList: LinearLayout
    private lateinit var status: TextView
    private lateinit var coreSwitch: Switch
    private lateinit var systemMap: TextView
    private lateinit var routeController: RouteMapController
    private lateinit var linkStatus: TextView
    private lateinit var linkToggle: Button
    private val linkUi = android.os.Handler(android.os.Looper.getMainLooper())
    private var shizukuPermissionRequested = false
    private var audioService: AudioMonitorService? = null
    private var serviceBound = false
    private var bindingRequested = false

    private val prefs by lazy { getSharedPreferences("acor_043", Context.MODE_PRIVATE) }
    private val labels by lazy { getSharedPreferences("acor_labels_v3", Context.MODE_PRIVATE) }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val local = binder as? AudioMonitorService.LocalBinder
            audioService = local?.service()
            serviceBound = audioService != null
            bindingRequested = false
            if (serviceBound) {
                audioService?.observe { devices -> runOnUiThread { renderDevices(devices) } }
                setStatus(true, "Pemantauan perangkat aktif")
            } else {
                coreSwitch.isChecked = false
                setStatus(false, "Layanan audio tidak dapat dihubungkan")
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            audioService = null
            serviceBound = false
            bindingRequested = false
            if (::coreSwitch.isInitialized && coreSwitch.isChecked) coreSwitch.isChecked = false
            setStatus(false, "Layanan terputus")
        }
    }

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == SHIZUKU_REQUEST) {
            shizukuPermissionRequested = false
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                readShizukuMap()
            } else {
                appendMap("Shizuku: izin tidak diberikan. Jalur Android biasa tetap tersedia.")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        try { Shizuku.addRequestPermissionResultListener(shizukuPermissionListener) } catch (e: Exception) { AcorLog.e("MainActivity", "diabaikan", e) }
        coreSwitch.isChecked = prefs.getBoolean(KEY_CORE, false)
        if (coreSwitch.isChecked) connectService()
        else showIdleMessage()
    }

    private fun buildScreen() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 26, 22, 28)
            setBackgroundColor(Color.rgb(12, 16, 24))
        }
        val scroll = ScrollView(this).apply { addView(page) }
        page.addView(text("ACORLINK", 34f, Color.WHITE, true))
        page.addView(text("AUDIO CORE + ANDROLINK • VERSION 0.8.0", 11f, Color.rgb(105, 185, 235), true))
        page.addView(text("PENGELOLA UNIT • PIPELINE • PORT NATIVE", 10f, Color.rgb(165, 180, 198), false).apply { setPadding(0, 4, 0, 20) })

        page.addView(section("KONTROL UTAMA"))
        coreSwitch = Switch(this).apply {
            text = "ACOR CORE • ON / OFF"
            textSize = 17f
            setTextColor(Color.WHITE)
            setPadding(0, 8, 0, 8)
            setOnCheckedChangeListener { _, enabled ->
                prefs.edit().putBoolean(KEY_CORE, enabled).apply()
                if (enabled) connectService() else disconnectService()
            }
        }
        page.addView(coreSwitch)
        status = text("CORE NONAKTIF", 12f, Color.LTGRAY, true).apply { setPadding(0, 4, 0, 16) }
        page.addView(status)

        page.addView(section("PETA JALUR AUDIO • REAL-TIME"))
        val mapStatus = text("Membaca jalur audio...", 11f, Color.rgb(205, 215, 228), false).apply {
            setTextIsSelectable(true)
            setPadding(0, 0, 0, 8)
        }
        val mapView = RouteMapView(this)
        routeController = RouteMapController(
            this,
            RouteMapStore(labels, getSharedPreferences("acor_map_v1", Context.MODE_PRIVATE)),
            mapView,
            mapStatus
        )
        page.addView(mapStatus)
        page.addView(mapView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        page.addView(text("HIJAU = ada suara keluar • ORANYE = merekam • ABU = diam. Garis = jalur yang pasti diketahui (ketuk garis untuk melihat sumber kepastiannya). Garis bersilangan tanpa titik = tidak tersambung. Tidak ada garis = tidak diketahui.", 10f, Color.rgb(165, 180, 198), false).apply { setPadding(0, 8, 0, 8) })
        lateinit var dumpToggle: Button
        dumpToggle = actionButton("") {
            routeController.setUseDump(!routeController.isUsingDump())
            dumpToggle.text = dumpLabel()
        }
        dumpToggle.text = dumpLabel()
        page.addView(dumpToggle)
        page.addView(actionButton("SALIN DUMP MENTAH") { routeController.copyRawDump() })
        page.addView(actionButton("TAMBAH TITIK / JALUR") { routeController.showAddDialog() })
        page.addView(actionButton("SALIN PETA (TEKS)") { routeController.copyMap() })
        page.addView(actionButton("BAGIKAN PETA (TEKS)") { routeController.shareMap() })

        page.addView(section("ACORLINK • PORT NATIVE (ROOT)"))
        page.addView(text("Patchbay 8x8 (:${LinkPorts.PATCHBAY}) dan Router + Monitor Mixer (:${LinkPorts.ROUTER}) dari AndroLink, berjalan mandiri di dalam ACORLINK tanpa Termux. Perlu root (Magisk) dan biner native di dalam APK.", 11f, Color.rgb(195, 207, 222), false))
        linkStatus = text("", 11f, Color.rgb(125, 190, 225), true).apply { setPadding(0, 6, 0, 6) }
        page.addView(linkStatus)
        linkToggle = actionButton("") { toggleLink() }
        page.addView(linkToggle)
        page.addView(actionButton("BUKA PATCHBAY 8x8") { openLink(LinkPorts.PATCHBAY) })
        page.addView(actionButton("BUKA ROUTER + MONITOR") { openLink(LinkPorts.ROUTER) })
        page.addView(actionButton("PASANG ULANG BINER NATIVE") { reinstallNative() })

        page.addView(section("PIPELINE • AMBIL, OLAH, KELUAR"))
        page.addView(text("Ambil suara satu aplikasi atau kartu ALSA, olah lewat rantai 15 unit (EQ, kompresor, gate, limiter, delay, dan lainnya), lalu keluarkan ke satu perangkat Android atau kartu ALSA.", 11f, Color.rgb(195, 207, 222), false))
        page.addView(actionButton("BUKA PIPELINE") { startActivity(Intent(this, PipelineActivity::class.java)) })

        page.addView(section("UNIT ACOR"))
        for (u in ACORUnitRegistry.units) {
            val unitCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(12, 12, 12, 12)
                setBackgroundColor(Color.rgb(27, 34, 46))
            }
            unitCard.addView(text(u.title, 15f, Color.WHITE, true))
            unitCard.addView(text(u.statusLabel, 11f, if (u.backendReady) Color.rgb(110, 225, 165) else Color.rgb(240, 190, 110), true).apply { setPadding(0, 5, 0, 5) })
            unitCard.addView(text(u.description, 11f, Color.rgb(195, 207, 222), false))
            if (u.inputChannels > 0 || u.outputChannels > 0) {
                unitCard.addView(text("Koneksi: INPUT ${u.inputChannels}CH + OUTPUT ${u.outputChannels}CH", 11f, Color.rgb(125, 190, 225), true).apply { setPadding(0, 7, 0, 0) })
            }
            page.addView(unitCard)
            page.addView(text("", 6f, Color.WHITE, false))
        }
        page.addView(text("ACOR adalah pengelola unit. Soundcard virtual hanya satu unit; unit lain dapat ditambahkan tanpa menjadikan ACOR sekadar aplikasi soundcard.", 11f, Color.rgb(165, 180, 198), false).apply { setPadding(0, 8, 0, 14) })

        page.addView(section("OBJEK AUDIO"))
        deviceList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(deviceList)
        page.addView(text("● berarti perangkat dilaporkan tersedia oleh Android. Simbol ini bukan indikator aliran suara aktif.", 11f, Color.rgb(165, 180, 198), false).apply { setPadding(0, 10, 0, 14) })
        page.addView(section("PETA SISTEM • BACA SAJA"))
        page.addView(text("Pemetaan ini hanya membaca informasi. Tidak ada perintah untuk mengubah konfigurasi, rute, izin, atau berkas sistem.", 11f, Color.rgb(165, 180, 198), false))
        diagState = text("Siap.", 11f, Color.rgb(125, 190, 225), true).apply { setPadding(0, 6, 0, 6) }
        page.addView(diagState)
        page.addView(diagButton("PERBARUI PETA ANDROID") { readNativeMap() })
        page.addView(diagButton("PERIKSA AKSES ROOT") { checkMagiskReadOnly() })
        page.addView(diagButton("DIAGNOSTIK REMOTE SUBMIX") { checkRemoteSubmixReadOnly() })
        page.addView(diagButton("DIAGNOSTIK USB GADGET / UAC") { checkUsbGadgetReadOnly() })
        page.addView(section("PENERAPAN USB SOUNDCARD • PANDUAN BERTAHAP"))
        page.addView(text("Bagian ini bukan tombol palsu untuk mengaku soundcard sudah aktif. ACOR menyiapkan urutan penerapan yang dipilih berdasarkan hasil pemeriksaan kernel. Tahap yang mengubah USB hanya boleh dijalankan setelah dukungan UAC dan cara pemulihan dipastikan.", 11f, Color.rgb(195, 207, 222), false))
        page.addView(actionButton("BUKA LANGKAH TERAPKAN") { showUsbApplyGuide() })
        page.addView(diagButton("PERIKSA / BACA MELALUI SHIZUKU") { checkAndReadShizuku() })
        systemMap = text(DiagStore.get().ifEmpty { "Peta sistem belum dibaca. Pilih salah satu pemeriksaan di atas." }, 11f, Color.rgb(205, 215, 228), false).apply {
            setPadding(12, 12, 12, 12)
            setBackgroundColor(Color.rgb(22, 29, 40))
            setTextIsSelectable(true)
        }
        page.addView(actionButton("SALIN SEMUA HASIL") { copyAllResults() })
        page.addView(actionButton("BAGIKAN HASIL (TEKS)") { shareAllResults() })
        page.addView(systemMap)

        page.addView(section("CATATAN"))
        page.addView(text("ACOR 0.4.3 memusatkan pengujian pada kestabilan aplikasi dan daftar perangkat audio. Belum mengubah jalur audio sistem atau mengambil audio aplikasi lain.", 12f, Color.LTGRAY, false))
        page.addView(text("ACOR 0.5.5 menambahkan panduan langkah penerapan USB Soundcard; soundcard virtual adalah unit pertama yang direncanakan. Pemeriksaan Shizuku dan Magisk tetap opsional. Shizuku dapat berjalan dengan identitas ADB/ shell atau root; status UID ditampilkan agar keduanya tidak disamakan.", 12f, Color.rgb(165, 180, 198), false).apply { setPadding(0, 10, 0, 0) })
        page.addView(text("ACOR 0.6.0 menambahkan Peta Jalur Audio real-time (jalan raya, jembatan, layang), alias dan catatan spesifikasi yang bisa diedit, titik buatan sendiri, serta tombol salin/bagikan hasil.", 12f, Color.rgb(165, 180, 198), false).apply { setPadding(0, 10, 0, 0) })
        page.addView(text("ACOR 0.7.0 menambahkan Pipeline: tangkap suara satu aplikasi, unit ACOR MIX dan ACOR EQ, keluar ke satu perangkat tujuan, plus catatan galat dan penangkap crash.", 12f, Color.rgb(165, 180, 198), false).apply { setPadding(0, 10, 0, 0) })
        page.addView(text("ACORLINK 0.8.0 menggabungkan AndroLink v2 ke ACOR: Patchbay 8x8, Router, dan Monitor Mixer berjalan di dalam aplikasi; Pipeline kini punya rantai 15 unit dan bisa memakai kartu ALSA sebagai sumber atau tujuan.", 12f, Color.rgb(165, 180, 198), false).apply { setPadding(0, 10, 0, 0) })
        setContentView(scroll)
    }

    private fun refreshLink() {
        if (!::linkStatus.isInitialized) return
        val on = LinkService.enabled(this)
        linkStatus.text = (if (LinkStatus.serversUp) "● server aktif" else if (on) "◐ server dinyalakan..." else "○ server mati") +
            "\nBiner: ${LinkStatus.installNote}"
        linkToggle.text = if (on) "ACORLINK SERVER: AKTIF (ketuk untuk matikan)" else "ACORLINK SERVER: MATI (ketuk untuk nyalakan)"
    }

    private fun toggleLink() {
        try {
            LinkService.setEnabled(this, !LinkService.enabled(this))
        } catch (e: Exception) {
            AcorLog.e("MainActivity", "gagal mengubah server ACORLINK", e)
            android.widget.Toast.makeText(this, "Gagal mengubah server ACORLINK", android.widget.Toast.LENGTH_SHORT).show()
        }
        refreshLink()
        linkUi.postDelayed({ refreshLink() }, 2500)
    }

    private fun openLink(port: Int) {
        LinkActivity.open(this, port)
    }

    private fun reinstallNative() {
        if (!ShellRunner.submit("Pasang ulang biner native", true, { refreshLink() }) {
                val n = NativeInstaller.run(this)
                "Biner terpasang: $n dari ${NativeInstaller.names.size}\n${LinkStatus.installNote}"
            }) {
            android.widget.Toast.makeText(this, "Masih ada pekerjaan yang berjalan", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun dumpLabel(): String =
        if (routeController.isUsingDump()) "SUMBER PETA: ANDROID + DUMP (ketuk untuk Android saja)"
        else "SUMBER PETA: ANDROID SAJA (ketuk untuk tambah dump root/Shizuku)"

    private fun copyAllResults() {
        val content = systemMap.text.toString()
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ACOR hasil diagnostik", content))
        android.widget.Toast.makeText(this, "Hasil disalin (${content.length} karakter)", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun shareAllResults() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "ACOR hasil diagnostik")
            putExtra(Intent.EXTRA_TEXT, systemMap.text.toString())
        }
        try { startActivity(Intent.createChooser(send, "Bagikan hasil ACOR")) } catch (e: Exception) { AcorLog.e("MainActivity", "diabaikan", e) }
    }

    private fun appendMap(value: String) {
        DiagStore.append(value)
        runOnUiThread { refreshDiag() }
    }

    private val diagButtons = mutableListOf<Button>()
    private lateinit var diagState: TextView
    private val diagListener: () -> Unit = { refreshDiag() }

    private fun diagButton(label: String, action: () -> Unit): Button =
        actionButton(label) {
            val busy = ShellRunner.busyLabel()
            if (busy != null) {
                android.widget.Toast.makeText(this, "Masih berjalan: $busy", android.widget.Toast.LENGTH_SHORT).show()
            } else action()
        }.also { diagButtons.add(it) }

    private fun refreshDiag() {
        if (!::systemMap.isInitialized) return
        val busy = ShellRunner.busyLabel()
        diagButtons.forEach { it.isEnabled = busy == null }
        if (::diagState.isInitialized) diagState.text = if (busy != null) "Sedang berjalan: $busy…" else "Siap."
        val shown = DiagStore.get()
        systemMap.text = if (shown.isEmpty()) "Peta sistem belum dibaca. Pilih salah satu pemeriksaan di atas." else shown
    }

    private fun startScript(title: String, script: String) {
        if (!ShellRunner.submitScript(title, script)) {
            android.widget.Toast.makeText(this, "Masih ada pemeriksaan yang berjalan", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun readNativeMap() {
        val audioManager = getSystemService(AUDIO_SERVICE) as android.media.AudioManager
        val devices = try { audioManager.getDevices(android.media.AudioManager.GET_DEVICES_ALL).toList() } catch (_: Exception) { emptyList() }
        val lines = buildString {
            appendLine("=== ACOR SYSTEM MAP • ANDROID API ===")
            appendLine("Perangkat: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android: ${Build.VERSION.RELEASE} • API ${Build.VERSION.SDK_INT}")
            appendLine("Build fingerprint: ${Build.FINGERPRINT}")
            appendLine("Audio mode: ${audioManager.mode}")
            appendLine("Music active: ${audioManager.isMusicActive}")
            appendLine("Perangkat audio terlapor: ${devices.size}")
            devices.forEach { d ->
                val direction = when { d.isSource && d.isSink -> "INPUT+OUTPUT"; d.isSource -> "INPUT"; d.isSink -> "OUTPUT"; else -> "UNKNOWN" }
                appendLine("• $direction | type=${d.type} | id=${d.id} | name=${d.productName} | address=${d.address}")
                appendLine("  sampleRates=${d.sampleRates.joinToString()} | channelCounts=${d.channelCounts.joinToString()}")
            }
            appendLine("\nCatatan: daftar perangkat menunjukkan ketersediaan yang dilaporkan Android, bukan bukti aliran audio aktif.")
        }
        appendMap(lines)
    }

    private fun checkMagiskReadOnly() {
        startScript("MAGISK / ROOT CHECK", READ_ONLY_AUDIO_SCRIPT)
    }

    private fun checkUsbGadgetReadOnly() {
        startScript("USB GADGET / UAC • BACA SAJA", USB_GADGET_SCRIPT)
    }

    private fun showUsbApplyGuide() {
        val guide = """
ACOR USB SOUNDCARD • LANGKAH TERAPKAN
Target: Samsung M31 menjadi perangkat USB Audio untuk HP Android lain dan komputer.

TAHAP 1 — TENTUKAN JALUR YANG BENAR
1. Jalankan DIAGNOSTIK USB GADGET / UAC.
2. Pastikan /sys/class/udc menunjukkan controller perangkat USB.
3. Pastikan ConfigFS tersedia dan fungsi f_uac1 atau f_uac2 benar-benar disediakan kernel.
4. Catat sys.usb.config, sys.usb.state, dan fungsi gadget vendor yang sedang dipakai.
5. Jangan mengubah gadget aktif bila UDC, ConfigFS, atau fungsi UAC tidak terbukti tersedia.

TAHAP 2 — TERAPKAN USB AUDIO GADGET
Jika kernel menyediakan fungsi UAC:
1. Rancang konfigurasi gadget terpisah yang sesuai dengan tata kelola USB Samsung.
2. Tetapkan descriptor USB Audio Class, identitas produk ACOR, format PCM, sample rate, dan kanal.
3. Hubungkan fungsi UAC ke konfigurasi gadget tanpa menimpa fungsi MTP, ADB, atau fungsi vendor yang dibutuhkan.
4. Bind gadget ke UDC hanya setelah mekanisme pelepasan dan pemulihan gadget vendor teruji.
5. Verifikasi bahwa host membaca descriptor USB Audio dan menampilkan perangkat ACOR.

TAHAP 3 — HUBUNGKAN AUDIO NYATA
1. Buat backend PCM dua arah antara Audio HAL/ALSA dan endpoint USB UAC.
2. Playback ACOR → USB: audio yang dipilih/diproses ACOR dikirim ke host.
3. Capture USB → ACOR: audio dari host diterima sebagai input jika endpoint capture tersedia.
4. Tangani format, sample rate, kanal, buffer, clock, underrun, dan latensi.
5. Jangan menandai backend siap sebelum ada aliran PCM yang benar-benar teruji.

TAHAP 4 — UJI KOMPATIBILITAS
1. Uji komputer dengan driver USB Audio Class bawaan.
2. Uji HP Android yang mendukung USB Host dan USB audio eksternal.
3. Uji deteksi, playback, capture, sambung ulang, dan perpindahan mode USB.
4. Catat perangkat yang menolak descriptor atau format; sesuaikan profil UAC paling kompatibel.

TAHAP 5 — PEMULIHAN DAN STATUS
1. Siapkan prosedur unbind dan pulihkan konfigurasi USB Samsung sebelum uji perubahan.
2. Jika USB terputus atau fungsi gagal, pulihkan gadget vendor; jangan tinggalkan UDC dalam keadaan terikat ke konfigurasi uji.
3. Pertahankan ACOR sebagai aplikasi normal bila backend tidak didukung.
4. Status "SOUNDCARD AKTIF" hanya boleh muncul setelah host mengenali perangkat DAN audio PCM dua arah yang dipilih benar-benar mengalir.

BATAS PENTING UNTUK M31
Aplikasi Android tidak dapat menambahkan fungsi f_uac1/f_uac2 yang tidak dikompilasi ke kernel. Jika fungsi UAC tidak tersedia, jalur penerapan memerlukan kernel/vendor USB gadget yang kompatibel atau metode hardware alternatif. Shizuku saja tidak dapat menggantikan dukungan kernel.

HASIL YANG DIBUTUHKAN SEKARANG
Jalankan diagnostik USB Gadget/UAC dan simpan seluruh hasilnya. Dari hasil itu ACOR dapat memilih cabang penerapan: (A) UAC tersedia — integrasi gadget + audio bridge; (B) ConfigFS/UDC tersedia tetapi UAC tidak ada — dukungan kernel diperlukan; (C) gadget vendor terkunci/tidak dapat dikelola — perlu integrasi vendor/kernel khusus. Tidak ada konfigurasi USB yang diubah oleh panduan ini.
        """.trimIndent()
        AlertDialog.Builder(this)
            .setTitle("Langkah Terapkan • USB Soundcard")
            .setMessage(guide)
            .setPositiveButton("Mengerti", null)
            .setNeutralButton("Salin panduan") { _, _ ->
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ACOR USB Apply Guide", guide))
                appendMap("Panduan penerapan USB Soundcard disalin ke clipboard.")
            }
            .show()
    }

    private fun checkRemoteSubmixReadOnly() {
        startScript("REMOTE SUBMIX • BACA SAJA", REMOTE_SUBMIX_SCRIPT)
    }

    private fun checkAndReadShizuku() {
        try {
            if (!Shizuku.pingBinder()) {
                appendMap("Shizuku: layanan belum berjalan / Binder belum tersedia. Jalankan Shizuku terlebih dahulu.")
                return
            }
            if (Shizuku.isPreV11()) {
                appendMap("Shizuku API server terlalu lama untuk API yang dipakai ACOR. Perbarui Shizuku.")
                return
            }
            val permission = Shizuku.checkSelfPermission()
            if (permission == PackageManager.PERMISSION_GRANTED) {
                readShizukuMap()
            } else if (!shizukuPermissionRequested) {
                shizukuPermissionRequested = true
                Shizuku.requestPermission(SHIZUKU_REQUEST)
                appendMap("Shizuku tersedia. Permintaan izin telah dikirim; setelah disetujui ACOR akan membaca inventaris audio.")
            }
        } catch (e: Exception) {
            appendMap("Shizuku tidak dapat diperiksa: ${e.javaClass.simpleName}: ${e.message ?: "tanpa detail"}")
        }
    }

    private fun readShizukuMap() {
        val started = ShellRunner.submit("SHIZUKU ACCESS REPORT") {
            val uid = Shizuku.getUid()
            val identity = when (uid) {
                0 -> "ROOT (UID 0)"
                2000 -> "ADB/SHELL (UID 2000)"
                -1 -> "UID belum dapat dibaca"
                else -> "UID $uid"
            }
            val apiVersion = try { Shizuku.getVersion().toString() } catch (e: Exception) { "tidak tersedia" }
            val selinux = try { Shizuku.getSELinuxContext() ?: "tidak tersedia" } catch (e: Exception) { "tidak tersedia" }
            buildString {
                appendLine("Identitas layanan: $identity")
                appendLine("Shizuku API: $apiVersion")
                appendLine("SELinux context: $selinux")
                appendLine("Binder aktif: ${Shizuku.pingBinder()}")
                appendLine()
                appendLine("Catatan: laporan ini memeriksa identitas dan status akses Shizuku.")
                appendLine("Izin Shizuku tidak otomatis berarti UID root.")
            }
        }
        if (!started) android.widget.Toast.makeText(this, "Masih ada pemeriksaan yang berjalan", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun connectService() {
        if (serviceBound || bindingRequested) return
        bindingRequested = try {
            bindService(Intent(this, AudioMonitorService::class.java), connection, Context.BIND_AUTO_CREATE)
        } catch (_: Exception) { false }
        if (bindingRequested) setStatus(false, "Menghubungkan layanan…")
        else {
            coreSwitch.setOnCheckedChangeListener(null)
            coreSwitch.isChecked = false
            coreSwitch.setOnCheckedChangeListener { _, enabled ->
                prefs.edit().putBoolean(KEY_CORE, enabled).apply()
                if (enabled) connectService() else disconnectService()
            }
            prefs.edit().putBoolean(KEY_CORE, false).apply()
            setStatus(false, "Gagal menghubungkan layanan")
        }
    }

    private fun disconnectService() {
        if (serviceBound || bindingRequested) {
            try { audioService?.observe(null) } catch (e: Exception) { AcorLog.e("MainActivity", "diabaikan", e) }
            try { unbindService(connection) } catch (e: Exception) { AcorLog.e("MainActivity", "diabaikan", e) }
        }
        audioService = null
        serviceBound = false
        bindingRequested = false
        showIdleMessage()
        setStatus(false, "CORE NONAKTIF • pemantauan dihentikan")
    }

    private fun showIdleMessage() {
        if (!::deviceList.isInitialized) return
        deviceList.removeAllViews()
        deviceList.addView(text("Aktifkan CORE untuk membaca perangkat audio yang dilaporkan Android.", 12f, Color.LTGRAY, false))
    }

    private fun setStatus(active: Boolean, message: String) {
        if (!::status.isInitialized) return
        status.text = (if (active) "● " else "○ ") + message
        status.setTextColor(if (active) Color.rgb(110, 225, 165) else Color.LTGRAY)
    }

    private fun renderDevices(devices: List<AudioDeviceInfo>) {
        if (!::deviceList.isInitialized) return
        deviceList.removeAllViews()
        val inputs = devices.filter { it.isSource }
        val outputs = devices.filter { it.isSink }
        addGroup("INPUT (${inputs.size})", inputs)
        addGroup("OUTPUT (${outputs.size})", outputs)
        if (inputs.isEmpty() && outputs.isEmpty()) {
            deviceList.addView(text("Android belum melaporkan perangkat audio.", 12f, Color.LTGRAY, false))
        }
    }

    private fun addGroup(title: String, devices: List<AudioDeviceInfo>) {
        deviceList.addView(text(title, 12f, Color.rgb(125, 175, 220), true).apply { setPadding(0, 8, 0, 7) })
        if (devices.isEmpty()) {
            deviceList.addView(text("Tidak ada objek pada kelompok ini.", 11f, Color.GRAY, false))
            return
        }
        devices.forEach { device ->
            val original = device.productName?.toString()?.ifBlank { "Perangkat tanpa nama" } ?: "Perangkat tanpa nama"
            val key = identity(device, original)
            val custom = labels.getString(key, null)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(12, 10, 12, 10)
                setBackgroundColor(Color.rgb(27, 34, 46))
            }
            card.addView(text("●  ${custom ?: original}", 15f, Color.WHITE, true))
            if (custom != null) card.addView(text("Nama Android: $original", 10f, Color.rgb(155, 170, 190), false))
            card.addView(text("${kind(device.type)}  •  ID ${device.id}", 11f, Color.rgb(195, 207, 222), false).apply { setPadding(0, 5, 0, 4) })
            card.addView(actionButton("UBAH LABEL") { editLabel(key, original, custom ?: original) })
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 8 }
            deviceList.addView(card, params)
        }
    }

    private fun editLabel(key: String, original: String, current: String) {
        val field = EditText(this).apply { setSingleLine(true); setText(current); hint = "Nama panggilan" }
        AlertDialog.Builder(this)
            .setTitle("Label pribadi")
            .setMessage("Hanya nama tampilan di ACOR yang berubah.")
            .setView(field)
            .setPositiveButton("Simpan") { _, _ ->
                val value = field.text.toString().trim()
                if (value.isBlank() || value == original) labels.edit().remove(key).apply()
                else labels.edit().putString(key, value).apply()
                audioService?.let { renderDevices(it.devices()) }
            }
            .setNeutralButton("Pulihkan nama asli") { _, _ ->
                labels.edit().remove(key).apply()
                audioService?.let { renderDevices(it.devices()) }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun identity(device: AudioDeviceInfo, original: String): String {
        val address = if (Build.VERSION.SDK_INT >= 28) device.address.orEmpty() else ""
        return "${device.type}|$address|$original"
    }

    private fun kind(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Mikrofon internal"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker internal"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Earpiece"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Headset kabel (mikrofon + audio)"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Headphone kabel"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth SCO"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB audio"
        AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC -> "HDMI audio"
        AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> "Remote submix"
        else -> "Perangkat audio lainnya (tipe $type)"
    }

    private fun section(value: String) = text(value, 13f, Color.WHITE, true).apply { setPadding(0, 12, 0, 8) }
    private fun text(value: String, size: Float, color: Int, bold: Boolean) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    private fun actionButton(value: String, action: () -> Unit) = Button(this).apply {
        text = value
        setOnClickListener { action() }
    }

    override fun onResume() {
        super.onResume()
        ShellRunner.addListener(diagListener)
        refreshDiag()
        refreshLink()
        if (::routeController.isInitialized) routeController.start()
    }

    override fun onPause() {
        ShellRunner.removeListener(diagListener)
        if (::routeController.isInitialized) routeController.stop()
        super.onPause()
    }

    override fun onDestroy() {
        linkUi.removeCallbacksAndMessages(null)
        if (serviceBound || bindingRequested) {
            try { audioService?.observe(null) } catch (e: Exception) { AcorLog.e("MainActivity", "diabaikan", e) }
            try { unbindService(connection) } catch (e: Exception) { AcorLog.e("MainActivity", "diabaikan", e) }
        }
        serviceBound = false
        bindingRequested = false
        audioService = null
        try { Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener) } catch (e: Exception) { AcorLog.e("MainActivity", "diabaikan", e) }
        super.onDestroy()
    }

    companion object {
        private const val KEY_CORE = "core_enabled"
        private const val SHIZUKU_REQUEST = 5105
        private val REMOTE_SUBMIX_SCRIPT by lazy { """
            echo '--- DEVICE / ANDROID ---'
            getprop ro.product.model
            getprop ro.build.version.release
            echo '--- REMOTE SUBMIX VENDOR POLICY FILE ---'
            if [ -r /vendor/etc/r_submix_audio_policy_configuration.xml ]; then
              cat /vendor/etc/r_submix_audio_policy_configuration.xml
            else
              echo 'File r_submix_audio_policy_configuration.xml tidak ditemukan / tidak terbaca.'
            fi
            echo '--- AUDIO POLICY REFERENCES ---'
            grep -in -C 5 'r_submix\|remote_submix' /vendor/etc/audio_policy_configuration.xml /vendor/etc/audio_policy_configuration_sec.xml 2>&1 | head -n 180
            echo '--- LIVE AUDIO POLICY REMOTE SUBMIX ---'
            dumpsys media.audio_policy 2>&1 | grep -i -C 5 'r_submix\|remote submix\|remote_submix' | head -n 220
            echo '--- AUDIO FLINGER REMOTE SUBMIX ---'
            dumpsys media.audio_flinger 2>&1 | grep -i -C 5 'r_submix\|remote submix\|remote_submix' | head -n 180
            echo '--- ACTIVE PLAYBACK / RECORDING CONFIG ---'
            dumpsys media.audio_flinger 2>&1 | grep -i -E -C 2 'active client|active track|record thread|playback thread|track.*active|record.*active' | head -n 140
            echo '--- END: READ ONLY; NO SYSTEM CHANGES ---'
        """.trimIndent() }

        private val USB_GADGET_SCRIPT by lazy { """
            echo '--- DEVICE / KERNEL ---'
            getprop ro.product.manufacturer
            getprop ro.product.model
            getprop ro.build.version.release
            uname -a
            echo '--- USB CONTROLLER / UDC ---'
            ls -la /sys/class/udc 2>&1
            for f in /sys/class/udc/*/state /sys/class/udc/*/device/uevent; do
              [ -r "${'$'}f" ] && { echo "### ${'$'}f"; cat "${'$'}f"; }
            done
            echo '--- CONFIGFS USB GADGET ---'
            if [ -d /config/usb_gadget ]; then
              ls -la /config/usb_gadget 2>&1
              find /config/usb_gadget -maxdepth 4 -type f 2>/dev/null | head -n 160
            else
              echo '/config/usb_gadget not present'
            fi
            echo '--- CONFIGFS MOUNTS ---'
            mount 2>&1 | grep -i configfs
            echo '--- GADGET / UAC MODULES ---'
            cat /proc/modules 2>/dev/null | grep -iE 'usb_f_uac|u_audio|libcomposite|configfs|dwc3|usb_gadget' || echo 'No matching loaded modules reported'
            echo '--- KERNEL CONFIG (IF EXPOSED) ---'
            if [ -r /proc/config.gz ]; then
              zcat /proc/config.gz 2>/dev/null | grep -E 'CONFIG_USB_(GADGET|CONFIGFS|CONFIG_CONFIGFS|F_UAC1|F_UAC2|CONFIGFS_F_UAC1|CONFIGFS_F_UAC2|DWC3)=' | head -n 100
            elif [ -r /vendor/boot/config ]; then
              grep -E 'CONFIG_USB_(GADGET|CONFIGFS|F_UAC1|F_UAC2|CONFIGFS_F_UAC1|CONFIGFS_F_UAC2|DWC3)=' /vendor/boot/config | head -n 100
            else
              echo 'Kernel config is not exposed at common paths'
            fi
            echo '--- CURRENT USB STATE / FUNCTIONS ---'
            getprop sys.usb.config
            getprop sys.usb.state
            getprop sys.usb.controller
            getprop sys.usb.ffs.ready
            echo '--- USB GADGET DIAGNOSTIC END: READ ONLY ---'
        """.trimIndent() }

        private val READ_ONLY_AUDIO_SCRIPT by lazy { """
            echo '--- SYSTEM PROPERTIES ---'
            getprop ro.build.version.release
            getprop ro.build.version.sdk
            getprop ro.product.manufacturer
            getprop ro.product.model
            echo '--- AUDIO POLICY ---'
            dumpsys media.audio_policy 2>&1 | head -n 180
            echo '--- AUDIO FLINGER ---'
            dumpsys media.audio_flinger 2>&1 | head -n 180
            echo '--- AUDIO HAL / VENDOR FILE INDEX ---'
            ls -la /vendor/etc 2>&1 | grep -i -E 'audio|mixer|policy|route' | head -n 100
            echo '--- ALSA CARD INFO (IF EXPOSED) ---'
            cat /proc/asound/cards 2>&1 | head -n 60
            echo '--- SELINUX STATUS ---'
            getenforce 2>&1
        """.trimIndent() }
    }
}

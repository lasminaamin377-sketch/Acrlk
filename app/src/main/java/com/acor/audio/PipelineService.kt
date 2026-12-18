package com.acor.audio

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/**
 * Pipeline: AMBIL (aplikasi atau kartu ALSA) -> OLAH (rantai unit) -> KELUAR (perangkat Android atau kartu ALSA).
 * Sumber aplikasi tidak mengubah rute sistem. Kalau pipeline berhenti atau gagal, aplikasi sumber
 * tetap berjalan normal lewat rute bawaan Android.
 */
class PipelineService : Service() {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    @Volatile private var busy = false
    @Volatile private var stopping = false
    @Volatile private var stopReason: String? = null
    @Volatile private var errorMessage: String? = null
    private var worker: Thread? = null
    private var projection: MediaProjection? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            if (busy) requestStop("Dihentikan oleh pengguna") else stopSelf()
            return START_NOT_STICKY
        }
        if (busy) {
            AcorLog.i(TAG, "Sudah berjalan; perintah mulai diabaikan")
            return START_NOT_STICKY
        }
        busy = true
        stopping = false
        stopReason = null
        errorMessage = null
        PipelineBus.frames = 0L
        PipelineBus.setState(PipelineState.STARTING, "Menyiapkan...")

        val cfg = PipelineBus.config
        val fromApp = cfg.sourceKind == SourceKind.APP

        try {
            startAsForeground(fromApp)
        } catch (e: Exception) {
            failEarly("Tidak bisa berjalan sebagai layanan latar depan", e)
            return START_NOT_STICKY
        }

        var uid = 0
        if (fromApp) {
            val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
            val data = readData(intent)
            if (Build.VERSION.SDK_INT < 29) {
                failEarly("Butuh Android 10 ke atas", null); return START_NOT_STICKY
            }
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                failEarly("Izin rekam audio belum diberikan", null); return START_NOT_STICKY
            }
            if (data == null || code != android.app.Activity.RESULT_OK) {
                failEarly("Izin tangkap tidak lengkap", null); return START_NOT_STICKY
            }
            if (cfg.sourcePackage.isEmpty()) {
                failEarly("Aplikasi sumber belum dipilih", null); return START_NOT_STICKY
            }
            uid = try {
                packageManager.getApplicationInfo(cfg.sourcePackage, 0).uid
            } catch (e: Exception) {
                failEarly("Aplikasi sumber tidak ditemukan: ${cfg.sourcePackage}", e); return START_NOT_STICKY
            }
            projection = try {
                val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                val p = mpm.getMediaProjection(code, data)
                p.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() {
                        AcorLog.i(TAG, "Proyeksi dihentikan oleh sistem")
                        if (!stopping) requestStop("Izin tangkap dicabut sistem")
                    }
                }, main)
                p
            } catch (e: Exception) {
                failEarly("Gagal membuka izin tangkap", e); return START_NOT_STICKY
            }
        }

        running = true
        val proj = projection
        val t = Thread({ runPipeline(proj, uid) }, "acor-pipeline")
        worker = t
        t.start()
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun readData(i: Intent?): Intent? =
        if (Build.VERSION.SDK_INT >= 33) i?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        else i?.getParcelableExtra<Intent>(EXTRA_DATA)

    private fun startAsForeground(fromApp: Boolean) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "ACOR Pipeline", NotificationManager.IMPORTANCE_LOW))
        }
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, PipelineService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("ACORLINK Pipeline berjalan")
            .setContentText(if (fromApp) "Menangkap suara aplikasi terpilih" else "Mengalirkan audio dari kartu ALSA")
            .setOngoing(true)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_delete, "Hentikan", stop).build())
            .build()
        when {
            fromApp && Build.VERSION.SDK_INT >= 29 ->
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            !fromApp && Build.VERSION.SDK_INT >= 34 ->
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else -> startForeground(NOTIF_ID, n)
        }
    }

    private fun runPipeline(proj: MediaProjection?, uid: Int) {
        var src: PcmSource? = null
        var sink: PcmSink? = null
        try {
            val cfg0 = PipelineBus.config
            val chunkFrames = 960
            val chunkShorts = chunkFrames * 2

            val needRoot = cfg0.sourceKind == SourceKind.ALSA || cfg0.sinkKind == SinkKind.ALSA
            if (needRoot) {
                if (!ShellRunner.hasRoot()) throw IllegalStateException("ALSA butuh akses root, tapi root tidak diberikan")
                NativeInstaller.run(this)
                if (!NativeInstaller.ready(if (cfg0.sourceKind == SourceKind.ALSA) "acor_src" else "acor_sink")) {
                    throw IllegalStateException("Biner native belum terpasang (APK dibuat tanpa langkah build native?)")
                }
            }

            // Tujuan dibuka dulu: kalau gagal, tidak ada sumber yang menggantung.
            val k = if (cfg0.sinkKind == SinkKind.ALSA) AlsaSink(cfg0.sinkAlsa) else TrackSink(this, cfg0.outputDeviceId, chunkFrames)
            sink = k
            val s = if (cfg0.sourceKind == SourceKind.ALSA) AlsaSource(cfg0.srcAlsa) else AppSource(proj!!, uid, chunkFrames)
            src = s

            AcorLog.i(TAG, "Jalan: ${cfg0.sourceText()} -> ${k.name}")
            PipelineBus.setState(PipelineState.RUNNING, "Berjalan: menunggu suara dari ${cfg0.sourceText()} -> ${k.name}")

            val inBuf = ShortArray(chunkShorts)
            val outBuf = ShortArray(chunkShorts)
            val fbuf = FloatArray(chunkShorts)
            val chain = ChainRunner(PIPE_RATE)
            var zeroReads = 0
            var windowPeak = 0f
            var windowFrames = 0
            var silentSeconds = 0
            var flowing = false
            var firstLogged = false

            while (running) {
                val n = s.read(inBuf, chunkShorts)
                if (n < 0) {
                    val why = (s as? AlsaSource)?.reason()
                    throw IllegalStateException(if (why != null) "Sumber ALSA berhenti: $why" else "Pembacaan audio gagal (kode $n)")
                }
                if (n == 0) {
                    zeroReads++
                    if (zeroReads > 300) throw IllegalStateException("Tidak ada data dari sumber audio")
                    continue
                }
                zeroReads = 0
                val frames = n / 2
                if (frames == 0) continue
                if (!firstLogged) { AcorLog.i(TAG, "Data pertama diterima ($n sampel)"); firstLogged = true }

                var pin = 0f
                for (i in 0 until frames * 2) {
                    val v = inBuf[i] / 32768f
                    fbuf[i] = v
                    val a = if (v < 0f) -v else v
                    if (a > pin) pin = a
                }

                chain.process(PipelineBus.config.chain, fbuf, frames)

                var pout = 0f
                for (i in 0 until frames * 2) {
                    var v = fbuf[i]
                    if (v > 1f) v = 1f else if (v < -1f) v = -1f
                    val a = if (v < 0f) -v else v
                    if (a > pout) pout = a
                    outBuf[i] = (v * 32767f).toInt().toShort()
                }
                val w = k.write(outBuf, frames * 2)
                if (w < 0) {
                    val why = (k as? AlsaSink)?.reason()
                    throw IllegalStateException(if (why != null) "Tujuan ALSA berhenti: $why" else "Penulisan ke tujuan gagal (kode $w)")
                }

                PipelineBus.peakIn = maxOf(pin, PipelineBus.peakIn * 0.97f)
                PipelineBus.peakOut = maxOf(pout, PipelineBus.peakOut * 0.97f)
                PipelineBus.frames += frames

                if (pin > windowPeak) windowPeak = pin
                windowFrames += frames
                if (windowFrames >= PIPE_RATE) {
                    if (windowPeak > 0.0005f) {
                        silentSeconds = 0
                        if (!flowing) {
                            flowing = true
                            PipelineBus.setState(PipelineState.RUNNING, "Berjalan: suara mengalir -> ${k.name}")
                        }
                    } else {
                        silentSeconds++
                        if (silentSeconds == 5) {
                            flowing = false
                            PipelineBus.setState(
                                PipelineState.RUNNING,
                                if (cfg0.sourceKind == SourceKind.APP) "Berjalan, tapi tidak ada suara masuk (aplikasi diam, atau melarang penangkapan)"
                                else "Berjalan, tapi tidak ada suara masuk dari kartu ALSA"
                            )
                        }
                    }
                    windowPeak = 0f
                    windowFrames = 0
                }
            }
        } catch (t: Throwable) {
            errorMessage = "${t.javaClass.simpleName}: ${t.message}"
            AcorLog.e(TAG, "Pipeline berhenti karena galat", t)
        } finally {
            try { src?.close() } catch (e: Exception) { AcorLog.e(TAG, "tutup sumber diabaikan", e) }
            try { sink?.close() } catch (e: Exception) { AcorLog.e(TAG, "tutup tujuan diabaikan", e) }
            PipelineBus.peakIn = 0f
            PipelineBus.peakOut = 0f
            main.post { finishService() }
        }
    }

    private fun requestStop(reason: String) {
        if (stopReason == null) stopReason = reason
        running = false
        if (worker == null) main.post { finishService() }
    }

    private fun failEarly(msg: String, t: Throwable?) {
        AcorLog.e(TAG, msg, t)
        errorMessage = msg
        running = false
        worker = null
        main.post { finishService() }
    }

    private fun finishService() {
        if (stopping) return
        stopping = true
        try { projection?.stop() } catch (e: Exception) { AcorLog.e(TAG, "diabaikan", e) }
        projection = null
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (e: Exception) { AcorLog.e(TAG, "diabaikan", e) }
        val err = errorMessage
        if (err != null) PipelineBus.setState(PipelineState.ERROR, err)
        else PipelineBus.setState(PipelineState.IDLE, stopReason ?: "Berhenti")
        AcorLog.i(TAG, "Berhenti: ${err ?: stopReason ?: "normal"}")
        worker = null
        busy = false
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    companion object {
        const val TAG = "Pipeline"
        const val EXTRA_CODE = "acor.code"
        const val EXTRA_DATA = "acor.data"
        const val ACTION_STOP = "com.acor.audio.PIPELINE_STOP"
        private const val CHANNEL = "acor_pipeline"
        private const val NOTIF_ID = 6001
    }
}

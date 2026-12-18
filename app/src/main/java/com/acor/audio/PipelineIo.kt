package com.acor.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.projection.MediaProjection
import java.io.InputStream
import java.io.OutputStream

/** Sumber PCM stereo 16-bit 48 kHz. read() memblokir sampai [n] sampel penuh; negatif = galat/berhenti. */
interface PcmSource {
    fun read(buf: ShortArray, n: Int): Int
    fun close()
}

/** Tujuan PCM stereo 16-bit 48 kHz. write() memblokir; negatif = galat. */
interface PcmSink {
    val name: String
    fun write(buf: ShortArray, n: Int): Int
    fun close()
}

const val PIPE_RATE = 48000

/** Suara satu aplikasi lewat AudioPlaybackCapture (Android 10+). */
class AppSource(proj: MediaProjection, uid: Int, chunkFrames: Int) : PcmSource {
    private val rec: AudioRecord

    init {
        val capture = AudioPlaybackCaptureConfiguration.Builder(proj).addMatchingUid(uid).build()
        val fmt = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(PIPE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val minIn = AudioRecord.getMinBufferSize(PIPE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        if (minIn <= 0) throw IllegalStateException("Ukuran buffer rekam tidak valid ($minIn)")
        rec = AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(capture)
            .setAudioFormat(fmt)
            .setBufferSizeInBytes(maxOf(minIn, chunkFrames * 4 * 4))
            .build()
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            throw IllegalStateException("AudioRecord gagal diinisialisasi")
        }
        rec.startRecording()
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            rec.release()
            throw IllegalStateException("Perekaman tidak mau mulai")
        }
    }

    override fun read(buf: ShortArray, n: Int): Int = rec.read(buf, 0, n)

    override fun close() {
        try { rec.stop() } catch (e: Exception) { AcorLog.e("AppSource", "stop diabaikan", e) }
        try { rec.release() } catch (e: Exception) { AcorLog.e("AppSource", "release diabaikan", e) }
    }
}

/** Keluar lewat AudioTrack ke satu perangkat (atau default sistem). */
class TrackSink(ctx: Context, deviceId: Int, chunkFrames: Int) : PcmSink {
    private val track: AudioTrack
    override var name = "default sistem"
        private set

    init {
        val minOut = AudioTrack.getMinBufferSize(PIPE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        if (minOut <= 0) throw IllegalStateException("Ukuran buffer putar tidak valid ($minOut)")
        track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(PIPE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minOut, chunkFrames * 4 * 4))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        if (deviceId >= 0) {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val dev = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.id == deviceId }
            if (dev == null) {
                AcorLog.e("TrackSink", "Perangkat tujuan tidak ditemukan (id $deviceId); memakai default sistem")
            } else if (!track.setPreferredDevice(dev)) {
                AcorLog.e("TrackSink", "Gagal menetapkan perangkat tujuan ${dev.productName}; memakai default sistem")
            } else {
                name = dev.productName.toString()
            }
        }
        track.play()
    }

    override fun write(buf: ShortArray, n: Int): Int = track.write(buf, 0, n)

    override fun close() {
        try { track.pause() } catch (e: Exception) { AcorLog.e("TrackSink", "diabaikan", e) }
        try { track.flush() } catch (e: Exception) { AcorLog.e("TrackSink", "diabaikan", e) }
        try { track.release() } catch (e: Exception) { AcorLog.e("TrackSink", "diabaikan", e) }
    }
}

/** Proses root `acor_sink`/`acor_src` dengan pipa stdin/stdout. Stderr dikuras agar tidak menyumbat. */
private class NativeProc(bin: String, args: String) {
    val proc: Process = ProcessBuilder("su", "-c", "exec ${LinkPaths.BIN}/$bin $args").start()
    @Volatile var lastErr = ""
    private val errThread = Thread({
        try {
            proc.errorStream.bufferedReader().forEachLine { l ->
                lastErr = l
                AcorLog.i(bin, l)
            }
        } catch (e: Exception) { /* proses berhenti */ }
    }, "acor-$bin-err").apply { isDaemon = true; start() }

    fun alive(): Boolean = try { proc.exitValue(); false } catch (e: IllegalThreadStateException) { true }

    fun kill() {
        try { proc.destroy() } catch (e: Exception) { AcorLog.e("NativeProc", "destroy diabaikan", e) }
    }
}

/** Sumber ALSA lewat biner `acor_src` (butuh root + biner terpasang). */
class AlsaSource(p: AlsaPort) : PcmSource {
    private val np = NativeProc("acor_src", "${p.card} ${p.dev} ${p.ch} $PIPE_RATE")
    private val input: InputStream = np.proc.inputStream
    private var bytes = ByteArray(0)

    override fun read(buf: ShortArray, n: Int): Int {
        if (bytes.size != n * 2) bytes = ByteArray(n * 2)
        var got = 0
        while (got < bytes.size) {
            val r = try { input.read(bytes, got, bytes.size - got) } catch (e: Exception) { -1 }
            if (r < 0) return -1
            got += r
        }
        for (i in 0 until n) buf[i] = ((bytes[i * 2].toInt() and 0xFF) or (bytes[i * 2 + 1].toInt() shl 8)).toShort()
        return n
    }

    fun reason(): String = np.lastErr.ifEmpty { "acor_src berhenti" }

    override fun close() = np.kill()
}

/** Tujuan ALSA lewat biner `acor_sink`. */
class AlsaSink(private val p: AlsaPort) : PcmSink {
    private val np = NativeProc("acor_sink", "${p.card} ${p.dev} ${p.ch} $PIPE_RATE")
    private val out: OutputStream = np.proc.outputStream
    private var bytes = ByteArray(0)
    override val name = "ALSA " + p.label(false)

    override fun write(buf: ShortArray, n: Int): Int {
        if (bytes.size != n * 2) bytes = ByteArray(n * 2)
        for (i in 0 until n) {
            val v = buf[i].toInt()
            bytes[i * 2] = v.toByte()
            bytes[i * 2 + 1] = (v shr 8).toByte()
        }
        return try {
            out.write(bytes)
            out.flush()
            n
        } catch (e: Exception) {
            AcorLog.e("AlsaSink", "tulis gagal: ${np.lastErr}", e)
            -1
        }
    }

    fun reason(): String = np.lastErr.ifEmpty { "acor_sink berhenti" }

    override fun close() {
        try { out.close() } catch (e: Exception) { AcorLog.e("AlsaSink", "tutup diabaikan", e) }
        np.kill()
    }
}

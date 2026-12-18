package com.acor.audio

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper

enum class SourceKind { APP, ALSA }
enum class SinkKind { TRACK, ALSA }

/** Alamat kartu ALSA (tinyalsa). Bawaan mengikuti AndroLink: kartu 2, 8 kanal. */
data class AlsaPort(val card: Int = 2, val dev: Int = 0, val ch: Int = 8) {
    fun label(isInput: Boolean) = "C${card}D${dev}${if (isInput) "c" else "p"} • ${ch} kanal"
}

data class PipelineConfig(
    val sourceKind: SourceKind = SourceKind.APP,
    val sourcePackage: String = "",
    val sourceLabel: String = "",
    val srcAlsa: AlsaPort = AlsaPort(2, 1, 8),
    val sinkKind: SinkKind = SinkKind.TRACK,
    val outputDeviceId: Int = -1,
    val outputLabel: String = "",
    val sinkAlsa: AlsaPort = AlsaPort(2, 0, 8),
    val chain: ChainState = ChainState.default()
) {
    fun sourceText(): String = when (sourceKind) {
        SourceKind.APP -> if (sourcePackage.isEmpty()) "(belum dipilih)" else sourceLabel.ifEmpty { sourcePackage }
        SourceKind.ALSA -> "ALSA " + srcAlsa.label(true)
    }

    fun sinkText(): String = when (sinkKind) {
        SinkKind.TRACK -> if (outputDeviceId < 0) "default sistem" else outputLabel
        SinkKind.ALSA -> "ALSA " + sinkAlsa.label(false)
    }
}

enum class PipelineState { IDLE, STARTING, RUNNING, ERROR }

/** Papan bersama antara layar dan layanan. Nilai volatile agar aman antar thread. */
object PipelineBus {
    @Volatile var config = PipelineConfig()
    @Volatile var loaded = false
    @Volatile var state = PipelineState.IDLE
    @Volatile var message = "Belum berjalan"
    @Volatile var peakIn = 0f
    @Volatile var peakOut = 0f
    @Volatile var frames = 0L
    @Volatile var listener: (() -> Unit)? = null

    /** Pengamat tambahan (mis. peta) selain listener layar Pipeline. */
    val observers = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    private val main = Handler(Looper.getMainLooper())

    fun setState(s: PipelineState, m: String) {
        state = s
        message = m
        main.post {
            try { listener?.invoke() } catch (e: Exception) { AcorLog.e("PipelineModel", "listener gagal", e) }
            observers.forEach { o -> try { o() } catch (e: Exception) { AcorLog.e("PipelineModel", "pengamat gagal", e) } }
        }
    }

    private fun port(p: SharedPreferences, k: String, d: AlsaPort) = AlsaPort(
        p.getInt(k + "Card", d.card), p.getInt(k + "Dev", d.dev), p.getInt(k + "Ch", d.ch).coerceIn(1, 32)
    )

    fun load(p: SharedPreferences): PipelineConfig {
        // Pengaturan ACOR 0.7.x (MIX + EQ tetap) dimigrasi sekali bila rantai baru belum ada.
        val chain = if (p.contains("chain")) ChainState.decode(p.getString("chain", null))
        else ChainState.fromLegacy(
            p.getBoolean("mixOn", true), p.getFloat("gain", 1f), p.getBoolean("muted", false),
            p.getBoolean("eqOn", false), p.getFloat("low", 0f), p.getFloat("mid", 0f), p.getFloat("high", 0f)
        )
        return PipelineConfig(
            sourceKind = if (p.getString("srcKind", "APP") == "ALSA") SourceKind.ALSA else SourceKind.APP,
            sourcePackage = p.getString("src", "") ?: "",
            sourceLabel = p.getString("srcLabel", "") ?: "",
            srcAlsa = port(p, "srcAlsa", AlsaPort(2, 1, 8)),
            sinkKind = if (p.getString("sinkKind", "TRACK") == "ALSA") SinkKind.ALSA else SinkKind.TRACK,
            outputDeviceId = p.getInt("outId", -1),
            outputLabel = p.getString("outLabel", "") ?: "",
            sinkAlsa = port(p, "sinkAlsa", AlsaPort(2, 0, 8)),
            chain = chain
        )
    }

    fun save(p: SharedPreferences, c: PipelineConfig) {
        p.edit()
            .putString("srcKind", c.sourceKind.name)
            .putString("src", c.sourcePackage)
            .putString("srcLabel", c.sourceLabel)
            .putInt("srcAlsaCard", c.srcAlsa.card).putInt("srcAlsaDev", c.srcAlsa.dev).putInt("srcAlsaCh", c.srcAlsa.ch)
            .putString("sinkKind", c.sinkKind.name)
            .putInt("outId", c.outputDeviceId)
            .putString("outLabel", c.outputLabel)
            .putInt("sinkAlsaCard", c.sinkAlsa.card).putInt("sinkAlsaDev", c.sinkAlsa.dev).putInt("sinkAlsaCh", c.sinkAlsa.ch)
            .putString("chain", c.chain.encode())
            .apply()
    }
}

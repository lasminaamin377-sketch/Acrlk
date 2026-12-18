package com.acor.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/** Satu parameter unit. toggle=true -> kotak centang (0/1), selain itu penggeser. */
data class ParamSpec(
    val key: String,
    val label: String,
    val min: Float,
    val max: Float,
    val def: Float,
    val suffix: String = "",
    val step: Float = 1f,
    val toggle: Boolean = false
) {
    fun clamp(v: Float): Float = if (v.isNaN()) def else v.coerceIn(min, max)
    fun format(v: Float): String =
        (if (step >= 1f) v.toInt().toString() else String.format(java.util.Locale.US, "%.1f", v)) + suffix
}

/** Unit di dalam rantai. update() dipanggil hanya saat nilai berubah, urutan sama dengan spec.params. */
interface ChainUnit : AcorUnit {
    fun update(v: FloatArray)
    fun reset() {}
}

class UnitSpec(
    val id: String,
    val title: String,
    val desc: String,
    val params: List<ParamSpec>,
    val create: (Int) -> ChainUnit
)

private fun dbToLin(db: Float): Float = 10f.pow(db / 20f)
private fun linToDb(x: Float): Float = 20f * log10(if (x < 1e-9f) 1e-9f else x)
/** Koefisien penghalus satu kutub untuk konstanta waktu [ms]. */
private fun coef(ms: Float, rate: Int): Float = exp(-1.0 / (maxOf(ms, 0.01f) * 0.001 * rate)).toFloat()

// ---------------------------------------------------------------- unit lama dibungkus

class MixChain(@Suppress("unused") rate: Int) : ChainUnit {
    private val mix = MixUnit()
    override fun update(v: FloatArray) { mix.setGain(if (v[1] >= 0.5f) 0f else v[0]) }
    override fun process(buf: FloatArray, frames: Int) = mix.process(buf, frames)
}

class EqChain(rate: Int) : ChainUnit {
    private val eq = EqUnit(rate)
    override fun update(v: FloatArray) = eq.setGains(v[0], v[1], v[2])
    override fun process(buf: FloatArray, frames: Int) = eq.process(buf, frames)
}

// ---------------------------------------------------------------- unit baru

/** Potong bawah (high-pass 2 kutub). */
class HpfUnit(private val rate: Int) : ChainUnit {
    private val bq = Biquad()
    override fun update(v: FloatArray) {
        val f = v[0].toDouble().coerceIn(10.0, rate * 0.45)
        val w = 2.0 * PI * f / rate
        val cw = cos(w)
        val alpha = sin(w) / (2.0 * 0.7071)
        bq.set((1 + cw) / 2, -(1 + cw), (1 + cw) / 2, 1 + alpha, -2 * cw, 1 - alpha)
    }
    override fun process(buf: FloatArray, frames: Int) {
        var i = 0
        for (f in 0 until frames) { buf[i] = bq.tick(buf[i], 0); buf[i + 1] = bq.tick(buf[i + 1], 1); i += 2 }
    }
}

/** Potong atas (low-pass 2 kutub). */
class LpfUnit(private val rate: Int) : ChainUnit {
    private val bq = Biquad()
    override fun update(v: FloatArray) {
        val f = v[0].toDouble().coerceIn(100.0, rate * 0.45)
        val w = 2.0 * PI * f / rate
        val cw = cos(w)
        val alpha = sin(w) / (2.0 * 0.7071)
        bq.set((1 - cw) / 2, 1 - cw, (1 - cw) / 2, 1 + alpha, -2 * cw, 1 - alpha)
    }
    override fun process(buf: FloatArray, frames: Int) {
        var i = 0
        for (f in 0 until frames) { buf[i] = bq.tick(buf[i], 0); buf[i + 1] = bq.tick(buf[i + 1], 1); i += 2 }
    }
}

/** Noise gate: menutup suara di bawah ambang. */
class GateUnit(private val rate: Int) : ChainUnit {
    private var thr = 0.003f
    private var atk = coef(5f, rate)
    private var rel = coef(120f, rate)
    private var env = 0f
    private var gain = 0f
    override fun update(v: FloatArray) { thr = dbToLin(v[0]); atk = coef(v[1], rate); rel = coef(v[2], rate) }
    override fun reset() { env = 0f; gain = 0f }
    override fun process(buf: FloatArray, frames: Int) {
        var i = 0
        for (f in 0 until frames) {
            val a = maxOf(abs(buf[i]), abs(buf[i + 1]))
            env = if (a > env) a else a + (env - a) * rel      // pelacak puncak, turun pelan
            val target = if (env > thr) 1f else 0f
            val c = if (target > gain) atk else rel
            gain = target + (gain - target) * c
            buf[i] *= gain; buf[i + 1] *= gain
            i += 2
        }
    }
}

/** Kompresor. */
class CompUnit(private val rate: Int) : ChainUnit {
    private var thrDb = -18f
    private var ratio = 3f
    private var atk = coef(10f, rate)
    private var rel = coef(150f, rate)
    private var makeup = 1f
    private var grDb = 0f
    override fun update(v: FloatArray) {
        thrDb = v[0]; ratio = maxOf(v[1], 1f); atk = coef(v[2], rate); rel = coef(v[3], rate); makeup = dbToLin(v[4])
    }
    override fun reset() { grDb = 0f }
    override fun process(buf: FloatArray, frames: Int) {
        var i = 0
        for (f in 0 until frames) {
            val lvl = linToDb(maxOf(abs(buf[i]), abs(buf[i + 1])))
            val over = lvl - thrDb
            val want = if (over > 0f) over * (1f - 1f / ratio) else 0f
            val c = if (want > grDb) atk else rel
            grDb = want + (grDb - want) * c
            val g = dbToLin(-grDb) * makeup
            buf[i] *= g; buf[i + 1] *= g
            i += 2
        }
    }
}

/** Pembatas puncak: keluaran tidak melewati plafon (tanpa lookahead, jadi tegas bukan halus). */
class LimiterUnit(private val rate: Int) : ChainUnit {
    private var ceil = dbToLin(-1f)
    private var rel = coef(80f, rate)
    private var g = 1f
    override fun update(v: FloatArray) { ceil = dbToLin(v[0]); rel = coef(v[1], rate) }
    override fun reset() { g = 1f }
    override fun process(buf: FloatArray, frames: Int) {
        var i = 0
        for (f in 0 until frames) {
            val peak = maxOf(abs(buf[i]), abs(buf[i + 1]))
            val need = if (peak > ceil) ceil / peak else 1f
            g = if (need < g) need else 1f + (g - 1f) * rel
            if (g > need) g = need
            buf[i] *= g; buf[i + 1] *= g
            i += 2
        }
    }
}

/** Lebar stereo lewat Mid/Side. 0% = mono, 100% = asli, 200% = sangat lebar. */
class WidthUnit(@Suppress("unused") rate: Int) : ChainUnit {
    private var w = 1f
    override fun update(v: FloatArray) { w = v[0] / 100f }
    override fun process(buf: FloatArray, frames: Int) {
        var i = 0
        for (f in 0 until frames) {
            val m = (buf[i] + buf[i + 1]) * 0.5f
            val s = (buf[i] - buf[i + 1]) * 0.5f * w
            buf[i] = m + s; buf[i + 1] = m - s
            i += 2
        }
    }
}

/** Keseimbangan kiri/kanan: -100 = hanya kiri, +100 = hanya kanan. */
class BalanceUnit(@Suppress("unused") rate: Int) : ChainUnit {
    private var l = 1f
    private var r = 1f
    override fun update(v: FloatArray) {
        val b = v[0] / 100f
        l = if (b > 0f) 1f - b else 1f
        r = if (b < 0f) 1f + b else 1f
    }
    override fun process(buf: FloatArray, frames: Int) {
        var i = 0
        for (f in 0 until frames) { buf[i] *= l; buf[i + 1] *= r; i += 2 }
    }
}

/** Jadikan mono (L dan R dirata-rata). */
class MonoUnit(@Suppress("unused") rate: Int) : ChainUnit {
    override fun update(v: FloatArray) {}
    override fun process(buf: FloatArray, frames: Int) {
        var i = 0
        for (f in 0 until frames) { val m = (buf[i] + buf[i + 1]) * 0.5f; buf[i] = m; buf[i + 1] = m; i += 2 }
    }
}

/** Tukar kiri dan kanan. */
class SwapUnit(@Suppress("unused") rate: Int) : ChainUnit {
    override fun update(v: FloatArray) {}
    override fun process(buf: FloatArray, frames: Int) {
        var i = 0
        for (f in 0 until frames) { val t = buf[i]; buf[i] = buf[i + 1]; buf[i + 1] = t; i += 2 }
    }
}

/** Balik fase kiri dan/atau kanan. */
class PhaseUnit(@Suppress("unused") rate: Int) : ChainUnit {
    private var l = 1f
    private var r = 1f
    override fun update(v: FloatArray) { l = if (v[0] >= 0.5f) -1f else 1f; r = if (v[1] >= 0.5f) -1f else 1f }
    override fun process(buf: FloatArray, frames: Int) {
        var i = 0
        for (f in 0 until frames) { buf[i] *= l; buf[i + 1] *= r; i += 2 }
    }
}

/** Gema / delay dengan umpan balik. */
class DelayUnit(private val rate: Int) : ChainUnit {
    private val maxFrames = rate / 2 + 2                     // 500 ms
    private val bufL = FloatArray(maxFrames)
    private val bufR = FloatArray(maxFrames)
    private var pos = 0
    private var delay = (rate * 0.12f).toInt()
    private var fb = 0.3f
    private var mix = 0.3f
    override fun update(v: FloatArray) {
        delay = (v[0] * 0.001f * rate).toInt().coerceIn(1, maxFrames - 1)
        fb = v[1] / 100f; mix = v[2] / 100f
    }
    override fun reset() { bufL.fill(0f); bufR.fill(0f); pos = 0 }
    override fun process(buf: FloatArray, frames: Int) {
        var i = 0
        for (f in 0 until frames) {
            val rp = (pos - delay + maxFrames) % maxFrames
            val dl = bufL[rp]; val dr = bufR[rp]
            val xl = buf[i]; val xr = buf[i + 1]
            bufL[pos] = xl + dl * fb
            bufR[pos] = xr + dr * fb
            buf[i] = xl + dl * mix; buf[i + 1] = xr + dr * mix
            pos = (pos + 1) % maxFrames
            i += 2
        }
    }
}

/** Buang offset DC (high-pass 1 kutub ~ 5 Hz). */
class DcBlockUnit(rate: Int) : ChainUnit {
    private val r = (1.0 - 2.0 * PI * 5.0 / rate).toFloat()
    private val x1 = FloatArray(2)
    private val y1 = FloatArray(2)
    override fun update(v: FloatArray) {}
    override fun reset() { x1.fill(0f); y1.fill(0f) }
    override fun process(buf: FloatArray, frames: Int) {
        var i = 0
        for (f in 0 until frames) {
            for (c in 0..1) {
                val x = buf[i + c]
                val y = x - x1[c] + r * y1[c]
                x1[c] = x; y1[c] = y
                buf[i + c] = y
            }
            i += 2
        }
    }
}

/** Saturasi lembut (tanh). Drive menambah hangat/kotor; mix mencampur dengan suara asli. */
class DriveUnit(@Suppress("unused") rate: Int) : ChainUnit {
    private var k = 2f
    private var norm = 1f / tanh(2f)
    private var mix = 1f
    override fun update(v: FloatArray) { k = dbToLin(v[0]); norm = 1f / tanh(k); mix = v[1] / 100f }
    override fun process(buf: FloatArray, frames: Int) {
        val n = frames * 2
        for (i in 0 until n) {
            val x = buf[i]
            buf[i] = x * (1f - mix) + tanh(x * k) * norm * mix
        }
    }
}

// ---------------------------------------------------------------- katalog

/**
 * Daftar semua unit. MENAMBAH UNIT BARU: tulis satu kelas ChainUnit, lalu tambah satu UnitSpec di
 * [all]. Layar Pipeline, penyimpanan, dan urutan rantai mengikuti katalog ini otomatis.
 * Urutan di [all] = urutan bawaan sinyal (limiter paling akhir sebagai pengaman).
 */
object UnitCatalog {
    val all: List<UnitSpec> = listOf(
        UnitSpec("dcblock", "DC BLOCK", "Buang offset DC", emptyList()) { DcBlockUnit(it) },
        UnitSpec("hpf", "LOW CUT", "Potong suara di bawah frekuensi tertentu",
            listOf(ParamSpec("freq", "Frekuensi", 20f, 500f, 80f, " Hz", 5f))) { HpfUnit(it) },
        UnitSpec("gate", "NOISE GATE", "Tutup suara pelan di bawah ambang (desis/dengung)",
            listOf(
                ParamSpec("thr", "Ambang", -80f, -10f, -50f, " dB"),
                ParamSpec("atk", "Buka (attack)", 1f, 50f, 5f, " ms"),
                ParamSpec("rel", "Tutup (release)", 20f, 500f, 120f, " ms", 10f)
            )) { GateUnit(it) },
        UnitSpec("eq3", "ACOR EQ (3 pita)", "Rendah 120 Hz, tengah 1 kHz, tinggi 6 kHz",
            listOf(
                ParamSpec("low", "Rendah 120 Hz", -12f, 12f, 0f, " dB"),
                ParamSpec("mid", "Tengah 1 kHz", -12f, 12f, 0f, " dB"),
                ParamSpec("high", "Tinggi 6 kHz", -12f, 12f, 0f, " dB")
            )) { EqChain(it) },
        UnitSpec("comp", "KOMPRESOR", "Ratakan suara keras dan pelan",
            listOf(
                ParamSpec("thr", "Ambang", -60f, 0f, -18f, " dB"),
                ParamSpec("ratio", "Rasio", 1f, 20f, 3f, ":1"),
                ParamSpec("atk", "Attack", 1f, 100f, 10f, " ms"),
                ParamSpec("rel", "Release", 20f, 1000f, 150f, " ms", 10f),
                ParamSpec("makeup", "Penguat susulan", 0f, 24f, 0f, " dB")
            )) { CompUnit(it) },
        UnitSpec("drive", "DRIVE", "Saturasi lembut (hangat/kotor)",
            listOf(
                ParamSpec("drive", "Drive", 0f, 24f, 6f, " dB"),
                ParamSpec("mix", "Campuran", 0f, 100f, 100f, "%")
            )) { DriveUnit(it) },
        UnitSpec("width", "LEBAR STEREO", "0% mono, 100% asli, 200% sangat lebar",
            listOf(ParamSpec("w", "Lebar", 0f, 200f, 100f, "%"))) { WidthUnit(it) },
        UnitSpec("balance", "BALANCE L/R", "Geser keseimbangan kiri-kanan",
            listOf(ParamSpec("b", "Kiri <-> Kanan", -100f, 100f, 0f))) { BalanceUnit(it) },
        UnitSpec("phase", "BALIK FASE", "Balik polaritas kiri dan/atau kanan",
            listOf(
                ParamSpec("l", "Balik kiri", 0f, 1f, 0f, toggle = true),
                ParamSpec("r", "Balik kanan", 0f, 1f, 0f, toggle = true)
            )) { PhaseUnit(it) },
        UnitSpec("swap", "TUKAR L/R", "Tukar kanal kiri dan kanan", emptyList()) { SwapUnit(it) },
        UnitSpec("mono", "MONO", "Campur kiri dan kanan jadi satu", emptyList()) { MonoUnit(it) },
        UnitSpec("delay", "DELAY / GEMA", "Gema dengan umpan balik (maks 500 ms)",
            listOf(
                ParamSpec("ms", "Waktu", 1f, 500f, 120f, " ms"),
                ParamSpec("fb", "Umpan balik", 0f, 90f, 30f, "%"),
                ParamSpec("mix", "Campuran", 0f, 100f, 30f, "%")
            )) { DelayUnit(it) },
        UnitSpec("lpf", "HIGH CUT", "Potong suara di atas frekuensi tertentu",
            listOf(ParamSpec("freq", "Frekuensi", 1000f, 20000f, 12000f, " Hz", 100f))) { LpfUnit(it) },
        UnitSpec("mix", "ACOR MIX", "Volume dan bisu",
            listOf(
                ParamSpec("gain", "Volume", 0f, 2f, 1f, "", 0.05f),
                ParamSpec("mute", "Bisu", 0f, 1f, 0f, toggle = true)
            )) { MixChain(it) },
        UnitSpec("limiter", "LIMITER", "Batas puncak: suara tidak melewati plafon",
            listOf(
                ParamSpec("ceil", "Plafon", -12f, 0f, -1f, " dB"),
                ParamSpec("rel", "Release", 10f, 500f, 80f, " ms", 10f)
            )) { LimiterUnit(it) }
    )

    private val index = all.associateBy { it.id }
    fun byId(id: String): UnitSpec? = index[id]
}
